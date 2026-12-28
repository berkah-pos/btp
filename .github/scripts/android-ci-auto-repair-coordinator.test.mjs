import test from "node:test";
import assert from "node:assert/strict";
import {
  validateUpstream, validatePR, splitTextLossless, matchesRun, createSessionId,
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
