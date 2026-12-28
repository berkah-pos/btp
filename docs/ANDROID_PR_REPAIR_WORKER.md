# Historical Android PR Repair Worker — superseded

**Status:** Historical implementation documentation only. Not the approved Auto-Repair specification and not the baseline for the fresh implementation.  
**Repository:** berkah-pos/btp  
**Sole tracker:** [canonical Issue #134](https://github.com/berkah-pos/Berkahtigaputeri/issues/134)

The source under tools/android-pr-repair-worker/ was introduced by historical PRs #187 and #188. The owner has explicitly rejected its architecture and constraints as requirements for the new autonomous repair service.

Do not deploy, enable, extend, copy or reactivate this old Worker as a shortcut. Its old source configuration contains REPAIR_ENABLED=false, but repository configuration alone does not prove the actual Cloudflare runtime state. Before any future deployment, an authorized operator must inspect the real Cloudflare account and ensure the old listener cannot duplicate or compete with the new service.

The old UI/presentation-only path allowlist, fixed job/file/output/commit/daily quotas, GitHub App token flow and old Durable Object queue are superseded. Do not copy them into the fresh design.

The old package and its tests remain in Git history and in the repository for historical traceability. Do not delete them as part of this documentation correction. Removal, archival or decommissioning requires a separate reviewed change after runtime duplication risk is checked.

## Current approved design

Use [Fresh autonomous Android PR auto-repair](ANDROID_AUTONOMOUS_PR_AUTO_REPAIR.md), based on Prompt 22 v1.3.1 and canonical Issue #134. The fresh design uses GitHub Actions for repository authorization and CI orchestration, a new Cloudflare Worker for signed webhook verification and Cloudflare Workers AI inference, and repeated explicit Android CI dispatch/observation. It does not use a GitHub App, PAT, OpenAI API, UI-only allowlist or fixed repair-attempt ceiling.

No source, workflow, Cloudflare resource, secret, billing plan, Production system or runtime was changed by this documentation update.
