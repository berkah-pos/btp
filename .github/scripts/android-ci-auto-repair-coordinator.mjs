import { execFileSync, spawnSync } from "node:child_process";
import { randomUUID } from "node:crypto";
import { readFileSync, appendFileSync } from "node:fs";
import { pathToFileURL } from "node:url";
import {
  signRawBody, redactTree, isSafeRepositoryPath, validateProposal,
} from "../../tools/android-ci-auto-repair-worker/src/protocol.mjs";
import { validateAndApplyPatch } from "../../tools/android-ci-auto-repair-worker/src/patch-validator.mjs";

export const REPOSITORY = "berkah-pos/btp";
export const REPOSITORY_ID = 1474087252;
export const REQUIRED_CONTEXT = "BERKAH POS Required CI Gate";
export const REQUIRED_INTEGRATION_ID = 15368;
export const COORDINATOR_WORKFLOW_PATH = ".github/workflows/android-ci-auto-repair-coordinator.yml";
export const ALLOWED_WORKFLOWS = [
  { id: 432452966, name: "Android CI", path: ".github/workflows/android-ci.yml" },
  { id: 432668438, name: "POS and Room v1 to v8 Instrumentation Tests", path: ".github/workflows/room-migration-tests.yml" },
  { id: 432655592, name: "CI Admission Check", path: ".github/workflows/ci-admission-check.yml" },
  { id: 471062158, name: "Required CI Gate Signal", path: ".github/workflows/required-ci-gate-signal.yml" },
  { id: 471142392, name: "Android CI Auto-Repair Worker Tests", path: ".github/workflows/android-ci-auto-repair-worker-tests.yml" },
  { id: 469782971, name: "Android PR Repair Worker Tests", path: ".github/workflows/android-pr-repair-worker-tests.yml" },
  { id: 440020035, name: "Owner-approved historical artifact cleanup", path: ".github/workflows/prune-historical-artifacts.yml" },
];

const API = "https://api.github.com";
const WORKER_LIMIT = 7 * 1024 * 1024;
const SOURCE_GROUP_LIMIT = 2 * 1024 * 1024;
const LOG_PART_SIZE = 40_000;
const SESSION_WINDOW_MS = 330 * 60 * 1000;
const sleep = (ms) => new Promise((resolve) => setTimeout(resolve, ms));

export function validateUpstream(event) {
  const run = event?.workflow_run;
  if (!run || event?.repository?.full_name !== REPOSITORY ||
      run.repository?.full_name !== REPOSITORY ||
      run.head_repository?.full_name !== REPOSITORY) {
    throw new Error("INELIGIBLE_REPOSITORY_OR_FORK");
  }
  if (run.event !== "pull_request" || run.conclusion !== "failure") {
    throw new Error("INELIGIBLE_EVENT_OR_CONCLUSION");
  }
  const workflow = ALLOWED_WORKFLOWS.find((entry) =>
    entry.id === Number(run.workflow_id) && entry.name === run.name
  );
  if (!workflow) throw new Error("WORKFLOW_IDENTITY_NOT_ALLOWED");
  if (!Number.isSafeInteger(run.id) || !Number.isSafeInteger(run.run_attempt) ||
      !/^[0-9a-f]{40}$/i.test(run.head_sha || "") ||
      typeof run.head_branch !== "string" || !run.head_branch || run.head_branch === "main") {
    throw new Error("INVALID_UPSTREAM_RUN_METADATA");
  }
  return { run, workflow };
}

export function validatePR(pr, expected = {}) {
  if (!pr || pr.state !== "open" || pr.base?.ref !== "main" ||
      pr.base?.repo?.full_name !== REPOSITORY ||
      pr.head?.repo?.full_name !== REPOSITORY ||
      typeof pr.head?.ref !== "string" || !pr.head.ref ||
      !/^[0-9a-f]{40}$/i.test(pr.head?.sha || "")) {
    throw new Error("INELIGIBLE_SAME_REPOSITORY_PR");
  }
  if (expected.number !== undefined && Number(pr.number) !== Number(expected.number)) {
    throw new Error("PR_NUMBER_MISMATCH");
  }
  if (expected.branch !== undefined && pr.head.ref !== expected.branch) {
    throw new Error("PR_BRANCH_MISMATCH");
  }
  if (expected.sha !== undefined && pr.head.sha !== expected.sha) {
    throw new Error("PR_HEAD_CHANGED");
  }
  return pr;
}

export function createSessionId(prNumber, initialHeadSha, originRunId) {
  if (!Number.isSafeInteger(prNumber) || !/^[0-9a-f]{40}$/i.test(initialHeadSha || "") ||
      !Number.isSafeInteger(originRunId)) {
    throw new TypeError("Invalid repair session identity.");
  }
  return "btp-" + prNumber + "-" + initialHeadSha.slice(0, 12) + "-" + originRunId;
}

