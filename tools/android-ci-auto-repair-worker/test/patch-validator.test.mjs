import test from "node:test";
import assert from "node:assert/strict";
import { validateAndApplyPatch, countAssertions } from "../src/patch-validator.mjs";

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

test("rejects changing an existing test expectation even when assertion count is unchanged", () => {
  const path = "app/src/test/java/example/CheckoutTest.kt";
  const before = "@Test\nfun checkoutRejectsInvalidTotal() { assertEquals(10, 10) }";
  const changedExpectation = "@Test\nfun checkoutRejectsInvalidTotal() { assertEquals(0, 10) }";
  assert.equal(countAssertions(before), countAssertions(changedExpectation));
  assert.throws(() => validateAndApplyPatch(proposal([
    { operation: "replace", path, content: changedExpectation },
  ]), new Map([[path, before]])), /may not modify, delete, or rename an existing test file/i);
});

test("allows adding a new test file while preserving all existing test files", () => {
  const path = "app/src/test/java/example/NewCheckoutTest.kt";
  const content = "@Test\nfun checkoutRejectsInvalidTotal() { assertTrue(true) }";
  const result = validateAndApplyPatch(proposal([
    { operation: "add", path, content },
  ]), new Map());
  assert.equal(result.files.get(path), content);
});

test("does not permit renaming an existing test file", () => {
  const oldPath = "app/src/test/java/example/CheckoutTest.kt";
  const newPath = "app/src/test/java/example/CheckoutRegressionTest.kt";
  const content = "@Test\nfun checkoutRejectsInvalidTotal() { assertTrue(true) }";
  assert.throws(() => validateAndApplyPatch(proposal([
    { operation: "rename", path: oldPath, new_path: newPath },
  ]), new Map([[oldPath, content]])), /may not modify, delete, or rename an existing test file/i);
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


test("protects test functions even when their source path is outside conventional test directories", () => {
  const path = "app/src/main/java/example/MigrationGate.kt";
  const before = [
    "import org.junit.Test",
    "class MigrationGate {",
    "  @Test",
    "  fun migrationKeepsRows() { assertEquals(1, rowCount()) }",
    "}",
  ].join("\n");
  const weakened = before.replace("assertEquals(1, rowCount())", "assertEquals(0, rowCount())");
  assert.equal(countAssertions(before), countAssertions(weakened));
  assert.throws(() => validateAndApplyPatch(proposal([
    { operation: "replace", path, content: weakened },
  ]), new Map([[path, before]])), /may not modify, delete, or rename an existing test file/i);
});


test("protects test functions even when their source path is outside conventional test directories", () => {
  const path = "app/src/main/java/example/MigrationGate.kt";
  const before = [
    "import org.junit.Test",
    "class MigrationGate {",
    "  @Test",
    "  fun migrationKeepsRows() { assertEquals(1, rowCount()) }",
    "}",
  ].join("\n");
  const weakened = before.replace("assertEquals(1, rowCount())", "assertEquals(0, rowCount())");
  assert.equal(countAssertions(before), countAssertions(weakened));
  assert.throws(() => validateAndApplyPatch(proposal([
    { operation: "replace", path, content: weakened },
  ]), new Map([[path, before]])), /may not modify, delete, or rename an existing test file/i);
});
