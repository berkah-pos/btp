import test from "node:test";
import assert from "node:assert/strict";
import { readFileSync } from "node:fs";
import { DatabaseSync } from "node:sqlite";
import { handleRequest } from "../../src/index.mjs";
import { sha256Hex } from "../../src/security.mjs";
import { MockBriApi, SIMULATED_QR_CONTENT } from "./mock-bri.mjs";

const MIGRATION_SQL = readFileSync(
  new URL("../../migrations/0001_initial.sql", import.meta.url),
  "utf8"
);
const POS_TOKEN = "SIMULATION_POS_TERMINAL_TOKEN_0123456789";
let fixtureSequence = 0;
let keyPairPromise;

function keyPair() {
  keyPairPromise ??= crypto.subtle.generateKey(
    {
      name: "RSASSA-PKCS1-v1_5",
      modulusLength: 2048,
      publicExponent: new Uint8Array([1, 0, 1]),
      hash: "SHA-256"
    },
    true,
    ["sign", "verify"]
  );
  return keyPairPromise;
}

function createD1Adapter(sqlite) {
  return {
    prepare(sql) {
      const statement = sqlite.prepare(sql);
      return {
        bind(...values) {
          return {
            async first() {
              return statement.get(...values) ?? null;
            },
            async all() {
              return { results: statement.all(...values) };
            },
            async run() {
              const result = statement.run(...values);
              return { meta: { changes: Number(result.changes ?? 0) } };
            }
          };
        }
      };
    }
  };
}

async function createFixture() {
  const id = ++fixtureSequence;
  const database = new DatabaseSync(":memory:");
  database.exec(MIGRATION_SQL);

  const timestamp = new Date().toISOString();
  database.prepare(
    "INSERT INTO merchants (id, legal_name, display_name, status, created_at, updated_at) " +
    "VALUES (?, ?, ?, 'ACTIVE', ?, ?)"
  ).run("merchant-sim-" + id, "Simulation Merchant", "Simulation Merchant", timestamp, timestamp);

  database.prepare(
    "INSERT INTO merchant_terminals " +
    "(id, merchant_id, bri_merchant_id, bri_terminal_id, status, created_at, updated_at) " +
    "VALUES (?, ?, ?, ?, 'ACTIVE', ?, ?)"
  ).run("terminal-sim-" + id, "merchant-sim-" + id, "MOCK-MERCHANT-001", "MOCK-TERM-0001", timestamp, timestamp);

  database.prepare(
    "INSERT INTO pos_api_credentials " +
    "(id, terminal_record_id, token_hash, status, created_at) VALUES (?, ?, ?, 'ACTIVE', ?)"
  ).run("credential-sim-" + id, "terminal-sim-" + id, await sha256Hex(POS_TOKEN), timestamp);

  const pair = await keyPair();
  const clientKey = "mock-bri-client-" + id;
  const privateDer = await crypto.subtle.exportKey("pkcs8", pair.privateKey);
  const privateBase64 = btoa(String.fromCharCode(...new Uint8Array(privateDer)));
  const privatePem = "-----BEGIN PRIVATE KEY-----\\n" +
    privateBase64.match(/.{1,64}/g).join("\\n") +
    "\\n-----END PRIVATE KEY-----";

  const simulator = new MockBriApi({
    clientKey,
    clientSecret: "mock-only-bri-client-secret-" + id,
    publicKey: pair.publicKey,
    serviceCode: "17"
  });

  const env = {
    DB: createD1Adapter(database),
    BRI_ENVIRONMENT: "sandbox",
    BRI_PRODUCTION_ENABLED: "false",
    BRI_CLIENT_KEY: clientKey,
    BRI_CLIENT_SECRET: "mock-only-bri-client-secret-" + id,
    BRI_PRIVATE_KEY_PEM: privatePem,
    BRI_PARTNER_ID: "P".repeat(36),
    BRI_CHANNEL_ID: "12345",
    BRI_QRIS_SERVICE_CODE: "17",
    BRI_HMAC_SIGNATURE_ENCODING: "hex",
    BRI_EXTERNAL_ID_HEADER_NAME: "X-EXTRENAL-ID"
  };

  const originalFetch = globalThis.fetch;
  globalThis.fetch = simulator.fetch.bind(simulator);

  return {
    database,
    env,
    simulator,
    async close() {
      globalThis.fetch = originalFetch;
      database.close();
    },
    row(paymentId) {
      return database.prepare("SELECT * FROM qris_payments WHERE id = ?").get(paymentId) ?? null;
    },
    async events(paymentId) {
      return database.prepare(
        "SELECT event_type FROM qris_payment_events WHERE payment_id = ? ORDER BY created_at, rowid"
      ).all(paymentId).map(row => row.event_type);
    },
    resetInquiryLock(paymentId) {
      database.prepare("UPDATE qris_payments SET last_inquiry_at = NULL WHERE id = ?").run(paymentId);
    },
    async createPayment({ saleReference = "SIM-SALE-001", key = "SIM-IDEMPOTENCY-001", amountIdr = 125000 } = {}) {
      const response = await handleRequest(
        new Request("https://qris-staging.example/v1/payments", {
          method: "POST",
          headers: {
            Authorization: "Bearer " + POS_TOKEN,
            "Content-Type": "application/json",
            "Idempotency-Key": key
          },
          body: JSON.stringify({ saleReference, amountIdr })
        }),
        env
      );
      return { status: response.status, body: await response.json() };
    },
    async getPayment(paymentId) {
      const response = await handleRequest(
        new Request("https://qris-staging.example/v1/payments/" + paymentId, {
          method: "GET",
          headers: { Authorization: "Bearer " + POS_TOKEN }
        }),
        env
      );
      return { status: response.status, body: await response.json() };
    }
  };
}

