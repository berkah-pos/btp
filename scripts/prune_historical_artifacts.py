#!/usr/bin/env python3
"""Apply the exact owner-approved artifact deletion manifest using GitHub REST API.

Dry-run by default. The --apply flag is restricted to the owner's marked push
commit on main. New artifacts created after the manifest snapshot are untouched.
"""
from __future__ import annotations

import argparse
import json
import os
import sys
import time
import urllib.error
import urllib.request
from pathlib import Path

API = os.environ.get("GITHUB_API_URL", "https://api.github.com").rstrip("/")
REPO = os.environ.get("GITHUB_REPOSITORY", "")
TOKEN = os.environ.get("GH_TOKEN") or os.environ.get("GITHUB_TOKEN")
OWNER = "Andisatriawan"
MARKER = "[OWNER-APPROVED-ARTIFACT-CLEANUP]"


def request(path: str, method: str = "GET"):
    url = path if path.startswith("https://") else API + path
    headers = {
        "Accept": "application/vnd.github+json",
        "X-GitHub-Api-Version": "2022-11-28",
        "User-Agent": "berkah-pos-historical-artifact-cleanup",
    }
    if TOKEN:
        headers["Authorization"] = "Bearer " + TOKEN
    req = urllib.request.Request(url, headers=headers, method=method)
    for attempt in range(7):
        try:
            with urllib.request.urlopen(req, timeout=45) as response:
                body = response.read()
                if method == "DELETE" or not body:
                    return response.status, None
                return response.status, json.loads(body.decode("utf-8"))
        except urllib.error.HTTPError as exc:
            if exc.code == 404:
                return 404, None
            if exc.code in (403, 429, 500, 502, 503, 504) and attempt < 6:
                value = exc.headers.get("Retry-After")
                delay = int(value) if value and value.isdigit() else min(60, 2 ** attempt)
                print(f"GitHub API HTTP {exc.code}; retrying in {delay}s.", flush=True)
                time.sleep(delay)
                continue
            detail = exc.read().decode("utf-8", errors="replace")[:1000]
            raise RuntimeError(f"GitHub API {method} failed, HTTP {exc.code}: {detail}") from exc
        except (urllib.error.URLError, TimeoutError) as exc:
            if attempt >= 6:
                raise RuntimeError(f"GitHub API request failed after retries: {exc}") from exc
            delay = min(60, 2 ** attempt)
            time.sleep(delay)
    raise RuntimeError("GitHub API retry limit exceeded.")


def list_all_artifacts():
    rows = []
    expected = None
    page = 1
    while True:
        status, payload = request(f"/repos/{REPO}/actions/artifacts?per_page=100&page={page}")
        if status != 200 or not isinstance(payload, dict) or not isinstance(payload.get("artifacts"), list):
            raise RuntimeError(f"Invalid artifact listing on page {page}.")
        if expected is None:
            expected = payload.get("total_count")
            if not isinstance(expected, int) or expected < 0:
                raise RuntimeError("Artifact listing has no valid total_count.")
        elif payload.get("total_count") != expected:
            raise RuntimeError("Artifact inventory changed during pagination; stopping without deleting.")
        rows.extend(payload["artifacts"])
        if len(rows) >= expected:
            break
        if not payload["artifacts"]:
            raise RuntimeError("Artifact listing is incomplete; stopping without deleting.")
        page += 1
        if page > 1000:
            raise RuntimeError("Pagination limit exceeded.")
    if len(rows) != expected:
        raise RuntimeError(f"Expected {expected} artifacts but received {len(rows)}.")
    return rows


