# BERKAH POS Profit Intelligence — Phase 3 Report

**Date:** 4 December 2026 (Asia/Jakarta)  
**Repository:** `berkah-pos/btp`  
**Base:** `main` at `f917889e8f735dde3c6f908532085b5494a0f28c`  
**Working branch:** `feat/profit-intelligence-phase-3`  
**Implementation commit:** `e8248d290aa500124cbf76c8c2bf81d975687003`  
**Pull request:** [#43 — Product Cost & Operating Expense Management](https://github.com/berkah-pos/btp/pull/43)  
**Scope:** Phase 3 only. No Phase 4 or later work was started.

## PHASE

**PHASE:** 3 — PRODUCT COST & OPERATING EXPENSE MANAGEMENT  
**STATUS:** **BLOCKED — implementation committed; execution evidence is pending.**

The Phase 3 source changes and tests are committed to the dedicated GitHub branch and PR #43 is open against `main`. The phase is not marked GREEN because neither Android CI nor Room/emulator instrumentation produced a workflow run/check result for the PR head when this report was written. The local execution environment has Java 21, but no Gradle executable, no configured Android SDK, and no JDK 17 toolchain; an external Git clone also could not resolve `github.com`. No test command is represented as executed.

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

**Executed in this workspace:** none.

The following checks are required and have not yet been run against the Phase 3 commit:

| Command / workflow | Status |
|---|---|
| `./gradlew --no-daemon testDebugUnitTest --console=plain` | BLOCKED — not executed |
| `./gradlew --no-daemon compileDebugAndroidTestKotlin --console=plain` | BLOCKED — not executed |
| `./gradlew --no-daemon lintDebug --console=plain` | BLOCKED — not executed |
| `./gradlew --no-daemon assembleDebug --console=plain` | BLOCKED — not executed |
| `./gradlew --no-daemon connectedDebugAndroidTest --stacktrace --console=plain` | BLOCKED — not executed |

At the time of this report:
- PR #43 is open and not merged.
- GitHub reports the PR head as `e8248d290aa500124cbf76c8c2bf81d975687003`.
- The Actions run listing for that head returned no workflow runs.
- The commit check-runs endpoint returned zero check-runs.
- Therefore there are no measured test counts, failure counts, lint results, emulator results, or successful build artifacts to report.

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

**Inherited Phase 2 caveat:** the Phase 2 report identifies the authentic Room KSP schema export as outstanding. The current `main` schema directory still contains schema JSON files 1–4 while the database source is version 6. Phase 3 deliberately does not fabricate or modify Room schema files because it adds no schema change. This remains a separate repository baseline blocker to resolve before declaring the complete Profit Intelligence sequence fully GREEN.

## 6. Existing functionality regression

**Source review only; runtime regression evidence is pending.**

- Existing product save/edit fields, SKU/barcode uniqueness, and stock-management restrictions are retained.
- Checkout arithmetic, sale totals, discount/tax allocation, inventory issue logic, QRIS Static confirmation, and transaction receipt snapshots were not edited.
- Sales Growth Intelligence and Predictive Intelligence implementations were not edited.
- Existing Finance profit/loss aggregation definitions were not changed; expense records continue to be read through the existing period query.
- No Internet permission, backend, network API, analytics, telemetry, Firebase, external dependency, DI framework, or new Gradle module was introduced.

Runtime regression results remain BLOCKED until the relevant CI workflows execute on PR #43.

## 7. Outstanding risks

1. **CI execution blocker:** automatic GitHub Actions runs/check-runs were absent for the PR head when checked. The repository connector available for this session can read GitHub Actions results but does not expose a workflow-dispatch operation. The local environment also lacks Gradle, Android SDK, and JDK 17; repository cloning could not resolve GitHub.
2. **Inherited Room schema export gap:** the checked-in Room schema history does not yet reflect the runtime version 6 baseline, as already disclosed by Phase 2.
3. **Soft delete semantics:** operating expense deletion is intentionally represented by `isVoided` with audit retention, matching the existing storage model. It is not physical deletion.

## 8. Acceptance criteria checklist

| Criterion | Status | Evidence |
|---|---|---|
| HPP editable in existing product workflow | IMPLEMENTED — runtime test pending | Existing `ProductsScreen` editor updated |
| Unknown HPP distinct from explicit zero | IMPLEMENTED — runtime test pending | Nullable HPP input and repository tests added |
| Expense create/edit/delete works end-to-end | IMPLEMENTED — runtime test pending | Repository, ViewModel, Finance Compose flow and tests added |
| Expense records survive app/database restart | TEST ADDED — execution pending | Room close/reopen instrumentation case |
| Historical HPP snapshots remain unchanged after current HPP edits | IMPLEMENTED — runtime test pending | Repository checkout snapshot path unchanged; regression test added |
| UI integrated into existing navigation/design | PASS by source inspection | Existing Products and Finance destinations reused; no parallel navigation stack |
| Compose validation and interaction tests pass | BLOCKED | Tests added; no workflow result available |
| All mandatory phase tests pass | BLOCKED | No Phase 3 workflow run/check result available |

## 9. Next phase readiness

**NOT READY.** Phase 3 implementation is committed and submitted for review, but it is not GREEN until Android CI and POS/Room instrumentation complete successfully on the final PR head. The inherited Phase 2 schema-export issue also remains open. Do not start Phase 4 until the Phase 3 checks pass, the report is updated with actual evidence, and the project owner explicitly authorizes Phase 4.
