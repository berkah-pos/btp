import { appendFile } from "node:fs/promises";

const EXPECTED_REPOSITORY = "berkah-pos/btp";
const WEBSITE_REPOSITORY = "berkah-pos/Berkahtigaputeri";
const REQUIRED_CONTEXT = "BERKAH POS Required CI Gate";
const REQUIRED_INTEGRATION_ID = 15368;
const REQUIRED_RULES = new Set(["pull_request", "deletion", "non_fast_forward"]);

export function isDefaultBranchRuleset(ruleset) {
  const includes = ruleset?.conditions?.ref_name?.include ?? [];
  return ruleset?.target === "branch" &&
    (includes.includes("~DEFAULT_BRANCH") || includes.includes("refs/heads/main") || includes.includes("main"));
}

export function evaluateRulesets(rulesets) {
  const blockers = [];
  const active = (Array.isArray(rulesets) ? rulesets : [])
    .filter((ruleset) => ruleset?.enforcement === "active" && isDefaultBranchRuleset(ruleset));

  if (active.length === 0) {
    return { ready: false, blockers: ["No active repository ruleset targeting the default branch was found."] };
  }

  const ruleTypes = new Set();
  let hasBoundRequiredStatus = false;
  for (const ruleset of active) {
    if (Array.isArray(ruleset.bypass_actors) && ruleset.bypass_actors.length > 0) {
      blockers.push("Ruleset " + ruleset.id + " has one or more bypass actors.");
    }
    for (const rule of ruleset.rules ?? []) {
      ruleTypes.add(rule.type);
      if (rule.type === "required_status_checks") {
        const checks = rule.parameters?.required_status_checks ?? [];
        if (checks.some((check) =>
          check.context === REQUIRED_CONTEXT &&
          Number(check.integration_id) === REQUIRED_INTEGRATION_ID
        )) {
          hasBoundRequiredStatus = true;
        }
      }
    }
  }

  for (const rule of REQUIRED_RULES) {
    if (!ruleTypes.has(rule)) blockers.push("Missing required main-branch rule: " + rule + ".");
  }
  if (!hasBoundRequiredStatus) {
    blockers.push("Required status context " + REQUIRED_CONTEXT +
      " is not enforced with GitHub Actions integration_id=" + REQUIRED_INTEGRATION_ID + ".");
  }
  return { ready: blockers.length === 0, blockers, ruleset_ids: active.map((item) => item.id) };
}

async function githubGet(path, token, authenticated = true) {
  const headers = { accept: "application/vnd.github+json", "x-github-api-version": "2022-11-28" };
  if (authenticated && token) headers.authorization = "Bearer " + token;
  const response = await fetch("https://api.github.com" + path, { headers });
  if (!response.ok) {
    throw new Error("GitHub API read failed (" + response.status + ") for " + path + ".");
  }
  return response.json();
}

async function inspectRepositoryRules(owner, repository, token, authenticated) {
  const base = "/repos/" + owner + "/" + repository + "/rulesets?per_page=100";
  const summaries = await githubGet(base, token, authenticated);
  if (!Array.isArray(summaries)) throw new Error("Ruleset list was not an array.");
  const details = [];
  for (const summary of summaries) {
    if (!Number.isSafeInteger(summary.id)) continue;
    details.push(await githubGet("/repos/" + owner + "/" + repository + "/rulesets/" + summary.id, token, authenticated));
  }
  return evaluateRulesets(details);
}

function markdownSummary(result) {
  const lines = [
    "## Android CI Auto-Repair — read-only activation preflight",
    "",
    "- **State:** " + result.state,
    "- **Upstream Android CI run:** " + (result.run_id ?? "unresolved"),
    "- **PR:** " + (result.pr_number ? "#" + result.pr_number : "not eligible / unresolved"),
    "- **Head SHA:** " + (result.head_sha ?? "unresolved"),
    "- **Repair writes:** disabled; this workflow has read-only permissions.",
    "- **Worker deployment / webhook:** not attempted.",
    "",
    "### Protection evidence",
  ];
  for (const [repository, check] of Object.entries(result.protection ?? {})) {
    lines.push("- **" + repository + ":** " + (check.ready ? "verified from repository rulesets API" : "NOT VERIFIED"));
    for (const blocker of check.blockers ?? []) lines.push("  - " + blocker);
  }
  if (result.blockers?.length) {
    lines.push("", "### Blockers");
    for (const blocker of result.blockers) lines.push("- " + blocker);
  }
  lines.push("", "No source from the pull request was checked out or executed. No logs, source, secrets, or artifacts were sent to Cloudflare.");
  return lines.join("\n") + "\n";
}