async function withFixture(t, callback) {
  const fixture = await createFixture();
  t.after(() => fixture.close());
  return callback(fixture);
}

test("simulator verifies RSA token signing and HMAC Generate QR/Inquiry signing", async t => {
  await withFixture(t, async fixture => {
    const created = await fixture.createPayment();
    assert.equal(created.status, 201);
    assert.equal(created.body.payment.status, "PENDING");
    assert.equal(created.body.payment.qrContent, SIMULATED_QR_CONTENT);
    assert.equal(created.body.payment.qrContent.startsWith("000201"), false);
    assert.equal(fixture.simulator.calls.token, 1);
    assert.equal(fixture.simulator.calls.generate, 1);
    assert.equal(fixture.simulator.signatureChecks.length, 2);
    assert.ok(fixture.simulator.signatureChecks.every(check => check.valid));
  });
});

test("repeated Idempotency-Key returns the same payment and never generates a second QR", async t => {
  await withFixture(t, async fixture => {
    const first = await fixture.createPayment();
    const second = await fixture.createPayment();
    assert.equal(first.status, 201);
    assert.equal(second.status, 200);
    assert.equal(second.body.idempotentReplay, true);
    assert.equal(second.body.payment.paymentId, first.body.payment.paymentId);
    assert.equal(fixture.simulator.calls.generate, 1);
  });
});

test("Inquiry confirms PAID only after a matching BRI response", async t => {
  await withFixture(t, async fixture => {
    const created = await fixture.createPayment();
    const paymentId = created.body.payment.paymentId;
    const row = fixture.row(paymentId);
    fixture.simulator.setPaymentStatus(row.bri_reference_no, "00");

    const result = await fixture.getPayment(paymentId);
    assert.equal(result.status, 200);
    assert.equal(result.body.payment.status, "PAID");
    assert.ok(result.body.payment.paidAt);
    assert.equal(fixture.simulator.calls.inquiry, 1);
    assert.ok(fixture.simulator.signatureChecks.every(check => check.valid));
  });
});

test("BRI Initiated, Paying and Pending statuses never become PAID", async t => {
  await withFixture(t, async fixture => {
    const created = await fixture.createPayment();
    const paymentId = created.body.payment.paymentId;
    const row = fixture.row(paymentId);

    for (const status of ["01", "02", "03"]) {
      fixture.simulator.setPaymentStatus(row.bri_reference_no, status);
      fixture.resetInquiryLock(paymentId);
      const result = await fixture.getPayment(paymentId);
      assert.equal(result.body.payment.status, "PENDING", "BRI status " + status);
    }
    assert.equal(fixture.row(paymentId).status, "PENDING");
  });
});

test("BRI status 07 Not found stays pending and creates a reconciliation event", async t => {
  await withFixture(t, async fixture => {
    const created = await fixture.createPayment();
    const paymentId = created.body.payment.paymentId;
    const row = fixture.row(paymentId);
    fixture.simulator.setPaymentStatus(row.bri_reference_no, "07");

    const result = await fixture.getPayment(paymentId);
    assert.equal(result.body.payment.status, "PENDING");
    assert.ok((await fixture.events(paymentId)).includes("INQUIRY_TRANSACTION_NOT_FOUND"));
  });
});

