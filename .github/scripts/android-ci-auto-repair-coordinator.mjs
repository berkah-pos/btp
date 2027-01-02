import { execFileSync, spawnSync } from "node:child_process";
import { randomUUID } from "node:crypto";
import { readFileSync, appendFileSync } from "node:fs";
import { pathToFileURL } from "node:url";
import {
  signRawBody, redactTree, isSafeRepositoryPath, validateProposal, validateEnvelope,
} from "../../tools/android-ci-auto-repair-worker/src/protocol.mjs";
import { validateAndApplyPatch } from "../../tools/android-ci-auto-repair-worker/src/patch-validator.mjs";

export const REPOSITORY = "berkah-pos/btp";
export const REPOSITORY_ID = 1474087252;
export const REQUIRED_CONTEXT = "BERKAH POS Required CI Gate";
export const REQUIRED_INTEGRATION_ID = 15368;
export const COORDINATOR_WORKFLOW_PATH = ".github/workflows/android-ci-auto-repair-coordinator.yml";
export const ATTESTATION_PATH = "tools/android-ci-auto-repair-worker/attestations/main-protection.json";
export const ATTESTATION_MAX_AGE_MS = 30 * 24 * 60 * 60 * 1000;
export const ALLOWED_WORKFLOWS = [
  { id: 432452966, name: "Android CI", path: ".github/workflows/android-ci.yml" },
  { id: 432668438, name: "POS and Room v1 to v8 Instrumentation Tests", path: ".github/workflows/room-migration-tests.yml" },
  { id: 432655592, name: "CI Admission Check", path: ".github/workflows/ci-admission-check.yml" },
  { id: 471062158, name: "Required CI Gate Signal", path: ".github/workflows/required-ci-gate-signal.yml" },
  { id: 471142392, name: "Android CI Auto-Repair Worker Tests", path: ".github/workflows/android-ci-auto-repair-worker-tests.yml" },
  { id: 469782971, name: "Android PR Repair Worker Tests", path: ".github/workflows/android-pr-repair-worker-tests.yml" },
];

const API = "https://api.github.com";
const WORKER_LIMIT = 7 * 1024 * 1024;
const WEBSITE_REPOSITORY = "berkah-pos/Berkahtigaputeri";
const MAIN_RULESET_IDENTITIES = new Map([
  [REPOSITORY, { id: 30666344, name: "BERKAH POS - Protect main" }],
  [WEBSITE_REPOSITORY, { id: 30667929, name: "BERKAH POS - Protect main" }],
]);
const ATTESTATION_OWNER = "Andisatriawan";
const EVIDENCE_URL_RE = /^https:\/\/github\.com\/berkah-pos\/Berkahtigaputeri\/issues\/134#issuecomment-\d+$/;
const LOG_PART_SIZE = 40_000;
const SESSION_WINDOW_MS = 330 * 60 * 1000;
const MAX_SINGLE_PROVIDER_WAIT_MS = 4 * 60 * 60 * 1000;
const sleep = (ms) => new Promise((resolve) => setTimeout(resolve, ms));


const MAX_CONTEXT_FOLLOW_UPS = 1;
export const MAX_INFERENCE_CALLS_PER_SESSION = 2;
const PROMPT04_UPDATE_PRESERVATION = Object.freeze({
  id: "PROMPT04_UPDATE_APK_REPLACEMENT_PRESERVATION",
  title: "Preserve the previously verified APK when a replacement download or promotion fails.",
  acceptance_criteria: Object.freeze([
    "A failed promotion must leave the existing verified destination APK present and byte-identical to its pre-promotion contents.",
    "A failed replacement or exception may remove only the incomplete temporary download; it must never delete the previously verified destination as generic cleanup.",
    "A successful promotion may replace the destination only after the temporary APK is fully downloaded and has passed the existing maximum-size, Content-Length, SHA-256, HTTPS-host, Application ID, versionCode, versionName, non-debuggable, and installed-signer continuity checks.",
    "Promotion must not leave the destination missing if the underlying file move/rename fails; use a safe backup/restore or atomic replace strategy appropriate to the Android filesystem and verify failure paths.",
    "Keep the update cache inside the application's private files directory. Do not change Android permissions, Application ID, namespace, network hosts, POS local-first boundaries, signing configuration, or Production release/versionCode policy.",
    "Preserve both regression tests: failed promotion preserves old bytes; successful promotion replaces old bytes with the verified temporary file. Do not delete, weaken, skip, or rewrite these assertions to obtain green CI.",
  ]),
  required_source_paths: Object.freeze([
    "app/src/main/java/id/berkahtigaputeri/basicpos/data/update/AppUpdateManager.kt",
    "app/src/main/java/id/berkahtigaputeri/basicpos/data/update/UpdateIntegrity.kt",
    "app/src/test/java/id/berkahtigaputeri/basicpos/licensing/UpdateIntegrityTest.kt",
  ]),
});

export function repairTaskContractForPR(pr) {
  const current = validatePR(pr);
  if (current.number !== 247 ||
      current.head.ref !== "feat/prompt04-update-download-preservation" ||
      current.base.ref !== "main") return null;
  return {
    id: PROMPT04_UPDATE_PRESERVATION.id,
    title: PROMPT04_UPDATE_PRESERVATION.title,
    acceptance_criteria: [...PROMPT04_UPDATE_PRESERVATION.acceptance_criteria],
    required_source_paths: [...PROMPT04_UPDATE_PRESERVATION.required_source_paths],
  };
}

export function buildInitialRepairSourcePaths(pr, changedPaths, jobs) {
  if (!Array.isArray(changedPaths) || !Array.isArray(jobs)) {
    throw new TypeError("Invalid initial repair source path inputs.");
  }
  const contract = repairTaskContractForPR(pr);
  const ordered = [
    ...(contract?.required_source_paths ?? []),
    ...changedPaths,
    ...logPaths(jobs),
  ];
  return [...new Set(ordered.filter(isSafeRepositoryPath))];
}

export function parseSessionInferenceCallCount(value) {
  if (typeof value !== "string" || !/^(?:0|1|2)$/.test(value)) {
    throw new TypeError("Invalid session inference call count.");
  }
  return Number(value);
}

export function canFitInferenceCallBudget(inferenceCallCount, plannedRequestCount) {
  if (!Number.isSafeInteger(inferenceCallCount) || inferenceCallCount < 0 ||
      !Number.isSafeInteger(plannedRequestCount) || plannedRequestCount < 0) {
    throw new TypeError("Invalid inference call budget inputs.");
  }
  return inferenceCallCount + plannedRequestCount <= MAX_INFERENCE_CALLS_PER_SESSION;
}

export function attachSessionInferenceBudget(payloads, sessionId, currentCallCount) {
  if (!Array.isArray(payloads) ||
      typeof sessionId !== "string" || !/^[A-Za-z0-9._:-]{16,128}$/.test(sessionId) ||
      !Number.isSafeInteger(currentCallCount) || currentCallCount < 0 ||
      currentCallCount > MAX_INFERENCE_CALLS_PER_SESSION ||
      payloads.some((payload) => !payload || typeof payload !== "object" || Array.isArray(payload))) {
    throw new TypeError("Invalid session inference metadata inputs.");
  }
  return payloads.map((payload, index) => ({
    ...payload,
    repair_session_id: sessionId,
    session_inference_call_count: currentCallCount + index + 1,
  }));
}

export function buildInferenceCallBudgetResult({
  inferenceCallCount = 0,
  plannedRequestCount = 0,
  inferenceInvoked = false,
} = {}) {
  if (!Number.isSafeInteger(inferenceCallCount) || inferenceCallCount < 0 ||
      !Number.isSafeInteger(plannedRequestCount) || plannedRequestCount < 0) {
    throw new TypeError("Invalid inference call budget result inputs.");
  }
  return {
    decision: "non_actionable",
    reason_code: "WORKER_INFERENCE_CALL_BUDGET_EXCEEDED",
    inference_invoked: inferenceInvoked === true,
    inference_call_count: inferenceCallCount,
    planned_request_count: plannedRequestCount,
    max_inference_calls_per_session: MAX_INFERENCE_CALLS_PER_SESSION,
    summary: "The complete diagnostic evidence requires more model requests than the two-call session budget allows.",
    diagnosis: "The coordinator stopped before sending a partial set of measured evidence batches. No additional inference request was made and no patch was applied. Reduce the diagnostic envelope or start a separately authorized repair session after reviewing provider usage.",
    patch: [],
    context_requests: [],
    regression_test_plan: [],
  };
}

export function buildContextFollowUpLimitResult({
  contextRequests = [],
  followUpCount = 0,
  inferenceInvoked = false,
  inferenceCallCount = 0,
} = {}) {
  if (!Array.isArray(contextRequests) ||
      !Number.isSafeInteger(followUpCount) || followUpCount < 0) {
    throw new TypeError("Invalid context follow-up limit result.");
  }
  return {
    decision: "non_actionable",
    reason_code: "WORKER_CONTEXT_FOLLOWUP_LIMIT_REACHED",
    inference_invoked: inferenceInvoked === true,
    inference_call_count: inferenceCallCount,
    max_inference_calls_per_session: MAX_INFERENCE_CALLS_PER_SESSION,
    context_follow_up_count: followUpCount,
    context_request_count: contextRequests.length,
    summary: "The model requested more context after the single focused follow-up; the repair stopped without applying a patch.",
    diagnosis: "The coordinator supplied the prioritized task sources and one additional measured context pass. A further request would create another inference round, so this session stopped safely. The next repair cycle may use the complete updated failure evidence and history.",
    patch: [],
    context_requests: [],
    regression_test_plan: [],
  };
}

export function gitReferencePaths(repository, branch) {
  if (typeof repository !== "string" || !repository.trim() ||
      typeof branch !== "string" || !branch.trim() ||
      branch.startsWith("/") || branch.endsWith("/") ||
      branch.split("/").some((part) => !part || part === "." || part === "..")) {
    throw new TypeError("Invalid Git reference repository or branch.");
  }
  const ref = "heads/" + branch.split("/").map(encodeURIComponent).join("/");
  const base = "/repos/" + repository + "/git/";
  return {
    read: base + "ref/" + ref,
    update: base + "refs/" + ref,
  };
}

export async function waitForPRHead(
  ghToken, number, branch, expectedSha, request = api, pause = sleep,
) {
  if (!Number.isSafeInteger(number) || number <= 0 ||
      typeof branch !== "string" || !branch ||
      !/^[0-9a-f]{40}$/i.test(expectedSha || "") ||
      typeof request !== "function" || typeof pause !== "function") {
    throw new TypeError("Invalid PR head visibility check inputs.");
  }

  const prPath = "/repos/" + REPOSITORY + "/pulls/" + number;
  const refPath = gitReferencePaths(REPOSITORY, branch).read;
  let delay = 250;
  for (let attempt = 0; attempt < 8; attempt += 1) {
    const current = validatePR(await request(ghToken, "GET", prPath), { number, branch });
    if (current.head.sha === expectedSha) return current;

    // GitHub may briefly lag the PR representation after the underlying Git ref
    // has already advanced. Wait only while the exact expected ref is still current.
    const ref = await request(ghToken, "GET", refPath);
    if (ref.object?.sha !== expectedSha) throw new Error("PR_HEAD_CHANGED");

    if (attempt < 7) {
      await pause(delay);
      delay = Math.min(delay * 2, 4_000);
    }
  }
  throw new Error("PR_HEAD_VISIBILITY_TIMEOUT");
}

export async function readPRAtExpectedHead(
  ghToken, number, expectedSha, request = api, pause = sleep,
) {
  if (!Number.isSafeInteger(number) || number <= 0 ||
      !/^[0-9a-f]{40}$/i.test(expectedSha || "") ||
      typeof request !== "function" || typeof pause !== "function") {
    throw new TypeError("Invalid expected PR head reconciliation inputs.");
  }
  const prPath = "/repos/" + REPOSITORY + "/pulls/" + number;
  const initial = validatePR(await request(ghToken, "GET", prPath), { number });
  if (initial.head.sha === expectedSha) return { pr: initial };

  try {
    return {
      pr: await waitForPRHead(
        ghToken, number, initial.head.ref, expectedSha, request, pause,
      ),
    };
  } catch (error) {
    if (!(error instanceof Error) || error.message !== "PR_HEAD_CHANGED") throw error;
    const ref = await request(
      ghToken, "GET", gitReferencePaths(REPOSITORY, initial.head.ref).read,
    );
    const currentSha = ref?.object?.sha;
    if (!/^[0-9a-f]{40}$/i.test(currentSha || "") || currentSha === expectedSha) {
      throw error;
    }
    return { superseded: true, current_head_sha: currentSha };
  }
}

function isSafeRepairBranch(branch) {
  if (typeof branch !== "string" || branch.length < 1 || branch.length > 255 ||
      !/^[A-Za-z0-9][A-Za-z0-9._/-]*$/.test(branch) ||
      branch.includes("..") || branch.includes("//") || branch.endsWith("/")) return false;
  return branch.split("/").every((part) =>
    part.length > 0 && part !== "." && part !== ".." &&
    !part.startsWith(".") && !part.endsWith(".") &&
    !part.toLowerCase().endsWith(".lock")
  );
}

export function isAllowedRepairScope(pr, env = {}) {
  const mode = env.BTP_ANDROID_CI_AUTO_REPAIR_MODE || "staging";
  try {
    validatePR(pr);
  } catch {
    return false;
  }
  if (!Number.isSafeInteger(pr.number) || pr.number < 1 ||
      !isSafeRepairBranch(pr.head.ref) || pr.head.ref === "main") return false;

  if (mode === "staging") {
    // Backward-compatible canary-only mode until the general staging Worker
    // and repository variable are deliberately switched together.
    return Number(pr.number) === 209 &&
      pr.head.ref === "auto-repair-canary/real-cycle-01";
  }
  return mode === "staging-general";
}

export function isRepairEnabled(env = {}) {
  return env.BTP_ANDROID_CI_AUTO_REPAIR_ENABLED === "true" &&
    env.BTP_ANDROID_CI_AUTO_REPAIR_PROTECTION_VERIFIED === "true";
}

export function assertEnabled(env = {}) {
  if (env.BTP_ANDROID_CI_AUTO_REPAIR_ENABLED !== "true") {
    throw new Error("REPAIR_DISABLED_BY_DEFAULT");
  }
  if (env.BTP_ANDROID_CI_AUTO_REPAIR_PROTECTION_VERIFIED !== "true") {
    throw new Error("MAIN_PROTECTION_NOT_VERIFIED");
  }
}

