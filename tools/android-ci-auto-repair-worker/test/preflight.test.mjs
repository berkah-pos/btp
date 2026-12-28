import test from "node:test";
import assert from "node:assert/strict";
import { evaluateRulesets, isDefaultBranchRuleset } from "../../../.github/scripts/android-ci-auto-repair-preflight.mjs";

function ruleset(overrides = {}) {
  return {
    id: 30666344,
    name: "BERKAH POS - Protect main",
    target: "branch",
    enforcement: "active",
    conditions: { ref_name: { include: ["~DEFAULT_BRANCH"], exclude: [] } },
    bypass_actors: [],
    rules: [
      { type: "deletion" },
      { type: "non_fast_forward" },
      { type: "pull_request", parameters: { required_approving_review_count: 0 } },
      {
        type: "required_status_checks",
        parameters: {
          required_status_checks: [
            { context: "BERKAH POS Required CI Gate", integration_id: 15368 },
          ],
        },
      },
    ],
    ...overrides,
  };
}

test("recognizes only default-branch rulesets", () => {
  assert.equal(isDefaultBranchRuleset(ruleset()), true);
  assert.equal(isDefaultBranchRuleset(ruleset({
    conditions: { ref_name: { include: ["refs/heads/release"], exclude: [] } },
  })), false);
});

test("passes when main protections and source-bound aggregate are present", () => {
  const result = evaluateRulesets([ruleset()]);
  assert.equal(result.ready, true);
  assert.deepEqual(result.ruleset_ids, [30666344]);
  assert.deepEqual(result.blockers, []);
});

test("fails closed when required status is absent or source is unbound", () => {
  const noStatus = ruleset({ rules: ruleset().rules.filter((rule) => rule.type !== "required_status_checks") });
  assert.equal(evaluateRulesets([noStatus]).ready, false);

  const unbound = ruleset({
    rules: ruleset().rules.map((rule) => rule.type === "required_status_checks"
      ? { ...rule, parameters: { required_status_checks: [{ context: "BERKAH POS Required CI Gate" }] } }
      : rule),
  });
  assert.equal(evaluateRulesets([unbound]).ready, false);

  const wrongApp = ruleset({
    rules: ruleset().rules.map((rule) => rule.type === "required_status_checks"
      ? { ...rule, parameters: { required_status_checks: [{ context: "BERKAH POS Required CI Gate", integration_id: 1 }] } }
      : rule),
  });
  assert.equal(evaluateRulesets([wrongApp]).ready, false);
});

test("fails closed for missing core rules, disabled rulesets and bypass actors", () => {
  const missingCore = ruleset({ rules: ruleset().rules.filter((rule) => rule.type !== "deletion") });
  assert.equal(evaluateRulesets([missingCore]).ready, false);

  const disabled = ruleset({ enforcement: "disabled" });
  assert.equal(evaluateRulesets([disabled]).ready, false);

  const bypass = ruleset({ bypass_actors: [{ actor_id: 1, actor_type: "Integration", bypass_mode: "always" }] });
  assert.equal(evaluateRulesets([bypass]).ready, false);

  const unknownBypass = ruleset();
  delete unknownBypass.bypass_actors;
  assert.equal(evaluateRulesets([unknownBypass]).ready, false);
});
