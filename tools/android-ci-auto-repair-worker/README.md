# BTP Android CI Auto-Repair Worker

**Status:** trusted coordinator and staging Worker are deployed. PRs #214 and #215 are live in staging. This branch adds safe proposal-schema rejection categories and stricter prompt contract detail; those additions require a separate owner-approved staging deployment after merge. Production remains disabled.

This package is a fresh implementation for the Prompt 22 CI/developer-tooling exception. It is intentionally separate from the historical `tools/android-pr-repair-worker/` package. The historical PRs #185, #187 and #188 are not used as source or architecture.

## Trust boundaries

- The Worker accepts only a signed HTTPS request from the trusted BTP GitHub Actions workflow.
- HMAC-SHA-256 covers the exact raw UTF-8 request body. Timestamp, delivery ID, repository ID/name, workflow identity and PR identity are checked independently.
- A SQLite-backed Durable Object uses its synchronous KV API inside `transactionSync` to store delivery IDs/expiry timestamps and, only for the trusted Prompt 04 PR #247 contract, a monotonic per-session inference request count with a 90-day retention. Its atomic ledger rejects replayed/concurrent duplicate requests and any attempt to reset or exceed the two-request session budget. It does not store source, logs, customer data, model prompts or repair history.
- Cloudflare Workers AI is the only inference provider. Staging uses @cf/google/gemma-4-26b-a4b-it, which Cloudflare lists as available on Workers Free. Keep the account on Workers Free; the 10,000 Neurons/day limit is a hard ceiling. No paid plan, credits or overage is authorized.
- The Worker has no GitHub token, GitHub API client, repository-write capability, GitHub App, PAT or OpenAI API dependency.
- Model output is untrusted structured proposal data. It is not executed or applied by this Worker.
- The Android POS app, Room data, customer/merchant data, payments, licensing Worker, signing and release paths are outside this package.

## Request protocol

POST `/v1/diagnose` with:

| Header | Required value |
| --- | --- |
| `Content-Type` | `application/json` |
| `X-BTP-Timestamp` | 13-digit Unix milliseconds, matching `sent_at` |
| `X-BTP-Delivery-Id` | unique delivery ID, matching `delivery_id` |
| `X-BTP-Signature` | `sha256=<64 lowercase hex characters>` over the exact raw request body |

The schema uses `schema_version: 1`, exact repository metadata, open same-repository PR identity (including both base and head repository names), the exact full head SHA, and a workflow identity that must match both name and ID in `EXPECTED_WORKFLOWS_JSON`. The active allowlist contains six exact identities: Android CI, POS/Room instrumentation, CI Admission, Required CI Gate Signal, Android CI Auto-Repair Worker Tests, and Android PR Repair Worker Tests. The production, staging, and staging-probe Wrangler configurations are checked in CI against the coordinator's `ALLOWED_WORKFLOWS` list. Historical artifact cleanup and unrelated workflows are intentionally excluded. Each failed run is sent with its own exact workflow identity. Source and logs must be redacted by the trusted Actions sender before transmission; the Worker performs a second defensive redaction pass.

The Worker returns one of:

- `patch`: validated text-file operations for the trusted Actions-side validator to consider.
- `need_context`: requires one or more exact, safe repository-relative file paths; empty, unsafe, prose, and non-`need_context` path requests are rejected with safe schema categories.
- `non_actionable`: a reasoned, explicit non-actionable result.

Error responses use an allowlisted `error` code and an `inference_invoked` boolean where the execution phase is known. `PAYLOAD_NOT_ELIGIBLE` is returned for envelope validation failures before replay-guard consumption and before inference; the coordinator classifies this exact HTTP 422 response as `BLOCKED_PAYLOAD_NOT_ELIGIBLE`. Pre-inference failures (configuration, PR scope, input preparation, or replay guard) return `inference_invoked: false`. Provider failures and invalid model responses after entering `env.AI.run()` return `inference_invoked: true`. **True means the Workers AI binding call was invoked; it does not prove the provider accepted the request, that tokens were processed, or that Neurons were charged.** Raw provider messages, model output, credentials and request bodies are never returned. Unrecognized provider failures may include only a validated numeric `provider_http_status`.

