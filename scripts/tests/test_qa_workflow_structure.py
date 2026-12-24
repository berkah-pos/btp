import re
import shutil
import subprocess
import unittest
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
WORKFLOW = ROOT / ".github" / "workflows" / "qa-apk.yml"
AVD_SCRIPT = ROOT / ".github" / "scripts" / "qa-create-and-boot-emulator.sh"
DIAGNOSTICS_SCRIPT = ROOT / ".github" / "scripts" / "qa-capture-failure-diagnostics.sh"


class QaWorkflowStructureTests(unittest.TestCase):
    def setUp(self):
        self.workflow = WORKFLOW.read_text(encoding="utf-8")

    def test_manual_dispatch_trigger_and_input_are_present_once(self):
        self.assertEqual(len(re.findall(r"(?m)^  workflow_dispatch:$", self.workflow)), 1)
        self.assertIn("      clean_install_only:", self.workflow)
        self.assertIn("        required: true", self.workflow)
        self.assertIn("        type: boolean", self.workflow)
        self.assertIn("        default: false", self.workflow)

    def test_qa_steps_are_unique_and_keep_required_execution_order(self):
        names = re.findall(r"(?m)^      - name: (.+)$", self.workflow)
        required = [
            "Create and boot Android 10 clean emulator",
            "Test clean installation and first launch only",
            "Write QA clean-install guide",
            "Capture clean-install diagnostics on failure",
            "Upload clean-install failure diagnostics",
            "Upload verified QA Preview APK",
        ]
        for name in required:
            with self.subTest(step=name):
                self.assertEqual(names.count(name), 1)
        positions = [names.index(name) for name in required]
        self.assertEqual(positions, sorted(positions))

    def test_long_emulator_scripts_are_externalized(self):
        self.assertIn(
            "run: bash .github/scripts/qa-create-and-boot-emulator.sh",
            self.workflow,
        )
        self.assertIn(
            "run: bash .github/scripts/qa-capture-failure-diagnostics.sh",
            self.workflow,
        )
        self.assertTrue(AVD_SCRIPT.is_file())
        self.assertTrue(DIAGNOSTICS_SCRIPT.is_file())

    def test_install_step_receives_qa_version_code(self):
        marker = "      - name: Test clean installation and first launch only"
        start = self.workflow.index(marker)
        next_step = self.workflow.find("\n      - name:", start + len(marker))
        block = self.workflow[start:next_step if next_step >= 0 else len(self.workflow)]
        self.assertIn("QA_VERSION_CODE: ${{ steps.qa-version.outputs.version_code }}", block)

    def test_no_stray_fragment_from_emulator_until_loop(self):
        self.assertNotRegex(self.workflow, r"(?m)^\s*;\s*do\s*$")
        self.assertNotRegex(
            self.workflow,
            r"(?m)^\s*until adb devices.*\n      - name:",
        )

    @unittest.skipUnless(shutil.which("bash"), "bash is required for shell syntax checks")
    def test_qa_helper_scripts_have_valid_bash_syntax(self):
        for script in (AVD_SCRIPT, DIAGNOSTICS_SCRIPT):
            with self.subTest(script=script.name):
                result = subprocess.run(
                    ["bash", "-n", str(script)],
                    check=False,
                    capture_output=True,
                    text=True,
                )
                self.assertEqual(result.returncode, 0, result.stderr)


if __name__ == "__main__":
    unittest.main()
