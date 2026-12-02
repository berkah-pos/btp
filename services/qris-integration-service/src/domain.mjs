export function parseIdrAmount(value) {
  if (typeof value !== "number" || !Number.isSafeInteger(value) || value <= 0) return null;
  return value;
}

export function parseBriIdrAmount(value) {
  if (typeof value !== "string" && typeof value !== "number") return null;
  const match = /^(0|[1-9]\d*)(?:\.(\d{1,2}))?$/.exec(String(value).trim());
  if (!match) return null;
  if ((match[2] ?? "").padEnd(2, "0") !== "00") return null;
  const amount = Number(match[1]);
  return Number.isSafeInteger(amount) && amount > 0 ? amount : null;
}

export function mapBriTransactionStatus(code) {
  switch (String(code ?? "")) {
    case "00": return "PAID";
    case "04": return "REFUNDED";
    case "05": return "CANCELLED";
    case "06": return "FAILED";
    default: return "PENDING";
  }
}

export function canTransitionPayment(current, next) {
  if (current === next) return true;
  if (["REFUNDED", "CANCELLED", "FAILED"].includes(current)) return false;
  if (current === "PAID") return next === "REFUNDED";
  return ["PENDING", "PAID", "REFUNDED", "CANCELLED", "FAILED"].includes(next);
}

export function newNumericReference(length = 32) {
  const bytes = new Uint8Array(length);
  crypto.getRandomValues(bytes);
  return Array.from(bytes, byte => String(byte % 10)).join("");
}

export function isValidIdempotencyKey(value) {
  return typeof value === "string" && value.length >= 8 &&
    value.length <= 128 && /^[A-Za-z0-9._:-]+$/.test(value);
}

export function isValidSaleReference(value) {
  return typeof value === "string" && value.length >= 1 &&
    value.length <= 64 && /^[A-Za-z0-9._:/-]+$/.test(value);
}

export function paymentDto(row) {
  return {
    paymentId: row.id,
    saleReference: row.pos_transaction_ref,
    amountIdr: row.amount_idr,
    currency: row.currency,
    status: row.status,
    qrContent: row.qr_content ?? null,
    createdAt: row.created_at,
    updatedAt: row.updated_at,
    paidAt: row.paid_at ?? null
  };
}