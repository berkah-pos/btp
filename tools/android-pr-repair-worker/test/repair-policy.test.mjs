import test from "node:test";
import assert from "node:assert/strict";
import {
  MAX_REPAIR_COMMITS,
  countLeadingRepairCommits,
  isRepairablePath,
  parseRepairPlan
} from "../src/repair-policy.mjs";

const safePath = "app/src/main/java/id/berkahtigaputeri/basicpos/ui/settings/SettingsScreen.kt";
const safeLayout = "app/src/main/res/layout/screen_settings.xml";

test("repair path policy permits only existing low-risk UI Kotlin and layout XML paths", () => {
  assert.equal(isRepairablePath(safePath), true);
  assert.equal(isRepairablePath(safeLayout), true);
  for (const path of [
    "app/src/main/java/id/example/domain/Checkout.kt",
    "app/src/main/java/id/example/ui/cashier/CashierScreen.kt",
    "app/src/main/java/id/example/ui/qris/QrisScreen.kt",
    "app/src/main/java/id/example/ui/dashboard/DashboardScreen.kt",
    "app/src/main/java/id/example/ui/SettingsViewModel.kt",
    "app/src/main/java/id/example/ui/SettingsRepository.kt",
    "app/src/test/java/id/example/ui/Foo.kt",
    "app/src/main/res/values/strings.xml",
    "app/src/main/res/layout/payment.xml",
    "app/src/main/res/layout/screen_payments.xml",
    "app/src/main/java/id/example/ui/components/PaymentBadge.kt",
    ".github/workflows/ci.yml",
    "gradle/libs.versions.toml",
    "app/src/main/java/id/example/ui/../../README.md",
    "/app/src/main/java/id/example/ui/Foo.kt",
    "app/src/main/java/id/example/ui/Foo\\Bar.kt",
    "app/src/main/java/id/example/ui/Foo.sh"
  ]) {
    assert.equal(isRepairablePath(path), false, path);
  }
});

test("repair plan accepts only changed contents for allowlisted existing files", () => {
  const result = parseRepairPlan(JSON.stringify({
    summary: "Fix a UI label nullability issue.",
    changes: [{ path: safePath, content: "package id.example.ui\n\nfun settingsLabel() = \"Settings\"\n" }]
  }), [{ path: safePath, content: "package id.example.ui\nfun settingsLabel() = \"Old\"\n" }]);

  assert.equal(result.ok, true);
  assert.equal(result.changes.length, 1);
  assert.equal(result.changes[0].path, safePath);
});

test("repair plan rejects new, sensitive, duplicate, and unprovided files", () => {
  const available = [{ path: safePath, content: "old\n" }];
  const plans = [
    { summary: "x", changes: [{ path: "app/src/main/java/id/example/ui/New.kt", content: "new\n" }] },
    { summary: "x", changes: [{ path: "app/src/main/java/id/example/ui/cashier/CashierScreen.kt", content: "new\n" }] },
    { summary: "x", changes: [{ path: safePath, content: "new\n" }, { path: safePath, content: "newer\n" }] },
    { summary: "x", changes: [{ path: safePath, content: "old\n" }] }
  ];

  for (const plan of plans) {
    assert.equal(parseRepairPlan(JSON.stringify(plan), available).ok, false);
  }
});

test("repair plan rejects extra fields, NUL content, and oversized output", () => {
  const available = [{ path: safePath, content: "old\n" }];
  assert.equal(parseRepairPlan(JSON.stringify({
    summary: "x",
    patch: "ignored",
    changes: [{ path: safePath, content: "new\n" }]
  }), available).reason, "unexpected_response_fields");

  assert.equal(parseRepairPlan(JSON.stringify({
    summary: "x",
    changes: [{ path: safePath, content: "bad\u0000text" }]
  }), available).reason, "invalid_content");

  assert.equal(parseRepairPlan(JSON.stringify({
    summary: "x",
    changes: [{ path: safePath, content: "x".repeat(33 * 1024) }]
  }), available).reason, "file_size_limit");
});

test("repair commit budget counts only consecutive leading agent commits", () => {
  assert.equal(MAX_REPAIR_COMMITS, 2);
  assert.equal(countLeadingRepairCommits([
    "BTP-AI-REPAIR: first",
    "BTP-AI-REPAIR: second",
    "Human: follow-up"
  ]), 2);
  assert.equal(countLeadingRepairCommits([
    "Human: follow-up",
    "BTP-AI-REPAIR: older"
  ]), 0);
});
