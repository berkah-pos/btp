const DELIVERY_ID_PATTERN = /^[A-Za-z0-9._:-]{16,128}$/;
const SESSION_ID_PATTERN = /^[A-Za-z0-9._:-]{16,128}$/;
const MAX_SESSION_INFERENCE_CALLS = 2;

export class ReplayGuard {
  constructor(state) {
    this.storage = state.storage;
    if (typeof this.storage.transactionSync !== "function" ||
        typeof this.storage.kv?.get !== "function" ||
        typeof this.storage.kv?.put !== "function") {
      throw new Error("SQLite-backed Durable Object synchronous KV storage is required.");
    }
  }

  async fetch(request) {
    if (request.method !== "POST" || new URL(request.url).pathname !== "/consume") {
      return new Response("Not found", { status: 404 });
    }

    let body;
    try {
      body = await request.json();
    } catch {
      return new Response("Invalid request", { status: 400 });
    }

    const hasSessionId = body?.repair_session_id !== undefined;
    const hasSessionCount = body?.session_inference_call_count !== undefined;
    if (!DELIVERY_ID_PATTERN.test(body?.delivery_id ?? "") ||
        !Number.isSafeInteger(body?.expires_at) ||
        body.expires_at <= Date.now() ||
        hasSessionId !== hasSessionCount ||
        (hasSessionId && (
          !SESSION_ID_PATTERN.test(body.repair_session_id) ||
          !Number.isSafeInteger(body.session_inference_call_count) ||
          body.session_inference_call_count < 1
        ))) {
      return new Response("Invalid replay key", { status: 400 });
    }

    const key = "delivery:" + body.delivery_id;
    const sessionKey = hasSessionId ? "session:" + body.repair_session_id : null;
    // SQLite-backed DOs expose synchronous KV methods. Keep the read/decision/write
    // in one synchronous SQLite transaction so concurrent duplicate deliveries
    // cannot both win and the session budget cannot be reset by a new delivery ID.
    const outcome = this.storage.transactionSync(() => {
      const existingDelivery = this.storage.kv.get(key);
      if (Number.isSafeInteger(existingDelivery) && existingDelivery > Date.now()) {
        return "REPLAY_DETECTED";
      }

      if (sessionKey) {
        const session = this.storage.kv.get(sessionKey);
        const currentCount = Number.isSafeInteger(session?.call_count)
          ? session.call_count : 0;
        if (currentCount >= MAX_SESSION_INFERENCE_CALLS ||
            body.session_inference_call_count > MAX_SESSION_INFERENCE_CALLS) {
          return "SESSION_BUDGET_EXHAUSTED";
        }
        if (body.session_inference_call_count !== currentCount + 1) {
          return "SESSION_BUDGET_SEQUENCE_INVALID";
        }
        this.storage.kv.put(sessionKey, {
          call_count: body.session_inference_call_count,
        });
      }

      this.storage.kv.put(key, body.expires_at);
      return "ACCEPTED";
    });

    if (outcome === "REPLAY_DETECTED") {
      return new Response(JSON.stringify({
        error: "REPLAY_DETECTED",
        retryable: false,
      }), {
        status: 409,
        headers: { "content-type": "application/json; charset=utf-8" },
      });
    }
    if (outcome === "SESSION_BUDGET_EXHAUSTED") {
      return new Response(JSON.stringify({
        error: "SESSION_BUDGET_EXHAUSTED",
        retryable: false,
      }), {
        status: 429,
        headers: { "content-type": "application/json; charset=utf-8" },
      });
    }
    if (outcome === "SESSION_BUDGET_SEQUENCE_INVALID") {
      return new Response(JSON.stringify({
        error: "SESSION_BUDGET_SEQUENCE_INVALID",
        retryable: false,
      }), {
        status: 409,
        headers: { "content-type": "application/json; charset=utf-8" },
      });
    }
    if (await this.storage.getAlarm() === null) {
      await this.storage.setAlarm(Date.now() + 60_000);
    }
    return new Response(null, { status: 204 });
  }

  async alarm() {
    const now = Date.now();
    const entries = await this.storage.list({ prefix: "delivery:", limit: 1000 });
    let remaining = entries.size === 1000;
    for (const [key, expiresAt] of entries) {
      if (!Number.isSafeInteger(expiresAt) || expiresAt <= now) {
        await this.storage.delete(key);
      } else {
        remaining = true;
      }
    }
    if (remaining) await this.storage.setAlarm(now + 60_000);
  }
}
