import test from "node:test";
import assert from "node:assert/strict";
import { readFileSync } from "node:fs";
import {
  validateUpstream, validatePR, splitTextLossless, matchesRun, createSessionId,
  assertEnabled, isRepairEnabled, validateAttestation, ATTESTATION_MAX_AGE_MS,
  classifyWorkflowOutcomes, formatLogEvidence, measureModelInputBytes,
  verifyAttestationOwnerMerge, decodeAttestationFile, REPOSITORY, ATTESTATION_PATH,
  classifyWorkerFailureResponse, buildWorkerPauseProposal, isAllowedRepairScope,
  verifyWorkerProbeSequence, gitReferencePaths, waitForPRHead, readPRAtExpectedHead,
  isRepairWorkflowEvent, isValidRepairResumeEvent, androidCiDispatchInputs,
  isAutomaticallyResumableWorkerState, calculateWorkerPauseDelayMs, buildDiagnosticPayloads,
  buildCompleteFailureEvidence, combineProposals, buildAccumulatedSourceContext,
  prioritizeRequestedSourceFiles, buildContextRequestNoProgressResult,
  repairTaskContractForPR, buildInitialRepairSourcePaths, buildContextFollowUpLimitResult,
  canFitInferenceCallBudget, buildInferenceCallBudgetResult, MAX_INFERENCE_CALLS_PER_SESSION,
  parseSessionInferenceCallCount, attachSessionInferenceBudget, buildRepairJobLogEvidence, logPaths, buildDiagnosticBasePayload,
  buildWorkerPullRequestIdentity, ALLOWED_WORKFLOWS,
  buildRepairPauseResult,
} from "./android-ci-auto-repair-coordinator.mjs";
import { validateEnvelope as validateWorkerEnvelope } from "../../tools/android-ci-auto-repair-worker/src/protocol.mjs";

const sha = "a".repeat(40);
const prompt04PR = () => ({
  number: 247,
  state: "open",
  base: { ref: "main", repo: { full_name: REPOSITORY } },
  head: {
    ref: "feat/prompt04-update-download-preservation",
    sha: "b".repeat(40),
    repo: { full_name: REPOSITORY },
  },
});

const PROMPT04_PATHS = [
  "app/src/main/java/id/berkahtigaputeri/basicpos/data/update/AppUpdateManager.kt",
  "app/src/main/java/id/berkahtigaputeri/basicpos/data/update/UpdateIntegrity.kt",
  "app/src/test/java/id/berkahtigaputeri/basicpos/licensing/UpdateIntegrityTest.kt",
];

const pull = () => ({
  number: 73,
  state: "open",
  base: { ref: "main", repo: { full_name: "berkah-pos/btp" } },
  head: { ref: "fix/repair-cycle", sha, repo: { full_name: "berkah-pos/btp" } },
});

test("PR #247 gets the trusted Prompt 04 contract and three source files first", () => {
  const contract = repairTaskContractForPR(prompt04PR());
  assert.equal(contract.id, "PROMPT04_UPDATE_APK_REPLACEMENT_PRESERVATION");
  assert.equal(contract.acceptance_criteria.length, 6);
  assert.deepEqual(contract.required_source_paths, PROMPT04_PATHS);

  const sources = buildInitialRepairSourcePaths(
    prompt04PR(),
    ["app/src/test/java/id/berkahtigaputeri/basicpos/licensing/UpdateIntegrityTest.kt"],
    [{ logs: "e: file:///runner/app/src/main/java/id/berkahtigaputeri/basicpos/data/update/UpdateIntegrity.kt:10: Unresolved reference" }],
  );
  assert.deepEqual(sources.slice(0, 3), PROMPT04_PATHS);
  assert.equal(new Set(sources).size, sources.length);
  assert.equal(sources.includes("app/src/main/java/id/berkahtigaputeri/basicpos/data/update/UpdateIntegrity.kt"), true);
});

test("task contract is not attached to unrelated pull requests", () => {
  assert.equal(repairTaskContractForPR(pull()), null);
  assert.deepEqual(
    buildInitialRepairSourcePaths(pull(), ["app/src/main/Other.kt"], []),
    ["app/src/main/Other.kt"],
  );
});

test("Prompt 04 context is one measured initial request with the three complete source files", () => {
  const workflow = ALLOWED_WORKFLOWS.find((item) => item.id === 432452966);
  const payload = buildDiagnosticBasePayload(prompt04PR(), {
    workflow_id: workflow.id,
    workflow_name: workflow.name,
    run_id: 9001,
    run_attempt: 1,
    event: "pull_request",
    name: "Unit tests, lint, and release-bundle checks",
    conclusion: "failure",
  });
  payload.repair_session_id = "btp-247-abcdef123456-9000123456";
  payload.session_inference_call_count = 1;
  const files = PROMPT04_PATHS.map((path, index) => ({
    path,
    content: "source-file-" + index + "\n" + "x".repeat([17_300, 1_800, 4_800][index]),
  }));
  const ordered = buildInitialRepairSourcePaths(prompt04PR(), [], []);
  assert.deepEqual(ordered, PROMPT04_PATHS);
  const requests = buildDiagnosticPayloads(payload, files, [], "two exact unresolved references to promoteVerifiedDownload", 49_152);
  assert.equal(requests.length, 1);
  assert.deepEqual(requests[0].payload.source_files.map((file) => file.path), PROMPT04_PATHS);
});

test("each Prompt 04 diagnostic payload receives the next monotonic session request number", () => {
  const session = "btp-247-abcdef123456-9000123456";
  const initial = attachSessionInferenceBudget([{ delivery_id: "first" }, { delivery_id: "second" }], session, 0);
  assert.deepEqual(initial.map((item) => item.session_inference_call_count), [1, 2]);
  assert.deepEqual(initial.map((item) => item.repair_session_id), [session, session]);
  const continued = attachSessionInferenceBudget([{ delivery_id: "follow-up" }], session, 1);
  assert.equal(continued[0].session_inference_call_count, 2);
  assert.throws(() => attachSessionInferenceBudget([{}], "../unsafe-session-id", 0), /Invalid session inference metadata/);
  assert.throws(() => attachSessionInferenceBudget([{}], session, 3), /Invalid session inference metadata/);
});

test("session inference call count accepts only canonical persisted values from zero through two", () => {
  assert.equal(parseSessionInferenceCallCount("0"), 0);
  assert.equal(parseSessionInferenceCallCount("1"), 1);
  assert.equal(parseSessionInferenceCallCount("2"), 2);
  for (const invalid of ["", "00", "01", "3", "-1", "1.0", "2x", 1, null]) {
    assert.throws(() => parseSessionInferenceCallCount(invalid), /Invalid session inference call count/);
  }
});

test("PR 247 session has a hard maximum of two model requests across initial and follow-up evidence", () => {
  assert.equal(MAX_INFERENCE_CALLS_PER_SESSION, 2);
  assert.equal(canFitInferenceCallBudget(0, 1), true);
  assert.equal(canFitInferenceCallBudget(1, 1), true);
  assert.equal(canFitInferenceCallBudget(0, 2), true);
  assert.equal(canFitInferenceCallBudget(0, 3), false);
  assert.equal(canFitInferenceCallBudget(1, 2), false);
  assert.equal(canFitInferenceCallBudget(2, 1), false);

  const stopped = buildInferenceCallBudgetResult({
    inferenceCallCount: 1,
    plannedRequestCount: 2,
    inferenceInvoked: true,
  });
  assert.equal(stopped.decision, "non_actionable");
  assert.equal(stopped.reason_code, "WORKER_INFERENCE_CALL_BUDGET_EXCEEDED");
  assert.equal(stopped.inference_call_count, 1);
  assert.equal(stopped.planned_request_count, 2);
  assert.equal(stopped.max_inference_calls_per_session, 2);
  assert.deepEqual(stopped.patch, []);
  assert.doesNotMatch(JSON.stringify(stopped), /private|UpdateIntegrity/);
  assert.throws(() => canFitInferenceCallBudget(0, -1), /Invalid inference call budget/);
});

test("context follow-up ceiling stops after one additional model round without leaking requested paths", () => {
  const result = buildContextFollowUpLimitResult({
    contextRequests: ["app/src/private/Extra.kt", "app/src/private/Other.kt"],
    followUpCount: 1,
    inferenceInvoked: true,
  });
  assert.equal(result.decision, "non_actionable");
  assert.equal(result.reason_code, "WORKER_CONTEXT_FOLLOWUP_LIMIT_REACHED");
  assert.equal(result.context_follow_up_count, 1);
  assert.equal(result.context_request_count, 2);
  assert.equal(result.inference_invoked, true);
  assert.deepEqual(result.patch, []);
  assert.doesNotMatch(JSON.stringify(result), /private|Extra\.kt|Other\.kt/);
});

test("prioritizes a requested source file before ordinary context files without dropping sources", () => {
  const files = [
    { path: "app/src/A.kt", content: "class A" },
    { path: "app/src/B.kt", content: "class B" },
    { path: "app/src/C.kt", content: "class C" },
  ];
  const ordered = prioritizeRequestedSourceFiles(files, ["app/src/C.kt", "../unsafe.kt"]);
  assert.deepEqual(ordered.map((file) => file.path), [
    "app/src/C.kt", "app/src/A.kt", "app/src/B.kt",
  ]);
  assert.deepEqual(ordered.map((file) => file.content), ["class C", "class A", "class B"]);
  assert.equal(prioritizeRequestedSourceFiles(ordered, ["app/src/C.kt"]).length, 3);
});

test("prioritized context reaches the first measured source batch", () => {
  const workflow = ALLOWED_WORKFLOWS.find((item) => item.id === 432452966);
  const base = buildDiagnosticBasePayload(pull(), {
    workflow_id: workflow.id,
    workflow_name: workflow.name,
    run_id: 9001,
    run_attempt: 1,
    event: "pull_request",
    name: "Unit tests, lint, and release-bundle checks",
    conclusion: "failure",
  });
  const files = Array.from({ length: 8 }, (_, index) => ({
    path: `app/src/Context${index}.kt`,
    content: "class Context" + index + " { val body = \"" + "x".repeat(2400) + "\" }",
  }));
  const ordered = prioritizeRequestedSourceFiles(files, ["app/src/Context7.kt"]);
  const requests = buildDiagnosticPayloads(base, ordered, [], "failed test evidence", 12_000);
  const firstBatch = requests.find((request) => request.source_batch === 0);
  assert.ok(firstBatch);
  assert.ok(firstBatch.payload.source_files.some((file) => file.path === "app/src/Context7.kt"));
  const allBatchFiles = new Map();
  for (const request of requests) {
    for (const file of request.payload.source_files) allBatchFiles.set(file.path, file.content);
  }
  assert.equal(allBatchFiles.size, files.length);
  for (const file of files) assert.equal(allBatchFiles.get(file.path), file.content);
});

