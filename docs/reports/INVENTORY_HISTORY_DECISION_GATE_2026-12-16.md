# Inventory History Decision Gate — 16 December 2026

## Decision

**NO-GO for a new unified movement ledger or full historical movement replay at this time.**

The supplied requirements do not establish full stock/HPP movement replay as an approved product requirement. Existing source records and current product balances support implemented checkout, purchase, return, loss, and financial-reporting workflows. They do not reconstruct every movement before the first known checkpoint. Missing history must remain explicitly unknown rather than being replaced with fabricated opening values.

This is a decision gate only. No production logic, Room entity, Room schema, migration, backup-format change, authority sequence, or synchronization behavior is added.

## Findings from current source

### M-04 — opening stock and baseline history

- `MIGRATION_3_4` creates an `OPENING` adjustment for each product with positive stock when inventory movement tracking is introduced. Its timestamp is migration time, not the true historical acquisition date. Unknown `inventoryValueRupiah` remains NULL.
- `MIGRATION_7_8` creates a `STOCK_BASELINE` adjustment for positive-stock products lacking both an `OPENING` and a `STOCK_BASELINE` row. It records then-current quantity and carrying value. Previous value is NULL because the pre-checkpoint amount is unknown; next value is current value, including NULL when unknown. `NOT EXISTS` makes this idempotent.
- New products with initial stock also receive an `OPENING` adjustment.

These records establish an earliest known checkpoint. They do not prove the original stock date or movement sequence before it.

### M-05 — HPP revaluation history

The current `InventoryAdjustmentEntity` contains `previousInventoryValueRupiah` and `nextInventoryValueRupiah`.

- An unknown-to-known baseline records NULL as previous value and the established carrying amount as next value.
- A known revaluation records both endpoints. Legacy `inventoryValueChangeRupiah` is an absolute difference and cannot independently indicate direction.
- Clearing HPP records the known previous amount and NULL as next amount; it does not fabricate zero.
- Historical transaction-item HPP snapshots remain unchanged when current product HPP changes or is cleared.

Legacy revaluation rows created before structured endpoints cannot be reconstructed exactly from an absolute difference alone. Missing endpoints remain unknown.

## Answers to the decision questions

1. **Is full movement replay confirmed?** No, not from the supplied requirements. Current balances plus known purchase, sale, return, loss, and adjustment records support present operations, but do not provide complete pre-checkpoint history.
2. **Minimum opening-stock reconstruction if later approved:** one checkpoint per positive-stock product without an earlier `OPENING` or `STOCK_BASELINE` row. Store current quantity, migration timestamp, and carrying value only when known. Set previous value to NULL. Do not invent original dates, acquisition quantities, or costs. Current v7→v8 migration already implements this for eligible older installations.
3. **Minimum HPP history:** retain previous and next total carrying values. NULL means unknown/unvalued or explicitly cleared according to the transition; it is not zero. Derive signed delta only where both endpoints are known. An old absolute delta alone is insufficient.
4. **Migration/backup/tests if later approved:** first prove supported data lacks a required checkpoint. Only then propose a forward Room migration that inserts missing checkpoints conditionally and idempotently without deleting or rewriting history. Backup schema v10 already carries both endpoint fields in `inventoryAdjustments`; adding rows uses the existing collection and needs no schema bump by itself. Any new serialized field/invariant needs separate compatibility review and deliberate versioning. Test authentic source shapes, one-time checkpoints, known versus NULL values, backup export/restore, and repeated migration safety.
5. **Unreconstructable data:** true opening dates/quantities without source; movements before the earliest checkpoint; exact before/after HPP endpoints for legacy rows storing only absolute difference; and HPP amounts unknown or cleared without retained previous value.
6. **Smallest solution:** retain current balances and existing purchase, sale, return, loss, `OPENING`, `STOCK_BASELINE`, `COST_BASELINE`, and `COST_REVALUATION` records. Preserve unknowns as NULL. Do not add an append-only ledger, event sequence, authority epoch, stock-count workflow, or arbitrary adjustment workflow.

## File-by-file proposal if the owner later approves replay

| File | Proposal — not implemented |
|---|---|
| `app/src/main/java/id/berkahtigaputeri/basicpos/data/local/entity/PosEntities.kt` | Reuse existing adjustment endpoint fields unless an approved requirement proves another field necessary. Do not fabricate values. |
| `app/src/main/java/id/berkahtigaputeri/basicpos/data/local/BerkahPosDatabase.kt` | Add a forward migration only if a reproducible missing-baseline state exists. Insert checkpoints conditionally/idempotently; preserve prior rows. |
| `app/src/main/java/id/berkahtigaputeri/basicpos/data/repository/PosRepositoryImpl.kt` | Keep purchases, sales, returns, losses, and HPP transitions atomic with current-balance updates. Do not infer historic events. |
| `app/src/main/java/id/berkahtigaputeri/basicpos/data/backup/PosBackupService.kt` | Preserve NULL endpoints. Increment backup schema only if a new serialized field/invariant changes the contract. |
| `app/src/main/java/id/berkahtigaputeri/basicpos/data/backup/PosBackupValidator.kt` | Validate known endpoint arithmetic without forcing unknown legacy endpoints to become known. |
| `app/src/androidTest/java/id/berkahtigaputeri/basicpos/data/local/BerkahPosDatabaseMigrationTest.kt` | Test authentic source-version database shapes, idempotent checkpoints, and verified missing-baseline cases if found. |
| `app/src/androidTest/java/id/berkahtigaputeri/basicpos/data/repository/ProductCostManagementTest.kt` | Retain baseline, upward/downward revaluation, explicit clear, and immutable sale HPP snapshot tests. |
| `app/src/androidTest/java/id/berkahtigaputeri/basicpos/data/backup/PosBackupAllCollectionsRoundTripTest.kt` | Verify known endpoints and NULL/unknown values survive export and restore. |
| `docs/ARSITEKTUR.md` and `docs/IMPLEMENTASI_BASIC_POS.md` | Explain that movement history starts at the earliest known checkpoint and cannot reconstruct pre-checkpoint events. |

## Approval gate

Current source already implements the v3→v4 opening snapshot, v7→v8 guarded stock baseline, structured HPP endpoints, and associated migration/cost-management tests. The evidence does not justify another schema change.

**Explicit product-owner decision required before future implementation:** confirm whether BERKAH POS must replay quantity and carrying value from a complete event history back to each product's origin, or whether current balance plus known source records and explicit checkpoints remains the intended contract.
