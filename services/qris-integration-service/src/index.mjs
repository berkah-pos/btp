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
import { sha256Hex } from "./security.mjs";

const JSON_HEADERS = { "Content-Type": "application/json; charset=utf-8" };
const FINAL_STATES = new Set(["PAID", "REFUNDED", "CANCELLED", "FAILED"]);
const MAX_PAYMENT_BODY_BYTES = 8_192;

function respond(body, status = 200) {
  return new Response(JSON.stringify(body), { status, headers: JSON_HEADERS });
}
function errorResponse(code, message, status) {
  return respond({ error: { code, message } }, status);
}
function nowIso() { return new Date().toISOString(); }

async function readJsonLimited(request, maxBytes) {
  if (!request.body) return { ok: false, status: 400 };
  const reader = request.body.getReader();
  const chunks = [];
  let total = 0;

  try {
    while (true) {
      const { done, value } = await reader.read();
      if (done) break;
      total += value.byteLength;
      if (total > maxBytes) {
        await reader.cancel();
        return { ok: false, status: 413 };
      }
      chunks.push(value);
    }
  } catch {
    return { ok: false, status: 400 };
  }

  const bytes = new Uint8Array(total);
  let offset = 0;
  for (const chunk of chunks) {
    bytes.set(chunk, offset);
    offset += chunk.byteLength;
  }

  try {
    const text = new TextDecoder("utf-8", { fatal: true }).decode(bytes);
    return { ok: true, value: JSON.parse(text) };
  } catch {
    return { ok: false, status: 400 };
  }
}

async function authenticatePos(request, env) {
  if (!env.DB) return null;
  const authorization = request.headers.get("Authorization") ?? "";
  if (!authorization.startsWith("Bearer ")) return null;
  const token = authorization.slice(7);
  if (token.length < 32 || token.length > 256) return null;

  const tokenHash = await sha256Hex(token);
  const sql =
    "SELECT c.id AS credential_id, m.id AS merchant_id, " +
    "t.id AS terminal_record_id, t.bri_merchant_id, t.bri_terminal_id " +
    "FROM pos_api_credentials c " +
    "JOIN merchant_terminals t ON t.id = c.terminal_record_id " +
    "JOIN merchants m ON m.id = t.merchant_id " +
    "WHERE c.token_hash = ? AND c.status = 'ACTIVE' " +
    "AND t.status = 'ACTIVE' AND m.status = 'ACTIVE' LIMIT 1";
  return env.DB.prepare(sql).bind(tokenHash).first();
}