test("repeated or unavailable context requests stop safely without exposing repository paths", () => {
  const sources = {
    files: new Map([["app/src/A.kt", { path: "app/src/A.kt", content: "class A" }]]),
    omitted: [{ path: "app/src/Missing.kt", reason: "not present at exact PR head" }],
  };
  const repeated = buildContextRequestNoProgressResult({
    contextRequests: ["app/src/A.kt"],
    requestedPaths: ["app/src/A.kt"],
    sources,
    inferenceInvoked: true,
  });
  assert.equal(repeated.decision, "non_actionable");
  assert.equal(repeated.reason_code, "WORKER_CONTEXT_NO_NEW_SAFE_SOURCE");
  assert.equal(repeated.inference_invoked, true);
  assert.equal(repeated.repeated_context_request_count, 1);
  assert.equal(repeated.available_source_count, 1);
  assert.doesNotMatch(JSON.stringify(repeated), /app\/src/);

  const unavailable = buildContextRequestNoProgressResult({
    contextRequests: ["app/src/Missing.kt"],
    requestedPaths: ["app/src/Missing.kt"],
    sources,
    inferenceInvoked: true,
  });
  assert.equal(unavailable.reason_code, "WORKER_CONTEXT_SOURCE_UNAVAILABLE");
  assert.equal(unavailable.unavailable_context_request_count, 1);
  assert.doesNotMatch(JSON.stringify(unavailable), /Missing\.kt/);
});

test("trusted Prompt 04 acceptance contract is included in the signed diagnostic payload", () => {
  const workflow = ALLOWED_WORKFLOWS.find((item) => item.id === 432452966);
  const payload = buildDiagnosticBasePayload(prompt04PR(), {
    workflow_id: workflow.id,
    workflow_name: workflow.name,
    run_id: 9001,
    run_attempt: 1,
    event: "pull_request",
    name: "Unit tests, lint, and release-bundle checks",
    conclusion: "failure",
  });
  payload.repair_session_id = "btp-247-abcdef123456-9000123456";
  payload.session_inference_call_count = 1;

  assert.equal(payload.repair_contract.id, "PROMPT04_UPDATE_APK_REPLACEMENT_PRESERVATION");
  assert.match(payload.repair_contract.acceptance_criteria.join("\n"), /byte-identical/);
  assert.deepEqual(payload.repair_contract.required_source_paths, PROMPT04_PATHS);
  assert.equal(
    validateWorkerEnvelope(payload, {
      repositoryId: "1474087252",
      repositoryName: REPOSITORY,
      workflows: ALLOWED_WORKFLOWS,
    }),
    payload,
  );
});

test("Prompt 04 evidence retains compiler errors and build conclusion without shipping low-signal log noise", () => {
  const noise = Array.from({ length: 1500 }, (_, index) => "Gradle download progress noise " + index).join("\n");
  const raw = [
    noise,
    "e: file:///home/runner/work/btp/btp/app/src/test/java/id/berkahtigaputeri/basicpos/licensing/UpdateIntegrityTest.kt:48:44 Unresolved reference 'promoteVerifiedDownload'.",
    "e: file:///home/runner/work/btp/btp/app/src/test/java/id/berkahtigaputeri/basicpos/licensing/UpdateIntegrityTest.kt:73:44 Unresolved reference 'promoteVerifiedDownload'.",
    "> Task :app:testDebugUnitTest FAILED",
    "FAILURE: Build failed with an exception.",
    "BUILD FAILED in 3m 5s",
  ].join("\n");
  const focused = buildRepairJobLogEvidence(prompt04PR(), raw);
  assert.match(focused, /UpdateIntegrityTest.kt:48:44 Unresolved reference/);
  assert.match(focused, /UpdateIntegrityTest.kt:73:44 Unresolved reference/);
  assert.match(focused, /Task :app:testDebugUnitTest FAILED/);
  assert.match(focused, /BUILD FAILED/);
  assert.doesNotMatch(focused, /Gradle download progress noise/);
  assert.doesNotMatch(focused, /file:\/\/\/home\/runner\/work\/btp\/btp/);
  assert.ok(focused.length < 3000);
  assert.equal(buildRepairJobLogEvidence(pull(), raw), raw);
});

test("coordinator diagnostic payload is validated by the Worker’s shared envelope contract", () => {
  const workflow = ALLOWED_WORKFLOWS.find((item) => item.id === 432452966);
  const payload = buildDiagnosticBasePayload(pull(), {
    workflow_id: workflow.id,
    workflow_name: workflow.name,
    run_id: 9001,
    run_attempt: 1,
    event: "pull_request",
    name: "Unit tests, lint, and release-bundle checks",
    conclusion: "failure",
  });

  assert.deepEqual(payload.pull_request, buildWorkerPullRequestIdentity(pull()));
  assert.equal(payload.pull_request.base_repository_full_name, "berkah-pos/btp");
  assert.equal(
    validateWorkerEnvelope(payload, {
      repositoryId: "1474087252",
      repositoryName: REPOSITORY,
      workflows: ALLOWED_WORKFLOWS,
    }),
    payload,
  );
});
const event = (workflowId = 432452966, name = "Android CI", eventType = "pull_request") => ({
  repository: { full_name: "berkah-pos/btp" },
  workflow_run: {
    id: 9001, run_attempt: 1, event: eventType, conclusion: "failure",
    workflow_id: workflowId, name, head_sha: sha, head_branch: "fix/repair-cycle",
    repository: { full_name: "berkah-pos/btp" },
    head_repository: { full_name: "berkah-pos/btp" },
    pull_requests: [{ number: 73 }],
  },
});

test("provider capacity and throttle honor long Retry-After values without a fixed day ceiling", () => {
  assert.equal(calculateWorkerPauseDelayMs("PENDING_PROVIDER_CAPACITY", 0, null, () => 0.5), 15_000);
  assert.equal(calculateWorkerPauseDelayMs("PENDING_PROVIDER_CAPACITY", 0, 90, () => 0.5), 90_000);
  assert.equal(calculateWorkerPauseDelayMs("PENDING_PROVIDER_CAPACITY", 0, 86400, () => 0.5), 24 * 60 * 60 * 1000);
  assert.equal(calculateWorkerPauseDelayMs("PENDING_PROVIDER_CAPACITY", 0, 172800, () => 0.5), 48 * 60 * 60 * 1000);
  assert.equal(calculateWorkerPauseDelayMs("PENDING_PROVIDER_CAPACITY", 0, 2592000, () => 0.5), 30 * 24 * 60 * 60 * 1000);
  const httpDate = new Date(Date.now() + 48 * 60 * 60 * 1000).toUTCString();
  assert.ok(calculateWorkerPauseDelayMs("PENDING_PROVIDER_CAPACITY", 0, httpDate, () => 0.5) >= 48 * 60 * 60 * 1000 - 1000);
  assert.equal(calculateWorkerPauseDelayMs("PENDING_PROVIDER_THROTTLE", 1, null, () => 0.5), 22_500);
  assert.ok(calculateWorkerPauseDelayMs("PENDING_PROVIDER_CAPACITY", 99, null, () => 1) <= 15 * 60 * 1000);
});

test("daily quota uses slower availability rechecks and never exceeds four hours", () => {
  assert.equal(calculateWorkerPauseDelayMs("PENDING_QUOTA", 0, null, () => 0.5), 15 * 60 * 1000);
  const later = calculateWorkerPauseDelayMs("PENDING_QUOTA", 4, null, () => 0.5);
  assert.ok(later > 15 * 60 * 1000);
  assert.ok(later <= 4 * 60 * 60 * 1000);
  assert.equal(isAutomaticallyResumableWorkerState("PENDING_QUOTA"), true);
  assert.equal(isAutomaticallyResumableWorkerState("PENDING_PROVIDER_CAPACITY"), true);
  assert.equal(isAutomaticallyResumableWorkerState("PENDING_PROVIDER_THROTTLE"), true);
  assert.equal(isAutomaticallyResumableWorkerState("PENDING_REPLAY_GUARD_UNAVAILABLE"), true);
  assert.equal(isAutomaticallyResumableWorkerState("BLOCKED_AI_RESPONSE_INVALID"), false);
  assert.equal(isAutomaticallyResumableWorkerState("BLOCKED_MODEL_REQUIRES_PAID_PLAN"), false);
});

test("worker pause retry schedule rejects invalid count and jitter inputs", () => {
  assert.throws(() => calculateWorkerPauseDelayMs("PENDING_QUOTA", -1), /Invalid automatic Worker retry/);
  assert.throws(() => calculateWorkerPauseDelayMs("PENDING_PROVIDER_CAPACITY", 0, null, () => 2), /jitter source/);
});

test("GitHub reference reads use singular git/ref and updates use plural git/refs", () => {
  assert.deepEqual(
    gitReferencePaths(REPOSITORY, "auto-repair-canary/real-cycle-01"),
    {
      read: "/repos/berkah-pos/btp/git/ref/heads/auto-repair-canary/real-cycle-01",
      update: "/repos/berkah-pos/btp/git/refs/heads/auto-repair-canary/real-cycle-01",
    },
  );
  assert.deepEqual(
    gitReferencePaths(REPOSITORY, "fix/repair-cycle"),
    {
      read: "/repos/berkah-pos/btp/git/ref/heads/fix/repair-cycle",
      update: "/repos/berkah-pos/btp/git/refs/heads/fix/repair-cycle",
    },
  );
  assert.throws(() => gitReferencePaths(REPOSITORY, "auto-repair-canary//bad"), /Invalid Git reference/);
});

