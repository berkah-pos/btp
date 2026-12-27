import { RunCoordinator } from "./coordinator.mjs";
import {
  REPOSITORY,
  isEligibleRun,
  verifyWebhookSignature
} from "./lib.mjs";

export { RunCoordinator };

const REPOSITORY_ID = 1474087252;
const MAX_WEBHOOK_BYTES = 64 * 1024;

function jsonResponse(value, status = 200) {
  return new Response(JSON.stringify(value), {
    status,
    headers: {
      "content-type": "application/json; charset=utf-8",
      "cache-control": "no-store, max-age=0",
      "x-content-type-options": "nosniff",
      "referrer-policy": "no-referrer"
    }
  });
}

async function cancelBody(request) {
  if (!request.body) return;
  try {
    await request.body.cancel();
  } catch {
    // Keep the intended rejection even if the sender has already closed.
  }
}

async function readBoundedBody(request, maximumBytes) {
  const declared = request.headers.get("content-length");
  if (declared !== null) {
    if (!/^\d+$/.test(declared)) throw new Error("INVALID_CONTENT_LENGTH");
    const length = Number(declared);
    if (!Number.isSafeInteger(length)) throw new Error("INVALID_CONTENT_LENGTH");
    if (length > maximumBytes) {
      await cancelBody(request);
      throw new Error("WEBHOOK_BODY_TOO_LARGE");
    }
  }

  if (!request.body) return new ArrayBuffer(0);
  const reader = request.body.getReader();
  const chunks = [];
  let total = 0;
  try {
    while (true) {
      const part = await reader.read();
      if (part.done) break;
      total += part.value.byteLength;
      if (total > maximumBytes) {
        try {
          await reader.cancel();
        } catch {
          // Preserve the size rejection if cancellation races with sender close.
        }
        throw new Error("WEBHOOK_BODY_TOO_LARGE");
      }
      chunks.push(part.value);
    }
  } finally {
    try {
      reader.releaseLock();
    } catch {
      // The stream may already be released after cancellation.
    }
  }

  const bytes = new Uint8Array(total);
  let offset = 0;
  for (const chunk of chunks) {
    bytes.set(chunk, offset);
    offset += chunk.byteLength;
  }
  return bytes.buffer;
}

function missingConfig(env) {
  const missing = [];
  if (typeof env.GITHUB_WEBHOOK_SECRET !== "string" || env.GITHUB_WEBHOOK_SECRET.length < 32) {
    missing.push("GITHUB_WEBHOOK_SECRET");
  }
  if (!/^[0-9]{1,20}$/.test(String(env.GITHUB_APP_ID || ""))) {
    missing.push("GITHUB_APP_ID");
  }
  if (typeof env.GITHUB_APP_PRIVATE_KEY !== "string" || !env.GITHUB_APP_PRIVATE_KEY.includes("BEGIN PRIVATE KEY")) {
    missing.push("GITHUB_APP_PRIVATE_KEY");
  }
  if (!env.COORDINATOR) missing.push("COORDINATOR binding");
  if (!env.AI || typeof env.AI.run !== "function") missing.push("AI binding");
  return missing;
}

async function handleWebhook(request, env) {
  if (env.REPAIR_ENABLED !== "true") {
    return jsonResponse({ ok: false, status: "disabled" }, 503);
  }

  const missing = missingConfig(env);
  if (missing.length > 0) {
    return jsonResponse({ ok: false, error: "WORKER_NOT_CONFIGURED", missing }, 503);
  }

  const event = request.headers.get("x-github-event");
  const signature = request.headers.get("x-hub-signature-256");
  const deliveryId = request.headers.get("x-github-delivery");
  if (event !== "workflow_run" || !/^[0-9a-f-]{36}$/i.test(deliveryId || "")) {
    return jsonResponse({ ok: false, error: "UNSUPPORTED_EVENT" }, 400);
  }

  let rawBody;
  try {
    rawBody = await readBoundedBody(request, MAX_WEBHOOK_BYTES);
  } catch (error) {
    const reason = error instanceof Error ? error.message : "INVALID_BODY";
    return jsonResponse(
      { ok: false, error: reason === "INVALID_CONTENT_LENGTH" ? reason : "PAYLOAD_TOO_LARGE" },
      reason === "INVALID_CONTENT_LENGTH" ? 400 : 413
    );
  }

  const signatureOk = await verifyWebhookSignature(
    rawBody,
    signature,
    env.GITHUB_WEBHOOK_SECRET
  );
  if (!signatureOk) return jsonResponse({ ok: false, error: "INVALID_SIGNATURE" }, 401);

  let payload;
  try {
    const text = new TextDecoder("utf-8", { fatal: true }).decode(rawBody);
    payload = JSON.parse(text);
  } catch {
    return jsonResponse({ ok: false, error: "INVALID_JSON_OR_UTF8" }, 400);
  }

  if (!payload || typeof payload !== "object" || Array.isArray(payload)) {
    return jsonResponse({ ok: false, error: "INVALID_PAYLOAD" }, 400);
  }

  if (
    payload.action !== "completed" ||
    payload.repository?.full_name !== REPOSITORY ||
    payload.repository?.id !== REPOSITORY_ID ||
    !Number.isSafeInteger(payload.installation?.id) ||
    !isEligibleRun(payload.workflow_run)
  ) {
    return jsonResponse({ ok: true, accepted: false, reason: "NOT_ELIGIBLE" }, 202);
  }

  const coordinator = env.COORDINATOR.get(env.COORDINATOR.idFromName(REPOSITORY));
  const response = await coordinator.fetch("https://coordinator/enqueue", {
    method: "POST",
    headers: { "content-type": "application/json" },
    body: JSON.stringify({
      runId: payload.workflow_run.id,
      runAttempt: payload.workflow_run.run_attempt,
      installationId: payload.installation.id
    })
  });

  if (!response.ok) {
    return jsonResponse({ ok: false, error: "REPAIR_QUEUE_UNAVAILABLE" }, 503);
  }
  const result = await response.json();
  return jsonResponse({
    ok: true,
    accepted: Boolean(result.accepted),
    reason: result.reason || null,
    run_key: result.run_key || null
  }, 202);
}

export default {
  async fetch(request, env) {
    const url = new URL(request.url);
    if (request.method === "GET" && url.pathname === "/health") {
      return jsonResponse({
        ok: true,
        service: "berkah-pos-android-pr-repair-staging",
        mode: env.REPAIR_ENABLED === "true" ? "automatic-pr-repair" : "disabled",
        writes: {
          pullRequestBranches: env.REPAIR_ENABLED === "true",
          mainBranch: false,
          merges: false,
          sensitivePaths: false
        },
        repository: REPOSITORY
      });
    }
    if (request.method === "POST" && url.pathname === "/webhooks/github") {
      return handleWebhook(request, env);
    }
    return jsonResponse({ ok: false, error: "NOT_FOUND" }, 404);
  }
};
