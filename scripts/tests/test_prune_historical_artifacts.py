import importlib.util
import unittest
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
SCRIPT = ROOT / "scripts" / "prune_historical_artifacts.py"

SPEC = importlib.util.spec_from_file_location("prune_historical_artifacts", SCRIPT)
MODULE = importlib.util.module_from_spec(SPEC)
assert SPEC.loader is not None
SPEC.loader.exec_module(MODULE)


class HistoricalArtifactRetentionTests(unittest.TestCase):
    def test_dry_run_reports_missing_retained_artifacts_without_deleting_or_reclassifying(self):
        retained = {101: {"name": "qa-apk"}, 102: {"name": "latest-ci-evidence"}}
        live = {102: {"name": "latest-ci-evidence"}}

        missing = MODULE.enforce_retained_artifact_presence(retained, live, apply=False)

        self.assertEqual(missing, [101])
        self.assertNotIn(101, live)
        self.assertNotIn(101, MODULE.missing_retained_artifact_ids({}, live))

    def test_destructive_apply_refuses_when_any_retained_snapshot_id_is_missing(self):
        retained = {101: {"name": "protected-qa-apk"}}
        live = {}

        with self.assertRaisesRegex(RuntimeError, "Retained artifact.*101"):
            MODULE.enforce_retained_artifact_presence(retained, live, apply=True)

    def test_existing_retained_artifacts_still_require_exact_live_metadata_elsewhere(self):
        retained = {101: {"name": "protected-qa-apk"}}
        live = {101: {"name": "protected-qa-apk"}}

        self.assertEqual(
            MODULE.enforce_retained_artifact_presence(retained, live, apply=False),
            [],
        )
        self.assertEqual(
            MODULE.enforce_retained_artifact_presence(retained, live, apply=True),
            [],
        )


if __name__ == "__main__":
    unittest.main()