async function recordEvent(env, paymentId, eventType, detail = {}) {
  const sql =
    "INSERT INTO qris_payment_events " +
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
  if (!credential) {
    return errorResponse("UNAUTHORIZED", "Kredensial POS tidak valid.", 401);
  }

  const configuration = briApiConfiguration(env);
  if (!configuration.ready) {
    return errorResponse(
      "BRI_INTEGRATION_NOT_CONFIGURED",
      "Integrasi BRIAPI belum dikonfigurasi dan belum dapat menerima transaksi.",
      503
    );
  }

  const idempotencyKey = request.headers.get("Idempotency-Key");
  if (!isValidIdempotencyKey(idempotencyKey)) {
    return errorResponse("INVALID_IDEMPOTENCY_KEY", "Header Idempotency-Key wajib diisi.", 400);
  }

  const parsed = await readJsonLimited(request, MAX_PAYMENT_BODY_BYTES);
  if (!parsed.ok) {
    return errorResponse(
      parsed.status === 413 ? "REQUEST_TOO_LARGE" : "INVALID_JSON",
      parsed.status === 413 ? "Request terlalu besar." : "Body JSON tidak valid.",
      parsed.status
    );
  }

  const body = parsed.value;
  const amountIdr = parseIdrAmount(body?.amountIdr);
  if (amountIdr === null || !isValidSaleReference(body?.saleReference)) {
    return errorResponse(
      "INVALID_PAYMENT_REQUEST",
      "amountIdr harus berupa bilangan rupiah bulat positif dan saleReference harus valid.",
      400
    );
  }

  const existingSql =
    "SELECT * FROM qris_payments " +
    "WHERE terminal_record_id = ? AND idempotency_key = ? LIMIT 1";
  const existing = await env.DB.prepare(existingSql)
    .bind(credential.terminal_record_id, idempotencyKey).first();

  if (existing) {
    if (existing.amount_idr !== amountIdr ||
        existing.pos_transaction_ref !== body.saleReference) {
      return errorResponse(
        "IDEMPOTENCY_CONFLICT",
        "Idempotency-Key sudah digunakan untuk data transaksi yang berbeda.",
        409
      );
    }
    const processing = existing.status === "CREATED" ||
      (existing.status === "PENDING" && !existing.qr_content);
    return respond({
      payment: paymentDto(existing),
      idempotentReplay: true,
      processing,
      reconciliationRequired: existing.status === "PENDING" && !existing.bri_reference_no
    }, processing ? 202 : 200);
  }

  const paymentId = crypto.randomUUID();
  const partnerReferenceNo = newNumericReference(32);
  const externalId = newNumericReference(36);
  const timestamp = nowIso();
  const insertSql =
    "INSERT INTO qris_payments (" +
    "id, merchant_id, terminal_record_id, bri_merchant_id, bri_terminal_id, " +
    "pos_transaction_ref, idempotency_key, partner_reference_no, external_id, " +
    "amount_idr, currency, status, created_at, updated_at) " +
    "VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, 'IDR', 'CREATED', ?, ?)";

  try {
    await env.DB.prepare(insertSql).bind(
      paymentId,
      credential.merchant_id,
      credential.terminal_record_id,
      credential.bri_merchant_id,
      credential.bri_terminal_id,
      body.saleReference,
      idempotencyKey,
      partnerReferenceNo,
      externalId,
      amountIdr,
      timestamp,
      timestamp
    ).run();
  } catch {
    const raced = await env.DB.prepare(existingSql)
      .bind(credential.terminal_record_id, idempotencyKey).first();
    if (raced && raced.amount_idr === amountIdr &&
        raced.pos_transaction_ref === body.saleReference) {
      return respond({
        payment: paymentDto(raced),
        idempotentReplay: true,
        processing: true
      }, 202);
    }
    return errorResponse("PAYMENT_CREATE_CONFLICT", "Transaksi tidak dapat dibuat.", 409);
  }

  await recordEvent(env, paymentId, "PAYMENT_CREATED", {
    amountIdr,
    currency: "IDR",
    terminalRecordId: credential.terminal_record_id
  });

  try {
    const bri = await generateDynamicQr(env, {
      partnerReferenceNo,
      amountIdr,
      briMerchantId: credential.bri_merchant_id,
      briTerminalId: credential.bri_terminal_id
    }, externalId);

    const validReferenceNo =
      typeof bri.referenceNo === "string" && /^\d{12}$/.test(bri.referenceNo);
    const validQrPayload =
      typeof bri.qrContent === "string" &&
      bri.qrContent.length >= 8 &&
      bri.qrContent.length <= 512;
    const matchingPartnerReference = bri.partnerReferenceNo === partnerReferenceNo;

    if (
      String(bri.responseCode) !== "2004700" ||
      !matchingPartnerReference ||
      !validQrPayload ||
      !validReferenceNo
    ) {
      // Preserve a bank reference only when it echoes this exact partner
      // reference. This allows a later Inquiry without displaying an
      // unvalidated QR payload to the cashier.
      const safeBriReferenceNo =
        matchingPartnerReference && validReferenceNo ? bri.referenceNo : null;
      await env.DB.prepare(
        "UPDATE qris_payments SET bri_reference_no = ?, status = 'PENDING', updated_at = ? WHERE id = ?"
      ).bind(safeBriReferenceNo, nowIso(), paymentId).run();
      await recordEvent(env, paymentId, "QR_CREATE_RESPONSE_UNRECOGNIZED", {
        responseCode: String(bri.responseCode ?? "")
      });
      const row = await env.DB.prepare(
        "SELECT * FROM qris_payments WHERE id = ?"
      ).bind(paymentId).first();
      return respond({
        payment: paymentDto(row),
        reconciliationRequired: true
      }, 202);
    }

    await env.DB.prepare(
      "UPDATE qris_payments SET bri_reference_no = ?, qr_content = ?, " +
      "status = 'PENDING', updated_at = ? WHERE id = ? AND status = 'CREATED'"
    ).bind(bri.referenceNo, bri.qrContent, nowIso(), paymentId).run();
    await recordEvent(env, paymentId, "DYNAMIC_QR_CREATED", {
      briReferenceNo: bri.referenceNo
    });
  } catch {
    // A timeout may mean BRI created the QR. Never auto-repeat Generate QR.
    await env.DB.prepare(
      "UPDATE qris_payments SET status = 'PENDING', updated_at = ? WHERE id = ?"
    ).bind(nowIso(), paymentId).run();
    await recordEvent(env, paymentId, "QR_CREATE_OUTCOME_UNKNOWN");
    const row = await env.DB.prepare(
      "SELECT * FROM qris_payments WHERE id = ?"
    ).bind(paymentId).first();
    return respond({
      payment: paymentDto(row),
      reconciliationRequired: true
    }, 202);
  }

  const row = await env.DB.prepare(
    "SELECT * FROM qris_payments WHERE id = ?"
  ).bind(paymentId).first();
  return respond({ payment: paymentDto(row), idempotentReplay: false }, 201);
}

