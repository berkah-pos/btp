# BERKAH POS Profit Intelligence — Phase 0 Discovery Report

**Date:** 4 December 2026 (Asia/Jakarta)  
**Repository:** `berkah-pos/btp`  
**Baseline branch:** `main`  
**Baseline commit:** `398d800f8b862a82b086ba935f22179a17977019`  
**Working branch:** `feat/profit-intelligence-phases-0-2`  
**Scope:** Read-only repository discovery and architecture design.  
**Source contract:** `BERKAH_POS_PROFIT_INTELLIGENCE_MASTER_AGENT_PROMPT.md`

## 1. Executive determination

The existing Android application already contains inventory costing, exact line-level HPP totals, operating-expense capture, returns, and a basic profit-and-loss report. Profit Intelligence must extend those foundations; it must not add a second inventory valuation ledger or replace the existing P&L.

The exact persisted inventory-cost source is `products.inventoryValueRupiah`, representing the total current inventory carrying value. The exact historical sale-line COGS source is `transaction_items.lineCostRupiah`. `unitCostRupiah` is rounded informational data and must not be multiplied back to recreate COGS.

The current transaction quantity is an integer `Long`. No product unit label, pack conversion, base-unit conversion, or fractional quantity model was found in the current product/checkout entities. A sale quantity and stock quantity therefore share the same implicit product stock unit today. Do not invent conversion factors.

**Important repository finding:** the runtime Room database is version **5** and registers migration 4→5 for QRIS payment metadata. The checked-in schema directory contains only 1.json through 4.json, while `app/schemas/README.md` incorrectly calls version 4 current. A clean-main Android CI artifact (run 347, head SHA above) also contained only schema files 1–4 even though the source declares Room version 5. This is a real schema-export baseline gap, not a basis for fabricating schema JSON. The Phase 2 KSP output must be generated and independently verified.

## 2. Current architecture

```text
Jetpack Compose screens
  ├── Dashboard / Products / Cashier / Transactions / Finance
  └── ViewModels (StateFlow / coroutine orchestration)
            |
            v
      PosRepository interface
            |
            v
      PosRepositoryImpl
       ├── Room withTransaction for checkout, purchase, return and stock loss
       ├── existing domain calculators (checkout and inventory costing)
       └── period/finance/predictive aggregation orchestration
            |
            v
          PosDao
            |
            v
          Room / SQLite
  + Preferences DataStore via UserPreferencesRepository

BerkahPosApplication
  ├── production Room database + PosRuntime
  ├── isolated demo Room database + PosRuntime
  └── manual AppContainer (no DI framework)
```

The application is Kotlin, Jetpack Compose, Material 3, MVVM, Repository Pattern, Coroutines/Flow, Room, Preferences DataStore and manual `AppContainer`. The current database file is `berkah-pos.db`; the application also creates a distinct demo database. Production and demo database builders register migrations 1→2, 2→3, 3→4 and 4→5.

## 3. Verified source-of-truth file map