test("waits for the PR API view to catch up while the Git ref already has the repair commit", async () => {
  const updatedSha = "b".repeat(40);
  const oldPR = pull();
  const newPR = { ...pull(), head: { ...pull().head, sha: updatedSha } };
  let prReads = 0;
  let refReads = 0;
  const request = async (_token, method, path) => {
    if (method === "GET" && path === "/repos/" + REPOSITORY + "/pulls/73") {
      prReads += 1;
      return prReads === 1 ? oldPR : newPR;
    }
    if (method === "GET" && path === gitReferencePaths(REPOSITORY, "fix/repair-cycle").read) {
      refReads += 1;
      return { object: { sha: updatedSha } };
    }
    throw new Error("Unexpected GitHub API request: " + method + " " + path);
  };
  const current = await waitForPRHead(
    "test-token", 73, "fix/repair-cycle", updatedSha, request, async () => {},
  );
  assert.equal(current.head.sha, updatedSha);
  assert.equal(prReads, 2);
  assert.equal(refReads, 1);
});

test("fails closed when the PR branch ref has genuinely moved to another commit", async () => {
  const updatedSha = "b".repeat(40);
  const competingSha = "c".repeat(40);
  const request = async (_token, method, path) => {
    if (method === "GET" && path === "/repos/" + REPOSITORY + "/pulls/73") return pull();
    if (method === "GET" && path === gitReferencePaths(REPOSITORY, "fix/repair-cycle").read) {
      return { object: { sha: competingSha } };
    }
    throw new Error("Unexpected GitHub API request: " + method + " " + path);
  };
  await assert.rejects(
    waitForPRHead("test-token", 73, "fix/repair-cycle", updatedSha, request, async () => {}),
    /PR_HEAD_CHANGED/,
  );
});

test("only the original PR failure starts a coordinator; dispatched CI stays in the same session", () => {
  assert.equal(validateUpstream(event()).run.event, "pull_request");
  const dispatched = event(432452966, "Android CI", "workflow_dispatch").workflow_run;
  dispatched.pull_requests = [];
  assert.throws(
    () => validateUpstream({ repository: { full_name: REPOSITORY }, workflow_run: dispatched }),
    /EVENT_OR_CONCLUSION/,
  );
  assert.equal(isRepairWorkflowEvent("pull_request"), true);
  assert.equal(isRepairWorkflowEvent("workflow_dispatch"), false);
  assert.equal(isRepairWorkflowEvent("push"), false);
  assert.equal(
    matchesRun(dispatched, { ...pull(), head: { ...pull().head, sha } }, sha, "workflow_dispatch"),
    true,
  );
  assert.throws(() => validateUpstream(event(432452966, "Android CI", "push")), /EVENT/);
});

test("PR-origin sessions may resume after explicitly dispatched CI, but dispatched runs cannot create new sessions", () => {
  assert.equal(isValidRepairResumeEvent("pull_request", "pull_request"), true);
  assert.equal(isValidRepairResumeEvent("pull_request", "workflow_dispatch"), true);
  assert.equal(isValidRepairResumeEvent("workflow_dispatch", "workflow_dispatch"), false);
  assert.equal(isValidRepairResumeEvent("workflow_dispatch", "pull_request"), false);
  assert.equal(isValidRepairResumeEvent("push", "workflow_dispatch"), false);
});

test("Android CI repair dispatch explicitly disables every release input", () => {
  assert.deepEqual(androidCiDispatchInputs(".github/workflows/android-ci.yml"), {
    build_release: "false",
    bootstrap_signed_candidate_only: "false",
    acknowledge_public_candidate_artifact: "false",
    approved_commit_sha: "",
    production_version_code: "",
  });
  assert.deepEqual(androidCiDispatchInputs(".github/workflows/room-migration-tests.yml"), {});
});
test("accepts exact allowlisted Android CI and Room workflow identities", () => {
  assert.equal(validateUpstream(event()).workflow.id, 432452966);
  assert.equal(
    validateUpstream(event(432668438, "POS and Room v1 to v8 Instrumentation Tests")).workflow.id,
    432668438,
  );
});

test("rejects fork, push, successful run and unlisted workflow identity", () => {
  const fork = event();
  fork.workflow_run.head_repository.full_name = "fork-owner/btp";
  assert.throws(() => validateUpstream(fork), /REPOSITORY/);
  const push = event();
  push.workflow_run.event = "push";
  assert.throws(() => validateUpstream(push), /EVENT/);
  const success = event();
  success.workflow_run.conclusion = "success";
  assert.throws(() => validateUpstream(success), /EVENT/);
  assert.throws(() => validateUpstream(event(432452967, "Android CI")), /IDENTITY/);
});

test("requires an open same-repository PR targeting main at exact branch/head", () => {
  assert.equal(validatePR(pull(), { number: 73, branch: "fix/repair-cycle", sha }).number, 73);
  const fork = pull();
  fork.head.repo.full_name = "fork-owner/btp";
  assert.throws(() => validatePR(fork), /INELIGIBLE/);
  const closed = pull();
  closed.state = "closed";
  assert.throws(() => validatePR(closed), /INELIGIBLE/);
  const wrongBase = pull();
  wrongBase.base.ref = "release";
  assert.throws(() => validatePR(wrongBase), /INELIGIBLE/);
  assert.throws(() => validatePR(pull(), { sha: "b".repeat(40) }), /HEAD_CHANGED/);
});

test("repair session identity binds the exact PR, initial head and failed run", () => {
  const id = createSessionId(73, sha, 9001);
  assert.equal(id, "btp-73-" + sha.slice(0, 12) + "-9001");
  assert.equal(createSessionId(73, sha, 9001), id);
  assert.notEqual(createSessionId(74, sha, 9001), id);
  assert.notEqual(createSessionId(73, "b".repeat(40), 9001), id);
  assert.notEqual(createSessionId(73, sha, 9002), id);
  assert.throws(() => createSessionId(73, "bad", 9001), /Invalid/);
});

test("reconciles a stale PR API response after the repaired branch ref is already current", async () => {
  const expectedSha = "b".repeat(40);
  const oldPR = pull();
  const newPR = { ...oldPR, head: { ...oldPR.head, sha: expectedSha } };
  let prReads = 0;
  let refReads = 0;
  const request = async (_token, method, path) => {
    if (method === "GET" && path === "/repos/" + REPOSITORY + "/pulls/73") {
      prReads += 1;
      return prReads < 3 ? oldPR : newPR;
    }
    if (method === "GET" && path === gitReferencePaths(REPOSITORY, "fix/repair-cycle").read) {
      refReads += 1;
      return { object: { sha: expectedSha } };
    }
    throw new Error("Unexpected GitHub API request: " + method + " " + path);
  };
  const result = await readPRAtExpectedHead("test-token", 73, expectedSha, request, async () => {});
  assert.equal(result.pr.head.sha, expectedSha);
  assert.equal(result.superseded, undefined);
  assert.equal(prReads, 3);
  assert.equal(refReads, 1);
});

test("only classifies a genuine branch-ref advance as superseding the current repair", async () => {
  const expectedSha = "b".repeat(40);
  const competingSha = "c".repeat(40);
  let refReads = 0;
  const request = async (_token, method, path) => {
    if (method === "GET" && path === "/repos/" + REPOSITORY + "/pulls/73") return pull();
    if (method === "GET" && path === gitReferencePaths(REPOSITORY, "fix/repair-cycle").read) {
      refReads += 1;
      return { object: { sha: competingSha } };
    }
    throw new Error("Unexpected GitHub API request: " + method + " " + path);
  };
  const result = await readPRAtExpectedHead("test-token", 73, expectedSha, request, async () => {});
  assert.equal(result.superseded, true);
  assert.equal(result.current_head_sha, competingSha);
  assert.equal(refReads, 2);
});

test("complete failure evidence retains the full redacted job log before lossless batching", () => {
  const first = "FIRST-LOG-LINE";
  const last = "LAST-LOG-LINE";
  const rawToken = "ghp_" + "A".repeat(36);
  const log = [first, "middle diagnostic " + "x".repeat(12_000),
    "Authorization: Bearer private-bearer-value",
    "api_key=" + rawToken, last].join("\n");
  const evidence = buildCompleteFailureEvidence("diff marker", log);
  assert.ok(evidence.includes("diff marker"));
  assert.ok(evidence.includes(first));
  assert.ok(evidence.includes(last));
  assert.ok(evidence.indexOf(first) < evidence.indexOf(last));
  assert.doesNotMatch(evidence, /private-bearer-value|ghp_A{36}/);
  assert.ok(evidence.includes("Authorization:"));
  assert.match(evidence, /api_key=\[REDACTED\]/i);
});

test("diagnostic batching preserves every source file and every log byte beyond former file and byte ceilings", () => {
  const base = {
    schema_version: 1,
    delivery_id: "pending",
    sent_at: 1798453924000,
    repository: { id: "1474087252", full_name: REPOSITORY },
    workflow: { id: 432452966, name: "Android CI" },
    run: { id: 9001, attempt: 1, event: "pull_request", conclusion: "failure" },
    pull_request: {
      number: 73, state: "open", base_ref: "main", head_ref: "fix/repair-cycle",
      head_sha: sha, head_repository_full_name: REPOSITORY,
    },
    failed_jobs: [{ name: "unit tests", conclusion: "failure", logs: "" }],
    source_files: [],
    source_context_omissions: [],
  };
  const files = Array.from({ length: 27 }, (_, index) => ({
    path: "app/src/main/Source" + index + ".kt",
    content: "class Source" + index + " { val payload = \"" + "x".repeat(1800) + "\" }",
  }));
  const logs = Array.from({ length: 900 }, (_, index) => "diagnostic-line-" + index).join("\n");
  const requests = buildDiagnosticPayloads(base, files, [], logs, 12_000);
  assert.ok(requests.length > 2);
  for (const request of requests) {
    assert.ok(measureModelInputBytes(request.payload) <= 12_000);
  }

  const sourceRequests = new Map();
  for (const request of requests) {
    if (!sourceRequests.has(request.source_batch)) sourceRequests.set(request.source_batch, request.payload.source_files);
  }
  const actualFiles = [...sourceRequests.values()].flat();
  assert.equal(actualFiles.length, files.length);
  assert.deepEqual(actualFiles.map((file) => file.path).sort(), files.map((file) => file.path).sort());
  for (const file of files) {
    assert.equal(actualFiles.find((item) => item.path === file.path).content, file.content);
  }

  const firstLogBatch = requests.filter((request) =>
    request.source_batch === 0 && request.log_text.length > 0
  ).sort((left, right) => left.log_offset - right.log_offset);
  assert.ok(firstLogBatch.length > 1);
  assert.equal(firstLogBatch.map((request) => request.log_text).join(""), logs);
});

