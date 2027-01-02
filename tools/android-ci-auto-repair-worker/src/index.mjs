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

function isAllowedStagingCanaryRef(branch) {
  if (typeof branch !== "string" || !branch.startsWith("auto-repair-canary/")) return false;
  const parts = branch.split("/");
  return /^auto-repair-canary\/[A-Za-z0-9][A-Za-z0-9._/-]*$/.test(branch) &&
    parts.every((part) => part && part !== "." && part !== "..");
}

function isAllowedStagingGeneralPR(pr, expectedRepositoryName) {
  if (!pr || typeof pr !== "object" || Array.isArray(pr)) return false;
  if (!Number.isSafeInteger(pr.number) || pr.number < 1 ||
      pr.state !== "open" || pr.base_ref !== "main" ||
      pr.head_repository_full_name !== expectedRepositoryName) return false;
  const branch = pr.head_ref;
  if (typeof branch !== "string" || branch.length < 1 || branch.length > 255 ||
      branch === "main" || !/^[A-Za-z0-9][A-Za-z0-9._/-]*$/.test(branch) ||
      branch.includes("..") || branch.includes("//") || branch.endsWith("/")) return false;
  return branch.split("/").every((part) =>
    part.length > 0 && part !== "." && part !== ".." &&
    !part.startsWith(".") && !part.endsWith(".") &&
    !part.toLowerCase().endsWith(".lock")
  );
}

function configuredInteger(value, fallback) {
  const parsed = Number(value);
  return Number.isSafeInteger(parsed) && parsed > 0 ? parsed : fallback;
}

const WORKERS_AI_PROVIDER_CODES = new Set([3006, 3007, 3008, 3023, 3036, 3040, 3041, 3042, 5007, 5016, 5018, 5028, 5035]);

function safeRetryAfterSeconds(error) {
  let current = error;
  for (let depth = 0; current && depth < 4; depth += 1) {
    const responseHeaders = current.response?.headers ?? current.headers;
    const headerValue = typeof responseHeaders?.get === "function"
      ? responseHeaders.get("retry-after")
      : responseHeaders?.["retry-after"] ?? responseHeaders?.["Retry-After"];
    const candidates = [
      current.retryAfterSeconds,
      current.retry_after_seconds,
      current.retryAfter,
      headerValue,
    ];
    for (const candidate of candidates) {
      const text = typeof candidate === "number" ? String(candidate) :
        typeof candidate === "string" ? candidate.trim() : "";
      if (/^\d{1,5}$/.test(text)) {
        const seconds = Number(text);
        if (Number.isSafeInteger(seconds) && seconds >= 1 && seconds <= 86400) return seconds;
        continue;
      }
      // Retry-After also permits an HTTP date. Preserve only bounded future waits.
      const retryAt = Date.parse(text);
      if (Number.isFinite(retryAt)) {
        const seconds = Math.ceil((retryAt - Date.now()) / 1000);
        if (Number.isSafeInteger(seconds) && seconds >= 1 && seconds <= 86400) return seconds;
      }
    }
    current = current.cause;
  }
  return null;
}

