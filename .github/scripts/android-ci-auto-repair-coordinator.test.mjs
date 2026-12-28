import test from "node:test";
import assert from "node:assert/strict";
import { readFileSync } from "node:fs";
import {
  validateUpstream, validatePR, splitTextLossless, matchesRun, createSessionId,
  assertEnabled, isRepairEnabled, validateAttestation, ATTESTATION_MAX_AGE_MS,
  classifyWorkflowOutcomes, formatLogEvidence, measureModelInputBytes,
} from "./android-ci-auto-repair-coordinator.mjs";

const sha = "a".repeat(40);
const pull = () => ({
  number: 73,
  state: "open",
  base: { ref: "main", repo: { full_name: "berkah-pos/btp" } },
  head: { ref: "fix/repair-cycle", sha, repo: { full_name: "berkah-pos/btp" } },
});
const event = (workflowId = 432452966, name = "Android CI") => ({
  repository: { full_name: "berkah-pos/btp" },
  workflow_run: {
    id: 9001, run_attempt: 1, event: "pull_request", conclusion: "failure",
    workflow_id: workflowId, name, head_sha: sha, head_branch: "fix/repair-cycle",
    repository: { full_name: "berkah-pos/btp" },
    head_repository: { full_name: "berkah-pos/btp" },
    pull_requests: [{ number: 73 }],
  },
});

test("accepts exact allowlisted Android CI and Room workflow identities", () => {
  assert.equal(validateUpstream(event()).workflow.id, 432452966);
  assert.equal(
    validateUpstream(event(432668438, "POS and Room v1 to v8 Instrumentation Tests")).workflow.id,
    432668438,
  );
});

test("rejects fork, push, successful run and unlisted workflow identity", () => {
  const fork = event();
  fork.workflow_run.head_repository.full_name = "fork-owner/btp";
  assert.throws(() => validateUpstream(fork), /REPOSITORY/);
  const push = event();
  push.workflow_run.event = "push";
  assert.throws(() => validateUpstream(push), /EVENT/);
  const success = event();
  success.workflow_run.conclusion = "success";
  assert.throws(() => validateUpstream(success), /EVENT/);
  assert.throws(() => validateUpstream(event(432452967, "Android CI")), /IDENTITY/);
});

test("requires an open same-repository PR targeting main at exact branch/head", () => {
  assert.equal(validatePR(pull(), { number: 73, branch: "fix/repair-cycle", sha }).number, 73);
  const fork = pull();
  fork.head.repo.full_name = "fork-owner/btp";
  assert.throws(() => validatePR(fork), /INELIGIBLE/);
  const closed = pull();
  closed.state = "closed";
  assert.throws(() => validatePR(closed), /INELIGIBLE/);
  const wrongBase = pull();
  wrongBase.base.ref = "release";
  assert.throws(() => validatePR(wrongBase), /INELIGIBLE/);
  assert.throws(() => validatePR(pull(), { sha: "b".repeat(40) }), /HEAD_CHANGED/);
});

test("repair session identity binds the exact PR, initial head and failed run", () => {
  const id = createSessionId(73, sha, 9001);
  assert.equal(id, "btp-73-" + sha.slice(0, 12) + "-9001");
  assert.equal(createSessionId(73, sha, 9001), id);
  assert.notEqual(createSessionId(74, sha, 9001), id);
  assert.notEqual(createSessionId(73, "b".repeat(40), 9001), id);
  assert.notEqual(createSessionId(73, sha, 9002), id);
  assert.throws(() => createSessionId(73, "bad", 9001), /Invalid/);
});

test("log chunking preserves all long Unicode text without truncation", () => {
  const input = "first line\n" + "λ😀".repeat(2000) + "\nlast line";
  const parts = splitTextLossless(input, 113);
  assert.ok(parts.length > 1);
  assert.equal(parts.join(""), input);
});

