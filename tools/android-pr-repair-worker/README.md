# Historical Android PR Repair Worker — superseded

> This package is preserved for historical traceability only. It is not the approved Auto-Repair design. **Do not deploy, enable, extend or use it as the implementation base.**

Historical source introduced by BTP PRs #187 and #188. The owner explicitly rejected their design constraints as requirements for the fresh system.

The committed Wrangler source configuration has REPAIR_ENABLED=false. That is source evidence only; it does not establish whether a Worker is deployed or enabled in the Cloudflare account. Before any new deployment, verify the actual account/runtime and prevent duplicate webhook listeners.

The historical implementation has UI-only source restrictions, bounded job/file/output/repair quotas, a GitHub App token flow and an old Durable Object queue. These restrictions and dependencies are superseded. Do not copy them into the new design.

**Approved design:** [docs/ANDROID_AUTONOMOUS_PR_AUTO_REPAIR.md](../../docs/ANDROID_AUTONOMOUS_PR_AUTO_REPAIR.md)  
**Historical scope note:** [docs/ANDROID_PR_REPAIR_WORKER.md](../../docs/ANDROID_PR_REPAIR_WORKER.md)  
**Only progress/evidence tracker:** [canonical Issue #134](https://github.com/berkah-pos/Berkahtigaputeri/issues/134)

The old package tests may remain as historical tests. Do not delete or decommission package files until a separate reviewed change confirms there is no deployment/runtime dependency. This documentation change does not deploy a Worker, register a webhook, change secrets, change billing, or alter Android application code.
