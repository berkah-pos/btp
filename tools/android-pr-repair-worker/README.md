# BERKAH POS Android PR Auto-Repair Worker

An isolated Cloudflare Worker that receives GitHub Android CI failure webhooks and can create a **bounded repair commit on the affected pull-request branch**. It does not push to `main`, bypass branch rules, approve, or merge pull requests.

The Worker lives under `tools/android-pr-repair-worker/`. It is not part of the Android app and is isolated from the separate `berkah-pos-licensing` Production Worker.

## What happens

1. GitHub sends a signed `workflow_run.completed` webhook for a failed `Android CI` run.
2. The Worker verifies the raw-body HMAC, exact repository identity, event and same-repository PR eligibility.
3. A SQLite Durable Object deduplicates the run and stores a persistent repair job. Its alarm processes the job outside the webhook request lifetime.
4. The Worker re-fetches the run and PR, checks the exact PR head SHA, and retrieves at most three failed-job logs with strict download/context limits and credential redaction.
5. Workers AI receives only those bounded logs and the contents of existing, modified files that pass the UI-only path allowlist.
6. The model may propose complete replacements for up to three existing Kotlin UI or XML layout files. The Worker validates the response schema, path, file identity/SHA, UTF-8 content, NUL absence, byte limits and unchanged-file rejection.
7. The Worker checks the original Git tree mode, creates Git blobs/tree/commit, rechecks the PR and branch head, then performs a **non-force update of that PR branch only**.
8. The new PR commit triggers the normal Android CI again. The agent never merges the PR.

## Automatic repair boundary

Eligible input is limited to failed `Android CI` runs from one open, same-repository PR targeting `main`. Forks, stale heads, closed PRs, non-Android-CI runs, multiple-PR events and unsafe changes are rejected.

The repair allowlist is limited to existing UI/presentation/screen Kotlin sources and layout XML. Payment, QRIS, licensing, authentication, sales, stock, inventory, checkout, transactions, financial logic, database/migrations, cryptography, signing, Gradle/build files, tests, workflows, ViewModels, repositories, DAOs, services, managers and domain source are excluded.

Limits are deliberately small: three failed jobs, bounded logs and source context, three changed files maximum, 32 KiB per replacement file, 64 KiB total output, two repair commits maximum, and a daily repair quota defaulting to three. Unsafe/unclear model output is rejected. A normal Android CI run must validate any generated commit; human review is still required before merge.

## GitHub App

Create a dedicated GitHub App and install it only on `berkah-pos/btp`.

Required repository permissions:

| Permission | Level | Purpose |
|---|---|---|
| Actions | Read-only | Read the workflow run, jobs and logs |
| Pull requests | Read-only | Revalidate PR metadata and exact head |
| Contents | Read and write | Read source and create a commit on the PR branch |

Do not grant Administration, Issues, Actions write, branch-protection bypass, or access to other repositories. The Worker requests an installation token scoped to repository ID `1474087252` and verifies the returned repository and permissions before using it.

Configure the GitHub App webhook for the `workflow_run` event and `completed` activity. Its webhook URL is the deployed Worker endpoint:

```text
https://berkah-pos-android-pr-repair-staging.<account-subdomain>.workers.dev/webhooks/github
```

The exact account subdomain is supplied by Cloudflare after the staging Worker is deployed. Set the same webhook secret in the App and Cloudflare. Do not paste secret values into chat or commit them.

## Cloudflare configuration

Worker name: `berkah-pos-android-pr-repair-staging`

The Wrangler config uses a separate SQLite Durable Object namespace and Workers AI binding. It has no D1, no licensing Worker binding, no custom domain, and no Production route. `REPAIR_ENABLED=false` is the safe default.

Required Worker variables/secrets:

| Type | Name |
|---|---|
| Variable | `REPAIR_ENABLED` — keep `false` until staging configuration is checked |
| Variable | `GITHUB_APP_ID` |
| Variable | `MODEL_ID` |
| Variable | `MAX_DAILY_REPAIRS` |
| Secret | `GITHUB_WEBHOOK_SECRET` |
| Secret | `GITHUB_APP_PRIVATE_KEY` — PKCS#8 PEM |

The private key must be PKCS#8 PEM. Convert an App-generated PKCS#1 PEM locally with an approved OpenSSL installation if required; never commit or paste the key.

## Activation order

1. Merge the Worker implementation PR only after its checks and review pass.
2. Deploy the isolated staging Worker using its Wrangler config.
3. Create/install the dedicated GitHub App with only the three listed repository permissions.
4. Configure the webhook URL and required variables/secrets directly in GitHub/Cloudflare.
5. Keep `REPAIR_ENABLED=false` while checking webhook delivery, App token scope, queue processing and the PR-branch-only write boundary.
6. Enable `REPAIR_ENABLED=true` for staging only after those checks. No Production licensing Worker, D1, secrets, routes, keys, payments, POS data or Android app source are changed by this Worker PR.

This repository change does not itself deploy Cloudflare or configure owner-controlled GitHub App/Cloudflare credentials. Those are separate owner-side activation steps.
