# Prompt 20 — Replica Stock Projection and Catalog Sync

**Branch:** `feat/ocde-prompt-20-replica-projection-catalog-sync`  
**Pull request:** [PR #75 — Prompt 20](https://github.com/berkah-pos/btp/pull/75)  
**Base:** `feat/ocde-prompt-19-stock-reservation-saga` (PR #74)  
**Current source head:** `1874a60700e7ad9287460b5631a93974e3ba9db8`  
**State:** Draft; implementation submitted; acceptance gates pending.

## 1. Implemented

### Authority stock projection

- Room v12 adds `inventory_replica_stock_projections`, scoped by merchant, store, authority device, authority epoch and stable `productSyncId`.
- Authority-signed snapshots contain active product identity, barcode/SKU, authority stock quantity, the high-water authority sequence and authority timestamp.
- Snapshots also contain explicit product tombstones, including each tombstone's last known stock quantity. A replica joining after a deletion receives the tombstone in its initial snapshot.
- Signed contiguous ledger pages update stock projection, immutable event receipt and replica cursor atomically after whole-page validation.
- Replayed/out-of-order pages, wrong scope, invalid hash, unknown products and conflicting events cannot silently advance the cursor.
- A newly approved zero-stock product can be introduced by its authority-sequenced zero-delta `OPENING_BALANCE` catalog event. Other unknown-product movements remain rejected until the replica has the matching product projection.
- A `PRODUCT_TOMBSTONE` has `quantityDelta = 0` and preserves the previous `resultingStockQuantity`. It removes the product from active replica selection without fabricating a stock decrease.

### Replica-owned values remain local

- The projection table is separate from the replica's local operational product values.
- A signed snapshot or approved catalog event updates shared product identity (name, SKU and barcode) while preserving replica-owned selling price, local on-hand quantity, category and HPP/carrying value.
- The Products screen displays authority stock quantity/sequence separately from the terminal's local stock quantity.
- Tombstoned items are filtered from active product listing and barcode lookup and are blocked from a new replica checkout. Historical local product rows remain available to preserve past transaction references.

### Catalog request and approval

- Room v13 adds durable, merchant/store/authority/epoch/device-scoped catalog request records, request hashes, review state and unique idempotency indexes.
- Replica create/update/delete operations are saved as durable requests, not applied directly to the authority catalog.
- Requests use the existing same-store mutually authenticated LAN connection, enrolled peer credentials, authority epoch, replay sequence, nonce, bounded expiry, request digest and durable inbox.
- The wire idempotency key is separate from the stable catalog business idempotency key. A retry with a fresh transport envelope therefore does not create a duplicate business request.
- The designated Inventory Authority receives pending requests in the Products screen and explicitly approves or rejects them.
- Approval checks stable product identity and SKU/barcode uniqueness. Conflicts are stored as `CONFLICT` with a specific failure code.
- CREATE adds the canonical product with zero initial stock and publishes a sequenced zero-delta opening event.
- UPDATE changes canonical name/SKU/barcode but preserves the authority's stock, selling price and HPP/carrying value; it publishes a sequenced zero-delta event for catch-up.
- DELETE writes an immutable, sequenced zero-delta tombstone with the last authority stock quantity, then removes the product from the authority's active product table.
- A signed stock snapshot returns completed APPROVED/REJECTED/CONFLICT outcomes only for the requesting replica. Replica application checks the matching merchant, store, authority, epoch and requesting device before updating the local request state.

## 2. Room migration and protocol impact

- Room runtime is now version 13.
- Migration 11→12 adds the scoped stock projection and updates the immutable-ledger insert trigger to allow the `PRODUCT_TOMBSTONE` zero-delta event type while retaining the other ledger validation rules.
- Migration 12→13 adds durable catalog change requests and the associated uniqueness/review indexes.
- Production and demo Room builders both register migrations through 12→13.
- The guarded Android CI job checks an authentic Room v13 KSP schema artifact from the exact Prompt 20 PR head. The schema JSON and identity hash are not hand-authored. Room v11's existing schema baseline is inherited from the Prompt 19 branch; no v12 schema JSON has been fabricated.
- The business backup format is unchanged.
- Existing LAN transport is reused. No cloud relay, merchant backend, website endpoint or new operational website database was introduced.

## 3. Exact changed paths in the Prompt 20 PR comparison

- `.github/scripts/check-actions-security.py`
- `.github/workflows/android-ci.yml`
- `.github/workflows/ci-admission-check.yml`
- `.github/workflows/room-migration-tests.yml`
- `AGENTS.md`
- `app/schemas/README.md`
- `app/schemas/id.berkahtigaputeri.basicpos.data.local.BerkahPosDatabase/11.json` (existing authentic Prompt 19 schema baseline in the stacked branch; not hand-authored for Prompt 20)
- `app/src/main/java/id/berkahtigaputeri/basicpos/BerkahPosApplication.kt`
- `app/src/main/java/id/berkahtigaputeri/basicpos/data/local/BerkahPosDatabase.kt`
- `app/src/main/java/id/berkahtigaputeri/basicpos/data/local/dao/InventoryAuthoritySyncDao.kt`
- `app/src/main/java/id/berkahtigaputeri/basicpos/data/local/entity/InventoryCatalogChangeRequestEntity.kt`
- `app/src/main/java/id/berkahtigaputeri/basicpos/data/local/entity/InventoryReplicaStockProjectionEntity.kt`
- `app/src/main/java/id/berkahtigaputeri/basicpos/data/multiterminal/InventoryAuthoritySyncRepository.kt`
- `app/src/main/java/id/berkahtigaputeri/basicpos/data/multiterminal/LocalRevocationLanCoordinator.kt`
- `app/src/main/java/id/berkahtigaputeri/basicpos/data/multiterminal/ProductCatalogChangeRepository.kt`
- `app/src/main/java/id/berkahtigaputeri/basicpos/data/repository/PosRepositoryImpl.kt`
- `app/src/main/java/id/berkahtigaputeri/basicpos/domain/model/PosModels.kt`
- `app/src/main/java/id/berkahtigaputeri/basicpos/domain/model/ProductCatalogChangeRequest.kt`
- `app/src/main/java/id/berkahtigaputeri/basicpos/domain/multiterminal/InventoryAuthorityPolicy.kt`
- `app/src/main/java/id/berkahtigaputeri/basicpos/domain/multiterminal/InventoryMovementIntent.kt`
- `app/src/main/java/id/berkahtigaputeri/basicpos/domain/repository/PosRepository.kt`
- `app/src/main/java/id/berkahtigaputeri/basicpos/ui/products/ProductsScreen.kt`
- `app/src/main/java/id/berkahtigaputeri/basicpos/ui/products/ProductsViewModel.kt`
- `app/src/androidTest/java/id/berkahtigaputeri/basicpos/data/local/BerkahPosDatabaseMigrationTest.kt`
- `app/src/androidTest/java/id/berkahtigaputeri/basicpos/data/local/InventoryAuthoritySyncRepositoryTest.kt`
- `app/src/androidTest/java/id/berkahtigaputeri/basicpos/data/local/ProductCatalogChangeRepositoryTest.kt`
- `docs/OCDE/PROMPT_20_IMPLEMENTATION_REPORT.md`

## 4. Tests added or extended

- Signed snapshot and contiguous delta convergence.
- Duplicate/replayed page rejection and no cursor advance on unknown product.
- Merchant/store/authority scope isolation.
- Replica-local selling price, local stock and HPP preservation during authority identity projection.
- Replica-local barcode conflict rejection without cursor advancement.
- Authority-side duplicate barcode approval conflict without canonical product mutation.
- Approved catalog update preserves authority stock, price and HPP while emitting an authority sequence event.
- Approved catalog deletion emits a zero-delta tombstone with the last known stock quantity.
- Existing replicas and late-joining replicas receive the tombstone.
- Room v1→v13 migration table, columns, trigger and index assertions.

## 5. Verification status

Current evidence is for source head `1874a60700e7ad9287460b5631a93974e3ba9db8`.

- [CI Admission Check #373](https://github.com/berkah-pos/btp/actions/runs/48015259712): **PASSED**. This includes the corrected exact allowlist for the Room v13 schema job and its explicit checkout credential exception.
- [Android CI #689](https://github.com/berkah-pos/btp/actions/runs/48015259607): **IN PROGRESS** at last inspection. Its quality/build job had started runner setup; Kotlin compilation had not yet been reported.
- [POS / Room Instrumentation #520](https://github.com/berkah-pos/btp/actions/runs/48015259594): **IN PROGRESS** at last inspection. The API 36 emulator setup had started; instrumentation tests had not yet been reported.
- The first Prompt 20 Admission attempt, [run #372](https://github.com/berkah-pos/btp/actions/runs/48015020381), failed because the repository security checker still expected the old Room v12 schema job ID. The checker and its checkout exception were aligned to the current Room v13 job; run #373 then passed.
- No local Gradle build or local emulator run was performed through the GitHub API session. The two active CI workflows must provide the compilation and instrumentation evidence.
- The authentic Room v13 schema artifact job is part of Android CI and has not yet been reported as completed.

## 6. Outstanding acceptance and prerequisites

**Prompt 20 is not acceptance-complete yet.** Android CI, API 36 instrumentation and the authentic Room v13 KSP artifact gate are still pending. Physical multi-device Wi-Fi, interrupted-transfer/power-loss and long-outage validation also remain outstanding.

Prompt 17 PR #72, Prompt 18 PR #73 and Prompt 19 PR #74 remain open Draft prerequisites. Prompt 19's migration/instrumentation acceptance issues must be resolved before any stacked PR is merged. PR #75 remains Draft and must not be merged ahead of those prerequisites.

## 7. Explicit non-changes

- Website repository unchanged.
- No operational inventory, product, reservation, transaction, purchase, adjustment, return, expense, customer, HPP or financial data uploaded to website/cloud.
- No Cloudflare settings changed.
- No backup-format change.
- No targetSdk change (remains 36).
- No merge, production deployment, force-push or main-branch write.