test("amount or currency mismatch never confirms payment", async t => {
  await withFixture(t, async fixture => {
    const created = await fixture.createPayment();
    const paymentId = created.body.payment.paymentId;
    fixture.simulator.setAmountMismatch(true);

    const result = await fixture.getPayment(paymentId);
    assert.equal(result.body.payment.status, "PENDING");
    assert.ok((await fixture.events(paymentId)).includes("INQUIRY_AMOUNT_OR_CURRENCY_MISMATCH"));
  });
});

test("Cancelled and Failed Inquiry statuses map to terminal states", async t => {
  for (const [status, expected] of [["05", "CANCELLED"], ["06", "FAILED"]]) {
    await withFixture(t, async fixture => {
      const created = await fixture.createPayment({
        saleReference: "SIM-SALE-" + status,
        key: "SIM-IDEMPOTENCY-" + status
      });
      const paymentId = created.body.payment.paymentId;
      const row = fixture.row(paymentId);
      fixture.simulator.setPaymentStatus(row.bri_reference_no, status);

      const result = await fixture.getPayment(paymentId);
      assert.equal(result.body.payment.status, expected);
    });
  }
});

test("Refunded status is accepted only after PAID and follows the PAID to REFUNDED transition", async t => {
  await withFixture(t, async fixture => {
    const created = await fixture.createPayment();
    const paymentId = created.body.payment.paymentId;
    const row = fixture.row(paymentId);
    fixture.simulator.setPaymentStatus(row.bri_reference_no, "00");
    assert.equal((await fixture.getPayment(paymentId)).body.payment.status, "PAID");

    fixture.simulator.setPaymentStatus(row.bri_reference_no, "04");
    fixture.resetInquiryLock(paymentId);
    const refunded = await fixture.getPayment(paymentId);
    assert.equal(refunded.body.payment.status, "REFUNDED");
  });
});

test("Generate QR timeout after bank-side creation remains pending and idempotent retry does not create another QR", async t => {
  await withFixture(t, async fixture => {
    fixture.simulator.setNextGenerateMode("timeout-after-create");
    const first = await fixture.createPayment();
    assert.equal(first.status, 202);
    assert.equal(first.body.payment.status, "PENDING");
    assert.equal(first.body.payment.qrContent, null);
    assert.equal(first.body.reconciliationRequired, true);
    assert.equal(fixture.simulator.calls.generate, 1);
    assert.equal(fixture.row(first.body.payment.paymentId).bri_reference_no, null);

    const retry = await fixture.createPayment();
    assert.equal(retry.status, 202);
    assert.equal(retry.body.idempotentReplay, true);
    assert.equal(retry.body.reconciliationRequired, true);
    assert.equal(fixture.simulator.calls.generate, 1);
  });
});

test("unrecognized Generate QR response withholds QR content and requires reconciliation", async t => {
  await withFixture(t, async fixture => {
    fixture.simulator.setNextGenerateMode("unrecognized-response");
    const result = await fixture.createPayment();
    assert.equal(result.status, 202);
    assert.equal(result.body.payment.status, "PENDING");
    assert.equal(result.body.payment.qrContent, null);
    assert.equal(result.body.reconciliationRequired, true);
    assert.ok(fixture.row(result.body.payment.paymentId).bri_reference_no);
  });
});

test("malformed Generate QR payload is never returned to cashier", async t => {
  await withFixture(t, async fixture => {
    fixture.simulator.setNextGenerateMode("invalid-qr");
    const result = await fixture.createPayment();
    assert.equal(result.status, 202);
    assert.equal(result.body.payment.qrContent, null);
    assert.equal(result.body.reconciliationRequired, true);
  });
});

test("Inquiry server error leaves payment pending and records unavailable event", async t => {
  await withFixture(t, async fixture => {
    const created = await fixture.createPayment();
    const paymentId = created.body.payment.paymentId;
    fixture.simulator.setNextInquiryMode("server-error");

    const result = await fixture.getPayment(paymentId);
    assert.equal(result.body.payment.status, "PENDING");
    assert.ok((await fixture.events(paymentId)).includes("PAYMENT_INQUIRY_UNAVAILABLE"));
  });
});

test("simulator rejects all non-BRI sandbox hosts and is not wired as a public endpoint", async t => {
  await withFixture(t, async fixture => {
    await assert.rejects(
      fixture.simulator.fetch("https://partner.api.bri.co.id/v1.0/qr-dynamic-mpm/qr-mpm-query", {
        method: "POST",
        headers: { "Content-Type": "application/json" },
        body: "{}"
      }),
      /blocked a non-sandbox network request/
    );
    const response = await handleRequest(
      new Request("https://qris-staging.example/simulator"),
      fixture.env
    );
    assert.equal(response.status, 404);
  });
});
