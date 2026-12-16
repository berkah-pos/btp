# BERKAH POS — QRIS Architecture Authorization

**Record ID:** ADR-QRIS-001  
**Decision date:** 12 December 2026  
**Status:** APPROVED / AUTHORIZED BY PRODUCT OWNER IN THIS CONVERSATION  
**Scope:** BERKAH POS QRIS payment method and its V1 implementation principles

## 1. Formal approval statement

The Product Owner explicitly approves and authorizes the following architectural principle for BERKAH POS:

> **BERKAH POS must remain independent of the bank or payment provider that issues the merchant's QRIS. The bank/payment provider supplies the payment-acceptance service; it does not determine or own BERKAH POS sales, inventory, transaction-history, or accounting domain logic. The first release must prioritize the simplest practical QRIS workflow for a small shop, without imposing unnecessary merchant, banking, gateway, reporting, or integration complexity.**

This decision is approved as the governing QRIS architecture direction for BERKAH POS. It must be preserved in future specifications, implementation prompts, code reviews, tests, and technical documentation unless the Product Owner explicitly changes or supersedes it.

## 2. Approved V1 method

1. **One provider-neutral payment method:** retain `QRIS_STATIC` as the QRIS payment method in the POS domain. Do not create separate payment methods for individual banks or QRIS providers merely because the merchant changes providers.
2. **Merchant's existing QRIS:** V1 may use the simplest valid QRIS merchant code already available to the shop, provided the merchant is authorized to use that QRIS for business acceptance under the provider's applicable terms.
3. **Customer payment:** the customer scans the shop's QRIS using a QRIS-capable payment application and completes payment.
4. **Pending-first when the POS has no verified payment result:** BERKAH POS records the sale as `PENDING_VERIFICATION` when payment has not yet been verified from the merchant side. Displaying a QR code, a customer assertion, or a customer screenshot does not itself prove successful receipt.
5. **Manual merchant-side verification:** the cashier or other authorized shop operator checks the payment using the merchant's available bank/PJP channel, such as its merchant app, transaction notification, or transaction history. Once successful receipt to the intended merchant has been verified, the operator confirms the matching transaction in BERKAH POS.
6. **Local POS state remains authoritative for POS records:** BERKAH POS records the sale, sale items, stock effects, payment status, and reconciliation history locally according to its existing offline-first architecture. The payment provider is not made the owner of POS inventory or sales history.
7. **Preserve payment-state correctness:** a transaction remains `PENDING_VERIFICATION` until the confirmation action succeeds. Only then may its payment status become `PAID`. Pending amounts must not be treated as received revenue or paid sales in financial aggregates.
8. **Matching is not proof by itself:** amount and time may help locate a candidate, but a coincidental amount/time match alone must not be treated as proof of payment. The operator must verify successful receipt from the merchant side before confirming.

## 3. Explicitly not required for V1

The following are **not prerequisites** for the initial QRIS release:

- provider-specific CSV, XLS, or XLSX report samples;
- CSV/XLSX import or automated statement parsing;
- a bank API, PJP API, payment-gateway SDK, or gateway integration;
- a bank-specific adapter or bank-specific POS payment method;
- a merchant web portal or corporate banking portal;
- changing banks or opening a new bank account solely to make BERKAH POS QRIS work;
- backend services, user accounts, cloud synchronization, or Internet access added solely for QRIS verification;
- reverse QR scanning of the customer's phone as a mandatory checkout path.

These capabilities are outside the approved V1 scope and are not part of the current QRIS workflow. They must not be assumed to exist or added without a separate, explicit Product Owner decision.

## 4. Provider independence and minimum validity boundary

Provider independence means the POS business logic does not depend on one named bank. It does **not** mean that any arbitrary personal transfer QR or unverified QR image can be treated as a valid merchant QRIS. The code used for business acceptance must be a valid QRIS merchant code that the shop is permitted to use. Provider-specific terms, merchant eligibility, settlement, and applicable MDR remain matters between the merchant and its payment provider.

## 5. Statement handling in the current implementation

The current QRIS reconciliation workflow uses manual statement entry only. File-based statement import and automated statement parsing are not included. A cashier records a transaction only after checking it against the merchant's actual statement or official merchant channel and explicitly attests to that check. Any future proposal to add file import is a separate product decision and requires explicit Product Owner approval before implementation.

## 6. Constraints on implementation

Implementation must preserve the existing BERKAH POS offline-first architecture and existing cash-payment behavior. It must not widen the scope into a banking platform, payment gateway, merchant-management system, remote POS database, or new authority model. Do not weaken existing transaction atomicity, stock handling, audit history, or payment-state rules to simplify QRIS.

Do not introduce new external integrations, permissions, backend dependencies, or provider-specific behavior without a separate, explicit approval. Do not alter a merchant's bank account, QRIS registration, settlement configuration, or provider account under this authorization.

## 7. Authorization boundary and permanence

This record documents the Product Owner's explicit approval of the QRIS architecture and V1 method in the conversation dated 12 December 2026. It authorizes future BERKAH POS design and implementation work to follow the decisions above.

This record does not claim that source-code changes have already been implemented, tested, merged, released, or deployed. Those outcomes require their own execution evidence and repository records.

This ADR was recorded in the canonical BERKAH POS Android repository's default branch, `main`, at the historical Prompt 04 baseline commit `8cc5f12ee06abd4644c363bd588d4c94b4a59a9a`. That hash records the repository snapshot associated with the original decision; it is not a current-head pin. The Android `main` snapshot verified on 16 December 2026 was commit `638ab9b9ef777fe69d12e18b110fd5c5c7ecf3f6` / tree `11a86a471a7517ed78011198e38a19667420e322`. The ADR's presence records the approved architecture decision; it is not, by itself, evidence that runtime code is implemented, tested, released, or deployed. Those outcomes must be established independently from source, tests, CI, and release records.

## 8. Change control

No future prompt, implementation, or reviewer may silently reverse this decision by making any named bank or payment provider, CSV/XLSX import, a gateway, or an API mandatory for V1. Any change to this principle requires an explicit, documented Product Owner decision that supersedes ADR-QRIS-001.

---

**Approval source:** Explicit user statement in the BERKAH POS project conversation on 12 December 2026: the user authorized and approved the QRIS method and specifically approved the principle that BERKAH POS must be independent of the bank issuing QRIS, with simplicity prioritized for the initial product.