export function splitTextLossless(text, size = LOG_PART_SIZE) {
  if (typeof text !== "string" || !Number.isSafeInteger(size) || size < 1) {
    throw new TypeError("Invalid chunk input.");
  }
  if (!text.length) return [""];
  const parts = [];
  for (let offset = 0; offset < text.length; offset += size) parts.push(text.slice(offset, offset + size));
  if (parts.join("") !== text) throw new Error("LOG_CHUNK_INTEGRITY_FAILURE");
  return parts;
}

export function matchesRun(run, pr, sha, eventType) {
  if (run?.event !== eventType || run?.head_sha !== sha ||
      run?.head_branch !== pr.head.ref ||
      run?.repository?.full_name !== REPOSITORY) return false;
  if (run.head_repository?.full_name && run.head_repository.full_name !== REPOSITORY) return false;
  const related = run.pull_requests ?? [];
  return !related.length || related.some((item) => Number(item.number) === Number(pr.number));
}

function pathUrl(path) {
  return path.split("/").map(encodeURIComponent).join("/");
}

async function api(token, method, path, body) {
  const headers = {
    accept: "application/vnd.github+json",
    "x-github-api-version": "2022-11-28",
    "user-agent": "berkah-pos-android-ci-auto-repair",
  };
  if (token) headers.authorization = "Bearer " + token;
  if (body !== undefined) headers["content-type"] = "application/json";
  let delay = 1000;
  for (let attempt = 0; attempt < 6; attempt += 1) {
    let response;
    try {
      response = await fetch(API + path, {
        method, headers,
        body: body === undefined ? undefined : JSON.stringify(body),
        signal: AbortSignal.timeout(30000),
      });
    } catch (error) {
      if (attempt === 5) throw new Error("GITHUB_API_NETWORK_RETRIES_EXHAUSTED");
      await sleep(delay);
      delay = Math.min(delay * 2, 60000);
      continue;
    }
    if (response.status === 204) return {};
    if ([429, 500, 502, 503, 504].includes(response.status) ||
        (response.status === 403 && response.headers.get("x-ratelimit-remaining") === "0")) {
      if (attempt === 5) throw new Error("GITHUB_API_TRANSIENT_RETRIES_EXHAUSTED");
      const retry = Number(response.headers.get("retry-after") || 0) * 1000;
      await sleep(Math.max(delay, retry));
      delay = Math.min(delay * 2, 60000);
      continue;
    }
    if (!response.ok) throw new Error("GITHUB_API_HTTP_" + response.status + ":" + (await response.text()).slice(0, 800));
    const text = await response.text();
    return text ? JSON.parse(text) : {};
  }
  throw new Error("GITHUB_API_RETRIES_EXHAUSTED");
}

function token(env) {
  if (typeof env.GITHUB_TOKEN !== "string" || env.GITHUB_TOKEN.length < 20) {
    throw new Error("GITHUB_TOKEN_MISSING");
  }
  return env.GITHUB_TOKEN;
}

async function resolvePR(ghToken, run) {
  const numbers = new Set((run.pull_requests ?? []).map((p) => Number(p.number))
    .filter((n) => Number.isSafeInteger(n) && n > 0));
  if (numbers.size > 1) throw new Error("AMBIGUOUS_PR_ASSOCIATION");
  if (numbers.size === 1) {
    const number = [...numbers][0];
    const pr = await api(ghToken, "GET", "/repos/" + REPOSITORY + "/pulls/" + number);
    return validatePR(pr, { number, branch: run.head_branch, sha: run.head_sha });
  }
  const matches = await api(ghToken, "GET",
    "/repos/" + REPOSITORY + "/commits/" + run.head_sha + "/pulls?per_page=100");
  if (!Array.isArray(matches)) throw new Error("INVALID_PR_RESOLUTION_RESPONSE");
  const same = matches.filter((pr) =>
    pr.state === "open" && pr.base?.ref === "main" &&
    pr.base?.repo?.full_name === REPOSITORY &&
    pr.head?.repo?.full_name === REPOSITORY &&
    pr.head?.ref === run.head_branch && pr.head?.sha === run.head_sha
  );
  if (same.length !== 1) throw new Error("NO_UNIQUE_OPEN_PR_FOR_EXACT_HEAD");
  return validatePR(same[0], { branch: run.head_branch, sha: run.head_sha });
}

function rulesTargetMain(ruleset) {
  const names = ruleset?.conditions?.ref_name?.include ?? [];
  return ruleset?.target === "branch" &&
    (names.includes("~DEFAULT_BRANCH") || names.includes("refs/heads/main") || names.includes("main"));
}

