# Android PR AI Repair

The workflow only triggers after this workflow file is present on the repository default branch. It remains inactive until an owner configures `OPENAI_API_KEY`, `BTP_REPAIR_GH_APP_PRIVATE_KEY`, `OPENAI_REPAIR_MODEL`, and `BTP_REPAIR_GH_APP_ID`. This change does not configure, request, or store credential values.

## Trust boundary

- Trigger: completed failure of the existing `Android CI` workflow only.
- Only same-repository, open pull requests targeting `main` are eligible. Fork PRs are rejected.
- The repair workflow checks out trusted `main` code. It fetches the PR ref as Git objects only and never executes PR scripts, build files, tests, or actions.
- The model receives only the last 32 KiB of each of at most three failed-job logs (the runner keeps a 5 MiB rolling tail buffer per job) and at most the first 48 KiB of the PR diff as untrusted data. Each stream is bounded in memory. It is instructed to ignore embedded instructions.
- Patches may modify at most eight existing Kotlin/XML UI files only under UI/presentation/screens packages in `app/src/main/java` or `app/src/main/kotlin`, plus `app/src/main/res/layout`. Product, cashier, checkout, dashboard/financial, transaction, QRIS, licensing, backup and other sensitive areas are excluded, as are ViewModels, repositories, DAOs, validators, parsers, services, models and other state/domain source types. Binary files, file-mode changes, tests, workflows, build files, and release/signing files are rejected.
- The patch must pass `git apply --check`; changed paths are checked again after application. The PR head SHA is rechecked immediately before the Git ref update. The update is non-force and has the exact run head as its parent.
- At most two consecutive repair commits are allowed. Existing Android CI validates the resulting commit. No auto-merge is performed.

## Required configuration (owner action; not performed)

- Actions secret: `OPENAI_API_KEY`.
- Actions secret: `BTP_REPAIR_GH_APP_PRIVATE_KEY`.
- Actions variable: `BTP_REPAIR_GH_APP_ID`.
- Install a dedicated GitHub App only on `berkah-pos/btp` with the single repository permission `contents:write`. It does not need Actions or Pull requests permissions. Do not add it as a branch-protection bypass actor.
- Actions variable: `OPENAI_REPAIR_MODEL` (an owner-selected model supported by the OpenAI API account).
- Missing credentials or a rejected/no-safe patch make the repair job fail visibly; a skipped repair is never reported as a successful repair.
- The workflow keeps `GITHUB_TOKEN` read-only (`actions:read`, `contents:read`, `pull-requests:read`). Only after PR/SHA and patch validation does trusted workflow code mint a short-lived GitHub App installation token scoped to this repository. The app token has only `contents:write`; it is never exposed to PR code. Do not configure the App as a branch-protection bypass actor. Protected PR branches may still reject its update; the workflow stops rather than bypassing protection.

## Diagnostic-only cases

Failures involving tests, Gradle, workflow configuration, payment/QRIS, licensing, inventory, sales, database, authentication, cryptography, or release signing are outside the automatic patch allowlist and require human repair.

## Local checks

```sh
node --test .github/scripts/repair/repair-lib.test.mjs
```

No API key is needed to run these tests.