export function validateAttestation(record, now = Date.now()) {
  if (!record || typeof record !== "object" || Array.isArray(record)) {
    return ["ATTESTATION_UNREADABLE"];
  }

  const problems = [];
  if (record.schema_version !== 2) problems.push("ATTESTATION_SCHEMA_VERSION_INVALID");
  if (record.repository !== REPOSITORY) problems.push("ATTESTATION_REPOSITORY_MISMATCH");
  if (record.owner !== ATTESTATION_OWNER) problems.push("ATTESTATION_OWNER_MISMATCH");

  const checkedAt = typeof record.checked_at === "string" ? Date.parse(record.checked_at) : NaN;
  if (!Number.isFinite(checkedAt) ||
      !/^\d{4}-\d{2}-\d{2}T\d{2}:\d{2}:\d{2}(?:\.\d{1,3})?Z$/.test(record.checked_at)) {
    problems.push("ATTESTATION_TIMESTAMP_INVALID");
  } else {
    if (checkedAt > now + 5 * 60 * 1000) problems.push("ATTESTATION_TIMESTAMP_IN_FUTURE");
    if (now - checkedAt > ATTESTATION_MAX_AGE_MS) problems.push("ATTESTATION_STALE");
  }

  if (typeof record.evidence_url !== "string" || !EVIDENCE_URL_RE.test(record.evidence_url)) {
    problems.push("ATTESTATION_EVIDENCE_REFERENCE_INVALID");
  }
  if (!Array.isArray(record.rulesets) || record.rulesets.length !== 2) {
    problems.push("ATTESTATION_RULESETS_MISSING");
    return [...new Set(problems)];
  }

  const allowedRepositories = new Set([REPOSITORY, WEBSITE_REPOSITORY]);
  const entries = new Map();
  const repositoriesSeen = new Set();
  for (const item of record.rulesets) {
    if (!item || typeof item !== "object" || Array.isArray(item)) {
      problems.push("ATTESTATION_RULESET_INVALID");
      continue;
    }
    if (!allowedRepositories.has(item.repository)) {
      problems.push("ATTESTATION_RULESET_REPOSITORY_INVALID");
      continue;
    }
    if (!Number.isSafeInteger(item.id) || item.id <= 0) {
      problems.push("ATTESTATION_RULESET_ID_INVALID");
      continue;
    }
    if (typeof item.name !== "string" || !item.name.trim()) {
      problems.push("ATTESTATION_RULESET_NAME_MISSING:" + item.id);
      continue;
    }

    const key = item.repository + "#" + item.id;
    const expectedIdentity = MAIN_RULESET_IDENTITIES.get(item.repository);
    if (!expectedIdentity || item.id !== expectedIdentity.id || item.name !== expectedIdentity.name) {
      problems.push("ATTESTATION_RULESET_IDENTITY_MISMATCH:" + key);
    }
    if (entries.has(key)) {
      problems.push("ATTESTATION_RULESET_DUPLICATE:" + key);
      continue;
    }
    entries.set(key, item);
    if (repositoriesSeen.has(item.repository)) {
      problems.push("ATTESTATION_RULESET_MULTIPLE_FOR_REPOSITORY:" + item.repository);
    }
    repositoriesSeen.add(item.repository);

    if (item.target !== "branch") problems.push("ATTESTATION_RULESET_TARGET_INVALID:" + key);
    if (item.source_type !== "Repository") problems.push("ATTESTATION_RULESET_SOURCE_INVALID:" + key);
    if (item.enforcement !== "active") problems.push("ATTESTATION_RULESET_NOT_ACTIVE:" + key);
    if (item.default_branch !== "main") problems.push("ATTESTATION_DEFAULT_BRANCH_NOT_MAIN:" + key);
    if (!Array.isArray(item.ref_name_include) ||
        item.ref_name_include.length !== 1 ||
        item.ref_name_include[0] !== "~DEFAULT_BRANCH" ||
        !Array.isArray(item.ref_name_exclude) ||
        item.ref_name_exclude.length !== 0) {
      problems.push("ATTESTATION_RULESET_SCOPE_INVALID:" + key);
    }

    if (!Array.isArray(item.required_rule_types)) {
      problems.push("ATTESTATION_RULE_TYPES_MISSING:" + key);
    } else {
      const ruleTypes = new Set(item.required_rule_types);
      for (const required of ["deletion", "non_fast_forward", "pull_request", "required_status_checks"]) {
        if (!ruleTypes.has(required)) {
          problems.push("ATTESTATION_RULE_TYPE_MISSING:" + key + ":" + required);
        }
      }
    }

    if (!Number.isSafeInteger(item.required_approving_review_count) ||
        item.required_approving_review_count < 0) {
      problems.push("ATTESTATION_APPROVAL_POLICY_INVALID:" + key);
    }
    if (!Array.isArray(item.required_status_checks) ||
        !item.required_status_checks.some((check) =>
          check?.context === REQUIRED_CONTEXT &&
          Number(check?.integration_id) === REQUIRED_INTEGRATION_ID
        )) {
      problems.push("ATTESTATION_REQUIRED_STATUS_CHECK_MISSING:" + key);
    }
    if (item.bypass_actors_empty !== true) {
      problems.push("ATTESTATION_BYPASS_NOT_EMPTY:" + key);
    }
    if (item.current_user_can_bypass !== "never") {
      problems.push("ATTESTATION_CURRENT_USER_BYPASS_ALLOWED:" + key);
    }
  }

  for (const repository of allowedRepositories) {
    if (!repositoriesSeen.has(repository)) {
      problems.push("ATTESTATION_REPOSITORY_RULESET_MISSING:" + repository);
    }
  }
  return [...new Set(problems)];
}

export function measureModelInputBytes(payload) {
  const request = {
    ...payload,
    delivery_id: "btp-" + "0".repeat(32),
    sent_at: 1798453924000,
  };
  return Buffer.byteLength(JSON.stringify(request), "utf8");
}

function assertModelInputBudget(bodyBytes, env) {
  const inputBudget = Number(env.BTP_REPAIR_MAX_INPUT_BYTES);
  if (!Number.isSafeInteger(inputBudget) || inputBudget < 1024 || inputBudget > WORKER_LIMIT) {
    throw new Error("WORKER_INPUT_BUDGET_NOT_CONFIGURED");
  }
  if (bodyBytes > inputBudget) {
    throw new Error("WORKER_MODEL_INPUT_BUDGET_EXCEEDED:" + bodyBytes + ":" + inputBudget);
  }
}

export function classifyWorkflowOutcomes(values) {
  const completed = values.filter((run) => run?.status === "completed");
  return {
    failed: completed.filter((run) => ["failure", "timed_out"].includes(run.conclusion)),
    cancelled: completed.filter((run) => run.conclusion === "cancelled"),
    other: completed.filter((run) =>
      !["success", "failure", "timed_out", "cancelled"].includes(run.conclusion)
    ),
  };
}

function boundedRetryAfterSeconds(value) {
  const text = typeof value === "number" ? String(value) :
    typeof value === "string" ? value.trim() : "";
  let seconds = null;

  if (/^\d{1,16}$/.test(text)) {
    seconds = Number(text);
  } else if (text) {
    const retryAt = Date.parse(text);
    if (Number.isFinite(retryAt)) {
      seconds = Math.ceil((retryAt - Date.now()) / 1000);
    }
  }

  if (!Number.isSafeInteger(seconds) || seconds < 1) return null;
  const milliseconds = seconds * 1000;
  if (!Number.isSafeInteger(milliseconds) || !Number.isSafeInteger(Date.now() + milliseconds)) return null;
  return seconds;
}

export function sanitizeModelResponseDiagnostics(value) {
  if (!value || typeof value !== "object" || Array.isArray(value)) return null;
  const result = {};
  if (Number.isSafeInteger(value.response_length) &&
      value.response_length >= 0 && value.response_length <= 1_000_000) {
    result.response_length = value.response_length;
  }
  if (Number.isSafeInteger(value.quote_count) &&
      value.quote_count >= 0 && value.quote_count <= 1_000_000) {
    result.quote_count = value.quote_count;
  }
  for (const key of [
    "starts_with_fence",
    "ends_with_fence",
    "has_opening_brace",
    "has_closing_brace",
    "quote_count_is_odd",
    "trailing_comma_detected",
    "parses_after_trailing_comma_strip",
  ]) {
    if (typeof value[key] === "boolean") result[key] = value[key];
  }
  if (["length", "stop", "unknown"].includes(value.finish_reason)) {
    result.finish_reason = value.finish_reason;
  }
  if (["raw", "fenced", "embedded", "none"].includes(value.json_extraction)) {
    result.json_extraction = value.json_extraction;
  }
  const schemaIssues = new Set([
    "PROPOSAL_NOT_OBJECT",
    "SCHEMA_VERSION_INVALID",
    "DECISION_INVALID",
    "SUMMARY_INVALID",
    "DIAGNOSIS_INVALID",
    "REQUIRED_ARRAY_INVALID",
    "PATCH_ENTRY_INVALID",
    "PATCH_OPERATION_MISSING",
    "PATCH_OPERATION_UNSUPPORTED",
    "PATCH_OPERATION_INVALID",
    "PATCH_PATH_INVALID",
    "PATCH_CONTENT_INVALID",
    "PATCH_RENAME_DESTINATION_INVALID",
    "CONTEXT_REQUEST_INVALID",
    "REGRESSION_TEST_INVALID",
    "PATCH_DECISION_EMPTY",
    "NON_PATCH_HAS_OPERATIONS",
    "OTHER_SCHEMA_INVALID",
  ]);
  if (schemaIssues.has(value.schema_issue)) result.schema_issue = value.schema_issue;
  return Object.keys(result).length > 0 ? result : null;
}

