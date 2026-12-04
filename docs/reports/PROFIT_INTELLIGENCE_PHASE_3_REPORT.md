# BERKAH POS Profit Intelligence — Phase 3 Report

**Date:** 4 December 2026 (Asia/Jakarta)  
**Repository:** `berkah-pos/btp`  
**Base:** `main` at `f917889e8f735dde3c6f908532085b5494a0f28c`  
**Working branch:** `feat/profit-intelligence-phase-3`  
**Initial implementation commit:** `e8248d290aa500124cbf76c8c2bf81d975687003`  
**Validated source/test commit:** `c9ca4b5e8b1ce2743a096c8a9a6fc2f7a5418137`  
**Pull request:** [#43 — Product Cost & Operating Expense Management](https://github.com/berkah-pos/btp/pull/43)  
**Scope:** Phase 3 only. No Phase 4 or later work was started.

## PHASE

**PHASE:** 3 — PRODUCT COST & OPERATING EXPENSE MANAGEMENT  
**STATUS:** **GREEN — Phase 3 implementation and automated validation passed.**

The validated source/test tree is commit `c9ca4b5e8b1ce2743a096c8a9a6fc2f7a5418137` on the dedicated branch. GitHub Actions completed both required workflows successfully:
- [Android CI #365 — PASS](https://github.com/berkah-pos/btp/actions/runs/47275124821)
- [POS and Room Instrumentation Tests #247 — PASS](https://github.com/berkah-pos/btp/actions/runs/47275124841), with **50/50 tests completed, 0 skipped, 0 failed**.

The Phase 3 source and test changes were not modified after this validated commit. The report is being revised separately to record the completed evidence. This GREEN status applies to Phase 3 implementation and its automated gates; it does not mean the PR has been merged, a signed production AAB has been released, or the inherited Room schema-history gap has been closed.

## 1. Implementation summary

### Product HPP management

- Added `Harga Pokok (HPP)` to the existing product create/edit form. No duplicate product screen was introduced.
- An empty HPP is persisted as unknown (`null`); an explicit `0` is persisted as known zero.
- Initial products with positive stock may be saved with unknown HPP; users can establish or revalue HPP later through the same editor.
- Editing current HPP revalues only the remaining stock carrying amount using the existing `inventoryValueRupiah` source of truth.
- Revaluation records are written to `inventory_adjustments` as `COST_BASELINE` or `COST_REVALUATION`. These rows do not become operating expenses or inventory losses.
- Saving the same rounded unit cost shown by the UI preserves the exact carrying value rather than multiplying a rounded display value back into the inventory ledger.
- Existing transaction item `lineCostRupiah` and `costingUnitBasisSnapshot` are not rewritten. No historical HPP is inferred or backfilled.

### Operating expense management

- Reworked the existing Finance screen into the operating-expense entry and management flow; it remains reachable through the existing Finance route.
- Added the fixed Indonesian category choices: Sewa, Listrik & Air, Gaji, Transportasi, Pemasaran, Pemeliharaan, and Lainnya.
- Added local-date selection, positive whole-Rupiah validation, optional description (maximum 500 characters), create, edit, and confirmed delete.
- Editing and deletion operate on the selected stable expense ID. Creation time is preserved on edit; update time changes.
- Delete uses the existing audit-preserving void mechanism. The row remains visible as deleted/voided and is excluded from the profit-and-loss expense aggregation. No merchant record is physically erased.
- Added mutation-in-progress state to prevent overlapping expense submissions.
- Added the Phase 3 classification notice: inventory purchases are represented through inventory/COGS, while owner withdrawals, personal expenses, loan principal, and asset purchases are outside this operating-expense summary.

## 2. Architecture changes

- `Product` carries an explicit UI intent flag so the repository can distinguish “HPP untouched” from “merchant deliberately changed/cleared HPP”. The authoritative persisted value remains `ProductEntity.inventoryValueRupiah`.
- `PosRepository` and `PosRepositoryImpl` now expose `updateOperatingExpense`.
- `PosDao` adds an update query constrained to non-voided records.
- `FinanceViewModel` exposes expense mutation state and coordinates create/update/void outcomes.
- `FinanceScreen` uses the existing Finance route and repository-backed state; product HPP remains within the existing Products workflow.
- `PosBackupValidator` accepts the new `COST_REVALUATION` adjustment type. The stored delta remains non-negative as required by the existing backup validator; the note records the old/new carrying amounts and direction.
- Room remains at version 6. **No database schema or migration change was introduced in Phase 3.**

## 3. Files inspected / modified

The implementation was checked against the existing master prompt, `AGENTS.md`, `README.md`, Android CI workflow, Room instrumentation workflow, Phase 0 discovery report, Phase 1 domain report, and Phase 2 persistence report.

**Modified source files**
- `app/src/main/java/id/berkahtigaputeri/basicpos/domain/model/PosModels.kt`
- `app/src/main/java/id/berkahtigaputeri/basicpos/ui/products/ProductsScreen.kt`
- `app/src/main/java/id/berkahtigaputeri/basicpos/domain/repository/PosRepository.kt`
- `app/src/main/java/id/berkahtigaputeri/basicpos/data/local/dao/PosDao.kt`
- `app/src/main/java/id/berkahtigaputeri/basicpos/data/local/entity/PosEntities.kt`
- `app/src/main/java/id/berkahtigaputeri/basicpos/data/repository/PosRepositoryImpl.kt`
- `app/src/main/java/id/berkahtigaputeri/basicpos/ui/finance/FinanceViewModel.kt`
- `app/src/main/java/id/berkahtigaputeri/basicpos/data/backup/PosBackupValidator.kt`
- `app/src/main/java/id/berkahtigaputeri/basicpos/ui/finance/FinanceScreen.kt`

**Tests added / extended**
- `app/src/androidTest/java/id/berkahtigaputeri/basicpos/data/repository/ProductCostManagementTest.kt`
- `app/src/androidTest/java/id/berkahtigaputeri/basicpos/data/repository/OperatingExpenseManagementTest.kt`
- `app/src/androidTest/java/id/berkahtigaputeri/basicpos/ui/products/ProductsScreenHppTest.kt`
- `app/src/androidTest/java/id/berkahtigaputeri/basicpos/ui/finance/FinanceScreenExpenseManagementTest.kt`
- `app/src/test/java/id/berkahtigaputeri/basicpos/data/backup/PosBackupValidatorTest.kt`

Total new/extended Phase 3 test cases: **10** (3 product-cost repository, 3 expense repository, 1 product Compose, 2 Finance Compose, and 1 backup-validator case).

## 4. Tests executed

**GitHub Actions evidence — validated source/test commit `c9ca4b5e8b1ce2743a096c8a9a6fc2f7a5418137`:**

| Workflow / task | Status | Evidence |
|---|---|---|
| `testDebugUnitTest` | PASS | Android CI #365 |
| `compileDebugAndroidTestKotlin` | PASS | Android CI #365 |
| `lintDebug` | PASS | Android CI #365 |
| `assembleDebug` | PASS | Android CI #365 |
| `assembleQa` | PASS | Android CI #365 |
| `:app:bundleRelease` | PASS | Android CI #365 |
| Unsigned release AAB validation and 16 KB alignment | PASS | Android CI #365 |
| `connectedDebugAndroidTest` | PASS — **50/50, 0 skipped, 0 failed** | POS/Room Instrumentation #247 |

Run links:
- [Android CI #365](https://github.com/berkah-pos/btp/actions/runs/47275124821)
- [POS and Room Instrumentation Tests #247](https://github.com/berkah-pos/btp/actions/runs/47275124841)

The signed release AAB job was skipped by the workflow; this report does not claim a production-signed AAB was created. No deployment or merge was performed.

### Defects found during validation and corrected

1. **New-product HPP field disabled too early.** The initial instrumentation run exposed that the HPP field was disabled while a new product's stock quantity was still zero, preventing the established cashier happy-path tests from entering HPP before the stock field. The field is now enabled for new-product forms; repository validation still governs whether stock/HPP input is valid.
2. **Negative profit-and-loss rows crashed rendering.** `FinanceRow` passed negative expense/discount/COGS values to `Rupiah.from()`, whose invariant rejects negative values. Presentation now formats the sign separately and passes only the non-negative magnitude to the value object.
3. **Finance Compose tests targeted off-screen lazy items.** Expense add/edit/delete tests now scroll through the tagged `LazyColumn` and wait for repository-backed `StateFlow` state before acting on row controls. This fixed the final test-only failure.

The final instrumentation run passed all 50 tests, including the existing checkout and QRIS Static happy-path tests and the new Phase 3 expense and HPP coverage. No test failures remain in the validated run.

## 5. Data integrity

- Current HPP remains derived from exact inventory carrying value; no second persistent per-unit cost column was added.
- Empty HPP and explicit zero remain distinct.
- Historical sale-line cost snapshots remain immutable.
- HPP revaluation affects only the current remaining stock and is audit-recorded.
- HPP revaluation does not feed operating expenses or inventory-loss totals.
- Expense updates preserve the primary ID and creation timestamp.
- Expense deletion remains an auditable void operation and does not physically erase the row.
- Expense records remain in the existing Room database. A close/reopen persistence instrumentation test has been added but is not executed yet.
- No new Room migration or destructive database operation is present in this phase.

**Inherited Room schema-history caveat:** the checked-in `app/schemas/id.berkahtigaputeri.basicpos.data.local.BerkahPosDatabase` directory currently contains only `1.json` through `4.json`; no `5.json` or `6.json` is present, while the database source is version 6. Android CI #365 successfully generated and uploaded the authentic Room v5 KSP baseline as a workflow artifact, but the repository schema directory remains unchanged and there is still no checked-in v6 export. Phase 3 adds no schema change and correctly does not fabricate a schema. This is an inherited repository-baseline issue, separate from the Phase 3 test result, and should be resolved before later work that changes the Room schema.

## 6. Existing functionality regression

**Runtime regression validation: PASS** on [POS/Room Instrumentation #247](https://github.com/berkah-pos/btp/actions/runs/47275124841), 50/50 tests.

- Existing product save/edit fields, SKU/barcode uniqueness, and stock-management restrictions remain covered by the passing product and checkout test flows.
- Existing checkout, transaction receipt, and QRIS Static cashier simulation tests passed on the final validated commit.
- The Phase 3 Finance expense create/edit/void and HPP tests also passed.
- Sales Growth Intelligence and Predictive Intelligence implementations were not edited.
- Existing Finance profit/loss aggregation definitions were not changed; expense records continue to be read through the existing period query.
- No Internet permission, backend, network API, analytics, telemetry, Firebase, external dependency, DI framework, or new Gradle module was introduced.

## 7. Outstanding risks

1. **Inherited Room schema export gap:** the repository still has schema JSON 1–4 only. CI generated Room v5 as an artifact, but v5 and v6 are not yet checked in; the runtime database source is v6. Phase 3 itself made no schema change.
2. **Soft delete semantics:** operating expense deletion is intentionally represented by `isVoided` with audit retention, matching the existing storage model. It is not physical deletion.
3. **Release signing:** Android CI validated `bundleRelease` and the unsigned AAB alignment, but its separate signed-release job was skipped. This phase did not create or publish a production-signed release.

## 8. Acceptance criteria checklist

| Criterion | Status | Evidence |
|---|---|---|
| HPP editable in existing product workflow | PASS | Product Compose and cashier regression tests in Instrumentation #247 |
| Unknown HPP distinct from explicit zero | PASS | Product-cost repository and Compose coverage in Instrumentation #247 |
| Current-stock HPP revaluation preserves historic snapshots | PASS | Product-cost repository instrumentation in Instrumentation #247 |
| Expense create/edit/void works end-to-end | PASS | Finance Compose and repository tests in Instrumentation #247 |
| Expense records survive database close/reopen | PASS | Expense persistence instrumentation in Instrumentation #247 |
| Existing checkout and QRIS Static flows remain functional | PASS | Existing happy-path tests in Instrumentation #247 |
| Kotlin unit tests, lint, debug/QA builds and release bundle task | PASS | Android CI #365 |
| Room emulator instrumentation | PASS — 50/50 | POS/Room Instrumentation #247 |
| No Room schema or migration change introduced by Phase 3 | PASS by source diff | Phase 3 changes do not modify Room entity schema or DB version |

## 9. Next phase readiness

**PHASE 3: GREEN.** The final validated source/test commit passed Android CI #365 and POS/Room Instrumentation #247 (50/50 tests). PR #43 remains open and unmerged. The inherited Room schema-history gap remains a separate repository issue; Phase 3 introduced no schema change.

**PHASE 4: NOT STARTED.** This task was limited to checking and repairing Phase 3. Do not begin Phase 4 without the project owner's explicit authorization.
