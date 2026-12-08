# Prompt 20 — Implementation Report

**Stage:** OCDE Prompt 20 — Replica Stock Projection and Catalog Sync  
**Branch:** `feat/ocde-prompt-20-replica-projection-catalog-sync`  
**Base:** `feat/ocde-prompt-19-stock-reservation-saga`  
**Status:** Draft implementation; acceptance is not yet proven.

## Implemented in this stage

- Room v12 adds an independently keyed replica stock projection scoped by merchant, store, authority device, authority epoch and stable product sync ID.
- Signed authority snapshots populate stock quantity, product name, SKU, barcode, last authority sequence and authority timestamp.
- Signed, contiguous authority ledger pages update the replica projection and sync cursor in one Room transaction. The page is prevalidated before insertion or cursor advancement.
- Unknown products and tombstoned products cannot advance the replica cursor through a delta page. The foreground coordinator requests a fresh signed snapshot for an unknown-product or sequence-gap result.
- Replayed/out-of-order pages do not apply stock twice.
- A zero-quantity `PRODUCT_TOMBSTONE` is carried through the existing immutable authority ledger sequence. The replica preserves the last confirmed quantity while marking the projection tombstoned.
- An authority-side product deletion appends the tombstone and deletes the local authority product within one Room transaction.
- A replica cannot directly create/delete a shared product or modify its shared name, SKU or barcode. Local price and HPP edits remain local when shared identity fields are unchanged.
- The Products screen displays cached authority stock and sequence separately from local stock, and visibly identifies authority tombstones.
- The v11→v12 migration replaces the existing ledger insert-validation trigger explicitly, while retaining the immutable-ledger checks and allowing zero quantity only for opening-balance and product-tombstone events.
- The v12 schema workflow validates the authentic KSP artifact, entity inventory, required fields and indexes. No Room schema JSON or identity hash is hand-authored.

## Exact changed paths

- `.github/workflows/android-ci.yml`
- `app/schemas/README.md`
- `app/schemas/id.berkahtigaputeri.basicpos.data.local.BerkahPosDatabase/11.json` — inherited authentic Prompt 19 KSP schema artifact
- `app/src/main/java/id/berkahtigaputeri/basicpos/BerkahPosApplication.kt`
- `app/src/main/java/id/berkahtigaputeri/basicpos/data/local/BerkahPosDatabase.kt`
- `app/src/main/java/id/berkahtigaputeri/basicpos/data/local/dao/InventoryAuthoritySyncDao.kt`
- `app/src/main/java/id/berkahtigaputeri/basicpos/data/local/entity/InventoryReplicaStockProjectionEntity.kt`
- `app/src/main/java/id/berkahtigaputeri/basicpos/data/multiterminal/InventoryAuthoritySyncRepository.kt`
- `app/src/main/java/id/berkahtigaputeri/basicpos/data/multiterminal/LocalRevocationLanCoordinator.kt`
- `app/src/main/java/id/berkahtigaputeri/basicpos/data/repository/PosRepositoryImpl.kt`
- `app/src/main/java/id/berkahtigaputeri/basicpos/domain/model/PosModels.kt`
- `app/src/main/java/id/berkahtigaputeri/basicpos/domain/multiterminal/InventoryMovementIntent.kt`
- `app/src/main/java/id/berkahtigaputeri/basicpos/ui/products/ProductsScreen.kt`
- `app/src/androidTest/java/id/berkahtigaputeri/basicpos/data/local/BerkahPosDatabaseMigrationTest.kt`
- `app/src/androidTest/java/id/berkahtigaputeri/basicpos/data/local/InventoryAuthoritySyncRepositoryTest.kt`
- `docs/OCDE/PHASE_03_ARCHITECTURE_AND_PROTOCOL_DECISIONS.md`
- `docs/OCDE/PROMPT_20_IMPLEMENTATION_REPORT.md`

## Migration and protocol impact

- Room runtime moves from v11 to v12 with additive table/index creation. The production and demo Room builders both register the migration.
- Existing signed snapshot and catch-up protocols are reused; no new LAN transport, cloud relay, or website endpoint is introduced.
- `PRODUCT_TOMBSTONE` is a new authority-ledger movement type. It is immutable and sequenced like other authority events; its quantity delta must be zero and the prior stock quantity is retained.
- Backup format is unchanged. No cloud, website or Cloudflare inventory persistence is added.
- targetSdk remains 36.

## Request/approval boundary still outstanding

The fail-closed guard is in place: a replica cannot directly create/delete a shared product or modify its shared name/SKU/barcode. It may still edit local-only price/HPP fields on an existing product.

**The durable replica-originated catalog-change request queue, authenticated LAN request/response messages, and Inventory Authority approval/rejection UI are not implemented in this Draft.** New authority products also remain projection-only on replicas until an approved catalog-materialization path exists; the current projection deliberately does not invent local selling prices or HPP values. Therefore the full “approved catalog changes” mission is not complete and this PR must not be treated as acceptance-passed.

## Tests added or extended

- Full signed snapshot creates an authority-scoped replica projection.
- Multi-page signed ledger catch-up converges projected quantity and sequence.
- Replayed catch-up pages do not reapply stock or advance the cursor.
- Unknown product deltas are rejected without persisting a prefix or advancing the cursor.
- Merchant/store/authority scope isolation.
- Tombstone delivery retains the last confirmed quantity and records the authority sequence.
- Duplicate barcode is rejected without replacing the existing canonical product.
- Room migration asserts the v12 table, required columns, indexes and updated ledger trigger.

## Verification actually performed

- GitHub source inspection and commit-level diff review.
- GitHub commit comparison confirms the Prompt 20 branch is stacked on the current Prompt 19 head.
- No local Gradle build, JVM test, emulator test or physical multi-device test was executed in this session.
- Prompt 20 [Android CI #48009347214](https://github.com/berkah-pos/btp/actions/runs/48009347214) is **in progress**. The authentic Room v12 KSP schema export is a gated job inside that workflow.
- Prompt 20 [POS/Room Instrumentation #48009347276](https://github.com/berkah-pos/btp/actions/runs/48009347276) is **in progress** on the API 36 emulator.
- Prompt 20 [CI Admission Check #48009347391](https://github.com/berkah-pos/btp/actions/runs/48009347391) **passed** after the Prompt 19 branch trigger and v12 writer allowlist were added.
- Prompt 19 prerequisite evidence: [Android CI #48007187773](https://github.com/berkah-pos/btp/actions/runs/48007187773) **passed** its quality/build job; [CI Admission #48007193730](https://github.com/berkah-pos/btp/actions/runs/48007193730) **passed**; [POS/Room Instrumentation #48007190680](https://github.com/berkah-pos/btp/actions/runs/48007190680) **failed** six historical migration tests. Failures include missing migration paths to Room v11 from v1/v3/v5, an existing-table collision in a v6→v7 fixture, and a failed requirement in the v10 authority-sequence migration test. Prompt 19 acceptance therefore remains open.

## Explicit non-changes

- Website repository unchanged.
- No operational stock, products, sales, purchases, returns, expense, customer, HPP or profit data sent to the website/cloud.
- No Cloudflare settings changed.
- No production deployment, merge, force-push or main-branch write.

## Acceptance status

**NOT COMPLETE.** The snapshot/delta projection and listed regression tests are implemented, but the replica-originated catalog request/approval workflow and approved catalog materialization remain outstanding. CI and instrumentation have not yet verified this branch.
