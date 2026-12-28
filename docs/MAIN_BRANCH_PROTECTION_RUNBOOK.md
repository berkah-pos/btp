# BERKAH POS — owner runbook for main-branch and Actions security

**Applies to both canonical repositories**
- `berkah-pos/btp` — Android application and the only Prompt 22 Auto-Repair implementation target.
- `berkah-pos/Berkahtigaputeri` — website/licensing Worker; outside the Auto-Repair implementation, remote-AI payload and write-token scope.

**Canonical tracker:** [Issue #134](https://github.com/berkah-pos/Berkahtigaputeri/issues/134)  
**Security finding:** [Issue #134 comment #8134224579](https://github.com/berkah-pos/Berkahtigaputeri/issues/134#issuecomment-8134224579)  
**Status at this document's creation:** `BLOCKED_MAIN_PROTECTION_NOT_VERIFIED`. This guide is instructions, not evidence that settings are enabled.

## 1. Security objective and hard gate

Before enabling any write-capable Prompt 22 coordinator (including a staging coordinator that can create or update Git refs), an authorized repository/org admin must establish and independently verify effective server-side protection of `main` in **both** repositories.

The active policy must enforce:
1. Changes to `main` must arrive through a pull request.
2. Force pushes to `main` are blocked.
3. Deletion of `main` is blocked.
4. Applicable, stable required CI status checks are enforced before merge.
5. No automated identity—GitHub Actions, `github-actions[bot]`, a repair workflow, GitHub App, or service account—can bypass these controls.

Keep the bypass list empty. Do not add the repository-admin role, maintain/write roles, GitHub Actions, an app, a team, or a bot as an automated bypass. Any emergency human exception is a separate owner decision; do not create one as part of the Auto-Repair setup. A GitHub administrator can still edit or disable repository settings, so administrative access must remain limited and auditable.

**Why this is mandatory:** `GITHUB_TOKEN` is repository-scoped, not PR-branch-scoped. A job-level `contents: write` permission does not restrict that token to one PR branch. The workflow must validate the exact eligible PR and head before each write, but those checks are application logic—not a server-side token boundary. Main protection is the server-side backstop that rejects direct main updates, force pushes and deletion when the automation makes a mistake.

If either repository is not protected, has an automated bypass, has incomplete required checks, or cannot be independently verified by an authorized admin, stop. Do not grant the Auto-Repair job `contents: write`; do not enable the Worker write flow; retain `BLOCKED_MAIN_PROTECTION_NOT_VERIFIED` in Issue #134. Do not substitute a PAT, GitHub App, stronger token, workflow-only branch guard or force push.

## 2. Configure a branch ruleset in each repository

An authorized repository administrator (or custom role with GitHub's **edit repository rules** permission) should repeat these steps separately for each repository.

1. Open the repository on GitHub and select **Settings**.
2. In the left sidebar, open **Rules → Rulesets** (sometimes shown under **Code, planning, and automation → Rules → Rulesets**).
3. Select **New ruleset → New branch ruleset**.
4. Name it clearly, for example `BERKAH POS — protect main`.
5. Set enforcement to **Active**. A Disabled ruleset does not protect anything.
6. Under target branches, include the default branch `main`. Check the summary before saving; do not accidentally target only a similarly named feature branch.
7. Leave **Bypass list** empty. In particular, do not add:
   - Repository administrators, organization owners or the maintain/write roles as bypass actors.
   - GitHub Actions, `github-actions[bot]`, repair workflows, GitHub Apps or service accounts.
   - A team or app which can act automatically.
8. Enable the following rules:
   - **Require a pull request before merging**.
   - **Restrict deletions**.
   - **Block force pushes**.
   - **Require conversation resolution before merging**, if shown in the ruleset editor.
   - **Require status checks to pass before merging**, after completing Section 3 below.
9. Review any additional rules already supplied by organization-level rulesets. Do not remove an organization rule to make a repository setting appear simpler. The effective policy is the combination of all applicable rulesets.
10. Save the ruleset as **Active**. Repeat for the second repository.

### Review approvals without creating a single-maintainer deadlock

The PR requirement does not itself require an approval; GitHub documents that a pull request can be required without an approval. Set one independent approval when a qualified second reviewer is available and the repository has a verified reviewer/CODEOWNERS setup. If there is no qualified second reviewer, do not invent a reviewer or create an unusable release gate: retain the PR requirement and required checks, and keep merge authorization with the human repository owner. This does not authorize Auto-Repair to approve or merge.

Do not enable signed-commit or linear-history requirements as part of this change unless the owner separately verifies that all existing human and bot commit paths can satisfy them. They are not substitutes for the five core controls above.

## 3. Select required checks safely (do not guess names)

Required status checks must be the real, stable check contexts emitted by the repository's normal PR validation. Do not copy names from an old run, and do not require a check that legitimately does not run for a particular path/event.

For each repository:

1. Inspect several recent successful and unsuccessful pull-request runs covering documentation-only, ordinary application/source, workflow/configuration, and any relevant Room/schema or release-validation paths.
2. Record the exact check names, their GitHub App/source, whether they appear on every relevant PR, and whether they can be skipped by path filters or conditions.
3. Require the stable checks that represent the actual quality/security gates.
4. Do not require a conditional/path-filtered child job directly if GitHub can report it as skipped. A skipped job is not a pass. If all required work cannot be represented by stable contexts, first implement a **stable aggregate check** that always emits one final success/failure after evaluating the applicable child jobs (including intentionally skipped children), then require that aggregate.
5. Do not invent a check name or mark an unrelated preview/deployment job as a required quality gate. Keep the website's Pages preview check distinct from licensing Worker Production deployment/runtime acceptance.
6. Save the exact required check names and source identities into Issue #134 along with the ruleset evidence.

Avoid selecting **Require branches to be up to date** until the selected required checks are stable and the team has tested the effect on the current PR/merge workflow. This setting can otherwise create unnecessary blocked PRs while checks are being selected or renamed.

## 4. Harden GitHub Actions repository settings

Repeat for both repositories:

1. Open **Settings → Actions → General**.
2. Under **Workflow permissions**, select **Read repository contents and packages permissions** (read-only default).
3. Ensure **Allow GitHub Actions to create and approve pull requests** is **off**. Auto-Repair does not need permission to approve or merge PRs.
4. Under **Approval for running fork pull request workflows from contributors**, choose **Require approval for all external contributors**. These are public repositories; approval only for first-time contributors is weaker because a previously merged external contributor no longer qualifies as first-time.
5. Preserve the existing Actions allowlist / full commit-SHA pinning policy. Do not restrict actions to only GitHub-owned actions if that would block the existing verified third-party actions; audit the existing workflow references first.
6. Save and record the effective setting. An organization/enterprise policy may override repository settings; where a control is inherited or locked, verify it at the organization/enterprise level rather than assuming the repository UI saved it.

These controls preserve normal CI while ensuring external fork workflows do not receive write credentials or secrets. Never use `pull_request_target` to check out or execute untrusted fork code.

## 5. Prompt 22 token and execution controls (BTP only)

Only after Sections 2–4 have been verified in both repositories:

- Keep workflow-wide permissions read-only (`contents: read` or stricter).
- Add write permissions only to the smallest trusted coordinator job that needs them. The expected write scopes are `contents: write` for a validated PR-branch commit and `actions: write` for explicit `workflow_dispatch`; use only the read scopes actually required for PR/check/run inspection.
- Do not put write permissions on the normal Android build/test jobs, fork-PR jobs, model-call job, or any job that runs code/build scripts/tests taken from the PR.
- The privileged job must use trusted workflow code from the protected default branch. PR code, diffs, artifacts, caches, build files, logs and model responses are untrusted data; never execute them in the privileged job.
- Resolve the PR and derive repository identity, base branch, head branch and current head SHA from trusted GitHub API data. Validate same-repository source, open PR state, base `main`, and exact head. Re-fetch/revalidate immediately before each write. Refuse stale/raced heads.
- Write only to the already-resolved PR head branch using a non-force update. Never derive the target repository or branch from model output. Never write `main`, approve, merge, or dispatch release/signing workflows.
- Keep `GITHUB_TOKEN` entirely within the trusted Actions runner. Do not send it to the Worker, Workers AI, webhook payloads, model context, logs, artifacts or issue comments. Cloudflare receives only the HMAC-authenticated, replay-protected and redacted diagnostic request.
- Explicitly dispatch normal Android CI against the exact repaired branch/head and observe the returned run/checks. Do not rely on the `GITHUB_TOKEN` push event to start the next workflow.
- Preserve concurrency/idempotency, exact-head validation, backoff and resumable continuation. Never weaken tests/checks to create a green run.

The Website/Worker repository is not the Auto-Repair implementation target. Do not install its webhook, Worker, repair workflow, AI context or token there.

## 6. Verify enforcement before changing the activation gate

Perform a read-only verification as an authorized owner/admin after saving settings. Do this for each repository and capture only non-secret evidence:

1. In **Settings → Rules → Rulesets**, confirm the ruleset is present, targets `main`, is **Active**, and shows the intended pull-request, deletion, force-push and status-check rules.
2. Confirm the bypass list is empty and inspect applicable organization-level rulesets. No automated principal may have bypass access.
3. Read the repository rulesets API:
   - `GET https://api.github.com/repos/berkah-pos/btp/rulesets`
   - `GET https://api.github.com/repos/berkah-pos/Berkahtigaputeri/rulesets`
   Then read each returned ruleset ID and confirm its target, enforcement, rules and bypass actors. An empty response means no repository-level ruleset was returned; it is not evidence of protection. Also check organization-level rulesets in the organization settings.
4. Confirm the GitHub Actions settings in Section 4 remain effective (including any inherited organization policy).
5. Open a harmless, unmerged test PR targeting `main`. Confirm GitHub reports the required PR/check conditions and that merge is blocked until every configured required condition is satisfied. Do not merge the test PR.
6. Do **not** test by pushing, force-pushing or deleting the real `main` branch. The active ruleset/API readback plus a non-merged test PR is the safe verification. Never use a destructive live-main test.
7. For classic branch protection instead of rulesets, inspect the exact branch protection rule, ensure administrators are included in restrictions / bypass is disabled where supported, and read back the branch-protection endpoint. Do not assume classic protection and rulesets are identical.

Important: the classic `branches/main/protection` endpoint and the repository rulesets endpoint represent different settings surfaces. When using rulesets, verify the actual active ruleset and its bypass list; do not rely only on a `main.protected` summary field. If an API read returns 403, 404, an incomplete result, or cannot expose bypass actors, the integration has not verified the control. Ask an authorized administrator to perform the readback and record the evidence.

## 7. Evidence required in canonical Issue #134

Append one owner/admin evidence record for each repository. Include:
- Exact repository and `main` branch.
- Ruleset name and ID (or exact classic protection rule identity).
- Enforcement status = Active.
- Target branch pattern includes `main`.
- Confirmation of PR requirement, force-push block, deletion restriction and required checks, with exact check names and source identities.
- Bypass list / effective bypass actors; explicitly confirm no automated identity can bypass.
- Confirmation of applicable organization-level policy.
- Actions defaults: read-only token, PR creation/approval permission off, external fork workflow approval set to all external contributors.
- UTC timestamp and WIB timestamp, person/role who verified, and non-secret GitHub settings/API evidence reference.
- Whether any setting inherited from organization policy.
- Any unresolved rule/check mismatch.

Only after both repository evidence records are complete may the owner authorize a separate activation-readiness review. This runbook does not itself enable the repair coordinator, grant token permissions, deploy the new Worker, register a webhook, or authorize staging/Production operations.

## Official GitHub references

- [Create repository rulesets](https://docs.github.com/en/repositories/configuring-branches-and-merges-in-your-repository/managing-rulesets/creating-rulesets-for-a-repository)
- [Available rules for rulesets](https://docs.github.com/en/repositories/configuring-branches-and-merges-in-your-repository/managing-rulesets/available-rules-for-rulesets)
- [Manage repository rulesets](https://docs.github.com/en/repositories/configuring-branches-and-merges-in-your-repository/managing-rulesets/managing-rulesets-for-your-repository)
- [Manage GitHub Actions settings](https://docs.github.com/en/repositories/managing-your-repositorys-settings-and-features/enabling-features-for-your-repository/managing-github-actions-settings-for-a-repository)
- [About protected branches](https://docs.github.com/en/repositories/configuring-branches-and-merges-in-your-repository/managing-protected-branches/about-protected-branches)

## 6. Stable required CI status — `BERKAH POS Required CI Gate`

The two repositories use the same final commit-status context:

`BERKAH POS Required CI Gate`

This context is published by `.github/workflows/required-ci-gate.yml` from trusted default-branch workflow code. It is a Git commit status (not a hand-created Check Run) because the aggregator uses the repository-scoped `GITHUB_TOKEN`. The publisher job's only write permission is `statuses: write`; workflow-level permissions remain read-only. No `contents: write`, `actions: write`, App, PAT, deployment token or bypass is granted.

### Execution and trust boundary

- BTP uses `required-ci-gate-signal.yml` to emit a PR event for every PR targeting `main`. Website uses its existing unfiltered `pull-request-check.yml` and `website.yml` PR workflows.
- The aggregator listens for completion of the named PR workflows. It checks the current open PR, exact head SHA, base branch, changed file list, and the corresponding GitHub Actions workflow runs.
- The aggregator checks out only the trusted default-branch commit associated with the `workflow_run` event. It does not check out a PR branch, download workflow artifacts, execute PR code, inspect diffs, or use untrusted cache contents.
- It reads only PR metadata, changed file paths and workflow-run metadata. It posts the status to the exact PR head commit through the GitHub commit-status API.
- Every completion event recomputes the status for that exact head. A missing or running applicable workflow is `pending`; any applicable workflow whose conclusion is not `success` produces `failure`; `success` is published only when all applicable workflow runs for that head are complete and successful.
- If the PR head changes while an older workflow event is processed, the stale event is ignored. A new PR head receives its own status evaluation.
- External-contributor workflows remain subject to the repository's all-external-contributor approval setting. Until an expected run is approved and completes, the aggregate remains pending.

### Workflow applicability

**BTP (`berkah-pos/btp`)**
- Every PR: required-CI signal.
- Android code/build/workflow/security paths: Android CI.
- Room, POS repository/domain/UI/navigation, Android test, schema and related build paths: POS and Room v1–v8 instrumentation.
- Workflow/allowlist/security-policy paths: CI Admission Check.
- Android PR Repair Worker source/docs/workflow paths: Android PR Repair Worker Tests.
- Historical artifact cleanup script/manifest/workflow paths: Owner-approved historical artifact cleanup.
- The dedicated `maintenance/dependency-verification-refresh` branch additionally requires Dependency Verification Metadata Refresh.
- Manual, push-only, feature-branch-only and signed-release workflows are not generic PR checks.

**Website (`berkah-pos/Berkahtigaputeri`)**
- Every PR: Pull request website validation and Website CI.
- Child 07 matrix/report/validator paths: Child 07 acceptance matrix validation.
- Historical artifact cleanup script/manifest/workflow paths: Owner-approved historical artifact cleanup.
- Worker 79/80 fingerprint and Worker 76 byte-rebuild dry-run workflows are **diagnostic-only**, not required CI gates. Their current comparison steps may report `NO_MATCH_INCONCLUSIVE` while the workflow concludes green; that outcome is not proof of content equivalence and must not be counted as a required-check PASS.
- Their runs remain separate diagnostics and must not block ordinary source PRs or be represented by the aggregate as successful validation.
- Manual D1, Production migration, backup/restore, Worker release/upload and other manual-only workflows are not generic PR checks. Cloudflare Pages preview remains a separate deployment-preview check, not part of this code-quality status.

The path policy is stored in `.github/scripts/required-ci-gate.py` in each repository and has self-tests run by the regular CI validation workflow. If a PR has more than 300 changed files (the API listing ceiling), the aggregator conservatively requires all path-scoped child workflows rather than silently omitting one.

### Activation procedure after merge

1. Merge the implementation PR only after the normal applicable PR checks pass and the owner reviews the diff.
2. Open representative follow-up PRs to exercise at least:
   - BTP documentation-only changes;
   - BTP Android/Room source changes;
   - BTP workflow/security configuration changes;
   - Website documentation-only changes;
   - Website Child 07 / worker-specific paths.
3. For each exact PR head, inspect the commit status API and confirm the context `BERKAH POS Required CI Gate` transitions from pending to success only after all applicable child workflows are successful. Introduce/observe a failed child workflow only through a genuine test failure; never weaken a gate to simulate a pass.
4. Confirm the context is emitted by GitHub Actions on the PR head and is visible in the repository ruleset required-check picker.
5. An authorized repository administrator then selects **Require status checks to pass**, chooses the exact context `BERKAH POS Required CI Gate`, and binds the expected source to **GitHub Actions**. Do not choose “any source.” GitHub documents that any person or integration with repository write permission can otherwise set a commit status. If GitHub does not offer a source-restricted GitHub Actions choice for this context, leave the rule disabled and stop; do not weaken the control or claim the gate is enforced. Do not require the path-filtered child jobs directly.
6. Re-read each ruleset via GitHub API and verify the required context and non-null `integration_id` for the GitHub Actions source, Active enforcement, main target, PR requirement, deletion restriction, force-push block and empty bypass list. Do not claim required-check enforcement before this readback.

**Current implementation PRs are not proof of effective ruleset enforcement.** The required-check selection remains deferred until the aggregator has been merged, exercised on representative PRs, and independently read back from both rulesets. Keep Prompt 22 write-capable automation disabled until this is complete.