async function refreshFromBriIfDue(env, row) {
  if (FINAL_STATES.has(row.status) || !row.bri_reference_no) return row;

  const lastInquiry = row.last_inquiry_at ?? null;
  const lastInquiryMs = lastInquiry ? Date.parse(lastInquiry) : 0;
  if (Date.now() - lastInquiryMs < 5_000) return row;

  const startedAt = nowIso();
  const lockSql =
    "UPDATE qris_payments SET last_inquiry_at = ?, updated_at = ? " +
    "WHERE id = ? AND status = 'PENDING' " +
    "AND (last_inquiry_at IS NULL OR last_inquiry_at = ?)";
  const lock = await env.DB.prepare(lockSql)
    .bind(startedAt, startedAt, row.id, lastInquiry).run();

  if (Number(lock.meta?.changes ?? 0) === 0) {
    return env.DB.prepare(
      "SELECT * FROM qris_payments WHERE id = ?"
    ).bind(row.id).first();
  }

  try {
    const bri = await inquireDynamicQr(env, row, newNumericReference(36));
    if (
      String(bri.responseCode) !== "2005100" ||
      bri.originalReferenceNo !== row.bri_reference_no ||
      bri.serviceCode !== env.BRI_QRIS_SERVICE_CODE ||
      (bri.terminalId && bri.terminalId !== row.bri_terminal_id)
    ) {
      await recordEvent(env, row.id, "INQUIRY_RESPONSE_NOT_CONFIRMED", {
        responseCode: String(bri.responseCode ?? "")
      });
      return env.DB.prepare(
        "SELECT * FROM qris_payments WHERE id = ?"
      ).bind(row.id).first();
    }

    // BRI status 07 explicitly means "Not found". It is not a final
    // payment failure: retain PENDING and emit a reconciliation event before
    // amount validation, because a not-found response need not contain the
    // original payment amount.
    if (String(bri.latestTransactionStatus) === "07") {
      await recordEvent(env, row.id, "INQUIRY_TRANSACTION_NOT_FOUND", {
        briStatusCode: "07",
        responseCode: String(bri.responseCode)
      });
      return env.DB.prepare(
        "SELECT * FROM qris_payments WHERE id = ?"
      ).bind(row.id).first();
    }

    const paidAmount = parseBriIdrAmount(bri.amount?.value);
    if (bri.amount?.currency !== "IDR" || paidAmount !== row.amount_idr) {
      await recordEvent(env, row.id, "INQUIRY_AMOUNT_OR_CURRENCY_MISMATCH", {
        responseCode: String(bri.responseCode ?? "")
      });
      return env.DB.prepare(
        "SELECT * FROM qris_payments WHERE id = ?"
      ).bind(row.id).first();
    }

    const nextStatus = mapBriTransactionStatus(bri.latestTransactionStatus);
    if (!canTransitionPayment(row.status, nextStatus)) return row;

    const updateSql =
      "UPDATE qris_payments SET status = ?, paid_at = ?, updated_at = ?, " +
      "last_bri_status_code = ?, last_bri_status_desc = ? " +
      "WHERE id = ? AND status = 'PENDING'";
    await env.DB.prepare(updateSql).bind(
      nextStatus,
      nextStatus === "PAID" ? nowIso() : row.paid_at,
      nowIso(),
      String(bri.latestTransactionStatus ?? ""),
      String(bri.transactionStatusDesc ?? "").slice(0, 100),
      row.id
    ).run();
    await recordEvent(env, row.id, "PAYMENT_STATUS_CONFIRMED_BY_INQUIRY", {
      status: nextStatus,
      briStatusCode: String(bri.latestTransactionStatus ?? "")
    });
  } catch {
    await recordEvent(env, row.id, "PAYMENT_INQUIRY_UNAVAILABLE");
  }

  return env.DB.prepare(
    "SELECT * FROM qris_payments WHERE id = ?"
  ).bind(row.id).first();
}

