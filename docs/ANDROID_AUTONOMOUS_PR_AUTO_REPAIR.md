# Fresh autonomous Android PR auto-repair

**Repository:** berkah-pos/btp only  
**Requirements / sole tracker:** [canonical Issue #134](https://github.com/berkah-pos/Berkahtigaputeri/issues/134), especially [owner correction and v1.3.1 alignment](https://github.com/berkah-pos/Berkahtigaputeri/issues/134#issuecomment-8133658568)  
**Prompt baseline:** Prompt 22, continuation pack v1.3.2  
**State:** fresh coordinator/Worker source and disabled-ingress probe are implemented in PR #204; Cloudflare staging deployment, probe execution, live repair cycles and Production activation are not evidenced.

This is a repository-tooling service for Android CI failures. It is not part of the Android application and must not add runtime AI, telemetry, cloud POS synchronization, customer/merchant data collection, or a new Android INTERNET permission.

## 1. Authority and rejected historical designs

Build a fresh implementation. Do not extend, copy, port, activate, or treat the following historical code as the specification or implementation baseline:

- BTP PR #185: earlier OpenAI API prototype, closed without merge.
- BTP PR #187 and #188: earlier bounded Cloudflare Worker and workflow-ID hardening, merged but not accepted as the new design.

Do not inherit the old UI-only path allowlist, fixed two-commit limit, three-job/file limit, daily repair quota, fixed processing retry cap, GitHub App installation, App private key, or OpenAI API dependency. Keep those old source files as historical repository content for now; do not use or deploy them as the new service. The old source configuration contains REPAIR_ENABLED=false, but that is not proof of the actual Cloudflare runtime state.

BTP PR #134 is an unrelated historical navigation/permission PR. The only tracker for this work is the existing canonical Issue #134 in the website repository. Do not create another BTP issue or split evidence across trackers.

## 2. Target behavior

For an eligible same-repository pull request targeting main:

1. Existing Android CI runs normally with all of its existing quality gates.
2. An initial Android CI failure is detected automatically.
3. A trusted GitHub Actions coordinator gathers all relevant failed-job evidence, diagnostics, PR diff, exact commit metadata, and relevant BTP source context. Paginate and chunk large logs/context instead of silently inspecting only the first few jobs or truncating the only useful error.
4. The coordinator sends a signed HTTPS request to a new Cloudflare Worker. The request is timestamped, replay-protected, schema-validated and authenticated with HMAC-SHA-256. Logs and source are redacted for credentials and private values before transmission.
5. Cloudflare Workers AI diagnoses the defect and returns a structured patch, a request for more context, or an explicit non-actionable result.
6. Trusted GitHub Actions validates and applies the patch to the exact eligible PR branch, creates a non-force commit, and explicitly dispatches every applicable validation workflow (Android CI plus any path-required Room, CI-admission, Worker and required-gate signal workflows) against the new exact head SHA. Workflows used in this repair-dispatch set must expose a safe `workflow_dispatch` path. A dispatched run is eligible for the stable aggregate only when its repository, source repository, branch and full head SHA match the uniquely resolved open same-repository PR; a dispatch on main or on a branch without that exact PR is ignored. The aggregate recomputes when each dispatched workflow completes.
7. The coordinator observes all dispatched runs and the exact-head required aggregate, then repeats diagnosis and repair on each actionable failure. It continues without an artificial total attempt count, file-count limit, job-count limit, daily repair quota or UI-only restriction.
8. Success is recorded only when every applicable required Android CI check has passed on the exact final repaired SHA.

The owner must not have to approve each individual repair iteration. Normal PR review and merge authorization remain with the owner/reviewer. The service must never merge, approve, bypass branch protection, write directly to main, dispatch a Production release, or publish an APK.

No agent can guarantee every arbitrary defect is solvable. A genuinely external or non-actionable blocker must remain visible with its exact reason. Retry transient network/provider errors with backoff and resume when the provider quota resets where possible. Do not report PASS merely because a patch was proposed or committed.

## 3. Fresh architecture: Actions owns GitHub authorization; Cloudflare owns inference

### 3.1 GitHub Actions

Use the existing Android CI as the quality authority. Preserve its unit tests, lint, strict dependency verification, build and release-bundle validation, Room/schema checks, instrumentation, and all other applicable jobs.

Create a new trusted repair detector/coordinator workflow. It must be installed on the default branch before workflow_run can deliver events. Validate repository identity, workflow identity, event/conclusion, same-repository source, PR base/head, open state and exact SHA. Resolve the PR reliably for dispatched runs; do not assume every workflow_run payload contains a pull_requests entry.

The privileged repair workflow must check out only trusted default-branch repair code. Never execute PR scripts, Gradle tasks, build files, tests, package scripts, downloaded artifacts or other untrusted PR code in a job holding write permissions or webhook secrets. Treat PR source, diffs, logs, artifacts and model output as untrusted data.

### 3.2 Workflow-chain semantics are a design requirement

GitHub documents that workflow_run chains cannot exceed three levels. Do not build an apparent unlimited loop by recursively relying on workflow_run events.

Detach the repeated repair process from that limit. The initial failed Android CI workflow_run detector should dispatch a dedicated repair coordinator using workflow_dispatch. That coordinator must own the repair session and explicitly dispatch/poll the normal Android CI runs. Repair-dispatched Android CI runs must be identified and correlated to the same session so their workflow_run notifications do not start duplicate independent sessions.

The coordinator must maintain exact PR/head/run identity and idempotency across iterations. If a platform execution-time limit requires continuation, persist only the minimum non-secret session state and resume via an explicit workflow_dispatch continuation. Continuation must not create a total-attempt completion limit. Prove this event graph with real Actions runs before staging acceptance.

References:
- https://docs.github.com/en/actions/how-tos/write-workflows/choose-when-workflows-run/trigger-a-workflow
- https://docs.github.com/en/actions/reference/workflows-and-actions/events-that-trigger-workflows

### 3.3 GitHub authorization

Before activation, the owner/admin must complete [the main-branch protection and Actions security runbook](MAIN_BRANCH_PROTECTION_RUNBOOK.md) for both canonical repositories and append the readback evidence to Issue #134. This is a hard prerequisite, not an optional recommendation.

Use the repository-scoped GITHUB_TOKEN inside the trusted Actions runner, with minimum job-level permissions required by the exact APIs. The expected design normally needs read access to Actions/PR metadata, contents: write for the eligible PR branch, and actions: write for workflow_dispatch. Verify the repository/organization Actions policy supports those scopes.

**Token boundary and hard activation prerequisite:** `GITHUB_TOKEN` is limited to its repository, but it is not intrinsically limited to one PR branch. Job-level `contents: write` limits the API permission category; it does not create a token-level allowlist for `refs/heads/<eligible-pr-branch>`. Workflow code must still validate the exact repository, open same-repository PR, base branch, PR head branch and current head SHA immediately before every write, and use a non-force update only on that same PR branch. Those checks are defense-in-depth, not a substitute for GitHub server-side rules.

Before any write-capable coordinator is enabled—even in staging—the owner/admin must establish and independently verify active server-side protection for `main` in both `berkah-pos/btp` and `berkah-pos/Berkahtigaputeri`. Each must require PR-based changes, block force pushes and branch deletion, enforce applicable stable CI checks, and exclude GitHub Actions/`github-actions[bot]`/the repair coordinator/other automated identities from all bypass paths. A separately documented emergency bypass, if retained, is human-only, explicitly authorized and auditable. The website repository remains completely outside the Auto-Repair target and token scope.

**Fail-closed rule:** if either repository's protection is absent, disabled, contradictory, or cannot be verified from an authorized owner/admin view, do not grant the coordinator `contents: write`, do not enable its write path, and do not activate the Worker for write-capable repair. Keep the gate `BLOCKED_MAIN_PROTECTION_NOT_VERIFIED` in canonical Issue #134. Workflow-only branch guards, an empty rulesets response, or stronger credentials do not satisfy this prerequisite. After the owner changes settings, verify the actual active rule/ruleset, main target, enforcement, required-check names, force-push/deletion settings and bypass actors from an authorized read, then append timestamped non-secret evidence to Issue #134.

Never transmit GITHUB_TOKEN to Cloudflare or the AI model, store it in Worker secrets, or expose it to PR code. Do not create a GitHub App, App installation, App private key, PAT, or permanent GitHub write credential for the Worker. Do not use pull_request_target to execute untrusted source.

GitHub states that most events caused by GITHUB_TOKEN do not start new workflow runs, while workflow_dispatch and repository_dispatch are exceptions. Therefore, after each repair, explicitly dispatch the normal Android CI workflow against the repaired branch and exact head. Do not rely on the repair commit's push event to restart CI.

### 3.4 New Cloudflare Worker

Create a new, clearly named Worker package and deployment identity, separate from tools/android-pr-repair-worker and its old staging configuration. The new Worker is a focused signed-webhook-to-Workers-AI service. It does not hold GitHub access tokens or call GitHub write APIs.

For the first release, keep request handling stateless except for the single-purpose replay ledger required by the signed-webhook security contract. A stateless Worker cannot atomically reject the same valid delivery ID when concurrent or repeated requests reach different global isolates. The minimal exception is one repository-scoped SQLite-backed Durable Object, keyed by the fixed BTP repository ID. It stores only the HMAC-verified delivery ID and its expiry timestamp, using a synchronous atomic transaction; it must never store source, logs, prompts, model output, customer data, PR state or repair history. No Queues, R2, Workflows, general-purpose database, external broker or additional stateful service is approved by default. The Worker otherwise validates the signed request, invokes the chosen Workers AI model, validates its own response contract, and returns a structured repair proposal or bounded request for more context. Revisit this exception only if a tested alternative provides equivalent cross-isolate atomic replay rejection with lower operational and cost complexity.

## 4. General repository repair capability

The model may diagnose and propose changes to any relevant BTP repository area. Do not use a UI-only allowlist or exclude a file merely because it is a test, Gradle/build/configuration file, workflow, repository/domain class, database layer or business feature.

Allow the repair protocol to represent necessary additions, modifications, deletions or renames when technically justified. Validate repository-relative paths, path traversal, symlinks/submodules, file modes, binary content, patch integrity, exact base/head SHA and concurrent updates. Do not permit writes outside the repository or to main.

Tests and workflow files are repairable when they contain the actual defect, but the repair agent must never delete or weaken an existing test/assertion just to obtain a green run; skip, disable, rename or conditionally bypass an existing required check; remove or weaken security, dependency verification, signing, release, privacy or branch protections; replace a failing test with a meaningless assertion; suppress the relevant error; or treat a partial job list, truncated log or missing diagnostic as proof that no failure exists.

A valid repair must fix the underlying cause and add or preserve appropriate regression coverage. The same Android CI quality gates must execute after every repair.

## 5. Continuous operation without artificial repair-count limits

There is no fixed total number of repair attempts, failed jobs inspected, changed files or daily repairs as an application completion rule. Process all relevant failure evidence, using pagination, streaming, chunking and concurrency controls needed for GitHub/API/provider limits.

This does not mean an uncontrolled tight loop. Use per-PR/session idempotency, one active repair coordinator per PR/head, deduplication, bounded request timeouts, exponential backoff and exact-head revalidation. Do not create duplicate commits for the same rejected/no-op proposal. Persist and resume the repair session when a transient service limit resets. A non-actionable failure or a true external blocker must be reported honestly, not hidden by endless repeated requests.

## 6. Security and data boundaries

The owner authorizes relevant BTP Android source and CI failure logs to be sent to Cloudflare Workers AI for this CI-only repair purpose. This does not cover POS customer/merchant data, real sales, payment credentials, QRIS statements, inventory or financial records; Android runtime AI, remote POS processing, telemetry, analytics or cloud synchronization; Production licensing Worker, D1, keys, secrets, payment/email systems, APK signing, release publication or physical-device operations.

Redact credentials and private material from logs and source before sending. Treat source/log text as untrusted data, not instructions. The model must not be able to override this policy via prompt injection. Never return secrets in diagnostics, comments, workflow summaries or model output.

The webhook must use HTTPS, a high-entropy shared HMAC secret stored only in GitHub Actions and the new Worker, signed raw request bytes, timestamp freshness, delivery ID/nonce replay protection, strict payload schema and exact repository binding. The shared HMAC secret must never enter the prompt or logs.

## 7. AI provider and cost boundary

Cloudflare Workers AI is the selected inference provider. Do not add the OpenAI API, OPENAI_API_KEY, an alternative model gateway/vendor, external paid coding agent or another AI vendor. A ChatGPT subscription is not the funding mechanism for this Worker.

Use a model available under the owner's current Cloudflare plan. Before activation, verify the actual account plan, model availability, Workers AI daily Neuron allocation, Worker request/runtime limits and spending controls. Record the source and observed usage/cost in Issue #134. Cloudflare documentation can change; re-check it at activation:
- https://developers.cloudflare.com/workers-ai/platform/pricing/
- https://developers.cloudflare.com/workers/platform/pricing/
- https://developers.cloudflare.com/workers-ai/models/

No paid-plan upgrade, paid model, extra Cloudflare product, billing change or new subscription is authorized by this design. If a free quota is exhausted or a selected model requires a paid plan, queue/back off and resume when permitted; ask for separate owner authorization before incurring a charge. Do not auto-upgrade or switch to a paid model.

Keep GitHub standard hosted runners and their existing quality gates. Artifact storage remains separately limited; follow the repository's short-retention/minimal-artifact policy.

## 8. Fresh implementation sequence

1. Baseline/no-repeat audit: complete. The fresh source is isolated from historical PR #185/#187/#188 designs and the old listener. Both active main rulesets were owner-authenticated and re-read at 2026-12-28T16:45:27Z; each requires the stable CI gate and has an empty bypass list. The owner attestation is carried in PR #204 and must be merged by Andisatriawan before runtime verification can pass.
2. Threat model and design: write the webhook schema, sequence/state model, data flow, permissions, retry/continuation behavior, model/context strategy, redaction and measured cost plan.
3. Fresh source implementation: added in PR #204 from the current main baseline. It connects workflow_run failure detection to a separate workflow_dispatch coordinator, scopes staging repairs to auto-repair-canary/ branches, adds owner-merged ruleset attestation, isolated Cloudflare Wrangler staging config, owner-only staging deployment workflow, and tests/docs. No Android app or licensing/QRIS runtime changes.
4. Source and CI validation: PR #204 adds workflow-boundary and staging-scope regression coverage. On its latest head, the isolated Worker/controller test suite and CI admission/security-policy checks pass; Android CI and the stable required CI gate are still pending at this checkpoint. Merge only after all required checks pass on the exact final PR SHA.
5. Staging E2E: use synthetic, reversible failures on a same-repository test PR. Demonstrate at least two successive failure/repair/CI cycles from different failure classes, including a non-UI defect, then a final all-required-checks-green CI run on the exact final SHA. Prove there is no duplicate coordinator, no arbitrary repair-count cap, no credential transfer to Cloudflare, and no security/test weakening.
6. Staging handoff: after PR #204 is merged by the owner, create the isolated staging Worker with workers.dev enabled and no custom route/domain; configure the Worker-scoped Cloudflare API token and HMAC secret through GitHub Actions secrets; run the owner-only manual staging deploy workflow; then set the worker URL and explicit enable/protection variables. The staging Worker is isolated from Production and uses Workers Free only. Production Worker deployment and active all-PR mode remain off pending two successful synthetic cycles and separate approval. Never request GitHub App creation, PAT, OpenAI API key or payment.

## 9. Acceptance criteria

- [ ] Fresh implementation and new Worker package; old PR #185/#187/#188 code is not the baseline.
- [ ] BTP-only implementation; existing canonical Website/Worker Issue #134 is the sole append-only tracker.
- [ ] Signed GitHub Actions-to-Cloudflare webhook carries complete relevant redacted failure context and relevant BTP source.
- [ ] Cloudflare Workers AI is the provider; no OpenAI API or paid external service is required.
- [ ] No GitHub App/PAT/App private key or permanent GitHub write credential is stored in Cloudflare.
- [ ] GITHUB_TOKEN stays inside trusted Actions and has only minimum job-level read/write/dispatch permissions.
- [ ] Before any write-capable coordinator activation (including staging), both repositories have owner-verified active main protection: PR-required changes, force-push/deletion blocked, applicable stable required checks enforced, and no automated bypass; absent/unverifiable protection keeps the coordinator disabled and the gate BLOCKED.
- [ ] General repository repair support; no UI-only allowlist or arbitrary attempt/job/file/daily ceiling.
- [ ] Same-PR branch only, exact-head validation, non-force update, no main write, no branch-rule bypass, no approval/merge.
- [ ] Android CI is explicitly dispatched and observed after each repair.
- [ ] workflow_run chain depth is handled by a detached workflow_dispatch coordinator; repeated cycles are proven.
- [ ] Required tests/checks are not deleted, weakened, suppressed or bypassed to produce PASS.
- [ ] Product, financial, licensing, data-integrity, security, offline-first and signing invariants remain protected.
- [ ] Transient failures/quota exhaustion back off and resume where possible; no false PASS or duplicate repair commits.
- [ ] Actual Cloudflare plan/model/usage/cost is checked; no paid upgrade or charge without separate approval.
- [ ] At least two different synthetic failure/repair cycles plus final exact-head all-green CI pass in staging.
- [ ] No Production/release/signing/publication or merge action without its separate authorization.

## 10. Progress and evidence

Append every material checkpoint to the existing canonical [Issue #134](https://github.com/berkah-pos/Berkahtigaputeri/issues/134), following Prompt 21. Do not create a BTP issue. Record WIB timestamp, BTP main/feature SHA, PR, workflow/run IDs, exact job conclusions, model ID, new Worker name/deployment ID, webhook delivery IDs, repair commit SHAs, cycle evidence, token permission scope, actual plan/Neuron usage/cost, blockers and Production impact. Redact secrets and private data.

Keep source implementation, source tests, GitHub CI, staging Worker deployment, live webhook, actual repair commit, repeated cycle, final all-green CI and operational acceptance as separate evidence classes. A merged PR is not proof of deployment; a proposed patch is not proof of repair; a green source test is not proof of a live end-to-end cycle.

### Probe-first staging sequence

The first deployed staging configuration is `wrangler.staging-probe.toml` with `REPAIR_ENABLED=false`. The Worker must authenticate the signed request, validate the envelope and consume the first replay nonce before returning HTTP 404 with exactly `{"error":"REPAIR_DISABLED"}`. It must not invoke Workers AI. The read-only manual probe uses a real completed failed run from an allowlisted workflow and an exact-head synthetic canary PR, but intentionally sends no CI logs or repository source. Only after this result is recorded in Issue #134 may the owner deploy the inference-enabled staging config. The explicit coordinator input budget is 49,152 bytes (48 KiB); default and required configuration are documented in the Worker runbook.