| Responsibility | Verified source |
|---|---|
| Room entities | `app/src/main/java/id/berkahtigaputeri/basicpos/data/local/entity/PosEntities.kt` |
| Room database and migrations | `app/src/main/java/id/berkahtigaputeri/basicpos/data/local/BerkahPosDatabase.kt` |
| DAO and finance projections | `app/src/main/java/id/berkahtigaputeri/basicpos/data/local/dao/PosDao.kt` |
| Product, sale-line and checkout models | `app/src/main/java/id/berkahtigaputeri/basicpos/domain/model/PosModels.kt` |
| Checkout arithmetic | `app/src/main/java/id/berkahtigaputeri/basicpos/domain/model/CheckoutCalculator.kt` |
| Exact inventory valuation and allocation | `app/src/main/java/id/berkahtigaputeri/basicpos/domain/model/InventoryCostingCalculator.kt` |
| Finance/expense models | `app/src/main/java/id/berkahtigaputeri/basicpos/domain/model/FinancialModels.kt` |
| Repository contract | `app/src/main/java/id/berkahtigaputeri/basicpos/domain/repository/PosRepository.kt` |
| Repository implementation / checkout | `app/src/main/java/id/berkahtigaputeri/basicpos/data/repository/PosRepositoryImpl.kt` |
| Manual application graph | `app/src/main/java/id/berkahtigaputeri/basicpos/BerkahPosApplication.kt` |
| Finance UI/ViewModel | `app/src/main/java/id/berkahtigaputeri/basicpos/ui/finance/FinanceScreen.kt`, `FinanceViewModel.kt` |
| Product UI/ViewModel | `app/src/main/java/id/berkahtigaputeri/basicpos/ui/products/ProductsScreen.kt`, `ProductsViewModel.kt` |
| Existing local date periods | `app/src/main/java/id/berkahtigaputeri/basicpos/domain/model/SalesPeriodCalculator.kt` |
| Existing sales-growth calculation | `app/src/main/java/id/berkahtigaputeri/basicpos/domain/model/SalesGrowthCalculator.kt` |
| Backup serializer / restore | `app/src/main/java/id/berkahtigaputeri/basicpos/data/backup/PosBackupService.kt`, `PosBackupValidator.kt` |
| Room migration tests | `app/src/androidTest/java/id/berkahtigaputeri/basicpos/data/local/BerkahPosDatabaseMigrationTest.kt` |
| Checkout repository tests | `app/src/androidTest/java/id/berkahtigaputeri/basicpos/data/repository/PosRepositoryCheckoutTest.kt` |
| Finance repository tests | `app/src/androidTest/java/id/berkahtigaputeri/basicpos/data/repository/PosRepositoryFinanceTest.kt` |
| Existing domain unit tests | `app/src/test/java/id/berkahtigaputeri/basicpos/domain/model/` |
| Android quality workflow | `.github/workflows/android-ci.yml` |
| Room migration instrumentation workflow | `.github/workflows/room-migration-tests.yml` |

## 4. Product, inventory and unit semantics

- `ProductEntity.inventoryValueRupiah: Long?` is the exact total carrying value of current stock. Null means the remaining stock is unvalued/unknown.
- `Product.averageCostRupiah` is derived from carrying value divided by current `stockQuantity`, rounded HALF_UP for display. It is not an independent accounting source.
- New-product/baseline cost input is write-only; product save logic translates it into exact total carrying value.
- Stock purchase, landed-cost allocation, sale issue and return/restock update the exact inventory value through the existing repository/domain costing path.
- Quantity fields for products, cart lines, sale items and purchase lines are all `Long`. No persisted unit, conversion ratio, pack size or decimal quantity support exists.
- Therefore Phase 2 must expose current unit cost as a nullable derived value from the exact inventory carrying value and use an explicit stock-unit basis marker for new sale-line snapshots. A second persisted unit-cost ledger would create divergent sources of truth and is not approved by the existing costing design.

## 5. Checkout and historical snapshot data-flow

1. `PosRepositoryImpl.checkout()` validates inputs and enters `database.withTransaction`.
2. It consolidates duplicate product lines and reads the current product rows within the transaction.
3. `CheckoutCalculator` produces the existing subtotal, discount, tax and total.
4. Discount is allocated deterministically to sale lines; tax is allocated separately.
5. `InventoryCostingCalculator.costOfIssue(inventoryValueRupiah, stockQuantity, issueQuantity)` releases an exact share of the carrying value (including the final-unit remainder).
6. Product stock and carrying value are updated inside the same Room transaction.
7. Transaction header and transaction items are inserted inside that same transaction. Each line stores exact `lineCostRupiah`, rounded informational `unitCostRupiah`, and line discount/tax allocations.
8. Receipt rows are read before the transaction commits.

Existing instrumentation tests already exercise duplicate-line aggregation, stock rollback after conditional stock-update failure, transaction-item insert rollback, concurrent last-unit checkout, and receipt snapshot preservation.

**Phase 2 integration point:** add a nullable `costingUnitBasisSnapshot` to the transaction item and set it in the same `withTransaction` insertion path as `lineCostRupiah`. For current integer-only quantities the explicit value will be `PRODUCT_STOCK_UNIT`. Unknown HPP retains null cost and null basis. Existing historical line costs remain authoritative exact line totals; do not recompute them from rounded unit costs.

