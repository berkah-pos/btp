import { sanitizeLog } from "./lib.mjs";

export const MAX_REPAIR_FILES = 3;
export const MAX_REPAIR_FILE_BYTES = 32 * 1024;
export const MAX_REPAIR_OUTPUT_BYTES = 64 * 1024;
export const MAX_REPAIR_COMMITS = 2;

const BLOCKED_PATH_SEGMENTS = new Set([
  ".github", "gradle", "release", "keystore", "signing",
  "payment", "payments", "qris", "license", "licence", "billing",
  "pricing", "settlement", "signature", "crypto", "auth", "security",
  "inventory", "stock", "sales", "transaction", "transactions",
  "database", "migration", "product", "products", "purchase", "purchases",
  "cashier", "checkout", "history", "receipt", "receipts", "refund",
  "refunds", "reversal", "reversals", "profit", "profits", "finance",
  "financial", "report", "reports", "hpp", "price", "tax", "discount",
  "omzet", "revenue", "bank", "wallet", "merchant", "dashboard", "backup"
]);

const SENSITIVE_PATH_TOKEN =
  /(?:payment|qris|licen[cs]e|billing|pricing|settlement|signature|crypto|auth|security|inventory|stock|sales|transaction|database|migration|products?|purchases?|cashier|checkout|receipt|refund|reversal|profit|financ|hpp|price|tax|discount|omzet|revenue|bank|wallet|merchant|dashboard|backup|session|identity)/i;

const BLOCKED_SOURCE_TYPE =
  /(?:ViewModel|Repository|Dao|UseCase|Validator|Calculator|Parser|Service|Manager|Provider|Engine|Policy|Model|Entity|State|DataSource)\.kt$/i;

function utf8Bytes(value) {
  return new TextEncoder().encode(value).byteLength;
}

export function isRepairablePath(path) {
  if (typeof path !== "string" || path.length === 0 || path.length > 240) return false;
  if (path.startsWith("/") || path.includes("\\") || path.split("/").some((part) => !part || part === "." || part === "..")) {
    return false;
  }

  const segments = path.split("/");
  const namesWithoutExtensions = segments.map((part) => part.replace(/\.[^.]+$/, ""));
  if (namesWithoutExtensions.some((part) =>
    BLOCKED_PATH_SEGMENTS.has(part.toLowerCase()) || SENSITIVE_PATH_TOKEN.test(part)
  )) {
    return false;
  }

  const isUiSource =
    /^app\/src\/main\/(?:java|kotlin)\//.test(path) &&
    /\/(?:ui|presentation|screens)\//.test(path) &&
    /\.kt$/.test(path);

  const isLayout =
    /^app\/src\/main\/res\/layout(?:-[A-Za-z0-9-]+)?\/[^/]+\.xml$/.test(path);

  if (!isUiSource && !isLayout) return false;
  if (BLOCKED_SOURCE_TYPE.test(path)) return false;
  return true;
}

/**
 * Validate a model-proposed full-file replacement plan against the exact set
 * of existing, allowlisted files supplied to the model. New, deleted, renamed,
 * duplicate, sensitive, oversized, or unchanged files are rejected.
 */
export function parseRepairPlan(responseText, availableFiles) {
  if (typeof responseText !== "string" || utf8Bytes(responseText) > 96 * 1024) {
    return { ok: false, reason: "response_too_large" };
  }

  let value;
  try {
    value = JSON.parse(responseText);
  } catch {
    return { ok: false, reason: "invalid_json" };
  }

  if (!value || typeof value !== "object" || Array.isArray(value)) {
    return { ok: false, reason: "invalid_response" };
  }
  const keys = Object.keys(value).sort();
  if (keys.length !== 2 || keys[0] !== "changes" || keys[1] !== "summary") {
    return { ok: false, reason: "unexpected_response_fields" };
  }
  if (typeof value.summary !== "string" || value.summary.trim().length === 0 || value.summary.length > 200) {
    return { ok: false, reason: "invalid_summary" };
  }
  if (!Array.isArray(value.changes) || value.changes.length < 1 || value.changes.length > MAX_REPAIR_FILES) {
    return { ok: false, reason: "invalid_change_count" };
  }

  const existing = new Map();
  for (const file of Array.isArray(availableFiles) ? availableFiles : []) {
    if (file && typeof file.path === "string" && typeof file.content === "string") {
      existing.set(file.path, file.content);
    }
  }

  const seen = new Set();
  const changes = [];
  let totalBytes = 0;

  for (const change of value.changes) {
    if (!change || typeof change !== "object" || Array.isArray(change)) {
      return { ok: false, reason: "invalid_change" };
    }
    const changeKeys = Object.keys(change).sort();
    if (changeKeys.length !== 2 || changeKeys[0] !== "content" || changeKeys[1] !== "path") {
      return { ok: false, reason: "unexpected_change_fields" };
    }
    const { path, content } = change;
    if (typeof path !== "string" || !isRepairablePath(path) || !existing.has(path)) {
      return { ok: false, reason: "path_not_allowed" };
    }
    if (seen.has(path)) return { ok: false, reason: "duplicate_path" };
    seen.add(path);

    if (typeof content !== "string" || content.includes("\u0000")) {
      return { ok: false, reason: "invalid_content" };
    }
    const size = utf8Bytes(content);
    if (size === 0 || size > MAX_REPAIR_FILE_BYTES) {
      return { ok: false, reason: "file_size_limit" };
    }
    totalBytes += size;
    if (totalBytes > MAX_REPAIR_OUTPUT_BYTES) {
      return { ok: false, reason: "output_size_limit" };
    }
    if (content === existing.get(path)) {
      return { ok: false, reason: "unchanged_file" };
    }
    changes.push({ path, content });
  }

  const summary = sanitizeLog(value.summary)
    .replace(/[\u0000-\u001f\u007f]/g, " ")
    .replace(/\s+/g, " ")
    .trim()
    .slice(0, 160);
  if (!summary) return { ok: false, reason: "invalid_summary" };

  return {
    ok: true,
    summary,
    changes
  };
}

/** Count only the consecutive repair commits at the current PR head. */
export function countLeadingRepairCommits(messages) {
  let count = 0;
  for (const message of Array.isArray(messages) ? messages : []) {
    if (typeof message !== "string" || !message.startsWith("BTP-AI-REPAIR:")) break;
    count += 1;
  }
  return count;
}
