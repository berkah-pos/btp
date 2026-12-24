#!/usr/bin/env python3
"""Validate the isolated QA Preview clean-install configuration."""

from __future__ import annotations

import argparse
import re
import sys
from pathlib import Path

MAX_VERSION_CODE = 2_100_000_000
DEFAULT_CONFIG = Path(__file__).resolve().parents[1] / "release" / "qa-preview.properties"
EXPECTED_KEYS = {
    "qa_preview_format_version",
    "application_id",
    "version_code",
    "version_name_suffix",
    "install_mode",
    "signing_environment",
    "production_version_ledger",
}
EXPECTED_APPLICATION_ID = "id.co.berkahtigaputeri.btp"


class QaPreviewConfigError(ValueError):
    pass


def load_config(path: Path) -> dict[str, str]:
    if not path.is_file():
        raise QaPreviewConfigError(f"QA Preview config is missing: {path}")

    values: dict[str, str] = {}
    for line_number, raw_line in enumerate(path.read_text(encoding="utf-8").splitlines(), 1):
        line = raw_line.strip()
        if not line or line.startswith("#"):
            continue
        if "=" not in line:
            raise QaPreviewConfigError(f"Invalid QA Preview entry at line {line_number}; expected key=value.")
        key, value = (part.strip() for part in line.split("=", 1))
        if not key or key in values:
            raise QaPreviewConfigError(f"Empty or duplicate QA Preview key at line {line_number}: {key!r}")
        values[key] = value

    missing = sorted(EXPECTED_KEYS - values.keys())
    unknown = sorted(values.keys() - EXPECTED_KEYS)
    if missing or unknown:
        details = []
        if missing:
            details.append("missing keys: " + ", ".join(missing))
        if unknown:
            details.append("unknown keys: " + ", ".join(unknown))
        raise QaPreviewConfigError("Invalid QA Preview configuration (" + "; ".join(details) + ").")

    if values["qa_preview_format_version"] != "1":
        raise QaPreviewConfigError("Unsupported QA Preview config format; expected version 1.")
    if values["application_id"] != EXPECTED_APPLICATION_ID:
        raise QaPreviewConfigError("QA Preview must retain the permanent BERKAH POS Application ID.")
    if not re.fullmatch(r"[1-9][0-9]{0,9}", values["version_code"]):
        raise QaPreviewConfigError("QA Preview version_code must be a positive decimal integer.")
    version_code = int(values["version_code"])
    if not 1 <= version_code <= MAX_VERSION_CODE:
        raise QaPreviewConfigError(f"QA Preview version_code must be between 1 and {MAX_VERSION_CODE}.")
    if values["version_name_suffix"] != "-qa-preview":
        raise QaPreviewConfigError("QA Preview version_name_suffix must be exactly -qa-preview.")
    if values["install_mode"] != "clean_install_only":
        raise QaPreviewConfigError("QA Preview must remain clean_install_only; in-place Production update is prohibited.")
    if values["signing_environment"] != "android-qa":
        raise QaPreviewConfigError("QA Preview must use the separate android-qa signing Environment.")
    if values["production_version_ledger"] != "not_used":
        raise QaPreviewConfigError("QA Preview must not consume or modify the Production version ledger.")

    return values


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--config", type=Path, default=DEFAULT_CONFIG)
    parser.add_argument("--print-version-code", action="store_true")
    args = parser.parse_args()

    try:
        config = load_config(args.config)
        if args.print_version_code:
            print(config["version_code"])
        else:
            print("QA_PREVIEW_CONFIG_VALID")
    except (OSError, QaPreviewConfigError) as error:
        print(f"QA_PREVIEW_CONFIG_INVALID: {error}", file=sys.stderr)
        return 1
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
