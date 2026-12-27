# BERKAH POS Android PR Diagnosis Worker

This is an isolated Cloudflare Worker source package for read-only CI diagnosis in the public GitHub repository `berkah-pos/btp`.

It is deliberately stored under `tools/android-pr-repair-worker/` in the Android repository. It is not part of the Android application, and it does not modify the separate website/Production Worker source under `worker/` in `berkah-pos/Berkahtigaputeri`.

## Scope

The initial release is diagnosis-only:

- Accept a signed GitHub `workflow_run.completed` webhook.
- Inspect only failed `Android CI` runs from a same-repository pull request targeting `main`.
- Revalidate the run, PR state, repository identity and exact head SHA through the GitHub API.
- Retrieve at most three failed job logs with strict byte limits and common-secret redaction.
- Ask Cloudflare Workers AI for a bounded, structured diagnosis.
- Post one idempotent diagnostic comment to the affected PR.

The Worker does **not** retrieve PR diffs or source files. It has no code path for GitHub Contents writes, branch refs, commits, trees, file blobs, PR approvals, merge operations or repository-settings changes. It never pushes to `main`, writes a repair commit, or merges a PR.

A diagnosis comment is a triage hint, not proof of root cause. A maintainer must verify the failed step and source before making a code change.

## Components

- `src/index.mjs`: webhook validation, GitHub App installation token flow, log retrieval, Workers AI call and PR-comment publication.
- `src/coordinator.mjs`: SQLite-backed Durable Object for run/attempt deduplication, short processing leases, daily quotas and bounded retry accounting. It stores run metadata only, not source, logs, comment bodies, tokens or secrets.
- `src/lib.mjs`: pure validation, HMAC, log bounding/redaction, strict diagnosis schema and comment formatting helpers.
- `test/`: offline Node.js unit and source-boundary tests.
- `wrangler.jsonc`: isolated staging Worker configuration. It has no custom domain, no route, no D1 binding and no Production Worker name.

## Trust and resource boundaries

- Exact repository: `berkah-pos/btp` (GitHub repository ID `1474087252`).
- Exact workflow: `Android CI`.
- Event: `workflow_run` with action `completed`, conclusion `failure`, event `pull_request`.
- Fork PRs, multiple-PR runs, stale head SHAs, closed PRs and non-`main` base PRs are rejected.
- Webhook body maximum: 64 KiB; HMAC SHA-256 signature is checked before JSON parsing.
- Failed jobs examined: at most 3.
- Downloaded bytes per job: at most 256 KiB; model context per job: at most 24 KiB; combined log context: at most 48 KiB.
- Common token, credential and private-key patterns are redacted before model input. Redaction is defense-in-depth, not a guarantee that every possible secret format is recognized. Do not put secrets in build output or logs.
- Model output must match a strict JSON schema and is sanitized before posting. No raw log excerpt is copied to the PR comment.
- Durable Object quotas default to 3 analysis claims per UTC day and cap at 10. Run metadata is cleaned up after 30 days and quota rows after 7 days.
- PR comments use a run/attempt marker to avoid duplicate comments.
- Missing/invalid configuration, unavailable logs, invalid model output or API failures stop diagnosis; no source modification fallback exists.

## GitHub App

Create a dedicated GitHub App for this Worker and install it only on `berkah-pos/btp`. Subscribe to `workflow_run` events and select the `completed` action.

Minimum repository permissions:

| Permission | Level | Purpose |
|---|---|---|
| Actions | Read-only | Read workflow runs, jobs and logs |
| Pull requests | Read-only | Read PR metadata and head/base refs |
| Issues | Read and write | Find the idempotency comment marker and post a PR conversation comment |
| Contents | None | No source or branch access |

The Worker requests an installation token scoped to repository ID `1474087252` and exactly those three permissions. It verifies the token response before use. Do not grant administration, Contents write, Actions write, or branch-protection bypass.

The private key is expected as PKCS#8 PEM. If the downloaded App PEM uses PKCS#1, convert it locally with an approved OpenSSL installation before entering it into Cloudflare:
 
```sh
openssl pkcs8 -topk8 -nocrypt -in github-app-private-key.pem -out github-app-private-key-pkcs8.pem
```

Never commit either file or paste its contents into chat, issues, logs or pull requests.

## Configuration and secrets

Non-secret variables in `wrangler.jsonc`:

- `DIAGNOSIS_ENABLED=false` — safe default; the webhook returns 503 until explicitly enabled.
- `MODEL_ID=@cf/google/gemma-4-26b-a4b-it`.
- `MAX_DAILY_ANALYSES=3`.

Required Worker secrets, not committed to this repository:

- `GITHUB_WEBHOOK_SECRET`: GitHub webhook secret, at least 32 characters.
- `GITHUB_APP_PRIVATE_KEY`: PKCS#8 PEM private key for the dedicated App.

Required Worker variable:

- `GITHUB_APP_ID`: numeric App ID.

The Cloudflare account should create a separate Worker named `berkah-pos-android-pr-repair-staging`. Do not point it at `berkahtigaputeri.co.id`, attach the licensing D1 database, reuse Production secrets, or rename/reconfigure `berkah-pos-licensing`.

## Local verification

Requires Node.js 20 or newer. The test suite has no runtime npm dependencies and does not contact GitHub, Cloudflare or an AI provider.

```sh
npm run verify
```

Do not run `wrangler dev` for AI-inference validation without an approved cost allowance. Cloudflare documents that Workers AI local development still calls the account's remote AI service and incurs usage. Tests intentionally use no AI binding invocation.

## Staging deployment gate

This branch contains source and test configuration only. A staging deployment has **not** been performed.

Before staging activation:

1. Review and merge the source PR under the normal repository review/check policy.
2. An authorized Cloudflare account operator creates the isolated staging Worker and its SQLite-backed Durable Object namespace using this Wrangler config.
3. An authorized GitHub App operator creates the dedicated App and installs it only on `berkah-pos/btp`.
4. Configure the webhook endpoint and Worker secrets/variables directly in the respective provider consoles/approved CLI. Do not transmit secret values through chat.
5. Keep `DIAGNOSIS_ENABLED=false` until the signed webhook, token permission, run/PR filtering, log byte caps, idempotency and comment behavior are verified in staging.
6. Enable diagnosis only after the owner accepts the AI log-processing and usage implications.

No Cloudflare account credentials or Cloudflare deployment connector were available during source preparation, so no Wrangler upload/deployment, Worker URL, live webhook delivery or live AI diagnosis is claimed here.

## Existing alternative

Android PR #185 (`feat/android-pr-ai-repair-agent-20261227`) contains a separate GitHub Actions-based automatic repair design that can write validated commits to PR branches after separate App/OpenAI setup. It is not this Worker. Do not activate both paths until the owner explicitly chooses whether they should coexist. This Worker deliberately remains read-only even when enabled.
