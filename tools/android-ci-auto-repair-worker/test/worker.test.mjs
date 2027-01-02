import test from "node:test";
import assert from "node:assert/strict";
import worker from "../src/index.mjs";
import { signRawBody } from "../src/protocol.mjs";

const SECRET = "test-only-webhook-secret-material-0123456789";
const NOW = Date.now();

function envelope(overrides = {}) {
  return {
    schema_version: 1,
    delivery_id: "delivery-worker-0123456789",
    sent_at: NOW,
    repository: { id: "1474087252", full_name: "berkah-pos/btp" },
    workflow: { id: 432452966, name: "Android CI" },
    run: { id: 9001, attempt: 1, event: "pull_request", conclusion: "failure" },
    pull_request: {
      number: 42,
      state: "open",
      base_ref: "main",
      base_repository_full_name: "berkah-pos/btp",
      head_ref: "auto-repair-canary/test-fixture",
      head_sha: "a".repeat(40),
      head_repository_full_name: "berkah-pos/btp",
    },
    failed_jobs: [{ name: "quality", conclusion: "failure", logs: "compile failed" }],
    source_files: [{ path: "app/src/main/Example.kt", content: "class Example" }],
    ...overrides,
  };
}

function createEnvironment(options = {}) {
  const accepted = new Set();
  const sessionCounts = new Map();
  let replayCalls = 0;
  let inferenceCalls = 0;
  let lastInferenceOptions = null;
  const proposal = {
    schema_version: 1,
    decision: "patch",
    summary: "Fix the compile error.",
    diagnosis: "A null value is dereferenced.",
    patch: [{ operation: "replace", path: "app/src/main/Example.kt", content: "class Example { }" }],
    context_requests: [],
    regression_test_plan: ["Add a null input test."],
  };
  return {
    env: {
      REPAIR_ENABLED: options.enabled === false ? "false" : "true",
      REPAIR_SCOPE: options.scope ?? "staging-canary",
      REPAIR_ALLOWED_PR_NUMBER: options.allowedPrNumber ?? "42",
      REPAIR_ALLOWED_BRANCH: options.allowedBranch ?? "auto-repair-canary/test-fixture",
      BTP_REPAIR_HMAC_SECRET: SECRET,
      EXPECTED_REPOSITORY_ID: "1474087252",
      EXPECTED_REPOSITORY: "berkah-pos/btp",
      EXPECTED_WORKFLOWS_JSON: JSON.stringify([
        { id: 432452966, name: "Android CI" },
        { id: 432668438, name: "POS and Room v1 to v8 Instrumentation Tests" },
        { id: 432655592, name: "CI Admission Check" },
        { id: 471062158, name: "Required CI Gate Signal" },
        { id: 471142392, name: "Android CI Auto-Repair Worker Tests" },
        { id: 469782971, name: "Android PR Repair Worker Tests" },
      ]),
      MODEL_ID: "@cf/test/model",
      REPLAY_GUARD: {
        idFromName: (name) => name,
        get: () => ({
          fetch: async (_url, init) => {
            replayCalls += 1;
            const body = JSON.parse(init.body);
            if (accepted.has(body.delivery_id)) {
              return new Response(JSON.stringify({ error: "REPLAY_DETECTED", retryable: false }), {
                status: 409,
                headers: { "content-type": "application/json" },
              });
            }
            if (body.repair_session_id !== undefined) {
              const current = sessionCounts.get(body.repair_session_id) ?? 0;
              const expected = current + 1;
              if (current >= 2 || body.session_inference_call_count > 2) {
                return new Response(JSON.stringify({
                  error: "SESSION_BUDGET_EXHAUSTED",
                  retryable: false,
                }), {
                  status: 429,
                  headers: { "content-type": "application/json" },
                });
              }
              if (body.session_inference_call_count !== expected) {
                return new Response(JSON.stringify({
                  error: "SESSION_BUDGET_SEQUENCE_INVALID",
                  retryable: false,
                }), {
                  status: 409,
                  headers: { "content-type": "application/json" },
                });
              }
              sessionCounts.set(body.repair_session_id, body.session_inference_call_count);
            }
            accepted.add(body.delivery_id);
            return new Response(null, { status: 204 });
          },
        }),
      },
      AI: {
        run: async (_modelId, inferenceOptions) => {
          inferenceCalls += 1;
          lastInferenceOptions = inferenceOptions;
          if (options.aiError) throw options.aiError;
          return { response: JSON.stringify(proposal) };
        },
      },
    },
    inferenceCalls: () => inferenceCalls,
    replayCalls: () => replayCalls,
    lastInferenceOptions: () => lastInferenceOptions,
  };
}

async function makeRequest(body, secret = SECRET, signatureOverride = null) {
  const raw = JSON.stringify(body);
  const signature = signatureOverride ?? await signRawBody(raw, secret);
  return new Request("https://worker.example/v1/diagnose", {
    method: "POST",
    headers: {
      "content-type": "application/json",
      "x-btp-timestamp": String(body.sent_at),
      "x-btp-delivery-id": body.delivery_id,
      "x-btp-signature": signature,
    },
    body: raw,
  });
}

