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

test("does not permit deletion of an existing test file", () => {
  const path = "app/src/test/java/example/CheckoutTest.kt";
  const content = "@Test\nfun checkoutRejectsInvalidTotal() { assertTrue(true) }";
  assert.throws(() => validateAndApplyPatch(proposal([
    { operation: "delete", path },
  ]), new Map([[path, content]])), /may not modify, delete, or rename an existing test file/i);
});

test("does not permit replacing any existing test file", () => {
  const path = "app/src/test/java/example/CheckoutTest.kt";
  const before = [
    "@Test",
    "fun checkoutRejectsInvalidTotal() {",
    "  assertTrue(true)",
    "  assertEquals(1, 1)",
    "}",
  ].join("\\n");
  const modified = before.replace("assertTrue(true)", "assertTrue(false)");
  assert.throws(() => validateAndApplyPatch(proposal([
    { operation: "replace", path, content: modified },
  ]), new Map([[path, before]])), /may not modify, delete, or rename an existing test file/i);
});

test("rejects changing an existing assertion expectation while keeping the same assertion count", () => {
  const path = "app/src/test/java/example/AutoRepairCanaryTest.kt";
  const before = [
    "@Test",
    "fun stateReportsReady() {",
    '  assertEquals("ready", AutoRepairCanary.state())',
    "}",
  ].join("\n");
  const altered = before.replace('"ready"', '"broken"');
  assert.throws(() => validateAndApplyPatch(proposal([
    { operation: "replace", path, content: altered },
  ]), new Map([[path, before]])), /may not modify, delete, or rename an existing test file/i);
});

test("rejects disabling or isolating an existing test without deleting its identifier", () => {
  const path = "app/src/test/java/example/CheckoutTest.kt";
  const before = "@Test\nfun checkoutRejectsInvalidTotal() { assertTrue(true) }";
  const disabled = before.replace("@Test", "@Test\n@Ignore");
  assert.throws(() => validateAndApplyPatch(proposal([
    { operation: "replace", path, content: disabled },
  ]), new Map([[path, before]])), /may not modify, delete, or rename an existing test file/i);
  const isolated = before.replace("@Test", "@Test\n@Disabled");
  assert.throws(() => validateAndApplyPatch(proposal([
    { operation: "replace", path, content: isolated },
  ]), new Map([[path, before]])), /may not modify, delete, or rename an existing test file/i);
});

test("does not permit renaming an existing test file", () => {
  const oldPath = "app/src/test/java/example/CheckoutTest.kt";
  const newPath = "app/src/test/java/example/CheckoutRegressionTest.kt";
  const content = "@Test\\nfun checkoutRejectsInvalidTotal() { assertTrue(true) }";
  assert.throws(() => validateAndApplyPatch(proposal([
    { operation: "rename", path: oldPath, new_path: newPath },
  ]), new Map([[oldPath, content]])), /may not modify, delete, or rename an existing test file/i);
});

test("rejects replacing a discoverable test source outside conventional test directories", () => {
  const path = "tools/checks/finance-regression.js";
  const before = 'test("finance result stays exact", () => { assert.equal(total, 100); });';
  const changed = 'test("finance result stays exact", () => { assert.equal(total, 0); });';
  assert.throws(() => validateAndApplyPatch(proposal([
    { operation: "replace", path, content: changed },
  ]), new Map([[path, before]])), /may not modify, delete, or rename an existing test file/i);
});

test("recognizes dot-test and dot-spec filenames as immutable existing test files", () => {
  const path = "tools/checks/finance.test.ts";
  const before = "export const marker = true;";
  assert.throws(() => validateAndApplyPatch(proposal([
    { operation: "replace", path, content: "export const marker = false;" },
  ]), new Map([[path, before]])), /may not modify, delete, or rename an existing test file/i);
});

test("allows adding a new test file without changing any existing test file", () => {
  const path = "tools/checks/new-finance.test.ts";
  const content = 'test("new regression", () => { assert.equal(1, 1); });';
  const result = validateAndApplyPatch(proposal([
    { operation: "add", path, content },
  ]), new Map());
  assert.equal(result.files.get(path), content);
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
