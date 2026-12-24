import subprocess
import sys
import tempfile
import unittest
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
SCRIPT = ROOT / "scripts" / "verify-qa-preview-config.py"
CONFIG = ROOT / "release" / "qa-preview.properties"

VALID = """qa_preview_format_version=1
application_id=id.co.berkahtigaputeri.btp
version_code=1
version_name_suffix=-qa-preview
install_mode=clean_install_only
signing_environment=android-qa
production_version_ledger=not_used
"""


class QaPreviewConfigTests(unittest.TestCase):
    def run_validator(self, content: str, *arguments: str) -> subprocess.CompletedProcess[str]:
        with tempfile.TemporaryDirectory() as directory:
            path = Path(directory) / "qa-preview.properties"
            path.write_text(content, encoding="utf-8")
            return subprocess.run(
                [sys.executable, str(SCRIPT), "--config", str(path), *arguments],
                check=False,
                capture_output=True,
                text=True,
            )

    def test_repository_config_is_valid_and_uses_qa_only_version_code(self):
        result = subprocess.run(
            [sys.executable, str(SCRIPT), "--print-version-code"],
            check=False,
            capture_output=True,
            text=True,
        )
        self.assertEqual(result.returncode, 0, result.stderr)
        self.assertEqual(result.stdout.strip(), "1")

    def test_rejects_production_version_ledger_coupling(self):
        result = self.run_validator(VALID.replace("production_version_ledger=not_used", "production_version_ledger=release/version-ledger.properties"))
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("must not consume", result.stderr)

    def test_rejects_in_place_update_mode(self):
        result = self.run_validator(VALID.replace("install_mode=clean_install_only", "install_mode=in_place_update"))
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("clean_install_only", result.stderr)

    def test_rejects_production_signing_environment(self):
        result = self.run_validator(VALID.replace("signing_environment=android-qa", "signing_environment=android-release"))
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("android-qa", result.stderr)

    def test_rejects_a_changed_application_id(self):
        result = self.run_validator(VALID.replace("id.co.berkahtigaputeri.btp", "id.co.berkahtigaputeri.btp.qa"))
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("permanent BERKAH POS Application ID", result.stderr)

    def test_rejects_invalid_or_out_of_range_version_codes(self):
        for value in ("0", "-1", "abc", "2100000001"):
            with self.subTest(value=value):
                result = self.run_validator(VALID.replace("version_code=1", f"version_code={value}"))
                self.assertNotEqual(result.returncode, 0)

    def test_production_release_ledger_is_not_rewritten_by_qa_config(self):
        ledger = ROOT / "release" / "version-ledger.properties"
        original = ledger.read_text(encoding="utf-8")
        result = subprocess.run(
            [sys.executable, str(SCRIPT), "--print-version-code"],
            check=False,
            capture_output=True,
            text=True,
        )
        self.assertEqual(result.returncode, 0, result.stderr)
        self.assertEqual(ledger.read_text(encoding="utf-8"), original)

    def test_qa_label_is_defined_in_variant_resources_for_agp_9(self):
        label_file = ROOT / "app" / "src" / "qa" / "res" / "values" / "strings.xml"
        self.assertTrue(label_file.is_file(), "QA app label must be a source-set resource.")
        self.assertIn("<string name=\"app_name\">BERKAH POS QA PREVIEW</string>", label_file.read_text(encoding="utf-8"))

    def test_qa_build_type_does_not_use_agp_disabled_res_value_dsl(self):
        gradle_file = ROOT / "app" / "build.gradle.kts"
        self.assertNotIn('resValue("string", "app_name"', gradle_file.read_text(encoding="utf-8"))


if __name__ == "__main__":
    unittest.main()
