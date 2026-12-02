import { sha256Hex, rsaSha256Sign } from "./security.mjs";

const TOKEN_PATH = "/snap/v1.0/access-token/b2b";
const GENERATE_PATH = "/v1.0/qr-dynamic-mpm/qr-mpm-generate-qr";
const INQUIRY_PATH = "/v1.0/qr-dynamic-mpm/qr-mpm-query";
let tokenCache = null;

export function briApiConfiguration(env) {
  const missing = [];
  for (const name of [
    "BRI_CLIENT_KEY", "BRI_CLIENT_SECRET", "BRI_PRIVATE_KEY_PEM",
    "BRI_PARTNER_ID", "BRI_CHANNEL_ID", "BRI_QRIS_SERVICE_CODE"
  ]) if (!env[name]) missing.push(name);

  if (!["sandbox", "production"].includes(env.BRI_ENVIRONMENT)) missing.push("BRI_ENVIRONMENT");
  if (!["hex", "base64"].includes(env.BRI_HMAC_SIGNATURE_ENCODING)) missing.push("BRI_HMAC_SIGNATURE_ENCODING");
  if (!["X-EXTRENAL-ID", "X-EXTERNAL-ID"].includes(env.BRI_EXTERNAL_ID_HEADER_NAME)) missing.push("BRI_EXTERNAL_ID_HEADER_NAME");
  if (env.BRI_PARTNER_ID && env.BRI_PARTNER_ID.length !== 36) missing.push("BRI_PARTNER_ID_LENGTH_36");
  if (env.BRI_CHANNEL_ID && env.BRI_CHANNEL_ID.length !== 5) missing.push("BRI_CHANNEL_ID_LENGTH_5");
  if (env.BRI_QRIS_SERVICE_CODE && !/^\d{2}$/.test(env.BRI_QRIS_SERVICE_CODE)) missing.push("BRI_QRIS_SERVICE_CODE_TWO_DIGITS");
  if (env.BRI_ENVIRONMENT === "production" && env.BRI_PRODUCTION_ENABLED !== "true") missing.push("BRI_PRODUCTION_ENABLED");

  return { ready: missing.length === 0, missing };
}

export function briBaseUrl(environment) {
  if (environment === "sandbox") return "https://sandbox.partner.api.bri.co.id";
  if (environment === "production") return "https://partner.api.bri.co.id";
  throw new Error("BRI environment is disabled");
}

async function hmacSha512(secret, payload, encoding) {
  const key = await crypto.subtle.importKey(
    "raw", new TextEncoder().encode(secret),
    { name: "HMAC", hash: "SHA-512" }, false, ["sign"]
  );
  const signature = new Uint8Array(await crypto.subtle.sign(
    "HMAC", key, new TextEncoder().encode(payload)
  ));
  if (encoding === "hex") return Array.from(signature, byte => byte.toString(16).padStart(2, "0")).join("");
  if (encoding === "base64") return btoa(String.fromCharCode(...signature));
  throw new Error("Unsupported BRI HMAC signature encoding");
}

async function getAccessToken(env) {
  if (tokenCache &&
      tokenCache.clientKey === env.BRI_CLIENT_KEY &&
      tokenCache.environment === env.BRI_ENVIRONMENT &&
      tokenCache.expiresAt > Date.now() + 30_000) {
    return tokenCache.value;
  }

  const timestamp = new Date().toISOString();
  const signature = await rsaSha256Sign(
    env.BRI_PRIVATE_KEY_PEM, env.BRI_CLIENT_KEY + "|" + timestamp
  );
  const response = await fetch(briBaseUrl(env.BRI_ENVIRONMENT) + TOKEN_PATH, {
    method: "POST",
    headers: {
      "Content-Type": "application/json",
      "X-CLIENT-KEY": env.BRI_CLIENT_KEY,
      "X-TIMESTAMP": timestamp,
      "X-SIGNATURE": signature
    },
    body: JSON.stringify({ grantType: "client_credentials" }),
    signal: AbortSignal.timeout(10_000)
  });
  const payload = await response.json().catch(() => null);
  if (!response.ok || typeof payload?.accessToken !== "string") {
    throw new Error("BRI token request was not successful");
  }

  const expiresIn = Number.parseInt(payload.expiresIn, 10);
  const lifetime = Number.isFinite(expiresIn) && expiresIn > 0 ? expiresIn : 300;
  tokenCache = {
    clientKey: env.BRI_CLIENT_KEY,
    environment: env.BRI_ENVIRONMENT,
    value: payload.accessToken,
    expiresAt: Date.now() + lifetime * 1000
  };
  return payload.accessToken;
}

async function signedPost(env, path, body, externalId) {
  const token = await getAccessToken(env);
  const timestamp = new Date().toISOString();
  const bodyText = JSON.stringify(body);
  const bodyHash = await sha256Hex(bodyText);
  const stringToSign = "POST:" + path + ":" + token + ":" + bodyHash + ":" + timestamp;
  const signature = await hmacSha512(env.BRI_CLIENT_SECRET, stringToSign, env.BRI_HMAC_SIGNATURE_ENCODING);
  const headers = {
    "Authorization": "Bearer " + token,
    "Content-Type": "application/json",
    "X-TIMESTAMP": timestamp,
    "X-SIGNATURE": signature,
    "X-PARTNER-ID": env.BRI_PARTNER_ID,
    "CHANNEL-ID": env.BRI_CHANNEL_ID
  };
  headers[env.BRI_EXTERNAL_ID_HEADER_NAME] = externalId;

  const response = await fetch(briBaseUrl(env.BRI_ENVIRONMENT) + path, {
    method: "POST", headers, body: bodyText,
    signal: AbortSignal.timeout(10_000)
  });
  const payload = await response.json().catch(() => null);
  if (!payload || typeof payload !== "object") throw new Error("BRI returned an unreadable response");
  if (!response.ok) {
    const error = new Error("BRI API request was not successful");
    error.httpStatus = response.status;
    error.responseCode = String(payload.responseCode ?? "");
    throw error;
  }
  return payload;
}

export async function generateDynamicQr(env, payment, externalId) {
  if (!briApiConfiguration(env).ready) throw new Error("BRI API is not configured");
  const body = {
    partnerReferenceNo: payment.partnerReferenceNo,
    amount: { value: payment.amountIdr.toFixed(2), currency: "IDR" },
    merchantId: payment.briMerchantId,
    terminalId: payment.briTerminalId
  };
  return signedPost(env, GENERATE_PATH, body, externalId);
}

export async function inquireDynamicQr(env, payment, externalId) {
  if (!briApiConfiguration(env).ready) throw new Error("BRI API is not configured");
  if (!payment.bri_reference_no) throw new Error("BRI reference number is missing");
  const body = {
    originalReferenceNo: payment.bri_reference_no,
    serviceCode: env.BRI_QRIS_SERVICE_CODE,
    additionalInfo: { terminalId: payment.bri_terminal_id }
  };
  return signedPost(env, INQUIRY_PATH, body, externalId);
}