test("disabled ingress probe verifies HMAC and first replay consumption without invoking AI", async () => {
  const { env, inferenceCalls, replayCalls } = createEnvironment({ enabled: false });
  const body = envelope();
  const response = await worker.fetch(await makeRequest(body), env);
  assert.equal(response.status, 404);
  assert.deepEqual(await response.json(), { error: "REPAIR_DISABLED", inference_invoked: false });
  assert.equal(replayCalls(), 1);
  assert.equal(inferenceCalls(), 0);

  const replay = await worker.fetch(await makeRequest(body), env);
  assert.equal(replay.status, 409);
  assert.deepEqual(await replay.json(), { error: "REPLAY_DETECTED", inference_invoked: false });
  assert.equal(replayCalls(), 2);
  assert.equal(inferenceCalls(), 0);
});

test("returns a structured proposal after signature, eligibility and replay checks", async () => {
  const { env, inferenceCalls } = createEnvironment();
  const response = await worker.fetch(await makeRequest(envelope()), env);
  const body = await response.json();
  assert.equal(response.status, 200);
  assert.equal(body.decision, "patch");
  assert.equal(body.delivery_id, "delivery-worker-0123456789");
  assert.equal(body.inference_invoked, true);
  assert.equal(inferenceCalls(), 1);
});

test("bad signature does not consume delivery ID; the same valid request is then accepted once and replay rejected", async () => {
  const { env, inferenceCalls, replayCalls } = createEnvironment({ enabled: false });
  const body = envelope();
  const invalid = await worker.fetch(
    await makeRequest(body, SECRET, "sha256=" + "0".repeat(64)),
    env,
  );
  assert.equal(invalid.status, 401);
  assert.deepEqual(await invalid.json(), { error: "SIGNATURE_INVALID" });
  assert.equal(replayCalls(), 0);
  assert.equal(inferenceCalls(), 0);

  // Same body, timestamp and delivery ID: only the signature changes from invalid to valid.
  const firstValid = await worker.fetch(await makeRequest(body), env);
  assert.equal(firstValid.status, 404);
  assert.deepEqual(await firstValid.json(), { error: "REPAIR_DISABLED", inference_invoked: false });
  assert.equal(replayCalls(), 1);
  assert.equal(inferenceCalls(), 0);

  // Exact same valid request is a duplicate and must be rejected by the replay guard.
  const duplicate = await worker.fetch(await makeRequest(body), env);
  assert.equal(duplicate.status, 409);
  assert.deepEqual(await duplicate.json(), { error: "REPLAY_DETECTED", inference_invoked: false });
  assert.equal(replayCalls(), 2);
  assert.equal(inferenceCalls(), 0);
});

test("rejects a non-canary PR at the Worker boundary before replay consumption or inference", async () => {
  const { env, inferenceCalls, replayCalls } = createEnvironment({ enabled: false });
  const body = envelope({
    pull_request: {
      number: 43,
      state: "open",
      base_ref: "main",
      base_repository_full_name: "berkah-pos/btp",
      head_ref: "feature/ordinary-pr",
      head_sha: "b".repeat(40),
      head_repository_full_name: "berkah-pos/btp",
    },
  });
  const response = await worker.fetch(await makeRequest(body), env);
  assert.equal(response.status, 403);
  assert.deepEqual(await response.json(), { error: "REPAIR_SCOPE_NOT_ALLOWED", inference_invoked: false });
  assert.equal(replayCalls(), 0);
  assert.equal(inferenceCalls(), 0);
});

test("rejects a different canary PR even when its branch has the allowed prefix", async () => {
  const { env, inferenceCalls, replayCalls } = createEnvironment({ enabled: false });
  const body = envelope({
    pull_request: {
      number: 209,
      state: "open",
      base_ref: "main",
      base_repository_full_name: "berkah-pos/btp",
      head_ref: "auto-repair-canary/another-pr",
      head_sha: "d".repeat(40),
      head_repository_full_name: "berkah-pos/btp",
    },
  });
  const response = await worker.fetch(await makeRequest(body), env);
  assert.equal(response.status, 403);
  assert.deepEqual(await response.json(), { error: "REPAIR_SCOPE_NOT_ALLOWED", inference_invoked: false });
  assert.equal(replayCalls(), 0);
  assert.equal(inferenceCalls(), 0);
});

test("rejects the right branch when PR number is not the pinned canary", async () => {
  const { env, inferenceCalls, replayCalls } = createEnvironment({ enabled: false });
  const body = envelope({
    pull_request: {
      number: 209,
      state: "open",
      base_ref: "main",
      base_repository_full_name: "berkah-pos/btp",
      head_ref: "auto-repair-canary/test-fixture",
      head_sha: "e".repeat(40),
      head_repository_full_name: "berkah-pos/btp",
    },
  });
  env.REPAIR_ALLOWED_PR_NUMBER = "210";
  const response = await worker.fetch(await makeRequest(body), env);
  assert.equal(response.status, 403);
  assert.deepEqual(await response.json(), { error: "REPAIR_SCOPE_NOT_ALLOWED", inference_invoked: false });
  assert.equal(replayCalls(), 0);
  assert.equal(inferenceCalls(), 0);
});

