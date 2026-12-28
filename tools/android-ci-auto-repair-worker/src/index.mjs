import {
  buildRepairMessages,
  parseModelProposal,
  redactTree,
  validateEnvelope,
  verifyRawBodySignature,
} from "./protocol.mjs";
import { ReplayGuard } from "./replay-guard.mjs";

export { ReplayGuard };

function json(body, status = 200) {
  return new Response(JSON.stringify(body), {
    status,
    headers: {
      "content-type": "application/json; charset=utf-8",
      "cache-control": "no-store",
      "x-content-type-options": "nosniff",
    },
  });
}

function configuredInteger(value, fallback) {
  const parsed = Number(value);
  return Number.isSafeInteger(parsed) && parsed > 0 ? parsed : fallback;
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
    throw new Error("Workers AI binding is unavailable.");
  }
  if (typeof env.MODEL_ID !== "string" || env.MODEL_ID.length === 0) {
    throw new Error("Workers AI MODEL_ID has not been configured.");
  }
  const result = await env.AI.run(env.MODEL_ID, {
    messages: buildRepairMessages(payload),
    temperature: 0,
    max_tokens: 8192,
    chat_template_kwargs: { enable_thinking: false },
  });
  return parseModelProposal(result);
}

export default {
  async fetch(request, env) {
    const url = new URL(request.url);
    if (url.pathname !== "/v1/diagnose") return json({ error: "NOT_FOUND" }, 404);
    if (request.method !== "POST") return json({ error: "METHOD_NOT_ALLOWED" }, 405);

    if (env.REPAIR_ENABLED !== "true") {
      return json({ error: "REPAIR_DISABLED" }, 404);
    }

    const secret = env.BTP_REPAIR_HMAC_SECRET;
    const expectedRepositoryId = env.EXPECTED_REPOSITORY_ID;
    const expectedRepositoryName = env.EXPECTED_REPOSITORY ?? "berkah-pos/btp";
    if (typeof secret !== "string" || secret.length < 32 ||
        typeof expectedRepositoryId !== "string" || expectedRepositoryId.length === 0) {
      return json({ error: "WORKER_CONFIGURATION_INCOMPLETE" }, 503);
    }

    const maxBodyBytes = configuredInteger(env.MAX_BODY_BYTES, 8 * 1024 * 1024);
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

    let replayStatus;
    try {
      replayStatus = await consumeDelivery(env, deliveryIdHeader, timestamp, maxAgeMs);
    } catch {
      return json({ error: "REPLAY_GUARD_UNAVAILABLE" }, 503);
    }
    if (replayStatus === 409) return json({ error: "REPLAY_DETECTED" }, 409);
    if (replayStatus !== 204) return json({ error: "REPLAY_GUARD_REJECTED" }, 503);

    try {
      const proposal = await runInference(env, redactTree(payload));
      return json({
        schema_version: 1,
        delivery_id: deliveryIdHeader,
        decision: proposal.decision,
        summary: proposal.summary,
        diagnosis: proposal.diagnosis,
        patch: proposal.patch,
        context_requests: proposal.context_requests,
        regression_test_plan: proposal.regression_test_plan,
      });
    } catch {
      // Do not return provider diagnostics, request bodies, or model content to callers.
      return json({ error: "INFERENCE_UNAVAILABLE_OR_INVALID" }, 503);
    }
  },
};