function rulesetBlockers(details, repo) {
  const active = details.filter((r) => r.enforcement === "active" && rulesTargetMain(r));
  const blockers = [];
  if (!active.length) blockers.push(repo + ":NO_ACTIVE_MAIN_RULESET");
  const types = new Set();
  let required = false;
  for (const ruleSet of active) {
    if (!Array.isArray(ruleSet.bypass_actors) || ruleSet.bypass_actors.length) {
      blockers.push(repo + ":BYPASS_NOT_EMPTY_OR_UNREADABLE");
    }
    for (const rule of ruleSet.rules ?? []) {
      types.add(rule.type);
      if (rule.type === "required_status_checks" &&
          (rule.parameters?.required_status_checks ?? []).some((c) =>
            c.context === REQUIRED_CONTEXT && Number(c.integration_id) === REQUIRED_INTEGRATION_ID
          )) required = true;
    }
  }
  for (const name of ["pull_request", "deletion", "non_fast_forward"]) {
    if (!types.has(name)) blockers.push(repo + ":MISSING_" + name);
  }
  if (!required) blockers.push(repo + ":SOURCE_BOUND_REQUIRED_CHECK_MISSING");
  return blockers;
}

async function readProtection(ghToken, repo) {
  const accessToken = repo === REPOSITORY ? ghToken : null;
  const list = await api(accessToken, "GET", "/repos/" + repo + "/rulesets?per_page=100");
  if (!Array.isArray(list)) throw new Error("RULESET_LIST_UNREADABLE:" + repo);
  const details = [];
  for (const item of list) {
    if (Number.isSafeInteger(item.id)) {
      details.push(await api(accessToken, "GET", "/repos/" + repo + "/rulesets/" + item.id));
    }
  }
  return rulesetBlockers(details, repo);
}

async function assertProtection(ghToken) {
  const blockers = [
    ...await readProtection(ghToken, REPOSITORY),
    ...await readProtection(null, "berkah-pos/Berkahtigaputeri"),
  ];
  if (blockers.length) throw new Error("BLOCKED_MAIN_PROTECTION_NOT_VERIFIED:" + blockers.join(","));
}

async function findPRFiles(ghToken, number) {
  const files = [];
  for (let page = 1; ; page += 1) {
    const result = await api(ghToken, "GET",
      "/repos/" + REPOSITORY + "/pulls/" + number + "/files?per_page=100&page=" + page);
    if (!Array.isArray(result)) throw new Error("PR_FILES_RESPONSE_INVALID");
    for (const item of result) {
      if (isSafeRepositoryPath(item.filename)) files.push(item.filename);
      if (isSafeRepositoryPath(item.previous_filename)) files.push(item.previous_filename);
    }
    if (result.length < 100) break;
  }
  return [...new Set(files)].sort();
}

function expectedChecks(branch, files, allPaths = false) {
  const input = JSON.stringify({ repository: REPOSITORY, branch, files, all_paths: allPaths });
  const result = spawnSync("python3", [".github/scripts/required-ci-gate.py", "--expected-checks-json"], {
    input, encoding: "utf8", maxBuffer: 16 * 1024 * 1024,
  });
  if (result.error || result.status !== 0) {
    throw new Error("REQUIRED_CI_POLICY_FAILED:" + (result.stderr || result.error?.message || "unknown"));
  }
  const selected = JSON.parse(result.stdout);
  if (!Array.isArray(selected) || !selected.length) throw new Error("NO_APPLICABLE_REQUIRED_CI_CHECKS");
  return selected;
}

async function workflowDefinition(ghToken, item) {
  const workflow = await api(ghToken, "GET",
    "/repos/" + REPOSITORY + "/actions/workflows/" + encodeURIComponent(item.path.split("/").pop()));
  if (workflow.name !== item.name || workflow.state !== "active") {
    throw new Error("WORKFLOW_NOT_ACTIVE_OR_ID_MISMATCH:" + item.path);
  }
  const file = await api(ghToken, "GET",
    "/repos/" + REPOSITORY + "/contents/" + pathUrl(item.path) + "?ref=main");
  if (file.type !== "file" || file.encoding !== "base64") throw new Error("WORKFLOW_SOURCE_UNREADABLE");
  const text = Buffer.from(file.content.replace(/\s/g, ""), "base64").toString("utf8");
  if (!/^\s{2}workflow_dispatch\s*:/m.test(text)) throw new Error("WORKFLOW_DISPATCH_NOT_SUPPORTED:" + item.path);
  return workflow;
}

async function dispatch(ghToken, id, ref, inputs = {}) {
  await api(ghToken, "POST",
    "/repos/" + REPOSITORY + "/actions/workflows/" + id + "/dispatches",
    { ref, inputs });
}

async function dispatchCoordinator(ghToken, pr, run, resumeEvent) {
  const workflow = await workflowDefinition(ghToken, {
    name: "Android CI Auto-Repair Coordinator",
    path: COORDINATOR_WORKFLOW_PATH,
  });
  const session = createSessionId(pr.number, pr.head.sha, run.id);
  await dispatch(ghToken, workflow.id, "main", {
    pr_number: String(pr.number),
    origin_run_id: String(run.id),
    session_id: session,
    resume_head_sha: pr.head.sha,
    resume_event: resumeEvent,
  });
  return session;
}

