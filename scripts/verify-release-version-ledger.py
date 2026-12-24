#!/usr/bin/env python3
"""Fail-closed validator for BERKAH POS direct-APK release versionCode inputs."""

from __future__ import annotations

import argparse
import re
import sys
from datetime import date
from pathlib import Path
from urllib.parse import urlparse

MAX_VERSION_CODE = 2_100_000_000
DEFAULT_LEDGER = Path(__file__).resolve().parents[1] / "release" / "version-ledger.properties"
CORE_FIELDS = {
    "ledger_format_version",
    "application_id",
    "kotlin_namespace",
    "distribution_model",
    "ci_validation_version_code",
    "distribution_history_confirmed",
    "first_release_confirmed",
    "first_release_confirmation_reference",
    "last_distributed_version_code",
    "last_distributed_version_name",
    "last_distributed_source_sha",
    "last_distributed_apk_sha256",
    "last_distributed_signer_certificate_sha256",
    "last_distributed_date",
    "last_distributed_download_url",
    "next_approved_version_code",
    "next_version_approval_reference",
}


class LedgerError(ValueError):
    pass


def load_ledger(path: Path) -> dict[str, str]:
    if not path.is_file():
        raise LedgerError(f"Internal release version ledger is missing: {path}")
    values: dict[str, str] = {}
    for line_number, raw_line in enumerate(path.read_text(encoding="utf-8").splitlines(), 1):
        line = raw_line.strip()
        if not line or line.startswith("#"):
            continue
        if "=" not in line:
            raise LedgerError(f"Invalid ledger entry at line {line_number}; expected key=value.")
        key, value = (part.strip() for part in line.split("=", 1))
        if not key or key in values:
            raise LedgerError(f"Empty or duplicate ledger key at line {line_number}: {key!r}")
        values[key] = value
    missing = sorted(CORE_FIELDS - values.keys())
    if missing:
        raise LedgerError("Ledger is missing required fields: " + ", ".join(missing))
    if values["ledger_format_version"] != "1":
        raise LedgerError("Unsupported release ledger format; expected version 1.")
    if values["application_id"] != "id.co.berkahtigaputeri.btp":
        raise LedgerError("Ledger application_id differs from the owner-selected package ID.")
    if values["kotlin_namespace"] != "id.berkahtigaputeri.basicpos":
        raise LedgerError("Ledger Kotlin namespace differs from the established source namespace.")
    if values["distribution_model"] != "direct_signed_apk":
        raise LedgerError("Ledger distribution model must remain direct_signed_apk.")
    return values


def positive_code(value: str, label: str, *, allow_zero: bool = False) -> int:
    pattern = r"(?:0|[1-9][0-9]{0,9})" if allow_zero else r"[1-9][0-9]{0,9}"
    if not re.fullmatch(pattern, value):
        raise LedgerError(f"{label} must be a decimal integer.")
    number = int(value)
    minimum = 0 if allow_zero else 1
    if not minimum <= number <= MAX_VERSION_CODE:
        raise LedgerError(f"{label} must be between {minimum} and {MAX_VERSION_CODE}.")
    return number


def validate_ci(values: dict[str, str]) -> int:
    return positive_code(values["ci_validation_version_code"], "ci_validation_version_code")


def validate_release(values: dict[str, str], requested: str, mode: str) -> int:
    if values["distribution_history_confirmed"] != "true":
        raise LedgerError(
            "Direct-APK distribution history is not owner-confirmed in release/version-ledger.properties; "
            "Production/QA versionCode assignment is blocked."
        )

    first_release = values["first_release_confirmed"]
    if first_release not in {"true", "false"}:
        raise LedgerError("first_release_confirmed must be true or false.")

    last_code_text = values["last_distributed_version_code"]
    history_fields = (
        "last_distributed_version_name",
        "last_distributed_source_sha",
        "last_distributed_apk_sha256",
        "last_distributed_signer_certificate_sha256",
        "last_distributed_date",
        "last_distributed_download_url",
    )

    if first_release == "true":
        if not values["first_release_confirmation_reference"]:
            raise LedgerError("A first-release confirmation reference is required.")
        if last_code_text or any(values[field] for field in history_fields):
            raise LedgerError("First-release confirmation must not invent a previous distributed APK.")
        last_code = 0
    else:
        if values["first_release_confirmation_reference"]:
            raise LedgerError("first_release_confirmation_reference must be empty after a prior release exists.")
        last_code = positive_code(last_code_text, "last_distributed_version_code")
        missing = [field for field in history_fields if not values[field]]
        if missing:
            raise LedgerError("Last-distribution evidence is incomplete: " + ", ".join(missing))
        version_name = values["last_distributed_version_name"]
        if "-qa" in version_name.lower() or "debug" in version_name.lower():
            raise LedgerError("Last distributed versionName cannot identify a QA or DEBUG build.")
        if not re.fullmatch(r"[0-9a-f]{40}", values["last_distributed_source_sha"]):
            raise LedgerError("last_distributed_source_sha must be a full lowercase Git commit SHA.")
        for field in ("last_distributed_apk_sha256", "last_distributed_signer_certificate_sha256"):
            if not re.fullmatch(r"[0-9a-f]{64}", values[field]):
                raise LedgerError(f"{field} must be a lowercase SHA-256 digest.")
        try:
            date.fromisoformat(values["last_distributed_date"])
        except ValueError as error:
            raise LedgerError("last_distributed_date must use YYYY-MM-DD.") from error
        url = urlparse(values["last_distributed_download_url"])
        if (
            url.scheme != "https"
            or url.hostname != "berkahtigaputeri.co.id"
            or url.username is not None
            or url.password is not None
            or not url.path.lower().endswith(".apk")
            or url.fragment
        ):
            raise LedgerError("last_distributed_download_url must be a canonical HTTPS BERKAH POS APK URL.")

    next_code = positive_code(values["next_approved_version_code"], "next_approved_version_code")
    expected_next = last_code + 1
    if next_code != expected_next:
        raise LedgerError(
            f"next_approved_version_code must equal last distributed code + 1 ({expected_next}); "
            "do not skip, reuse, or guess version codes."
        )
    if not values["next_version_approval_reference"]:
        raise LedgerError("A reviewed owner approval reference is required for the next versionCode.")
    if mode == "qa" and last_code == 0:
        raise LedgerError(
            "The QA in-place-update workflow requires an existing distributed baseline; "
            "it cannot simulate an upgrade before the first direct APK release."
        )
    if requested != str(next_code):
        raise LedgerError(
            f"Requested versionCode {requested!r} does not equal the internally approved next code {next_code}."
        )
    return next_code


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--mode", choices=("ci", "production", "qa"), required=True)
    parser.add_argument("--requested", help="Exact positive versionCode supplied to a Production/QA workflow.")
    parser.add_argument("--ledger", type=Path, default=DEFAULT_LEDGER)
    args = parser.parse_args()

    try:
        values = load_ledger(args.ledger)
        if args.mode == "ci":
            if args.requested is not None:
                raise LedgerError("--requested is not used in CI validation mode.")
            print(validate_ci(values))
        else:
            if args.requested is None:
                raise LedgerError("--requested is required for Production and QA validation.")
            positive_code(args.requested, "requested versionCode")
            print(validate_release(values, args.requested, args.mode))
    except (LedgerError, OSError) as error:
        print(f"RELEASE_VERSION_LEDGER_INVALID: {error}", file=sys.stderr)
        return 1
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