| Safe Worker error | HTTP | Inference |
| --- | ---: | --- |
| `PAYLOAD_NOT_ELIGIBLE` | 422 | Not invoked; rejected before replay-guard consumption |
| `WORKER_CONFIGURATION_INCOMPLETE`, `WORKER_SCOPE_NOT_CONFIGURED` | 503 | Not invoked |
| `WORKERS_AI_BINDING_UNAVAILABLE`, `MODEL_ID_NOT_CONFIGURED`, `WORKER_INPUT_PREPARATION_FAILED` | 503 | Not invoked |
| `REPLAY_GUARD_UNAVAILABLE`, `REPLAY_GUARD_REJECTED` | 503 | Not invoked |
| `AI_PROVIDER_FAILURE` | 503 | Invoked; safe numeric provider HTTP status may be included |
| `AI_RESPONSE_EMPTY`, `AI_RESPONSE_NOT_JSON`, `AI_RESPONSE_TRUNCATED`, `AI_RESPONSE_SCHEMA_INVALID`, `AI_RESPONSE_UNSUPPORTED_SHAPE` | 502 | Invoked |
| `AI_DAILY_QUOTA_EXHAUSTED` | 429 | Invoked; no automatic retry |
| `AI_CAPACITY_UNAVAILABLE` | 429 | Invoked; separate bounded continuation only |
| `AI_ACCOUNT_BLOCKED`, `AI_MODEL_ACCESS_DENIED`, `AI_MODEL_AGREEMENT_REQUIRED` | 403 | Invoked; owner account/model review |
| `AI_MODEL_NOT_FOUND` | 400 | Invoked; owner model configuration review |
| `AI_MODEL_ID_INVALID` | 404 | Invoked; owner model configuration review |
| `AI_MODEL_DEPRECATED` | 410 | Invoked; owner model configuration review |
| `AI_PROVIDER_REQUEST_TOO_LARGE` | 413 | Invoked; reduce model evidence batch before a separate continuation |
| `AI_REQUEST_TIMEOUT`, `AI_REQUEST_ABORTED` | 408 | Invoked; no automatic retry |
| `AI_MODEL_REQUIRES_PAID_PLAN` | 403 | Invoked; owner review, no plan/model change |

The Worker never commits, dispatches CI, approves, merges, writes Git refs or reports a CI pass.

### Model response parsing and safe diagnostics

The Worker accepts a raw JSON proposal, a single Markdown JSON fence, or one balanced JSON object embedded in surrounding prose. All accepted candidates still pass the unchanged strict `validateProposal()` schema and patch-entry checks. The parser does not repair JSON, infer missing fields, coerce values, or weaken the schema.

Model response failures are separated into:

| Safe error | Meaning |
| --- | --- |
| `AI_RESPONSE_EMPTY` | The returned text is empty or whitespace only. |
| `AI_RESPONSE_NOT_JSON` | No parseable JSON object was present, or complete candidate JSON was malformed. |
| `AI_RESPONSE_TRUNCATED` | The object/fence is incomplete, or response metadata explicitly reports a length stop. |
| `AI_RESPONSE_SCHEMA_INVALID` | JSON parsed, but the object did not satisfy the proposal schema; a safe `schema_issue` category is included when recognized. |
| `AI_RESPONSE_UNSUPPORTED_SHAPE` | The Workers AI binding result did not expose a supported text field. |

For these errors the Worker returns only shape metadata: response character length, whether the trimmed text begins/ends with a code fence, whether opening/closing braces are present, an allowlisted finish-reason value (`length`, `stop`, `unknown`), and the extraction path (`raw`, `fenced`, `embedded`, `none`). Raw model text, JSON candidates, validator messages, provider diagnostics and credentials are never logged or returned. The Coordinator independently allowlists each diagnostic property before writing it to the run summary.

