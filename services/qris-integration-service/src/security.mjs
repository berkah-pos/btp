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