import test from "node:test";
import assert from "node:assert/strict";
import { readFileSync } from "node:fs";
import { isAllowedRepairScope, ALLOWED_WORKFLOWS } from "./android-ci-auto-repair-coordinator.mjs";
const coordinator = readFileSync(new URL("../workflows/android-ci-auto-repair-coordinator.yml", import.meta.url), "utf8");
const deploy = readFileSync(new URL("../workflows/android-ci-auto-repair-worker-deploy.yml", import.meta.url), "utf8");
const workerTests = readFileSync(new URL("../workflows/android-ci-auto-repair-worker-tests.yml", import.meta.url), "utf8");
const workerSource = readFileSync(new URL("../../tools/android-ci-auto-repair-worker/src/index.mjs", import.meta.url), "utf8");
const pkg = JSON.parse(readFileSync(new URL("../../tools/android-ci-auto-repair-worker/package.json", import.meta.url), "utf8"));
const prod = readFileSync(new URL("../../tools/android-ci-auto-repair-worker/wrangler.toml", import.meta.url), "utf8");
const stage = readFileSync(new URL("../../tools/android-ci-auto-repair-worker/wrangler.staging.toml", import.meta.url), "utf8");
const probeStage = readFileSync(new URL("../../tools/android-ci-auto-repair-worker/wrangler.staging-probe.toml", import.meta.url), "utf8");
const coordinatorSource = readFileSync(new URL("./android-ci-auto-repair-coordinator.mjs", import.meta.url), "utf8");
const attestation = JSON.parse(readFileSync(new URL("../../tools/android-ci-auto-repair-worker/attestations/main-protection.json", import.meta.url), "utf8"));
const security = readFileSync(new URL("./check-actions-security.py", import.meta.url), "utf8");
const controllerSource = readFileSync(new URL("./android-ci-auto-repair-coordinator.mjs", import.meta.url), "utf8");
const preflightSource = readFileSync(new URL("./android-ci-auto-repair-preflight.mjs", import.meta.url), "utf8");

function readConfiguredWorkerWorkflows(config, label) {
  const match = config.match(/^EXPECTED_WORKFLOWS_JSON = '([^']+)'$/m);
  assert.ok(match, label + " must declare EXPECTED_WORKFLOWS_JSON");
  return JSON.parse(match[1]);
}

test("all Worker workflow allowlists exactly match the coordinator's canonical identities", () => {
  const expected = ALLOWED_WORKFLOWS.map(({ id, name }) => ({ id, name }));
  for (const [label, config] of [
    ["production", prod],
    ["staging", stage],
    ["staging probe", probeStage],
  ]) {
    assert.deepEqual(readConfiguredWorkerWorkflows(config, label), expected, label);
  }
});

test("trusted listener starts only from failed PR runs and keeps manual repair dispatcher available", () => {
  assert.match(coordinator, /workflow_run:/);
  assert.match(coordinator, /workflow_dispatch:/);
  assert.match(coordinator, /github.event.workflow_run.event == 'pull_request'/);
  assert.doesNotMatch(coordinator, /github.event.workflow_run.event == 'workflow_dispatch'/);
  assert.doesNotMatch(coordinator, /pull_request_target|^  pull_request:/m);
  assert.match(coordinator, /ref: main/);
  assert.match(coordinator, /persist-credentials: false/);
});