export async function startCoordinator(event, env = process.env) {
  if (env.BTP_ANDROID_CI_AUTO_REPAIR_ENABLED !== "true" ||
      env.BTP_ANDROID_CI_AUTO_REPAIR_PROTECTION_VERIFIED !== "true") {
    return { state: "REPAIR_DISABLED_BY_DEFAULT" };
  }
  const { run } = validateUpstream(event);
  const ghToken = token(env);
  const pr = await resolvePR(ghToken, run);
  await assertProtection(ghToken);
  const session = await dispatchCoordinator(ghToken, pr, run, "pull_request");
  return { state: "COORDINATOR_DISPATCHED", pr_number: pr.number, head_sha: pr.head.sha, session_id: session };
}

async function listWorkflowRuns(ghToken, sha, eventType) {
  const runs = [];
  for (let page = 1; ; page += 1) {
    const result = await api(ghToken, "GET",
      "/repos/" + REPOSITORY + "/actions/runs?head_sha=" + sha +
      "&event=" + eventType + "&per_page=100&page=" + page);
    const batch = result.workflow_runs ?? [];
    runs.push(...batch);
    if (batch.length < 100) break;
  }
  return runs;
}

function pathOfRun(run) {
  return String(run.path ?? "").split("@", 1)[0];
}

function chooseRuns(expected, runs, pr, sha, eventType) {
  const result = new Map();
  for (const item of expected) {
    const candidates = runs.filter((r) =>
      pathOfRun(r) === item.path && r.name === item.name &&
      matchesRun(r, pr, sha, eventType)
    );
    candidates.sort((a, b) =>
      Number(b.run_number || 0) - Number(a.run_number || 0) ||
      Number(b.run_attempt || 1) - Number(a.run_attempt || 1) ||
      String(b.updated_at || "").localeCompare(String(a.updated_at || ""))
    );
    result.set(item.path, candidates[0] ?? null);
  }
  return result;
}

async function gateStatus(ghToken, sha) {
  const items = await api(ghToken, "GET",
    "/repos/" + REPOSITORY + "/commits/" + sha + "/statuses?per_page=100");
  if (!Array.isArray(items)) throw new Error("COMMIT_STATUS_UNREADABLE");
  return items.find((item) => item.context === REQUIRED_CONTEXT) ?? null;
}

async function waitForGate(ghToken, number, expected, sha, eventType, startedAt) {
  let delay = 5_000;
  while (true) {
    const pr = validatePR(
      await api(ghToken, "GET", "/repos/" + REPOSITORY + "/pulls/" + number),
      { number, sha }
    );
    const runs = await listWorkflowRuns(ghToken, sha, eventType);
    const selected = chooseRuns(expected, runs, pr, sha, eventType);
    const values = [...selected.values()];
    const complete = values.every((run) => run && run.status === "completed");
    const failed = values.filter((run) => run?.status === "completed" && run.conclusion !== "success");
    const status = await gateStatus(ghToken, sha);
    if (complete && failed.length && status?.state === "failure") {
      return { state: "failure", pr, failures: failed };
    }
    if (complete && !failed.length && status?.state === "success") return { state: "success", pr };
    if (Date.now() - startedAt >= SESSION_WINDOW_MS) return { state: "continue", pr };
    await sleep(delay);
    delay = Math.min(Math.round(delay * 1.5), 45_000);
  }
}

async function failedJobLogs(ghToken, run) {
  const jobs = [];
  for (let page = 1; ; page += 1) {
    const result = await api(ghToken, "GET",
      "/repos/" + REPOSITORY + "/actions/runs/" + run.id + "/jobs?per_page=100&page=" + page);
    jobs.push(...(result.jobs ?? []));
    if ((result.jobs ?? []).length < 100) break;
  }
  const failures = jobs.filter((job) => job.conclusion === "failure" || job.conclusion === "timed_out");
  const output = [];
  for (const job of failures) {
    const logs = execFileSync("gh", [
      "run", "view", String(run.id), "--job", String(job.id), "--log",
    ], { encoding: "utf8", maxBuffer: 128 * 1024 * 1024,
      env: { ...process.env, GH_TOKEN: ghToken } });
    output.push({
      name: job.name,
      conclusion: job.conclusion,
      logs,
      workflow_name: run.name,
      workflow_id: run.workflow_id,
      run_id: run.id,
      run_attempt: run.run_attempt,
      job_id: job.id,
      event: run.event,
    });
  }
  return output;
}

async function treeEntry(ghToken, sha, path) {
  const commit = await api(ghToken, "GET", "/repos/" + REPOSITORY + "/git/commits/" + sha);
  let treeSha = commit.tree.sha;
  const parts = path.split("/");
  for (let i = 0; i < parts.length; i += 1) {
    const tree = await api(ghToken, "GET", "/repos/" + REPOSITORY + "/git/trees/" + treeSha);
    const entry = (tree.tree ?? []).find((item) => item.path === parts[i]);
    if (!entry) return null;
    if (i < parts.length - 1) {
      if (entry.type !== "tree") throw new Error("PATH_PARENT_NOT_DIRECTORY:" + path);
      treeSha = entry.sha;
    } else {
      if (entry.type !== "blob" || !["100644", "100755"].includes(entry.mode)) {
        throw new Error("SOURCE_NOT_REGULAR_FILE:" + path);
      }
      return entry;
    }
  }
  return null;
}

