import test from "node:test";
import assert from "node:assert/strict";
import { readFile } from "node:fs/promises";
import {
  ANDROID_CI_WORKFLOW_ID, REPOSITORY, buildComment, capUtf8Tail, constantTimeEqual, decideClaim,
  isEligiblePullRequest, isEligibleRun, makeRunKey, parseDiagnosisResponse,
  readCappedLog, sanitizeCommentText, sanitizeLog, selectFailedJobs,
  verifyWebhookSignature
} from "../src/lib.mjs";

function makeRun(overrides = {}) {
  return {
    id: 987654321,
    name: "Android CI",
    workflow_id: ANDROID_CI_WORKFLOW_ID,
    run_attempt: 1,
    event: "pull_request",
    conclusion: "failure",
    head_sha: "a".repeat(40),
    repository: { full_name: REPOSITORY },
    head_repository: { full_name: REPOSITORY },
    pull_requests: [{ number: 42 }],
    ...overrides
  };
}

function makePullRequest(overrides = {}) {
  return {
    number: 42,
    state: "open",
    merged_at: null,
    base: { ref: "main", repo: { full_name: REPOSITORY } },
    head: { ref: "feature/ui-fix", sha: "a".repeat(40), repo: { full_name: REPOSITORY } },
    ...overrides
  };
}

test("GitHub webhook HMAC accepts the correct SHA-256 signature and rejects tampering", async () => {
  const body = new TextEncoder().encode("workflow_run payload").buffer;
  const secret = "a".repeat(48);
  const key = await crypto.subtle.importKey(
    "raw", new TextEncoder().encode(secret), { name: "HMAC", hash: "SHA-256" }, false, ["sign"]
  );
  const signature = await crypto.subtle.sign("HMAC", key, body);
  const hex = Array.from(new Uint8Array(signature), (byte) => byte.toString(16).padStart(2, "0")).join("");
  assert.equal(await verifyWebhookSignature(body, "sha256=" + hex, secret), true);
  assert.equal(await verifyWebhookSignature(body, "sha256=" + "0".repeat(64), secret), false);
  assert.equal(await verifyWebhookSignature(body, "sha1=" + hex, secret), false);
  assert.equal(await verifyWebhookSignature(body, "sha256=" + hex, "short"), false);
});

test("constant-time comparison rejects mismatched values and lengths", () => {
  assert.equal(constantTimeEqual("same", "same"), true);
  assert.equal(constantTimeEqual("same", "sane"), false);
  assert.equal(constantTimeEqual("same", "same!"), false);
});

test("only failed Android CI runs from same-repository PRs are eligible", () => {
  assert.equal(isEligibleRun(makeRun()), true);
  assert.equal(isEligibleRun(makeRun({ conclusion: "success" })), false);
  assert.equal(isEligibleRun(makeRun({ event: "push" })), false);
  assert.equal(isEligibleRun(makeRun({ name: "Dependency Verification" })), false);
  assert.equal(ANDROID_CI_WORKFLOW_ID, 432452966);
  assert.equal(isEligibleRun(makeRun({ workflow_id: 432452967 })), false);
  assert.equal(isEligibleRun(makeRun({ workflow_id: undefined })), false);
  assert.equal(isEligibleRun(makeRun({ head_repository: { full_name: "someone/fork" } })), false);
  assert.equal(isEligibleRun(makeRun({ pull_requests: [{ number: 1 }, { number: 2 }] })), false);
  assert.equal(isEligibleRun(makeRun({ head_sha: "not-a-sha" })), false);
});

test("PR validation rejects closed, forked, non-main-base, and stale-head pull requests", () => {
  const run = makeRun();
  assert.equal(isEligiblePullRequest(makePullRequest(), run), true);
  assert.equal(isEligiblePullRequest(makePullRequest({ state: "closed" }), run), false);
  assert.equal(isEligiblePullRequest(makePullRequest({
    head: { ref: "feature", sha: run.head_sha, repo: { full_name: "someone/fork" } }
  }), run), false);
  assert.equal(isEligiblePullRequest(makePullRequest({
    base: { ref: "release", repo: { full_name: REPOSITORY } }
  }), run), false);
  assert.equal(isEligiblePullRequest(makePullRequest({
    head: { ref: "feature", sha: "b".repeat(40), repo: { full_name: REPOSITORY } }
  }), run), false);
});

test("failed job selection is capped and excludes non-failing jobs", () => {
  const jobs = [
    { id: 1, name: "success", conclusion: "success" },
    { id: 2, name: "failure-1", conclusion: "failure" },
    { id: 3, name: "failure-2", conclusion: "failure" },
    { id: 4, name: "failure-3", conclusion: "failure" },
    { id: 5, name: "failure-4", conclusion: "failure" }
  ];
  assert.deepEqual(selectFailedJobs(jobs).map((job) => job.id), [2, 3, 4]);
});

test("log reading enforces a byte cap and returns a bounded tail", async () => {
  const captured = await readCappedLog(new Response("x".repeat(120)), 64);
  assert.equal(new TextEncoder().encode(captured).byteLength, 64);
  assert.equal(capUtf8Tail("abcdef", 3), "def");
});