test("rejects traversal-like canary branch names at the Worker boundary", async () => {
  const { env, inferenceCalls, replayCalls } = createEnvironment({ enabled: false });
  const body = envelope({
    pull_request: {
      number: 44,
      state: "open",
      base_ref: "main",
      base_repository_full_name: "berkah-pos/btp",
      head_ref: "auto-repair-canary/../main",
      head_sha: "c".repeat(40),
      head_repository_full_name: "berkah-pos/btp",
    },
  });
  const response = await worker.fetch(await makeRequest(body), env);
  assert.equal(response.status, 403);
  assert.deepEqual(await response.json(), { error: "REPAIR_SCOPE_NOT_ALLOWED", inference_invoked: false });
  assert.equal(replayCalls(), 0);
  assert.equal(inferenceCalls(), 0);
});

test("staging-general accepts ordinary same-repository PRs without canary pins", async () => {
  const { env, inferenceCalls, replayCalls } = createEnvironment({ scope: "staging-general" });
  delete env.REPAIR_ALLOWED_PR_NUMBER;
  delete env.REPAIR_ALLOWED_BRANCH;
  const body = envelope({
    pull_request: {
      number: 314,
      state: "open",
      base_ref: "main",
      base_repository_full_name: "berkah-pos/btp",
      head_ref: "feature/ordinary-pos-fix",
      head_sha: "f".repeat(40),
      head_repository_full_name: "berkah-pos/btp",
    },
  });
  const response = await worker.fetch(await makeRequest(body), env);
  assert.equal(response.status, 200);
  assert.equal((await response.json()).inference_invoked, true);
  assert.equal(replayCalls(), 1);
  assert.equal(inferenceCalls(), 1);
});

test("staging-general rejects a missing base repository identity before replay consumption or inference", async () => {
  const { env, inferenceCalls, replayCalls } = createEnvironment({ scope: "staging-general" });
  const body = envelope();
  delete body.pull_request.base_repository_full_name;

  const response = await worker.fetch(await makeRequest(body), env);
  assert.equal(response.status, 422);
  assert.deepEqual(await response.json(), { error: "PAYLOAD_NOT_ELIGIBLE" });
  assert.equal(replayCalls(), 0);
  assert.equal(inferenceCalls(), 0);
});

test("staging-general rejects a foreign base repository before replay consumption or inference", async () => {
  const { env, inferenceCalls, replayCalls } = createEnvironment({ scope: "staging-general" });
  const body = envelope({
    pull_request: {
      number: 318,
      state: "open",
      base_ref: "main",
      base_repository_full_name: "contributor/btp",
      head_ref: "feature/base-spoof",
      head_sha: "4".repeat(40),
      head_repository_full_name: "berkah-pos/btp",
    },
  });
  const response = await worker.fetch(await makeRequest(body), env);
  assert.equal(response.status, 422);
  assert.deepEqual(await response.json(), { error: "PAYLOAD_NOT_ELIGIBLE" });
  assert.equal(replayCalls(), 0);
  assert.equal(inferenceCalls(), 0);
});

test("staging-general rejects fork PRs before replay consumption or inference", async () => {
  const { env, inferenceCalls, replayCalls } = createEnvironment({ scope: "staging-general" });
  delete env.REPAIR_ALLOWED_PR_NUMBER;
  delete env.REPAIR_ALLOWED_BRANCH;
  const body = envelope({
    pull_request: {
      number: 315,
      state: "open",
      base_ref: "main",
      base_repository_full_name: "berkah-pos/btp",
      head_ref: "contribution/fix",
      head_sha: "1".repeat(40),
      head_repository_full_name: "external/btp",
    },
  });
  const response = await worker.fetch(await makeRequest(body), env);
  assert.equal(response.status, 422);
  assert.deepEqual(await response.json(), { error: "PAYLOAD_NOT_ELIGIBLE" });
  assert.equal(replayCalls(), 0);
  assert.equal(inferenceCalls(), 0);
});

test("staging-general rejects unsafe or main-branch PR refs before replay consumption", async () => {
  const { env, inferenceCalls, replayCalls } = createEnvironment({ scope: "staging-general" });
  delete env.REPAIR_ALLOWED_PR_NUMBER;
  delete env.REPAIR_ALLOWED_BRANCH;
  for (const [index, headRef] of ["main", "../main", "feature//bad", "feature/.hidden", "feature/test.lock"].entries()) {
    const body = envelope({
      delivery_id: "delivery-general-scope-" + index.toString().padStart(4, "0"),
      pull_request: {
        number: 316 + index,
        state: "open",
        base_ref: "main",
        base_repository_full_name: "berkah-pos/btp",
        head_ref: headRef,
        head_sha: String(index + 3).repeat(40),
        head_repository_full_name: "berkah-pos/btp",
      },
    });
    const response = await worker.fetch(await makeRequest(body), env);
    assert.equal(response.status, headRef === "main" ? 422 : 403, headRef);
  }
  assert.equal(replayCalls(), 0);
  assert.equal(inferenceCalls(), 0);
});

test("incomplete Worker identity configuration is explicitly pre-inference", async () => {
  const { env, inferenceCalls, replayCalls } = createEnvironment({ enabled: false });
  delete env.EXPECTED_REPOSITORY_ID;
  const response = await worker.fetch(await makeRequest(envelope()), env);
  assert.equal(response.status, 503);
  assert.deepEqual(await response.json(), {
    error: "WORKER_CONFIGURATION_INCOMPLETE",
    inference_invoked: false,
  });
  assert.equal(replayCalls(), 0);
  assert.equal(inferenceCalls(), 0);
});

