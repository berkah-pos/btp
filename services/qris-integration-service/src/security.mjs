const encoder = new TextEncoder();

export async function sha256Hex(value) {
  const bytes = typeof value === "string" ? encoder.encode(value) : value;
  const digest = await crypto.subtle.digest("SHA-256", bytes);
  return Array.from(new Uint8Array(digest), byte => byte.toString(16).padStart(2, "0")).join("");
}

function pemBytes(pem) {
  const normalized = String(pem ?? "").replace(/\\n/g, "\n");
  const base64 = normalized.replace(/-----BEGIN [^-]+-----/g, "")
    .replace(/-----END [^-]+-----/g, "").replace(/\s/g, "");
  if (!base64) throw new Error("PEM key is missing");
  const binary = atob(base64);
  return Uint8Array.from(binary, char => char.charCodeAt(0));
}

export async function rsaSha256Sign(privateKeyPem, message) {
  const key = await crypto.subtle.importKey(
    "pkcs8", pemBytes(privateKeyPem),
    { name: "RSASSA-PKCS1-v1_5", hash: "SHA-256" }, false, ["sign"]
  );
  const signature = await crypto.subtle.sign(
    "RSASSA-PKCS1-v1_5", key, encoder.encode(message)
  );
  return btoa(String.fromCharCode(...new Uint8Array(signature)));
}

function decodeSignature(value) {
  const raw = String(value ?? "").trim();
  if (/^[0-9a-f]+$/i.test(raw) && raw.length % 2 === 0) {
    return Uint8Array.from(raw.match(/.{2}/g) ?? [], part => Number.parseInt(part, 16));
  }
  const normalized = raw.replace(/-/g, "+").replace(/_/g, "/");
  const binary = atob(normalized);
  return Uint8Array.from(binary, char => char.charCodeAt(0));
}

function constantTimeEqual(left, right) {
  const a = encoder.encode(left);
  const b = encoder.encode(right);
  let difference = a.length ^ b.length;
  const length = Math.max(a.length, b.length);
  for (let index = 0; index < length; index += 1) {
    difference |= (a[index] ?? 0) ^ (b[index] ?? 0);
  }
  return difference === 0;
}

export async function verifyBriCallback(request, env, now = Date.now()) {
  const signingId = env.BRI_CALLBACK_SIGNING_ID;
  const publicKeyPem = env.BRI_CALLBACK_PUBLIC_KEY_PEM;
  const callbackToken = env.BRI_CALLBACK_BEARER_TOKEN;
  const signature = request.headers.get("X-SIGNATURE");
  const timestamp = request.headers.get("X-TIMESTAMP");
  const authorization = request.headers.get("Authorization");

  if (!signingId || !publicKeyPem || !callbackToken) {
    return { ok: false, reason: "CALLBACK_VERIFIER_NOT_CONFIGURED" };
  }
  if (!authorization?.startsWith("Bearer ") ||
      !constantTimeEqual(authorization.slice(7), callbackToken)) {
    return { ok: false, reason: "INVALID_CALLBACK_AUTH" };
  }
  const timestampMs = Date.parse(timestamp ?? "");
  if (!Number.isFinite(timestampMs) || Math.abs(now - timestampMs) > 300_000) {
    return { ok: false, reason: "STALE_CALLBACK_TIMESTAMP" };
  }
  if (!signature) return { ok: false, reason: "MISSING_CALLBACK_SIGNATURE" };

  try {
    const key = await crypto.subtle.importKey(
      "spki", pemBytes(publicKeyPem),
      { name: "RSASSA-PKCS1-v1_5", hash: "SHA-256" }, false, ["verify"]
    );
    const valid = await crypto.subtle.verify(
      "RSASSA-PKCS1-v1_5", key, decodeSignature(signature),
      encoder.encode(signingId + "|" + timestamp)
    );
    return { ok: valid, reason: valid ? null : "INVALID_CALLBACK_SIGNATURE" };
  } catch {
    return { ok: false, reason: "CALLBACK_SIGNATURE_VALIDATION_ERROR" };
  }
}