test("log source discovery ignores incidental workflow, artifact and warning path mentions", () => {
  const jobs = [{
    logs: [
      "Checked .github/workflows/android-ci.yml: 4 jobs, 21 pinned Action references",
      "w: file:///home/runner/work/btp/btp/app/src/main/java/id/berkahtigaputeri/basicpos/ui/cashier/CashierScreen.kt:834:89 Condition is always true.",
      "gradle/verification-metadata.xml",
      "e: file:///home/runner/work/btp/btp/app/src/main/java/id/berkahtigaputeri/basicpos/canary/AutoRepairCanary.kt:9:20 Unresolved reference",
      "app/src/main/java/id/berkahtigaputeri/basicpos/canary/AutoRepairCanary.kt:9: Error: unresolved reference",
      "Artifact upload path: app/src/main/java/id/berkahtigaputeri/basicpos/ui/settings/SettingsScreen.kt",
    ].join("\n"),
  }];
  assert.deepEqual(logPaths(jobs), [
    "app/src/main/java/id/berkahtigaputeri/basicpos/canary/AutoRepairCanary.kt",
  ]);
});
test("diagnostic batching reports a single item larger than the actual Worker request budget", () => {
  const base = {
    schema_version: 1,
    delivery_id: "pending",
    sent_at: 1798453924000,
    repository: { id: "1474087252", full_name: REPOSITORY },
    workflow: { id: 432452966, name: "Android CI" },
    run: { id: 9001, attempt: 1, event: "pull_request", conclusion: "failure" },
    pull_request: {
      number: 73, state: "open", base_ref: "main", head_ref: "fix/repair-cycle",
      head_sha: sha, head_repository_full_name: REPOSITORY,
    },
    failed_jobs: [{ name: "unit tests", conclusion: "failure", logs: "" }],
    source_files: [],
    source_context_omissions: [],
  };
  assert.throws(
    () => buildDiagnosticPayloads(base, [{
      path: "app/src/Large.kt", content: "x".repeat(5000),
    }], [], "failure", 2048),
    (error) => error instanceof Error &&
      error.message.startsWith("WORKER_EVIDENCE_ITEM_EXCEEDS_REQUEST_BUDGET:source:app/src/Large.kt:"),
  );
});

test("default failure evidence preserves complete unmarked logs rather than a fixed tail excerpt", () => {
  const input = "line-" + "x".repeat(100) + "\\n" + Array.from({ length: 800 }, (_, index) => "ordinary-log-line-" + index).join("\\n");
  const evidence = formatLogEvidence(input);
  assert.ok(evidence.includes("ordinary-log-line-0"));
  assert.ok(evidence.includes("ordinary-log-line-799"));
  assert.ok(evidence.includes("complete log evidence follows"));
});

test("default failure evidence retains head, high-signal failure and tail sections", () => {
  const input = ["FIRST-LOG-LINE", ...Array.from({ length: 200 }, (_, index) => "noise-" + index),
    "AutoRepairCanaryTest > stateReportsReady FAILED",
    ...Array.from({ length: 200 }, (_, index) => "tail-noise-" + index),
    "LAST-LOG-LINE"].join("\\n");
  const evidence = formatLogEvidence(input);
  assert.ok(evidence.includes("FIRST-LOG-LINE"));
  assert.ok(evidence.includes("AutoRepairCanaryTest > stateReportsReady FAILED"));
  assert.ok(evidence.includes("LAST-LOG-LINE"));
});

test("log chunking preserves all long Unicode text without truncation", () => {
  const input = "first line\n" + "λ😀".repeat(2000) + "\nlast line";
  const parts = splitTextLossless(input, 113);
  assert.ok(parts.length > 1);
  assert.equal(parts.join(""), input);
});

test("workflow_dispatch run correlates only to exact same-repository PR branch/head", () => {
  const pr = pull();
  const run = {
    event: "workflow_dispatch", head_sha: sha, head_branch: "fix/repair-cycle",
    repository: { full_name: "berkah-pos/btp" },
    head_repository: { full_name: "berkah-pos/btp" }, pull_requests: [],
  };
  assert.equal(matchesRun(run, pr, sha, "workflow_dispatch"), true);
  assert.equal(matchesRun({ ...run, head_sha: "b".repeat(40) }, pr, sha, "workflow_dispatch"), false);
  assert.equal(matchesRun({ ...run, head_branch: "other" }, pr, sha, "workflow_dispatch"), false);
  assert.equal(matchesRun({ ...run, event: "push" }, pr, sha, "workflow_dispatch"), false);
  assert.equal(matchesRun({ ...run, head_repository: { full_name: "fork-owner/btp" } },
    pr, sha, "workflow_dispatch"), false);
});


test("repair enablement requires both explicit flags", () => {
  assert.equal(isRepairEnabled({}), false);
  assert.throws(() => assertEnabled({}), /REPAIR_DISABLED_BY_DEFAULT/);
  assert.throws(() => assertEnabled({ BTP_ANDROID_CI_AUTO_REPAIR_ENABLED: "true" }), /MAIN_PROTECTION_NOT_VERIFIED/);
  const env = {
    BTP_ANDROID_CI_AUTO_REPAIR_ENABLED: "true",
    BTP_ANDROID_CI_AUTO_REPAIR_PROTECTION_VERIFIED: "true",
  };
  assert.equal(isRepairEnabled(env), true);
  assert.doesNotThrow(() => assertEnabled(env));
});

function protectionAttestation(now) {
  const ruleset = (repository, id) => ({
    repository,
    id,
    name: "BERKAH POS - Protect main",
    target: "branch",
    source_type: "Repository",
    enforcement: "active",
    default_branch: "main",
    ref_name_include: ["~DEFAULT_BRANCH"],
    ref_name_exclude: [],
    required_rule_types: ["deletion", "non_fast_forward", "pull_request", "required_status_checks"],
    required_approving_review_count: 0,
    required_status_checks: [{
      context: "BERKAH POS Required CI Gate",
      integration_id: 15368,
    }],
    bypass_actors_empty: true,
    current_user_can_bypass: "never",
  });
  return {
    schema_version: 2,
    repository: "berkah-pos/btp",
    checked_at: new Date(now).toISOString(),
    owner: "Andisatriawan",
    evidence_url: "https://github.com/berkah-pos/Berkahtigaputeri/issues/134#issuecomment-8209141936",
    rulesets: [
      ruleset("berkah-pos/btp", 30666344),
      ruleset("berkah-pos/Berkahtigaputeri", 30667929),
    ],
  };
}

test("full owner attestation binds active main rulesets and all required protections in both repositories", () => {
  const now = Date.parse("2026-12-30T03:52:24.000Z");
  const record = protectionAttestation(now);
  assert.deepEqual(validateAttestation(record, now), []);

  assert.ok(validateAttestation({ ...record, rulesets: [record.rulesets[0]] }, now)
    .includes("ATTESTATION_RULESETS_MISSING"));
  assert.ok(validateAttestation({ ...record, rulesets: [
    record.rulesets[0],
    { ...record.rulesets[1], id: 99 },
  ] }, now).some((item) => item.startsWith("ATTESTATION_RULESET_IDENTITY_MISMATCH:")));
});

test("full owner attestation fails closed when any required rule or bypass safeguard is missing", () => {
  const now = Date.parse("2026-12-30T03:52:24.000Z");
  const record = protectionAttestation(now);
  const btp = record.rulesets[0];

  assert.ok(validateAttestation({ ...record, rulesets: [
    { ...btp, enforcement: "disabled" }, record.rulesets[1],
  ] }, now).includes("ATTESTATION_RULESET_NOT_ACTIVE:berkah-pos/btp#30666344"));
  assert.ok(validateAttestation({ ...record, rulesets: [
    { ...btp, ref_name_include: ["refs/heads/release"] }, record.rulesets[1],
  ] }, now).includes("ATTESTATION_RULESET_SCOPE_INVALID:berkah-pos/btp#30666344"));
  assert.ok(validateAttestation({ ...record, rulesets: [
    { ...btp, required_rule_types: ["pull_request", "required_status_checks"] }, record.rulesets[1],
  ] }, now).includes("ATTESTATION_RULE_TYPE_MISSING:berkah-pos/btp#30666344:deletion"));
  assert.ok(validateAttestation({ ...record, rulesets: [
    { ...btp, required_status_checks: [] }, record.rulesets[1],
  ] }, now).includes("ATTESTATION_REQUIRED_STATUS_CHECK_MISSING:berkah-pos/btp#30666344"));
  assert.ok(validateAttestation({ ...record, rulesets: [
    { ...btp, bypass_actors_empty: false }, record.rulesets[1],
  ] }, now).includes("ATTESTATION_BYPASS_NOT_EMPTY:berkah-pos/btp#30666344"));
  assert.ok(validateAttestation({ ...record, rulesets: [
    { ...btp, current_user_can_bypass: "always" }, record.rulesets[1],
  ] }, now).includes("ATTESTATION_CURRENT_USER_BYPASS_ALLOWED:berkah-pos/btp#30666344"));
});

