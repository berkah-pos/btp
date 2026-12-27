# Android PR Diagnosis Worker

**Gate:** `ANDROID_PR_DIAGNOSIS_WORKER`  
**Scope:** isolated Cloudflare staging Worker source, diagnosis-only.  
**Repository:** `berkah-pos/btp`.

The implementation lives in [`tools/android-pr-repair-worker/`](../tools/android-pr-repair-worker/README.md). This path is tooling, not Android application code.

## Operating contract

The Worker accepts only a valid HMAC-SHA-256 GitHub webhook for a completed, failed `Android CI` workflow run from a same-repository PR targeting `main`. It re-fetches and validates the run and PR, including the exact head SHA, then retrieves a maximum of three bounded failed-job logs and posts one structured diagnosis comment.

It does not retrieve a PR diff or source contents. The GitHub App token is restricted to the Android repository and to Actions read, Pull requests read and Issues write. The Worker has no Contents permission and contains no source-commit, branch-ref, merge, approval, or settings API path.

The diagnosis is advisory and must be checked by a maintainer. Payment, QRIS, licensing, authentication, financial calculations, database migrations, cryptography, release signing and Production configuration are human-review areas.

## Isolation

The Wrangler name is `berkah-pos-android-pr-repair-staging`. The config has a Workers AI binding and a SQLite-backed Durable Object, but no custom route, custom domain, D1 binding, Production secrets or reference to the separate `berkah-pos-licensing` Worker.

The Worker starts with `DIAGNOSIS_ENABLED=false`. The deployed service should remain disabled until the GitHub App, webhook secret, token permissions, log limits, deduplication and comment behavior have been verified in staging.

## Evidence status

- Source and offline tests: under PR review until the exact-head CI run completes.
- GitHub App: not created or connected by this source change.
- Cloudflare staging upload/deployment: not performed; no authenticated Cloudflare deployment capability was available during this task.
- Production Worker, D1, secrets, routes and traffic: untouched.
- Automatic patching and commits: intentionally excluded from this gate.

See the package [README](../tools/android-pr-repair-worker/README.md) for the setup contract, limits and operator checklist.
