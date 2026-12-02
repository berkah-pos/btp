import test from "node:test";
import assert from "node:assert/strict";
import {
  handleRequest,
  mapBriTransactionStatus,
  parseBriIdrAmount,
  parseIdrAmount
} from "../src/index.mjs";
import { briApiConfiguration } from "../src/bri-client.mjs";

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

test("BRI status codes map conservatively", () => {
  assert.equal(mapBriTransactionStatus("00"), "PAID");
  assert.equal(mapBriTransactionStatus("04"), "REFUNDED");
  assert.equal(mapBriTransactionStatus("05"), "CANCELLED");
  assert.equal(mapBriTransactionStatus("06"), "FAILED");
  assert.equal(mapBriTransactionStatus("03"), "PENDING");
  assert.equal(mapBriTransactionStatus("07"), "PENDING");
  assert.equal(mapBriTransactionStatus("unknown"), "PENDING");
});

test("production API stays disabled without explicit production switch", () => {
  const env = {
    BRI_ENVIRONMENT: "production",
    BRI_CLIENT_KEY: "key",
    BRI_CLIENT_SECRET: "secret",
    BRI_PRIVATE_KEY_PEM: "private-key",
    BRI_PARTNER_ID: "partner",
    BRI_CHANNEL_ID: "00009",
    BRI_QRIS_SERVICE_CODE: "17",
    BRI_HMAC_SIGNATURE_ENCODING: "hex",
    BRI_EXTERNAL_ID_HEADER_NAME: "X-EXTERNAL-ID",
    BRI_PRODUCTION_ENABLED: "false"
  };
  assert.equal(briApiConfiguration(env).ready, false);
  env.BRI_PRODUCTION_ENABLED = "true";
  assert.equal(briApiConfiguration(env).ready, true);
});

test("health route reports disabled until BRI configuration is complete", async () => {
  const response = await handleRequest(new Request("https://qris.example/health"), {});
  assert.equal(response.status, 200);
  const body = await response.json();
  assert.equal(body.service, "berkah-pos-qris-integration");
  assert.equal(body.state, "DISABLED");
  assert.equal(body.briApiConfigured, false);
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

test("callback route fails closed until callback verification is configured", async () => {
  const response = await handleRequest(
    new Request("https://qris.example/webhooks/bri/qris-mpm", {
      method: "POST",
      headers: { "Content-Type": "application/json" },
      body: "{}"
    }),
    { DB: {} }
  );
  assert.equal(response.status, 503);
  assert.equal((await response.json()).error.code, "BRI_CALLBACK_NOT_CONFIGURED");
});