## 6. Discount policy

Current checkout already stores `lineDiscountRupiah` per transaction item and allocates the transaction-level discount exactly through `InventoryCostingCalculator.allocateProportionally`. New transactions therefore have reliable per-line discount attribution.

Legacy items can have null line allocations. For analytics only, the domain layer will support a deterministic largest-remainder allocation using immutable transaction-item IDs as tie-breakers, requiring the sum to reconcile exactly to the transaction discount. Mixed present/missing line allocation within one transaction is invalid rather than silently accepted. No checkout total or historical receipt value will be modified.

## 7. Transaction eligibility and return behavior

- `SalesTransactionEntity` has no void/cancel/draft status column. The only inserted checkout records represent completed sales; QRIS checkouts require cashier confirmation before insertion.
- Returns are represented by `sales_returns` and `sales_return_items` linked to the original sale/line.
- Sales reversal is recorded by return event; HPP reversal is recorded only for restocked returns. Unknown historical HPP is not reconstructed.
- The existing P&L query aggregates sales, discount, returns, exact line HPP, operating expenses, stock loss and unknown-cost quantities.
- Phase 2 must not change checkout eligibility, returns policy or existing totals. Phase 4 will own period-level analytics reconciliation.

## 8. Operating expense semantics

Current `OperatingExpenseEntity` stores an auto-generated ID, free-form category string, required non-null description, positive Long Rupiah amount, `incurredAtEpochMillis`, and `isVoided`. DAO indexing exists for expense date and category. There are no creation/update timestamps, and edits are not currently supported; voiding preserves the record.

Phase 2 will make description storage nullable, add nullable creation/update timestamps (null for legacy rows whose actual timestamps are unknowable), and preserve category strings losslessly for forward compatibility. Newly recorded rows will receive real created/updated timestamps from the repository clock. UI optional-description and edit/delete workflows remain Phase 3 scope; Phase 2 does not add new expense UI.

Inventory purchases remain an inventory asset/cost flow and must not be duplicated as operating expenses. The initial supported expense category set is Sewa, Listrik & Air, Gaji, Transportasi, Pemasaran, Pemeliharaan and Lainnya; unknown stored categories must remain readable.

## 9. Period and date policy

Existing `SalesPeriodCalculator` uses device-local calendar boundaries, daily/weekly/monthly periods, Monday-first weekly boundaries, and half-open time windows. Use that convention and reuse the existing `ProfitLossPeriod`/period infrastructure where compatible. DAO range filters already use `>= startInclusive AND < endExclusive`. Expense date is stored as epoch milliseconds and selected through the current Finance screen's local period convention.

## 10. Existing integration and dependency plan

- Keep the feature within the existing `app` Gradle module and current package namespace.
- Add a focused pure-Kotlin `domain/profit` package; no new Gradle module, remote dependency, chart library, Hilt, or other DI framework.
- Phase 1 calculators will accept immutable financial facts, not Room entities or Compose objects.
- Phase 2 changes remain in existing Room entities, migrations, repository checkout/expense paths and backup compatibility.
- Continue using the existing manual `AppContainer` for eventual Phase 4/5 integration.
- The existing Finance route is the natural future host for the Profit Intelligence screen; do not create a duplicate finance navigation stack.
- Existing Dashboard, Sales Growth, Predictive Intelligence and QRIS Static paths remain out of scope for Phases 0–2 except regression validation.

## 11. Test and CI matrix

| Area | Tests / commands |
|---|---|
| Pure domain | `./gradlew --no-daemon testDebugUnitTest --console=plain` |
| KSP/schema/build | `./gradlew --no-daemon compileDebugKotlin compileDebugAndroidTestKotlin --console=plain` |
| Static quality | `./gradlew --no-daemon lintDebug --console=plain` |
| App build | `./gradlew --no-daemon assembleDebug :app:bundleRelease --console=plain` |
| Room migration/checkout | `./gradlew --no-daemon connectedDebugAndroidTest --stacktrace --console=plain` |
| CI | `.github/workflows/android-ci.yml` and `.github/workflows/room-migration-tests.yml` |