export function classifyWorkerFailureResponse(status, body, retryAfterHeader = null) {
  const retryAfter = boundedRetryAfterSeconds(body?.retry_after_seconds) ??
    boundedRetryAfterSeconds(retryAfterHeader);
  const safeProviderErrorClasses = new Set([
    "ERROR", "TYPE_ERROR", "RANGE_ERROR", "ABORT_ERROR",
    "TIMEOUT_ERROR", "INTERNAL_ERROR", "DOM_EXCEPTION", "UNKNOWN",
  ]);
  const providerErrorClass = safeProviderErrorClasses.has(body?.provider_error_class)
    ? body.provider_error_class : null;
  const safeProviderMessageClasses = new Set([
    "NETWORK_TRANSPORT_FAILURE", "REQUEST_TIMEOUT", "PROVIDER_CAPACITY",
    "PROVIDER_QUOTA", "MODEL_NOT_FOUND", "MODEL_ACCESS_DENIED",
    "INPUT_REJECTED", "PROVIDER_INTERNAL", "UNKNOWN_MESSAGE",
  ]);
  const providerMessageClass = safeProviderMessageClasses.has(body?.provider_message_class)
    ? body.provider_message_class : null;
  const safeProviderErrorShapes = new Set([
    "NULL", "UNDEFINED", "STRING", "NUMBER", "BOOLEAN", "SYMBOL",
    "BIGINT", "ARRAY", "ERROR", "FUNCTION", "OBJECT", "UNKNOWN",
  ]);
  const providerErrorShape = safeProviderErrorShapes.has(body?.provider_error_shape)
    ? body.provider_error_shape : null;
  const safeProviderErrorFieldNames = new Set([
    "name", "message", "code", "internalCode", "error_code", "status", "statusCode",
    "cause", "response", "errors", "data", "error", "retryAfter", "retryAfterSeconds",
    "retry_after_seconds", "cause.name", "cause.message", "cause.code",
    "cause.internalCode", "cause.error_code", "cause.status", "cause.statusCode",
    "cause.cause", "cause.response", "cause.errors", "cause.data", "cause.error",
    "response.code", "response.internalCode", "response.error_code", "response.status",
    "response.statusCode", "response.message", "data.code", "data.internalCode",
    "data.error_code", "data.status", "data.statusCode", "data.message",
    "error.code", "error.internalCode", "error.error_code", "error.status",
    "error.statusCode", "error.message", "errors.0.code", "errors.0.internalCode",
    "errors.0.error_code", "errors.0.status", "errors.0.statusCode", "errors.0.message",
  ]);
  const providerErrorFields = Array.isArray(body?.provider_error_fields)
    ? [...new Set(body.provider_error_fields.filter((field) =>
        safeProviderErrorFieldNames.has(field)))].slice(0, 16)
    : [];
  const inferenceDurationMs = Number.isSafeInteger(body?.inference_duration_ms) &&
    body.inference_duration_ms >= 0 && body.inference_duration_ms <= 24 * 60 * 60 * 1000
    ? body.inference_duration_ms : null;

  if (status === 422 && body?.error === "PAYLOAD_NOT_ELIGIBLE") {
    return {
      state: "BLOCKED_PAYLOAD_NOT_ELIGIBLE",
      reason_code: "PAYLOAD_NOT_ELIGIBLE",
      provider_code: null,
      inference_invoked: false,
      retryable: false,
      retry_policy: "CORRECT_COORDINATOR_ENVELOPE_BEFORE_REPAIR_CONTINUATION",
    };
  }

  if (status === 429 &&
      body?.error === "SESSION_BUDGET_EXHAUSTED" &&
      body?.retryable === false &&
      body?.inference_invoked === false) {
    return {
      state: "BLOCKED_SESSION_BUDGET",
      reason_code: "SESSION_BUDGET_EXHAUSTED",
      provider_code: null,
      inference_invoked: false,
      retryable: false,
      retry_policy: "NO_AUTOMATIC_RETRY_OR_SESSION_COUNTER_RESET",
    };
  }

  if (status === 409 &&
      body?.error === "SESSION_BUDGET_SEQUENCE_INVALID" &&
      body?.retryable === false &&
      body?.inference_invoked === false) {
    return {
      state: "BLOCKED_SESSION_BUDGET",
      reason_code: "SESSION_BUDGET_SEQUENCE_INVALID",
      provider_code: null,
      inference_invoked: false,
      retryable: false,
      retry_policy: "NO_AUTOMATIC_RETRY_OR_SESSION_COUNTER_RESET",
    };
  }

  const preInferenceStates = new Map([
    ["WORKER_CONFIGURATION_INCOMPLETE", "BLOCKED_WORKER_CONFIGURATION"],
    ["WORKER_SCOPE_NOT_CONFIGURED", "BLOCKED_WORKER_SCOPE_NOT_CONFIGURED"],
    ["WORKERS_AI_BINDING_UNAVAILABLE", "BLOCKED_WORKERS_AI_BINDING"],
    ["MODEL_ID_NOT_CONFIGURED", "BLOCKED_MODEL_ID_NOT_CONFIGURED"],
    ["WORKER_INPUT_PREPARATION_FAILED", "BLOCKED_WORKER_INPUT_PREPARATION"],
    ["REPLAY_GUARD_UNAVAILABLE", "PENDING_REPLAY_GUARD_UNAVAILABLE"],
    ["REPLAY_GUARD_REJECTED", "BLOCKED_REPLAY_GUARD_REJECTED"],
    ["WORKER_INTERNAL_FAILURE", "BLOCKED_WORKER_INTERNAL_FAILURE"],
  ]);
  if (status >= 500 && status <= 599 &&
      body?.inference_invoked === false &&
      preInferenceStates.has(body?.error)) {
    return {
      state: preInferenceStates.get(body.error),
      reason_code: body.error,
      provider_code: null,
      inference_invoked: false,
      retryable: body.error === "REPLAY_GUARD_UNAVAILABLE",
      retry_policy: body.error === "REPLAY_GUARD_UNAVAILABLE"
        ? "REASSESS_REPLAY_GUARD_BEFORE_SEPARATE_CONTINUATION"
        : "OWNER_CONFIGURATION_OR_DEPENDENCY_REVIEW_REQUIRED",
    };
  }

  const responseFailureStates = new Map([
    ["AI_RESPONSE_EMPTY", "BLOCKED_AI_RESPONSE_EMPTY"],
    ["AI_RESPONSE_NOT_JSON", "BLOCKED_AI_RESPONSE_NOT_JSON"],
    ["AI_RESPONSE_TRUNCATED", "BLOCKED_AI_RESPONSE_TRUNCATED"],
    ["AI_RESPONSE_SCHEMA_INVALID", "BLOCKED_AI_RESPONSE_SCHEMA_INVALID"],
    ["AI_RESPONSE_UNSUPPORTED_SHAPE", "BLOCKED_AI_RESPONSE_UNSUPPORTED_SHAPE"],
  ]);
  if (status === 502 && body?.inference_invoked === true &&
      responseFailureStates.has(body?.error)) {
    const responseDiagnostics = sanitizeModelResponseDiagnostics(body.response_diagnostics);
    return {
      state: responseFailureStates.get(body.error),
      reason_code: body.error,
      provider_code: null,
      inference_invoked: true,
      retryable: false,
      retry_policy: "DO_NOT_APPLY_PATCH_FROM_INVALID_MODEL_RESPONSE",
      ...(responseDiagnostics ? { response_diagnostics: responseDiagnostics } : {}),
    };
  }

  if (status === 502 && body?.error === "AI_RESPONSE_INVALID" &&
      body?.inference_invoked === true) {
    return {
      state: "BLOCKED_AI_RESPONSE_INVALID",
      reason_code: "AI_RESPONSE_INVALID",
      provider_code: null,
      inference_invoked: true,
      retryable: false,
      retry_policy: "DO_NOT_APPLY_PATCH_FROM_INVALID_MODEL_RESPONSE",
    };
  }

  const documentedProviderFailures = new Map([
    [3023, ["AI_ACCOUNT_BLOCKED", 403, "BLOCKED_ACCOUNT_ACCESS", "OWNER_ACCOUNT_ACCESS_REVIEW"]],
    [3041, ["AI_MODEL_ACCESS_DENIED", 403, "BLOCKED_MODEL_ACCESS", "OWNER_MODEL_ACCESS_REVIEW"]],
    [5018, ["AI_MODEL_ACCESS_DENIED", 403, "BLOCKED_MODEL_ACCESS", "OWNER_MODEL_ACCESS_REVIEW"]],
    [5016, ["AI_MODEL_AGREEMENT_REQUIRED", 403, "BLOCKED_MODEL_AGREEMENT", "OWNER_MODEL_AGREEMENT_REVIEW"]],
    [5007, ["AI_MODEL_NOT_FOUND", 400, "BLOCKED_MODEL_CONFIGURATION", "OWNER_MODEL_CONFIGURATION_REVIEW"]],
    [3042, ["AI_MODEL_ID_INVALID", 404, "BLOCKED_MODEL_CONFIGURATION", "OWNER_MODEL_CONFIGURATION_REVIEW"]],
    [5028, ["AI_MODEL_DEPRECATED", 410, "BLOCKED_MODEL_CONFIGURATION", "OWNER_MODEL_CONFIGURATION_REVIEW"]],
    [3006, ["AI_PROVIDER_REQUEST_TOO_LARGE", 413, "BLOCKED_PROVIDER_INPUT_TOO_LARGE", "OWNER_INPUT_BUDGET_REVIEW"]],
  ]);
  if (body?.inference_invoked === true && Number.isSafeInteger(body?.provider_code)) {
    const expected = documentedProviderFailures.get(body.provider_code);
    if (expected && status === expected[1] && body.error === expected[0]) {
      return {
        state: expected[2],
        reason_code: body.error,
        provider_code: body.provider_code,
        provider_http_status: status,
        inference_invoked: true,
        retryable: false,
        action_required: expected[3],
        retry_policy: "NO_AUTOMATIC_RETRY_OR_CONFIGURATION_CHANGE",
      };
    }
    const timeoutByClass = body.provider_code === null &&
      body.provider_error_class === "TIMEOUT_ERROR" &&
      body.error === "AI_REQUEST_TIMEOUT";
    const abortByClass = body.provider_code === null &&
      body.provider_error_class === "ABORT_ERROR" &&
      body.error === "AI_REQUEST_ABORTED";
    if ((body.provider_code === 3007 && status === 408 && body.error === "AI_REQUEST_TIMEOUT") ||
        (body.provider_code === 3008 && status === 408 && body.error === "AI_REQUEST_ABORTED") ||
        (status === 408 && (timeoutByClass || abortByClass))) {
      return {
        state: "PENDING_PROVIDER_UNAVAILABLE",
        reason_code: body.error,
        provider_code: body.provider_code ?? null,
        provider_http_status: Number.isSafeInteger(body.provider_http_status)
          ? body.provider_http_status : status,
        ...(providerErrorClass ? { provider_error_class: providerErrorClass } : {}),
        ...(retryAfter ? { retry_after_seconds: retryAfter } : {}),
        ...(inferenceDurationMs !== null ? { inference_duration_ms: inferenceDurationMs } : {}),
        inference_invoked: true,
        retryable: false,
        retry_policy: "NO_AUTOMATIC_RETRY_AFTER_REQUEST_TIMEOUT_OR_ABORT",
      };
    }
  }

  if (status === 408 && body?.inference_invoked === true &&
      body?.provider_code === null &&
      ((body?.error === "AI_REQUEST_TIMEOUT" && providerErrorClass === "TIMEOUT_ERROR") ||
       (body?.error === "AI_REQUEST_ABORTED" && providerErrorClass === "ABORT_ERROR"))) {
    return {
      state: "PENDING_PROVIDER_UNAVAILABLE",
      reason_code: body.error,
      provider_code: null,
      ...(Number.isSafeInteger(body?.provider_http_status) &&
          body.provider_http_status >= 400 && body.provider_http_status <= 599
        ? { provider_http_status: body.provider_http_status } : {}),
      provider_error_class: providerErrorClass,
      ...(retryAfter ? { retry_after_seconds: retryAfter } : {}),
      ...(inferenceDurationMs !== null ? { inference_duration_ms: inferenceDurationMs } : {}),
      inference_invoked: true,
      retryable: false,
      retry_policy: "NO_AUTOMATIC_RETRY_AFTER_REQUEST_TIMEOUT_OR_ABORT",
    };
  }

  if (status === 503 && body?.error === "AI_PROVIDER_FAILURE" &&
      body?.inference_invoked === true) {
    const providerHttpStatus = Number.isSafeInteger(body?.provider_http_status) &&
      body.provider_http_status >= 400 && body.provider_http_status <= 599
      ? body.provider_http_status : null;
    return {
      state: "PENDING_PROVIDER_UNAVAILABLE",
      reason_code: "AI_PROVIDER_FAILURE",
      provider_code: null,
      ...(providerHttpStatus ? { provider_http_status: providerHttpStatus } : {}),
      ...(providerErrorClass ? { provider_error_class: providerErrorClass } : {}),
      ...(providerMessageClass ? { provider_message_class: providerMessageClass } : {}),
      ...(providerErrorShape ? { provider_error_shape: providerErrorShape } : {}),
      ...(providerErrorFields.length ? { provider_error_fields: providerErrorFields } : {}),
      ...(retryAfter ? { retry_after_seconds: retryAfter } : {}),
      ...(inferenceDurationMs !== null ? { inference_duration_ms: inferenceDurationMs } : {}),
      inference_invoked: true,
      retryable: false,
      retry_policy: "NO_AUTOMATIC_RETRY_UNTIL_PROVIDER_STATE_IS_REASSESSED",
    };
  }

  if (status === 429 && body?.error === "AI_DAILY_QUOTA_EXHAUSTED" &&
      body?.provider_code === 3036) {
    return {
      state: "PENDING_QUOTA",
      reason_code: "AI_DAILY_QUOTA_EXHAUSTED",
      provider_code: 3036,
      inference_invoked: body?.inference_invoked === true,
      retryable: false,
      resume_condition: "PROVIDER_QUOTA_AVAILABILITY_RECONFIRMED",
      retry_policy: "DO_NOT_RETRY_UNTIL_PROVIDER_AVAILABILITY_IS_CONFIRMED",
    };
  }

  if (status === 429 && body?.error === "AI_CAPACITY_UNAVAILABLE" &&
      body?.provider_code === 3040) {
    return {
      state: "PENDING_PROVIDER_CAPACITY",
      reason_code: "AI_CAPACITY_UNAVAILABLE",
      provider_code: 3040,
      inference_invoked: body?.inference_invoked === true,
      retryable: true,
      retry_policy: "EXPONENTIAL_BACKOFF_WITH_JITTER_ON_SEPARATE_CONTINUATION",
      ...(retryAfter ? { retry_after_seconds: retryAfter } : {}),
    };
  }

  if (status === 403 && body?.error === "AI_MODEL_REQUIRES_PAID_PLAN" &&
      body?.provider_code === 5035) {
    return {
      state: "BLOCKED_MODEL_REQUIRES_PAID_PLAN",
      reason_code: "AI_MODEL_REQUIRES_PAID_PLAN",
      provider_code: 5035,
      inference_invoked: body?.inference_invoked === true,
      retryable: false,
      action_required: "OWNER_MODEL_CONFIGURATION_REVIEW",
      retry_policy: "NO_AUTOMATIC_PLAN_OR_MODEL_CHANGE",
    };
  }

  if (status === 429) {
    return {
      state: "PENDING_PROVIDER_THROTTLE",
      reason_code: "UNCLASSIFIED_HTTP_429",
      provider_code: null,
      ...(typeof body?.inference_invoked === "boolean"
        ? { inference_invoked: body.inference_invoked } : {}),
      retryable: true,
      retry_policy: "EXPONENTIAL_BACKOFF_WITH_JITTER_ON_SEPARATE_CONTINUATION",
      ...(retryAfter ? { retry_after_seconds: retryAfter } : {}),
    };
  }

  if (status >= 500 && status <= 599) {
    const legacyAmbiguous = body?.error === "INFERENCE_UNAVAILABLE_OR_INVALID";
    return {
      state: "PENDING_PROVIDER_UNAVAILABLE",
      reason_code: legacyAmbiguous ? "LEGACY_AMBIGUOUS_INFERENCE_FAILURE" : "UNCLASSIFIED_WORKER_5XX",
      provider_code: null,
      ...(typeof body?.inference_invoked === "boolean"
        ? { inference_invoked: body.inference_invoked } : {}),
      retryable: false,
      retry_policy: "REASSESS_WORKER_AND_PROVIDER_STATE_BEFORE_SEPARATE_CONTINUATION",
      ...(retryAfter ? { retry_after_seconds: retryAfter } : {}),
    };
  }

  return null;
}

