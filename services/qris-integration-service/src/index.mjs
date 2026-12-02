import {
  briApiConfiguration,
  generateDynamicQr,
  inquireDynamicQr
} from "./bri-client.mjs";
import {
  canTransitionPayment,
  isValidIdempotencyKey,
  isValidSaleReference,
  mapBriTransactionStatus,
  newNumericReference,
  parseBriIdrAmount,
  parseIdrAmount,
  paymentDto
} from "./domain.mjs";
import { sha256Hex, verifyBriCallback } from "./security.mjs";

const JSON_HEADERS = { "Content-Type": "application/json; charset=utf-8" };
const FINAL_STATES = new Set(["PAID", "REFUNDED", "CANCELLED", "FAILED"]);

function respond(body, status = 200) {
  return new Response(JSON.stringify(body), { status, headers: JSON_HEADERS });
}
function errorResponse(code, message, status) {
  return respond({ error: { code, message } }, status);
}
function nowIso() { return new Date().toISOString(); }
function callbackReady(env) {
  return Boolean(env.BRI_CALLBACK_SIGNING_ID &&
    env.BRI_CALLBACK_PUBLIC_KEY_PEM && env.BRI_CALLBACK_BEARER_TOKEN);
}

async function authenticatePos(request, env) {
  if (!env.DB) return null;
  const authorization = request.headers.get("Authorization") ?? "";
  if (!authorization.startsWith("Bearer ")) return null;
  const token = authorization.slice(7);
  if (token.length < 32 || token.length > 256) return null;
  const tokenHash = await sha256Hex(token);
  const sql = "SELECT c.id AS credential_id, m.id AS merchant_id, " +
    "t.id AS terminal_record_id, t.bri_merchant_id, t.bri_terminal_id " +
    "FROM pos_api_credentials c " +
    "JOIN merchant_terminals t ON t.id = c.terminal_record_id " +
    "JOIN merchants m ON m.id = t.merchant_id " +
    "WHERE c.token_hash = ? AND c.status = 'ACTIVE' " +
    "AND t.status = 'ACTIVE' AND m.status = 'ACTIVE' LIMIT 1";
  return env.DB.prepare(sql).bind(tokenHash).first();
}

async function recordEvent(env, paymentId, eventType, detail = {}) {
  const sql = "INSERT INTO qris_payment_events " +
    "(id, payment_id, event_type, detail_json, created_at) VALUES (?, ?, ?, ?, ?)";
  await env.DB.prepare(sql).bind(
    crypto.randomUUID(), paymentId, eventType, JSON.stringify(detail), nowIso()
  ).run();
}

async function getPaymentForTerminal(env, paymentId, terminalId) {
  return env.DB.prepare(
    "SELECT * FROM qris_payments WHERE id = ? AND terminal_record_id = ? LIMIT 1"
  ).bind(paymentId, terminalId).first();
}

