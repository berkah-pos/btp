import unittest
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
WORKFLOW = ROOT / ".github" / "workflows" / "android-ci.yml"


class AndroidCiSecurityPolicyTests(unittest.TestCase):
    def setUp(self):
        self.workflow = WORKFLOW.read_text(encoding="utf-8")

    def test_main_ci_runs_security_guard_before_toolchain_or_build_steps(self):
        guard = "      - name: Validate GitHub Actions security policy\n        run: python3 .github/scripts/check-actions-security.py"
        checkout = "      - name: Checkout"
        jdk = "      - name: Set up JDK 17"

        self.assertEqual(self.workflow.count(guard), 1)
        self.assertLess(self.workflow.index(checkout), self.workflow.index(guard))
        self.assertLess(self.workflow.index(guard), self.workflow.index(jdk))

    def test_main_ci_runs_when_security_policy_or_any_workflow_changes(self):
        push = self.workflow.split("  push:\n", 1)[1].split("  pull_request:\n", 1)[0]
        pull_request = self.workflow.split("  pull_request:\n", 1)[1].split("  workflow_dispatch:\n", 1)[0]
        required_paths = (
            '      - "AGENTS.md"',
            '      - ".github/allowed-actions.txt"',
            '      - ".github/scripts/**"',
            '      - ".github/workflows/**"',
        )

        for event, block in (("push", push), ("pull_request", pull_request)):
            for path in required_paths:
                with self.subTest(event=event, path=path):
                    self.assertIn(path, block)


if __name__ == "__main__":
    unittest.main()
