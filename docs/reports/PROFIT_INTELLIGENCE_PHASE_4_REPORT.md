# BERKAH POS — Profit Intelligence Phase 4 Report

**Phase:** 4 — Profit Analytics & Repository Integration  
**Scope:** Room-backed data pipeline, domain calculation, use cases, period selection, and manual DI wiring  
**Implementation branch:** `feat/profit-intelligence-phase-4`  
**Required upstream:** `feat/profit-intelligence-phase-3` / PR #43  
**Status at this report revision:** Implementation committed; CI verification pending

## 1. Scope boundary

This change implements Phase 4 only. Phase 1–3 source was read as an implementation dependency and was not rewritten. Phase 5 (Profit Intelligence UI), Phase 6+, SaaS/backend work, cloud services, and release/deployment work are out of scope.

The existing Finance/P&L methods and queries on `PosRepository` / `PosDao` remain intact. Phase 4 adds a separate analytics repository contract and adapter to avoid changing established POS and finance behavior.

## 2. Data pipeline

Three bounded Room Flow queries are added:

- Sale lines: `sales_transactions` joined to `transaction_items`, filtered on the sale's `createdAtEpochMillis`.
- Returns: `sales_returns` joined to `sales_return_items`, filtered on the return event's `createdAtEpochMillis`.
- Expenses: `operating_expenses`, filtered on `incurredAtEpochMillis` and `isVoided = 0`.

All three use a common half-open range: `timestamp >= startInclusive AND timestamp < endExclusive`. The existing timestamp indexes and relation indexes are reused; no unbounded transaction scan, N+1 read, new entity, or new database index is introduced.

### Verified transaction eligibility semantics

The current `sales_transactions` schema has no draft, cancelled, or void-status column. Repository checkout validates stock, payment, totals, and QRIS cashier confirmation before writing the transaction, header, and lines in one Room transaction. Therefore, persisted transaction rows are treated as completed committed sales. Phase 4 does not invent a status filter that the schema does not support.

### Historical HPP and discounts

- COGS uses only `transaction_items.lineCostRupiah`, the exact immutable checkout-time line-cost snapshot.
- `unitCostRupiah` is informational only and is never multiplied back to reconstruct historical COGS.
- Null historical HPP stays unknown; current product HPP and inventory carrying value are never used to backfill a sale.
- Existing persisted line discounts are used when present. The Phase 1 discount-allocation policy resolves legacy line rows whose discount allocation is absent.
- Rupiah aggregation uses `Long` and checked arithmetic; percentage output uses `BigDecimal`.

### Return/refund period attribution

Return amounts are attributed to the date the merchant recorded the return, not the date of the original sale. A return of an older sale therefore does not import that original sale into the current period.

- Every return reverses the persisted sales amount.
- Only a restocked return reverses COGS, using the persisted historical line-cost reversal.
- A restocked return with unknown cost remains explicitly incomplete and blocks definitive profit output.
- A non-restocked return does not reverse COGS.

This event-time policy is applied consistently to selected-period summary, product attribution, and daily trend.

### Expense classification

Only active, non-voided operating expenses are selected. Stable stored categories are converted to Indonesian display labels and aggregated by category. Inventory purchases are not included because they remain inventory acquisition/COGS, not operating expenses.

## 3. Domain and use-case integration

The Phase 1 `ProfitCalculator`, `HppCoverageCalculator`, `DiscountAllocationPolicy`, and `ProductProfitabilityCalculator` remain the accounting engine. Phase 4 extends them to accept separately dated return adjustments while preserving existing call sites.

New repository contract and use cases:

- `ObserveProfitIntelligence`
- `GetProfitSummary`
- `GetProductProfitability`
- `GetExpenseSummary`
- `GetProfitTrend`
- `GetComparableProfitIntelligence`

`ProfitIntelligenceRepositoryImpl` maps Room projections into immutable domain facts. The summary, product results, expense categories, and daily trend are generated from the same selected-period dataset and checked for reconciliation. Historical rows without a stable product ID remain represented in explicit unattributed totals rather than silently disappearing from the overall summary.

The manual `AppContainer` now exposes the use-case bundle from both production and isolated demo `PosRuntime` instances. No Hilt/Dagger or other DI framework is added.

## 4. Calendar and comparison semantics

`BuildComparableProfitPeriods` delegates to the existing `SalesPeriodCalculator`:

- Daily windows use the local calendar day.
- Weekly windows follow Monday-first ISO week boundaries.
- Monthly windows use local month boundaries.
- Current and previous windows share the same elapsed local-calendar cutoff, including the existing previous-month-shorter-than-current-month handling.
- Day trend buckets advance with `Calendar.add(DAY_OF_MONTH, 1)` in the selected time zone, avoiding fixed-24-hour assumptions across daylight/time-zone changes.

All DAO ranges remain start-inclusive/end-exclusive.

## 5. Tests added

**JVM unit tests**
- Return revenue and HPP adjustments.
- Non-restocked versus restocked return behavior.
- Return-only period results.
- Unknown restocked-return HPP completeness.
- Daily, weekly, and monthly comparable cutoffs.

**Room/emulator instrumentation tests**
- DAO half-open boundaries for sales, return events, and expenses.
- Voided expense exclusion.
- Historical HPP immutability after current product HPP revaluation.
- Return event attribution to the return date even when the original sale is in the previous period.
- Summary/product/expense/trend reconciliation and use-case output consistency.
- Unknown historical HPP remains partial after current product HPP becomes known.
- Bounded analytics projection sanity with 500 persisted sales, without per-transaction reads.

## 6. Database and compatibility impact

No Room entity or schema changed. Consequently, Phase 4 adds no migration and does not require an exported schema update. Database version remains the existing version 6. Existing backup/restore and transaction insertion behavior are untouched.

## 7. CI and merge status

CI verification is pending in this initial report revision. This report will be updated with exact GitHub Actions run IDs and results after execution.

PR #43 (Phase 3) remains an upstream dependency and is not merged to `main`. Phase 4 is kept on its own branch and must be reviewed after Phase 3. No direct write to `main`, merge, deployment, or Phase 5 implementation is performed by this Phase 4 task.