test("replay guard unavailability is explicitly pre-inference", async () => {
  const { env, inferenceCalls } = createEnvironment({ enabled: true });
  delete env.REPLAY_GUARD;
  const response = await worker.fetch(await makeRequest(envelope()), env);
  assert.equal(response.status, 503);
  assert.deepEqual(await response.json(), {
    error: "REPLAY_GUARD_UNAVAILABLE",
    inference_invoked: false,
  });
  assert.equal(inferenceCalls(), 0);
});

test("fails closed when exact PR and branch pins are missing", async () => {
  const { env, inferenceCalls, replayCalls } = createEnvironment({ enabled: false });
  delete env.REPAIR_ALLOWED_PR_NUMBER;
  const response = await worker.fetch(await makeRequest(envelope()), env);
  assert.equal(response.status, 503);
  assert.deepEqual(await response.json(), { error: "WORKER_SCOPE_NOT_CONFIGURED", inference_invoked: false });
  assert.equal(replayCalls(), 0);
  assert.equal(inferenceCalls(), 0);
});

test("fails closed when the Worker canary scope is not configured", async () => {
  const { env, inferenceCalls, replayCalls } = createEnvironment({
    enabled: false,
    scope: undefined,
  });
  delete env.REPAIR_SCOPE;
  const response = await worker.fetch(await makeRequest(envelope()), env);
  assert.equal(response.status, 503);
  assert.deepEqual(await response.json(), { error: "WORKER_SCOPE_NOT_CONFIGURED", inference_invoked: false });
  assert.equal(replayCalls(), 0);
  assert.equal(inferenceCalls(), 0);
});

test("rejects an old delivery timestamp before inference", async () => {
  const { env, inferenceCalls } = createEnvironment();
  const body = envelope({ sent_at: NOW - 10 * 60 * 1000 });
  const response = await worker.fetch(await makeRequest(body), env);
  assert.equal(response.status, 401);
  assert.equal((await response.json()).error, "SIGNATURE_TIMESTAMP_INVALID");
  assert.equal(inferenceCalls(), 0);
});

test("accepts an exact allowlisted POS and Room workflow identity", async () => {
  const { env, inferenceCalls } = createEnvironment();
  const room = envelope({
    workflow: {
      id: 432668438,
      name: "POS and Room v1 to v8 Instrumentation Tests",
    },
  });
  const response = await worker.fetch(await makeRequest(room), env);
  assert.equal(response.status, 200);
  assert.equal((await response.json()).decision, "patch");
  assert.equal(inferenceCalls(), 1);
});

test("rejects an Android CI workflow ID mismatch before replay consumption or inference", async () => {
  const { env, inferenceCalls } = createEnvironment();
  const wrongWorkflow = envelope({ workflow: { id: 432452967, name: "Android CI" } });
  const response = await worker.fetch(await makeRequest(wrongWorkflow), env);
  assert.equal(response.status, 422);
  assert.equal((await response.json()).error, "PAYLOAD_NOT_ELIGIBLE");
  assert.equal(inferenceCalls(), 0);
});

test("rejects repository mismatch and duplicate deliveries", async () => {
  const { env, inferenceCalls } = createEnvironment();
  const wrongRepo = envelope({ repository: { id: "1", full_name: "attacker/repo" } });
  const rejected = await worker.fetch(await makeRequest(wrongRepo), env);
  assert.equal(rejected.status, 422);

  const body = envelope();
  const first = await worker.fetch(await makeRequest(body), env);
  const replay = await worker.fetch(await makeRequest(body), env);
  assert.equal(first.status, 200);
  assert.equal(replay.status, 409);
  assert.equal(inferenceCalls(), 1);
});

test("requests JSON object mode from the model while retaining local strict JSON and schema validation", async () => {
  const { env, inferenceCalls, lastInferenceOptions } = createEnvironment();
  const response = await worker.fetch(await makeRequest(envelope()), env);
  const body = await response.json();

  assert.equal(response.status, 200);
  assert.equal(body.decision, "patch");
  assert.equal(inferenceCalls(), 1);
  assert.deepEqual(lastInferenceOptions().response_format, { type: "json_object" });
  assert.equal(lastInferenceOptions().max_tokens, 8192);
});

test("Prompt 04 session counter rejects replayed counts before a third Workers AI inference", async () => {
  const { env, inferenceCalls } = createEnvironment({ scope: "staging-general" });
  const sessionId = "btp-247-abcdef123456-9000123456";
  const contract = {
    id: "PROMPT04_UPDATE_APK_REPLACEMENT_PRESERVATION",
    title: "Preserve the previous verified APK when replacement fails.",
    acceptance_criteria: ["Failed promotion leaves old APK bytes unchanged."],
    required_source_paths: [
      "app/src/main/java/id/berkahtigaputeri/basicpos/data/update/AppUpdateManager.kt",
      "app/src/main/java/id/berkahtigaputeri/basicpos/data/update/UpdateIntegrity.kt",
      "app/src/test/java/id/berkahtigaputeri/basicpos/licensing/UpdateIntegrityTest.kt",
    ],
  };
  const prompt04Payload = (callCount, deliveryId) => envelope({
    delivery_id: deliveryId,
    pull_request: {
      number: 247,
      state: "open",
      base_ref: "main",
      base_repository_full_name: "berkah-pos/btp",
      head_ref: "feat/prompt04-update-download-preservation",
      head_sha: "b".repeat(40),
      head_repository_full_name: "berkah-pos/btp",
    },
    repair_contract: contract,
    repair_session_id: sessionId,
    session_inference_call_count: callCount,
  });

  const first = await worker.fetch(await makeRequest(
    prompt04Payload(1, "delivery-prompt04-call-0001"),
  ), env);
  assert.equal(first.status, 200);

  const second = await worker.fetch(await makeRequest(
    prompt04Payload(2, "delivery-prompt04-call-0002"),
  ), env);
  assert.equal(second.status, 200);
  assert.equal(inferenceCalls(), 2);

  // A fresh delivery cannot reset the durable session sequence to one.
  const replayedSession = await worker.fetch(await makeRequest(
    prompt04Payload(1, "delivery-prompt04-call-0003"),
  ), env);
  assert.equal(replayedSession.status, 429);
  assert.deepEqual(await replayedSession.json(), {
    error: "SESSION_BUDGET_EXHAUSTED",
    inference_invoked: false,
    retryable: false,
    retry_policy: "NO_AUTOMATIC_RETRY_WITHIN_THIS_REPAIR_SESSION",
  });
  assert.equal(inferenceCalls(), 2);
});