test("cumulative two-call inference budget is initialized and persisted across every workflow continuation", () => {
  assert.match(coordinator, /session_inference_call_count:\s*$/m);
  assert.match(coordinatorSource, /session_inference_call_count:\s*"0"/);
  assert.match(coordinatorSource, /continuation\.inferenceCallCount \?\? inputs\.session_inference_call_count/);
  assert.match(coordinatorSource, /parseSessionInferenceCallCount\(/);
  assert.match(coordinatorSource, /analyzeFailure\(ghToken, gate\.pr, gate\.failures, env, inferenceBudget\)/);
  assert.match(coordinatorSource, /inferenceBudget\.count \+= 1/);
  assert.match(coordinatorSource, /attachSessionInferenceBudget\(/);
  assert.match(coordinatorSource, /session_inference_call_count: currentCallCount \+ index \+ 1/);
  assert.match(coordinatorSource, /canFitInferenceCallBudget\(inferenceBudget\.count, jobPayloads\.length\)/);
  assert.match(coordinatorSource, /inferenceCallCount: inferenceBudget\.count/);
  assert.match(coordinator, /session_inference_call_count:[\s\S]*?default: "0"/);
  assert.match(coordinatorSource, /MAX_INFERENCE_CALLS_PER_SESSION = 2/);
});

test("provider pauses resume the same repair session in bounded chunks without an attempt cap", () => {
  assert.ok(coordinatorSource.includes("calculateWorkerPauseDelayMs("));
  assert.ok(coordinatorSource.includes("isAutomaticallyResumableWorkerState(proposal.service_state)"));
  assert.ok(coordinatorSource.includes("await sleep(pauseMs)"));
  assert.ok(coordinatorSource.includes("workerRetryCount: nextRetryCount"));
  assert.ok(coordinatorSource.includes("resumeAfterEpochMs"));
  assert.ok(coordinatorSource.includes("retryNotBeforeEpochMs"));
  assert.ok(coordinatorSource.includes("MAX_SINGLE_PROVIDER_WAIT_MS = 4 * 60 * 60 * 1000"));
  // The retry is durably resumed in <=4h chunks; there is no artificial total-day ceiling.
  assert.doesNotMatch(coordinatorSource, /MAX_PROVIDER_RETRY_WAIT_MS/);
  assert.ok(coordinatorSource.includes("SESSION_CONTINUED_FOR_PROVIDER_RETRY"));
  assert.ok(coordinatorSource.includes("worker_retry_count"));
  assert.ok(coordinatorSource.includes("resume_after_epoch_ms"));
  assert.ok(coordinatorSource.includes("retry_not_before_epoch_ms"));
  assert.ok(coordinatorSource.includes("boundedRetryAfterSeconds(retryAfterSeconds)"));
});

test("same repair session rechecks PR head against the Git ref before declaring superseded", () => {
  assert.ok(coordinatorSource.includes("readPRAtExpectedHead(ghToken, number, sha)"));
  assert.ok(coordinatorSource.includes("if (reconciled.superseded)"));
});
test("the original repair session observes explicitly dispatched Android CI failures without a duplicate listener", () => {
  assert.ok(coordinatorSource.includes("isRepairWorkflowEvent(run.event)"));
  assert.ok(coordinatorSource.includes("dispatchCoordinator(ghToken, pr, run, run.event)"));
  assert.ok(coordinatorSource.includes("isValidRepairResumeEvent(origin.event, resumeEvent)"));
  assert.ok(coordinatorSource.includes("await dispatchChecks(ghToken, updated, nextChecks);"));
  assert.ok(coordinatorSource.includes('eventType = "workflow_dispatch";'));
  assert.ok(coordinatorSource.includes("waitForGate(ghToken, number, expected, sha, eventType, started)"));
});

test("repair explicitly dispatches Android CI with all release inputs disabled", () => {
  for (const input of ["build_release", "bootstrap_signed_candidate_only", "acknowledge_public_candidate_artifact", "approved_commit_sha", "production_version_code"]) {
    assert.match(coordinatorSource, new RegExp(input + ":"));
  }
  assert.ok(coordinatorSource.includes("await dispatchChecks(ghToken, updated, nextChecks);"));
  assert.ok(coordinatorSource.includes('eventType = "workflow_dispatch";'));
});

test("runtime main protection uses complete owner attestation without anonymous ruleset API calls", () => {
  assert.match(controllerSource, /async function assertProtection\(ghToken\)[\s\S]*?readAttestation\(ghToken\)/);
  assert.match(controllerSource, /await verifyAttestationOwnerMerge\(ghToken\)/);
  assert.match(controllerSource, /ATTESTATION_MAX_AGE_MS/);
  assert.match(controllerSource, /ATTESTATION_REQUIRED_STATUS_CHECK_MISSING/);
  assert.doesNotMatch(controllerSource, /async function readProtection\(/);
  assert.doesNotMatch(controllerSource, /api\(null, "GET", "\/repos\/" \+ repo \+ "\/rulesets/);
  assert.match(controllerSource, /BYPASS_ATTESTATION_STALE/);
  assert.match(controllerSource, /BLOCKED_MAIN_PROTECTION_ATTESTATION_INVALID/);
});


test("preflight shares the owner attestation gate and API errors identify their route", () => {
  assert.ok(controllerSource.includes('"GITHUB_API_HTTP_" + response.status + ":" + method + " " + path + ":"'));
  assert.ok(controllerSource.includes("export async function verifyProtectionAttestation(ghToken)"));
  assert.ok(preflightSource.includes("await verifyProtectionAttestation(token)"));
  assert.ok(!preflightSource.includes("/rulesets"));
  assert.ok(preflightSource.includes("owner-merged protection attestation v2"));
});

test("write scopes are job-scoped; no approval, merge or main write path exists", () => {
  const [start, repair] = coordinator.split("  repair-coordinator:", 2);
  assert.match(coordinator, /^permissions:\n  contents: read\s*$/m);
  assert.match(start, /start-coordinator:[\s\S]*?actions: write\n      contents: read\n      pull-requests: read/);
  assert.doesNotMatch(start, /contents: write/);
  assert.match(repair, /actions: write\n      contents: write\n      pull-requests: read\n      statuses: read/);
  assert.doesNotMatch(coordinator, /pull-requests: write|git push|gh pr merge|merge_pull_request/i);
  assert.match(security, /"start-coordinator": \{"actions": "write"\}/);
  assert.match(security, /"repair-coordinator": \{"actions": "write", "contents": "write"\}/);
});


test("disabled ingress probe is read-only and must return the authenticated disabled response", () => {
  const [probeJob] = coordinator.split("  repair-coordinator:", 2);
  assert.match(coordinator, /operation:[\s\S]*?options: \[repair, probe\]/);
  assert.match(probeJob, /probe-staging-ingress:[\s\S]*?actions: read[\s\S]*?contents: read[\s\S]*?pull-requests: read/);
  assert.doesNotMatch(probeJob, /contents: write|pull-requests: write/);
  assert.match(probeJob, /BTP_REPAIR_MAX_INPUT_BYTES: .*49152/);
  assert.match(coordinatorSource, /export async function probeWorkerIngress/);
  assert.match(coordinatorSource, /PROBE_REQUIRES_GITHUB_REPAIR_DISABLED/);
  assert.match(coordinatorSource, /PROBE_INGRESS_HMAC_REPLAY_VERIFIED/);
  assert.match(coordinatorSource, /PROBE_INVALID_SIGNATURE_NOT_REJECTED/);
  assert.match(coordinatorSource, /PROBE_DUPLICATE_REPLAY_NOT_REJECTED/);
  assert.match(coordinatorSource, /invalid_signature_status/);
  assert.match(coordinatorSource, /duplicate_delivery_status/);
  assert.match(coordinatorSource, /No CI logs or repository source are included/);
  assert.match(workerSource, /configuredInteger\(env\.MAX_BODY_BYTES, 49_152\)/);
  assert.match(workerSource, /isAllowedStagingCanaryRef/);
  assert.match(workerSource, /isAllowedStagingGeneralPR/);
  assert.match(workerSource, /WORKER_SCOPE_NOT_CONFIGURED/);
  assert.match(workerSource, /REPAIR_SCOPE_NOT_ALLOWED/);
  assert.match(workerSource, /REPAIR_ALLOWED_PR_NUMBER/);
  assert.match(workerSource, /REPAIR_ALLOWED_BRANCH/);
  assert.match(probeStage, /MAX_BODY_BYTES = "49152"/);
  assert.match(probeStage, /REPAIR_SCOPE = "staging-canary"/);
  assert.match(probeStage, /REPAIR_ALLOWED_PR_NUMBER = "209"/);
  assert.ok(probeStage.includes('REPAIR_ALLOWED_BRANCH = "auto-repair-canary/real-cycle-01"'));
  assert.match(probeStage, /preview_urls = false/);
  assert.match(probeStage, /workers_dev = true/);
  assert.match(probeStage, /REPAIR_ENABLED = "false"/);

  assert.match(stage, /MAX_BODY_BYTES = "49152"/);
  assert.match(stage, /REPAIR_SCOPE = "staging-general"/);
  assert.doesNotMatch(stage, /REPAIR_ALLOWED_PR_NUMBER|REPAIR_ALLOWED_BRANCH/);
  assert.match(stage, /preview_urls = false/);
  assert.match(stage, /workers_dev = true/);
  assert.match(stage, /REPAIR_ENABLED = "true"/);
  assert.match(deploy, /default: probe/);
  assert.match(deploy, /confirm_probe_passed/);
  assert.match(deploy, /berkah-pos-btp-android-ci-auto-repair-staging\.berkahtigaputeri\.workers\.dev/);
  assert.match(deploy, /github.actor == 'Andisatriawan'/);
});

test("legacy staging mode stays pinned while staging-general accepts eligible same-repository PRs", () => {
  assert.match(coordinator, /BTP_ANDROID_CI_AUTO_REPAIR_MODE: .*staging/);
  const makePR = (number, ref) => ({
    number,
    state: "open",
    base: { ref: "main", repo: { full_name: "berkah-pos/btp" } },
    head: { ref, sha: "a".repeat(40), repo: { full_name: "berkah-pos/btp" } },
  });
  const pinnedCanary = makePR(209, "auto-repair-canary/real-cycle-01");
  const ordinary = makePR(208, "feature/fix");
  assert.equal(isAllowedRepairScope(makePR(208, "feature/fix"), {}), false);
  assert.equal(isAllowedRepairScope(pinnedCanary, {}), true);
  assert.equal(isAllowedRepairScope(makePR(209, "auto-repair-canary/cycle-01"), {}), false);
  assert.equal(isAllowedRepairScope(ordinary, {
    BTP_ANDROID_CI_AUTO_REPAIR_MODE: "staging-general",
  }), true);
  assert.equal(isAllowedRepairScope({
    ...ordinary, head: { ...ordinary.head, repo: { full_name: "external/btp" } },
  }, { BTP_ANDROID_CI_AUTO_REPAIR_MODE: "staging-general" }), false);
  assert.equal(isAllowedRepairScope(ordinary, {
    BTP_ANDROID_CI_AUTO_REPAIR_MODE: "active",
  }), false);
});

test("coordinator contract tests run in the Worker verification workflow", () => {
  assert.match(workerTests, /android-ci-auto-repair-coordinator-workflow.test.mjs/);
  assert.match(pkg.scripts.test, /coordinator-workflow.test.mjs/);
  assert.match(pkg.scripts.check, /coordinator-workflow.test.mjs/);
});

test("production Worker remains disabled; staging has AI binding and SQLite replay guard", () => {
  assert.match(prod, /workers_dev = false/);
  assert.match(prod, /REPAIR_ENABLED = "false"/);
  assert.match(stage, /workers_dev = true/);
  assert.match(stage, /REPAIR_ENABLED = "true"/);
  assert.match(stage, /binding = "AI"/);
  assert.match(stage, /name = "REPLAY_GUARD"/);
  assert.match(stage, /new_sqlite_classes = \["ReplayGuard"\]/);
  assert.match(stage, /MODEL_ID = "@cf\/google\/gemma-4-26b-a4b-it"/);
  assert.doesNotMatch(stage, /^routes\s*=|custom_domain\s*=/m);
});

test("Cloudflare deployment is manual and staging-only", () => {
  assert.match(deploy, /workflow_dispatch:/);
  assert.match(deploy, /github.actor == 'Andisatriawan'/);
  assert.match(deploy, /wrangler\.staging\.toml/);
  assert.doesNotMatch(deploy, /--config tools\/android-ci-auto-repair-worker\/wrangler\.toml/);
  assert.match(deploy, /CLOUDFLARE_API_TOKEN/);
  assert.match(deploy, /CLOUDFLARE_ACCOUNT_ID/);
  assert.match(deploy, /BTP_REPAIR_HMAC_SECRET/);
});

test("attestation binds both owner-read main rulesets and full policy snapshot", () => {
  assert.equal(attestation.schema_version, 2);
  assert.equal(attestation.owner, "Andisatriawan");
  assert.equal(attestation.rulesets.length, 2);
  for (const ruleset of attestation.rulesets) {
    assert.equal(ruleset.target, "branch");
    assert.equal(ruleset.source_type, "Repository");
    assert.equal(ruleset.enforcement, "active");
    assert.equal(ruleset.default_branch, "main");
    assert.deepEqual(ruleset.ref_name_include, ["~DEFAULT_BRANCH"]);
    assert.deepEqual(ruleset.ref_name_exclude, []);
    assert.deepEqual(
      new Set(ruleset.required_rule_types),
      new Set(["deletion", "non_fast_forward", "pull_request", "required_status_checks"]),
    );
    assert.equal(ruleset.required_status_checks.some(
      check => check.context === "BERKAH POS Required CI Gate" && check.integration_id === 15368
    ), true);
    assert.equal(ruleset.bypass_actors_empty, true);
    assert.equal(ruleset.current_user_can_bypass, "never");
  }
  assert.match(attestation.evidence_url, /issues\/134#issuecomment-8209141936$/);
});

test("historical cleanup workflow is not an AI input identity", () => {
  assert.equal(ALLOWED_WORKFLOWS.some(x => x.id === 440020035), false);
  assert.doesNotMatch(stage, /440020035|Owner-approved historical artifact cleanup/);
});