Existing CI runs on JDK 17 and includes strict dependency verification, JVM unit tests, Android-test Kotlin compilation, lint, debug/QA build, release bundle validation and API 36 Room instrumentation. Do not claim local commands were run in this connector-only workspace.

## 12. Risk register

| Risk | Impact | Mitigation |
|---|---|---|
| Missing checked-in Room v5 schema | Cannot create an authentic v5 migration fixture through the current historical-schema helper | Generate schema output through KSP; use a verified v5 baseline fixture or a direct SQLite v5 fixture; never hand-author schema hashes |
| Rounded `unitCostRupiah` mistaken for exact COGS | Financial drift | Always calculate from exact `lineCostRupiah`; retain rounded unit cost as display-only |
| Separate unit-cost column duplicates inventory value | Cost divergence | Keep `inventoryValueRupiah` authoritative; current unit cost is derived |
| No unit-conversion model | Incorrect pack/unit HPP | Explicit `PRODUCT_STOCK_UNIT` basis; block unsupported conversions |
| Null historic HPP | False profit | Keep unknown and expose measured coverage |
| Legacy missing line discounts | Wrong item profitability | Deterministic analytics-side allocation that reconciles exactly |
| Expense legacy timestamps unavailable | False audit history | Keep legacy created/updated timestamps null; never invent historical timestamps |
| Backup payload older than new fields | Restore failures or lost metadata | Bump backup schema; read versions 2–6 with new fields optional; write version 7 |
| Existing P&L and QRIS regression | Merchant data/checkout breakage | No existing totals/schema fields are rewritten; migration and checkout rollback tests |

## 13. Phase dependency graph

```text
Phase 0 discovery (this report)
        |
        v
Phase 1 pure Kotlin domain models/calculators/tests
        |
        v
Phase 2 Room migration + checkout HPP basis + expense timestamps
        |
        v
Phase 3 product HPP / expense CRUD UI
        |
        v
Phase 4 Room-backed analytics + repository/use cases
        |
        v
Phase 5 Profit Intelligence UI
        |
        v
Phase 6 integration with Sales Growth / Predictive Intelligence
        |
        v
Phase 7 final regression, documentation and release evidence
```

## 14. Phase 0 acceptance checkpoint

| Criterion | Status | Evidence |
|---|---|---|
| Current source baseline established | PASS | `main` at `398d800f8b862a82b086ba935f22179a17977019`; dedicated branch created from that exact SHA |
| Local uncommitted working-tree state | NOT VERIFIED | No local repository clone/worktree was mounted in this execution environment; source and branch operations were performed against the GitHub repository. No local files were modified.
| Actual product/checkout/transaction architecture mapped | PASS | Source paths in sections 3–5 |
| Costing unit semantics resolved | PASS | Integer `Long` stock/sale quantity; no conversion model found |
| HPP source/snapshot semantics resolved | PASS | Exact `inventoryValueRupiah` and `lineCostRupiah`; unit cost display only |
| Discount allocation resolved | PASS | Existing line-level snapshot; stable ID fallback policy defined |
| Returns and expense semantics resolved | PASS | Existing linked return ledger and void-only expense ledger |
| Actual database version/migrations inspected | PASS | Room v5 and migrations 1→2→3→4→5 |
| Schema-export gap identified | PASS | Runtime v5 but committed schemas only 1–4; README stale |
| No source/schema/config changed in Phase 0 | PASS | This commit adds only this report |

**PHASE 0 STATUS: GREEN FOR REMOTE REPOSITORY DISCOVERY; LOCAL WORKTREE STATUS NOT VERIFIED.**  
The source baseline, data flow and architecture discovery are complete and recorded in GitHub. A local unstaged worktree could not be inspected because no local clone was available in this execution environment. No local files were modified. Phase 1 is authorized under the owner's instruction to complete Phases 0–2 in this task.