test("requests JSON object mode from Workers AI while retaining strict local validation", async () => {
  const { env, inferenceCalls, lastInferenceOptions } = createEnvironment();
  const response = await worker.fetch(await makeRequest(envelope()), env);
  const body = await response.json();

  assert.equal(response.status, 200);
  assert.equal(body.decision, "patch");
  assert.equal(inferenceCalls(), 1);
  assert.deepEqual(lastInferenceOptions().response_format, { type: "json_object" });
  assert.equal(lastInferenceOptions().max_tokens, 8192);
});

test("accepts fenced JSON from Workers AI while retaining strict proposal validation", async () => {
  const { env } = createEnvironment();
  const proposal = {
    schema_version: 1,
    decision: "non_actionable",
    summary: "No safe patch is justified.",
    diagnosis: "The supplied evidence does not establish a root cause.",
    patch: [],
    context_requests: [],
    regression_test_plan: [],
  };
  const fence = String.fromCharCode(96).repeat(3);
  env.AI.run = async () => ({ response: fence + "json\n" + JSON.stringify(proposal) + "\n" + fence });
  const response = await worker.fetch(await makeRequest(envelope()), env);
  const body = await response.json();
  assert.equal(response.status, 200);
  assert.equal(body.decision, "non_actionable");
  assert.equal(body.inference_invoked, true);
});

test("returns safe shape-only diagnostics for empty, non-JSON, truncated and schema-invalid responses", async () => {
  const samples = [
    ["AI_RESPONSE_EMPTY", { response: "   " }, null],
    ["AI_RESPONSE_NOT_JSON", { response: "private provider diagnostics" }, null],
    ["AI_RESPONSE_TRUNCATED", {
      response: '{"schema_version":1,"decision":"patch","patch":[',
      finish_reason: "length",
    }, null],
    ["AI_RESPONSE_SCHEMA_INVALID", {
      response: JSON.stringify({
        schema_version: 1,
        decision: "patch",
        summary: "A patch with invalid schema",
        diagnosis: "Patch is required but empty.",
        patch: [],
        context_requests: [],
        regression_test_plan: [],
      }),
    }, "PATCH_DECISION_EMPTY"],
  ];

  for (const [error, modelResult, expectedSchemaIssue] of samples) {
    const { env } = createEnvironment();
    env.AI.run = async () => modelResult;
    const response = await worker.fetch(await makeRequest(envelope()), env);
    const body = await response.json();
    assert.equal(response.status, 502, error);
    assert.equal(body.error, error);
    assert.equal(body.inference_invoked, true);
    assert.equal(body.retryable, false);
    assert.equal(typeof body.response_diagnostics.response_length, "number");
    assert.equal(typeof body.response_diagnostics.starts_with_fence, "boolean");
    assert.equal(typeof body.response_diagnostics.ends_with_fence, "boolean");
    assert.equal(typeof body.response_diagnostics.has_opening_brace, "boolean");
    assert.equal(typeof body.response_diagnostics.has_closing_brace, "boolean");
    assert.equal(["length", "stop", "unknown"].includes(body.response_diagnostics.finish_reason), true);
    assert.equal(["raw", "fenced", "embedded", "none"].includes(body.response_diagnostics.json_extraction), true);
    if (expectedSchemaIssue) {
      assert.equal(body.response_diagnostics.schema_issue, expectedSchemaIssue);
    } else {
      assert.equal("schema_issue" in body.response_diagnostics, false);
    }
    assert.doesNotMatch(JSON.stringify(body), /private provider diagnostics/);
  }
});

test("distinguishes missing Workers AI binding before inference", async () => {
  const { env, inferenceCalls } = createEnvironment();
  delete env.AI;
  const response = await worker.fetch(await makeRequest(envelope()), env);
  assert.equal(response.status, 503);
  assert.deepEqual(await response.json(), {
    error: "WORKERS_AI_BINDING_UNAVAILABLE",
    inference_invoked: false,
    retryable: false,
  });
  assert.equal(inferenceCalls(), 0);
});