async function createPayment(request, env) {
  const credential = await authenticatePos(request, env);
  if (!credential) return errorResponse("UNAUTHORIZED", "Kredensial POS tidak valid.", 401);
  const configuration = briApiConfiguration(env);
  if (!configuration.ready) {
    return errorResponse("BRI_INTEGRATION_NOT_CONFIGURED",
      "Integrasi BRIAPI belum dikonfigurasi dan belum dapat menerima transaksi.", 503);
  }

  const idempotencyKey = request.headers.get("Idempotency-Key");
  if (!isValidIdempotencyKey(idempotencyKey)) {
    return errorResponse("INVALID_IDEMPOTENCY_KEY", "Header Idempotency-Key wajib diisi.", 400);
  }
  const body = await request.json().catch(() => null);
  const amountIdr = parseIdrAmount(body?.amountIdr);
  if (amountIdr === null || !isValidSaleReference(body?.saleReference)) {
    return errorResponse("INVALID_PAYMENT_REQUEST",
      "amountIdr harus berupa bilangan rupiah bulat positif dan saleReference harus valid.", 400);
  }

  const existingSql = "SELECT * FROM qris_payments " +
    "WHERE terminal_record_id = ? AND idempotency_key = ? LIMIT 1";
  const existing = await env.DB.prepare(existingSql)
    .bind(credential.terminal_record_id, idempotencyKey).first();
  if (existing) {
    if (existing.amount_idr !== amountIdr || existing.pos_transaction_ref !== body.saleReference) {
      return errorResponse("IDEMPOTENCY_CONFLICT",
        "Idempotency-Key sudah digunakan untuk data transaksi yang berbeda.", 409);
    }
    return respond({ payment: paymentDto(existing), idempotentReplay: true }, 200);
  }

  const paymentId = crypto.randomUUID();
  const partnerReferenceNo = newNumericReference(32);
  const externalId = newNumericReference(32);
  const timestamp = nowIso();
  const insertSql = "INSERT INTO qris_payments (" +
    "id, merchant_id, terminal_record_id, bri_merchant_id, bri_terminal_id, " +
    "pos_transaction_ref, idempotency_key, partner_reference_no, external_id, " +
    "amount_idr, currency, status, created_at, updated_at) " +
    "VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, 'IDR', 'CREATED', ?, ?)";
  try {
    await env.DB.prepare(insertSql).bind(
      paymentId, credential.merchant_id, credential.terminal_record_id,
      credential.bri_merchant_id, credential.bri_terminal_id, body.saleReference,
      idempotencyKey, partnerReferenceNo, externalId, amountIdr, timestamp, timestamp
    ).run();
  } catch {
    const raced = await env.DB.prepare(existingSql)
      .bind(credential.terminal_record_id, idempotencyKey).first();
    if (raced && raced.amount_idr === amountIdr &&
        raced.pos_transaction_ref === body.saleReference) {
      return respond({ payment: paymentDto(raced), idempotentReplay: true }, 200);
    }
    return errorResponse("PAYMENT_CREATE_CONFLICT", "Transaksi tidak dapat dibuat.", 409);
  }

  await recordEvent(env, paymentId, "PAYMENT_CREATED", {
    amountIdr, currency: "IDR", terminalRecordId: credential.terminal_record_id
  });

  try {
    const bri = await generateDynamicQr(env, {
      partnerReferenceNo, amountIdr,
      briMerchantId: credential.bri_merchant_id,
      briTerminalId: credential.bri_terminal_id
    }, externalId);
    if (String(bri.responseCode) !== "2004700" ||
        bri.partnerReferenceNo !== partnerReferenceNo ||
        typeof bri.qrContent !== "string" || bri.qrContent.length < 8 ||
        bri.qrContent.length > 512 ||
        typeof bri.referenceNo !== "string" || bri.referenceNo.length === 0) {
      await env.DB.prepare(
        "UPDATE qris_payments SET status = 'PENDING', updated_at = ? WHERE id = ?"
      ).bind(nowIso(), paymentId).run();
      await recordEvent(env, paymentId, "QR_CREATE_RESPONSE_UNRECOGNIZED", {
        responseCode: String(bri.responseCode ?? "")
      });
      const row = await env.DB.prepare("SELECT * FROM qris_payments WHERE id = ?")
        .bind(paymentId).first();
      return respond({ payment: paymentDto(row), reconciliationRequired: true }, 202);
    }
    await env.DB.prepare(
      "UPDATE qris_payments SET bri_reference_no = ?, qr_content = ?, " +
      "status = 'PENDING', updated_at = ? WHERE id = ?"
    ).bind(bri.referenceNo, bri.qrContent, nowIso(), paymentId).run();
    await recordEvent(env, paymentId, "DYNAMIC_QR_CREATED", {
      briReferenceNo: bri.referenceNo
    });
  } catch {
    await env.DB.prepare(
      "UPDATE qris_payments SET status = 'PENDING', updated_at = ? WHERE id = ?"
    ).bind(nowIso(), paymentId).run();
    await recordEvent(env, paymentId, "QR_CREATE_OUTCOME_UNKNOWN");
    const row = await env.DB.prepare("SELECT * FROM qris_payments WHERE id = ?")
      .bind(paymentId).first();
    return respond({ payment: paymentDto(row), reconciliationRequired: true }, 202);
  }

  const row = await env.DB.prepare("SELECT * FROM qris_payments WHERE id = ?")
    .bind(paymentId).first();
  return respond({ payment: paymentDto(row), idempotentReplay: false }, 201);
}

