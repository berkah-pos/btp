const DELIVERY_ID_PATTERN = /^[A-Za-z0-9._:-]{16,128}$/;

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

    if (!DELIVERY_ID_PATTERN.test(body?.delivery_id ?? "") ||
        !Number.isSafeInteger(body?.expires_at) ||
        body.expires_at <= Date.now()) {
      return new Response("Invalid replay key", { status: 400 });
    }

    const key = "delivery:" + body.delivery_id;
    // SQLite-backed DOs expose synchronous KV methods. Keep the read/decision/write
    // in one synchronous SQLite transaction so concurrent duplicate deliveries
    // cannot both win.
    const accepted = this.storage.transactionSync(() => {
      const existing = this.storage.kv.get(key);
      if (Number.isSafeInteger(existing) && existing > Date.now()) return false;
      this.storage.kv.put(key, body.expires_at);
      return true;
    });

    if (!accepted) return new Response("Replay detected", { status: 409 });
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