test("distinguishes missing model configuration before inference", async () => {
  const { env, inferenceCalls } = createEnvironment();
  delete env.MODEL_ID;
  const response = await worker.fetch(await makeRequest(envelope()), env);
  assert.equal(response.status, 503);
  assert.deepEqual(await response.json(), {
    error: "MODEL_ID_NOT_CONFIGURED",
    inference_invoked: false,
    retryable: false,
  });
  assert.equal(inferenceCalls(), 0);
});

test("parses documented Workers AI provider codes from a primitive thrown string", async () => {
  const { env, inferenceCalls } = createEnvironment({
    aiError: "Workers AI internal error code 3040: private capacity diagnostic",
  });
  const response = await worker.fetch(await makeRequest(envelope({
    delivery_id: "delivery-provider-primitive-string-3040",
  })), env);
  const body = await response.json();
  assert.equal(response.status, 429);
  assert.equal(body.error, "AI_CAPACITY_UNAVAILABLE");
  assert.equal(body.provider_code, 3040);
  assert.equal(body.inference_invoked, true);
  assert.equal(body.retryable, true);
  assert.doesNotMatch(JSON.stringify(body), /private capacity diagnostic/i);
  assert.equal(inferenceCalls(), 1);
});

test("reports only allowlisted shape and field names for an unrecognized plain-object provider failure", async () => {
  const aiError = {
    message: "private provider diagnostic",
    response: { status: 502, headers: { "x-private-account": "never-expose" } },
    privateAccountId: "never-expose",
    privateStack: "never-expose",
  };
  const { env, inferenceCalls } = createEnvironment({ aiError });
  const response = await worker.fetch(await makeRequest(envelope({
    delivery_id: "delivery-provider-plain-object",
  })), env);
  const body = await response.json();
  assert.equal(response.status, 503);
  assert.equal(body.error, "AI_PROVIDER_FAILURE");
  assert.equal(body.provider_code, null);
  assert.equal(body.provider_error_class, "UNKNOWN");
  assert.equal(body.provider_error_shape, "OBJECT");
  assert.deepEqual(body.provider_error_fields, ["message", "response", "response.status"]);
  assert.equal(body.provider_http_status, 502);
  assert.equal(body.inference_invoked, true);
  assert.equal(body.retryable, false);
  assert.doesNotMatch(JSON.stringify(body), /private provider diagnostic|privateAccountId|privateStack|never-expose/i);
  assert.equal(inferenceCalls(), 1);
});

test("classifies an unrecognized primitive-string provider failure without exposing its contents", async () => {
  const { env, inferenceCalls } = createEnvironment({
    aiError: "private provider detail that has no documented code",
  });
  const response = await worker.fetch(await makeRequest(envelope({
    delivery_id: "delivery-provider-primitive-string-unknown",
  })), env);
  const body = await response.json();
  assert.equal(response.status, 503);
  assert.equal(body.error, "AI_PROVIDER_FAILURE");
  assert.equal(body.provider_code, null);
  assert.equal(body.provider_error_class, "UNKNOWN");
  assert.equal(body.provider_error_shape, "STRING");
  assert.equal(body.provider_error_fields, undefined);
  assert.doesNotMatch(JSON.stringify(body), /private provider detail/i);
  assert.equal(inferenceCalls(), 1);
});

test("classifies a network transport error by safe message category without exposing its message", async () => {
  const { env, inferenceCalls } = createEnvironment({
    aiError: new Error("Network connection lost. private account diagnostic"),
  });
  const response = await worker.fetch(await makeRequest(envelope({
    delivery_id: "delivery-provider-network-transport",
  })), env);
  const body = await response.json();
  assert.equal(response.status, 503);
  assert.equal(body.error, "AI_PROVIDER_FAILURE");
  assert.equal(body.provider_error_class, "ERROR");
  assert.equal(body.provider_message_class, "NETWORK_TRANSPORT_FAILURE");
  assert.equal(body.provider_error_shape, "ERROR");
  assert.deepEqual(body.provider_error_fields, ["message", "name"]);
  assert.equal(body.retryable, false);
  assert.doesNotMatch(JSON.stringify(body), /Network connection lost|private account diagnostic/i);
  assert.equal(inferenceCalls(), 1);
});

test("classifies an unrecognized provider failure with safe error class and inference duration only", async () => {
  const { env, inferenceCalls } = createEnvironment({
    aiError: new Error("private provider endpoint and account diagnostics"),
  });
  const response = await worker.fetch(await makeRequest(envelope()), env);
  assert.equal(response.status, 503);
  const body = await response.json();
  assert.equal(body.error, "AI_PROVIDER_FAILURE");
  assert.equal(body.provider_code, null);
  assert.equal(body.provider_error_class, "ERROR");
  assert.equal(body.provider_message_class, "UNKNOWN_MESSAGE");
  assert.equal(body.inference_invoked, true);
  assert.equal(body.retryable, false);
  assert.equal(body.retry_policy, "NO_AUTOMATIC_RETRY_UNTIL_PROVIDER_STATE_IS_REASSESSED");
  assert.ok(Number.isSafeInteger(body.inference_duration_ms));
  assert.ok(body.inference_duration_ms >= 0 && body.inference_duration_ms <= 120_000);
  assert.doesNotMatch(JSON.stringify(body), /private provider endpoint|account diagnostics/);
  assert.equal(inferenceCalls(), 1);
});