For `AI_RESPONSE_SCHEMA_INVALID`, an additional allowlisted `schema_issue` identifies only the failed schema rule, not the model-supplied value. Current categories include `SCHEMA_VERSION_INVALID`, `DECISION_INVALID`, `SUMMARY_INVALID`, `DIAGNOSIS_INVALID`, `REQUIRED_ARRAY_INVALID`, `PATCH_OPERATION_MISSING`, `PATCH_OPERATION_UNSUPPORTED`, `PATCH_PATH_INVALID`, `PATCH_CONTENT_INVALID`, `CONTEXT_REQUEST_INVALID`, `REGRESSION_TEST_INVALID`, `PATCH_DECISION_EMPTY`, and `NON_PATCH_HAS_OPERATIONS`. The operation category never includes the model-supplied string; missing/empty is separated from a non-empty unsupported operation value. Unknown validator failures map to `OTHER_SCHEMA_INVALID`. This category is intended to identify which contract clause to clarify; it is not permission to loosen the validator.

An unbalanced JSON object is classified as truncated/incomplete rather than treated as proof of a particular token limit. When the provider supplies a recognized length finish reason, that signal is included. The output budget remains unchanged; it is not increased to mask truncation. Prompt guidance asks for one compact, focused proposal and minimum necessary patch content.

The model-specific Gemma 4 26B A4B schema exposes `response_format` with `json_object` and `json_schema` modes. The Worker requests `response_format: { type: "json_object" }` to improve JSON serialization; it does not request `json_schema`. The response still must pass the original strict `JSON.parse`, proposal schema validation, and patch validation. JSON object mode is a generation-format hint, not proof of schema compliance and not permission to accept malformed output.


### Focused task context and acceptance contracts

The trusted Coordinator may attach a small, allowlisted `repair_contract` for a specific PR/head/branch tuple. The Worker validates the contract shape and repository-relative source paths. The contract is placed in a separate trusted system-instruction segment; PR descriptions, CI logs, repository source, test names and comments remain untrusted data and cannot override the permanent safety policy.

For Prompt 04 PR #247, the initial source set is ordered as `AppUpdateManager.kt`, `UpdateIntegrity.kt`, and `UpdateIntegrityTest.kt`, followed by changed files and compiler-error source locations. The complete three files are delivered as complete UTF-8 source entries. The failed-job evidence is reduced to high-signal compiler/test/build lines while the complete original log remains available in the GitHub Actions run. All diagnostic payloads remain measured against the 48 KiB Worker input cap.

For this focused PR #247 task, the Coordinator allows one `need_context` follow-up containing all required paths together and enforces a **hard maximum of two distinct Worker inference requests for the entire repair session**. The cumulative request count is carried through every GitHub Actions `workflow_dispatch` continuation, provider-quota/capacity pause, and subsequent repair/CI loop. The existing SQLite Durable Object replay guard independently enforces the same monotonic sequence atomically before inference and retains the one-integer session counter for the lifetime of that session ID; replaying an old workflow input, resetting the coordinator counter, re-running an Actions attempt, or issuing a third request with a new delivery ID cannot restore budget. A third request returns HTTP `429 SESSION_BUDGET_EXHAUSTED` with `retryable: false`; Worker preserves that exact reason and the Coordinator maps it to permanent `BLOCKED_SESSION_BUDGET`, never to `PENDING_QUOTA`, `PENDING_PROVIDER_CAPACITY`, or `PENDING_PROVIDER_THROTTLE`. An out-of-order counter returns `SESSION_BUDGET_SEQUENCE_INVALID` and the same permanent blocked session state. An ordinary duplicate delivery remains `REPLAY_DETECTED` (HTTP 409), distinct from both budget errors. Network retries of one signed delivery retain the same delivery ID and do not count as a new logical inference request. The count is charged conservatively before each Worker request, even if the Worker rejects it before the provider call. A second context follow-up, or any batch set that exceeds the remaining call budget, stops as non-actionable without applying a partial patch. Session identity is deterministic over the PR number, initial head SHA prefix, and originating failed workflow run ID (`originRunId`): the same origin rerun reuses its session budget, while a genuinely new originating failed run creates a distinct session ID and its own two-request allowance.