async function refreshFromBriIfDue(env, row) {
  if (FINAL_STATES.has(row.status) || !row.bri_reference_no) return row;
  const lastInquiry = row.last_inquiry_at ? Date.parse(row.last_inquiry_at) : 0;
  if (Date.now() - lastInquiry < 5_000) return row;
  const startedAt = nowIso();
  await env.DB.prepare(
    "UPDATE qris_payments SET last_inquiry_at = ?, updated_at = ? " +
    "WHERE id = ? AND status = 'PENDING'"
  ).bind(startedAt, startedAt, row.id).run();

  try {
    const bri = await inquireDynamicQr(env, row, newNumericReference(32));
    if (bri.originalReferenceNo !== row.bri_reference_no) return row;
    const paidAmount = parseBriIdrAmount(bri.amount?.value);
    if (bri.amount?.currency !== "IDR" || paidAmount !== row.amount_idr) {
      await recordEvent(env, row.id, "INQUIRY_AMOUNT_OR_CURRENCY_MISMATCH", {
        responseCode: String(bri.responseCode ?? "")
      });
      return row;
    }
    const nextStatus = mapBriTransactionStatus(bri.latestTransactionStatus);
    if (!canTransitionPayment(row.status, nextStatus)) return row;
    const updateSql = "UPDATE qris_payments SET status = ?, paid_at = ?, " +
      "updated_at = ?, last_bri_status_code = ?, last_bri_status_desc = ? WHERE id = ?";
    await env.DB.prepare(updateSql).bind(
      nextStatus, nextStatus === "PAID" ? nowIso() : row.paid_at, nowIso(),
      String(bri.latestTransactionStatus ?? ""),
      String(bri.transactionStatusDesc ?? "").slice(0, 100), row.id
    ).run();
    await recordEvent(env, row.id, "PAYMENT_STATUS_CONFIRMED_BY_INQUIRY", {
      status: nextStatus, briStatusCode: String(bri.latestTransactionStatus ?? "")
    });
  } catch {
    await recordEvent(env, row.id, "PAYMENT_INQUIRY_UNAVAILABLE");
  }
  return env.DB.prepare("SELECT * FROM qris_payments WHERE id = ?").bind(row.id).first();
}

async function getPayment(request, env, paymentId) {
  const credential = await authenticatePos(request, env);
  if (!credential) return errorResponse("UNAUTHORIZED", "Kredensial POS tidak valid.", 401);
  const row = await getPaymentForTerminal(env, paymentId, credential.terminal_record_id);
  if (!row) return errorResponse("PAYMENT_NOT_FOUND", "Transaksi tidak ditemukan.", 404);
  const refreshed = briApiConfiguration(env).ready
    ? await refreshFromBriIfDue(env, row)
    : row;
  return respond({ payment: paymentDto(refreshed) }, 200);
}