export function buildWorkerPauseProposal(workerState) {
  const common = {
    decision: "non_actionable",
    reason_code: workerState.reason_code ?? workerState.state,
    provider_code: workerState.provider_code ?? null,
    ...(typeof workerState.inference_invoked === "boolean"
      ? { inference_invoked: workerState.inference_invoked } : {}),
    ...(Number.isSafeInteger(workerState.provider_http_status) &&
        workerState.provider_http_status >= 400 && workerState.provider_http_status <= 599
      ? { provider_http_status: workerState.provider_http_status } : {}),
    ...(typeof workerState.provider_error_class === "string"
      ? { provider_error_class: workerState.provider_error_class } : {}),
    ...(typeof workerState.provider_message_class === "string"
      ? { provider_message_class: workerState.provider_message_class } : {}),
    ...(typeof workerState.provider_error_shape === "string"
      ? { provider_error_shape: workerState.provider_error_shape } : {}),
    ...(Array.isArray(workerState.provider_error_fields)
      ? { provider_error_fields: workerState.provider_error_fields } : {}),
    ...(Number.isSafeInteger(workerState.inference_duration_ms) &&
        workerState.inference_duration_ms >= 0 &&
        workerState.inference_duration_ms <= 24 * 60 * 60 * 1000
      ? { inference_duration_ms: workerState.inference_duration_ms } : {}),
    ...(workerState.response_diagnostics
      ? { response_diagnostics: sanitizeModelResponseDiagnostics(workerState.response_diagnostics) } : {}),
    retryable: workerState.retryable === true,
    retry_policy: workerState.retry_policy,
    patch: [],
    context_requests: [],
    regression_test_plan: [],
  };

  switch (workerState.state) {
    case "BLOCKED_PAYLOAD_NOT_ELIGIBLE":
      return {
        ...common,
        service_state: workerState.state,
        action_required: "OWNER_REVIEW_COORDINATOR_WORKER_CONTRACT",
        summary: "The Worker rejected the signed diagnostic envelope before replay consumption or model inference.",
        diagnosis: "The Worker returned HTTP 422 PAYLOAD_NOT_ELIGIBLE during shared envelope validation. This check occurs before replay-guard consumption and before Workers AI inference. Correct the coordinator-generated envelope against the Worker protocol; do not weaken Worker validation. The delivery ID was not consumed and no model inference was invoked. No patch was applied.",
      };
    case "BLOCKED_SESSION_BUDGET":
      return {
        ...common,
        service_state: "BLOCKED_SESSION_BUDGET",
        action_required: "NEW_ORIGIN_REPAIR_SESSION_REQUIRED",
        summary: "The two-request inference budget for this repair session is exhausted or its sequence is invalid.",
        diagnosis: workerState.reason_code === "SESSION_BUDGET_EXHAUSTED"
          ? "The ReplayGuard Durable Object rejected this request with SESSION_BUDGET_EXHAUSTED before Workers AI inference. This is the repair-session budget, not Cloudflare provider quota or capacity. Do not wait for a Neurons reset, do not retry this session, and do not generate a replacement delivery ID to bypass the limit. A separate newly failed originating workflow run has a distinct originRunId and may create a new repair session under the same two-request limit. No inference was invoked and no patch was applied."
          : "The ReplayGuard Durable Object rejected an out-of-sequence inference count before Workers AI inference. This is a session-counter integrity failure, not provider quota or capacity. Do not retry or reset the counter. Reconcile the coordinator continuation against the original session and originating workflow run; no inference was invoked and no patch was applied.",
      };
    case "PENDING_QUOTA":
      return {
        ...common,
        service_state: "PENDING_QUOTA",
        resume_condition: "PROVIDER_QUOTA_AVAILABILITY_RECONFIRMED",
        summary: "Workers AI daily quota is exhausted; inference is paused.",
        diagnosis: "Cloudflare provider code 3036 indicates the daily free Neurons allocation is exhausted. No further model request was sent after this response. Resume only after the provider/account reports that inference is available again; do not assume a fixed reset time.",
      };
    case "PENDING_PROVIDER_CAPACITY":
      return {
        ...common,
        service_state: "PENDING_PROVIDER_CAPACITY",
        retry_after_seconds: workerState.retry_after_seconds ?? null,
        summary: "Workers AI capacity is temporarily unavailable; inference is paused.",
        diagnosis: "Cloudflare provider code 3040 indicates temporary capacity exhaustion, not daily quota exhaustion. Resume through a separate continuation using bounded exponential backoff with jitter; honor a valid provider Retry-After hint when present. Do not resend the consumed delivery ID.",
      };
    case "PENDING_PROVIDER_THROTTLE":
      return {
        ...common,
        service_state: "PENDING_PROVIDER_THROTTLE",
        retry_after_seconds: workerState.retry_after_seconds ?? null,
        summary: "The inference endpoint is throttling requests; inference is paused.",
        diagnosis: "The HTTP 429 response did not contain a recognized Workers AI provider code. Do not label it as daily quota exhaustion. Reassess availability and resume only through a separate continuation with bounded backoff; do not resend the consumed delivery ID.",
      };
    case "PENDING_PROVIDER_UNAVAILABLE":
      return {
        ...common,
        service_state: "PENDING_PROVIDER_UNAVAILABLE",
        retry_after_seconds: workerState.retry_after_seconds ?? null,
        summary: "The inference service or Worker failed; the repair session is paused.",
        diagnosis: workerState.inference_invoked === true
          ? "The Worker confirms that the inference call was invoked, but the provider did not return a usable response. Raw provider diagnostics are intentionally not exposed. Reassess provider availability before any separate continuation; do not resend the consumed delivery ID."
          : workerState.inference_invoked === false
            ? "The Worker confirms that inference was not invoked. The request failed before the model call; use the safe reason code to inspect Worker configuration or dependency state. No model inference was performed for this request."
            : "The Worker returned a server error without enough safe metadata to establish whether inference was invoked. Raw provider diagnostics are intentionally not exposed. Do not retry until the Worker is updated to report a safe execution phase.",
      };
    case "BLOCKED_ACCOUNT_ACCESS":
    case "BLOCKED_MODEL_ACCESS":
    case "BLOCKED_MODEL_AGREEMENT":
    case "BLOCKED_MODEL_CONFIGURATION":
    case "BLOCKED_PROVIDER_INPUT_TOO_LARGE":
      return {
        ...common,
        service_state: workerState.state,
        action_required: workerState.action_required ?? "OWNER_PROVIDER_CONFIGURATION_REVIEW",
        summary: "Workers AI returned a documented account, model, or input-limit error; no patch was applied.",
        diagnosis: workerState.state === "BLOCKED_ACCOUNT_ACCESS"
          ? "Workers AI provider code 3023 indicates the account is blocked. Review account access with the owner; no automatic retry, billing change, or account change was attempted."
          : workerState.state === "BLOCKED_MODEL_ACCESS"
            ? "Workers AI provider code 3041 or 5018 indicates this account is not allowed to access the selected model. Review model access with the owner; no automatic model substitution was attempted."
            : workerState.state === "BLOCKED_MODEL_AGREEMENT"
              ? "Workers AI provider code 5016 indicates required model terms have not been accepted. Owner review is required; the coordinator did not accept terms or change account settings."
              : workerState.state === "BLOCKED_PROVIDER_INPUT_TOO_LARGE"
                ? "Workers AI provider code 3006 indicates the model request exceeds the provider input limit. No unchanged retry was attempted; reduce the evidence batch within the existing Worker body budget and revalidate."
                : "Workers AI reported that the configured model is missing, invalid, or deprecated (provider code 5007, 3042, or 5028). Owner model configuration review is required; no automatic model substitution was attempted.",
      };
    case "BLOCKED_WORKER_CONFIGURATION":
      case "BLOCKED_WORKER_SCOPE_NOT_CONFIGURED":
      case "BLOCKED_WORKERS_AI_BINDING":
      case "BLOCKED_MODEL_ID_NOT_CONFIGURED":
      case "BLOCKED_WORKER_INPUT_PREPARATION":
      case "PENDING_REPLAY_GUARD_UNAVAILABLE":
      case "BLOCKED_REPLAY_GUARD_REJECTED":
      case "BLOCKED_WORKER_INTERNAL_FAILURE":
      case "BLOCKED_AI_RESPONSE_INVALID":
      case "BLOCKED_AI_RESPONSE_EMPTY":
      case "BLOCKED_AI_RESPONSE_NOT_JSON":
      case "BLOCKED_AI_RESPONSE_TRUNCATED":
      case "BLOCKED_AI_RESPONSE_SCHEMA_INVALID":
      case "BLOCKED_AI_RESPONSE_UNSUPPORTED_SHAPE":
      case "BLOCKED_MODEL_REQUIRES_PAID_PLAN":
      return {
        ...common,
        service_state: workerState.state,
        action_required: workerState.state === "BLOCKED_MODEL_REQUIRES_PAID_PLAN"
          ? "OWNER_MODEL_CONFIGURATION_REVIEW" : "OWNER_REVIEW_WORKER_FAILURE_CLASSIFICATION",
        summary: "Auto-Repair is safely paused because a required Worker component or model response is not ready.",
        diagnosis: workerState.state === "BLOCKED_AI_RESPONSE_TRUNCATED"
          ? "Workers AI was invoked, but the response ended before a complete JSON object could be extracted. The response length, fence markers, and completion reason are recorded as shape-only diagnostics. No patch was applied."
          : workerState.state === "BLOCKED_AI_RESPONSE_EMPTY"
            ? "Workers AI was invoked but returned an empty text response. No patch was applied."
            : workerState.state === "BLOCKED_AI_RESPONSE_NOT_JSON"
              ? "Workers AI was invoked but the response did not contain a parseable JSON object. A complete fenced or embedded JSON object is accepted; no patch was applied."
              : workerState.state === "BLOCKED_AI_RESPONSE_SCHEMA_INVALID"
                ? "Workers AI returned parseable JSON, but it did not satisfy the required proposal schema. Patch validation remains strict; no patch was applied."
                : workerState.state === "BLOCKED_AI_RESPONSE_UNSUPPORTED_SHAPE"
                  ? "Workers AI returned a response shape that the Worker does not support. No raw response content is exposed and no patch was applied."
                  : workerState.inference_invoked === true
                    ? "The Worker confirms that an inference request was invoked, but it could not provide an eligible structured proposal. No patch was applied. Review the allowlisted reason code before a separate continuation."
                    : "The Worker confirms that inference was not invoked. This failure occurred in configuration, scope validation, input preparation, or replay protection. No model request was made for this request.",
      };
    default:
      throw new TypeError("Unrecognized Worker pause state.");
  }
}

export function buildRepairPauseResult(prNumber, headSha, proposal) {
  if (!Number.isSafeInteger(prNumber) || prNumber < 1 ||
      typeof headSha !== "string" || !/^[a-f0-9]{40}$/i.test(headSha) ||
      !proposal || typeof proposal.service_state !== "string") {
    throw new TypeError("Invalid repair pause result inputs.");
  }

  const allowedProviderErrorClasses = new Set([
    "ERROR", "TYPE_ERROR", "RANGE_ERROR", "ABORT_ERROR",
    "TIMEOUT_ERROR", "INTERNAL_ERROR", "DOM_EXCEPTION", "UNKNOWN",
  ]);
  const result = {
    state: proposal.service_state,
    pr_number: prNumber,
    head_sha: headSha,
    reason_code: typeof proposal.reason_code === "string"
      ? proposal.reason_code : proposal.service_state,
    provider_code: Number.isSafeInteger(proposal.provider_code) && proposal.provider_code > 0
      ? proposal.provider_code : null,
    retry_after_seconds: Number.isSafeInteger(proposal.retry_after_seconds) &&
      proposal.retry_after_seconds >= 1 && proposal.retry_after_seconds <= 86400
      ? proposal.retry_after_seconds : null,
    retry_policy: proposal.retry_policy,
    resume_condition: proposal.resume_condition,
    action_required: proposal.action_required,
    summary: proposal.summary,
    diagnosis: proposal.diagnosis,
  };

  if (typeof proposal.inference_invoked === "boolean") {
    result.inference_invoked = proposal.inference_invoked;
  }
  if (typeof proposal.retryable === "boolean") {
    result.retryable = proposal.retryable;
  }
  if (Number.isSafeInteger(proposal.provider_http_status) &&
      proposal.provider_http_status >= 400 && proposal.provider_http_status <= 599) {
    result.provider_http_status = proposal.provider_http_status;
  }
  if (allowedProviderErrorClasses.has(proposal.provider_error_class)) {
    result.provider_error_class = proposal.provider_error_class;
  }
  const allowedProviderMessageClasses = new Set([
    "NETWORK_TRANSPORT_FAILURE", "REQUEST_TIMEOUT", "PROVIDER_CAPACITY",
    "PROVIDER_QUOTA", "MODEL_NOT_FOUND", "MODEL_ACCESS_DENIED",
    "INPUT_REJECTED", "PROVIDER_INTERNAL", "UNKNOWN_MESSAGE",
  ]);
  if (allowedProviderMessageClasses.has(proposal.provider_message_class)) {
    result.provider_message_class = proposal.provider_message_class;
  }
  const allowedProviderErrorShapes = new Set([
    "NULL", "UNDEFINED", "STRING", "NUMBER", "BOOLEAN", "SYMBOL",
    "BIGINT", "ARRAY", "ERROR", "FUNCTION", "OBJECT", "UNKNOWN",
  ]);
  if (allowedProviderErrorShapes.has(proposal.provider_error_shape)) {
    result.provider_error_shape = proposal.provider_error_shape;
  }
  const allowedProviderErrorFields = new Set([
    "name", "message", "code", "internalCode", "error_code", "status", "statusCode",
    "cause", "response", "errors", "data", "error", "retryAfter", "retryAfterSeconds",
    "retry_after_seconds", "cause.name", "cause.message", "cause.code",
    "cause.internalCode", "cause.error_code", "cause.status", "cause.statusCode",
    "cause.cause", "cause.response", "cause.errors", "cause.data", "cause.error",
    "response.code", "response.internalCode", "response.error_code", "response.status",
    "response.statusCode", "response.message", "data.code", "data.internalCode",
    "data.error_code", "data.status", "data.statusCode", "data.message",
    "error.code", "error.internalCode", "error.error_code", "error.status",
    "error.statusCode", "error.message", "errors.0.code", "errors.0.internalCode",
    "errors.0.error_code", "errors.0.status", "errors.0.statusCode", "errors.0.message",
  ]);
  if (Array.isArray(proposal.provider_error_fields)) {
    const fields = [...new Set(proposal.provider_error_fields.filter((field) =>
      allowedProviderErrorFields.has(field)))].slice(0, 16);
    if (fields.length) result.provider_error_fields = fields;
  }
  if (Number.isSafeInteger(proposal.inference_duration_ms) &&
      proposal.inference_duration_ms >= 0 &&
      proposal.inference_duration_ms <= 24 * 60 * 60 * 1000) {
    result.inference_duration_ms = proposal.inference_duration_ms;
  }
  if (proposal.response_diagnostics) {
    result.response_diagnostics = sanitizeModelResponseDiagnostics(proposal.response_diagnostics);
  }
  return result;
}

export function isAutomaticallyResumableWorkerState(state) {
  return [
    "PENDING_QUOTA",
    "PENDING_PROVIDER_CAPACITY",
    "PENDING_PROVIDER_THROTTLE",
    "PENDING_REPLAY_GUARD_UNAVAILABLE",
  ].includes(state);
}

export function calculateWorkerPauseDelayMs(
  state,
  retryCount,
  retryAfterSeconds = null,
  random = Math.random,
) {
  if (!isAutomaticallyResumableWorkerState(state) ||
      !Number.isSafeInteger(retryCount) || retryCount < 0 ||
      typeof random !== "function") {
    throw new TypeError("Invalid automatic Worker retry inputs.");
  }
  const sample = random();
  if (!Number.isFinite(sample) || sample < 0 || sample > 1) {
    throw new TypeError("Retry jitter source must return a value from 0 to 1.");
  }

  if (state === "PENDING_QUOTA") {
    // Free-tier daily quota must not be hammered. Re-check slowly, up to a
    // 3.5-hour base interval; jitter keeps each pause below four hours so a
    // single GitHub job can resume the same session.
    const base = Math.min(15 * 60 * 1000 * (2 ** Math.min(retryCount, 8)), 3.5 * 60 * 60 * 1000);
    return Math.round(base * (0.9 + sample * 0.2));
  }

  const base = Math.min(15_000 * (1.5 ** Math.min(retryCount, 12)), 12 * 60 * 1000);
  const jittered = Math.round(base * (0.75 + sample * 0.5));
  const retryAfter = boundedRetryAfterSeconds(retryAfterSeconds);
  return Math.max(jittered, retryAfter ? retryAfter * 1000 : 0);
}