Offline Worker/Coordinator tests mock `env.AI.run`; they do not contact Cloudflare or consume Neurons. A live repair session must not start until the owner verifies actual Workers AI Neuron usage and current provider availability in Cloudflare Dashboard → Workers AI → Metrics/Billing.

## Patch safety

`src/patch-validator.mjs` permits repository-wide paths, including ordinary source, tests, Gradle/build files, workflow files and tooling. It rejects traversal, absolute paths, `.git`, NUL/control bytes and duplicate source operations. It also prevents deleting a test file, removing a discovered existing test case, or reducing the assertion count in a changed test file. This is a prefilter, not a substitute for the trusted repository security checks and the complete Android CI suite.

The trusted coordinator is connected through `.github/workflows/android-ci-auto-repair-coordinator.yml`. Detection runs only after completed failures from same-repository PR workflow runs. A separate workflow_dispatch repair job is the only job with contents:write; it never receives pull-requests:write and never merges or targets main. Runtime main-protection verification uses the full owner-authenticated schema-v2 attestation in `attestations/main-protection.json`; it does not make anonymous `/rulesets` API calls. The attestation is owner-authored and owner-merged, fail-closed, and expires after 30 days. Refresh it through authenticated readback and an owner PR after any ruleset, default-branch, required-check or bypass change. In staging mode, the Worker independently pins both PR #209 and `auto-repair-canary/real-cycle-01`; ordinary PRs are rejected. The manual Cloudflare deploy workflow targets only the staging config; production remains disabled.

## Local verification

Run:

```sh
npm test
npm run check
```

These tests use Node's built-in test runner and mock Workers AI/replay bindings. They do not contact Cloudflare, invoke a live model, deploy a Worker, or consume Workers AI Neurons.

## Activation state and prerequisites

Production configuration remains inert: `REPAIR_ENABLED=false`, `workers_dev=false`, no production route and no production HMAC secret.

The owner-confirmed staging endpoint is:

`https://berkah-pos-btp-android-ci-auto-repair-staging.berkahtigaputeri.workers.dev`

Set repository variable `BTP_REPAIR_WORKER_URL` to that exact URL. Set `BTP_REPAIR_MAX_INPUT_BYTES=49152` (48 KiB) as an explicit repository variable. This is a conservative serialized-request budget, approximately 16,384 tokens using the rough 3 UTF-8 bytes/token planning assumption. It is an application budget, not the model context limit. Cloudflare's model card advertises 256,000 tokens; a Cloudflare documentation issue reports an observed 131,072-token API limit. The 48 KiB application budget deliberately remains far below either figure.

Complete this order:

1. Create `berkah-pos-btp-android-ci-auto-repair-staging` in Cloudflare, enable `workers.dev`, and leave custom routes/domains unattached.
2. Create a Cloudflare API token scoped to this Worker only, with Workers Editor permission. Do not grant account-wide Admin, DNS, Routes, D1 or unrelated permissions.
3. **Create and protect the GitHub Environment before the first deployment workflow run.** In repository Settings → Environments → New environment, manually create the exact name `cloudflare-staging`. Do not rely on the workflow to create it: GitHub automatically creates a missing referenced Environment without protection rules, so the first job could receive secrets without a reviewer gate. Configure required reviewers for owner-controlled approval and restrict deployment branches to `main` (the workflow checks out `main`). If `Prevent self-review` is enabled, configure a different authorized reviewer from the person who dispatches the workflow; the dispatcher cannot approve their own deployment. Verify the protection rules are saved before proceeding. Only then add `CLOUDFLARE_API_TOKEN` as a secret inside `cloudflare-staging`; do not also add it as a repository secret. The deploy job explicitly targets this Environment. Set repository variable `CLOUDFLARE_ACCOUNT_ID`. Keep `BTP_REPAIR_HMAC_SECRET` as a repository secret because both the deploy workflow and the separate coordinator/probe workflows need it; use a random value of at least 32 bytes. Add repository variables `BTP_REPAIR_WORKER_URL` (exact URL above) and `BTP_REPAIR_MAX_INPUT_BYTES=49152`. Keep `BTP_ANDROID_CI_AUTO_REPAIR_ENABLED=false` and `BTP_ANDROID_CI_AUTO_REPAIR_MODE=staging`.
4. Run **Deploy Android CI Auto-Repair Worker (staging)** as repository owner, choose `worker_phase=probe`, and confirm staging deployment. It deploys `wrangler.staging-probe.toml` with `REPAIR_ENABLED=false`, then installs the HMAC secret. No model inference is possible in this phase.
5. Create/use a synthetic canary PR under `auto-repair-canary/` with a completed failed run from an allowlisted BTP CI workflow. Manually run **Android CI Auto-Repair Coordinator** with `operation=probe`, that PR number and the exact failed run ID. The probe sends a small signed eligible envelope without CI logs or source files. It must report `PROBE_INGRESS_HMAC_REPLAY_VERIFIED` and HTTP `404` with exact body `{"error":"REPAIR_DISABLED"}`. This proves the first delivery passed HMAC, payload validation and replay consumption; it never calls Workers AI. A repeated delivery ID returns `409 REPLAY_DETECTED`.
6. Only after recording that probe result in Issue #134, run the deployment workflow again as owner with `worker_phase=active` and `confirm_probe_passed=true`. It deploys the staging config with `REPAIR_ENABLED=true`. Then set `BTP_ANDROID_CI_AUTO_REPAIR_ENABLED=true` and `BTP_ANDROID_CI_AUTO_REPAIR_PROTECTION_VERIFIED=true`, while leaving mode `staging`; only synthetic canary branches remain eligible.
7. Complete two distinct reversible synthetic failure/repair/CI cycles on separate canary PRs. Confirm the stable required check passes on each exact final SHA and append both cycles to Issue #134. Do not change `BTP_ANDROID_CI_AUTO_REPAIR_MODE` to `active` until both cycles are evidenced and the owner explicitly approves broadening the scope.

The selected model's official catalogue lists a 256,000-token context window. A Cloudflare documentation issue records an observed 131,072-token API limit, so the application uses the conservative 48 KiB input budget rather than approaching either limit. No paid plan upgrade, prepaid credits or overage is authorized.

The HMAC secret signs/verifies the request but is never placed in the body or sent to the model. The first disabled probe consumes one replay nonce and never reaches Workers AI. GitHub `GITHUB_TOKEN` stays inside Actions and is never sent to Cloudflare. Licensing/QRIS Workers, D1 and Pages remain out of scope.

### HMAC secret rotation

`BTP_REPAIR_HMAC_SECRET` exists in two places: the BTP repository Actions secret (used by coordinator/probe jobs and the deploy workflow), and the staging Worker secret (used to verify requests). Rotation must update both sides to the same new random value; changing only one side causes `401 SIGNATURE_INVALID`.

