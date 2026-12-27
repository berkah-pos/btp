export const REPOSITORY = "berkah-pos/btp";
export const ANDROID_CI_WORKFLOW = "Android CI";
export const ANDROID_CI_WORKFLOW_ID = 432452966;
export const DEFAULT_MODEL_ID = "@cf/google/gemma-4-26b-a4b-it";
export const MAX_FAILED_JOBS = 3;
export const MAX_LOG_DOWNLOAD_BYTES = 256 * 1024;
export const MAX_LOG_CONTEXT_BYTES = 24 * 1024;
export const MAX_ANALYSIS_CONTEXT_BYTES = 48 * 1024;
export const MAX_PROCESSING_ATTEMPTS = 2;

const CLASSIFICATIONS = new Set([
  "ANDROID_BUILD",
  "KOTLIN_COMPILATION",
  "UNIT_OR_INSTRUMENTATION_TEST",
  "ANDROID_LINT",
  "GRADLE_DEPENDENCY",
  "GITHUB_ACTIONS_INFRASTRUCTURE",
  "WORKFLOW_CONFIGURATION",
  "UNKNOWN"
]);
const CONFIDENCE = new Set(["low", "medium", "high"]);

export function constantTimeEqual(left, right) {
  const a = new TextEncoder().encode(String(left));
  const b = new TextEncoder().encode(String(right));
  let mismatch = a.length ^ b.length;
  const length = Math.max(a.length, b.length);
  for (let i = 0; i < length; i += 1) mismatch |= (a[i] || 0) ^ (b[i] || 0);
  return mismatch === 0;
}

export async function verifyWebhookSignature(rawBody, header, secret) {
  if (!(rawBody instanceof ArrayBuffer) || typeof secret !== "string" || secret.length < 32) return false;
  const match = /^sha256=([a-f0-9]{64})$/i.exec(String(header || ""));
  if (!match) return false;
  const key = await crypto.subtle.importKey(
    "raw",
    new TextEncoder().encode(secret),
    { name: "HMAC", hash: "SHA-256" },
    false,
    ["sign"]
  );
  const signature = await crypto.subtle.sign("HMAC", key, rawBody);
  let expected = "";
  for (const byte of new Uint8Array(signature)) expected += byte.toString(16).padStart(2, "0");
  return constantTimeEqual(expected, match[1].toLowerCase());
}

export function isEligibleRun(run) {
  return Boolean(
    run &&
    run.name === ANDROID_CI_WORKFLOW &&
    run.workflow_id === ANDROID_CI_WORKFLOW_ID &&
    run.repository?.full_name === REPOSITORY &&
    run.head_repository?.full_name === REPOSITORY &&
    run.event === "pull_request" &&
    run.conclusion === "failure" &&
    /^[a-f0-9]{40}$/i.test(run.head_sha || "") &&
    Number.isSafeInteger(run.id) && run.id > 0 &&
    Number.isSafeInteger(run.run_attempt) && run.run_attempt > 0 &&
    Array.isArray(run.pull_requests) &&
    run.pull_requests.length === 1 &&
    Number.isSafeInteger(run.pull_requests[0]?.number) &&
    run.pull_requests[0].number > 0
  );
}

export function isEligiblePullRequest(pr, run) {
  return Boolean(
    pr &&
    run &&
    pr.state === "open" &&
    pr.merged_at == null &&
    pr.base?.ref === "main" &&
    pr.base?.repo?.full_name === REPOSITORY &&
    pr.head?.repo?.full_name === REPOSITORY &&
    typeof pr.head?.ref === "string" &&
    pr.head.ref.length > 0 &&
    pr.head.ref !== "main" &&
    pr.head.sha === run.head_sha &&
    pr.number === run.pull_requests?.[0]?.number
  );
}

export function selectFailedJobs(jobs, limit = MAX_FAILED_JOBS) {
  if (!Array.isArray(jobs) || !Number.isInteger(limit) || limit < 1) return [];
  return jobs
    .filter((job) => job && job.conclusion === "failure" && Number.isSafeInteger(job.id) && job.id > 0)
    .slice(0, Math.min(limit, MAX_FAILED_JOBS))
    .map((job) => ({ id: job.id, name: String(job.name || "Unnamed failed job").slice(0, 120) }));
}