test("classifies documented Workers AI account, model, size and timeout errors safely", async () => {
  const cases = [
    [3023, 403, "AI_ACCOUNT_BLOCKED", "OWNER_ACCOUNT_ACCESS_REVIEW"],
    [3041, 403, "AI_MODEL_ACCESS_DENIED", "OWNER_MODEL_ACCESS_REVIEW"],
    [5018, 403, "AI_MODEL_ACCESS_DENIED", "OWNER_MODEL_ACCESS_REVIEW"],
    [5016, 403, "AI_MODEL_AGREEMENT_REQUIRED", "OWNER_MODEL_AGREEMENT_REVIEW"],
    [5007, 400, "AI_MODEL_NOT_FOUND", "OWNER_MODEL_CONFIGURATION_REVIEW"],
    [3042, 404, "AI_MODEL_ID_INVALID", "OWNER_MODEL_CONFIGURATION_REVIEW"],
    [5028, 410, "AI_MODEL_DEPRECATED", "OWNER_MODEL_CONFIGURATION_REVIEW"],
    [3006, 413, "AI_PROVIDER_REQUEST_TOO_LARGE", null],
    [3007, 408, "AI_REQUEST_TIMEOUT", null],
    [3008, 408, "AI_REQUEST_ABORTED", null],
  ];
  for (const [code, status, expectedError, actionRequired] of cases) {
    const aiError = Object.assign(
      new Error("private provider diagnostic for code " + code),
      { code, status },
    );
    const { env, inferenceCalls } = createEnvironment({ aiError });
    const response = await worker.fetch(await makeRequest(envelope({
      delivery_id: "delivery-provider-code-" + code,
    })), env);
    const body = await response.json();
    assert.equal(response.status, status, String(code));
    assert.equal(body.error, expectedError, String(code));
    assert.equal(body.provider_code, code, String(code));
    assert.equal(body.inference_invoked, true, String(code));
    assert.equal(body.retryable, false, String(code));
    if (actionRequired) assert.equal(body.action_required, actionRequired, String(code));
    assert.doesNotMatch(JSON.stringify(body), /private provider diagnostic/i);
    assert.equal(inferenceCalls(), 1, String(code));
  }
});

test("extracts allowlisted provider codes from nested objects and structured error messages", async () => {
  const cases = [
    [Object.assign(new Error("private nested diagnostic"), { errors: [{ code: 3023 }] }), 403, "AI_ACCOUNT_BLOCKED", 3023],
    [new Error('Workers AI returned {"errors":[{"code":5018,"message":"private"}]}'), 403, "AI_MODEL_ACCESS_DENIED", 5018],
    [new Error("Workers AI internal error code 3042: private details"), 404, "AI_MODEL_ID_INVALID", 3042],
  ];
  for (const [aiError, status, expectedError, providerCode] of cases) {
    const { env, inferenceCalls } = createEnvironment({ aiError });
    const response = await worker.fetch(await makeRequest(envelope({
      delivery_id: "delivery-provider-shape-" + providerCode,
    })), env);
    const body = await response.json();
    assert.equal(response.status, status);
    assert.equal(body.error, expectedError);
    assert.equal(body.provider_code, providerCode);
    assert.equal(body.inference_invoked, true);
    assert.doesNotMatch(JSON.stringify(body), /private nested diagnostic|private details|"message":"private"/i);
    assert.equal(inferenceCalls(), 1);
  }
});

test("preserves bounded Retry-After and safe HTTP status for an unrecognized provider failure", async () => {
  const retryAt = new Date(Date.now() + 30_000).toUTCString();
  const aiError = Object.assign(
    new Error("private provider endpoint and account diagnostics"),
    { status: "504", response: { headers: new Headers({ "retry-after": retryAt }) } },
  );
  const { env, inferenceCalls } = createEnvironment({ aiError });
  const response = await worker.fetch(await makeRequest(envelope()), env);
  const body = await response.json();
  assert.equal(response.status, 503);
  assert.equal(body.error, "AI_PROVIDER_FAILURE");
  assert.equal(body.provider_code, null);
  assert.equal(body.provider_error_class, "ERROR");
  assert.equal(body.provider_http_status, 504);
  assert.equal(body.inference_invoked, true);
  assert.equal(body.retryable, false);
  assert.equal(body.retry_policy, "NO_AUTOMATIC_RETRY_UNTIL_PROVIDER_STATE_IS_REASSESSED");
  assert.ok(Number.isSafeInteger(body.retry_after_seconds));
  assert.ok(body.retry_after_seconds >= 1 && body.retry_after_seconds <= 60);
  assert.ok(Number.isSafeInteger(body.inference_duration_ms));
  assert.equal(response.headers.get("retry-after"), String(body.retry_after_seconds));
  assert.doesNotMatch(JSON.stringify(body), /private provider endpoint|account diagnostics/i);
  assert.equal(inferenceCalls(), 1);
});

test("maps an explicit runtime TimeoutError without inventing a provider code", async () => {
  const aiError = Object.assign(
    new Error("private timeout diagnostic"),
    { name: "TimeoutError" },
  );
  const { env, inferenceCalls } = createEnvironment({ aiError });
  const response = await worker.fetch(await makeRequest(envelope()), env);
  const body = await response.json();
  assert.equal(response.status, 408);
  assert.equal(body.error, "AI_REQUEST_TIMEOUT");
  assert.equal(body.provider_code, null);
  assert.equal(body.provider_error_class, "TIMEOUT_ERROR");
  assert.equal(body.inference_invoked, true);
  assert.equal(body.retryable, false);
  assert.equal(body.retry_policy, "NO_AUTOMATIC_RETRY_AFTER_REQUEST_TIMEOUT_OR_ABORT");
  assert.ok(Number.isSafeInteger(body.inference_duration_ms));
  assert.equal(inferenceCalls(), 1);
  assert.doesNotMatch(JSON.stringify(body), /private timeout diagnostic/i);
});

