import test from "node:test";
import assert from "node:assert/strict";
import { ReplayGuard } from "../src/replay-guard.mjs";

class FakeStorage {
  constructor() {
    this.values = new Map();
    this.alarm = null;
    this.kv = {
      get: (key) => this.values.get(key),
      put: (key, value) => { this.values.set(key, value); },
    };
  }
  transactionSync(callback) {
    return callback();
  }
  async delete(key) { return this.values.delete(key); }
  async list({ prefix, limit = 1000 }) {
    return new Map(
      [...this.values.entries()]
        .filter(([key]) => key.startsWith(prefix))
        .slice(0, limit),
    );
  }
  async getAlarm() { return this.alarm; }
  async setAlarm(value) { this.alarm = value; }
}

function makeGuard() {
  const storage = new FakeStorage();
  return { guard: new ReplayGuard({ storage }), storage };
}

function request(deliveryId, expiresAt) {
  return new Request("https://replay-guard/consume", {
    method: "POST",
    body: JSON.stringify({ delivery_id: deliveryId, expires_at: expiresAt }),
  });
}

test("accepts a delivery once and rejects its replay", async () => {
  const { guard } = makeGuard();
  const delivery = "delivery-0123456789abcdef";
  const expires = Date.now() + 60_000;
  assert.equal((await guard.fetch(request(delivery, expires))).status, 204);
  assert.equal((await guard.fetch(request(delivery, expires))).status, 409);
});

test("uses one synchronous SQLite transaction for duplicate delivery decisions", async () => {
  const { guard, storage } = makeGuard();
  const delivery = "delivery-concurrent-012345";
  const expires = Date.now() + 60_000;
  const responses = await Promise.all([
    guard.fetch(request(delivery, expires)),
    guard.fetch(request(delivery, expires)),
    guard.fetch(request(delivery, expires)),
  ]);
  assert.equal(responses.filter((response) => response.status === 204).length, 1);
  assert.equal(responses.filter((response) => response.status === 409).length, 2);
  assert.equal(storage.values.get("delivery:" + delivery), expires);
});

test("expires old nonces and rejects malformed delivery IDs", async () => {
  const { guard, storage } = makeGuard();
  const delivery = "delivery-expired-012345678";
  storage.kv.put("delivery:" + delivery, Date.now() - 1);
  assert.equal((await guard.fetch(request(delivery, Date.now() + 60_000))).status, 204);
  assert.equal((await guard.fetch(request("bad id", Date.now() + 60_000))).status, 400);
});

test("alarm removes expired entries and schedules cleanup while entries remain", async () => {
  const { guard, storage } = makeGuard();
  storage.kv.put("delivery:expired-012345678", Date.now() - 1);
  storage.kv.put("delivery:live-01234567890", Date.now() + 60_000);
  await guard.alarm();
  assert.equal(storage.values.has("delivery:expired-012345678"), false);
  assert.equal(storage.alarm > Date.now(), true);
});

test("refuses a non-SQLite storage binding", () => {
  assert.throws(() => new ReplayGuard({ storage: {} }), /synchronous KV storage is required/);
});