export function capUtf8Tail(value, maxBytes) {
  const bytes = new TextEncoder().encode(String(value ?? ""));
  return new TextDecoder().decode(bytes.subarray(Math.max(0, bytes.length - Math.max(0, maxBytes))));
}

export async function readCappedLog(response, maxDownloadBytes = MAX_LOG_DOWNLOAD_BYTES) {
  if (!response?.body) throw new Error("LOG_BODY_UNAVAILABLE");
  const reader = response.body.getReader();
  const chunks = [];
  let total = 0;
  try {
    while (total < maxDownloadBytes) {
      const part = await reader.read();
      if (part.done) break;
      const remaining = maxDownloadBytes - total;
      const accepted = part.value.subarray(0, Math.min(part.value.byteLength, remaining));
      chunks.push(accepted);
      total += accepted.byteLength;
      if (accepted.byteLength < part.value.byteLength || total >= maxDownloadBytes) {
        await reader.cancel();
        break;
      }
    }
  } finally {
    try { reader.releaseLock(); } catch { /* stream already released */ }
  }
  const size = chunks.reduce((sum, chunk) => sum + chunk.byteLength, 0);
  const joined = new Uint8Array(size);
  let offset = 0;
  for (const chunk of chunks) {
    joined.set(chunk, offset);
    offset += chunk.byteLength;
  }
  return capUtf8Tail(new TextDecoder().decode(joined), MAX_LOG_CONTEXT_BYTES);
}