async function readSource(ghToken, sha, path) {
  const entry = await treeEntry(ghToken, sha, path);
  if (!entry) return null;
  const blob = await api(ghToken, "GET", "/repos/" + REPOSITORY + "/git/blobs/" + entry.sha);
  if (blob.encoding !== "base64") throw new Error("SOURCE_ENCODING_NOT_BASE64:" + path);
  const data = Buffer.from(blob.content.replace(/\s/g, ""), "base64");
  const content = new TextDecoder("utf-8", { fatal: true }).decode(data);
  if (content.includes("\0")) throw new Error("SOURCE_FILE_CONTAINS_NUL:" + path);
  return { path, content, mode: entry.mode };
}

function logPaths(jobs) {
  const result = new Set();
  const expression = /((?:app|gradle|scripts|tools|docs|\.github)\/[A-Za-z0-9_./@+-]+\.(?:kt|kts|java|xml|gradle|properties|toml|json|yml|yaml|mjs|js|py|md|txt))/g;
  for (const job of jobs) {
    for (const match of job.logs.matchAll(expression)) {
      if (isSafeRepositoryPath(match[1])) result.add(match[1]);
    }
  }
  return [...result];
}

async function collectSources(ghToken, sha, paths) {
  const files = new Map();
  const omitted = [];
  for (const path of paths) {
    try {
      const file = await readSource(ghToken, sha, path);
      if (file) files.set(path, file);
      else omitted.push({ path, reason: "not present at exact PR head" });
    } catch (error) {
      omitted.push({ path, reason: error instanceof Error ? error.message : "read failed" });
    }
  }
  return { files, omitted };
}

function groupSources(files) {
  const groups = [];
  let group = [];
  let bytes = 0;
  for (const file of files) {
    const size = Buffer.byteLength(JSON.stringify({ path: file.path, content: file.content }), "utf8");
    if (size > SOURCE_GROUP_LIMIT) throw new Error("SOURCE_FILE_EXCEEDS_WORKER_BATCH_LIMIT:" + file.path);
    if (group.length && bytes + size > SOURCE_GROUP_LIMIT) {
      groups.push(group);
      group = [];
      bytes = 0;
    }
    group.push({ path: file.path, content: file.content });
    bytes += size;
  }
  if (group.length || !groups.length) groups.push(group);
  return groups;
}

function combineProposals(proposals) {
  const contexts = new Set();
  const patches = new Map();
  const summaries = [];
  const diagnoses = [];
  const tests = new Set();
  let nonActionable = false;
  for (const proposal of proposals) {
    if (proposal.decision === "need_context") {
      proposal.context_requests.forEach((item) => contexts.add(item));
      continue;
    }
    summaries.push(proposal.summary);
    diagnoses.push(proposal.diagnosis);
    if (proposal.decision === "non_actionable") {
      nonActionable = true;
      continue;
    }
    proposal.regression_test_plan.forEach((item) => tests.add(item));
    for (const operation of proposal.patch) {
      const previous = patches.get(operation.path);
      if (previous && JSON.stringify(previous) !== JSON.stringify(operation)) {
        throw new Error("CONFLICTING_PATCHES_FOR_PATH:" + operation.path);
      }
      patches.set(operation.path, operation);
    }
  }
  if (contexts.size) {
    return { decision: "need_context", context_requests: [...contexts],
      summary: summaries.join(" | ") || "Additional source required.",
      diagnosis: diagnoses.join("\n\n") || "Evidence incomplete." };
  }
  if (nonActionable || patches.size === 0) {
    return { decision: "non_actionable", summary: summaries.join(" | ") || "No actionable repair.",
      diagnosis: diagnoses.join("\n\n") || "No valid patch was produced." };
  }
  return {
    schema_version: 1,
    decision: "patch",
    summary: summaries.join(" | ").slice(0, 9000),
    diagnosis: diagnoses.join("\n\n").slice(0, 28000),
    patch: [...patches.values()],
    context_requests: [],
    regression_test_plan: [...tests],
  };
}

