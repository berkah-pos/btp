import {
  buildRepairMessages,
  inspectModelProposalResponse,
  redactTree,
  validateEnvelope,
  verifyRawBodySignature,
} from "./protocol.mjs";
import { ReplayGuard } from "./replay-guard.mjs";

export { ReplayGuard };

function json(body, status = 200, extraHeaders = {}) {
  return new Response(JSON.stringify(body), {
    status,
    headers: {
      "content-type": "application/json; charset=utf-8",
      "cache-control": "no-store",
      "x-content-type-options": "nosniff",
      ...extraHeaders,
    },
  });
}

function createSafeWorkerFailure(error, status, details = {}, headers = {}) {
  const failure = new Error(error);
  failure.safeResponse = { error, ...details };
  failure.status = status;
  failure.safeHeaders = headers;
  return failure;
}

function isEligibleSameRepositoryPRBranch(branch) {
  if (typeof branch !== "string" || !branch || branch.length > 255 ||
      branch === "main" || branch.startsWith("/") || branch.endsWith("/") ||
      branch.endsWith(".") || branch.includes("..") || branch.includes("@{") ||
      /[\x00-\x20\x7f~^:?*\[\]\\]/.test(branch)) {
    return false;
  }
  return branch.split("/").every((part) =>
    part.length > 0 && !part.startsWith(".") && !part.endsWith(".") &&
    !part.toLowerCase().endsWith(".lock")
  );
}

function configuredInteger(value, fallback) {
  const parsed = Number(value);
  return Number.isSafeInteger(parsed) && parsed > 0 ? parsed : fallback;
}

const WORKERS_AI_PROVIDER_CODES = new Set([3007, 3008, 3023, 3036, 3040, 3041, 5007, 5028, 5035]);

function safeRetryAfterSeconds(error) {
  let current = error;
  for (let depth = 0; current && depth < 3; depth += 1) {
    const candidates = [
      current.retryAfterSeconds,
      current.retry_after_seconds,
      current.retryAfter,
      current.response?.headers?.get?.("retry-after"),
      current.headers?.get?.("retry-after"),
    ];
    for (const candidate of candidates) {
      const text = typeof candidate === "number" ? String(candidate) :
        typeof candidate === "string" ? candidate.trim() : "";
      if (!/^\d{1,5}$/.test(text)) continue;
      const seconds = Number(text);
      if (Number.isSafeInteger(seconds) && seconds >= 1 && seconds <= 86400) return seconds;
    }
    current = current.cause;
  }
  return null;
}

