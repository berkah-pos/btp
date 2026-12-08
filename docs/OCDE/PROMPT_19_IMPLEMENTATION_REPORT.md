# Prompt 19 — Stock Reservation Prepare/Commit Saga

**Status:** Implemented and submitted as Draft PR [#74](https://github.com/berkah-pos/btp/pull/74). Branch: `feat/ocde-prompt-19-stock-reservation-saga`. Parent: Draft PR [#73](https://github.com/berkah-pos/btp/pull/73). Acceptance is pending Android CI, Room instrumentation, and authentic Room v11 KSP schema verification. This report does not declare Prompt 19 acceptance complete.

## Scope and architecture

Prompt 19 adds a LAN-only stock reservation saga to the Android POS repository. It reuses Prompt 17/18's authenticated foreground LAN transport, enrolled-device trust checks, typed command envelope, replay protection, authority sequence, immutable inventory ledger, and each terminal's independent Room database.

The website repository was not modified. The website remains a control plane only; no transaction, stock, product, reservation, customer, purchase, adjustment, expense, HPP, or profit data is uploaded to it. No cloud relay, merchant server, Cloudflare setting, or production deployment was introduced.

### Protocol

1. **PREPARE:** An enrolled POS replica sends stable product synchronization IDs, quantities, a canonical SHA-256 cart fingerprint, and a business idempotency key over the authenticated store LAN.
2. **Authority reservation:** The owner-designated authority validates merchant, store, authority epoch, replica device and installation, request fingerprint, replay sequence, nonce, and expiry. In one Room transaction it checks on-hand stock minus all active reservations and persists the reservation plus line items. A cryptographically random, 90-second token is returned.
3. **Local checkout:** The replica performs the existing local Room checkout, preserving the existing receipt, QRIS, costing, and ledger/outbox behavior. The sale and the replica's durable `COMMIT_PENDING` command are written in the same local Room transaction.
4. **COMMIT:** After local checkout, the replica sends the token and matching cart fingerprint. The authority validates the exact store/device/installation/epoch/token/fingerprint binding and atomically decrements its stock, appends the SALE movement to the immutable ledger with an authority sequence, and marks the reservation committed. Duplicate COMMIT requests return the original terminal outcome without a second stock decrement.
5. **CANCEL:** If local checkout fails, the replica durably queues CANCEL and tries to release the authority reservation. Repeated CANCEL is idempotent. A prepared grant left by process interruption before local checkout is queued for cancellation on the next coordinator start.
6. **Expiry and retry:** Expired PREPARED reservations stop counting as held stock immediately and are marked expired by the authority cleanup sweep. Replica COMMIT/CANCEL commands use a bounded, persistent retry queue with exponential backoff. A changed authority epoch or local device installation is not used to replay an old token; an unresolved COMMIT is retained as an explicit reconciliation state.

Reservation PREPARE, COMMIT, and CANCEL remain on the store's local Wi-Fi. The saga is not a cross-device ACID transaction.

### Offline behavior

If the authority cannot be reached or the foreground LAN coordinator is unavailable, the replica continues the existing local POS checkout. The receipt and cashier message show that the stock movement is pending and the stock may be stale. This intentionally preserves offline checkout; any resulting stock conflict is visible for later reconciliation, not silently presented as authority-confirmed.

Carts larger than the bounded reservation payload are also retained as local checkout with a clear pending-stock/reconciliation warning; the limit does not block the local POS transaction.

### Room and backup impact

- Room database version: **10 → 11**.
- Migration: **MIGRATION_10_11** creates:
  - `stock_reservations` — authority-local reservation scope, token hash, state, and expiry.
  - `stock_reservation_items` — reserved stable product IDs and quantities.
  - `stock_reservation_commands` — replica-local durable COMMIT/CANCEL queue and retry state, pinned to the sender device and installation.
- The authentic Room v11 schema JSON is intentionally not hand-authored. The Android CI schema job must export it from the actual KSP build artifact, validate its entities/fields/indices/version, and commit it to `app/schemas`.
- The user backup format remains at its existing schema version because reservation records and short-lived bearer tokens are not part of the business backup payload. Existing backup compatibility is therefore preserved without exporting reservation credentials.
- `targetSdk` remains 36. No Android 17/API 37 permission or target-SDK change is made here. Before a future targetSdk 37 change, document and implement the `ACCESS_LOCAL_NETWORK` runtime permission request at the point LAN discovery/connection is enabled; denial must leave local offline POS checkout available and clearly report that LAN reservation is unavailable.

## Exact paths changed

### Android application

- `app/src/main/java/id/berkahtigaputeri/basicpos/data/local/entity/StockReservationEntities.kt`
- `app/src/main/java/id/berkahtigaputeri/basicpos/data/local/dao/StockReservationDao.kt`
- `app/src/main/java/id/berkahtigaputeri/basicpos/data/local/BerkahPosDatabase.kt`
- `app/src/main/java/id/berkahtigaputeri/basicpos/data/multiterminal/StockReservationRepository.kt`
- `app/src/main/java/id/berkahtigaputeri/basicpos/data/multiterminal/LocalRevocationLanCoordinator.kt`
- `app/src/main/java/id/berkahtigaputeri/basicpos/data/repository/PosRepositoryImpl.kt`
- `app/src/main/java/id/berkahtigaputeri/basicpos/domain/model/PosModels.kt`
- `app/src/main/java/id/berkahtigaputeri/basicpos/BerkahPosApplication.kt`
- `app/src/main/java/id/berkahtigaputeri/basicpos/ui/cashier/CashierViewModel.kt`
- `app/src/main/java/id/berkahtigaputeri/basicpos/ui/cashier/CashierScreen.kt`

### Tests, schema guidance, and CI

- `app/src/androidTest/java/id/berkahtigaputeri/basicpos/data/multiterminal/StockReservationRepositoryTest.kt`
- `app/src/androidTest/java/id/berkahtigaputeri/basicpos/data/local/BerkahPosDatabaseMigrationTest.kt`
- `app/schemas/README.md`
- `.github/workflows/android-ci.yml`
- `.github/workflows/room-migration-tests.yml`
- `.github/workflows/ci-admission-check.yml`

### Report

- `docs/OCDE/PROMPT_19_IMPLEMENTATION_REPORT.md`

No file in `berkah-pos/Berkahtigaputeri` was changed.

## Tests added

`StockReservationRepositoryTest` adds instrumentation coverage for:

- active reservations preventing oversubscription and CANCEL releasing capacity;
- successful COMMIT decrementing stock and appending one authority-ledger event/sequence;
- duplicate COMMIT not decrementing stock twice;
- changed cart/idempotency payload rejection;
- invalid token and replacement-installation rejection;
- expiry releasing capacity and rejecting late COMMIT;
- authority cashier checkout respecting active reserved quantities;
- concurrent PREPARE requests not reserving more than on-hand stock;
- prevalidating every cart line before the first COMMIT stock write;
- reservation persistence across authority database close/reopen;
- durable replica COMMIT retry state and abandoned PREPARE cancellation.

The Room migration instrumentation test now asserts database version 11, the three reservation tables, sender identity columns, and key reservation indices.

## Verification record

- Local Gradle build/test commands: **not run** in this implementation session.
- Draft PR: [#74 — Prompt 19 stock reservation PREPARE/COMMIT saga](https://github.com/berkah-pos/btp/pull/74); initial submitted head `84834bf9d7faa0ef1211c3710dea7a9b7b4e0b23`.
- GitHub Actions: **pending workflow discovery at the submitted head**. Run IDs and URLs are recorded only after they are returned by GitHub.
- Authentic KSP Room v11 schema: **pending Android CI artifact**; no schema JSON or identity hash has been fabricated.
- CI admission, Android build/quality, and API 36 Room/POS instrumentation remain acceptance gates.

## Unresolved risks and operating boundaries

- A device/network interruption can occur after the authority accepts PREPARE or COMMIT but before the replica receives its acknowledgement. The durable queue retries known grants; if a COMMIT remains unresolved beyond reservation expiry, the cashier-facing result remains explicitly pending and the stock movement requires reconciliation.
- Offline replica sales can conflict with stock changes made elsewhere while disconnected. This is an acknowledged offline-first condition and must not be represented as authority-confirmed.
- Prompt 17 and Prompt 18 remain prerequisite Draft PRs and must pass their acceptance gates before any merge. Prompt 19 is stacked on Prompt 18 and is not independently deployable.
- No Cloudflare changes were made or required for this LAN-only feature. Any unrelated pre-existing website/Cloudflare work remains untouched.

## Next safe stage

Stop at Prompt 19 until PR validation is reviewed and all required gates are green. Do not start Prompt 20, merge any stacked PR, modify the website, or deploy production as part of this stage.
