const DELIVERY_ID_PATTERN = /^[A-Za-z0-9._:-]{16,128}$/;
const SESSION_ID_PATTERN = /^[A-Za-z0-9._:-]{16,128}$/;
const MAX_SESSION_INFERENCE_CALLS = 2;
const SESSION_BUDGET_RETENTION_MS = 90 * 24 * 60 * 60 * 1000;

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
          body.session_inference_call_count < 1 ||
          body.session_inference_call_count > MAX_SESSION_INFERENCE_CALLS
        ))) {
      return new Response("Invalid replay key", { status: 400 });
    }

    const key = "delivery:" + body.delivery_id;
    const sessionKey = hasSessionId ? "session:" + body.repair_session_id : null;
    // SQLite-backed DOs expose synchronous KV methods. Keep the read/decision/write
    // in one synchronous SQLite transaction so concurrent duplicate deliveries
    // cannot both win.
    const accepted = this.storage.transactionSync(() => {
      const existingDelivery = this.storage.kv.get(key);
      if (Number.isSafeInteger(existingDelivery) && existingDelivery > Date.now()) return false;

      if (sessionKey) {
        const session = this.storage.kv.get(sessionKey);
        const currentCount = Number.isSafeInteger(session?.call_count) &&
          session.expires_at > Date.now() ? session.call_count : 0;
        if (body.session_inference_call_count !== currentCount + 1) return false;
        this.storage.kv.put(sessionKey, {
          call_count: body.session_inference_call_count,
          expires_at: Date.now() + SESSION_BUDGET_RETENTION_MS,
        });
      }

      this.storage.kv.put(key, body.expires_at);
      return true;
    });

    if (!accepted) return new Response("Replay or session budget sequence rejected", { status: 409 });
    if (await this.storage.getAlarm() === null) {
      await this.storage.setAlarm(Date.now() + 60_000);
    }
    return new Response(null, { status: 204 });
  }

  async alarm() {
    const now = Date.now();
    let remaining = false;
    for (const prefix of ["delivery:", "session:"]) {
      const entries = await this.storage.list({ prefix, limit: 1000 });
      if (entries.size === 1000) remaining = true;
      for (const [key, entry] of entries) {
        const expiresAt = prefix === "delivery:" ? entry : entry?.expires_at;
        if (!Number.isSafeInteger(expiresAt) || expiresAt <= now) {
          await this.storage.delete(key);
        } else {
          remaining = true;
        }
      }
    }
    if (remaining) await this.storage.setAlarm(now + 60_000);
  }
}