test("does not invent a documented provider classification for unsupported code 5006", async () => {
  const aiError = Object.assign(
    new Error("private provider diagnostic"),
    { code: 5006, status: 400 },
  );
  const { env, inferenceCalls } = createEnvironment({ aiError });
  const response = await worker.fetch(await makeRequest(envelope()), env);
  const body = await response.json();
  assert.equal(response.status, 503);
  assert.equal(body.error, "AI_PROVIDER_FAILURE");
  assert.equal(body.provider_code, null);
  assert.equal(body.provider_http_status, 400);
  assert.equal(body.provider_error_class, "ERROR");
  assert.equal(body.inference_invoked, true);
  assert.equal(body.retryable, false);
  assert.equal(inferenceCalls(), 1);
  assert.doesNotMatch(JSON.stringify(body), /private provider diagnostic/i);
});

test("rejects oversize requests before parsing or inference", async () => {
  const { env, inferenceCalls } = createEnvironment();
  env.MAX_BODY_BYTES = "32";
  const response = await worker.fetch(await makeRequest(envelope()), env);
  assert.equal(response.status, 413);
  assert.equal(inferenceCalls(), 0);
});

test("enforces the coordinator-aligned 49,152-byte Worker body ceiling", async () => {
  const { env, inferenceCalls, replayCalls } = createEnvironment({ enabled: false });
  env.MAX_BODY_BYTES = "49152";
  const oversized = envelope({
    source_files: [{ path: "large-evidence.txt", content: "x".repeat(50_000) }],
  });
  const response = await worker.fetch(await makeRequest(oversized), env);
  assert.equal(response.status, 413);
  assert.equal(inferenceCalls(), 0);
  assert.equal(replayCalls(), 0);
});


test("classifies daily Workers AI quota exhaustion without exposing provider diagnostics", async () => {
  const privateDiagnostic = "private provider details and account usage";
  const aiError = Object.assign(new Error(privateDiagnostic), { code: 3036, status: 429 });
  const { env, inferenceCalls } = createEnvironment({ aiError });
  const response = await worker.fetch(await makeRequest(envelope()), env);
  const body = await response.json();

  assert.equal(response.status, 429);
  assert.equal(body.error, "AI_DAILY_QUOTA_EXHAUSTED");
  assert.equal(body.inference_invoked, true);
  assert.equal(body.provider_code, 3036);
  assert.equal(body.retryable, false);
  assert.equal(body.resume_condition, "PROVIDER_QUOTA_AVAILABILITY_RECONFIRMED");
  assert.equal(body.retry_policy, "DO_NOT_RETRY_UNTIL_PROVIDER_AVAILABILITY_IS_CONFIRMED");
  assert.doesNotMatch(JSON.stringify(body), /private provider details|account usage/i);
  assert.equal(inferenceCalls(), 1);
});

test("classifies temporary provider capacity separately and preserves a bounded Retry-After", async () => {
  const aiError = new Error("Workers AI error code 3040: private capacity diagnostics");
  aiError.retryAfterSeconds = 27;
  const { env, inferenceCalls } = createEnvironment({ aiError });
  const response = await worker.fetch(await makeRequest(envelope()), env);
  const body = await response.json();

  assert.equal(response.status, 429);
  assert.equal(body.error, "AI_CAPACITY_UNAVAILABLE");
  assert.equal(body.inference_invoked, true);
  assert.equal(body.provider_code, 3040);
  assert.equal(body.retryable, true);
  assert.equal(body.retry_policy, "EXPONENTIAL_BACKOFF_WITH_JITTER_ON_SEPARATE_CONTINUATION");
  assert.equal(body.retry_after_seconds, 27);
  assert.equal(response.headers.get("retry-after"), "27");
  assert.doesNotMatch(JSON.stringify(body), /private capacity diagnostics/i);
  assert.equal(inferenceCalls(), 1);
});

test("classifies paid-model requirements as an owner configuration blocker, never a quota retry", async () => {
  const aiError = Object.assign(new Error("private paid model diagnostic"), { code: 5035, status: 403 });
  const { env, inferenceCalls } = createEnvironment({ aiError });
  const response = await worker.fetch(await makeRequest(envelope()), env);
  const body = await response.json();

  assert.equal(response.status, 403);
  assert.equal(body.error, "AI_MODEL_REQUIRES_PAID_PLAN");
  assert.equal(body.inference_invoked, true);
  assert.equal(body.provider_code, 5035);
  assert.equal(body.retryable, false);
  assert.equal(body.action_required, "OWNER_MODEL_CONFIGURATION_REVIEW");
  assert.equal(body.retry_policy, "NO_AUTOMATIC_PLAN_OR_MODEL_CHANGE");
  assert.doesNotMatch(JSON.stringify(body), /private paid model diagnostic/i);
  assert.equal(inferenceCalls(), 1);
});
