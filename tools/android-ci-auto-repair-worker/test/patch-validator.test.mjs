import test from "node:test";
import assert from "node:assert/strict";
import { validateAndApplyPatch } from "../src/patch-validator.mjs";

function proposal(patch) {
  return {
    schema_version: 1,
    decision: "patch",
    summary: "Correct an implementation defect.",
    diagnosis: "The source has an invalid condition.",
    patch,
    context_requests: [],
    regression_test_plan: ["Retain and extend the relevant regression coverage."],
  };
}

test("supports repository-wide text additions and replacements without a UI allowlist", () => {
  const result = validateAndApplyPatch(proposal([
    { operation: "replace", path: "app/src/main/java/example/Checkout.kt", content: "class Checkout { val valid = true }" },
    { operation: "add", path: ".github/scripts/new-check.py", content: "print('validated')\n" },
  ]), new Map([
    ["app/src/main/java/example/Checkout.kt", "class Checkout { val valid = false }"],
  ]));
  assert.equal(result.files.get("app/src/main/java/example/Checkout.kt"), "class Checkout { val valid = true }");
  assert.equal(result.files.get(".github/scripts/new-check.py"), "print('validated')\n");
});

test("rejects traversal, absolute paths, backslashes and .git paths", () => {
  for (const path of ["../outside", "/etc/passwd", "app\\..\\secret", ".git/config"]) {
    assert.throws(() => validateAndApplyPatch(proposal([
      { operation: "add", path, content: "x" },
    ]), new Map()), /Unsafe|unsafe/);
  }
});

test("rejects duplicate adds and modifications to files absent from validated context", () => {
  assert.throws(() => validateAndApplyPatch(proposal([
    { operation: "add", path: "app/src/New.kt", content: "class New" },
    { operation: "add", path: "app/src/New.kt", content: "class NewAgain" },
  ]), new Map()), /address each source path only once/);
  assert.throws(() => validateAndApplyPatch(proposal([
    { operation: "replace", path: "app/src/Missing.kt", content: "class Missing" },
  ]), new Map()), /missing from validated context/);
});

test("rejects test-file edits even when test names and assertion counts stay unchanged", () => {
  const path = "app/src/test/java/example/CheckoutTest.kt";
  const before = [
    "@Test",
    "fun checkoutRejectsInvalidTotal() {",
    '  assertEquals("ready", checkout.state())',
    "}",
  ].join("\n");
  const weakened = before.replace('"ready"', '"broken"');
  assert.throws(() => validateAndApplyPatch(proposal([
    { operation: "replace", path, content: weakened },
  ]), new Map([[path, before]])), /cannot modify, add, delete, or rename test files/i);
  assert.throws(() => validateAndApplyPatch(proposal([
    { operation: "delete", path },
  ]), new Map([[path, before]])), /cannot modify, add, delete, or rename test files/i);
  assert.throws(() => validateAndApplyPatch(proposal([
    { operation: "rename", path, new_path: "app/src/test/java/example/CheckoutRegressionTest.kt" },
  ]), new Map([[path, before]])), /cannot modify, add, delete, or rename test files/i);
});

test("rejects adding new test files through automated repair", () => {
  assert.throws(() => validateAndApplyPatch(proposal([
    { operation: "add", path: "app/src/test/java/example/BypassTest.kt", content: "@Test\\nfun hidesFailure() {}" },
  ]), new Map()), /cannot modify, add, delete, or rename test files/i);
});

test("rejects binary control bytes", () => {
  assert.throws(() => validateAndApplyPatch(proposal([
    { operation: "add", path: "assets/output.bin", content: "a\u0001b" },
  ]), new Map()), /Non-text control byte/);
});

test("rejects patches that are not an actionable patch decision", () => {
  const value = proposal([]);
  value.decision = "need_context";
  assert.deepEqual(validateAndApplyPatch(value, new Map()).changed_paths, []);
});
