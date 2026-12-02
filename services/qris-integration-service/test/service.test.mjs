import test from "node:test";
import assert from "node:assert/strict";
import {
  handleRequest,
  mapBriTransactionStatus,
  parseBriIdrAmount,
  parseIdrAmount
} from "../src/index.mjs";
import { briApiConfiguration, briBaseUrl } from "../src/bri-client.mjs";
import { sha256Hex, rsaSha256Sign } from "../src/security.mjs";


test("SHA-256 body hash matches the standard digest for minified JSON", async () => {
  assert.equal(
    await sha256Hex('{"hello":"world"}'),
    "93a23971a914e5eacbf0a8d25154cda309c3c1c72fbb9914d47c60f3cb681588"
  );
});

test("RSA-SHA256 signing helper produces a verifiable PKCS#1 v1.5 signature", async () => {
  const pair = await crypto.subtle.generateKey(
    {
      name: "RSASSA-PKCS1-v1_5",
      modulusLength: 2048,
      publicExponent: new Uint8Array([1, 0, 1]),
      hash: "SHA-256"
    },
    true,
    ["sign", "verify"]
  );
  const privateDer = await crypto.subtle.exportKey("pkcs8", pair.privateKey);
  const privateBase64 = btoa(String.fromCharCode(...new Uint8Array(privateDer)));
  const privatePem =
    "-----BEGIN PRIVATE KEY-----\\n" +
    privateBase64.match(/.{1,64}/g).join("\\n") +
    "\\n-----END PRIVATE KEY-----";
  const message = "test-client-id|2026-12-02T00:00:00.000Z";
  const signature = await rsaSha256Sign(privatePem, message);
  const valid = await crypto.subtle.verify(
    "RSASSA-PKCS1-v1_5",
    pair.publicKey,
    Uint8Array.from(atob(signature), char => char.charCodeAt(0)),
    new TextEncoder().encode(message)
  );
  assert.equal(valid, true);
});

test("IDR request amount only accepts positive safe integer rupiah", () => {
  assert.equal(parseIdrAmount(15000), 15000);
  assert.equal(parseIdrAmount(0), null);
  assert.equal(parseIdrAmount(-1), null);
  assert.equal(parseIdrAmount(15000.5), null);
  assert.equal(parseIdrAmount("15000"), null);
  assert.equal(parseIdrAmount(Number.MAX_SAFE_INTEGER + 1), null);
});

test("BRI decimal amount parser rejects fractional rupiah", () => {
  assert.equal(parseBriIdrAmount("15000.00"), 15000);
  assert.equal(parseBriIdrAmount("15000"), 15000);
  assert.equal(parseBriIdrAmount("15000.01"), null);
  assert.equal(parseBriIdrAmount("1,500.00"), null);
  assert.equal(parseBriIdrAmount("-100.00"), null);
});

test("BRI status codes map according to the published QRIS inquiry table", () => {
  assert.equal(mapBriTransactionStatus("00"), "PAID");
  assert.equal(mapBriTransactionStatus("04"), "REFUNDED");
  assert.equal(mapBriTransactionStatus("05"), "CANCELLED");
  assert.equal(mapBriTransactionStatus("06"), "FAILED");
  assert.equal(mapBriTransactionStatus("01"), "PENDING");
  assert.equal(mapBriTransactionStatus("02"), "PENDING");
  assert.equal(mapBriTransactionStatus("03"), "PENDING");
  assert.equal(mapBriTransactionStatus("07"), "PENDING");
  assert.equal(mapBriTransactionStatus("unknown"), "PENDING");
});

test("BRI environment host cannot be supplied dynamically", () => {
  assert.equal(briBaseUrl("sandbox"), "https://sandbox.partner.api.bri.co.id");
  assert.equal(briBaseUrl("production"), "https://partner.api.bri.co.id");
  assert.throws(() => briBaseUrl("https://attacker.invalid"));
});

test("BRI configuration enforces documented field lengths", () => {
  const env = {
    BRI_ENVIRONMENT: "sandbox",
    BRI_CLIENT_KEY: "client",
    BRI_CLIENT_SECRET: "secret",
    BRI_PRIVATE_KEY_PEM: "not-used-in-this-test",
    BRI_PARTNER_ID: "p".repeat(36),
    BRI_CHANNEL_ID: "12345",
    BRI_QRIS_SERVICE_CODE: "17",
    BRI_HMAC_SIGNATURE_ENCODING: "hex",
    BRI_EXTERNAL_ID_HEADER_NAME: "X-EXTRENAL-ID"
  };
  assert.equal(briApiConfiguration(env).ready, true);
  env.BRI_CHANNEL_ID = "123";
  assert.equal(briApiConfiguration(env).ready, false);
});