export function sanitizeLog(value) {
  return String(value ?? "")
    .replace(/\u001b\[[0-?]*[ -/]*[@-~]/g, "")
    .replace(/-----BEGIN [A-Z ]*PRIVATE KEY-----[\s\S]*?-----END [A-Z ]*PRIVATE KEY-----/g, "[REDACTED_PRIVATE_KEY]")
    .replace(/(Bearer\s+)[A-Za-z0-9._~+/-]+=*/gi, "$1[REDACTED]")
    .replace(/\bgh[pousr]_[A-Za-z0-9]{20,}\b/g, "[REDACTED_GITHUB_TOKEN]")
    .replace(/\bgithub_pat_[A-Za-z0-9_]{20,}\b/g, "[REDACTED_GITHUB_TOKEN]")
    .replace(/\bAKIA[0-9A-Z]{16}\b/g, "[REDACTED_AWS_KEY]")
    .replace(/\bsk-[A-Za-z0-9_-]{20,}\b/g, "[REDACTED_API_KEY]")
    .replace(/((?:api[_-]?key|token|secret|password|passwd|private[_-]?key|client[_-]?secret|webhook[_-]?secret)\s*[=:]\s*)\S+/gi, "$1[REDACTED]")
    .replace(/https?:\/\/[^/@:\s]+:[^/@\s]+@/gi, "https://[REDACTED]@");
}

export function sanitizeCommentText(value, maxLength = 240) {
  return sanitizeLog(String(value ?? ""))
    .replace(/[\u0000-\u001f\u007f]/g, " ")
    .replace(/https?:\/\/\S+/gi, "[link omitted]")
    .replace(/@([A-Za-z0-9-]+)/g, "＠$1")
    .replace(/[<>\[\]()]/g, "")
    .replace(/\u0060/g, "")
    .replace(/[*_]/g, "")
    .replace(/\s+/g, " ")
    .trim()
    .slice(0, maxLength);
}

export function validateDiagnosis(value) {
  if (!value || typeof value !== "object" || Array.isArray(value)) return null;
  const keys = Object.keys(value).sort();
  const expected = ["classification", "confidence", "evidence", "likely_cause", "next_steps", "summary"].sort();
  if (keys.length !== expected.length || keys.some((key, index) => key !== expected[index])) return null;
  if (!CLASSIFICATIONS.has(value.classification) || !CONFIDENCE.has(value.confidence)) return null;
  if (typeof value.summary !== "string" || typeof value.likely_cause !== "string") return null;
  if (!Array.isArray(value.evidence) || !Array.isArray(value.next_steps)) return null;
  if (value.evidence.length > 3 || value.next_steps.length > 3) return null;
  if (!value.evidence.every((item) => typeof item === "string")) return null;
  if (!value.next_steps.every((item) => typeof item === "string")) return null;
  const summary = sanitizeCommentText(value.summary, 280);
  const likelyCause = sanitizeCommentText(value.likely_cause, 420);
  if (!summary || !likelyCause) return null;
  return {
    classification: value.classification,
    confidence: value.confidence,
    summary,
    likelyCause,
    evidence: value.evidence.map((item) => sanitizeCommentText(item, 220)).filter(Boolean),
    nextSteps: value.next_steps.map((item) => sanitizeCommentText(item, 220)).filter(Boolean)
  };
}

export function parseDiagnosisResponse(responseText) {
  if (typeof responseText !== "string" || responseText.length > 20_000) return null;
  try {
    return validateDiagnosis(JSON.parse(responseText.trim()));
  } catch {
    return null;
  }
}

export function makeRunKey(runId, attempt) {
  if (!Number.isSafeInteger(runId) || runId <= 0 || !Number.isSafeInteger(attempt) || attempt <= 0) {
    throw new Error("INVALID_RUN_KEY");
  }
  return "run:" + runId + ":" + attempt;
}

export function decideClaim(existing, now, dailyUsed, dailyLimit, maxAttempts = MAX_PROCESSING_ATTEMPTS) {
  if (existing && (existing.status === "completed" || existing.status === "ignored")) {
    return { claimed: false, reason: "already_finished" };
  }
  if (existing && Number(existing.leaseUntil || 0) > now) {
    return { claimed: false, reason: "already_processing" };
  }
  const attempts = Number(existing?.attempts || 0);
  if (attempts >= maxAttempts) return { claimed: false, reason: "attempt_limit" };
  if (dailyUsed >= dailyLimit) return { claimed: false, reason: "daily_limit" };
  return { claimed: true, attempts: attempts + 1 };
}

export function buildComment({ prNumber, run, failedJobs, diagnosis }) {
  if (!Number.isSafeInteger(prNumber) || !run || !diagnosis) throw new Error("INVALID_COMMENT_INPUT");
  const marker = "<!-- btp-android-pr-diagnosis run:" + run.id + " attempt:" + run.run_attempt + " -->";
  const jobLines = (failedJobs || []).slice(0, MAX_FAILED_JOBS).map((job) =>
    "- " + sanitizeCommentText(job.name, 100) + " — [job logs](https://github.com/" + REPOSITORY + "/actions/runs/" + run.id + "/job/" + job.id + ")"
  );
  const evidenceLines = diagnosis.evidence.length
    ? diagnosis.evidence.map((item) => "- " + item)
    : ["- Bukti yang tersedia belum cukup untuk menyimpulkan akar masalah."];
  const nextLines = diagnosis.nextSteps.length
    ? diagnosis.nextSteps.map((item) => "- " + item)
    : ["- Periksa failed step dan lakukan koreksi manual sebelum menjalankan validasi normal."];
  return [
    marker,
    "## Android CI — diagnosis kegagalan (read-only)",
    "",
    "- PR: #" + prNumber,
    "- Workflow run: [#" + run.id + "](https://github.com/" + REPOSITORY + "/actions/runs/" + run.id + ")",
    "- Attempt: " + run.run_attempt,
    "- Head SHA: " + run.head_sha,
    "- Kategori: " + diagnosis.classification,
    "- Confidence: " + diagnosis.confidence,
    "",
    "**Ringkasan**",
    diagnosis.summary,
    "",
    "**Kemungkinan penyebab**",
    diagnosis.likelyCause,
    "",
    "**Failed jobs yang diperiksa**",
    ...jobLines,
    "",
    "**Indikasi dari log (diringkas; bukan kutipan mentah)**",
    ...evidenceLines,
    "",
    "**Langkah pemeriksaan berikutnya**",
    ...nextLines,
    "",
    "> Triage AI berbasis log terbatas dapat keliru. Verifikasi bukti sebelum mengubah kode. Agent ini tidak membaca source diff dan tidak membuat patch, commit, branch, perubahan setting, atau merge."
  ].join("\n").slice(0, 5_500);
}