test("attestation expires and rejects malformed timestamp, future time, wrong owner and unrelated evidence", () => {
  const now = Date.parse("2026-12-30T03:52:24.000Z");
  const record = protectionAttestation(now);
  assert.ok(validateAttestation({
    ...record,
    checked_at: new Date(now - ATTESTATION_MAX_AGE_MS - 1).toISOString(),
  }, now).includes("ATTESTATION_STALE"));
  assert.ok(validateAttestation(null, now).includes("ATTESTATION_UNREADABLE"));
  assert.ok(validateAttestation({ ...record, checked_at: "not-a-date" }, now)
    .includes("ATTESTATION_TIMESTAMP_INVALID"));
  assert.ok(validateAttestation({
    ...record,
    checked_at: new Date(now + 6 * 60 * 1000).toISOString(),
  }, now).includes("ATTESTATION_TIMESTAMP_IN_FUTURE"));
  assert.ok(validateAttestation({ ...record, owner: "other-user" }, now)
    .includes("ATTESTATION_OWNER_MISMATCH"));
  assert.ok(validateAttestation({ ...record, evidence_url: "https://example.com" }, now)
    .includes("ATTESTATION_EVIDENCE_REFERENCE_INVALID"));
});
test("cancelled workflow runs are separate from failures", () => {
  const result = classifyWorkflowOutcomes([
    { status: "completed", conclusion: "success" },
    { status: "completed", conclusion: "cancelled", id: 10 },
  ]);
  assert.equal(result.failed.length, 0);
  assert.equal(result.cancelled.length, 1);
  assert.equal(result.other.length, 0);
});

test("mixed cancelled and failed runs diagnose only actual failure outcomes", () => {
  const result = classifyWorkflowOutcomes([
    { status: "completed", conclusion: "cancelled", id: 10 },
    { status: "completed", conclusion: "failure", id: 11 },
    { status: "completed", conclusion: "timed_out", id: 12 },
  ]);
  assert.deepEqual(result.failed.map((item) => item.id), [11, 12]);
  assert.deepEqual(result.cancelled.map((item) => item.id), [10]);
});

test("failure log evidence is condensed to a bounded set of diagnostic windows", () => {
  const noise = Array.from({ length: 5000 }, (_, index) =>
    "2026-12-30T00:00:00Z artifact upload path app/src/test/UnrelatedArtifact" + index + ".kt"
  ).join("\n");
  const failure = [
    "> Task :app:testDebugUnitTest",
    "AutoRepairCanaryTest > stateReportsReady FAILED",
    "    org.junit.ComparisonFailure at AutoRepairCanaryTest.kt:9",
    "382 tests completed, 1 failed",
    "> Task :app:testDebugUnitTest FAILED",
    "FAILURE: Build failed with an exception.",
    "* What went wrong:",
    "Execution failed for task ':app:testDebugUnitTest'.",
    "> There were failing tests. See the report at app/build/reports/tests/testDebugUnitTest/index.html",
    "BUILD FAILED in 3m 20s",
  ].join("\n");
  const input = noise + "\n" + failure + "\n" + noise;
  const evidence = formatLogEvidence(input, 10_000);

  assert.ok(Buffer.byteLength(evidence, "utf8") <= 10_000);
  assert.match(evidence, /AutoRepairCanaryTest > stateReportsReady FAILED/);
  assert.match(evidence, /org\.junit\.ComparisonFailure/);
  assert.match(evidence, /Execution failed for task ':app:testDebugUnitTest'/);
  assert.match(evidence, /BUILD FAILED/);
  assert.doesNotMatch(evidence, /UnrelatedArtifact2500/);
});

test("failure evidence without known markers uses a bounded final excerpt", () => {
  const input = "setup output\n".repeat(6000) + "last diagnostic line";
  const evidence = formatLogEvidence(input, 4_000);
  assert.ok(Buffer.byteLength(evidence, "utf8") <= 4_000);
  assert.match(evidence, /bounded final log excerpt/);
  assert.match(evidence, /last diagnostic line/);
});

test("condensed CI evidence and focused source files fit the 48 KiB Worker envelope", () => {
  const log = [
    "AutoRepairCanaryTest > stateReportsReady FAILED",
    "org.junit.ComparisonFailure at AutoRepairCanaryTest.kt:9",
    "382 tests completed, 1 failed",
    "* What went wrong:",
    "Execution failed for task ':app:testDebugUnitTest'.",
  ].join("\n") + "\n" + "noise\n".repeat(5000);
  const payload = {
    schema_version: 1,
    repository: { id: "1474087252", full_name: REPOSITORY },
    workflow: { id: 432452966, name: "Android CI" },
    run: { id: 52625862167, attempt: 3, event: "pull_request", conclusion: "failure" },
    pull_request: {
      number: 209, state: "open", base_ref: "main",
      head_ref: "auto-repair-canary/real-cycle-01", head_sha: "a".repeat(40),
      head_repository_full_name: REPOSITORY,
    },
    failed_jobs: [{
      name: "Unit tests, lint, and release-bundle checks",
      conclusion: "failure",
      logs: formatLogEvidence(log),
    }],
    source_files: [
      {
        path: "app/src/main/java/id/berkahtigaputeri/basicpos/canary/AutoRepairCanary.kt",
        content: 'internal object AutoRepairCanary { fun state(): String = "broken" }',
      },
      {
        path: "app/src/test/java/id/berkahtigaputeri/basicpos/canary/AutoRepairCanaryTest.kt",
        content: 'assertEquals("ready", AutoRepairCanary.state())',
      },
    ],
    source_context_omissions: [],
  };
  assert.ok(measureModelInputBytes(payload) < 49_152);
});