test("workflow_dispatch run correlates only to exact same-repository PR branch/head", () => {
  const pr = pull();
  const run = {
    event: "workflow_dispatch", head_sha: sha, head_branch: "fix/repair-cycle",
    repository: { full_name: "berkah-pos/btp" },
    head_repository: { full_name: "berkah-pos/btp" }, pull_requests: [],
  };
  assert.equal(matchesRun(run, pr, sha, "workflow_dispatch"), true);
  assert.equal(matchesRun({ ...run, head_sha: "b".repeat(40) }, pr, sha, "workflow_dispatch"), false);
  assert.equal(matchesRun({ ...run, head_branch: "other" }, pr, sha, "workflow_dispatch"), false);
  assert.equal(matchesRun({ ...run, event: "push" }, pr, sha, "workflow_dispatch"), false);
  assert.equal(matchesRun({ ...run, head_repository: { full_name: "fork-owner/btp" } },
    pr, sha, "workflow_dispatch"), false);
});


test("repair enablement requires both explicit flags", () => {
  assert.equal(isRepairEnabled({}), false);
  assert.throws(() => assertEnabled({}), /REPAIR_DISABLED_BY_DEFAULT/);
  assert.throws(() => assertEnabled({ BTP_ANDROID_CI_AUTO_REPAIR_ENABLED: "true" }), /MAIN_PROTECTION_NOT_VERIFIED/);
  const env = {
    BTP_ANDROID_CI_AUTO_REPAIR_ENABLED: "true",
    BTP_ANDROID_CI_AUTO_REPAIR_PROTECTION_VERIFIED: "true",
  };
  assert.equal(isRepairEnabled(env), true);
  assert.doesNotThrow(() => assertEnabled(env));
});

test("attestation binds both repositories to exact active ruleset identities", () => {
  const now = Date.parse("2026-12-28T13:00:00.000Z");
  const expected = [
    { repository: "berkah-pos/btp", id: 30666344, name: "BERKAH POS - Protect main" },
    { repository: "berkah-pos/Berkahtigaputeri", id: 30667929, name: "BERKAH POS - Protect main" },
  ];
  const record = {
    schema_version: 1, repository: "berkah-pos/btp",
    checked_at: new Date(now).toISOString(), owner: "Andisatriawan",
    evidence_url: "https://github.com/berkah-pos/Berkahtigaputeri/issues/134#issuecomment-8151488206",
    rulesets: expected.map((item) => ({ ...item, bypass_actors_empty: true })),
  };
  assert.deepEqual(validateAttestation(record, expected, now), []);
  assert.ok(validateAttestation({ ...record, rulesets: [record.rulesets[0]] }, expected, now)
    .some((item) => item.startsWith("ATTESTATION_RULESET_MISSING:berkah-pos/Berkahtigaputeri#30667929")));
  assert.ok(validateAttestation({ ...record, rulesets: record.rulesets.map((item) =>
    item.repository === "berkah-pos/Berkahtigaputeri" ? { ...item, id: 99 } : item
  ) }, expected, now).some((item) => item.startsWith("ATTESTATION_RULESET_MISSING:")));
});

test("attestation expires and rejects non-empty bypass claims", () => {
  const now = Date.parse("2026-12-28T13:00:00.000Z");
  const expected = [{ repository: "berkah-pos/btp", id: 30666344, name: "BERKAH POS - Protect main" }];
  const record = {
    schema_version: 1, repository: "berkah-pos/btp",
    checked_at: new Date(now - ATTESTATION_MAX_AGE_MS - 1).toISOString(),
    owner: "Andisatriawan",
    evidence_url: "https://github.com/berkah-pos/Berkahtigaputeri/issues/134#issuecomment-8151488206",
    rulesets: [{ ...expected[0], bypass_actors_empty: true }],
  };
  assert.ok(validateAttestation(record, expected, now).includes("ATTESTATION_STALE"));
  assert.ok(validateAttestation({ ...record, checked_at: new Date(now).toISOString(),
    rulesets: [{ ...record.rulesets[0], bypass_actors_empty: false }] }, expected, now)
    .includes("ATTESTATION_BYPASS_NOT_EMPTY:berkah-pos/btp#30666344"));
});