function workersAIProviderCode(error) {
  let current = error;
  for (let depth = 0; current !== null && current !== undefined && depth < 4; depth += 1) {
    const nestedCodes = [
      current?.code,
      current?.internalCode,
      current?.error_code,
      current?.errors?.[0]?.code,
      current?.error?.code,
      current?.data?.code,
      current?.data?.errors?.[0]?.code,
      current?.response?.data?.code,
      current?.response?.data?.errors?.[0]?.code,
      current?.response?.errors?.[0]?.code,
    ];
    for (const candidate of nestedCodes) {
      const text = typeof candidate === "number" ? String(candidate) :
        typeof candidate === "string" ? candidate.trim() : "";
      if (/^\d{4}$/.test(text)) {
        const code = Number(text);
        if (WORKERS_AI_PROVIDER_CODES.has(code)) return code;
      }
    }

    // Workers AI bindings can reject with a primitive string or a plain object,
    // not only an Error instance. Parse only known numeric provider codes.
    const messages = [
      typeof current === "string" ? current : null,
      typeof current?.message === "string" ? current.message : null,
      typeof current?.error === "string" ? current.error : null,
      typeof current?.data?.message === "string" ? current.data.message : null,
      typeof current?.response?.data?.message === "string" ? current.response.data.message : null,
    ];
    for (const message of messages) {
      if (typeof message !== "string") continue;
      const match = message.match(/(?:\b(?:internal\s+)?(?:error\s+)?code\s*[:=]?\s*|["']code["']\s*:\s*)(3006|3007|3008|3023|3036|3040|3041|3042|5007|5016|5018|5028|5035)\b/i);
      if (match) return Number(match[1]);
    }
    current = current?.cause;
  }
  return null;
}

function safeProviderHttpStatus(error) {
  let current = error;
  for (let depth = 0; current && depth < 4; depth += 1) {
    const candidates = [
      current.status,
      current.statusCode,
      current.response?.status,
      current.response?.statusCode,
      current.cause?.status,
      current.cause?.response?.status,
    ];
    for (const candidate of candidates) {
      const numeric = typeof candidate === "string" && /^\d{3}$/.test(candidate)
        ? Number(candidate) : candidate;
      if (Number.isSafeInteger(numeric) && numeric >= 400 && numeric <= 599) {
        return numeric;
      }
    }
    current = current.cause;
  }
  return null;
}

const SAFE_PROVIDER_ERROR_CLASSES = new Map([
  ["Error", "ERROR"],
  ["TypeError", "TYPE_ERROR"],
  ["RangeError", "RANGE_ERROR"],
  ["AbortError", "ABORT_ERROR"],
  ["TimeoutError", "TIMEOUT_ERROR"],
  ["InternalError", "INTERNAL_ERROR"],
  ["DOMException", "DOM_EXCEPTION"],
]);

function safeProviderMessageClass(error) {
  let current = error;
  for (let depth = 0; current !== null && current !== undefined && depth < 4; depth += 1) {
    const messages = [];
    if (typeof current === "string") messages.push(current);
    try {
      if (typeof current.message === "string") messages.push(current.message);
    } catch {
      // Never let an exotic provider getter break error classification.
    }
    try {
      if (typeof current.error === "string") messages.push(current.error);
    } catch {
      // Ignore inaccessible provider fields.
    }
    try {
      if (typeof current.data?.message === "string") messages.push(current.data.message);
    } catch {
      // Ignore inaccessible nested provider fields.
    }
    try {
      if (typeof current.response?.data?.message === "string") messages.push(current.response.data.message);
    } catch {
      // Ignore inaccessible nested provider fields.
    }

    for (const message of messages) {
      const value = message.toLowerCase();
      if (/network connection lost|networkerror|failed to fetch|fetch failed|connection reset|connection refused|socket hang.?up|econnreset|econnrefused|dns lookup failed/.test(value)) {
        return "NETWORK_TRANSPORT_FAILURE";
      }
      if (/timed? out|timeout|deadline exceeded/.test(value)) return "REQUEST_TIMEOUT";
      if (/daily free allocation|quota exhausted|neuron allocation|quota limit/.test(value)) {
        return "PROVIDER_QUOTA";
      }
      if (/capacity temporarily exceeded|out of capacity|provider overloaded|at capacity/.test(value)) {
        return "PROVIDER_CAPACITY";
      }
      if (/no such model|model not found|invalid model id|model name is invalid/.test(value)) {
        return "MODEL_NOT_FOUND";
      }
      if (/workers paid plan|paid plan required|not entitled|not allowed to access this model|model access denied/.test(value)) {
        return "MODEL_ACCESS_DENIED";
      }
      if (/invalid request|invalid input|incomplete request|request is too large|payload too large/.test(value)) {
        return "INPUT_REJECTED";
      }
      if (/internal error|upstream error|service unavailable|provider unavailable|http 5[0-9]{2}/.test(value)) {
        return "PROVIDER_INTERNAL";
      }
    }

    try {
      current = current.cause;
    } catch {
      break;
    }
  }
  return "UNKNOWN_MESSAGE";
}

function safeProviderErrorClass(error) {
  let fallback = "UNKNOWN";
  let current = error;
  for (let depth = 0; current && depth < 4; depth += 1) {
    const safeClass = SAFE_PROVIDER_ERROR_CLASSES.get(current.name);
    if (safeClass && safeClass !== "ERROR") return safeClass;
    if (safeClass) fallback = safeClass;
    current = current.cause;
  }
  return fallback;
}

const SAFE_PROVIDER_ERROR_FIELD_NAMES = new Set([
  "name", "message", "code", "internalCode", "error_code", "status", "statusCode",
  "cause", "response", "errors", "data", "error", "retryAfter", "retryAfterSeconds",
  "retry_after_seconds",
]);

function safeProviderErrorShape(error) {
  if (error === null) return "NULL";
  if (error === undefined) return "UNDEFINED";
  if (typeof error === "string") return "STRING";
  if (typeof error === "number") return "NUMBER";
  if (typeof error === "boolean") return "BOOLEAN";
  if (typeof error === "symbol") return "SYMBOL";
  if (typeof error === "bigint") return "BIGINT";
  if (Array.isArray(error)) return "ARRAY";
  if (error instanceof Error) return "ERROR";
  if (typeof error === "function") return "FUNCTION";
  if (typeof error === "object") return "OBJECT";
  return "UNKNOWN";
}

function safeProviderErrorFields(error) {
  const found = new Set();
  let current = error;
  for (let depth = 0; current !== null && current !== undefined && depth < 4 && found.size < 16; depth += 1) {
    if ((typeof current === "object" && current !== null) || typeof current === "function") {
      for (const field of SAFE_PROVIDER_ERROR_FIELD_NAMES) {
        try {
          if (field in current) found.add(depth === 0 ? field : "cause." + field);
        } catch {
          // Ignore exotic or inaccessible provider properties.
        }
      }
      const nested = [
        ["response", "response"],
        ["data", "data"],
        ["error", "error"],
        ["errors.0", "errors"],
      ];
      for (const [prefix, property] of nested) {
        let value = null;
        try {
          const candidate = current[property];
          value = property === "errors" && Array.isArray(candidate) ? candidate[0] : candidate;
        } catch {
          continue;
        }
        if (!value || typeof value !== "object") continue;
        for (const field of ["code", "internalCode", "error_code", "status", "statusCode", "message"]) {
          try {
            if (field in value) found.add(prefix + "." + field);
          } catch {
            // Field names only; never read or expose provider values here.
          }
        }
      }
    }
    try {
      current = current?.cause;
    } catch {
      break;
    }
  }
  return [...found].sort().slice(0, 16);
}

export function classifyWorkersAIError(error) {
  const providerCode = workersAIProviderCode(error);
  const providerErrorClass = safeProviderErrorClass(error);
  const providerMessageClass = safeProviderMessageClass(error);
  const providerErrorShape = safeProviderErrorShape(error);
  const providerErrorFields = safeProviderErrorFields(error);
  const retryAfterSeconds = safeRetryAfterSeconds(error);

  if (providerCode === 3023) {
    return {
      error: "AI_ACCOUNT_BLOCKED",
      provider_code: 3023,
      http_status: 403,
      inference_invoked: true,
      retryable: false,
      action_required: "OWNER_ACCOUNT_ACCESS_REVIEW",
      retry_policy: "NO_AUTOMATIC_RETRY_UNTIL_ACCOUNT_ACCESS_IS_REASSESSED",
    };
  }

  if ([3041, 5018].includes(providerCode)) {
    return {
      error: "AI_MODEL_ACCESS_DENIED",
      provider_code: providerCode,
      http_status: 403,
      inference_invoked: true,
      retryable: false,
      action_required: "OWNER_MODEL_ACCESS_REVIEW",
      retry_policy: "NO_AUTOMATIC_RETRY_UNTIL_MODEL_ACCESS_IS_REASSESSED",
    };
  }

  if (providerCode === 5016) {
    return {
      error: "AI_MODEL_AGREEMENT_REQUIRED",
      provider_code: 5016,
      http_status: 403,
      inference_invoked: true,
      retryable: false,
      action_required: "OWNER_MODEL_AGREEMENT_REVIEW",
      retry_policy: "NO_AUTOMATIC_RETRY_UNTIL_MODEL_AGREEMENT_IS_RESOLVED",
    };
  }

  if (providerCode === 5007) {
    return {
      error: "AI_MODEL_NOT_FOUND",
      provider_code: 5007,
      http_status: 400,
      inference_invoked: true,
      retryable: false,
      action_required: "OWNER_MODEL_CONFIGURATION_REVIEW",
      retry_policy: "NO_AUTOMATIC_MODEL_SUBSTITUTION",
    };
  }

  if (providerCode === 3042) {
    return {
      error: "AI_MODEL_ID_INVALID",
      provider_code: 3042,
      http_status: 404,
      inference_invoked: true,
      retryable: false,
      action_required: "OWNER_MODEL_CONFIGURATION_REVIEW",
      retry_policy: "NO_AUTOMATIC_MODEL_SUBSTITUTION",
    };
  }

  if (providerCode === 5028) {
    return {
      error: "AI_MODEL_DEPRECATED",
      provider_code: 5028,
      http_status: 410,
      inference_invoked: true,
      retryable: false,
      action_required: "OWNER_MODEL_CONFIGURATION_REVIEW",
      retry_policy: "NO_AUTOMATIC_MODEL_SUBSTITUTION",
    };
  }

  if (providerCode === 3006) {
    return {
      error: "AI_PROVIDER_REQUEST_TOO_LARGE",
      provider_code: 3006,
      http_status: 413,
      inference_invoked: true,
      retryable: false,
      retry_policy: "NO_AUTOMATIC_RETRY_WITH_UNCHANGED_MODEL_INPUT",
    };
  }

  if (providerCode === 3007 || providerErrorClass === "TIMEOUT_ERROR") {
    return {
      error: "AI_REQUEST_TIMEOUT",
      provider_code: providerCode === 3007 ? 3007 : null,
      provider_error_class: providerErrorClass,
      http_status: 408,
      ...(safeProviderHttpStatus(error) ? { provider_http_status: safeProviderHttpStatus(error) } : {}),
      inference_invoked: true,
      retryable: false,
      retry_policy: "NO_AUTOMATIC_RETRY_AFTER_REQUEST_TIMEOUT_OR_ABORT",
      ...(retryAfterSeconds ? { retry_after_seconds: retryAfterSeconds } : {}),
    };
  }

  if (providerCode === 3008 || providerErrorClass === "ABORT_ERROR") {
    return {
      error: "AI_REQUEST_ABORTED",
      provider_code: providerCode === 3008 ? 3008 : null,
      provider_error_class: providerErrorClass,
      http_status: 408,
      ...(safeProviderHttpStatus(error) ? { provider_http_status: safeProviderHttpStatus(error) } : {}),
      inference_invoked: true,
      retryable: false,
      retry_policy: "NO_AUTOMATIC_RETRY_AFTER_REQUEST_TIMEOUT_OR_ABORT",
      ...(retryAfterSeconds ? { retry_after_seconds: retryAfterSeconds } : {}),
    };
  }

  if (providerCode === 3036) {
    return {
      error: "AI_DAILY_QUOTA_EXHAUSTED",
      provider_code: 3036,
      http_status: 429,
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
      http_status: 429,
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
      http_status: 403,
      inference_invoked: true,
      retryable: false,
      action_required: "OWNER_MODEL_CONFIGURATION_REVIEW",
      retry_policy: "NO_AUTOMATIC_PLAN_OR_MODEL_CHANGE",
    };
  }

  const providerHttpStatus = safeProviderHttpStatus(error);
  return {
    error: "AI_PROVIDER_FAILURE",
    provider_code: null,
    provider_error_class: providerErrorClass,
    provider_message_class: providerMessageClass,
    provider_error_shape: providerErrorShape,
    ...(providerErrorFields.length ? { provider_error_fields: providerErrorFields } : {}),
    inference_invoked: true,
    retryable: false,
    retry_policy: "NO_AUTOMATIC_RETRY_UNTIL_PROVIDER_STATE_IS_REASSESSED",
    ...(providerHttpStatus ? { provider_http_status: providerHttpStatus } : {}),
    ...(retryAfterSeconds ? { retry_after_seconds: retryAfterSeconds } : {}),
  };
}

async function consumeDelivery(env, deliveryId, sentAt, maxAgeMs, payload) {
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
      ...(payload.repair_session_id ? {
        repair_session_id: payload.repair_session_id,
        session_inference_call_count: payload.session_inference_call_count,
      } : {}),
    }),
  });
  let body = null;
  if (response.status !== 204) {
    try {
      body = await response.json();
    } catch {
      body = null;
    }
  }
  return { status: response.status, body };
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
  const inferenceStartedAtMs = Date.now();
  try {
    result = await env.AI.run(env.MODEL_ID, {
      messages,
      temperature: 0,
      max_tokens: 8192,
      response_format: { type: "json_object" },
      chat_template_kwargs: { enable_thinking: false },
    });
  } catch (error) {
    const failure = classifyWorkersAIError(error);
    const status = Number.isSafeInteger(failure.http_status) ? failure.http_status : 503;
    const elapsedMs = Date.now() - inferenceStartedAtMs;
    const inferenceDurationMs = Number.isSafeInteger(elapsedMs) &&
      elapsedMs >= 0 && elapsedMs <= 24 * 60 * 60 * 1000 ? elapsedMs : null;
    const { http_status: _internalHttpStatus, ...safeFailure } = failure;
    const safeDetails = {
      ...safeFailure,
      ...(inferenceDurationMs !== null ? { inference_duration_ms: inferenceDurationMs } : {}),
    };
    const headers = failure.retry_after_seconds
      ? { "retry-after": String(failure.retry_after_seconds) }
      : {};
    throw createSafeWorkerFailure(failure.error, status, safeDetails, headers);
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

    // The Worker independently enforces the selected staging scope before
    // replay consumption or inference. General mode accepts only the same
    // open, same-repository PR-to-main contract already validated above.
    if (env.REPAIR_SCOPE === "staging-canary") {
      const allowedPrNumber = configuredInteger(env.REPAIR_ALLOWED_PR_NUMBER, 0);
      const allowedBranch = env.REPAIR_ALLOWED_BRANCH;
      if (!allowedPrNumber || !isAllowedStagingCanaryRef(allowedBranch)) {
        return json({ error: "WORKER_SCOPE_NOT_CONFIGURED", inference_invoked: false }, 503);
      }
      if (Number(payload.pull_request.number) !== allowedPrNumber ||
          payload.pull_request.head_ref !== allowedBranch) {
        return json({ error: "REPAIR_SCOPE_NOT_ALLOWED", inference_invoked: false }, 403);
      }
    } else if (env.REPAIR_SCOPE === "staging-general") {
      if (!isAllowedStagingGeneralPR(payload.pull_request, expectedRepositoryName)) {
        return json({ error: "REPAIR_SCOPE_NOT_ALLOWED", inference_invoked: false }, 403);
      }
    } else {
      return json({ error: "WORKER_SCOPE_NOT_CONFIGURED", inference_invoked: false }, 503);
    }

    let replayResult;
    try {
      replayResult = await consumeDelivery(env, deliveryIdHeader, timestamp, maxAgeMs, payload);
    } catch {
      return json({ error: "REPLAY_GUARD_UNAVAILABLE", inference_invoked: false }, 503);
    }
    if (replayResult.status === 409 && replayResult.body?.error === "REPLAY_DETECTED") {
      return json({ error: "REPLAY_DETECTED", inference_invoked: false }, 409);
    }
    if (replayResult.status === 429 &&
        replayResult.body?.error === "SESSION_BUDGET_EXHAUSTED" &&
        replayResult.body?.retryable === false) {
      return json({
        error: "SESSION_BUDGET_EXHAUSTED",
        inference_invoked: false,
        retryable: false,
        retry_policy: "NO_AUTOMATIC_RETRY_WITHIN_THIS_REPAIR_SESSION",
      }, 429);
    }
    if (replayResult.status === 409 &&
        replayResult.body?.error === "SESSION_BUDGET_SEQUENCE_INVALID" &&
        replayResult.body?.retryable === false) {
      return json({
        error: "SESSION_BUDGET_SEQUENCE_INVALID",
        inference_invoked: false,
        retryable: false,
      }, 409);
    }
    if (replayResult.status !== 204) {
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
