# BERKAH POS — Agent Prompt Release Reference

This repository uses the shared, versioned BERKAH POS agent prompt releases maintained in the canonical Website/Worker documentation repository.

## Current release

**Use v1.1.0 for all new work.** It contains 12 prompts (00–11) and reflects the owner's decision not to publish on Google Play. The intended commercial route is promotion/sales through approved online social-commerce channels in Indonesia, with a signed APK served from company-controlled HTTPS hosting.

- [Prompt release registry](https://github.com/berkah-pos/Berkahtigaputeri/blob/main/docs/agent-prompts/README.md)
- [v1.1.0 — all prompts, combined source](https://github.com/berkah-pos/Berkahtigaputeri/blob/main/docs/agent-prompts/releases/v1.1.0/COMBINED.md)
- [v1.1.0 — README and guardrails](https://github.com/berkah-pos/Berkahtigaputeri/blob/main/docs/agent-prompts/releases/v1.1.0/README.md)
- [v1.1.0 — manifest](https://github.com/berkah-pos/Berkahtigaputeri/blob/main/docs/agent-prompts/releases/v1.1.0/MANIFEST.json)
- [v1.0.0 — historical combined prompts](https://github.com/berkah-pos/Berkahtigaputeri/blob/main/docs/agent-prompts/releases/v1.0.0/COMBINED.md)

## Mandatory startup

Before executing any prompt:
1. Read this repository's root AGENTS.md and README.md.
2. Read the current prompt registry and Prompt 00 in v1.1.0.
3. Read [Issue #134](https://github.com/berkah-pos/Berkahtigaputeri/issues/134) and its latest comments, plus the current readiness ledger/report.
4. Inspect both canonical repositories, main SHAs, open PRs, branches, workflow/build/deployment evidence.
5. Preserve PASS and OWNER_CONFIRMED_COMPLETE_EVIDENCE_RECONCILIATION_ONLY; never rerun completed high-impact operations for evidence.

## Android distribution invariants

- Google Play Store publication and Google Play Console account/payment are not part of the approved plan.
- Application ID remains id.co.berkahtigaputeri.btp; Kotlin namespace remains id.berkahtigaputeri.basicpos.
- Customer deliverable is a signed APK. Preserve the owner-controlled signing identity; do not expose or replace signing material.
- Use a reviewed monotonic internal versionCode ledger, not Play Console history and not CI run numbers.
- Direct APK delivery and Android Developer Verification are distinct issues. Prompt 11 is research-only; it does not authorize account creation, payment, identity submission, package registration, or a bypass.
- Preserve offline-first local POS data; do not add cloud synchronization or upload POS transactions, stock, products, cashier activity, or reports.

## Authorization boundary

The prompt pack is a documentation/work instruction set, not a release authorization. It does not authorize signing dispatch, APK publication/hosting, Worker Production mutation/deployment/promotion, traffic changes, live payment/email, Production D1 writes, backup/restore, key operations, staging reruns, or physical-device execution. Follow the existing repository and Issue #134 owner-approval gates.

## Release history

- v1.0.0: historical; Play publication was deferred while non-Play work continued. Superseded by v1.1.0.
- v1.1.0: current; no Google Play publication planned, direct signed APK/social-commerce model and Android Developer Verification policy review added.