test("attestation rejects malformed, future, wrong-owner and unrelated evidence", () => {
  const now = Date.parse("2026-12-28T13:00:00.000Z");
  const expected = [{ repository: "berkah-pos/btp", id: 30666344, name: "BERKAH POS - Protect main" }];
  const record = {
    schema_version: 1, repository: "berkah-pos/btp",
    checked_at: new Date(now).toISOString(), owner: "Andisatriawan",
    evidence_url: "https://github.com/berkah-pos/Berkahtigaputeri/issues/134#issuecomment-8151488206",
    rulesets: [{ ...expected[0], bypass_actors_empty: true }],
  };
  assert.deepEqual(validateAttestation(null, expected, now), ["ATTESTATION_UNREADABLE"]);
  assert.ok(validateAttestation({ ...record, checked_at: "not-a-date" }, expected, now)
    .includes("ATTESTATION_TIMESTAMP_INVALID"));
  assert.ok(validateAttestation({ ...record, checked_at: new Date(now + 6 * 60 * 1000).toISOString() }, expected, now)
    .includes("ATTESTATION_TIMESTAMP_IN_FUTURE"));
  assert.ok(validateAttestation({ ...record, owner: "other-user" }, expected, now)
    .includes("ATTESTATION_OWNER_MISMATCH"));
  assert.ok(validateAttestation({ ...record, evidence_url: "https://example.com" }, expected, now)
    .includes("ATTESTATION_EVIDENCE_REFERENCE_INVALID"));
});

test("cancelled workflow runs are separate from failures", () => {
  const result = classifyWorkflowOutcomes([
    { status: "completed", conclusion: "success" },
    { status: "completed", conclusion: "cancelled", id: 10 },
  ]);
  assert.equal(result.failed.length, 0);
  assert.equal(result.cancelled.length, 1);
  assert.equal(result.other.length, 0);
});

test("mixed cancelled and failed runs diagnose only actual failure outcomes", () => {
  const result = classifyWorkflowOutcomes([
    { status: "completed", conclusion: "cancelled", id: 10 },
    { status: "completed", conclusion: "failure", id: 11 },
    { status: "completed", conclusion: "timed_out", id: 12 },
  ]);
  assert.deepEqual(result.failed.map((item) => item.id), [11, 12]);
  assert.deepEqual(result.cancelled.map((item) => item.id), [10]);
});

test("combined log evidence is lossless and marks part boundaries", () => {
  const input = "first line\n" + "λ😀".repeat(2000) + "\nlast line";
  const parts = splitTextLossless(input, 113);
  assert.ok(parts.every((part) => {
    const last = part.charCodeAt(part.length - 1);
    return !(last >= 0xd800 && last <= 0xdbff);
  }));
  const combined = formatLogEvidence(input, 113);
  assert.ok(combined.includes("<<< LOG PART 1/"));
  assert.ok(combined.includes("<<< LOG PART 2/"));
  for (const part of splitTextLossless(input)) assert.ok(combined.includes(part));
});

test("repair source uses defined PR file reader and contains no changedFiles helper", () => {
  const source = readFileSync(new URL("./android-ci-auto-repair-coordinator.mjs", import.meta.url), "utf8");
  assert.match(source, /async function findPRFiles\(/);
  assert.doesNotMatch(source, /\bchangedFiles\s*\(/);
  assert.match(source, /function assertEnabled\(/);
  assert.doesNotMatch(source, /function groupSources\(/);
});


test("model request byte estimator includes exact envelope overhead", () => {
  const payload = { schema_version: 1, repository: { full_name: "berkah-pos/btp" } };
  const expected = Buffer.byteLength(JSON.stringify({
    ...payload, delivery_id: "btp-" + "0".repeat(32), sent_at: 1798453924000,
  }), "utf8");
  assert.equal(measureModelInputBytes(payload), expected);
});
