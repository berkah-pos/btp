# Main-protection owner attestation

The runtime coordinator requires an owner attestation only for active main rulesets whose API response does not expose `bypass_actors` to the read-only runtime token.

Create `main-protection.json` through an owner-controlled pull request only after a fresh authorized readback confirms bypass lists are empty. Do not assume a prior empty list remains current.

Required JSON shape:

```json
{
  "schema_version": 1,
  "repository": "berkah-pos/btp",
  "checked_at": "REPLACE_WITH_ACTUAL_UTC_READBACK_TIME",
  "owner": "Andisatriawan",
  "evidence_url": "https://github.com/berkah-pos/Berkahtigaputeri/issues/134#issuecomment-8151488206",
  "rulesets": [
    {
      "repository": "berkah-pos/btp",
      "id": 30666344,
      "name": "BERKAH POS - Protect main",
      "bypass_actors_empty": true
    },
    {
      "repository": "berkah-pos/Berkahtigaputeri",
      "id": 30667929,
      "name": "BERKAH POS - Protect main",
      "bypass_actors_empty": true
    }
  ]
}
```

The IDs above are the most recent authenticated readback during the source audit. Re-read both live rulesets before creating the record and update IDs/names if necessary. Use the actual UTC readback timestamp; never copy the placeholder.

The coordinator validates the record against live active main rulesets and rejects missing, duplicate, stale or mismatched required entries. Each active ruleset whose live API response hides `bypass_actors` must have an exact matching repository, ruleset ID and name entry. Additional valid historical entries never authorize a different or newly created live ruleset. The coordinator also checks that the latest file change was made by a same-repository PR targeting `main`, authored and merged by `Andisatriawan`.

This activation PR carries the attestation created from fresh owner-authenticated ruleset reads at 2026-12-28T16:45:27Z. The PR must be authored and merged by Andisatriawan; the coordinator independently verifies that the latest attestation change came from an owner-authored, owner-merged PR. If the PR is not merged by that owner, or either live ruleset ID/name changes, runtime remains fail-closed. Refresh the record within 30 days and after every ruleset change. Issue #134 remains the canonical evidence register.
