# BTP Android CI Auto-Repair Worker

**Status:** source-only implementation. Not deployed. Repair is disabled.

This package is a fresh implementation for the Prompt 22 CI/developer-tooling exception. It is intentionally separate from the historical `tools/android-pr-repair-worker/` package. The historical PRs #185, #187 and #188 are not used as source or architecture.

## Trust boundaries

- The Worker accepts only a signed HTTPS request from the trusted BTP GitHub Actions workflow.
- HMAC-SHA-256 covers the exact raw UTF-8 request body. Timestamp, delivery ID, repository ID/name, workflow identity and PR identity are checked independently.
- A SQLite-backed Durable Object uses its synchronous KV API inside `transactionSync` to store only delivery IDs and expiry timestamps. Its single-purpose atomic ledger rejects replayed/concurrent duplicate requests. It does not store source, logs, customer data, model prompts or repair history.
- Cloudflare Workers AI is the only intended inference provider. The model ID is not hardcoded; it must be checked against the owner's actual Cloudflare plan and current catalogue before a separately approved activation.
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

The schema uses `schema_version: 1`, exact repository metadata, open same-repository PR identity, the exact full head SHA, and a workflow identity that must match both name and ID in `EXPECTED_WORKFLOWS_JSON`. The allowlist is limited to Android CI, POS/Room instrumentation, CI Admission, required-gate signal, the two offline Worker test workflows and artifact-manifest validation. Each failed run is sent with its own exact workflow identity. Source and logs must be redacted by the trusted Actions sender before transmission; the Worker performs a second defensive redaction pass.

The Worker returns one of:

- `patch`: validated text-file operations for the trusted Actions-side validator to consider.
- `need_context`: requests additional source/log evidence.
- `non_actionable`: a reasoned, explicit non-actionable result.

The Worker never commits, dispatches CI, approves, merges, writes Git refs or reports a CI pass.

## Patch safety

`src/patch-validator.mjs` permits repository-wide paths, including ordinary source, tests, Gradle/build files, workflow files and tooling. It rejects traversal, absolute paths, `.git`, NUL/control bytes and duplicate source operations. It also prevents deleting a test file, removing a discovered existing test case, or reducing the assertion count in a changed test file. This is a prefilter, not a substitute for the trusted repository security checks and the complete Android CI suite.

The candidate trusted coordinator controller is present as source in `.github/scripts/android-ci-auto-repair-coordinator.mjs`, with focused guard and runtime-helper tests. It has not yet been connected to an Actions workflow. Its repair path uses the defined PR file reader, explicit enablement checks, and an owner attestation for live ruleset bypass values hidden from the runtime token. No write-capable coordinator workflow is present or enabled at this branch checkpoint. The controller source is not executable from GitHub Actions until a separately reviewed workflow is added. The Worker remains undeployed and has no configured HMAC secret or model ID. Do not infer that a proposal has been applied or that live repair is enabled.

## Local verification

Run:

```sh
npm test
npm run check
```

These tests use Node's built-in test runner and mock Workers AI/replay bindings. They do not contact Cloudflare, invoke a live model, deploy a Worker, or consume Workers AI Neurons.

## Activation state and prerequisites

The committed Wrangler configuration deliberately sets:

- `REPAIR_ENABLED = "false"`
- `workers_dev = false`
- no HMAC secret
- no model ID
- no deployment workflow or deployment credential

The repository's read-only workflow is only an activation/PR-eligibility preflight. It does not send logs or source to Cloudflare. The coordinator controller is source-only and has no invoking workflow at this branch checkpoint. Any future workflow must be separately reviewed for job-level write scopes and remain disabled by default. The system remains fail-closed unless:

1. Both canonical repositories have active `main` rulesets requiring PR changes, blocking deletion/force-push, and requiring `BERKAH POS Required CI Gate` from GitHub Actions `integration_id=15368`, with empty bypass lists. Direct ruleset API readback is recorded in Issue #134.
2. Owner confirms both repositories' Actions General settings: read-only default workflow permissions, approval for all external contributors, full-SHA pinning, existing allowlist retained, and create/approve-PR permission OFF. The connector cannot independently read all inherited organization settings, so the owner confirmation remains explicitly identified as such.
3. The owner separately authorizes any activation, credential/model configuration, Cloudflare deployment/inference and staging repair cycle. This source PR does not authorize those actions.
4. The actual Cloudflare plan, Workers AI model availability, Neuron quota, Durable Objects limits and cost controls have been checked. SQLite-backed Durable Objects are available on Cloudflare Workers Free, but exceeding free daily limits causes operations to fail; Paid usage can be billable. See the official [Durable Objects pricing](https://developers.cloudflare.com/durable-objects/platform/pricing/) and [Workers AI pricing](https://developers.cloudflare.com/workers-ai/platform/pricing/).
5. Only after source review and explicit owner staging approval may the disabled workflow be enabled through owner-controlled repository variables and secrets. The coordinator keeps `GITHUB_TOKEN` inside Actions and revalidates both protections, PR identity and exact head immediately before every non-force PR-branch update. The HMAC secret is used only to sign the request and is never placed in its body or sent to Cloudflare. Before inference, it requires `BTP_REPAIR_MAX_INPUT_BYTES`, a positive integer no greater than 7 MiB. This is a conservative serialized-request byte ceiling, not a tokenizer or exact model-context measurement; the owner must calibrate it for the selected model after reserving system-prompt and output-token capacity. Missing or exceeded budgets fail closed; evidence is never split into extra paid requests.

As of 28 December 2026, the owner configured both canonical repository rulesets and direct API readback confirms that each is Active on the default branch, requires `BERKAH POS Required CI Gate` from GitHub Actions integration `15368`, retains an empty bypass list, and preserves PR/deletion/non-fast-forward rules. The owner also confirmed that Actions General settings were saved in both repositories: read-only default workflow permissions, approval for all external contributors, full-SHA pinning, and the separate create/approve-PR permission kept OFF. The latter Actions General settings are owner-confirmed from screenshots/confirmation, not independently API-readable by the current connector. These settings close the previous owner-configuration checklist; they do not prove staging acceptance or authorize deployment. Do not set enablement variables, add secrets, deploy, or perform staging/live repair cycles until the coordinator source has passed its separate review, the Cloudflare account/model/quota is verified, and staging is explicitly authorized.


## Owner protection attestation (runtime prerequisite)

The coordinator reads `tools/android-ci-auto-repair-worker/attestations/main-protection.json` from trusted BTP `main`. The file is needed only for active main rulesets whose runtime API response omits `bypass_actors`.

The record must use schema version 1, source repository `berkah-pos/btp`, owner `Andisatriawan`, an ISO UTC `checked_at` no older than 30 days, an Issue #134 comment URL, and an exact `{repository,id,name,bypass_actors_empty:true}` entry for each affected active ruleset across BTP and Website. Its ruleset IDs and names are checked against live reads.

It is accepted only when the latest file-changing commit is associated with a same-repository PR targeting `main`, authored and merged by `Andisatriawan`. This verifies provenance instead of trusting a JSON owner field alone. No positive attestation is created by this source-fix PR; the owner must verify and merge that record separately. Until then, protection checks fail closed with a distinct `BLOCKED_BYPASS_ATTESTATION_*` reason.

Completed `cancelled` workflows are not diagnosed as failures. A changed PR head is reported as superseded; cancellation at the same head stops without AI diagnosis. The stable required-check evaluator keeps cancelled runs pending until replacement CI completes.

Inference now uses one logical Worker request per failed job per analysis round. Log parts are recombined losslessly with explicit markers and one source set is included in each request. The source-group × log-part cross-product has been removed. Every job payload is preflighted against the configured model-input budget before the first inference request, preventing partial model spend when a later job is oversized. Up to two bounded `need_context` follow-up rounds are allowed.

## Workers AI quota and provider-error handling

The Worker classifies only these documented Workers AI provider codes and returns a sanitized machine-readable result. Raw provider messages, prompts, source, logs and model output are never copied into an error response.

| Provider code | Meaning | Worker response | Coordinator state |
| --- | --- | --- | --- |
| `3036` | Daily free Neurons allocation exhausted | HTTP 429 / `AI_DAILY_QUOTA_EXHAUSTED` | `PENDING_QUOTA` |
| `3040` | Temporary inference capacity unavailable | HTTP 429 / `AI_CAPACITY_UNAVAILABLE` | `PENDING_PROVIDER_CAPACITY` |
| `5035` | Selected model requires Workers Paid | HTTP 403 / `AI_MODEL_REQUIRES_PAID_PLAN` | `BLOCKED_MODEL_REQUIRES_PAID_PLAN` |

Other HTTP 429 responses remain `PENDING_PROVIDER_THROTTLE`; unclassified Worker 5xx responses become `PENDING_PROVIDER_UNAVAILABLE`. They are not relabelled as daily quota exhaustion.

**Replay and retry safety:** the signed delivery ID is consumed by the replay guard before the Worker invokes Workers AI. Once an HTTP response has been received, the coordinator does not resend that same delivery ID or perform another immediate model request. It surfaces the classified state instead. Network retries retain the same delivery ID; the replay guard prevents duplicate inference if the first response was lost after the request had already been consumed.

**Resume policy:**
- `PENDING_QUOTA` stops further inference. Resume only after the provider/account confirms that inference is available again. The source does not assume that a clock-based reset always restores access.
- `PENDING_PROVIDER_CAPACITY` and unclassified throttling expose a bounded provider `Retry-After` hint when one is supplied. Otherwise the intended next continuation uses exponential backoff with jitter and a new delivery ID.
- `BLOCKED_MODEL_REQUIRES_PAID_PLAN` requires owner review of the selected model. There is no automatic plan upgrade, credit purchase, paid-model fallback or billing change.

The coordinator returns these states as structured results; its executable entry point writes the result to the GitHub Actions step summary when it is invoked. **Automatic scheduling/resumption is not yet active:** the trusted coordinator invocation workflow is still absent from `main`. This source change does not create that workflow, wait for a quota reset, dispatch a continuation, invoke Workers AI, configure credentials or deploy the Worker. Do not treat this as live quota monitoring or an operational repair service.