test("production API stays disabled without explicit production switch", () => {
  const env = {
    BRI_ENVIRONMENT: "production",
    BRI_CLIENT_KEY: "client",
    BRI_CLIENT_SECRET: "secret",
    BRI_PRIVATE_KEY_PEM: "not-used-in-this-test",
    BRI_PARTNER_ID: "p".repeat(36),
    BRI_CHANNEL_ID: "12345",
    BRI_QRIS_SERVICE_CODE: "17",
    BRI_HMAC_SIGNATURE_ENCODING: "hex",
    BRI_EXTERNAL_ID_HEADER_NAME: "X-EXTRENAL-ID",
    BRI_PRODUCTION_ENABLED: "false"
  };
  assert.equal(briApiConfiguration(env).ready, false);
  env.BRI_PRODUCTION_ENABLED = "true";
  assert.equal(briApiConfiguration(env).ready, true);
});

const REQUIRED_HEALTH_TABLES = [
  "merchants",
  "merchant_terminals",
  "pos_api_credentials",
  "qris_payments",
  "qris_payment_events"
];

function fakeD1(tableNames) {
  return {
    prepare(sql) {
      assert.match(sql, /sqlite_master/);
      return {
        bind(...names) {
          assert.deepEqual(names, REQUIRED_HEALTH_TABLES);
          return {
            async all() {
              return { results: tableNames.map(name => ({ name })) };
            }
          };
        }
      };
    }
  };
}

test("health route fails readiness when D1 is not configured", async () => {
  const response = await handleRequest(new Request("https://qris.example/health"), {});
  assert.equal(response.status, 503);
  const body = await response.json();
  assert.equal(body.service, "berkah-pos-qris-integration");
  assert.equal(body.state, "DISABLED");
  assert.equal(body.databaseConfigured, false);
  assert.equal(body.databaseAvailable, false);
  assert.equal(body.databaseSchemaReady, false);
  assert.equal(body.briApiConfigured, false);
  assert.equal(body.briCallbackVerifierConfigured, false);
  assert.equal(body.productionTransactionsEnabled, false);
});

test("health route reports D1 reachable but not ready when migration tables are missing", async () => {
  const response = await handleRequest(
    new Request("https://qris.example/health"),
    { DB: fakeD1(["merchants", "qris_payments"]) }
  );
  assert.equal(response.status, 503);
  const body = await response.json();
  assert.equal(body.databaseConfigured, true);
  assert.equal(body.databaseAvailable, true);
  assert.equal(body.databaseSchemaReady, false);
  assert.equal(body.productionTransactionsEnabled, false);
});

test("health route is ready only when all D1 schema tables exist and BRI remains disabled", async () => {
  const response = await handleRequest(
    new Request("https://qris.example/health"),
    { DB: fakeD1(REQUIRED_HEALTH_TABLES) }
  );
  assert.equal(response.status, 200);
  const body = await response.json();
  assert.equal(body.state, "DISABLED");
  assert.equal(body.databaseConfigured, true);
  assert.equal(body.databaseAvailable, true);
  assert.equal(body.databaseSchemaReady, true);
  assert.equal(body.briApiConfigured, false);
  assert.equal(body.briCallbackVerifierConfigured, false);
  assert.equal(body.productionTransactionsEnabled, false);
});

test("payment creation fails closed when D1 is not bound", async () => {
  const response = await handleRequest(
    new Request("https://qris.example/v1/payments", {
      method: "POST",
      headers: { "Content-Type": "application/json" },
      body: JSON.stringify({ saleReference: "SALE-001", amountIdr: 15000 })
    }),
    {}
  );
  assert.equal(response.status, 503);
  assert.equal((await response.json()).error.code, "DATABASE_NOT_CONFIGURED");
});

test("callback route always fails closed until BRI callback onboarding is implemented", async () => {
  const response = await handleRequest(
    new Request("https://qris.example/webhooks/bri/qris-mpm", {
      method: "POST",
      headers: { "Content-Type": "application/json" },
      body: "{}"
    }),
    { DB: {}, BRI_CALLBACK_BEARER_TOKEN: "not-a-valid-guessed-contract" }
  );
  assert.equal(response.status, 503);
  assert.equal((await response.json()).error.code, "BRI_CALLBACK_ONBOARDING_REQUIRED");
});