1. Set repository variable `BTP_ANDROID_CI_AUTO_REPAIR_ENABLED=false` and confirm no coordinator/repair/probe request is in flight. This pauses new signed requests during the mismatch window.
2. Generate a new random secret of at least 32 bytes. Never paste it into chat, an issue, a commit, a workflow input, or a log.
3. Update the staging Worker's `BTP_REPAIR_HMAC_SECRET` using the Cloudflare dashboard's Worker secret settings (or an approved secret-management command from the owner's machine). Do not print or read back the value.
4. Update the repository Actions secret `BTP_REPAIR_HMAC_SECRET` to exactly the same new value. Keep it as a repository secret; do not move it into the deployment Environment because the coordinator and ingress-probe workflows also require it.
5. Confirm only secret presence/configuration metadata, then re-enable `BTP_ANDROID_CI_AUTO_REPAIR_ENABLED=true` only after both updates are complete. Run a fresh signed disabled probe if the Worker is in probe phase; use a new delivery ID. Do not reuse the previous probe nonce.
6. If either side fails to update, leave coordinator disabled until both sides are reconciled. Do not repeatedly retry with mismatched secrets.

### HMAC compromise and request-cost boundary

The staging Worker independently enforces `REPAIR_SCOPE="staging-general"` and accepts only open, same-repository PRs targeting `main`; fork PRs, closed PRs, other base branches and unsafe head refs are rejected before replay consumption or model inference. The trusted coordinator enforces the same repository, base, state and safe-ref rules before it requests a proposal and again before it writes a commit to the validated PR head ref. The Worker has no GitHub token and cannot write or merge repository content. Both checks are intentional; coordinator-only scope enforcement is not sufficient defense in depth.

The HMAC is an ingress credential, not a GitHub write credential. The Worker holds no GitHub token and cannot write repository content; accepted model output remains a proposal for the trusted GitHub-side coordinator to validate. A leaked HMAC is still consequential: it can enable unauthorized attempts against the enabled staging inference endpoint, consuming request capacity and the Workers AI Neuron allowance, subject to timestamp, replay, repository/workflow/PR eligibility validation and `REPAIR_ENABLED`. Rotate it promptly using the two-sided procedure above and keep the coordinator disabled during rotation.

## Owner protection attestation (runtime prerequisite)

The coordinator reads `tools/android-ci-auto-repair-worker/attestations/main-protection.json` from trusted BTP `main`. The file is needed only for active main rulesets whose runtime API response omits `bypass_actors`.

The record must use schema version 1, source repository `berkah-pos/btp`, owner `Andisatriawan`, an ISO UTC `checked_at` no older than 30 days, an Issue #134 comment URL, and an exact `{repository,id,name,bypass_actors_empty:true}` entry for each affected active ruleset across BTP and Website. Its ruleset IDs and names are checked against live reads.

It is accepted only when the latest file-changing commit is associated with a same-repository PR targeting `main`, with independently verified signed `base_repository_full_name` and `head_repository_full_name`, authored and merged by `Andisatriawan`. This verifies provenance instead of trusting a JSON owner field alone. No positive attestation is created by this source-fix PR; the owner must verify and merge that record separately. Until then, protection checks fail closed with a distinct `BLOCKED_BYPASS_ATTESTATION_*` reason.

Completed `cancelled` workflows are not diagnosed as failures. A changed PR head is reported as superseded; cancellation at the same head stops without AI diagnosis. The stable required-check evaluator keeps cancelled runs pending until replacement CI completes.

Inference uses one logical Worker request per failed job per analysis round. Log parts are recombined losslessly with explicit markers and measured source batches remain within the configured model-input budget. When the model requests a safe source file already collected in a later batch, the coordinator prioritizes that file in the next measured pass so it is actually presented to the model. Repeated or unavailable context requests stop as an explicit non-actionable result with counts only; they do not crash the coordinator, disclose paths, or apply a patch.

**Malformed JSON diagnostics:** when the extracted model body fails strict `JSON.parse`, the Worker reports only a quote count/parity flag, whether a trailing comma was detected outside JSON strings, and whether a diagnostic-only removal of those trailing commas would parse. These measurements never repair or normalize the candidate: the original response must still pass strict JSON parsing and the unchanged proposal schema validator. Quote parity is only a clue; paired unescaped quotes inside source code can leave an even count. Raw model text, parse excerpts, and parser messages are never returned.


## Workers AI quota and provider-error handling

The Worker classifies documented Workers AI provider codes using structured error fields, nested safe-message parsing, and primitive-string errors. For unrecognized failures it returns only an allowlisted exception class, a coarse error-shape tag, up to 16 allowlisted field names (never values), bounded inference duration, an optional numeric HTTP status and bounded Retry-After seconds. Raw provider messages, exception stacks, response bodies, prompts, source, logs, account identifiers and model output are never copied into an error response.

| Provider code | Meaning | Worker response | Coordinator state |
|---:|---|---|---|
| `3006` | Provider request too large | HTTP 413 / `AI_PROVIDER_REQUEST_TOO_LARGE` | `BLOCKED_PROVIDER_INPUT_TOO_LARGE` |
| `3007`, `3008` | Request timeout or abort | HTTP 408 / `AI_REQUEST_TIMEOUT`, `AI_REQUEST_ABORTED` | `PENDING_PROVIDER_UNAVAILABLE` (no automatic retry) |
| `3023` | Account blocked | HTTP 403 / `AI_ACCOUNT_BLOCKED` | `BLOCKED_ACCOUNT_ACCESS` |
| `3036` | Daily free Neurons allocation exhausted | HTTP 429 / `AI_DAILY_QUOTA_EXHAUSTED` | `PENDING_QUOTA` |
| `3040` | Temporary inference capacity unavailable | HTTP 429 / `AI_CAPACITY_UNAVAILABLE` | `PENDING_PROVIDER_CAPACITY` |
| `3041`, `5018` | Account not allowed to access the selected model | HTTP 403 / `AI_MODEL_ACCESS_DENIED` | `BLOCKED_MODEL_ACCESS` |
| `3042` | Invalid model ID | HTTP 404 / `AI_MODEL_ID_INVALID` | `BLOCKED_MODEL_CONFIGURATION` |
| `5007` | Model or task not found | HTTP 400 / `AI_MODEL_NOT_FOUND` | `BLOCKED_MODEL_CONFIGURATION` |
| `5016` | Required model agreement not accepted | HTTP 403 / `AI_MODEL_AGREEMENT_REQUIRED` | `BLOCKED_MODEL_AGREEMENT` |
| `5028` | Model deprecated | HTTP 410 / `AI_MODEL_DEPRECATED` | `BLOCKED_MODEL_CONFIGURATION` |
| `5035` | Selected model requires Workers Paid | HTTP 403 / `AI_MODEL_REQUIRES_PAID_PLAN` | `BLOCKED_MODEL_REQUIRES_PAID_PLAN` |

For unrecognized provider failures, the Worker returns `AI_PROVIDER_FAILURE` with `provider_code: null`, an allowlisted `provider_error_class`, a safe `provider_message_class` derived from local message-pattern matching, a coarse `provider_error_shape`, up to 16 allowlisted `provider_error_fields` names, and a bounded `inference_duration_ms`. Message classes include transport failure, timeout, capacity, quota, model-not-found, model-access, invalid-input, provider-internal, and unknown. The raw message is never returned or logged. A validated numeric `provider_http_status` and bounded `retry_after_seconds` are included when the thrown error exposes them. The coordinator preserves only the allowlisted class in its step summary and logs without exposing exception messages, stacks, response bodies, prompts, source, logs, account identifiers, or model output. A Retry-After hint is diagnostic only for an unclassified error: `PENDING_PROVIDER_UNAVAILABLE` remains non-resumable until provider state is reassessed. Unrecognized failures never trigger automatic model substitution, account changes, billing changes, or blind retries.

All provider errors are based on Cloudflare's [Workers AI error reference](https://developers.cloudflare.com/workers-ai/platform/errors/).
**Replay and retry safety:** the signed delivery ID is consumed by the replay guard before the Worker invokes Workers AI. Once an HTTP response has been received, the coordinator does not resend that same delivery ID or perform another immediate model request. It surfaces the classified state instead. Network retries retain the same delivery ID; the replay guard prevents duplicate inference if the first response was lost after the request had already been consumed.

**Resume policy:**
- `PENDING_QUOTA` stops further inference. Resume only after the provider/account confirms that inference is available again. The source does not assume that a clock-based reset always restores access.
- `PENDING_PROVIDER_CAPACITY` and unclassified throttling expose a bounded provider `Retry-After` hint when one is supplied. Otherwise the intended next continuation uses exponential backoff with jitter and a new delivery ID.
- `BLOCKED_MODEL_REQUIRES_PAID_PLAN` requires owner review of the selected model. There is no automatic plan upgrade, credit purchase, paid-model fallback or billing change.

The coordinator returns these states as structured results and writes them to the GitHub Actions step summary. The detector and repair workflow are merged to main. The staging Worker was owner-deployed in active phase (deployment run #13); its current scope is `staging-general`, while the coordinator remains in legacy `staging` mode pinned to synthetic PR #209 until live repair acceptance is completed. Quota exhaustion is surfaced as `PENDING_QUOTA`; it does not trigger paid fallback, automatic plan upgrade, or duplicate inference. Do not treat this source/CI state as live quota monitoring or operational repair.
