# BERKAH POS — Agent Prompt Release Reference

This repository uses the shared, versioned BERKAH POS agent prompt releases maintained in the canonical Website/Worker documentation repository.

## Current release

**General prompt base:** v1.2.0 (22 prompts, 00–21). **BTP Auto-Repair overlay:** Prompt 22 v1.3.2, which adds the owner-approved fresh autonomous Android CI repair design. The v1.3.1 task artifact is a scoped instruction revision, not an Android application release or proof that the complete v1.3.1 archive has been published to the canonical website prompt registry.

- [Canonical prompt release registry](https://github.com/berkah-pos/Berkahtigaputeri/blob/main/docs/agent-prompts/README.md)
- [v1.2.0 — all 22 prompts, combined source](https://github.com/berkah-pos/Berkahtigaputeri/blob/main/docs/agent-prompts/releases/v1.2.0/COMBINED.md)
- [v1.2.0 — README and guardrails](https://github.com/berkah-pos/Berkahtigaputeri/blob/main/docs/agent-prompts/releases/v1.2.0/README.md)
- [v1.2.0 — manifest](https://github.com/berkah-pos/Berkahtigaputeri/blob/main/docs/agent-prompts/releases/v1.2.0/MANIFEST.json)
- [v1.2.0 — release notes](https://github.com/berkah-pos/Berkahtigaputeri/blob/main/docs/agent-prompts/releases/v1.2.0/RELEASE-NOTES.md)
- [v1.1.0 — historical combined prompts](https://github.com/berkah-pos/Berkahtigaputeri/blob/main/docs/agent-prompts/releases/v1.1.0/COMBINED.md)

The canonical v1.2.0 release was published through [Website PR #177](https://github.com/berkah-pos/Berkahtigaputeri/pull/177), merged 25 December 2026. Its scope is prompt/documentation only, not an application release.

## Mandatory startup

Before executing any prompt:
1. Read this repository's root `AGENTS.md` and `README.md`.
2. Read the current canonical prompt registry and Prompt 00 in v1.2.0.
3. Read [Issue #134](https://github.com/berkah-pos/Berkahtigaputeri/issues/134) and its latest comments, plus the current readiness ledger/report.
4. Inspect both canonical repositories, main SHAs, open PRs, branches, workflow/build/deployment evidence.
5. Preserve PASS and `OWNER_CONFIRMED_COMPLETE_EVIDENCE_RECONCILIATION_ONLY`; never repeat completed high-impact operations for evidence.

## Auto-Repair overlay — v1.3.2

- Prompt 22 v1.3.2 is the current owner-authorized design for BTP Android PR Auto-Repair. Read [docs/ANDROID_AUTONOMOUS_PR_AUTO_REPAIR.md](ANDROID_AUTONOMOUS_PR_AUTO_REPAIR.md) and canonical [Issue #134 comment #8133658568](https://github.com/berkah-pos/Berkahtigaputeri/issues/134#issuecomment-8133658568).
- The implementation belongs to berkah-pos/btp only. Issue #134 in berkah-pos/Berkahtigaputeri remains the sole tracker. Do not create a separate BTP issue.
- Prompt 22 v1.3.2 supersedes earlier Auto-Repair instructions only. It adds a server-side main-protection verification gate before any write-capable coordinator can be enabled. It does not change existing licensing/Production readiness gates, Android application architecture, or the general v1.2.0 prompt sequence.

## Android distribution invariants

- Google Play Store publication, Google Play Console registration/payment, listing and Play Billing are not part of the approved plan.
- Application ID remains `id.co.berkahtigaputeri.btp`; Kotlin namespace remains `id.berkahtigaputeri.basicpos`.
- Customer deliverable is a signed APK from company-controlled HTTPS hosting. Preserve owner-controlled signing identity; do not expose or replace signing material.
- Use a reviewed monotonic internal `versionCode` ledger, not Play Console history and not CI run numbers.
- Indonesian social-commerce channels are promotion/contact/order-coordination routes, not the canonical APK host or payment/PAID authority.
- Android Developer Verification is separate from Google Play publication. Prompt 11 is research-only. The owner-approved Android Developer Console Organization route does not authorize account creation, fee payment, identity/document submission, package registration, signing-key upload or any bypass; these require separate owner authorization.
- Preserve offline-first local POS data; do not add cloud synchronization or upload POS transactions, stock, products, cashier activity or reports.

## Prompt and authorization boundaries

- Prompts 12–19 govern owner Admin acceptance and the versioned policy control plane. Follow their dependency order and TEST-first boundaries.
- Prompt 20 is the previously owner-approved one-time Trial checkpoint only; execute it only after its exact prerequisites and consumed-state check. Never repeat an ambiguous request or confirmation.
- Prompt 21 requires a continuous append-only checkpoint in Issue #134 after each material step.
- The prompt pack is a work-instruction set, not a release authorization. It does not authorize signing dispatch, APK publication/hosting, Worker Production mutation/deployment/promotion, traffic changes, live payment/email, Production D1 writes, backup/restore, key operations, staging reruns or physical-device execution.

## Release history

- v1.0.0: historical; Play publication was deferred while non-Play work continued.
- v1.1.0: historical; 12 prompts (00–11), no Google Play publication planned, direct signed APK/social-commerce model and Android Developer Verification policy review.
- v1.2.0: current published prompt/documentation release; 22 prompts (00–21), including the Dynamic Business Control Plane and continuous Issue #134 checkpoint process.
