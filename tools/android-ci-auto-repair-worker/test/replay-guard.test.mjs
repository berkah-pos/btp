import test from "node:test";
import assert from "node:assert/strict";
import { ReplayGuard } from "../src/replay-guard.mjs";

class FakeStorage {
  constructor() {
    this.values = new Map();
    this.alarm = null;
    this.queue = Promise.resolve();
  }
  async transaction(callback) {
    const operation = this.queue.then(() => callback(this));
    this.queue = operation.catch(() => undefined);
    return operation;
  }
  async get(key) { return this.values.get(key); }
  async put(key, value) { this.values.set(key, value); }
  async delete(key) { this.values.delete(key); }
  async list({ prefix }) {
    return new Map([...this.values.entries()].filter(([key]) => key.startsWith(prefix)));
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

test("serializes concurrent duplicate deliveries atomically", async () => {
  const { guard } = makeGuard();
  const delivery = "delivery-concurrent-012345";
  const expires = Date.now() + 60_000;
  const responses = await Promise.all([
    guard.fetch(request(delivery, expires)),
    guard.fetch(request(delivery, expires)),
    guard.fetch(request(delivery, expires)),
  ]);
  assert.equal(responses.filter((response) => response.status === 204).length, 1);
  assert.equal(responses.filter((response) => response.status === 409).length, 2);
});

test("expires old nonces and rejects malformed delivery IDs", async () => {
  const { guard, storage } = makeGuard();
  const delivery = "delivery-expired-012345678";
  await storage.put("delivery:" + delivery, Date.now() - 1);
  assert.equal((await guard.fetch(request(delivery, Date.now() + 60_000))).status, 204);
  assert.equal((await guard.fetch(request("bad id", Date.now() + 60_000))).status, 400);
});

test("alarm removes expired entries and schedules cleanup while entries remain", async () => {
  const { guard, storage } = makeGuard();
  await storage.put("delivery:expired-012345678", Date.now() - 1);
  await storage.put("delivery:live-01234567890", Date.now() + 60_000);
  await guard.alarm();
  assert.equal(storage.values.has("delivery:expired-012345678"), false);
  assert.equal(storage.alarm > Date.now(), true);
});