export async function runPreflight(env = process.env) {
  const eventPath = env.GITHUB_EVENT_PATH;
  if (!eventPath) throw new Error("GITHUB_EVENT_PATH is missing.");
  const event = JSON.parse(await (await import("node:fs/promises")).readFile(eventPath, "utf8"));
  const upstream = event.workflow_run;
  if (!upstream || upstream.conclusion !== "failure" || upstream.event !== "pull_request") {
    return { state: "IGNORED_INELIGIBLE_RUN", blockers: ["Only a failed pull_request Android CI run is eligible in this source-only phase."] };
  }
  if (event.repository?.full_name !== EXPECTED_REPOSITORY ||
      upstream.repository?.full_name !== EXPECTED_REPOSITORY ||
      upstream.head_repository?.full_name !== EXPECTED_REPOSITORY) {
    return { state: "IGNORED_INELIGIBLE_RUN", blockers: ["The workflow run is not from the same BTP repository."] };
  }

  const token = env.GITHUB_TOKEN;
  if (!token) throw new Error("The read-only GitHub token is missing.");
  const workflow = await githubGet("/repos/" + EXPECTED_REPOSITORY + "/actions/workflows/android-ci.yml", token);
  if (upstream.workflow_id !== workflow.id || workflow.name !== "Android CI") {
    return { state: "IGNORED_INELIGIBLE_RUN", blockers: ["The upstream workflow identity does not match the current Android CI workflow."] };
  }

  const branch = upstream.head_branch;
  const headSha = upstream.head_sha;
  if (typeof branch !== "string" || !/^[0-9a-f]{40}$/i.test(headSha ?? "")) {
    return { state: "IGNORED_INELIGIBLE_RUN", blockers: ["The upstream branch or full head SHA is missing."] };
  }

  const query = new URLSearchParams({
    state: "open",
    base: "main",
    head: "berkah-pos:" + branch,
    per_page: "100",
  });
  const pulls = await githubGet("/repos/" + EXPECTED_REPOSITORY + "/pulls?" + query.toString(), token);
  const matching = pulls.filter((pr) =>
    pr.state === "open" &&
    pr.base?.ref === "main" &&
    pr.head?.ref === branch &&
    pr.head?.sha === headSha &&
    pr.head?.repo?.full_name === EXPECTED_REPOSITORY
  );
  if (matching.length !== 1) {
    return {
      state: "IGNORED_INELIGIBLE_RUN",
      run_id: upstream.id,
      head_sha: headSha,
      blockers: ["No single open same-repository PR matches the exact failed run head SHA."],
    };
  }

  const protection = {};
  const blockers = [];
  try {
    protection[EXPECTED_REPOSITORY] = await inspectRepositoryRules("berkah-pos", "btp", token, true);
  } catch (error) {
    protection[EXPECTED_REPOSITORY] = { ready: false, blockers: [error.message] };
  }
  try {
    // The website repository is outside the repair scope; its public ruleset read is gate evidence only.
    protection[WEBSITE_REPOSITORY] = await inspectRepositoryRules("berkah-pos", "Berkahtigaputeri", null, false);
  } catch (error) {
    protection[WEBSITE_REPOSITORY] = { ready: false, blockers: [error.message] };
  }

  for (const [repository, check] of Object.entries(protection)) {
    if (!check.ready) blockers.push(repository + " main protection is not fully verified.");
  }
  if (env.BTP_ANDROID_CI_AUTO_REPAIR_PROTECTION_VERIFIED !== "true") {
    blockers.push("Owner/admin confirmation variable BTP_ANDROID_CI_AUTO_REPAIR_PROTECTION_VERIFIED is not true.");
  }
  if (env.BTP_ANDROID_CI_AUTO_REPAIR_ENABLED !== "true") {
    blockers.push("BTP_ANDROID_CI_AUTO_REPAIR_ENABLED is not true; repair remains disabled by default.");
  }

  const state = blockers.length > 0
    ? "BLOCKED_MAIN_PROTECTION_NOT_VERIFIED"
    : "SOURCE_ONLY_NO_WRITE_COORDINATOR";
  return {
    state,
    run_id: upstream.id,
    pr_number: matching[0].number,
    head_sha: headSha,
    protection,
    blockers: blockers.length ? blockers : ["Protection preflight passed, but write-capable coordination is not part of this source-only PR."],
  };
}

async function main() {
  let result;
  try {
    result = await runPreflight();
  } catch (error) {
    result = {
      state: "PREFLIGHT_UNAVAILABLE",
      blockers: [error instanceof Error ? error.message : "Unknown preflight error."],
    };
  }
  const summary = markdownSummary(result);
  console.log("Auto-Repair preflight state: " + result.state);
  if (process.env.GITHUB_STEP_SUMMARY) {
    await appendFile(process.env.GITHUB_STEP_SUMMARY, summary, "utf8");
  }
  if (result.state === "PREFLIGHT_UNAVAILABLE") process.exitCode = 1;
}

if (import.meta.url === "file://" + process.argv[1]) {
  await main();
}