async function callWorker(payload, env) {
  if (!env.BTP_REPAIR_WORKER_URL || !env.BTP_REPAIR_HMAC_SECRET ||
      env.BTP_REPAIR_HMAC_SECRET.length < 32) throw new Error("WORKER_URL_OR_HMAC_SECRET_NOT_CONFIGURED");
  // One logical request keeps one delivery ID, timestamp, body and signature across retries.
  // If the first attempt already consumed the replay nonce, a retry receives 409 and stops:
  // never create a fresh ID that could trigger duplicate paid model inference.
  const request = {
    ...payload,
    delivery_id: "btp-" + randomUUID().replace(/-/g, ""),
    sent_at: Date.now(),
  };
  const body = JSON.stringify(request);
  if (Buffer.byteLength(body, "utf8") > WORKER_LIMIT) throw new Error("WORKER_REQUEST_TOO_LARGE");
  const signature = await signRawBody(body, env.BTP_REPAIR_HMAC_SECRET);
  let delay = 2000;
  for (let attempt = 0; attempt < 5; attempt += 1) {
    let response;
    try {
      response = await fetch(env.BTP_REPAIR_WORKER_URL.replace(/\/$/, "") + "/v1/diagnose", {
        method: "POST",
        headers: {
          "content-type": "application/json",
          "x-btp-timestamp": String(request.sent_at),
          "x-btp-delivery-id": request.delivery_id,
          "x-btp-signature": signature,
        },
        body,
        signal: AbortSignal.timeout(120000),
      });
    } catch {
      if (attempt === 4) throw new Error("WORKER_NETWORK_RETRIES_EXHAUSTED");
      await sleep(delay);
      delay = Math.min(delay * 2, 60000);
      continue;
    }
    if (response.status === 409) {
      throw new Error("WORKER_REPLAY_DETECTED_OR_PRIOR_RESPONSE_UNAVAILABLE");
    }
    if (response.status === 429 || response.status >= 500) {
      if (attempt === 4) throw new Error("WORKER_TRANSIENT_RETRIES_EXHAUSTED");
      await sleep(delay);
      delay = Math.min(delay * 2, 60000);
      continue;
    }
    if (!response.ok) throw new Error("WORKER_HTTP_" + response.status);
    const result = await response.json();
    if (result.delivery_id !== request.delivery_id) throw new Error("WORKER_DELIVERY_ID_MISMATCH");
    return validateProposal(result);
  }
  throw new Error("WORKER_RETRIES_EXHAUSTED");
}

async function analyzeFailure(ghToken, pr, runs, env) {
  const jobs = [];
  for (const run of runs) jobs.push(...await failedJobLogs(ghToken, run));
  if (!jobs.length) throw new Error("FAILED_WORKFLOW_WITHOUT_FAILED_JOB_LOGS");
  const changed = await changedFiles(ghToken, pr.number);
  const sources = await collectSources(ghToken, pr.head.sha,
    [...new Set([...changed, ...logPaths(jobs)])]);
  const requested = new Set();
  while (true) {
    const groups = groupSources([...sources.files.values()]);
    const proposals = [];
    for (const job of jobs) {
      const parts = splitTextLossless(job.logs);
      for (const part of parts) {
        for (const group of groups) {
          const payload = {
            schema_version: 1,
            delivery_id: "pending",
            sent_at: Date.now(),
            repository: { id: String(REPOSITORY_ID), full_name: REPOSITORY },
            workflow: { id: job.workflow_id, name: job.workflow_name },
            run: { id: job.run_id, attempt: job.run_attempt, event: job.event, conclusion: "failure" },
            pull_request: {
              number: pr.number,
              state: "open",
              base_ref: "main",
              head_ref: pr.head.ref,
              head_sha: pr.head.sha,
              head_repository_full_name: REPOSITORY,
            },
            failed_jobs: [{ name: job.name, conclusion: job.conclusion, logs: part }],
            source_files: group,
            source_context_omissions: sources.omitted,
          };
          proposals.push(await callWorker(redactTree(payload), env));
        }
      }
    }
    const combined = combineProposals(proposals);
    if (combined.decision !== "need_context") return combined;
    const newPaths = combined.context_requests.filter((path) =>
      isSafeRepositoryPath(path) && !sources.files.has(path) && !requested.has(path)
    );
    if (!newPaths.length) throw new Error("WORKER_CONTEXT_NO_NEW_SAFE_SOURCE");
    newPaths.forEach((path) => requested.add(path));
    const more = await collectSources(ghToken, pr.head.sha, newPaths);
    for (const [path, file] of more.files) sources.files.set(path, file);
    sources.omitted.push(...more.omitted);
  }
}

