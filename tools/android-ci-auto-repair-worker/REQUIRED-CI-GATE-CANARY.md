# Temporary Auto-Repair required-check canary

**Purpose:** verify that the trusted required-CI aggregator on `main` waits for the fresh
`Android CI Auto-Repair Worker Tests` workflow and publishes the final source-bound status
for the exact pull-request head.

This file is deliberately documentation-only. Its path is under the Worker package solely to
trigger that package's existing offline test workflow. It does not change Worker code, invoke
Cloudflare Workers AI, send source/logs externally, configure a webhook, or create a repair.

**Expected checks for this PR:**
- Required CI Gate Signal.
- Android CI Auto-Repair Worker Tests.
- Required CI Gate Aggregator starts after the signal and recomputes after Worker tests complete.
- Final `BERKAH POS Required CI Gate` is success only after every applicable workflow has completed
  successfully on this exact SHA, with source integration ID `15368`.

**Do not merge.** Close this temporary canary after capturing the exact-head workflow and status
readbacks. Canonical tracker: https://github.com/berkah-pos/Berkahtigaputeri/issues/134