test("repair source uses defined PR file reader and contains no changedFiles helper", () => {
  const source = readFileSync(new URL("./android-ci-auto-repair-coordinator.mjs", import.meta.url), "utf8");
  assert.match(source, /async function findPRFiles\(/);
  assert.doesNotMatch(source, /\bchangedFiles\s*\(/);
  assert.match(source, /function assertEnabled\(/);
  assert.doesNotMatch(source, /function groupSources\(/);
});


test("model request byte estimator includes exact envelope overhead", () => {
  const payload = { schema_version: 1, repository: { full_name: "berkah-pos/btp" } };
  const expected = Buffer.byteLength(JSON.stringify({
    ...payload, delivery_id: "btp-" + "0".repeat(32), sent_at: 1798453924000,
  }), "utf8");
  assert.equal(measureModelInputBytes(payload), expected);
});


test("owner attestation resolves simple associated PR then verifies full merged PR details", async () => {
  const sha = "b".repeat(40);
  const simplePR = {
    number: 202,
    user: { login: "Andisatriawan" },
    base: { ref: "main", repo: { full_name: REPOSITORY } },
    head: { repo: { full_name: REPOSITORY } },
  };
  assert.equal("merged" in simplePR, false);
  assert.equal("merged_by" in simplePR, false);
  const detailPR = {
    ...simplePR,
    state: "closed",
    merged: true,
    merged_by: { login: "Andisatriawan" },
  };
  const calls = [];
  const request = async (_token, method, path) => {
    calls.push({ method, path });
    if (path.includes("/commits?path=")) return [{ sha }];
    if (path === "/repos/" + REPOSITORY + "/commits/" + sha + "/pulls?per_page=100") {
      return [simplePR];
    }
    if (path === "/repos/" + REPOSITORY + "/pulls/202") return detailPR;
    throw new Error("Unexpected API path: " + path);
  };

  await verifyAttestationOwnerMerge("test-token", request);
  assert.deepEqual(calls.map((call) => call.path), [
    "/repos/" + REPOSITORY + "/commits?path=" +
      encodeURIComponent(ATTESTATION_PATH) + "&sha=main&per_page=1",
    "/repos/" + REPOSITORY + "/commits/" + sha + "/pulls?per_page=100",
    "/repos/" + REPOSITORY + "/pulls/202",
  ]);
});

test("owner attestation rejects a full PR detail not merged by the owner", async () => {
  const sha = "c".repeat(40);
  const simplePR = {
    number: 203,
    user: { login: "Andisatriawan" },
    base: { ref: "main", repo: { full_name: REPOSITORY } },
    head: { repo: { full_name: REPOSITORY } },
  };
  const detailPR = {
    ...simplePR,
    state: "closed",
    merged: true,
    merged_by: { login: "another-maintainer" },
  };
  const request = async (_token, _method, path) => {
    if (path.includes("/commits?path=")) return [{ sha }];
    if (path.endsWith("/pulls?per_page=100")) return [simplePR];
    if (path.endsWith("/pulls/203")) return detailPR;
    throw new Error("Unexpected API path: " + path);
  };
  await assert.rejects(
    verifyAttestationOwnerMerge("test-token", request),
    /BLOCKED_BYPASS_ATTESTATION_OWNER_PR_REQUIRED/,
  );
});

test("attestation decoder accepts GitHub Base64 wrapped with newlines", () => {
  const record = { schema_version: 1, owner: "Andisatriawan", rulesets: [] };
  const base64 = Buffer.from(JSON.stringify(record), "utf8").toString("base64");
  const wrapped = base64.match(/.{1,12}/g).join("\n");
  assert.deepEqual(decodeAttestationFile({
    type: "file", encoding: "base64", content: wrapped,
  }), record);
});

test("attestation decoder rejects malformed Base64, invalid UTF-8 and invalid JSON", () => {
  assert.throws(() => decodeAttestationFile({
    type: "file", encoding: "base64", content: "not@base64!",
  }));
  assert.throws(() => decodeAttestationFile({
    type: "file", encoding: "base64", content: "/w==",
  }));
  assert.throws(() => decodeAttestationFile({
    type: "file", encoding: "base64",
    content: Buffer.from("not JSON", "utf8").toString("base64"),
  }));
});

test("attestation decoder strips actual whitespace but rejects literal backslash-s", () => {
  const record = { allowed: true };
  const base64 = Buffer.from(JSON.stringify(record), "utf8").toString("base64");
  assert.deepEqual(decodeAttestationFile({
    type: "file", encoding: "base64", content: base64.slice(0, 4) + " \n\t" + base64.slice(4),
  }), record);
  assert.throws(() => decodeAttestationFile({
    type: "file", encoding: "base64", content: base64.slice(0, 4) + "\\s" + base64.slice(4),
  }));
});


test("daily Workers AI quota exhaustion becomes a visible pending state, not a retry", () => {
  const state = classifyWorkerFailureResponse(429, {
    error: "AI_DAILY_QUOTA_EXHAUSTED",
    provider_code: 3036,
    inference_invoked: true,
    retryable: false,
  });
  assert.equal(state.state, "PENDING_QUOTA");
  assert.equal(state.provider_code, 3036);
  assert.equal(state.inference_invoked, true);
  assert.equal(state.retryable, false);
  assert.equal(state.resume_condition, "PROVIDER_QUOTA_AVAILABILITY_RECONFIRMED");

  const proposal = buildWorkerPauseProposal(state);
  assert.equal(proposal.decision, "non_actionable");
  assert.equal(proposal.service_state, "PENDING_QUOTA");
  assert.equal(proposal.patch.length, 0);
  assert.match(proposal.diagnosis, /do not assume a fixed reset time/i);
});

test("temporary Workers AI capacity is distinct and honors only a bounded Retry-After", () => {
  const state = classifyWorkerFailureResponse(429, {
    error: "AI_CAPACITY_UNAVAILABLE",
    provider_code: 3040,
    inference_invoked: true,
    retryable: true,
    retry_after_seconds: 60,
  });
  assert.equal(state.state, "PENDING_PROVIDER_CAPACITY");
  assert.equal(state.provider_code, 3040);
  assert.equal(state.inference_invoked, true);
  assert.equal(state.retry_after_seconds, 60);
  assert.match(state.retry_policy, /EXPONENTIAL_BACKOFF_WITH_JITTER/);
  assert.equal(buildWorkerPauseProposal(state).service_state, "PENDING_PROVIDER_CAPACITY");

  const invalidHint = classifyWorkerFailureResponse(429, {
    error: "AI_CAPACITY_UNAVAILABLE", provider_code: 3040,
    retry_after_seconds: "not-a-time",
  }, "999999999999999999999999");
  assert.equal("retry_after_seconds" in invalidHint, false);
});

test("SESSION_BUDGET_EXHAUSTED is a permanent session block, never provider quota or throttle", () => {
  const state = classifyWorkerFailureResponse(429, {
    error: "SESSION_BUDGET_EXHAUSTED",
    inference_invoked: false,
    retryable: false,
    retry_policy: "NO_AUTOMATIC_RETRY_WITHIN_THIS_REPAIR_SESSION",
  });

  assert.equal(state.state, "BLOCKED_SESSION_BUDGET");
  assert.equal(state.reason_code, "SESSION_BUDGET_EXHAUSTED");
  assert.equal(state.provider_code, null);
  assert.equal(state.inference_invoked, false);
  assert.equal(state.retryable, false);
  assert.match(state.retry_policy, /NO_AUTOMATIC_RETRY/);
  assert.notEqual(state.state, "PENDING_QUOTA");
  assert.notEqual(state.state, "PENDING_PROVIDER_CAPACITY");
  assert.notEqual(state.state, "PENDING_PROVIDER_THROTTLE");

  const proposal = buildWorkerPauseProposal(state);
  assert.equal(proposal.service_state, "BLOCKED_SESSION_BUDGET");
  assert.equal(proposal.retryable, false);
  assert.equal(proposal.action_required, "NEW_ORIGIN_REPAIR_SESSION_REQUIRED");
  assert.equal(proposal.patch.length, 0);
  assert.match(proposal.diagnosis, /not Cloudflare provider quota or capacity/i);
  assert.match(proposal.diagnosis, /newly failed originating workflow run/i);

  const result = buildRepairPauseResult(247, sha, proposal);
  assert.equal(result.state, "BLOCKED_SESSION_BUDGET");
  assert.equal(result.reason_code, "SESSION_BUDGET_EXHAUSTED");
  assert.equal(result.retryable, false);
  assert.equal(result.inference_invoked, false);
});

test("invalid session counter sequence is blocked separately from replay and provider failures", () => {
  const state = classifyWorkerFailureResponse(409, {
    error: "SESSION_BUDGET_SEQUENCE_INVALID",
    inference_invoked: false,
    retryable: false,
  });
  assert.equal(state.state, "BLOCKED_SESSION_BUDGET");
  assert.equal(state.reason_code, "SESSION_BUDGET_SEQUENCE_INVALID");
  assert.equal(state.retryable, false);
  assert.equal(state.inference_invoked, false);
});

test("paid-model requirement is blocked for owner review without changing plan or model", () => {
  const state = classifyWorkerFailureResponse(403, {
    error: "AI_MODEL_REQUIRES_PAID_PLAN",
    provider_code: 5035,
    inference_invoked: true,
    retryable: false,
  });
  assert.equal(state.state, "BLOCKED_MODEL_REQUIRES_PAID_PLAN");
  assert.equal(state.inference_invoked, true);
  assert.equal(state.action_required, "OWNER_MODEL_CONFIGURATION_REVIEW");
  assert.equal(state.retryable, false);
  assert.equal(state.retry_policy, "NO_AUTOMATIC_PLAN_OR_MODEL_CHANGE");
});

test("unclassified 429 is throttling, not falsely labeled as daily quota", () => {
  const state = classifyWorkerFailureResponse(429, { error: "RATE_LIMITED" });
  assert.equal(state.state, "PENDING_PROVIDER_THROTTLE");
  assert.equal(state.provider_code, null);
  assert.notEqual(state.state, "PENDING_QUOTA");
});

test("model response errors retain distinct safe classifications and diagnostics", () => {
  const cases = [
    ["AI_RESPONSE_EMPTY", "BLOCKED_AI_RESPONSE_EMPTY", null],
    ["AI_RESPONSE_NOT_JSON", "BLOCKED_AI_RESPONSE_NOT_JSON", null],
    ["AI_RESPONSE_TRUNCATED", "BLOCKED_AI_RESPONSE_TRUNCATED", null],
    ["AI_RESPONSE_SCHEMA_INVALID", "BLOCKED_AI_RESPONSE_SCHEMA_INVALID", "PATCH_DECISION_EMPTY"],
    ["AI_RESPONSE_SCHEMA_INVALID", "BLOCKED_AI_RESPONSE_SCHEMA_INVALID", "PATCH_OPERATION_MISSING"],
    ["AI_RESPONSE_SCHEMA_INVALID", "BLOCKED_AI_RESPONSE_SCHEMA_INVALID", "PATCH_OPERATION_UNSUPPORTED"],
    ["AI_RESPONSE_UNSUPPORTED_SHAPE", "BLOCKED_AI_RESPONSE_UNSUPPORTED_SHAPE", null],
  ];
  for (const [error, expectedState, schemaIssue] of cases) {
    const state = classifyWorkerFailureResponse(502, {
      error,
      inference_invoked: true,
      response_diagnostics: {
        response_length: 32768,
        starts_with_fence: true,
        ends_with_fence: false,
        has_opening_brace: true,
        has_closing_brace: false,
        finish_reason: "length",
        json_extraction: "none",
        quote_count: 138,
        quote_count_is_odd: false,
        trailing_comma_detected: true,
        parses_after_trailing_comma_strip: false,
        schema_issue: schemaIssue ?? "untrusted-secret-schema-value",
        raw_model_text: "do not forward this",
        secret: "do not forward this either",
      },
    });
    assert.equal(state.state, expectedState, error);
    assert.equal(state.reason_code, error);
    assert.equal(state.inference_invoked, true);
    assert.equal(state.retryable, false);
    assert.equal(state.response_diagnostics.response_length, 32768);
    assert.equal(state.response_diagnostics.quote_count, 138);
    assert.equal(state.response_diagnostics.quote_count_is_odd, false);
    assert.equal(state.response_diagnostics.trailing_comma_detected, true);
    assert.equal(state.response_diagnostics.parses_after_trailing_comma_strip, false);
    assert.equal(state.response_diagnostics.finish_reason, "length");
    assert.equal("raw_model_text" in state.response_diagnostics, false);
    assert.equal("secret" in state.response_diagnostics, false);
    if (schemaIssue) assert.equal(state.response_diagnostics.schema_issue, schemaIssue);
    else assert.equal("schema_issue" in state.response_diagnostics, false);

    const proposal = buildWorkerPauseProposal(state);
    assert.equal(proposal.service_state, expectedState);
    assert.equal(proposal.inference_invoked, true);
    assert.equal(proposal.patch.length, 0);
    assert.equal(proposal.response_diagnostics.response_length, 32768);
    assert.equal(proposal.response_diagnostics.quote_count, 138);
    assert.equal(proposal.response_diagnostics.trailing_comma_detected, true);
    assert.equal(proposal.response_diagnostics.parses_after_trailing_comma_strip, false);
    assert.doesNotMatch(JSON.stringify(proposal), /do not forward this/);
  }
});

test("truncation state explains safe shape evidence without promising token or Neuron billing", () => {
  const state = classifyWorkerFailureResponse(502, {
    error: "AI_RESPONSE_TRUNCATED",
    inference_invoked: true,
    response_diagnostics: {
      response_length: 8192,
      starts_with_fence: true,
      ends_with_fence: false,
      has_opening_brace: true,
      has_closing_brace: false,
      finish_reason: "length",
      json_extraction: "none",
    },
  });
  const proposal = buildWorkerPauseProposal(state);
  assert.match(proposal.diagnosis, /response ended before a complete JSON object/i);
  assert.match(proposal.diagnosis, /shape-only diagnostics/i);
  assert.doesNotMatch(proposal.diagnosis, /neurons? (?:were|was) charged/i);
});

test("legacy generic Worker 5xx remains explicitly ambiguous about inference invocation", () => {
  const state = classifyWorkerFailureResponse(503, { error: "INFERENCE_UNAVAILABLE_OR_INVALID" });
  const proposal = buildWorkerPauseProposal(state);
  assert.equal(proposal.service_state, "PENDING_PROVIDER_UNAVAILABLE");
  assert.equal(proposal.reason_code, "LEGACY_AMBIGUOUS_INFERENCE_FAILURE");
  assert.equal(proposal.provider_code, null);
  assert.equal("inference_invoked" in proposal, false);
  assert.match(proposal.diagnosis, /without enough safe metadata to establish whether inference was invoked/i);
  assert.doesNotMatch(proposal.diagnosis, /provider-private-detail|token-secret|prompt-body/i);
});

test("pre-inference Worker failures explicitly confirm that Workers AI was not invoked", () => {
  const cases = [
    [503, "WORKER_CONFIGURATION_INCOMPLETE", "BLOCKED_WORKER_CONFIGURATION"],
    [503, "WORKER_SCOPE_NOT_CONFIGURED", "BLOCKED_WORKER_SCOPE_NOT_CONFIGURED"],
    [503, "WORKERS_AI_BINDING_UNAVAILABLE", "BLOCKED_WORKERS_AI_BINDING"],
    [503, "MODEL_ID_NOT_CONFIGURED", "BLOCKED_MODEL_ID_NOT_CONFIGURED"],
    [503, "WORKER_INPUT_PREPARATION_FAILED", "BLOCKED_WORKER_INPUT_PREPARATION"],
    [503, "REPLAY_GUARD_UNAVAILABLE", "PENDING_REPLAY_GUARD_UNAVAILABLE"],
    [503, "REPLAY_GUARD_REJECTED", "BLOCKED_REPLAY_GUARD_REJECTED"],
    [503, "WORKER_INTERNAL_FAILURE", "BLOCKED_WORKER_INTERNAL_FAILURE"],
  ];
  for (const [status, error, expectedState] of cases) {
    const state = classifyWorkerFailureResponse(status, { error, inference_invoked: false });
    const proposal = buildWorkerPauseProposal(state);
    assert.equal(state.state, expectedState, error);
    assert.equal(proposal.inference_invoked, false, error);
    assert.equal(proposal.reason_code, error, error);
    assert.equal(proposal.patch.length, 0, error);
    assert.match(proposal.diagnosis, /inference was not invoked/i, error);
  }
});

test("classifies documented Workers AI account, model, input and timeout codes precisely", () => {
  const cases = [
    [403, { error: "AI_ACCOUNT_BLOCKED", provider_code: 3023, inference_invoked: true }, "BLOCKED_ACCOUNT_ACCESS", "OWNER_ACCOUNT_ACCESS_REVIEW"],
    [403, { error: "AI_MODEL_ACCESS_DENIED", provider_code: 3041, inference_invoked: true }, "BLOCKED_MODEL_ACCESS", "OWNER_MODEL_ACCESS_REVIEW"],
    [403, { error: "AI_MODEL_ACCESS_DENIED", provider_code: 5018, inference_invoked: true }, "BLOCKED_MODEL_ACCESS", "OWNER_MODEL_ACCESS_REVIEW"],
    [403, { error: "AI_MODEL_AGREEMENT_REQUIRED", provider_code: 5016, inference_invoked: true }, "BLOCKED_MODEL_AGREEMENT", "OWNER_MODEL_AGREEMENT_REVIEW"],
    [400, { error: "AI_MODEL_NOT_FOUND", provider_code: 5007, inference_invoked: true }, "BLOCKED_MODEL_CONFIGURATION", "OWNER_MODEL_CONFIGURATION_REVIEW"],
    [404, { error: "AI_MODEL_ID_INVALID", provider_code: 3042, inference_invoked: true }, "BLOCKED_MODEL_CONFIGURATION", "OWNER_MODEL_CONFIGURATION_REVIEW"],
    [410, { error: "AI_MODEL_DEPRECATED", provider_code: 5028, inference_invoked: true }, "BLOCKED_MODEL_CONFIGURATION", "OWNER_MODEL_CONFIGURATION_REVIEW"],
    [413, { error: "AI_PROVIDER_REQUEST_TOO_LARGE", provider_code: 3006, inference_invoked: true }, "BLOCKED_PROVIDER_INPUT_TOO_LARGE", "OWNER_INPUT_BUDGET_REVIEW"],
    [408, { error: "AI_REQUEST_TIMEOUT", provider_code: 3007, inference_invoked: true }, "PENDING_PROVIDER_UNAVAILABLE", null],
    [408, { error: "AI_REQUEST_ABORTED", provider_code: 3008, inference_invoked: true }, "PENDING_PROVIDER_UNAVAILABLE", null],
  ];
  for (const [status, body, expectedState, action] of cases) {
    const state = classifyWorkerFailureResponse(status, body);
    assert.equal(state.state, expectedState, body.error);
    assert.equal(state.reason_code, body.error);
    assert.equal(state.provider_code, body.provider_code);
    assert.equal(state.provider_http_status, status);
    assert.equal(state.inference_invoked, true);
    assert.equal(state.retryable, false);
    if (action) assert.equal(state.action_required, action);
    const proposal = buildWorkerPauseProposal(state);
    assert.equal(proposal.service_state, expectedState);
    assert.deepEqual(proposal.patch, []);
    assert.doesNotMatch(JSON.stringify(proposal), /raw provider message|private diagnostic|token-secret/i);
  }
});

test("unrecognized provider errors preserve safe diagnostics without enabling blind retries", () => {
  const state = classifyWorkerFailureResponse(503, {
    error: "AI_PROVIDER_FAILURE",
    provider_code: null,
    provider_error_class: "TIMEOUT_ERROR",
    provider_http_status: 504,
    retry_after_seconds: 31,
    inference_duration_ms: 21_000,
    inference_invoked: true,
    retryable: false,
  });
  const proposal = buildWorkerPauseProposal(state);
  assert.equal(state.state, "PENDING_PROVIDER_UNAVAILABLE");
  assert.equal(state.provider_code, null);
  assert.equal(state.provider_error_class, "TIMEOUT_ERROR");
  assert.equal(state.provider_http_status, 504);
  assert.equal(state.retry_after_seconds, 31);
  assert.equal(state.inference_duration_ms, 21_000);
  assert.equal(proposal.provider_error_class, "TIMEOUT_ERROR");
  assert.equal(proposal.provider_http_status, 504);
  assert.equal(proposal.retry_after_seconds, 31);
  assert.equal(proposal.inference_duration_ms, 21_000);
  assert.equal(proposal.inference_invoked, true);
  assert.equal(proposal.retryable, false);
  assert.equal(isAutomaticallyResumableWorkerState(proposal.service_state), false);
  assert.deepEqual(proposal.patch, []);
  assert.doesNotMatch(JSON.stringify(proposal), /private provider message|account token|prompt contents/i);
});

test("final repair pause result preserves safe provider shape metadata end to end", () => {
  const providerState = classifyWorkerFailureResponse(503, {
    error: "AI_PROVIDER_FAILURE",
    provider_code: null,
    provider_error_class: "ERROR",
    provider_message_class: "NETWORK_TRANSPORT_FAILURE",
    provider_error_shape: "ERROR",
    provider_error_fields: ["message", "response", "response.status", "privateAccountId"],
    provider_http_status: 502,
    retry_after_seconds: 31,
    inference_duration_ms: 124,
    inference_invoked: true,
    retryable: false,
  });
  const proposal = buildWorkerPauseProposal(providerState);
  const finalResult = buildRepairPauseResult(209, sha, proposal);

  assert.equal(finalResult.state, "PENDING_PROVIDER_UNAVAILABLE");
  assert.equal(finalResult.reason_code, "AI_PROVIDER_FAILURE");
  assert.equal(finalResult.provider_code, null);
  assert.equal(finalResult.provider_error_class, "ERROR");
  assert.equal(finalResult.provider_message_class, "NETWORK_TRANSPORT_FAILURE");
  assert.equal(finalResult.provider_error_shape, "ERROR");
  assert.deepEqual(finalResult.provider_error_fields, ["message", "response", "response.status"]);
  assert.equal(finalResult.provider_http_status, 502);
  assert.equal(finalResult.retry_after_seconds, 31);
  assert.equal(finalResult.inference_duration_ms, 124);
  assert.equal(finalResult.inference_invoked, true);
  assert.equal(finalResult.retryable, undefined);
  assert.equal(finalResult.pr_number, 209);
  assert.equal(finalResult.head_sha, sha);
  assert.doesNotMatch(JSON.stringify(finalResult), /private provider message|privateAccountId|account token|prompt contents/i);
});

test("final repair pause result rejects unsafe provider metadata values", () => {
  const result = buildRepairPauseResult(209, sha, {
    service_state: "PENDING_PROVIDER_UNAVAILABLE",
    reason_code: "AI_PROVIDER_FAILURE",
    provider_code: null,
    provider_error_class: "PRIVATE_EXCEPTION_NAME",
    provider_message_class: "PRIVATE_PROVIDER_MESSAGE",
    provider_error_shape: "PRIVATE_RUNTIME_SHAPE",
    provider_error_fields: ["privateAccountId", "privateStack"],
    provider_http_status: 999,
    inference_duration_ms: -1,
    retry_after_seconds: 90000,
    inference_invoked: true,
    retry_policy: "NO_AUTOMATIC_RETRY_UNTIL_PROVIDER_STATE_IS_REASSESSED",
  });

  assert.equal(result.provider_error_class, undefined);
  assert.equal(result.provider_message_class, undefined);
  assert.equal(result.provider_error_shape, undefined);
  assert.equal(result.provider_error_fields, undefined);
  assert.equal(result.provider_http_status, undefined);
  assert.equal(result.inference_duration_ms, undefined);
  assert.equal(result.retry_after_seconds, null);
  assert.equal(result.inference_invoked, true);
});

test("explicit runtime timeout class is retained as timeout and remains non-resumable", () => {
  const state = classifyWorkerFailureResponse(408, {
    error: "AI_REQUEST_TIMEOUT",
    provider_code: null,
    provider_error_class: "TIMEOUT_ERROR",
    provider_http_status: 504,
    inference_invoked: true,
    inference_duration_ms: 21_000,
    retryable: false,
  });
  const proposal = buildWorkerPauseProposal(state);
  assert.equal(proposal.service_state, "PENDING_PROVIDER_UNAVAILABLE");
  assert.equal(proposal.reason_code, "AI_REQUEST_TIMEOUT");
  assert.equal(proposal.provider_code, null);
  assert.equal(proposal.provider_error_class, "TIMEOUT_ERROR");
  assert.equal(proposal.provider_http_status, 504);
  assert.equal(proposal.inference_duration_ms, 21_000);
  assert.equal(proposal.retryable, false);
  assert.equal(isAutomaticallyResumableWorkerState(proposal.service_state), false);
});

test("mismatched documented provider status and code never become a specific provider state", () => {
  const state = classifyWorkerFailureResponse(503, {
    error: "AI_ACCOUNT_BLOCKED",
    provider_code: 3023,
    inference_invoked: true,
  });
  assert.equal(state.state, "PENDING_PROVIDER_UNAVAILABLE");
  assert.notEqual(state.state, "BLOCKED_ACCOUNT_ACCESS");
});

test("PAYLOAD_NOT_ELIGIBLE is classified as pre-replay and pre-inference", () => {
  const state = classifyWorkerFailureResponse(422, { error: "PAYLOAD_NOT_ELIGIBLE" });
  assert.equal(state.state, "BLOCKED_PAYLOAD_NOT_ELIGIBLE");
  assert.equal(state.reason_code, "PAYLOAD_NOT_ELIGIBLE");
  assert.equal(state.inference_invoked, false);
  assert.equal(state.retryable, false);
  assert.equal(
    state.retry_policy,
    "CORRECT_COORDINATOR_ENVELOPE_BEFORE_REPAIR_CONTINUATION",
  );

  const proposal = buildWorkerPauseProposal(state);
  assert.equal(proposal.service_state, "BLOCKED_PAYLOAD_NOT_ELIGIBLE");
  assert.equal(proposal.inference_invoked, false);
  assert.equal(proposal.retryable, false);
  assert.match(proposal.diagnosis, /before replay-guard consumption and before Workers AI inference/i);
  assert.deepEqual(proposal.patch, []);
  assert.equal(classifyWorkerFailureResponse(400, { error: "PAYLOAD_NOT_ELIGIBLE" }), null);
  assert.equal(classifyWorkerFailureResponse(422, { error: "UNRELATED_ERROR" }), null);
});

test("post-inference provider failures confirm that the model call was invoked without leaking details", () => {
  const state = classifyWorkerFailureResponse(503, {
    error: "AI_PROVIDER_FAILURE",
    inference_invoked: true,
  });
  const proposal = buildWorkerPauseProposal(state);
  assert.equal(proposal.service_state, "PENDING_PROVIDER_UNAVAILABLE");
  assert.equal(proposal.reason_code, "AI_PROVIDER_FAILURE");
  assert.equal(proposal.inference_invoked, true);
  assert.match(proposal.diagnosis, /inference call was invoked/i);
  assert.doesNotMatch(JSON.stringify(proposal), /private provider detail|token-secret|prompt-body/i);
});

test("invalid model response is distinguished from provider unavailability after inference", () => {
  const state = classifyWorkerFailureResponse(502, {
    error: "AI_RESPONSE_INVALID",
    inference_invoked: true,
    retryable: false,
  });
  const proposal = buildWorkerPauseProposal(state);
  assert.equal(proposal.service_state, "BLOCKED_AI_RESPONSE_INVALID");
  assert.equal(proposal.reason_code, "AI_RESPONSE_INVALID");
  assert.equal(proposal.inference_invoked, true);
  assert.equal(proposal.retryable, false);
  assert.match(proposal.diagnosis, /inference request was invoked/i);
});

test("Worker failure classifier ignores mismatched HTTP and provider-code pairs", () => {
  assert.equal(classifyWorkerFailureResponse(403, {
    error: "AI_DAILY_QUOTA_EXHAUSTED", provider_code: 3036,
  }), null);
  assert.equal(classifyWorkerFailureResponse(429, {
    error: "AI_MODEL_REQUIRES_PAID_PLAN", provider_code: 5035,
  }).state, "PENDING_PROVIDER_THROTTLE");
  assert.equal(classifyWorkerFailureResponse(400, { error: "BAD_REQUEST" }), null);
});


test("staging-canary mode remains pinned while staging-general admits eligible same-repository PRs", () => {
  const ordinary = pull();
  const canary = {
    ...pull(),
    number: 209,
    head: { ...pull().head, ref: "auto-repair-canary/real-cycle-01" },
  };
  assert.equal(isAllowedRepairScope(ordinary, {}), false);
  assert.equal(isAllowedRepairScope(canary, {}), true);
  assert.equal(isAllowedRepairScope({ ...canary, number: 210 }, {}), false);
  assert.equal(isAllowedRepairScope({
    ...canary, head: { ...canary.head, ref: "auto-repair-canary/another-pr" },
  }, {}), false);

  assert.equal(isAllowedRepairScope(ordinary, {
    BTP_ANDROID_CI_AUTO_REPAIR_MODE: "staging-general",
  }), true);
  assert.equal(isAllowedRepairScope(canary, {
    BTP_ANDROID_CI_AUTO_REPAIR_MODE: "staging-general",
  }), true);
  assert.equal(isAllowedRepairScope({
    ...ordinary, head: { ...ordinary.head, repo: { full_name: "attacker/btp" } },
  }, { BTP_ANDROID_CI_AUTO_REPAIR_MODE: "staging-general" }), false);
  assert.equal(isAllowedRepairScope({
    ...ordinary, state: "closed",
  }, { BTP_ANDROID_CI_AUTO_REPAIR_MODE: "staging-general" }), false);
  assert.equal(isAllowedRepairScope({
    ...ordinary, base: { ...ordinary.base, ref: "develop" },
  }, { BTP_ANDROID_CI_AUTO_REPAIR_MODE: "staging-general" }), false);
  for (const ref of ["main", "../main", "feature//bad", "feature/.hidden", "feature/test.lock"]) {
    assert.equal(isAllowedRepairScope({
      ...ordinary, head: { ...ordinary.head, ref },
    }, { BTP_ANDROID_CI_AUTO_REPAIR_MODE: "staging-general" }), false, ref);
  }
  assert.equal(isAllowedRepairScope(ordinary, { BTP_ANDROID_CI_AUTO_REPAIR_MODE: "active" }), false);
  assert.equal(isAllowedRepairScope(ordinary, { BTP_ANDROID_CI_AUTO_REPAIR_MODE: "unknown" }), false);
});


test("live probe sequence rejects invalid HMAC, accepts first valid delivery, and rejects exact replay", async () => {
  const body = JSON.stringify({ schema_version: 1, delivery_id: "btp-probe-1234567890" });
  const signature = "sha256=" + "a".repeat(64);
  const sent = [];
  const responses = [
    new Response(JSON.stringify({ error: "SIGNATURE_INVALID" }), { status: 401 }),
    new Response(JSON.stringify({ error: "REPAIR_DISABLED" }), { status: 404 }),
    new Response(JSON.stringify({ error: "REPLAY_DETECTED" }), { status: 409 }),
  ];
  const result = await verifyWorkerProbeSequence({
    url: "https://worker.example/",
    body,
    timestamp: 1798453924000,
    deliveryId: "btp-probe-1234567890",
    signature,
    fetchImpl: async (url, init) => {
      sent.push({ url, init });
      return responses.shift();
    },
  });

  assert.deepEqual(result, {
    invalid_signature_status: 401,
    first_delivery_status: 404,
    duplicate_delivery_status: 409,
    first_delivery_body: { error: "REPAIR_DISABLED" },
    duplicate_delivery_body: { error: "REPLAY_DETECTED" },
  });
  assert.equal(sent.length, 3);
  assert.equal(sent[0].url, "https://worker.example/v1/diagnose");
  assert.equal(sent[0].init.headers["x-btp-signature"], "sha256=" + "0".repeat(64));
  assert.equal(sent[1].init.headers["x-btp-signature"], signature);
  assert.equal(sent[1].init.body, sent[2].init.body);
  assert.deepEqual(sent[1].init.headers, sent[2].init.headers);
});

test("live probe fails closed when invalid signatures are not rejected", async () => {
  let calls = 0;
  await assert.rejects(
    verifyWorkerProbeSequence({
      url: "https://worker.example",
      body: "{}",
      timestamp: 1798453924000,
      deliveryId: "btp-probe-1234567890",
      signature: "sha256=" + "a".repeat(64),
      fetchImpl: async () => {
        calls += 1;
        return new Response(JSON.stringify({ error: "REPAIR_DISABLED" }), { status: 404 });
      },
    }),
    /PROBE_INVALID_SIGNATURE_NOT_REJECTED/,
  );
  assert.equal(calls, 1);
});

test("live probe fails closed when an identical delivery is not rejected as replay", async () => {
  const responses = [
    new Response(JSON.stringify({ error: "SIGNATURE_INVALID" }), { status: 401 }),
    new Response(JSON.stringify({ error: "REPAIR_DISABLED" }), { status: 404 }),
    new Response(JSON.stringify({ error: "REPAIR_DISABLED" }), { status: 404 }),
  ];
  await assert.rejects(
    verifyWorkerProbeSequence({
      url: "https://worker.example",
      body: "{}",
      timestamp: 1798453924000,
      deliveryId: "btp-probe-1234567890",
      signature: "sha256=" + "a".repeat(64),
      fetchImpl: async () => responses.shift(),
    }),
    /PROBE_DUPLICATE_REPLAY_NOT_REJECTED/,
  );
});


test("a non-actionable diagnostic batch blocks patches from other partial batches", () => {
  const result = combineProposals([
    {
      decision: "patch",
      summary: "Patch proposed from one partial source batch.",
      diagnosis: "A candidate repair was returned.",
      patch: [{
        operation: "replace",
        path: "app/src/main/java/example/Checkout.kt",
        content: "class Checkout",
      }],
      context_requests: [],
      regression_test_plan: ["Retain existing tests."],
    },
    {
      decision: "non_actionable",
      summary: "Another evidence batch could not diagnose the failure.",
      diagnosis: "This batch did not contain sufficient evidence for a safe repair.",
      patch: [],
      context_requests: [],
      regression_test_plan: [],
    },
  ]);
  assert.equal(result.decision, "non_actionable");
  assert.deepEqual(result.patch, []);
  assert.match(result.diagnosis, /did not contain sufficient evidence/);
});

test("additional context rounds preserve all accumulated source files and omissions", () => {
  const sources = {
    files: new Map([
      ["app/src/main/A.kt", { path: "app/src/main/A.kt", content: "class A" }],
      ["app/src/main/B.kt", { path: "app/src/main/B.kt", content: "class B" }],
    ]),
    omitted: [{ path: "app/src/main/Missing.kt", reason: "not present at exact PR head" }],
  };
  sources.files.set("app/src/main/C.kt", {
    path: "app/src/main/C.kt", content: "class C",
  });

  const context = buildAccumulatedSourceContext(sources);
  assert.deepEqual(context.files.map((file) => file.path), [
    "app/src/main/A.kt", "app/src/main/B.kt", "app/src/main/C.kt",
  ]);
  assert.deepEqual(context.omissions, sources.omitted);
  assert.equal(context.files.find((file) => file.path === "app/src/main/A.kt").content, "class A");
});