async function writePatch(ghToken, number, expectedSha, proposal, sourceFiles) {
  const base = new Map([...sourceFiles].map(([path, item]) => [path, item.content]));
  const applied = validateAndApplyPatch(proposal, base);
  const changed = applied.changed_paths.filter((path) => base.get(path) !== applied.files.get(path));
  if (!changed.length) throw new Error("PATCH_IS_NO_OP");
  let pr = validatePR(await api(ghToken, "GET", "/repos/" + REPOSITORY + "/pulls/" + number),
    { number, sha: expectedSha });
  const refPath = "/repos/" + REPOSITORY + "/git/ref/heads/" +
    pr.head.ref.split("/").map(encodeURIComponent).join("/");
  const ref = await api(ghToken, "GET", refPath);
  if (ref.object?.sha !== expectedSha) throw new Error("PR_BRANCH_MOVED");
  const parent = await api(ghToken, "GET", "/repos/" + REPOSITORY + "/git/commits/" + expectedSha);
  const tree = [];
  for (const path of changed) {
    const existing = await treeEntry(ghToken, expectedSha, path);
    const content = applied.files.get(path);
    if (content === undefined) {
      if (existing) tree.push({ path, mode: existing.mode, type: "blob", sha: null });
      continue;
    }
    const blob = await api(ghToken, "POST", "/repos/" + REPOSITORY + "/git/blobs", {
      content: Buffer.from(content, "utf8").toString("base64"),
      encoding: "base64",
    });
    tree.push({ path, mode: existing?.mode ?? "100644", type: "blob", sha: blob.sha });
  }
  if (!tree.length) throw new Error("EMPTY_PATCH_TREE");
  const nextTree = await api(ghToken, "POST", "/repos/" + REPOSITORY + "/git/trees", {
    base_tree: parent.tree.sha,
    tree,
  });
  const message = "fix(auto-repair): " + proposal.summary.replace(/[\r\n]+/g, " ").trim().slice(0, 120);
  const commit = await api(ghToken, "POST", "/repos/" + REPOSITORY + "/git/commits", {
    message, tree: nextTree.sha, parents: [expectedSha],
  });
  pr = validatePR(await api(ghToken, "GET", "/repos/" + REPOSITORY + "/pulls/" + number),
    { number, branch: pr.head.ref, sha: expectedSha });
  await assertProtection(ghToken);
  const finalPR = validatePR(
    await api(ghToken, "GET", "/repos/" + REPOSITORY + "/pulls/" + number),
    { number, branch: pr.head.ref, sha: expectedSha }
  );
  const latestRef = await api(ghToken, "GET", refPath);
  if (finalPR.head.sha !== expectedSha || latestRef.object?.sha !== expectedSha) {
    throw new Error("PR_HEAD_OR_REF_RACED_BEFORE_UPDATE");
  }
  await api(ghToken, "PATCH", refPath, { sha: commit.sha, force: false });
  return { sha: commit.sha, branch: pr.head.ref };
}

async function dispatchChecks(ghToken, pr, expected) {
  for (const item of expected) {
    const workflow = await workflowDefinition(ghToken, item);
    const inputs = item.path.endsWith("/android-ci.yml")
      ? { build_release: "false", bootstrap_signed_candidate_only: "false" }
      : {};
    await dispatch(ghToken, workflow.id, pr.head.ref, inputs);
  }
}

async function continueSession(ghToken, pr, inputs, resumeEvent) {
  const workflow = await workflowDefinition(ghToken, {
    name: "Android CI Auto-Repair Coordinator",
    path: COORDINATOR_WORKFLOW_PATH,
  });
  await dispatch(ghToken, workflow.id, "main", {
    pr_number: String(pr.number),
    origin_run_id: String(inputs.origin_run_id),
    session_id: String(inputs.session_id),
    resume_head_sha: pr.head.sha,
    resume_event: resumeEvent,
  });
}

