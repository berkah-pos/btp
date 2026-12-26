import subprocess
import sys
import tempfile
import unittest
from pathlib import Path

SCRIPT = Path(__file__).resolve().parents[1] / "verify-release-version-ledger.py"

BASE_LEDGER = """ledger_format_version=1
application_id=id.co.berkahtigaputeri.btp
kotlin_namespace=id.berkahtigaputeri.basicpos
distribution_model=direct_signed_apk
ci_validation_version_code=1
distribution_history_confirmed=false
first_release_confirmed=false
first_release_confirmation_reference=
last_distributed_version_code=
last_distributed_version_name=
last_distributed_source_sha=
last_distributed_apk_sha256=
last_distributed_signer_certificate_sha256=
last_distributed_date=
last_distributed_download_url=
next_approved_version_code=
next_version_approval_reference=
"""

FIRST_RELEASE_LEDGER = BASE_LEDGER.replace(
    "distribution_history_confirmed=false", "distribution_history_confirmed=true"
).replace(
    "first_release_confirmed=false", "first_release_confirmed=true"
).replace(
    "first_release_confirmation_reference=", "first_release_confirmation_reference=https://github.com/berkah-pos/Berkahtigaputeri/issues/134#issuecomment-owner-confirmed-no-prior-apk"
).replace(
    "next_approved_version_code=", "next_approved_version_code=1"
).replace(
    "next_version_approval_reference=", "next_version_approval_reference=https://github.com/berkah-pos/Berkahtigaputeri/issues/134#issuecomment-approved-first-apk"
)

PRIOR_RELEASE_LEDGER = BASE_LEDGER.replace(
    "distribution_history_confirmed=false", "distribution_history_confirmed=true"
).replace(
    "last_distributed_version_code=", "last_distributed_version_code=7"
).replace(
    "last_distributed_version_name=", "last_distributed_version_name=0.7.0"
).replace(
    "last_distributed_source_sha=", "last_distributed_source_sha=0123456789abcdef0123456789abcdef01234567"
).replace(
    "last_distributed_apk_sha256=", "last_distributed_apk_sha256=" + "a" * 64
).replace(
    "last_distributed_signer_certificate_sha256=", "last_distributed_signer_certificate_sha256=" + "b" * 64
).replace(
    "last_distributed_date=", "last_distributed_date=2026-12-20"
).replace(
    "last_distributed_download_url=", "last_distributed_download_url=https://berkahtigaputeri.co.id/download/berkah-pos-0.7.0.apk"
).replace(
    "next_approved_version_code=", "next_approved_version_code=8"
).replace(
    "next_version_approval_reference=", "next_version_approval_reference=https://github.com/berkah-pos/Berkahtigaputeri/issues/134#issuecomment-approved-8"
)


class ReleaseVersionLedgerTests(unittest.TestCase):
    def run_validator(self, ledger_text, *arguments):
        with tempfile.TemporaryDirectory() as directory:
            ledger = Path(directory) / "version-ledger.properties"
            ledger.write_text(ledger_text, encoding="utf-8")
            return subprocess.run(
                [sys.executable, str(SCRIPT), "--ledger", str(ledger), *arguments],
                check=False,
                capture_output=True,
                text=True,
            )

    def test_ci_validation_uses_fixed_internal_ci_code_without_distribution_history(self):
        result = self.run_validator(BASE_LEDGER, "--mode", "ci")
        self.assertEqual(result.returncode, 0, result.stderr)
        self.assertEqual(result.stdout.strip(), "1")

    def test_production_is_blocked_until_distribution_history_is_confirmed(self):
        result = self.run_validator(BASE_LEDGER, "--mode", "production", "--requested", "1")
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("not owner-confirmed", result.stderr)

    def test_confirmed_first_release_still_requires_separate_version_approval(self):
        confirmed_history = BASE_LEDGER.replace(
            "distribution_history_confirmed=false", "distribution_history_confirmed=true"
        ).replace(
            "first_release_confirmed=false", "first_release_confirmed=true"
        ).replace(
            "first_release_confirmation_reference=",
            "first_release_confirmation_reference=https://github.com/berkah-pos/Berkahtigaputeri/issues/134#issuecomment-8090507235"
        )
        result = self.run_validator(confirmed_history, "--mode", "production", "--requested", "1")
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("next_approved_version_code must be a decimal integer", result.stderr)

    def test_first_direct_release_requires_explicit_owner_confirmation_and_approval(self):
        result = self.run_validator(FIRST_RELEASE_LEDGER, "--mode", "production", "--requested", "1")
        self.assertEqual(result.returncode, 0, result.stderr)
        self.assertEqual(result.stdout.strip(), "1")

    def test_qa_upgrade_requires_a_prior_distribution_baseline(self):
        result = self.run_validator(FIRST_RELEASE_LEDGER, "--mode", "qa", "--requested", "1")
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("existing distributed baseline", result.stderr)

    def test_next_version_is_monotonic_and_matches_last_release_plus_one(self):
        result = self.run_validator(PRIOR_RELEASE_LEDGER, "--mode", "production", "--requested", "8")
        self.assertEqual(result.returncode, 0, result.stderr)
        self.assertEqual(result.stdout.strip(), "8")

    def test_requested_code_cannot_differ_from_the_approved_ledger_value(self):
        result = self.run_validator(PRIOR_RELEASE_LEDGER, "--mode", "production", "--requested", "9")
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("does not equal", result.stderr)

    def test_ledger_cannot_skip_or_reuse_a_version_code(self):
        malformed = PRIOR_RELEASE_LEDGER.replace("next_approved_version_code=8", "next_approved_version_code=7")
        result = self.run_validator(malformed, "--mode", "production", "--requested", "7")
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("last distributed code + 1", result.stderr)


    def test_signed_candidate_artifact_uses_direct_apk_handoff_not_archived_play_checklist(self):
        repository = Path(__file__).resolve().parents[2]
        workflow = (repository / ".github/workflows/android-ci.yml").read_text(encoding="utf-8")
        release_process = (repository / "docs/RELEASE_PROCESS.md").read_text(encoding="utf-8")
        ledger = (repository / "release/version-ledger.properties").read_text(encoding="utf-8")

        self.assertIn("distribution_model=direct_signed_apk", ledger)
        self.assertIn("Production Signed APK", release_process)
        self.assertIn("AAB hanya artefak internal workflow", release_process)
        self.assertIn("cp docs/RELEASE_PROCESS.md android-release/", workflow)
        self.assertNotIn("cp docs/PLAY_STORE_CHECKLIST.md android-release/", workflow)
        self.assertIn("berkah-pos-release-universal.apk", workflow)
        self.assertIn("The signed universal APK is the direct-distribution candidate", workflow)


if __name__ == "__main__":
    unittest.main()
