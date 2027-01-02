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

function request(deliveryId, expiresAt, sessionBudget = null) {
  return new Request("https://replay-guard/consume", {
    method: "POST",
    body: JSON.stringify({
      delivery_id: deliveryId,
      expires_at: expiresAt,
      ...(sessionBudget ? {
        repair_session_id: sessionBudget.sessionId,
        session_inference_call_count: sessionBudget.callCount,
      } : {}),
    }),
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

test("durably accepts exactly two sequential inference requests per repair session", async () => {
  const { guard, storage } = makeGuard();
  const sessionId = "btp-247-abcdef123456-9000123456";
  const expires = Date.now() + 60_000;

  assert.equal((await guard.fetch(request(
    "delivery-session-000000001",
    expires,
    { sessionId, callCount: 1 },
  ))).status, 204);
  assert.equal((await guard.fetch(request(
    "delivery-session-000000002",
    expires,
    { sessionId, callCount: 2 },
  ))).status, 204);

  // A fresh delivery ID cannot reset or replay the session counter.
  assert.equal((await guard.fetch(request(
    "delivery-session-000000003",
    expires,
    { sessionId, callCount: 1 },
  ))).status, 409);
  assert.equal((await guard.fetch(request(
    "delivery-session-000000004",
    expires,
    { sessionId, callCount: 2 },
  ))).status, 409);

  const sessionState = storage.values.get("session:" + sessionId);
  assert.equal(sessionState.call_count, 2);
  assert.ok(sessionState.expires_at > Date.now() + 89 * 24 * 60 * 60 * 1000);
});

test("serializes concurrent distinct deliveries against the same session counter", async () => {
  const { guard, storage } = makeGuard();
  const sessionId = "btp-247-concurrent-123456789012";
  const expires = Date.now() + 60_000;
  const results = await Promise.all([
    guard.fetch(request("delivery-session-race-0001", expires, { sessionId, callCount: 1 })),
    guard.fetch(request("delivery-session-race-0002", expires, { sessionId, callCount: 1 })),
    guard.fetch(request("delivery-session-race-0003", expires, { sessionId, callCount: 1 })),
  ]);
  assert.equal(results.filter((response) => response.status === 204).length, 1);
  assert.equal(results.filter((response) => response.status === 409).length, 2);
  assert.equal(storage.values.get("session:" + sessionId).call_count, 1);
});

test("rejects incomplete or out-of-range session budget metadata", async () => {
  const { guard } = makeGuard();
  const expires = Date.now() + 60_000;
  assert.equal((await guard.fetch(request(
    "delivery-session-invalid-001",
    expires,
    { sessionId: "btp-247-abcdef123456-9000123456", callCount: 0 },
  ))).status, 400);
  assert.equal((await guard.fetch(request(
    "delivery-session-invalid-002",
    expires,
    { sessionId: "btp-247-abcdef123456-9000123456", callCount: 3 },
  ))).status, 400);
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
  storage.kv.put("session:expired-session-012345678", {
    call_count: 1,
    expires_at: Date.now() - 1,
  });
  await guard.alarm();
  assert.equal(storage.values.has("delivery:expired-012345678"), false);
  assert.equal(storage.values.has("session:expired-session-012345678"), false);
  assert.equal(storage.alarm > Date.now(), true);
});

test("refuses a non-SQLite storage binding", () => {
  assert.throws(() => new ReplayGuard({ storage: {} }), /synchronous KV storage is required/);
});