test("log sanitizer removes common credentials and private-key material", () => {
  const sample = [
    "Authorization: Bearer abcdef0123456789",
    "GITHUB_TOKEN=ghp_" + "A".repeat(36),
    "OPENAI_API_KEY=sk-" + "B".repeat(40),
    "AWS_ACCESS_KEY_ID=AKIA1234567890ABCDEF",
    "-----BEGIN PRIVATE KEY-----",
    "private-key-body",
    "-----END PRIVATE KEY-----"
  ].join("\n");
  const clean = sanitizeLog(sample);
  assert.doesNotMatch(clean, /abcdef0123456789/);
  assert.doesNotMatch(clean, /ghp_A{36}/);
  assert.doesNotMatch(clean, /sk-B{40}/);
  assert.doesNotMatch(clean, /AKIA1234567890ABCDEF/);
  assert.doesNotMatch(clean, /private-key-body/);
});

test("model output is strict-schema validated and comment text is neutralized", () => {
  const diagnosis = parseDiagnosisResponse(JSON.stringify({
    classification: "KOTLIN_COMPILATION",
    confidence: "medium",
    summary: "Compilation failed; @maintainer check https://example.test/log",
    likely_cause: "A type mismatch is reported.",
    evidence: ["Compiler reported an unresolved reference."],
    next_steps: ["Inspect the named source location and verify the intended API."]
  }));
  assert.ok(diagnosis);
  assert.match(diagnosis.summary, /＠maintainer/);
  assert.doesNotMatch(diagnosis.summary, /https:/);
  assert.equal(parseDiagnosisResponse("not-json"), null);
  assert.equal(parseDiagnosisResponse(JSON.stringify({
    classification: "UNKNOWN",
    confidence: "high",
    summary: "Summary",
    likely_cause: "Cause",
    evidence: [],
    next_steps: [],
    patch: "unexpected extra field"
  })), null);
});

test("comment builder includes run identity and never includes raw logs", () => {
  const run = makeRun();
  const diagnosis = {
    classification: "ANDROID_BUILD",
    confidence: "low",
    summary: "Gradle task failed.",
    likelyCause: "A dependency resolution error is likely.",
    evidence: ["Dependency metadata task returned an error."],
    nextSteps: ["Review the failed Gradle task and repository configuration."]
  };
  const comment = buildComment({
    prNumber: 42,
    run,
    failedJobs: [{ id: 555, name: "quality" }],
    diagnosis
  });
  assert.match(comment, /btp-android-pr-diagnosis run:987654321 attempt:1/);
  assert.match(comment, /actions\/runs\/987654321/);
  assert.match(comment, /read-only/);
  assert.doesNotMatch(comment, /raw-secret-value/);
});

test("deduplication keys and claim decisions enforce idempotency, retry and daily limits", () => {
  assert.equal(makeRunKey(123, 2), "run:123:2");
  assert.throws(() => makeRunKey(0, 1), /INVALID_RUN_KEY/);
  assert.deepEqual(decideClaim(null, 100, 0, 3), { claimed: true, attempts: 1 });
  assert.deepEqual(decideClaim({ status: "processing", attempts: 1, leaseUntil: 200 }, 100, 0, 3), {
    claimed: false, reason: "already_processing"
  });
  assert.deepEqual(decideClaim({ status: "completed", attempts: 1, leaseUntil: 0 }, 300, 0, 3), {
    claimed: false, reason: "already_finished"
  });
  assert.deepEqual(decideClaim({ status: "failed", attempts: 2, leaseUntil: 0 }, 300, 0, 3), {
    claimed: false, reason: "attempt_limit"
  });
  assert.deepEqual(decideClaim(null, 300, 3, 3), { claimed: false, reason: "daily_limit" });
});

test("Worker repair writes are bounded to validated PR-branch commits and never merge", async () => {
  const source = await readFile(new URL("../src/index.mjs", import.meta.url), "utf8");
  const repair = await readFile(new URL("../src/repair.mjs", import.meta.url), "utf8");
  const policy = await readFile(new URL("../src/repair-policy.mjs", import.meta.url), "utf8");

  assert.match(source, /REPAIR_ENABLED/);
  assert.match(repair, /parseRepairPlan/);
  assert.match(repair, /\/pulls\//);
  assert.match(repair, /\/git\/blobs/);
  assert.match(repair, /\/git\/trees/);
  assert.match(repair, /\/git\/commits/);
  assert.match(repair, /\/git\/refs\//);
  assert.match(repair, /force:\s*false/);
  assert.match(repair, /latestPr\.head\?\.sha !== run\.head_sha/);
  assert.match(repair, /latestRef\.object\?\.sha !== run\.head_sha/);
  assert.match(policy, /MAX_REPAIR_FILES/);
  assert.match(policy, /isRepairablePath/);
  assert.match(policy, /BLOCKED_PATH_SEGMENTS/);
  assert.doesNotMatch(repair, /git\\s+push|mergePullRequest|createPullRequest|updatePullRequest/i);
  assert.doesNotMatch(repair, /\/git\/refs\/heads\/main/i);
});

test("comment sanitizer suppresses mentions, links and Markdown control characters", () => {
  const safe = sanitizeCommentText("@owner [click](https://example.test) **bold** <tag>");
  assert.doesNotMatch(safe, /@owner|https:|<tag>|\*\*/);
  assert.match(safe, /＠owner/);
  const withCredential = sanitizeCommentText("diagnostic says GITHUB_TOKEN=ghp_" + "A".repeat(36));
  assert.doesNotMatch(withCredential, /ghp_A{36}/);
  assert.match(withCredential, /REDACTED/);
});
