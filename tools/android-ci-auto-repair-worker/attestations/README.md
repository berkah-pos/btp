# Main-protection owner attestation (schema v2)

The runtime Auto-Repair coordinator uses this owner-authenticated snapshot to verify the main-branch protection policy in both canonical repositories. It intentionally does **not** call the public `/rulesets` REST endpoints at runtime: unauthenticated GitHub REST requests are limited per source IP, and hosted Actions runners share egress capacity.

## What the snapshot attests

Every active main-targeting ruleset must be represented, and every represented ruleset must have been read back by the owner from GitHub while authenticated. For the current canonical repositories there is one active ruleset per repository:

- `berkah-pos/btp`
- `berkah-pos/Berkahtigaputeri`

The v2 record must capture and pass validation for:

1. Repository default branch is `main`.
2. Ruleset target is `branch`, enforcement is `active`, and the include scope is exactly `~DEFAULT_BRANCH` with no exclusions.
3. Required rule types include `deletion`, `non_fast_forward`, `pull_request`, and `required_status_checks`.
4. Required status check includes `BERKAH POS Required CI Gate` from integration ID `15368`.
5. The current authenticated owner cannot bypass the ruleset (`current_user_can_bypass=never`) and the bypass actor list is empty.
6. The approval count is recorded as readback evidence. A value of zero is accepted; Auto-Repair still cannot approve or merge PRs.

## Required JSON shape

Use the current exact API values from the authenticated owner readback. Do not copy old IDs or assume prior ruleset settings remain current.

```json
{
  "schema_version": 2,
  "repository": "berkah-pos/btp",
  "checked_at": "REPLACE_WITH_ACTUAL_UTC_READBACK_TIME",
  "owner": "Andisatriawan",
  "evidence_url": "https://github.com/berkah-pos/Berkahtigaputeri/issues/134#issuecomment-8209141936",
  "rulesets": [
    {
      "repository": "berkah-pos/btp",
      "id": 30666344,
      "name": "BERKAH POS - Protect main",
      "target": "branch",
      "source_type": "Repository",
      "enforcement": "active",
      "default_branch": "main",
      "ref_name_include": ["~DEFAULT_BRANCH"],
      "ref_name_exclude": [],
      "required_rule_types": [
        "deletion",
        "non_fast_forward",
        "pull_request",
        "required_status_checks"
      ],
      "required_approving_review_count": 0,
      "required_status_checks": [
        { "context": "BERKAH POS Required CI Gate", "integration_id": 15368 }
      ],
      "bypass_actors_empty": true,
      "current_user_can_bypass": "never"
    },
    {
      "repository": "berkah-pos/Berkahtigaputeri",
      "id": 30667929,
      "name": "BERKAH POS - Protect main",
      "target": "branch",
      "source_type": "Repository",
      "enforcement": "active",
      "default_branch": "main",
      "ref_name_include": ["~DEFAULT_BRANCH"],
      "ref_name_exclude": [],
      "required_rule_types": [
        "deletion",
        "non_fast_forward",
        "pull_request",
        "required_status_checks"
      ],
      "required_approving_review_count": 0,
      "required_status_checks": [
        { "context": "BERKAH POS Required CI Gate", "integration_id": 15368 }
      ],
      "bypass_actors_empty": true,
      "current_user_can_bypass": "never"
    }
  ]
}
```

The snapshot in `main-protection.json` was read back through the connected authenticated `Andisatriawan` GitHub account at `2026-12-30T03:52:24Z`; the full live-read evidence is recorded in Issue #134 comment [#8209141936](https://github.com/berkah-pos/Berkahtigaputeri/issues/134#issuecomment-8209141936).

## Runtime validation and lifecycle

The coordinator validates the schema, owner, UTC timestamp, 30-day maximum age, exact two-repository coverage, active branch targeting, default branch, required rules, required CI context/integration ID, empty bypass list, and `current_user_can_bypass=never`.

It also independently verifies that the latest change to this file came from a same-repository PR targeting `main`, authored by `Andisatriawan` and merged by `Andisatriawan`. A direct commit, wrong author, wrong merger, missing PR association, stale snapshot, missing rule, or malformed record leaves the coordinator fail-closed.

**Important operational rule:** runtime no longer live-reads GitHub rulesets. If either repository's ruleset, default branch, bypass list, required check or enforcement changes, refresh this snapshot from a new authenticated owner readback and merge it through an owner-authored, owner-merged PR before any further Auto-Repair session. Refresh at least every 30 days. The owner-attestation model is an explicit trust boundary: it trades repeated unauthenticated runtime API reads for a time-bounded owner-verified snapshot; it does not continuously detect out-of-band settings changes between attestations.

Issue #134 remains the canonical evidence register. This attestation does not grant any token permission, does not alter either repository's ruleset, and does not authorize the coordinator to approve or merge PRs.