def verify_owner_approval():
    if REPO not in ("berkah-pos/btp", "berkah-pos/Berkahtigaputeri"):
        raise RuntimeError("Unexpected repository: " + REPO)
    if not TOKEN:
        raise RuntimeError("GH_TOKEN/GITHUB_TOKEN is missing.")
    if os.environ.get("GITHUB_REF") != "refs/heads/main":
        raise RuntimeError("Cleanup is allowed only from main.")
    if os.environ.get("GITHUB_EVENT_NAME") != "push":
        raise RuntimeError("Cleanup is allowed only from the marked push event.")
    if os.environ.get("GITHUB_ACTOR") != OWNER:
        raise RuntimeError("Push actor is not the verified repository owner.")
    event_path = os.environ.get("GITHUB_EVENT_PATH")
    if not event_path or not Path(event_path).is_file():
        raise RuntimeError("GitHub event payload is missing.")
    event = json.loads(Path(event_path).read_text(encoding="utf-8"))
    message = ((event.get("head_commit") or {}).get("message")) or ""
    if MARKER not in message:
        raise RuntimeError("Owner approval marker is not present in the triggering commit.")
    if event.get("deleted") is True:
        raise RuntimeError("Deleted-ref events are not valid cleanup triggers.")


def missing_retained_artifact_ids(retained_by_id, live_by_id):
    """Return retained snapshot IDs no longer present in the current artifact inventory."""
    return [artifact_id for artifact_id in retained_by_id if artifact_id not in live_by_id]


def enforce_retained_artifact_presence(retained_by_id, live_by_id, apply: bool):
    """Dry-run reports expired retained IDs; destructive apply stays fail-closed."""
    missing = missing_retained_artifact_ids(retained_by_id, live_by_id)
    if missing and apply:
        raise RuntimeError(f"Retained artifact(s) disappeared before cleanup: {missing[:10]}")
    return missing