function workersAIProviderCode(error) {
  let current = error;
  for (let depth = 0; current && depth < 3; depth += 1) {
    const nestedCodes = [
      current.code,
      current.internalCode,
      current.error_code,
      current.errors?.[0]?.code,
      current.error?.code,
      current.data?.errors?.[0]?.code,
      current.response?.errors?.[0]?.code,
    ];
    for (const candidate of nestedCodes) {
      const text = typeof candidate === "number" ? String(candidate) :
        typeof candidate === "string" ? candidate.trim() : "";
      if (/^\d{4}$/.test(text)) {
        const code = Number(text);
        if (WORKERS_AI_PROVIDER_CODES.has(code)) return code;
      }
    }

    const message = typeof current.message === "string" ? current.message : "";
    const match = message.match(/(?:\b(?:internal\s+)?(?:error\s+)?code\s*[:=]?\s*|["']code["']\s*:\s*)(3007|3008|3023|3036|3040|3041|5007|5028|5035)\b/i);
    if (match) return Number(match[1]);
    current = current.cause;
  }
  return null;
}

export function classifyWorkersAIError(error) {
  const providerCode = workersAIProviderCode(error);
  const retryAfterSeconds = safeRetryAfterSeconds(error);

  if (providerCode === 3023) {
    return {
      error: "AI_ACCOUNT_BLOCKED",
      provider_code: 3023,
      inference_invoked: true,
      retryable: false,
      action_required: "OWNER_ACCOUNT_ACCESS_REVIEW",
      retry_policy: "NO_AUTOMATIC_RETRY_UNTIL_ACCOUNT_ACCESS_IS_REASSESSED",
    };
  }

  if (providerCode === 3041) {
    return {
      error: "AI_MODEL_ACCESS_DENIED",
      provider_code: 3041,
      inference_invoked: true,
      retryable: false,
      action_required: "OWNER_MODEL_ACCESS_REVIEW",
      retry_policy: "NO_AUTOMATIC_RETRY_UNTIL_MODEL_ACCESS_IS_REASSESSED",
    };
  }

  if (providerCode === 5007) {
    return {
      error: "AI_MODEL_NOT_FOUND",
      provider_code: 5007,
      inference_invoked: true,
      retryable: false,
      action_required: "OWNER_MODEL_CONFIGURATION_REVIEW",
      retry_policy: "NO_AUTOMATIC_RETRY_UNTIL_MODEL_CONFIGURATION_IS_CORRECTED",
    };
  }

  if (providerCode === 5028) {
    return {
      error: "AI_MODEL_DEPRECATED",
      provider_code: 5028,
      inference_invoked: true,
      retryable: false,
      action_required: "OWNER_MODEL_CONFIGURATION_REVIEW",
      retry_policy: "NO_AUTOMATIC_RETRY_UNTIL_MODEL_CONFIGURATION_IS_CORRECTED",
    };
  }

  if (providerCode === 3007 || providerCode === 3008) {
    return {
      error: providerCode === 3007 ? "AI_REQUEST_TIMEOUT" : "AI_REQUEST_ABORTED",
      provider_code: providerCode,
      inference_invoked: true,
      retryable: false,
      retry_policy: "NO_AUTOMATIC_RETRY_AFTER_REQUEST_TIMEOUT_OR_ABORT",
    };
  }

  if (providerCode === 3036) {
    return {
      error: "AI_DAILY_QUOTA_EXHAUSTED",
      provider_code: 3036,
      inference_invoked: true,
      retryable: false,
      resume_condition: "PROVIDER_QUOTA_AVAILABILITY_RECONFIRMED",
      retry_policy: "DO_NOT_RETRY_UNTIL_PROVIDER_AVAILABILITY_IS_CONFIRMED",
    };
  }

  if (providerCode === 3040) {
    return {
      error: "AI_CAPACITY_UNAVAILABLE",
      provider_code: 3040,
      inference_invoked: true,
      retryable: true,
      retry_policy: "EXPONENTIAL_BACKOFF_WITH_JITTER_ON_SEPARATE_CONTINUATION",
      ...(retryAfterSeconds ? { retry_after_seconds: retryAfterSeconds } : {}),
    };
  }

  if (providerCode === 5035) {
    return {
      error: "AI_MODEL_REQUIRES_PAID_PLAN",
      provider_code: 5035,
      inference_invoked: true,
      retryable: false,
      action_required: "OWNER_MODEL_CONFIGURATION_REVIEW",
      retry_policy: "NO_AUTOMATIC_PLAN_OR_MODEL_CHANGE",
    };
  }

  return {
    error: "AI_PROVIDER_FAILURE",
    inference_invoked: true,
    retryable: false,
    retry_policy: "NO_AUTOMATIC_RETRY_UNTIL_PROVIDER_STATE_IS_REASSESSED",
  };
}

async function consumeDelivery(env, deliveryId, sentAt, maxAgeMs) {
  const namespace = env.REPLAY_GUARD;
  if (!namespace || typeof namespace.idFromName !== "function") {
    throw new Error("Replay guard binding is unavailable.");
  }
  const objectId = namespace.idFromName(String(env.EXPECTED_REPOSITORY_ID));
  const stub = namespace.get(objectId);
  const response = await stub.fetch("https://replay-guard/consume", {
    method: "POST",
    headers: { "content-type": "application/json" },
    body: JSON.stringify({
      delivery_id: deliveryId,
      expires_at: sentAt + maxAgeMs * 2,
    }),
  });
  return response.status;
}

async function runInference(env, payload) {
  if (!env.AI || typeof env.AI.run !== "function") {
    throw createSafeWorkerFailure("WORKERS_AI_BINDING_UNAVAILABLE", 503, {
      inference_invoked: false,
      retryable: false,
    });
  }
  if (typeof env.MODEL_ID !== "string" || env.MODEL_ID.length === 0) {
    throw createSafeWorkerFailure("MODEL_ID_NOT_CONFIGURED", 503, {
      inference_invoked: false,
      retryable: false,
    });
  }

  let messages;
  try {
    messages = buildRepairMessages(payload);
  } catch {
    throw createSafeWorkerFailure("WORKER_INPUT_PREPARATION_FAILED", 503, {
      inference_invoked: false,
      retryable: false,
    });
  }

  let result;
  try {
    result = await env.AI.run(env.MODEL_ID, {
      messages,
      temperature: 0,
      max_tokens: 8192,
      chat_template_kwargs: { enable_thinking: false },
    });
  } catch (error) {
    const failure = classifyWorkersAIError(error);
    const status = failure.provider_code === 3036 || failure.provider_code === 3040
      ? 429
      : [3023, 3041, 5035].includes(failure.provider_code)
        ? 403
        : failure.provider_code === 5007
          ? 400
          : failure.provider_code === 5028
            ? 410
            : [3007, 3008].includes(failure.provider_code)
              ? 408
              : 503;
    const headers = failure.retry_after_seconds
      ? { "retry-after": String(failure.retry_after_seconds) }
      : {};
    throw createSafeWorkerFailure(failure.error, status, failure, headers);
  }

  const inspected = inspectModelProposalResponse(result);
  if (!inspected.ok) {
    throw createSafeWorkerFailure(inspected.error, 502, {
      inference_invoked: true,
      retryable: false,
      retry_policy: "DO_NOT_APPLY_PATCH_FROM_INVALID_MODEL_RESPONSE",
      response_diagnostics: {
        ...inspected.diagnostics,
        ...(inspected.schema_issue ? { schema_issue: inspected.schema_issue } : {}),
      },
    });
  }
  return inspected.proposal;
}

export default {
  async fetch(request, env) {
    const url = new URL(request.url);
    if (url.pathname !== "/v1/diagnose") return json({ error: "NOT_FOUND" }, 404);
    if (request.method !== "POST") return json({ error: "METHOD_NOT_ALLOWED" }, 405);

    const secret = env.BTP_REPAIR_HMAC_SECRET;
    const expectedRepositoryId = env.EXPECTED_REPOSITORY_ID;
    const expectedRepositoryName = env.EXPECTED_REPOSITORY ?? "berkah-pos/btp";
    if (typeof secret !== "string" || secret.length < 32 ||
        typeof expectedRepositoryId !== "string" || expectedRepositoryId.length === 0) {
      return json({ error: "WORKER_CONFIGURATION_INCOMPLETE", inference_invoked: false }, 503);
    }

    const maxBodyBytes = configuredInteger(env.MAX_BODY_BYTES, 49_152);
    const contentLength = Number(request.headers.get("content-length") ?? "0");
    if (contentLength > maxBodyBytes) return json({ error: "REQUEST_TOO_LARGE" }, 413);

    let rawBytes;
    try {
      rawBytes = await request.arrayBuffer();
    } catch {
      return json({ error: "INVALID_REQUEST_BODY" }, 400);
    }
    if (rawBytes.byteLength === 0 || rawBytes.byteLength > maxBodyBytes) {
      return json({ error: "INVALID_REQUEST_SIZE" }, 413);
    }

    let rawBody;
    let payload;
    try {
      rawBody = new TextDecoder("utf-8", { fatal: true }).decode(rawBytes);
      payload = JSON.parse(rawBody);
    } catch {
      return json({ error: "INVALID_JSON" }, 400);
    }

    const maxAgeMs = configuredInteger(env.SIGNATURE_MAX_AGE_MS, 5 * 60 * 1000);
    const timestampHeader = request.headers.get("x-btp-timestamp") ?? "";
    const deliveryIdHeader = request.headers.get("x-btp-delivery-id") ?? "";
    const timestamp = Number(timestampHeader);
    if (!/^\d{13}$/.test(timestampHeader) || !Number.isSafeInteger(timestamp) ||
        timestamp !== payload.sent_at || deliveryIdHeader !== payload.delivery_id) {
      return json({ error: "SIGNATURE_METADATA_MISMATCH" }, 401);
    }
    if (timestamp > Date.now() + 30_000 || Date.now() - timestamp > maxAgeMs) {
      return json({ error: "SIGNATURE_TIMESTAMP_INVALID" }, 401);
    }

    const signature = request.headers.get("x-btp-signature") ?? "";
    if (!await verifyRawBodySignature(rawBody, secret, signature)) {
      return json({ error: "SIGNATURE_INVALID" }, 401);
    }

    let expectedWorkflows;
    try {
      expectedWorkflows = JSON.parse(env.EXPECTED_WORKFLOWS_JSON ?? "[]");
      if (!Array.isArray(expectedWorkflows) || expectedWorkflows.length === 0 ||
          expectedWorkflows.some((item) =>
            !Number.isSafeInteger(item?.id) || typeof item?.name !== "string" || item.name.length === 0
          )) {
        throw new TypeError("EXPECTED_WORKFLOWS_JSON is invalid.");
      }
      validateEnvelope(payload, {
        repositoryId: expectedRepositoryId,
        repositoryName: expectedRepositoryName,
        workflows: expectedWorkflows,
        maxAgeMs,
      });
    } catch {
      return json({ error: "PAYLOAD_NOT_ELIGIBLE" }, 422);
    }

    // The staging Worker independently enforces the same canary-only boundary as
    // the coordinator. Reject out-of-scope PRs before consuming replay state or
    // invoking Workers AI. Missing scope configuration fails closed.
    if (env.REPAIR_SCOPE !== "staging-same-repo-pr") {
      return json({ error: "WORKER_SCOPE_NOT_CONFIGURED", inference_invoked: false }, 503);
    }
    if (!isEligibleSameRepositoryPRBranch(payload.pull_request.head_ref)) {
      return json({ error: "REPAIR_SCOPE_NOT_ALLOWED", inference_invoked: false }, 403);
    }

    let replayStatus;
    try {
      replayStatus = await consumeDelivery(env, deliveryIdHeader, timestamp, maxAgeMs);
    } catch {
      return json({ error: "REPLAY_GUARD_UNAVAILABLE", inference_invoked: false }, 503);
    }
    if (replayStatus === 409) {
      return json({ error: "REPLAY_DETECTED", inference_invoked: false }, 409);
    }
    if (replayStatus !== 204) {
      return json({ error: "REPLAY_GUARD_REJECTED", inference_invoked: false }, 503);
    }

    // Disabled staging probes still validate HMAC, payload eligibility and first-use
    // replay consumption. This branch always returns before Workers AI inference.
    if (env.REPAIR_ENABLED !== "true") {
      return json({ error: "REPAIR_DISABLED", inference_invoked: false }, 404);
    }

    try {
      const proposal = await runInference(env, redactTree(payload));
      return json({
        schema_version: 1,
        delivery_id: deliveryIdHeader,
        inference_invoked: true,
        decision: proposal.decision,
        summary: proposal.summary,
        diagnosis: proposal.diagnosis,
        patch: proposal.patch,
        context_requests: proposal.context_requests,
        regression_test_plan: proposal.regression_test_plan,
      });
    } catch (error) {
      // Only stable allowlisted error codes cross the Worker boundary. No raw
      // provider diagnostics, model output or exception messages are exposed.
      if (error?.safeResponse && Number.isSafeInteger(error.status)) {
        return json(error.safeResponse, error.status, error.safeHeaders ?? {});
      }
      return json({
        error: "WORKER_INTERNAL_FAILURE",
        inference_invoked: false,
        retryable: false,
      }, 503);
    }
  },
};
