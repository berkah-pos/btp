# BTP Android CI Auto-Repair — implementation checkpoint

**Specification:** [Fresh autonomous Android PR auto-repair](ANDROID_AUTONOMOUS_PR_AUTO_REPAIR.md)  
**Canonical tracker:** [berkah-pos/Berkahtigaputeri Issue #134](https://github.com/berkah-pos/Berkahtigaputeri/issues/134)  
**Prompt:** 22, continuation pack v1.3.1; current repository specification is already aligned with v1.3.2 details.  
**Implementation repository:** `berkah-pos/btp` only.

## Current state

`COORDINATOR_AND_STAGING_DEPLOY_SOURCE_ADDED / BOTH_MAIN_RULESETS_API_VERIFIED / OWNER_ATTESTATION_PENDING_OWNER_MERGE / CLOUDFLARE_STAGING_NOT_DEPLOYED`

The earlier gate table and branch information below are historical checkpoint records. This activation PR adds the trusted invocation workflow, staging configuration and manual staging deployment path; it does not claim a live deployment or successful repair cycles.

This checkpoint creates a fresh branch from BTP `main` at `ad45cf0ddeab2c7ff9b2efc1beefb7750e80df64`. It does not modify the Android application, website repository, licensing Worker, D1, existing repair Worker or current open canary PR #194.

## Source included in this checkpoint

- `tools/android-ci-auto-repair-worker/src/protocol.mjs`: exact-body HMAC, timestamp, repository/PR/run eligibility including the exact Android CI workflow ID, redaction and structured AI proposal validation.
- `tools/android-ci-auto-repair-worker/src/replay-guard.mjs`: atomic SQLite-backed delivery-ID replay ledger using synchronous KV operations inside a synchronous transaction, with expiry cleanup. It stores nonce metadata only.
- `tools/android-ci-auto-repair-worker/src/index.mjs`: disabled-by-default Cloudflare Worker endpoint using the native Workers AI binding; no GitHub credential or write API.
- `tools/android-ci-auto-repair-worker/src/patch-validator.mjs`: repository-wide text path validation, add/replace/delete/rename validation and regression-test preservation checks.
- `tools/android-ci-auto-repair-worker/test/`: offline protocol, HMAC, replay, proposal, patch and branch-protection preflight tests.
- `.github/scripts/android-ci-auto-repair-preflight.mjs`: read-only exact PR/head and both-repository ruleset inspection.
- `.github/workflows/android-ci-auto-repair-preflight.yml`: trusted `workflow_run` read-only preflight after failed Android CI.
- `.github/workflows/android-ci-auto-repair-worker-tests.yml`: isolated offline Worker test workflow.
- `tools/android-ci-auto-repair-worker/wrangler.toml`: isolated Worker identity, SQLite replay binding and AI binding; `REPAIR_ENABLED=false` and `workers_dev=false`.

The Worker is not deployed and the workflow does not send CI source/logs to Cloudflare. No HMAC secret or model ID is configured. The Actions workflow has only read permissions.

## Gate evidence and blocker

As of 28 December 2026, the two current main rulesets are active and have empty bypass lists, but neither requires the stable aggregate status context:

| Repository | Ruleset | Current state |
| --- | --- | --- |
| `berkah-pos/btp` | #30666344 | Active, default branch, bypass list empty; no `required_status_checks` rule |
| `berkah-pos/Berkahtigaputeri` | #30667929 | Active, default branch, bypass list empty; no `required_status_checks` rule |

The stable context is `BERKAH POS Required CI Gate`; its observed GitHub Actions source/integration ID is `15368`. It must be required with that exact source in both rulesets. The GitHub connector cannot read the classic `branches/main/protection` endpoint (403); the active rulesets API was read successfully. Owner/admin readback remains required for effective organization rules and Actions settings. Do not choose an unbound “any source”.

## Explicitly not implemented or not performed

- No write-capable coordinator job; no `contents:write` or `actions:write` granted.
- No patch commit, PR-branch update, workflow-dispatch retry, autonomous continuation or repair-cycle session persistence.
- No Worker deployment, route, webhook registration/delivery, HMAC secret, model ID, AI inference or Cloudflare account change.
- No paid plan, spending control, billing or Cloudflare quota operation.
- No change to BTP product code, Android permissions, local POS data, signing, APK/AAB, release, Production D1/Worker, payment/email, backups or physical device.
- No merge action. Current PR #194 remains separate and unchanged.

These are incomplete acceptance items, not PASS. Source tests and repository CI must be observed independently; staging acceptance still requires at least two distinct synthetic repair/CI cycles and a final exact-head green result after the protection/activation gates pass.

## Owner action required before the next write-capable phase

Have an authorized admin configure and independently read back both main rulesets so that they require `BERKAH POS Required CI Gate` from GitHub Actions integration `15368`, with PR requirement, force-push/deletion protection and no bypass actors; record both repositories' evidence in Issue #134. Do not enable Auto-Repair variables or secrets yet.


## Post-merge correctness follow-up — 28 December 2026

The original source checkpoint above was merged through [PR #195](https://github.com/berkah-pos/btp/pull/195) at merge SHA `2f32735cedb8c5da43847652f83ae31164a562a5`. A separate review correction now:

- Requires the exact Android CI workflow ID `432452966` in addition to the workflow name. The Worker rejects a mismatch before consuming the replay ID or invoking Workers AI.
- Uses the SQLite-backed Durable Object's synchronous key-value API inside `transactionSync` for the replay guard's read/decision/write. This follows Cloudflare's current SQLite-backed storage contract and makes duplicate-delivery acceptance one atomic synchronous transaction.
- Adds direct tests for a mismatched workflow ID and the SQLite transaction API contract.
- Keeps `REPAIR_ENABLED=false`, `workers_dev=false`, no HMAC secret/model ID, and the separate read-only preflight workflow. This correction does not add a GitHub write-capable coordinator.

Official Cloudflare API references: [SQLite-backed Durable Object Storage](https://developers.cloudflare.com/durable-objects/api/sqlite-storage-api/) and [Workers AI bindings](https://developers.cloudflare.com/workers-ai/configuration/bindings/). No Cloudflare account, billing or inference operation was performed by this source change.

## Staging activation implementation — 28 December 2026

- Base BTP main: 3c83eba302b6d470b788ab5b2670cf7a2fb6db2d.
- Both live rulesets were freshly read at 2026-12-28T16:45:27Z: BTP #30666344 and Website #30667929 are active, target the default branch, have empty bypass actors, require PR/deletion/non-fast-forward protections and source-bound BERKAH POS Required CI Gate from integration 15368.
- Added a trusted workflow_run detector and separate workflow_dispatch repair job. Root permissions are read-only; only the repair job receives contents:write and actions:write. No PR approval/merge capability exists; updates are non-force PR-branch changes only.
- Public rulesets are read anonymously at runtime; the owner-merged machine-readable attestation supplies bypass-list values absent from anonymous API responses.
- Staging is default and accepts synthetic canary PR branches under auto-repair-canary/ only. Ordinary PRs are ignored. Production mode is not enabled.
- Added isolated Cloudflare staging config and manual staging-only deployment workflow. Production Wrangler config remains REPAIR_ENABLED=false and workers_dev=false.
- Selected @cf/google/gemma-4-26b-a4b-it, which Cloudflare lists for Workers Free. Owner must confirm current account plan/quota before inference. No upgrade or paid overage is authorized.
- Cloudflare token and HMAC secret cannot be installed by this GitHub-only connection. Owner installs them as repository secrets/variables; secret values are not committed.
- Still outstanding: owner merge of attestation PR, staging Worker creation/deployment and HTTPS readback, HMAC installation, two distinct successful synthetic repair cycles with exact-head required CI passes, and any separate Production approval.

## Probe-first staging activation update

- Cloudflare owner confirmed the exact staging URL: https://berkah-pos-btp-android-ci-auto-repair-staging.berkahtigaputeri.workers.dev. No Worker has been deployed by this GitHub-only session.
- Gemma 4 26B A4B catalogue lists 256,000 context tokens; a Cloudflare documentation issue reports an observed 131,072-token endpoint limit. The application serialized-input budget is explicitly 49,152 bytes (48 KiB), approximately 16,384 tokens at a rough 3 bytes/token assumption. It fails closed before the Worker request.
- Added `wrangler.staging-probe.toml` with `REPAIR_ENABLED=false`; the active staging config remains separately enabled. The owner-only deployment workflow defaults to probe phase and requires a second explicit confirmation before active phase.
- Worker disabled response now occurs after HMAC verification, payload eligibility and first replay-nonce consumption. A valid first probe gets exact HTTP 404 `{"error":"REPAIR_DISABLED"}` without AI; the same delivery ID returns HTTP 409 `REPLAY_DETECTED`.
- Added a read-only `probe-staging-ingress` workflow job and `probeWorkerIngress` CLI path. It binds to a real completed failed allowlisted workflow and exact open synthetic canary PR head, but sends no CI logs or source files. It refuses to run when GitHub repair enablement is true or mode is not staging.
- After a successful probe is recorded in Issue #134, owner can deploy the active staging config, enable GitHub repair while retaining staging-only canary scope, and complete two distinct exact-final-SHA synthetic repair cycles before considering any broadening to `active` mode.