async function getPayment(request, env, paymentId) {
  const credential = await authenticatePos(request, env);
  if (!credential) return errorResponse("UNAUTHORIZED", "Kredensial POS tidak valid.", 401);
  const row = await getPaymentForTerminal(
    env, paymentId, credential.terminal_record_id
  );
  if (!row) return errorResponse("PAYMENT_NOT_FOUND", "Transaksi tidak ditemukan.", 404);

  const refreshed = briApiConfiguration(env).ready
    ? await refreshFromBriIfDue(env, row)
    : row;
  return respond({
    payment: paymentDto(refreshed),
    reconciliationRequired:
      refreshed.status === "PENDING" && !refreshed.bri_reference_no
  }, 200);
}

async function notifyBri(_request, _env) {
  // BRI publishes a separate partner token endpoint and RSA callback signature
  // contract. Keep this route fail-closed until BRI confirms the exact profile.
  return errorResponse(
    "BRI_CALLBACK_ONBOARDING_REQUIRED",
    "Callback BRI dinonaktifkan sampai kontrak autentikasi dan token partner dikonfirmasi.",
    503
  );
}


const REQUIRED_D1_TABLES = [
  "merchants",
  "merchant_terminals",
  "pos_api_credentials",
  "qris_payments",
  "qris_payment_events"
];

async function inspectDatabase(env) {
  if (!env.DB || typeof env.DB.prepare !== "function") {
    return { configured: false, available: false, schemaReady: false };
  }

  try {
    const result = await env.DB.prepare(
      "SELECT name FROM sqlite_master WHERE type = 'table' AND name IN (?, ?, ?, ?, ?)"
    ).bind(...REQUIRED_D1_TABLES).all();
    const existing = new Set((result?.results ?? []).map(row => row.name));
    return {
      configured: true,
      available: true,
      schemaReady: REQUIRED_D1_TABLES.every(name => existing.has(name))
    };
  } catch {
    return { configured: true, available: false, schemaReady: false };
  }
}

export async function handleRequest(request, env) {
  const path = new URL(request.url).pathname;

  if (request.method === "GET" && path === "/health") {
    const bri = briApiConfiguration(env);
    const database = await inspectDatabase(env);
    const ready = database.available && database.schemaReady;

    return respond({
      service: "berkah-pos-qris-integration",
      state: bri.ready ? "BRI_API_CONFIGURED" : "DISABLED",
      databaseConfigured: database.configured,
      databaseAvailable: database.available,
      databaseSchemaReady: database.schemaReady,
      briApiConfigured: bri.ready,
      briCallbackVerifierConfigured: false,
      productionTransactionsEnabled:
        bri.ready &&
        env.BRI_ENVIRONMENT === "production" &&
        env.BRI_PRODUCTION_ENABLED === "true"
    }, ready ? 200 : 503);
  }

  if (request.method === "POST" && path === "/v1/payments") {
    if (!env.DB) {
      return errorResponse("DATABASE_NOT_CONFIGURED", "Database belum dikonfigurasi.", 503);
    }
    const contentType = request.headers.get("Content-Type") ?? "";
    if (!contentType.toLowerCase().includes("application/json")) {
      return errorResponse("UNSUPPORTED_MEDIA_TYPE", "Gunakan Content-Type application/json.", 415);
    }
    const contentLength = request.headers.get("Content-Length");
    if (contentLength && Number(contentLength) > MAX_PAYMENT_BODY_BYTES) {
      return errorResponse("REQUEST_TOO_LARGE", "Request terlalu besar.", 413);
    }
    return createPayment(request, env);
  }

  const paymentMatch = /^\/v1\/payments\/([0-9a-f-]{36})$/.exec(path);
  if (request.method === "GET" && paymentMatch) {
    if (!env.DB) {
      return errorResponse("DATABASE_NOT_CONFIGURED", "Database belum dikonfigurasi.", 503);
    }
    return getPayment(request, env, paymentMatch[1]);
  }

  if (request.method === "POST" && path === "/webhooks/bri/qris-mpm") {
    return notifyBri(request, env);
  }
  return errorResponse("NOT_FOUND", "Endpoint tidak ditemukan.", 404);
}

export {
  mapBriTransactionStatus,
  parseBriIdrAmount,
  parseIdrAmount
};
export default { fetch: handleRequest };