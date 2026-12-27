# Android PR Auto-Repair Worker

**Gate:** `ANDROID_PR_AUTO_REPAIR_WORKER`  
**Scope:** isolated Cloudflare Worker with bounded commits to eligible Android PR branches.  
**Repository:** `berkah-pos/btp`.

Implementation: [`tools/android-pr-repair-worker/`](../tools/android-pr-repair-worker/README.md).

## Operating contract

The Worker receives a GitHub `workflow_run.completed` webhook for failed `Android CI` runs. It validates the raw-body HMAC, repository ID/name, event, installation, same-repository PR, open state, base branch `main`, and exact head SHA.

A SQLite Durable Object deduplicates and persists the repair job. Its alarm runs the bounded pipeline: re-fetch the run/PR, select up to three failed jobs, retrieve bounded/redacted logs, read only existing modified UI Kotlin or layout XML files allowed by the path policy, call Workers AI for a strict full-file replacement plan, validate it, then create a Git commit and perform a non-force ref update on that PR branch only.

It never writes to `main`, creates/deletes/renames files, changes tests/workflows/build files, edits sensitive business/security domains, bypasses branch protection, approves, or merges a PR. Up to two consecutive repair commits are allowed. Every repair commit re-triggers ordinary Android CI and must be reviewed before merge.

## GitHub App permissions

Dedicated App installed only on `berkah-pos/btp`:

- Actions: read
- Pull requests: read
- Contents: read/write

No Administration, Issues, Actions write, branch-protection bypass, or other-repository access.

Subscribe the App webhook to `workflow_run` / `completed`. Configure the App's webhook secret to match the Cloudflare Worker secret.

## Staging isolation

Worker: `berkah-pos-android-pr-repair-staging`  
Durable Object: SQLite-backed `RunCoordinator`, isolated to this Worker namespace.  
Workers AI: binding `AI`.  
Safe default: `REPAIR_ENABLED=false`.

Required Cloudflare configuration:

- Variable `GITHUB_APP_ID`
- Variable `REPAIR_ENABLED`
- Variable `MODEL_ID`
- Variable `MAX_DAILY_REPAIRS`
- Secret `GITHUB_WEBHOOK_SECRET`
- Secret `GITHUB_APP_PRIVATE_KEY` (PKCS#8 PEM)

The staging hostname is a public `workers.dev` endpoint used by the GitHub App webhook. There is no D1/licensing Worker binding, custom domain or Production route.

## Evidence and owner actions

- Source is being prepared on a dedicated PR branch; CI result will be recorded against the exact PR head.
- GitHub App installation and webhook setup require the owner.
- Cloudflare staging deploy/secret setup requires an authorized Cloudflare operator.
- Keep `REPAIR_ENABLED=false` until the staging webhook, token scope, queue and branch-write checks are confirmed.
- No Production licensing Worker, Production D1, secrets, keys, payments, emails, APK/signing, backups or POS data are part of this change.