def write_summary(value: str):
    print(value)
    summary = os.environ.get("GITHUB_STEP_SUMMARY")
    if summary:
        with open(summary, "a", encoding="utf-8") as stream:
            stream.write(value + "\n")


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--apply", action="store_true", help="Delete only IDs listed in the committed manifest.")
    args = parser.parse_args()
    if args.apply:
        verify_owner_approval()

    manifest_path = Path("scripts/historical-artifact-manifest.json")
    manifest = json.loads(manifest_path.read_text(encoding="utf-8"))
    if manifest.get("schema_version") != 1 or manifest.get("repository") != REPO:
        raise RuntimeError("Manifest version/repository mismatch.")

    retained = manifest.get("retained")
    targets = manifest.get("delete")
    if not isinstance(retained, list) or not isinstance(targets, list):
        raise RuntimeError("Manifest retained/delete entries must be arrays.")
    retained_by_id = {item["id"]: item for item in retained}
    targets_by_id = {item["id"]: item for item in targets}
    if len(retained_by_id) != len(retained) or len(targets_by_id) != len(targets):
        raise RuntimeError("Manifest contains duplicate artifact IDs.")
    overlap = set(retained_by_id) & set(targets_by_id)
    if overlap:
        raise RuntimeError("Manifest mistakenly lists retained artifacts for deletion.")

    live = list_all_artifacts()
    live_by_id = {item["id"]: item for item in live}

    def matches(live_item, expected):
        run = live_item.get("workflow_run") or {}
        return (
            live_item.get("name") == expected.get("name")
            and live_item.get("digest") == expected.get("digest")
            and live_item.get("created_at") == expected.get("created_at")
            and live_item.get("size_in_bytes") == expected.get("size_in_bytes")
            and run.get("head_branch") == expected.get("head_branch")
            and run.get("head_sha") == expected.get("head_sha")
        )

    missing_retained = enforce_retained_artifact_presence(
        retained_by_id, live_by_id, apply=args.apply
    )
    mismatched = [
        aid for aid, expected in {**retained_by_id, **targets_by_id}.items()
        if aid in live_by_id and not matches(live_by_id[aid], expected)
    ]
    if mismatched:
        raise RuntimeError(f"Artifact metadata changed since inventory: {mismatched[:10]}. No deletion performed.")

    # A manifest is a fixed snapshot; anything created after it is never targeted.
    snapshot_at = manifest.get("snapshot_at") or ""
    newer_targets = [
        aid for aid in targets_by_id
        if aid in live_by_id and (live_by_id[aid].get("created_at") or "") > snapshot_at
    ]
    if newer_targets:
        raise RuntimeError(f"Manifest unexpectedly targets artifacts newer than its snapshot: {newer_targets[:10]}")

    pending = [
        aid for aid in targets_by_id
        if aid in live_by_id and live_by_id[aid].get("expired") is not True
    ]
    bytes_to_delete = sum(int(targets_by_id[aid].get("size_in_bytes") or 0) for aid in pending)
    inventory_scope = manifest.get("inventory_scope")
    manifest_records = len(retained_by_id) + len(targets_by_id)
    report = [
        f"### Historical artifact cleanup — {REPO}",
        (
            f"- Inventory scope: {inventory_scope}"
            if isinstance(inventory_scope, str) and inventory_scope.strip()
            else f"- Snapshot inventory: {manifest.get('active_count')} active artifacts"
        ),
        f"- Manifest records: {manifest_records}",
        f"- Retained: {len(retained)} snapshot artifacts ({int(manifest.get('retained_bytes') or 0) / 1048576:.2f} MiB)",
        f"- Retained snapshot IDs absent from the live inventory: {len(missing_retained)} (reported only in dry-run; never treated as preserved or targeted for deletion)",
        f"- Historical artifacts listed for deletion: {len(targets)}",
        f"- Still active at execution: {len(pending)} ({bytes_to_delete / 1048576:.2f} MiB)",
        f"- Mode: {'APPLY' if args.apply else 'DRY RUN'}",
        "- Only immutable artifact IDs in the committed manifest can be deleted.",
        "- Artifacts created after the manifest snapshot are not affected.",
    ]
    write_summary("\n".join(report))
    if not args.apply:
        return 0

    deleted, already_absent = [], []
    for index, aid in enumerate(pending, start=1):
        status, _ = request(f"/repos/{REPO}/actions/artifacts/{aid}", method="DELETE")
        if status == 204:
            deleted.append(aid)
        elif status == 404:
            already_absent.append(aid)
        else:
            raise RuntimeError(f"Unexpected artifact DELETE status {status} for ID {aid}.")
        if index % 25 == 0:
            print(f"Deleted {index}/{len(pending)} artifacts.", flush=True)
        time.sleep(0.12)

    # Verify exact IDs individually. A full pagination pass here could race with
    # a concurrent Android CI run uploading new main-branch artifacts.
    still_present = []
    missing_retained = []
    verify_ids = list(targets_by_id) + list(retained_by_id)
    for index, aid in enumerate(verify_ids, start=1):
        status, current = request(f"/repos/{REPO}/actions/artifacts/{aid}")
        if aid in targets_by_id:
            if status == 200 and current and current.get("expired") is not True:
                still_present.append(aid)
        else:
            if status != 200 or not current or current.get("expired") is True:
                missing_retained.append(aid)
        if index % 50 == 0:
            print(f"Verified {index}/{len(verify_ids)} artifact IDs.", flush=True)
        time.sleep(0.08)

    if still_present:
        raise RuntimeError(f"Deletion verification failed; {len(still_present)} historical IDs remain.")
    if missing_retained:
        raise RuntimeError(f"Retention verification failed; {len(missing_retained)} protected IDs disappeared.")

    already_absent_count = len(already_absent) + max(0, len(targets_by_id) - len(pending))
    write_summary(
        f"**Verified:** {len(deleted)} deleted; {already_absent_count} already absent; "
        f"all {len(retained)} retained artifacts still exist."
    )
    return 0


if __name__ == "__main__":
    try:
        raise SystemExit(main())
    except Exception as exc:
        print("ERROR: " + str(exc), file=sys.stderr)
        raise SystemExit(1)