async function notifyBri(request, env) {
  if (!callbackReady(env)) {
    return errorResponse("BRI_CALLBACK_NOT_CONFIGURED",
      "Verifikasi callback BRI belum dikonfigurasi berdasarkan spesifikasi kerja sama.", 503);
  }
  const verification = await verifyBriCallback(request, env);
  if (!verification.ok) {
    return errorResponse("INVALID_BRI_CALLBACK", "Notifikasi BRI tidak lolos verifikasi.", 401);
  }
  const rawBody = await request.text();
  if (rawBody.length > 16_384) {
    return errorResponse("CALLBACK_TOO_LARGE", "Payload callback terlalu besar.", 413);
  }
  let payload;
  try { payload = JSON.parse(rawBody); }
  catch { return errorResponse("INVALID_CALLBACK_BODY", "Payload callback bukan JSON yang valid.", 400); }

  const briReferenceNo = String(payload.originalReferenceNo ?? "");
  const partnerReferenceNo = String(payload.originalPartnerReferenceNo ?? "");
  const amountIdr = parseBriIdrAmount(payload.amount?.value);
  if ((!briReferenceNo && !partnerReferenceNo) || amountIdr === null ||
      payload.amount?.currency !== "IDR" || !payload.latestTransactionStatus) {
    return errorResponse("INVALID_CALLBACK_FIELDS", "Field callback wajib tidak lengkap.", 400);
  }
  const findSql = "SELECT * FROM qris_payments WHERE " +
    "(? <> '' AND bri_reference_no = ?) OR " +
    "(? <> '' AND partner_reference_no = ?) LIMIT 2";
  const result = await env.DB.prepare(findSql).bind(
    briReferenceNo, briReferenceNo, partnerReferenceNo, partnerReferenceNo
  ).all();
  if (!result.results || result.results.length !== 1) {
    return errorResponse("PAYMENT_REFERENCE_NOT_UNIQUE",
      "Referensi transaksi tidak ditemukan atau ambigu.", 404);
  }
  const row = result.results[0];
  if ((briReferenceNo && row.bri_reference_no !== briReferenceNo) ||
      (partnerReferenceNo && row.partner_reference_no !== partnerReferenceNo)) {
    return errorResponse("PAYMENT_REFERENCE_MISMATCH", "Referensi callback tidak konsisten.", 409);
  }
  if (row.amount_idr !== amountIdr) {
    await recordEvent(env, row.id, "CALLBACK_AMOUNT_MISMATCH");
    return errorResponse("CALLBACK_AMOUNT_MISMATCH",
      "Nominal callback tidak cocok dengan transaksi.", 409);
  }
  const nextStatus = mapBriTransactionStatus(payload.latestTransactionStatus);
  if (!canTransitionPayment(row.status, nextStatus)) {
    return respond({ responseCode: "2005200", responseMessage: "Notification already superseded." });
  }
  const updateSql = "UPDATE qris_payments SET status = ?, paid_at = ?, updated_at = ?, " +
    "last_bri_status_code = ?, last_bri_status_desc = ? WHERE id = ?";
  await env.DB.prepare(updateSql).bind(
    nextStatus, nextStatus === "PAID" ? nowIso() : row.paid_at, nowIso(),
    String(payload.latestTransactionStatus),
    String(payload.transactionStatusDesc ?? "").slice(0, 100), row.id
  ).run();
  await recordEvent(env, row.id, "PAYMENT_STATUS_RECEIVED_FROM_VERIFIED_CALLBACK", {
    status: nextStatus, briStatusCode: String(payload.latestTransactionStatus)
  });
  return respond({ responseCode: "2005200", responseMessage: "Success" });
}

export async function handleRequest(request, env) {
  const path = new URL(request.url).pathname;
  if (request.method === "GET" && path === "/health") {
    const bri = briApiConfiguration(env);
    return respond({
      service: "berkah-pos-qris-integration",
      state: bri.ready ? "BRI_API_CONFIGURED" : "DISABLED",
      databaseAvailable: Boolean(env.DB),
      briApiConfigured: bri.ready,
      briCallbackVerifierConfigured: callbackReady(env),
      productionTransactionsEnabled: bri.ready &&
        env.BRI_ENVIRONMENT === "production" && env.BRI_PRODUCTION_ENABLED === "true"
    });
  }
  if (request.method === "POST" && path === "/v1/payments") {
    if (!env.DB) return errorResponse("DATABASE_NOT_CONFIGURED", "Database belum dikonfigurasi.", 503);
    const contentType = request.headers.get("Content-Type") ?? "";
    if (!contentType.toLowerCase().includes("application/json")) {
      return errorResponse("UNSUPPORTED_MEDIA_TYPE", "Gunakan Content-Type application/json.", 415);
    }
    const length = Number(request.headers.get("Content-Length") ?? "0");
    if (length > 8_192) return errorResponse("REQUEST_TOO_LARGE", "Request terlalu besar.", 413);
    return createPayment(request, env);
  }
  const paymentMatch = /^\/v1\/payments\/([0-9a-f-]{36})$/.exec(path);
  if (request.method === "GET" && paymentMatch) {
    if (!env.DB) return errorResponse("DATABASE_NOT_CONFIGURED", "Database belum dikonfigurasi.", 503);
    return getPayment(request, env, paymentMatch[1]);
  }
  if (request.method === "POST" && path === "/webhooks/bri/qris-mpm") {
    if (!env.DB) return errorResponse("DATABASE_NOT_CONFIGURED", "Database belum dikonfigurasi.", 503);
    return notifyBri(request, env);
  }
  return errorResponse("NOT_FOUND", "Endpoint tidak ditemukan.", 404);
}

export { mapBriTransactionStatus, parseBriIdrAmount, parseIdrAmount };
export default { fetch: handleRequest };