async function repair(inputs, env = process.env) {
  assertEnabled(env);
  const ghToken = token(env);
  if (!env.BTP_REPAIR_WORKER_URL || !env.BTP_REPAIR_HMAC_SECRET ||
      env.BTP_REPAIR_HMAC_SECRET.length < 32) throw new Error("WORKER_CONFIGURATION_MISSING");
  const number = Number(inputs.pr_number);
  const originId = Number(inputs.origin_run_id);
  const resumeSha = inputs.resume_head_sha;
  const resumeEvent = inputs.resume_event;
  if (!Number.isSafeInteger(number) || !Number.isSafeInteger(originId) ||
      typeof inputs.session_id !== "string" || inputs.session_id.length < 16 ||
      !/^[0-9a-f]{40}$/i.test(resumeSha || "") ||
      !["pull_request", "workflow_dispatch"].includes(resumeEvent)) {
    throw new Error("INVALID_COORDINATOR_INPUTS");
  }
  await assertProtection(ghToken);
  const origin = await api(ghToken, "GET", "/repos/" + REPOSITORY + "/actions/runs/" + originId);
  if (origin.repository?.full_name !== REPOSITORY ||
      origin.head_repository?.full_name !== REPOSITORY ||
      origin.event !== "pull_request" || origin.conclusion !== "failure" ||
      !/^[0-9a-f]{40}$/i.test(origin.head_sha || "") ||
      typeof origin.head_branch !== "string" || !origin.head_branch ||
      !ALLOWED_WORKFLOWS.some((item) => item.id === Number(origin.workflow_id) && item.name === origin.name)) {
    throw new Error("ORIGIN_RUN_NOT_ALLOWED");
  }
  const associatedPRs = origin.pull_requests ?? [];
  if (associatedPRs.length && !associatedPRs.some((item) => Number(item.number) === number)) {
    throw new Error("ORIGIN_RUN_PULL_REQUEST_MISMATCH");
  }
  const currentPR = validatePR(
    await api(ghToken, "GET", "/repos/" + REPOSITORY + "/pulls/" + number),
    { number, branch: origin.head_branch }
  );
  if (inputs.session_id !== createSessionId(number, origin.head_sha, originId)) {
    throw new Error("REPAIR_SESSION_ORIGIN_IDENTITY_MISMATCH");
  }
  if (resumeEvent === "pull_request") {
    if (resumeSha !== origin.head_sha) throw new Error("INITIAL_SESSION_HEAD_MISMATCH");
  } else {
    const comparison = await api(ghToken, "GET",
      "/repos/" + REPOSITORY + "/compare/" + origin.head_sha + "..." + resumeSha);
    if (!["ahead", "identical"].includes(comparison.status)) {
      throw new Error("RESUME_HEAD_NOT_DESCENDED_FROM_ORIGIN");
    }
    if (currentPR.head.sha !== resumeSha) throw new Error("RESUME_HEAD_NO_LONGER_CURRENT");
  }
  let sha = resumeSha;
  let eventType = resumeEvent;
  const started = Date.now();
  while (true) {
    await assertProtection(ghToken);
    const pr = validatePR(await api(ghToken, "GET", "/repos/" + REPOSITORY + "/pulls/" + number),
      { number, sha });
    const files = await changedFiles(ghToken, number);
    const expected = expectedChecks(pr.head.ref, files, Number(pr.changed_files) > 300);
    const gate = await waitForGate(ghToken, number, expected, sha, eventType, started);
    if (gate.state === "success") return { state: "REPAIR_SESSION_SUCCESS", pr_number: number, final_head_sha: sha };
    if (gate.state === "continue") {
      await continueSession(ghToken, gate.pr, inputs, eventType);
      return { state: "SESSION_CONTINUED", pr_number: number, head_sha: sha };
    }
    const proposal = await analyzeFailure(ghToken, gate.pr, gate.failures, env);
    if (proposal.decision !== "patch") {
      return { state: "NON_ACTIONABLE", pr_number: number, head_sha: sha,
        summary: proposal.summary, diagnosis: proposal.diagnosis };
    }
    const paths = new Set([...files, ...proposal.patch.map((item) => item.path),
      ...proposal.patch.filter((item) => item.operation === "rename").map((item) => item.new_path)]);
    const source = await collectSources(ghToken, sha, [...paths]);
    const commit = await writePatch(ghToken, number, sha, proposal, source.files);
    sha = commit.sha;
    const updated = validatePR(await api(ghToken, "GET", "/repos/" + REPOSITORY + "/pulls/" + number),
      { number, branch: commit.branch, sha });
    const updatedFiles = await changedFiles(ghToken, number);
    const nextChecks = expectedChecks(updated.head.ref, updatedFiles, Number(updated.changed_files) > 300);
    await dispatchChecks(ghToken, updated, nextChecks);
    eventType = "workflow_dispatch";
    if (Date.now() - started >= SESSION_WINDOW_MS) {
      await continueSession(ghToken, updated, inputs, "workflow_dispatch");
      return { state: "SESSION_CONTINUED", pr_number: number, head_sha: sha };
    }
  }
}

export async function handleWorkflowRun(event, env = process.env) {
  if (env.BTP_ANDROID_CI_AUTO_REPAIR_ENABLED !== "true" ||
      env.BTP_ANDROID_CI_AUTO_REPAIR_PROTECTION_VERIFIED !== "true") {
    return { state: "REPAIR_DISABLED_BY_DEFAULT" };
  }
  const { run } = validateUpstream(event);
  const ghToken = token(env);
  const pr = await resolvePR(ghToken, run);
  await assertProtection(ghToken);
  const workflow = await workflowDefinition(ghToken, {
    name: "Android CI Auto-Repair Coordinator",
    path: COORDINATOR_WORKFLOW_PATH,
  });
  const session = createSessionId(pr.number, pr.head.sha, run.id);
  await dispatch(ghToken, workflow.id, "main", {
    pr_number: String(pr.number),
    origin_run_id: String(run.id),
    session_id: session,
    resume_head_sha: pr.head.sha,
    resume_event: "pull_request",
  });
  return { state: "COORDINATOR_DISPATCHED", pr_number: pr.number, head_sha: pr.head.sha, session_id: session };
}

async function main() {
  const event = JSON.parse(readFileSync(process.env.GITHUB_EVENT_PATH, "utf8"));
  const result = process.argv[2] === "start"
    ? await handleWorkflowRun(event)
    : process.argv[2] === "repair"
      ? await repair(event.inputs ?? {})
      : (() => { throw new Error("UNKNOWN_COORDINATOR_MODE"); })();
  console.log("Android CI Auto-Repair state: " + result.state);
  if (process.env.GITHUB_STEP_SUMMARY) {
    appendFileSync(process.env.GITHUB_STEP_SUMMARY, JSON.stringify(result, null, 2) + "\n");
  }
}

if (process.argv[1] && import.meta.url === pathToFileURL(process.argv[1]).href) {
  main().catch((error) => {
    console.error("Android CI Auto-Repair failed closed: " +
      (error instanceof Error ? error.message : "unknown error"));
    process.exitCode = 1;
  });
}