export function formatLogEvidence(logs, maxBytes = Number.MAX_SAFE_INTEGER) {
  if (typeof logs !== "string" || !Number.isSafeInteger(maxBytes) || maxBytes < 512) {
    throw new TypeError("Invalid diagnostic log input.");
  }

  const normalized = logs
    .replace(/\r/g, "")
    .replace(/\u001b\[[0-?]*[ -/]*[@-~]/g, "");
  const lines = normalized.split("\n");
  const anchors = [
    { pattern: /\b[A-Za-z0-9_$.-]*(?:Test|Tests)\s*>\s*.+\bFAILED\b/i, score: 120, before: 3, after: 9 },
    { pattern: /\b(?:AssertionError|ComparisonFailure|TestFailure|CompilationError)\b/i, score: 115, before: 3, after: 8 },
    { pattern: /^\s*e:\s+file:\/\/|^\s*error:\s+/i, score: 110, before: 2, after: 7 },
    { pattern: /^>\s*Task\s+.+\bFAILED\b/i, score: 105, before: 3, after: 8 },
    { pattern: /^\s*\* What went wrong:|Execution failed for task|FAILURE: Build failed/i, score: 100, before: 3, after: 9 },
    { pattern: /^\s*Caused by:|^\s*Suppressed:|^\s*at .+\(.+:\d+\)/i, score: 85, before: 1, after: 5 },
    { pattern: /\b\d+\s+tests? completed,\s*\d+\s+failed\b/i, score: 90, before: 3, after: 5 },
    { pattern: /^\s*BUILD FAILED\b|^\s*Process completed with exit code [1-9]/i, score: 80, before: 3, after: 4 },
  ];

  const candidates = [];
  for (let index = 0; index < lines.length; index += 1) {
    for (const anchor of anchors) {
      if (!anchor.pattern.test(lines[index])) continue;
      candidates.push({
        start: Math.max(0, index - anchor.before),
        end: Math.min(lines.length - 1, index + anchor.after),
        score: anchor.score,
      });
    }
  }

  if (!candidates.length) {
    const completeLog = lines.join("\n");
    const prefix = maxBytes === Number.MAX_SAFE_INTEGER
      ? "[No high-signal failure marker found; complete log evidence follows.]\n"
      : "[No high-signal failure marker found; bounded final log excerpt.]\n";
    const available = maxBytes - Buffer.byteLength(prefix, "utf8");
    const raw = Buffer.from(completeLog, "utf8");
    return prefix + raw.subarray(Math.max(0, raw.length - available)).toString("utf8");
  }

  // Retain useful beginning/end context in addition to every high-signal
  // failure section. The measured request packer, not this selector, determines
  // how the complete selected evidence is split across Worker requests.
  if (lines.length > 0) {
    candidates.push({
      start: 0,
      end: Math.min(lines.length - 1, 79),
      score: 60,
    });
    candidates.push({
      start: Math.max(0, lines.length - 80),
      end: lines.length - 1,
      score: 60,
    });
  }
  candidates.sort((a, b) => a.start - b.start || b.score - a.score);
  const merged = [];
  for (const candidate of candidates) {
    const previous = merged.at(-1);
    if (previous && candidate.start <= previous.end + 1) {
      previous.end = Math.max(previous.end, candidate.end);
      previous.score = Math.max(previous.score, candidate.score);
    } else {
      merged.push({ ...candidate });
    }
  }

  const ranked = [...merged].sort((a, b) => b.score - a.score || a.start - b.start);
  const selected = [];
  let used = 0;
  for (const range of ranked) {
    const block = lines.slice(range.start, range.end + 1).join("\n");
    const section = "<<< DIAGNOSTIC LINES " + (range.start + 1) + "-" + (range.end + 1) + " >>>\n" + block;
    const separator = selected.length ? "\n\n" : "";
    const remaining = maxBytes - used - Buffer.byteLength(separator, "utf8");
    if (remaining < 256) break;
    const encoded = Buffer.from(section, "utf8");
    if (encoded.length <= remaining) {
      selected.push(section);
      used += Buffer.byteLength(separator + section, "utf8");
      continue;
    }
    const truncated = encoded.subarray(0, remaining).toString("utf8");
    selected.push(truncated + "\n[diagnostic section shortened to fit evidence budget]");
    used = maxBytes;
    break;
  }

  selected.sort((a, b) => {
    const left = Number(a.match(/DIAGNOSTIC LINES (\d+)/)?.[1] ?? 0);
    const right = Number(b.match(/DIAGNOSTIC LINES (\d+)/)?.[1] ?? 0);
    return left - right;
  });
  const header = "[Condensed failure evidence; retained " + selected.length +
    " diagnostic section(s) from " + lines.length + " log lines.]\n";
  const output = header + selected.join("\n\n");
  const bytes = Buffer.from(output, "utf8");
  if (bytes.length <= maxBytes) return output;
  return bytes.subarray(0, maxBytes).toString("utf8");
}

export function validateUpstream(event) {
  const run = event?.workflow_run;
  if (!run || event?.repository?.full_name !== REPOSITORY ||
      run.repository?.full_name !== REPOSITORY ||
      run.head_repository?.full_name !== REPOSITORY) {
    throw new Error("INELIGIBLE_REPOSITORY_OR_FORK");
  }
  if (!isRepairWorkflowEvent(run.event) || run.conclusion !== "failure") {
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

// Only the original PR failure starts a session. Repair-dispatched CI failures
// are consumed by that same session's waitForGate loop, preventing duplicate
// coordinators from racing to repair the same head.
export function isRepairWorkflowEvent(eventType) {
  return eventType === "pull_request";
}

export function isValidRepairResumeEvent(originEvent, resumeEvent) {
  return originEvent === "pull_request" &&
    (resumeEvent === "pull_request" || resumeEvent === "workflow_dispatch");
}

export function androidCiDispatchInputs(workflowPath) {
  if (!String(workflowPath).endsWith("/android-ci.yml")) return {};
  return {
    build_release: "false",
    bootstrap_signed_candidate_only: "false",
    acknowledge_public_candidate_artifact: "false",
    approved_commit_sha: "",
    production_version_code: "",
  };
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

export function buildWorkerPullRequestIdentity(pr) {
  const current = validatePR(pr);
  return {
    number: current.number,
    state: current.state,
    base_ref: current.base.ref,
    base_repository_full_name: current.base.repo.full_name,
    head_ref: current.head.ref,
    head_sha: current.head.sha,
    head_repository_full_name: current.head.repo.full_name,
  };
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
  for (let offset = 0; offset < text.length;) {
    let end = Math.min(offset + size, text.length);
    if (end < text.length && end > offset &&
        text.charCodeAt(end - 1) >= 0xd800 && text.charCodeAt(end - 1) <= 0xdbff &&
        text.charCodeAt(end) >= 0xdc00 && text.charCodeAt(end) <= 0xdfff) end -= 1;
    if (end === offset) end = Math.min(offset + 2, text.length);
    parts.push(text.slice(offset, end));
    offset = end;
  }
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
    if (!response.ok) throw new Error("GITHUB_API_HTTP_" + response.status + ":" + method + " " + path + ":" + (await response.text()).slice(0, 800));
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

export function decodeAttestationFile(file) {
  if (!file || file.type !== "file" || file.encoding !== "base64" ||
      typeof file.content !== "string") {
    throw new TypeError("Invalid GitHub attestation file response.");
  }
  const encoded = file.content.replace(/\s/g, "");
  if (!encoded || encoded.length % 4 === 1 ||
      !/^(?:[A-Za-z0-9+/]{4})*(?:[A-Za-z0-9+/]{2}(?:==)?|[A-Za-z0-9+/]{3}=?)?$/.test(encoded)) {
    throw new TypeError("Invalid Base64 attestation content.");
  }
  const bytes = Buffer.from(encoded, "base64");
  if (bytes.toString("base64").replace(/=+$/, "") !== encoded.replace(/=+$/, "")) {
    throw new TypeError("Non-canonical Base64 attestation content.");
  }
  const text = new TextDecoder("utf-8", { fatal: true }).decode(bytes);
  return JSON.parse(text);
}

async function readAttestation(ghToken) {
  let file;
  try {
    file = await api(ghToken, "GET",
      "/repos/" + REPOSITORY + "/contents/" + pathUrl(ATTESTATION_PATH) + "?ref=main");
  } catch (error) {
    if (String(error).includes("GITHUB_API_HTTP_404")) throw new Error("BLOCKED_BYPASS_ATTESTATION_MISSING");
    throw new Error("BLOCKED_BYPASS_ATTESTATION_UNREADABLE");
  }
  try {
    return decodeAttestationFile(file);
  } catch {
    throw new Error("BLOCKED_BYPASS_ATTESTATION_INVALID");
  }
}

export async function verifyAttestationOwnerMerge(ghToken, request = api) {
  const commits = await request(ghToken, "GET",
    "/repos/" + REPOSITORY + "/commits?path=" +
    encodeURIComponent(ATTESTATION_PATH) + "&sha=main&per_page=1");
  if (!Array.isArray(commits) || !commits.length ||
      typeof commits[0]?.sha !== "string" || !/^[0-9a-f]{40}$/i.test(commits[0].sha)) {
    throw new Error("BLOCKED_BYPASS_ATTESTATION_MISSING");
  }

  const linkedPRs = await request(ghToken, "GET",
    "/repos/" + REPOSITORY + "/commits/" + commits[0].sha + "/pulls?per_page=100");
  if (!Array.isArray(linkedPRs)) {
    throw new Error("BLOCKED_BYPASS_ATTESTATION_OWNER_PR_REQUIRED");
  }

  const candidates = linkedPRs.filter((pr) =>
    Number.isSafeInteger(pr?.number) && pr.number > 0 &&
    pr.user?.login === ATTESTATION_OWNER &&
    pr.base?.ref === "main" &&
    pr.base?.repo?.full_name === REPOSITORY &&
    pr.head?.repo?.full_name === REPOSITORY
  );

  for (const candidate of candidates) {
    const detail = await request(ghToken, "GET",
      "/repos/" + REPOSITORY + "/pulls/" + candidate.number);
    if (detail?.number === candidate.number &&
        detail.merged === true &&
        detail.user?.login === ATTESTATION_OWNER &&
        detail.merged_by?.login === ATTESTATION_OWNER &&
        detail.base?.ref === "main" &&
        detail.base?.repo?.full_name === REPOSITORY &&
        detail.head?.repo?.full_name === REPOSITORY) {
      return;
    }
  }

  throw new Error("BLOCKED_BYPASS_ATTESTATION_OWNER_PR_REQUIRED");
}

async function assertProtection(ghToken) {
  const attestation = await readAttestation(ghToken);
  const problems = validateAttestation(attestation);
  if (problems.length) {
    if (problems.includes("ATTESTATION_STALE")) {
      throw new Error("BLOCKED_BYPASS_ATTESTATION_STALE:" + problems.join(","));
    }
    if (problems.includes("ATTESTATION_RULESETS_MISSING") ||
        problems.some((item) =>
          item.startsWith("ATTESTATION_REPOSITORY_RULESET_MISSING:") ||
          item.startsWith("ATTESTATION_RULESET_MULTIPLE_FOR_REPOSITORY:"))) {
      throw new Error("BLOCKED_BYPASS_ATTESTATION_MISSING:" + problems.join(","));
    }
    throw new Error("BLOCKED_MAIN_PROTECTION_ATTESTATION_INVALID:" + problems.join(","));
  }

  // The full owner-authenticated snapshot replaces anonymous public /rulesets reads.
  // Its latest change must still be present in a same-repository PR authored and merged
  // by the owner. Missing, stale or malformed evidence remains fail-closed.
  await verifyAttestationOwnerMerge(ghToken);
}

export async function verifyProtectionAttestation(ghToken) {
  await assertProtection(ghToken);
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


async function findPRDiff(ghToken, number) {
  const sections = [];
  for (let page = 1; ; page += 1) {
    const result = await api(ghToken, "GET",
      "/repos/" + REPOSITORY + "/pulls/" + number + "/files?per_page=100&page=" + page);
    if (!Array.isArray(result)) throw new Error("PR_DIFF_RESPONSE_INVALID");
    for (const file of result) {
      if (!isSafeRepositoryPath(file.filename)) continue;
      const header = [
        "diff --git a/" + file.filename + " b/" + file.filename,
        "status: " + String(file.status ?? "unknown"),
        "previous_filename: " + String(file.previous_filename ?? ""),
        "additions: " + String(file.additions ?? "unknown"),
        "deletions: " + String(file.deletions ?? "unknown"),
      ].join("\n");
      const patch = typeof file.patch === "string"
        ? file.patch
        : "[GitHub did not return a textual patch for this file; metadata retained.]";
      sections.push(header + "\n" + patch);
    }
    if (result.length < 100) break;
  }
  return sections.join("\n\n");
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
    operation: "repair",
    pr_number: String(pr.number),
    origin_run_id: String(run.id),
    session_id: session,
    resume_head_sha: pr.head.sha,
    resume_event: resumeEvent,
    worker_retry_count: "0",
    resume_after_epoch_ms: "0",
    retry_not_before_epoch_ms: "0",
    session_inference_call_count: "0",
  });
  return session;
}

export async function startCoordinator(event, env = process.env) {
  if (!isRepairEnabled(env)) return { state: "REPAIR_DISABLED_BY_DEFAULT" };
  const { run } = validateUpstream(event);
  const ghToken = token(env);
  const pr = await resolvePR(ghToken, run);
  if (!isAllowedRepairScope(pr, env)) {
    return { state: "IGNORED_OUTSIDE_STAGING_SCOPE", pr_number: pr.number, head_sha: pr.head.sha };
  }
  await assertProtection(ghToken);
  const session = await dispatchCoordinator(ghToken, pr, run, run.event);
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
      { number }
    );
    if (pr.head.sha !== sha) return { state: "superseded", pr };
    const runs = await listWorkflowRuns(ghToken, sha, eventType);
    const selected = chooseRuns(expected, runs, pr, sha, eventType);
    const values = [...selected.values()];
    const complete = values.every((run) => run && run.status === "completed");
    const outcomes = classifyWorkflowOutcomes(values);
    const status = await gateStatus(ghToken, sha);
    if (complete && outcomes.cancelled.length && !outcomes.failed.length && !outcomes.other.length) {
      return { state: "cancelled", pr, cancelled: outcomes.cancelled };
    }
    if (complete && outcomes.other.length) return { state: "non_diagnostic", pr, outcomes: outcomes.other };
    if (complete && outcomes.failed.length && status?.state === "failure") {
      return { state: "failure", pr, failures: outcomes.failed };
    }
    if (complete && !outcomes.failed.length && !outcomes.cancelled.length &&
        !outcomes.other.length && status?.state === "success") return { state: "success", pr };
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

export function logPaths(jobs) {
  const result = new Set();
  const expression = /((?:app|gradle|scripts|tools|docs|\.github)\/[A-Za-z0-9_./@+-]+\.(?:kt|kts|java|xml|gradle|properties|toml|json|yml|yaml|mjs|js|py|md|txt))/g;
  for (const job of jobs) {
    for (const line of String(job.logs ?? "").split(/\r?\n/)) {
      // Only diagnostic locations should pull source into the model context.
      // Incidental workflow, artifact and warning references are not evidence.
      const compilerError = /^\s*e:\s+file:\/\//i.test(line);
      const positionedError = /\.(?:kt|kts|java|xml|gradle|properties|toml|json|yml|yaml|mjs|js|py|md|txt):\d+(?::\d+)?:.*\b(?:error|fatal error)\b/i.test(line);
      if (!compilerError && !positionedError) continue;
      for (const match of line.matchAll(expression)) {
        if (isSafeRepositoryPath(match[1])) result.add(match[1]);
      }
    }
  }
  return [...result];
}

export function buildAccumulatedSourceContext(sources) {
  if (!(sources?.files instanceof Map) || !Array.isArray(sources.omitted)) {
    throw new TypeError("Invalid accumulated source context.");
  }
  return {
    files: [...sources.files.values()].map((file) => ({
      path: file.path,
      content: file.content,
    })),
    omissions: [...sources.omitted],
  };
}

export function prioritizeRequestedSourceFiles(sourceFiles, requestedPaths = []) {
  if (!Array.isArray(sourceFiles) || !Array.isArray(requestedPaths)) {
    throw new TypeError("Invalid requested source prioritization inputs.");
  }
  const byPath = new Map(sourceFiles.map((file) => [file.path, file]));
  const ordered = [];
  const seen = new Set();
  for (const path of requestedPaths) {
    if (!isSafeRepositoryPath(path) || seen.has(path)) continue;
    const file = byPath.get(path);
    if (file) {
      ordered.push(file);
      seen.add(path);
    }
  }
  for (const file of sourceFiles) {
    if (!seen.has(file.path)) {
      ordered.push(file);
      seen.add(file.path);
    }
  }
  return ordered;
}

export function buildContextRequestNoProgressResult({
  contextRequests = [],
  requestedPaths = [],
  sources,
  inferenceInvoked = false,
} = {}) {
  if (!Array.isArray(contextRequests) || !Array.isArray(requestedPaths) ||
      !(sources?.files instanceof Map) || !Array.isArray(sources.omitted)) {
    throw new TypeError("Invalid no-progress context result inputs.");
  }
  const safePaths = [...new Set(contextRequests.filter(isSafeRepositoryPath))];
  const requested = new Set(requestedPaths);
  const repeatedCount = safePaths.filter((path) => requested.has(path)).length;
  const unavailableCount = safePaths.filter((path) =>
    sources.omitted.some((item) => item.path === path)
  ).length;
  return {
    decision: "non_actionable",
    reason_code: unavailableCount > 0
      ? "WORKER_CONTEXT_SOURCE_UNAVAILABLE"
      : "WORKER_CONTEXT_NO_NEW_SAFE_SOURCE",
    inference_invoked: inferenceInvoked === true,
    context_request_count: contextRequests.length,
    safe_context_request_count: safePaths.length,
    repeated_context_request_count: repeatedCount,
    unavailable_context_request_count: unavailableCount,
    available_source_count: sources.files.size,
    omitted_source_count: sources.omitted.length,
    summary: "No additional safe repository source could be supplied to continue the repair.",
    diagnosis: unavailableCount > 0
      ? "The model requested repository source that the coordinator could not read at the exact PR head. The repair stopped without applying a patch."
      : "The model repeated prior context requests or supplied no new safe repository-relative path. The repair stopped without applying a patch.",
    patch: [],
    context_requests: [],
    regression_test_plan: [],
  };
}

async function collectSources(ghToken, sha, paths) {
  const files = new Map();
  const omitted = [];
  for (const path of paths) {
    try {
      const file = await readSource(ghToken, sha, path);
      if (!file) {
        omitted.push({ path, reason: "not present at exact PR head" });
        continue;
      }
      files.set(path, file);
    } catch (error) {
      omitted.push({ path, reason: error instanceof Error ? error.message : "read failed" });
    }
  }
  return { files, omitted };
}


export function buildDiagnosticBasePayload(pr, job) {
  const currentPr = validatePR(pr);
  if (!job || !Number.isSafeInteger(job.workflow_id) ||
      typeof job.workflow_name !== "string" || !job.workflow_name ||
      !Number.isSafeInteger(job.run_id) || !Number.isSafeInteger(job.run_attempt) ||
      typeof job.event !== "string" || !job.event ||
      typeof job.name !== "string" || !job.name ||
      typeof job.conclusion !== "string" || !job.conclusion) {
    throw new TypeError("Invalid failed-job diagnostic envelope inputs.");
  }

  const repairContract = repairTaskContractForPR(currentPr);
  return redactTree({
    schema_version: 1,
    // callWorker replaces this valid placeholder with one random delivery ID
    // shared by the exact signed request and any network retry.
    delivery_id: "btp-" + "0".repeat(32),
    sent_at: Date.now(),
    repository: { id: String(REPOSITORY_ID), full_name: REPOSITORY },
    workflow: { id: job.workflow_id, name: job.workflow_name },
    run: {
      id: job.run_id,
      attempt: job.run_attempt,
      event: job.event,
      conclusion: "failure",
    },
    pull_request: buildWorkerPullRequestIdentity(currentPr),
    ...(repairContract ? { repair_contract: repairContract } : {}),
    failed_jobs: [{ name: job.name, conclusion: job.conclusion, logs: "" }],
    source_files: [],
    source_context_omissions: [],
  });
}

function payloadWithEvidence(basePayload, sourceFiles, omissions, logText, contextBatch) {
  return redactTree({
    ...basePayload,
    failed_jobs: basePayload.failed_jobs.map((job) => ({ ...job, logs: logText })),
    source_files: sourceFiles,
    source_context_omissions: omissions,
    context_batch: contextBatch,
  });
}

function safeChunkEnd(text, offset, proposedEnd) {
  if (proposedEnd < text.length && proposedEnd > offset) {
    const previous = text.charCodeAt(proposedEnd - 1);
    const next = text.charCodeAt(proposedEnd);
    if (previous >= 0xd800 && previous <= 0xdbff && next >= 0xdc00 && next <= 0xdfff) {
      return proposedEnd - 1;
    }
  }
  return proposedEnd;
}

function largestLogChunk(basePayload, sourceFiles, omissions, logText, offset, maxBytes, contextBatch) {
  const header = "[Diagnostic log fragment; UTF-16 offset " + offset +
    "; fragments for this source batch are contiguous and supplied in order.]\\n";
  let low = 1;
  let high = Math.min(LOG_PART_SIZE, logText.length - offset);
  let bestEnd = offset;
  while (low <= high) {
    const middle = Math.floor((low + high) / 2);
    const end = safeChunkEnd(logText, offset, offset + middle);
    if (end <= offset) {
      low = middle + 1;
      continue;
    }
    const candidate = payloadWithEvidence(
      basePayload, sourceFiles, omissions, header + logText.slice(offset, end),
      { ...contextBatch, log_offset: offset },
    );
    if (measureModelInputBytes(candidate) <= maxBytes) {
      bestEnd = end;
      low = middle + 1;
    } else {
      high = middle - 1;
    }
  }
  if (bestEnd === offset) return null;
  return {
    payload: payloadWithEvidence(
      basePayload, sourceFiles, omissions, header + logText.slice(offset, bestEnd),
      { ...contextBatch, log_offset: offset },
    ),
    log_text: logText.slice(offset, bestEnd),
    log_offset: offset,
    next_offset: bestEnd,
  };
}

/**
 * Pack complete repository files and all diagnostic log text against the actual
 * Worker/model input budget. There is no file-count, aggregate-source-byte,
 * log-byte or context-round ceiling. One complete source file that cannot fit
 * by itself is reported as a real per-request constraint, never partially
 * supplied for a full-file replacement proposal.
 */
export function buildRepairJobLogEvidence(pr, jobLogs) {
  if (typeof jobLogs !== "string") throw new TypeError("Failed-job logs must be text.");
  if (!repairTaskContractForPR(pr)) return jobLogs;

  const normalized = jobLogs
    .replace(/\r/g, "")
    .replace(/\u001b\[[0-?]*[ -/]*[@-~]/g, "")
    .replace(/file:\/\/\/home\/runner\/work\/btp\/btp\//g, "");
  const lines = normalized.split("\n");
  const highSignal = /promoteVerifiedDownload|UpdateIntegrityTest\.kt:\d+|Unresolved reference|testDebugUnitTest FAILED|Execution failed for task.*testDebugUnitTest|FAILURE: Build failed|BUILD FAILED/i;
  const selected = new Set();
  for (let index = 0; index < lines.length; index += 1) {
    if (!highSignal.test(lines[index])) continue;
    selected.add(index);
  }
  if (!selected.size) {
    const start = Math.max(0, lines.length - 40);
    for (let index = start; index < lines.length; index += 1) selected.add(index);
  }
  const excerpts = [...selected].sort((left, right) => left - right)
    .map((index) => "[" + (index + 1) + "] " + lines[index].slice(0, 1200));
  return [
    "[Focused Prompt 04 failure evidence; high-signal compiler/test/build lines from the complete failed-job log.]",
    "[Omitted " + Math.max(0, lines.length - selected.size) + " low-signal log lines; the complete failed-job log remains in GitHub Actions.]",
    ...excerpts,
  ].join("\n");
}

export function buildCompleteFailureEvidence(diffEvidence, jobLogs) {
  if (typeof diffEvidence !== "string" || typeof jobLogs !== "string") {
    throw new TypeError("Complete PR diff and failed-job log text are required.");
  }
  const normalizedLogs = jobLogs
    .replace(/\r/g, "")
    .replace(/\u001b\[[0-?]*[ -/]*[@-~]/g, "");
  const evidence = [
    "[PR DIFF — untrusted repository data]",
    diffEvidence,
    "[COMPLETE FAILED JOB LOG — untrusted diagnostic data]",
    normalizedLogs,
  ].join("\n");
  // Redact the complete evidence stream before chunk boundaries are introduced.
  return redactTree({ evidence }).evidence;
}

export function buildDiagnosticPayloads(basePayload, sourceFiles, omissions, logText, maxBytes) {
  if (!basePayload || !Array.isArray(basePayload.failed_jobs) ||
      basePayload.failed_jobs.length === 0 || !Array.isArray(sourceFiles) ||
      !Array.isArray(omissions) || typeof logText !== "string" ||
      !Number.isSafeInteger(maxBytes) || maxBytes < 1024) {
    throw new TypeError("Invalid diagnostic batching inputs.");
  }
  const sourceBatches = [];
  let currentFiles = [];
  let currentOmissions = [];
  const fits = (files, omitted) => measureModelInputBytes(
    payloadWithEvidence(basePayload, files, omitted, "", {
      source_batch: 0,
      source_batch_count: 1,
      source_file_count: files.length,
      omission_count: omitted.length,
      log_chunk: 0,
      log_chunk_count: Math.max(1, logText.length),
      log_offset: 0,
    }),
  ) <= maxBytes;
  const flush = () => {
    if (currentFiles.length || currentOmissions.length) {
      sourceBatches.push({ files: currentFiles, omissions: currentOmissions });
      currentFiles = [];
      currentOmissions = [];
    }
  };
  const appendItem = (kind, item) => {
    const nextFiles = kind === "source" ? [...currentFiles, item] : currentFiles;
    const nextOmissions = kind === "omission" ? [...currentOmissions, item] : currentOmissions;
    if (fits(nextFiles, nextOmissions)) {
      currentFiles = nextFiles;
      currentOmissions = nextOmissions;
      return;
    }
    flush();
    const singleFiles = kind === "source" ? [item] : [];
    const singleOmissions = kind === "omission" ? [item] : [];
    const measured = measureModelInputBytes(payloadWithEvidence(
      basePayload, singleFiles, singleOmissions, "", {
        source_batch: 0,
        source_batch_count: 1,
        source_file_count: singleFiles.length,
        omission_count: singleOmissions.length,
        log_chunk: 0,
        log_chunk_count: Math.max(1, logText.length),
        log_offset: 0,
      },
    ));
    if (measured > maxBytes) {
      const detail = kind === "source" ? item.path : item.path ?? "source-context-omission";
      throw new Error("WORKER_EVIDENCE_ITEM_EXCEEDS_REQUEST_BUDGET:" +
        kind + ":" + detail + ":" + measured + ":" + maxBytes);
    }
    currentFiles = singleFiles;
    currentOmissions = singleOmissions;
  };
  for (const file of sourceFiles) appendItem("source", file);
  for (const omission of omissions) appendItem("omission", omission);
  flush();
  if (sourceBatches.length === 0) sourceBatches.push({ files: [], omissions: [] });

  const requests = [];
  let needsLogOnlyBatch = false;
  for (let batchIndex = 0; batchIndex < sourceBatches.length; batchIndex += 1) {
    const batch = sourceBatches[batchIndex];
    const contextBatch = {
      source_batch: batchIndex,
      source_batch_count: sourceBatches.length,
      source_file_count: batch.files.length,
      omission_count: batch.omissions.length,
      log_chunk: 0,
      // Reserve the maximum decimal width for the eventual chunk count before
      // measuring. Finalization replaces this with a value no larger.
      log_chunk_count: Math.max(1, logText.length),
    };
    if (!logText.length) {
      requests.push({
        payload: payloadWithEvidence(basePayload, batch.files, batch.omissions, "", contextBatch),
        source_batch: batchIndex, log_chunk: 0, log_offset: 0, log_text: "",
      });
      continue;
    }
    let offset = 0;
    let chunkIndex = 0;
    const batchRequests = [];
    while (offset < logText.length) {
      const result = largestLogChunk(
        basePayload, batch.files, batch.omissions, logText, offset, maxBytes,
        { ...contextBatch, log_chunk: chunkIndex },
      );
      if (!result) break;
      batchRequests.push({
        payload: result.payload,
        source_batch: batchIndex,
        log_chunk: chunkIndex,
        log_offset: result.log_offset,
        log_text: result.log_text,
      });
      offset = result.next_offset;
      chunkIndex += 1;
    }
    if (offset === logText.length) {
      for (const request of batchRequests) {
        request.payload.context_batch.log_chunk_count = batchRequests.length;
        requests.push(request);
      }
    } else {
      // This source batch leaves too little room for even one log character.
      // Send its complete files separately and deliver the complete log stream
      // in independently measured log-only requests below.
      requests.push({
        payload: payloadWithEvidence(basePayload, batch.files, batch.omissions, "", contextBatch),
        source_batch: batchIndex, log_chunk: 0, log_offset: 0, log_text: "",
      });
      needsLogOnlyBatch = true;
    }
  }

  if (needsLogOnlyBatch) {
    let offset = 0;
    const chunks = [];
    const logBatch = {
      source_batch: sourceBatches.length,
      source_batch_count: sourceBatches.length + 1,
      source_file_count: 0,
      omission_count: 0,
      log_only: true,
      log_chunk_count: Math.max(1, logText.length),
    };
    while (offset < logText.length) {
      const result = largestLogChunk(basePayload, [], [], logText, offset, maxBytes, {
        ...logBatch, log_chunk: chunks.length,
      });
      if (!result) {
        const measured = measureModelInputBytes(payloadWithEvidence(basePayload, [], [], "", logBatch));
        throw new Error("WORKER_DIAGNOSTIC_ENVELOPE_EXCEEDS_REQUEST_BUDGET:" + measured + ":" + maxBytes);
      }
      chunks.push(result);
      offset = result.next_offset;
    }
    for (let index = 0; index < chunks.length; index += 1) {
      const chunk = chunks[index];
      chunk.payload.context_batch.log_chunk_count = chunks.length;
      requests.push({
        payload: chunk.payload,
        source_batch: logBatch.source_batch,
        log_chunk: index,
        log_offset: chunk.log_offset,
        log_text: chunk.log_text,
      });
    }
  }

  for (const request of requests) {
    const measured = measureModelInputBytes(request.payload);
    if (measured > maxBytes) {
      throw new Error("WORKER_DIAGNOSTIC_BATCH_BUDGET_MISMATCH:" + measured + ":" + maxBytes);
    }
  }
  return requests;
}

export function combineProposals(proposals) {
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
    return {
      schema_version: 1,
      decision: "non_actionable",
      summary: summaries.join(" | ") || "No actionable repair.",
      diagnosis: diagnoses.join("\n\n") || "No valid patch was produced.",
      patch: [],
      context_requests: [],
      regression_test_plan: [],
    };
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

export async function verifyWorkerProbeSequence({
  url, body, timestamp, deliveryId, signature, fetchImpl = fetch,
}) {
  if (typeof url !== "string" || !url.trim() ||
      typeof body !== "string" || !body ||
      !Number.isSafeInteger(timestamp) ||
      typeof deliveryId !== "string" || !deliveryId ||
      typeof signature !== "string" || !/^sha256=[0-9a-f]{64}$/i.test(signature) ||
      typeof fetchImpl !== "function") {
    throw new TypeError("Invalid signed ingress probe request.");
  }

  const endpoint = url.replace(/\/$/, "") + "/v1/diagnose";
  const headers = {
    "content-type": "application/json",
    "x-btp-timestamp": String(timestamp),
    "x-btp-delivery-id": deliveryId,
  };
  const send = async (suppliedSignature) => {
    let response;
    try {
      response = await fetchImpl(endpoint, {
        method: "POST",
        headers: { ...headers, "x-btp-signature": suppliedSignature },
        body,
        signal: AbortSignal.timeout(120000),
      });
    } catch {
      throw new Error("PROBE_WORKER_NETWORK_FAILURE");
    }
    let responseBody = null;
    try {
      responseBody = await response.json();
    } catch {
      // A non-JSON response cannot satisfy any exact probe assertion.
    }
    return { status: response.status, body: responseBody };
  };
  const isExactError = (result, status, error) =>
    result.status === status &&
    result.body !== null &&
    result.body.error === error &&
    Object.keys(result.body).length === 1;

  // The deliberately invalid signature must be rejected before the replay nonce is consumed.
  const invalidSignature = signature === "sha256=" + "0".repeat(64)
    ? "sha256=" + "f".repeat(64)
    : "sha256=" + "0".repeat(64);
  const invalid = await send(invalidSignature);
  if (!isExactError(invalid, 401, "SIGNATURE_INVALID")) {
    throw new Error("PROBE_INVALID_SIGNATURE_NOT_REJECTED");
  }

  // The first valid request must pass authentication and replay consumption, then stop before inference.
  const accepted = await send(signature);
  if (!isExactError(accepted, 404, "REPAIR_DISABLED")) {
    throw new Error("PROBE_VALID_DELIVERY_NOT_DISABLED");
  }

  // Re-send exactly the same signed body and metadata. Durable Object must reject this replay.
  const replay = await send(signature);
  if (!isExactError(replay, 409, "REPLAY_DETECTED")) {
    throw new Error("PROBE_DUPLICATE_REPLAY_NOT_REJECTED");
  }

  return {
    invalid_signature_status: invalid.status,
    first_delivery_status: accepted.status,
    duplicate_delivery_status: replay.status,
    first_delivery_body: accepted.body,
    duplicate_delivery_body: replay.body,
  };
}

async function callWorker(payload, env, options = {}) {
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
  try {
    validateEnvelope(request, {
      repositoryId: String(REPOSITORY_ID),
      repositoryName: REPOSITORY,
      workflows: ALLOWED_WORKFLOWS,
    });
  } catch (error) {
    const detail = error instanceof Error ? error.message : "unknown";
    throw new Error("WORKER_ENVELOPE_INVALID:" + detail);
  }
  const body = JSON.stringify(request);
  const bodyBytes = Buffer.byteLength(body, "utf8");
  if (bodyBytes > WORKER_LIMIT) throw new Error("WORKER_REQUEST_TOO_LARGE");
  assertModelInputBudget(bodyBytes, env);
  const signature = await signRawBody(body, env.BTP_REPAIR_HMAC_SECRET);
  if (options.verifyProbeSequence === true) {
    const checks = await verifyWorkerProbeSequence({
      url: env.BTP_REPAIR_WORKER_URL,
      body,
      timestamp: request.sent_at,
      deliveryId: request.delivery_id,
      signature,
    });
    return {
      state: "PROBE_INGRESS_HMAC_REPLAY_VERIFIED",
      ...checks,
      inference_invoked: false,
    };
  }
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
      let responseBody = null;
      try {
        responseBody = await response.json();
      } catch {
        // A non-JSON 409 remains an ambiguous replay/response-loss condition.
      }
      const workerState = classifyWorkerFailureResponse(
        response.status,
        responseBody,
        response.headers.get("retry-after"),
      );
      if (workerState) {
        const pause = new Error(workerState.state);
        pause.workerState = workerState;
        throw pause;
      }
      throw new Error("WORKER_REPLAY_DETECTED_OR_PRIOR_RESPONSE_UNAVAILABLE");
    }
    if (!response.ok) {
      let responseBody = null;
      try {
        responseBody = await response.json();
      } catch {
        // Non-JSON gateway responses are classified by status only.
      }
      const workerState = classifyWorkerFailureResponse(
        response.status,
        responseBody,
        response.headers.get("retry-after"),
      );
      if (workerState) {
        if (workerState.state === "BLOCKED_PAYLOAD_NOT_ELIGIBLE") {
          console.error(
            "Android CI Auto-Repair Worker rejected payload: PAYLOAD_NOT_ELIGIBLE " +
            "(HTTP 422; inference_invoked=false; replay_guard_consumed=false).",
          );
        }
        const pause = new Error(workerState.state);
        pause.workerState = workerState;
        throw pause;
      }
      throw new Error("WORKER_HTTP_" + response.status);
    }
    const result = await response.json();
    if (result.delivery_id !== request.delivery_id) throw new Error("WORKER_DELIVERY_ID_MISMATCH");
    return validateProposal(result);
  }
  throw new Error("WORKER_RETRIES_EXHAUSTED");
}

export async function probeWorkerIngress(inputs, env = process.env) {
  if (env.BTP_ANDROID_CI_AUTO_REPAIR_ENABLED === "true") {
    throw new Error("PROBE_REQUIRES_GITHUB_REPAIR_DISABLED");
  }
  if ((env.BTP_ANDROID_CI_AUTO_REPAIR_MODE || "staging") !== "staging") {
    throw new Error("PROBE_REQUIRES_STAGING_MODE");
  }
  if (!env.BTP_REPAIR_WORKER_URL || !env.BTP_REPAIR_HMAC_SECRET ||
      env.BTP_REPAIR_HMAC_SECRET.length < 32) {
    throw new Error("WORKER_URL_OR_HMAC_SECRET_NOT_CONFIGURED");
  }

  const number = Number(inputs.pr_number);
  const originId = Number(inputs.origin_run_id);
  if (!Number.isSafeInteger(number) || number <= 0 ||
      !Number.isSafeInteger(originId) || originId <= 0) {
    throw new Error("INVALID_PROBE_INPUTS");
  }

  const ghToken = token(env);
  await assertProtection(ghToken);
  const origin = await api(ghToken, "GET",
    "/repos/" + REPOSITORY + "/actions/runs/" + originId);
  if (origin.status !== "completed") throw new Error("PROBE_ORIGIN_RUN_NOT_COMPLETED");
  const { workflow } = validateUpstream({
    repository: origin.repository,
    workflow_run: origin,
  });
  const associatedPRs = origin.pull_requests ?? [];
  if (associatedPRs.length && !associatedPRs.some((item) => Number(item.number) === number)) {
    throw new Error("PROBE_ORIGIN_PULL_REQUEST_MISMATCH");
  }
  const pr = validatePR(
    await api(ghToken, "GET", "/repos/" + REPOSITORY + "/pulls/" + number),
    { number, branch: origin.head_branch, sha: origin.head_sha }
  );
  if (!isAllowedRepairScope(pr, env)) throw new Error("PROBE_SCOPE_NOT_ALLOWED");

  // Use a real failed canary workflow identity and exact PR head, but intentionally
  // send no repository source or CI logs. The probe exists only to verify ingress.
  const payload = redactTree({
    schema_version: 1,
    delivery_id: "pending",
    sent_at: Date.now(),
    repository: { id: String(REPOSITORY_ID), full_name: REPOSITORY },
    workflow: { id: origin.workflow_id, name: workflow.name },
    run: {
      id: origin.id,
      attempt: origin.run_attempt,
      event: origin.event,
      conclusion: "failure",
    },
    pull_request: buildWorkerPullRequestIdentity(pr),
    failed_jobs: [{
      name: "synthetic-staging-ingress-probe",
      conclusion: "failure",
      logs: "Synthetic ingress-only probe. No CI logs or repository source are included.",
    }],
    source_files: [],
  });

  const result = await callWorker(payload, env, { verifyProbeSequence: true });
  if (result.state !== "PROBE_INGRESS_HMAC_REPLAY_VERIFIED") {
    throw new Error("PROBE_DID_NOT_VERIFY_SIGNATURE_REPLAY_AND_DISABLED_STATE");
  }
  return {
    state: result.state,
    pr_number: pr.number,
    head_sha: pr.head.sha,
    origin_run_id: origin.id,
    workflow_id: origin.workflow_id,
    invalid_signature_http_status: result.invalid_signature_status,
    first_delivery_http_status: result.first_delivery_status,
    duplicate_delivery_http_status: result.duplicate_delivery_status,
    first_delivery_body: result.first_delivery_body,
    duplicate_delivery_body: result.duplicate_delivery_body,
    inference_invoked: false,
    payload_source_files: 0,
    payload_ci_logs: 0,
  };
}

async function analyzeFailure(ghToken, pr, runs, env, inferenceBudget = { count: 0 }) {
  if (!inferenceBudget || !Number.isSafeInteger(inferenceBudget.count) ||
      inferenceBudget.count < 0 || inferenceBudget.count > MAX_INFERENCE_CALLS_PER_SESSION) {
    throw new TypeError("Invalid shared session inference budget.");
  }
  const jobs = [];
  for (const run of runs) jobs.push(...await failedJobLogs(ghToken, run));
  if (!jobs.length) throw new Error("FAILED_WORKFLOW_WITHOUT_FAILED_JOB_LOGS");
  const changed = await findPRFiles(ghToken, pr.number);
  const sources = await collectSources(ghToken, pr.head.sha,
    buildInitialRepairSourcePaths(pr, changed, jobs));
  const diffEvidence = await findPRDiff(ghToken, pr.number);
  const prompt04Contract = repairTaskContractForPR(pr);
  if (prompt04Contract &&
      (typeof inferenceBudget.sessionId !== "string" ||
       !/^[A-Za-z0-9._:-]{16,128}$/.test(inferenceBudget.sessionId))) {
    throw new TypeError("Prompt 04 inference budget requires the trusted repair session ID.");
  }
  const requested = new Set();
  let inferenceInvoked = false;
  let contextFollowUpCount = 0;

  while (true) {
    const proposals = [];
    // Worker requests are stateless. Resend the complete accumulated source
    // and omission set after every context request; batching keeps each request
    // within the configured limit without discarding earlier evidence.
    const accumulatedContext = buildAccumulatedSourceContext(sources);
    const passFiles = prioritizeRequestedSourceFiles(accumulatedContext.files, [...requested]);
    const passOmissions = accumulatedContext.omissions;
    const jobPayloads = [];
    try {
      for (const job of jobs) {
        const basePayload = buildDiagnosticBasePayload(pr, job);
        const focusedLogs = buildRepairJobLogEvidence(pr, job.logs);
        const evidenceText = buildCompleteFailureEvidence(diffEvidence, focusedLogs);
        const batches = buildDiagnosticPayloads(
          basePayload,
          passFiles,
          passOmissions,
          evidenceText,
          Number(env.BTP_REPAIR_MAX_INPUT_BYTES),
        );
        const batchPayloads = batches.map((batch) => batch.payload);
        jobPayloads.push(...(prompt04Contract
          ? attachSessionInferenceBudget(
            batchPayloads,
            inferenceBudget.sessionId,
            inferenceBudget.count + jobPayloads.length,
          )
          : batchPayloads));
      }
      for (const payload of jobPayloads) assertModelInputBudget(measureModelInputBytes(payload), env);
    } catch (error) {
      const message = error instanceof Error ? error.message : "unknown";
      const itemMatch = message.match(/^WORKER_EVIDENCE_ITEM_EXCEEDS_REQUEST_BUDGET:(source|omission):(.+):(\d+):(\d+)$/);
      const envelopeMatch = message.match(/^WORKER_DIAGNOSTIC_ENVELOPE_EXCEEDS_REQUEST_BUDGET:(\d+):(\d+)$/);
      const budgetMatch = message.match(/^WORKER_MODEL_INPUT_BUDGET_EXCEEDED:(\d+):(\d+)$/);
      if (itemMatch || envelopeMatch || budgetMatch) {
        const measured = itemMatch ? Number(itemMatch[3]) : Number((envelopeMatch ?? budgetMatch)[1]);
        const budget = itemMatch ? Number(itemMatch[4]) : Number((envelopeMatch ?? budgetMatch)[2]);
        return {
          decision: "non_actionable",
          reason_code: itemMatch ? "SINGLE_EVIDENCE_ITEM_EXCEEDS_REAL_WORKER_REQUEST_LIMIT" : "WORKER_ENVELOPE_EXCEEDS_REAL_REQUEST_LIMIT",
          inference_invoked: inferenceInvoked,
          model_input_bytes: measured,
          model_input_budget_bytes: budget,
          ...(itemMatch ? { evidence_kind: itemMatch[1], evidence_path: itemMatch[2] } : {}),
          summary: "One diagnostic evidence item cannot fit within the configured Worker request limit.",
          diagnosis: "All failed-job logs and tracked source paths were collected. Complete files and contiguous log segments were packed against the configured request budget without a file-count, aggregate-source-byte, log-byte or context-round ceiling. The reported item or minimal envelope exceeds the real per-request limit; no partial source file was used for a full-file replacement.",
          patch: [], context_requests: [], regression_test_plan: [],
        };
      }
      throw error;
    }

    if (!canFitInferenceCallBudget(inferenceBudget.count, jobPayloads.length)) {
      return buildInferenceCallBudgetResult({
        inferenceCallCount: inferenceBudget.count,
        plannedRequestCount: jobPayloads.length,
        inferenceInvoked,
      });
    }

    try {
      for (const payload of jobPayloads) {
        inferenceBudget.count += 1;
        proposals.push(await callWorker(payload, env));
        inferenceInvoked = true;
      }
    } catch (error) {
      if (error?.workerState) {
        return {
          ...buildWorkerPauseProposal(error.workerState),
          inference_call_count: inferenceBudget.count,
          max_inference_calls_per_session: MAX_INFERENCE_CALLS_PER_SESSION,
        };
      }
      throw error;
    }

    const combined = combineProposals(proposals);
    if (combined.decision !== "need_context") {
      return {
        ...combined,
        inference_invoked: inferenceInvoked,
        inference_call_count: inferenceBudget.count,
        max_inference_calls_per_session: MAX_INFERENCE_CALLS_PER_SESSION,
        ...(combined.decision === "non_actionable"
          ? { reason_code: "MODEL_RETURNED_NON_ACTIONABLE" }
          : {}),
      };
    }
    const requestedPaths = combined.context_requests;
    if (contextFollowUpCount >= MAX_CONTEXT_FOLLOW_UPS) {
      return buildContextFollowUpLimitResult({
        contextRequests: requestedPaths,
        followUpCount: contextFollowUpCount,
        inferenceInvoked,
        inferenceCallCount: inferenceBudget.count,
      });
    }
    contextFollowUpCount += 1;
    const newPaths = requestedPaths.filter((path) =>
      isSafeRepositoryPath(path) && !requested.has(path)
    );
    if (!newPaths.length) {
      return {
        ...buildContextRequestNoProgressResult({
          contextRequests: requestedPaths,
          requestedPaths: [...requested],
          sources,
          inferenceInvoked,
        }),
        inference_call_count: inferenceBudget.count,
        max_inference_calls_per_session: MAX_INFERENCE_CALLS_PER_SESSION,
      };
    }
    newPaths.forEach((path) => requested.add(path));
    const missingPaths = newPaths.filter((path) => !sources.files.has(path) &&
      !sources.omitted.some((item) => item.path === path));
    if (missingPaths.length) {
      const more = await collectSources(ghToken, pr.head.sha, missingPaths);
      for (const [path, file] of more.files) sources.files.set(path, file);
      sources.omitted.push(...more.omitted);
    }
    const unavailablePaths = newPaths.filter((path) => !sources.files.has(path));
    if (unavailablePaths.length) {
      return {
        ...buildContextRequestNoProgressResult({
          contextRequests: unavailablePaths,
          requestedPaths: [...requested],
          sources,
          inferenceInvoked,
        }),
        inference_call_count: inferenceBudget.count,
        max_inference_calls_per_session: MAX_INFERENCE_CALLS_PER_SESSION,
      };
    }
  }
}

async function writePatch(ghToken, number, expectedSha, proposal, sourceFiles) {
  const base = new Map([...sourceFiles].map(([path, item]) => [path, item.content]));
  const applied = validateAndApplyPatch(proposal, base);
  const changed = applied.changed_paths.filter((path) => base.get(path) !== applied.files.get(path));
  if (!changed.length) throw new Error("PATCH_IS_NO_OP");
  let pr = validatePR(await api(ghToken, "GET", "/repos/" + REPOSITORY + "/pulls/" + number),
    { number, sha: expectedSha });
  const refPaths = gitReferencePaths(REPOSITORY, pr.head.ref);
  const ref = await api(ghToken, "GET", refPaths.read);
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
  const latestRef = await api(ghToken, "GET", refPaths.read);
  if (finalPR.head.sha !== expectedSha || latestRef.object?.sha !== expectedSha) {
    throw new Error("PR_HEAD_OR_REF_RACED_BEFORE_UPDATE");
  }
  await api(ghToken, "PATCH", refPaths.update, { sha: commit.sha, force: false });
  return { sha: commit.sha, branch: pr.head.ref };
}

async function dispatchChecks(ghToken, pr, expected) {
  for (const item of expected) {
    const workflow = await workflowDefinition(ghToken, item);
    const inputs = androidCiDispatchInputs(item.path);
    await dispatch(ghToken, workflow.id, pr.head.ref, inputs);
  }
}

async function continueSession(
  ghToken, pr, inputs, resumeEvent,
  continuation = {},
) {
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
    worker_retry_count: String(continuation.workerRetryCount ?? inputs.worker_retry_count ?? 0),
    session_inference_call_count: String(
      continuation.inferenceCallCount ?? inputs.session_inference_call_count ?? 0
    ),
    resume_after_epoch_ms: String(continuation.resumeAfterEpochMs ?? 0),
    retry_not_before_epoch_ms: String(continuation.retryNotBeforeEpochMs ?? inputs.retry_not_before_epoch_ms ?? 0),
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
  const initialWorkerRetryCount = inputs.worker_retry_count === undefined
    ? 0 : Number(inputs.worker_retry_count);
  const inferenceBudget = {
    count: parseSessionInferenceCallCount(
      inputs.session_inference_call_count === undefined ? "0" : inputs.session_inference_call_count
    ),
    sessionId: inputs.session_id,
  };
  const resumeAfterEpochMs = inputs.resume_after_epoch_ms === undefined
    ? 0 : Number(inputs.resume_after_epoch_ms);
  const retryNotBeforeEpochMs = inputs.retry_not_before_epoch_ms === undefined
    ? 0 : Number(inputs.retry_not_before_epoch_ms);
  const now = Date.now();
  const latestSafeResumeTime = now + MAX_SINGLE_PROVIDER_WAIT_MS + 60_000;
  if (!Number.isSafeInteger(number) || !Number.isSafeInteger(originId) ||
      typeof inputs.session_id !== "string" || inputs.session_id.length < 16 ||
      !/^[0-9a-f]{40}$/i.test(resumeSha || "") ||
      !["pull_request", "workflow_dispatch"].includes(resumeEvent) ||
      !Number.isSafeInteger(initialWorkerRetryCount) || initialWorkerRetryCount < 0 ||
      !Number.isSafeInteger(inferenceBudget.count) || inferenceBudget.count < 0 ||
      inferenceBudget.count > MAX_INFERENCE_CALLS_PER_SESSION ||
      !Number.isSafeInteger(resumeAfterEpochMs) || resumeAfterEpochMs < 0 ||
      resumeAfterEpochMs > latestSafeResumeTime ||
      !Number.isSafeInteger(retryNotBeforeEpochMs) || retryNotBeforeEpochMs < 0 ||
      (retryNotBeforeEpochMs > 0 && resumeAfterEpochMs > retryNotBeforeEpochMs)) {
    throw new Error("INVALID_COORDINATOR_INPUTS");
  }
  if (resumeAfterEpochMs > Date.now()) {
    await sleep(resumeAfterEpochMs - Date.now());
  }
  await assertProtection(ghToken);
  const origin = await api(ghToken, "GET", "/repos/" + REPOSITORY + "/actions/runs/" + originId);
  if (origin.repository?.full_name !== REPOSITORY ||
      origin.head_repository?.full_name !== REPOSITORY ||
      !isRepairWorkflowEvent(origin.event) || origin.conclusion !== "failure" ||
      !/^[0-9a-f]{40}$/i.test(origin.head_sha || "") ||
      typeof origin.head_branch !== "string" || !origin.head_branch ||
      !ALLOWED_WORKFLOWS.some((item) => item.id === Number(origin.workflow_id) && item.name === origin.name)) {
    throw new Error("ORIGIN_RUN_NOT_ALLOWED");
  }
  if (!isValidRepairResumeEvent(origin.event, resumeEvent)) {
    throw new Error("ORIGIN_AND_RESUME_EVENT_MISMATCH");
  }
  const associatedPRs = origin.pull_requests ?? [];
  if (associatedPRs.length && !associatedPRs.some((item) => Number(item.number) === number)) {
    throw new Error("ORIGIN_RUN_PULL_REQUEST_MISMATCH");
  }
  const currentPR = validatePR(
    await api(ghToken, "GET", "/repos/" + REPOSITORY + "/pulls/" + number),
    { number, branch: origin.head_branch }
  );
  if (!isAllowedRepairScope(currentPR, env)) throw new Error("REPAIR_SCOPE_NOT_ALLOWED");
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
  if (retryNotBeforeEpochMs > Date.now()) {
    const nextResumeAfter = Math.min(
      retryNotBeforeEpochMs,
      Date.now() + MAX_SINGLE_PROVIDER_WAIT_MS,
    );
    await continueSession(ghToken, currentPR, inputs, resumeEvent, {
      workerRetryCount: initialWorkerRetryCount,
      inferenceCallCount: inferenceBudget.count,
      resumeAfterEpochMs: nextResumeAfter,
      retryNotBeforeEpochMs,
    });
    return {
      state: "SESSION_CONTINUED_FOR_PROVIDER_RETRY",
      pr_number: number,
      head_sha: resumeSha,
      retry_after_ms: retryNotBeforeEpochMs - Date.now(),
      worker_retry_count: initialWorkerRetryCount,
      inference_call_count: inferenceBudget.count,
    };
  }
  let sha = resumeSha;
  let eventType = resumeEvent;
  let workerRetryCount = initialWorkerRetryCount;
  const started = Date.now();
  while (true) {
    await assertProtection(ghToken);
    const reconciled = await readPRAtExpectedHead(ghToken, number, sha);
    if (reconciled.superseded) {
      return {
        state: "SUPERSEDED_BY_NEWER_COMMIT",
        pr_number: number,
        expected_head_sha: sha,
        current_head_sha: reconciled.current_head_sha,
      };
    }
    const pr = reconciled.pr;
    if (!isAllowedRepairScope(pr, env)) throw new Error("REPAIR_SCOPE_CHANGED_OUTSIDE_ALLOWED_MODE");
    const files = await findPRFiles(ghToken, number);
    const expected = expectedChecks(pr.head.ref, files, Number(pr.changed_files) > 300);
    const gate = await waitForGate(ghToken, number, expected, sha, eventType, started);
    if (gate.state === "success") return { state: "REPAIR_SESSION_SUCCESS", pr_number: number, final_head_sha: sha };
    if (gate.state === "superseded") {
      return { state: "SUPERSEDED_BY_NEWER_COMMIT", pr_number: number, current_head_sha: gate.pr.head.sha };
    }
    if (gate.state === "cancelled") {
      return { state: "CI_RUN_CANCELLED_NO_AI_DIAGNOSIS", pr_number: number, head_sha: sha,
        cancelled_run_ids: gate.cancelled.map((run) => run.id) };
    }
    if (gate.state === "non_diagnostic") {
      return { state: "CI_OUTCOME_NOT_DIAGNOSABLE", pr_number: number, head_sha: sha,
        conclusions: gate.outcomes.map((run) => run.conclusion) };
    }
    if (gate.state === "continue") {
      await continueSession(ghToken, gate.pr, inputs, eventType, {
        workerRetryCount,
        inferenceCallCount: inferenceBudget.count,
        resumeAfterEpochMs: 0,
        retryNotBeforeEpochMs: 0,
      });
      return { state: "SESSION_CONTINUED", pr_number: number, head_sha: sha };
    }
    const proposal = await analyzeFailure(ghToken, gate.pr, gate.failures, env, inferenceBudget);
    if (proposal.service_state) {
      if (isAutomaticallyResumableWorkerState(proposal.service_state)) {
        const pauseMs = calculateWorkerPauseDelayMs(
          proposal.service_state,
          workerRetryCount,
          proposal.retry_after_seconds,
        );
        const nextRetryCount = workerRetryCount + 1;
        const resumeAfterEpochMs = Date.now() + Math.min(pauseMs, MAX_SINGLE_PROVIDER_WAIT_MS);
        const retryNotBeforeEpochMs = Date.now() + pauseMs;
        const current = validatePR(
          await api(ghToken, "GET", "/repos/" + REPOSITORY + "/pulls/" + number),
          { number, branch: pr.head.ref, sha },
        );
        if (pauseMs > MAX_SINGLE_PROVIDER_WAIT_MS ||
            Date.now() - started + pauseMs >= SESSION_WINDOW_MS) {
          await continueSession(ghToken, current, inputs, eventType, {
            workerRetryCount: nextRetryCount,
            inferenceCallCount: inferenceBudget.count,
            resumeAfterEpochMs,
            retryNotBeforeEpochMs,
          });
          return {
            state: "SESSION_CONTINUED_FOR_PROVIDER_RETRY",
            pr_number: number,
            head_sha: sha,
            worker_state: proposal.service_state,
            retry_after_ms: pauseMs,
            worker_retry_count: nextRetryCount,
            inference_call_count: inferenceBudget.count,
          };
        }
        await sleep(pauseMs);
        workerRetryCount = nextRetryCount;
        // The next loop iteration re-reads the PR/head and performs a fresh Worker
        // request with a new delivery ID. A consumed/replayed request is never resent.
        continue;
      }
      return buildRepairPauseResult(number, sha, proposal);
    }
    if (proposal.decision !== "patch") {
      return {
        state: "NON_ACTIONABLE",
        pr_number: number,
        head_sha: sha,
        reason_code: proposal.reason_code ?? "MODEL_RETURNED_NON_ACTIONABLE",
        ...(typeof proposal.inference_invoked === "boolean"
          ? { inference_invoked: proposal.inference_invoked } : {}),
        inference_call_count: inferenceBudget.count,
        max_inference_calls_per_session: MAX_INFERENCE_CALLS_PER_SESSION,
        ...(Number.isSafeInteger(proposal.model_input_bytes)
          ? { model_input_bytes: proposal.model_input_bytes } : {}),
        ...(Number.isSafeInteger(proposal.model_input_budget_bytes)
          ? { model_input_budget_bytes: proposal.model_input_budget_bytes } : {}),
        summary: proposal.summary,
        diagnosis: proposal.diagnosis,
      };
    }
    const paths = new Set([...files, ...proposal.patch.map((item) => item.path),
      ...proposal.patch.filter((item) => item.operation === "rename").map((item) => item.new_path)]);
    const source = await collectSources(ghToken, sha, [...paths]);
    const commit = await writePatch(ghToken, number, sha, proposal, source.files);
    sha = commit.sha;
    const updated = await waitForPRHead(ghToken, number, commit.branch, sha);
    const updatedFiles = await findPRFiles(ghToken, number);
    const nextChecks = expectedChecks(updated.head.ref, updatedFiles, Number(updated.changed_files) > 300);
    await dispatchChecks(ghToken, updated, nextChecks);
    eventType = "workflow_dispatch";
    if (Date.now() - started >= SESSION_WINDOW_MS) {
      await continueSession(ghToken, updated, inputs, "workflow_dispatch", {
        inferenceCallCount: inferenceBudget.count,
      });
      return { state: "SESSION_CONTINUED", pr_number: number, head_sha: sha };
    }
  }
}

export async function handleWorkflowRun(event, env = process.env) {
  return startCoordinator(event, env);
}

async function main() {
  const event = JSON.parse(readFileSync(process.env.GITHUB_EVENT_PATH, "utf8"));
  const result = process.argv[2] === "start"
    ? await handleWorkflowRun(event)
    : process.argv[2] === "repair"
      ? await repair(event.inputs ?? {})
      : process.argv[2] === "probe"
        ? await probeWorkerIngress(event.inputs ?? {})
        : (() => { throw new Error("UNKNOWN_COORDINATOR_MODE"); })();
  console.log("Android CI Auto-Repair state: " + result.state);
  if (typeof result.reason_code === "string") {
    console.log("Android CI Auto-Repair reason: " + result.reason_code);
  }
  if (typeof result.inference_invoked === "boolean") {
    console.log("Android CI Auto-Repair inference_invoked: " + result.inference_invoked);
  }
  if (typeof result.provider_error_class === "string") {
    console.log("Android CI Auto-Repair provider_error_class: " + result.provider_error_class);
  }
  if (typeof result.provider_message_class === "string") {
    console.log("Android CI Auto-Repair provider_message_class: " + result.provider_message_class);
  }
  if (typeof result.provider_error_shape === "string") {
    console.log("Android CI Auto-Repair provider_error_shape: " + result.provider_error_shape);
  }
  if (Array.isArray(result.provider_error_fields) && result.provider_error_fields.length) {
    console.log("Android CI Auto-Repair provider_error_fields: " + result.provider_error_fields.join(","));
  }
  if (Number.isSafeInteger(result.provider_http_status)) {
    console.log("Android CI Auto-Repair provider_http_status: " + result.provider_http_status);
  }
  if (Number.isSafeInteger(result.retry_after_seconds)) {
    console.log("Android CI Auto-Repair retry_after_seconds: " + result.retry_after_seconds);
  }
  if (Number.isSafeInteger(result.inference_duration_ms)) {
    console.log("Android CI Auto-Repair inference_duration_ms: " + result.inference_duration_ms);
  }
  if (result.response_diagnostics) {
    console.log("Android CI Auto-Repair response_diagnostics: " +
      JSON.stringify(sanitizeModelResponseDiagnostics(result.response_diagnostics)));
  }
  if (Number.isSafeInteger(result.model_input_bytes)) {
    console.log("Android CI Auto-Repair model_input_bytes: " + result.model_input_bytes +
      " / " + result.model_input_budget_bytes);
  }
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
