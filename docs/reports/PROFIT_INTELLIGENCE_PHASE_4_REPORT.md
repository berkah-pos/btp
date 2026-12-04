# BERKAH POS — Profit Intelligence Phase 4 Report

**Phase:** 4 — Profit Analytics & Repository Integration  
**Implementation branch:** `feat/profit-intelligence-phase-4`  
**Pull request:** [#44 — Phase 4 Profit Analytics & Repository Integration](https://github.com/berkah-pos/btp/pull/44)  
**Upstream dependency:** [PR #43 — Phase 3 Product Cost & Operating Expense Management](https://github.com/berkah-pos/btp/pull/43)  
**Validated application-source commit:** `0bc7839cc81f216e7c3f49b53b2fa68bb6339b0b` (the application source tree is unchanged by the later report-only commit)  
**Report date:** 4 December 2026  
**STATUS:** GREEN — Phase 4 implementation and all scoped CI/regression tests pass on the Phase 4 branch. Merge sequencing remains dependent on upstream PR #43.

## 1. Implementation summary

Phase 4 implementation is committed to the dedicated Phase 4 branch and included in PR #44. The implementation adds the data-to-domain analytics pipeline and use-case wiring required by the master prompt. Phase 1–3 implementation was inspected as a dependency but not rewritten. Phase 5 UI, website, SaaS/backend, cloud services, release, and deployment work were not started.

The existing POS finance/P&L methods and their DAO queries remain unchanged. Profit Intelligence has its own repository interface and implementation.

Completed capabilities:

- Period-bounded sales, return, and non-voided expense retrieval from Room.
- Net sales, historical COGS, gross profit, margin, operating expenses, and estimated operating profit calculation with explicit completeness status.
- Return/refund attribution on the date the return event was recorded.
- Product-level profitability and explicit unattributed totals for sale lines that do not have a product ID.
- Expense aggregation by Indonesian category.
- Daily time-series facts for later Phase 5 presentation.
- Daily, Monday-first ISO weekly, and monthly current-versus-previous period selection.
- Manual dependency injection for both production and isolated demo runtimes.
- Domain, DAO, repository, use-case, date-boundary, and 500-row sanity tests.

## 2. Architecture changes

### Domain

The existing Phase 1 calculation engine remains the financial source of truth. Phase 4 connects and extends it through:

- `ProfitCalculator` — selected-period sale lines, discount allocation, HPP, returns, expenses, margin, and explicit completeness.
- `ProductProfitabilityCalculator` — per-product aggregation and deterministic ranking, including period return adjustments.
- `BuildComparableProfitPeriods` — reuses `SalesPeriodCalculator` for equivalent daily/weekly/monthly windows.
- Use cases: `ObserveProfitIntelligence`, `GetProfitSummary`, `GetProductProfitability`, `GetExpenseSummary`, `GetProfitTrend`, and `GetComparableProfitIntelligence`.
- `ProfitIntelligenceRepository` — domain-facing repository contract.

### Data

- `PosDao` adds projections and three bounded Room Flow queries for sale lines, return events, and active expenses.
- `ProfitIntelligenceRepositoryImpl` maps the projections into immutable domain inputs and produces a reconciled analytics snapshot.
- Queries use the same half-open interval convention: `timestamp >= startInclusive AND timestamp < endExclusive`.
- No N+1 per-transaction reads and no full-history transaction scan are used for selected-period retrieval.

### Dependency integration

`BerkahPosApplication` / `AppContainer` registers `ProfitIntelligenceUseCases` in both the production `PosRuntime` and isolated demo `PosRuntime`. No Hilt, Dagger, Koin, or other DI framework was introduced.

## 3. Financial and data-integrity decisions

### Sales eligibility

The current `sales_transactions` schema has no cancelled, voided, or draft status field. The checkout repository persists transaction header and item rows atomically only after its validation path succeeds. The analytics DAO uses an `INNER JOIN` to item rows, so a header without committed sale lines is excluded. No unsupported status field or guessed status value was introduced.

### Net sales and HPP

- Net sales use transaction subtotal less transaction discount; tax is excluded.
- Existing per-line discounts are used where available; the existing Phase 1 deterministic allocation policy handles older rows without line allocation.
- COGS uses only immutable `transaction_items.lineCostRupiah` historical snapshots.
- Rounded `unitCostRupiah` is informational and is not multiplied back to reconstruct extended COGS.
- Current product HPP and inventory carrying value never backfill a historic sale line.
- Null HPP remains unknown; explicit zero remains a known zero.
- Money uses `Long` with checked arithmetic; percentages use `BigDecimal`.

### Return/refund attribution

Returns are included in the period in which the return was recorded, not the period of the original sale. A previous-period sale is not imported into the current period merely because it is returned now.

- All return items reverse their recorded sales amount.
- Only a restocked return reverses HPP, using the stored historical line-cost reversal.
- A restocked return without known reversal cost blocks a definitive profit result.
- The source line's HPP-known state is retained even for a non-restocked return; unknown original HPP cannot be hidden by a zero HPP reversal.
- Summary, product results, and daily trend use the same return event-time policy.

### Expense classification

Only non-voided `operating_expenses` within `incurredAtEpochMillis` bounds are included. Category subtotals reconcile to the selected-period expense total. Inventory purchases remain excluded from operating expenses because their cost is represented through inventory/COGS.

## 4. Period, comparison, and trend behavior

- Daily periods use local calendar boundaries.
- Weekly periods use the existing Monday-first ISO week convention.
- Monthly periods reuse the existing calendar-month convention.
- Current and previous windows use equivalent elapsed local-calendar cutoffs, including the existing previous-month-shorter-than-current-month handling.
- The daily time series advances using `Calendar.add(Calendar.DAY_OF_MONTH, 1)` in the selected local time zone rather than assuming every local day is exactly 24 hours.
- DAO date windows are start-inclusive and end-exclusive.

## 5. Files modified

All paths below are committed on `feat/profit-intelligence-phase-4` and visible in PR #44.

**Domain models/calculators/use cases**
- `app/src/main/java/id/berkahtigaputeri/basicpos/domain/profit/model/ProfitIntelligenceModels.kt`
- `app/src/main/java/id/berkahtigaputeri/basicpos/domain/profit/calculator/ProfitCalculator.kt`
- `app/src/main/java/id/berkahtigaputeri/basicpos/domain/profit/calculator/ProductProfitabilityCalculator.kt`
- `app/src/main/java/id/berkahtigaputeri/basicpos/domain/profit/usecase/BuildComparableProfitPeriods.kt`
- `app/src/main/java/id/berkahtigaputeri/basicpos/domain/profit/usecase/ProfitIntelligenceUseCases.kt`
- `app/src/main/java/id/berkahtigaputeri/basicpos/domain/repository/ProfitIntelligenceRepository.kt`

**Room and repository**
- `app/src/main/java/id/berkahtigaputeri/basicpos/data/local/dao/PosDao.kt`
- `app/src/main/java/id/berkahtigaputeri/basicpos/data/repository/ProfitIntelligenceRepositoryImpl.kt`
- `app/src/main/java/id/berkahtigaputeri/basicpos/BerkahPosApplication.kt`

**Tests**
- `app/src/test/java/id/berkahtigaputeri/basicpos/domain/profit/ProfitCalculatorPeriodReturnsTest.kt`
- `app/src/test/java/id/berkahtigaputeri/basicpos/domain/profit/ProfitPeriodComparisonTest.kt`
- `app/src/androidTest/java/id/berkahtigaputeri/basicpos/data/repository/ProfitIntelligenceRepositoryTest.kt`

**Report**
- `docs/reports/PROFIT_INTELLIGENCE_PHASE_4_REPORT.md`

No Phase 5 presentation files, Room entities, database migration files, Gradle dependencies, app permissions, or backend services were changed.

## 6. Tests executed and evidence

The implementation source was validated at `0bc7839cc81f216e7c3f49b53b2fa68bb6339b0b`. The later commit `ac9ffaa20dcdbfbf80dfead813e34a00e28dd7bc` changed only this report; Android CI #373 and Room/POS instrumentation #255 both completed successfully on that latest PR head. No application source changed between these validation commits.

### Android CI — PASS

[Android CI run #372](https://github.com/berkah-pos/btp/actions/runs/47279848942) completed successfully on the implementation source commit.

[Android CI run #373](https://github.com/berkah-pos/btp/actions/runs/47280989314) also completed successfully on the latest report/PR head `ac9ffaa`. Its strict dependency-verification gate, unit-test task, Android-test Kotlin compilation, lint, debug/QA builds, release bundle validation, and 16 KB audits all passed. The run introduced no application-source changes.

The strict quality gate executed:

```bash
./gradlew --no-daemon --dependency-verification=strict \
  testDebugUnitTest compileDebugAndroidTestKotlin lintDebug \
  assembleDebug assembleQa :app:bundleRelease --console=plain
```

Observed evidence:

- JVM unit tests: **154 passed, 0 failures, 0 errors, 0 skipped**.
- `ProfitCalculatorPeriodReturnsTest`: **5/5 passed**.
- `ProfitPeriodComparisonTest`: **1/1 passed**.
- `ProfitCalculatorTest`: **20/20 passed**.
- `ProductProfitabilityCalculatorTest`: **3/3 passed**.
- `DiscountAllocationPolicyTest`: **5/5 passed**.
- Android-test Kotlin compilation: passed.
- `lintDebug`: passed with warnings; no lint error blocked the build.
- Debug and QA variants: assembled successfully.
- Release bundle task and unsigned AAB validation: passed.
- Debug APK 16 KB alignment audit: passed.
- Unsigned release AAB 16 KB alignment validation: passed.
- Release manifest/runtime dependency inventory: completed.
- Play Store listing assets: rendered and uploaded.

The run did not sign or publish a release AAB. Phase 4 does not authorize a release.

**Artifacts**
- [Android CI debug reports, unit-test XML, lint, schemas, and release audit](https://github.com/berkah-pos/btp/actions/runs/47279848942/artifacts/15814433273)
- [Room v5 schema validation artifact](https://github.com/berkah-pos/btp/actions/runs/47279848942/artifacts/15815725593)
- [Play Store listing assets](https://github.com/berkah-pos/btp/actions/runs/47279848942/artifacts/15815376400)

### Room/POS instrumentation — PASS

[POS and Room Instrumentation Tests run #255](https://github.com/berkah-pos/btp/actions/runs/47280989297) completed successfully on the latest PR head `ac9ffaa`, using the API 36 GitHub-hosted Android emulator.

Command:

```bash
./gradlew --no-daemon connectedDebugAndroidTest --stacktrace --console=plain
```

Observed evidence from the job log:

- Total instrumentation tests: **55**.
- Passed: **55**.
- Failed: **0**.
- Skipped: **0**.
- `connectedDebugAndroidTest`: **BUILD SUCCESSFUL**.
- Phase 4 `ProfitIntelligenceRepositoryTest` is included in this passing 55-test suite; its five repository tests passed.
- All 11 authentic Play Store phone screenshots were collected and validated as 1080×1920 PNGs.

The preceding [run #254](https://github.com/berkah-pos/btp/actions/runs/47279848971) had reported 54/55, with one failure in the Phase 3 Finance Compose test `FinanceScreenExpenseManagementTest.expenseCanBeCreatedEditedAndSoftDeletedFromTheComposeFlow` because the `finance.expense.category` semantics node was not found. That failure did **not** reproduce in run #255. The application source commit was unchanged between the failed run and the passing rerun, so the report records it as a non-reproduced test failure rather than claiming a source-code fix.

**Latest Room/POS artifacts**
- [Room/POS emulator test report and XML — run #255](https://github.com/berkah-pos/btp/actions/runs/47280989297/artifacts/15814628953)
- [Authentic Play Store phone screenshots — run #255](https://github.com/berkah-pos/btp/actions/runs/47280989297/artifacts/15815193112)


## 7. Database and compatibility impact

- Room database remains at version 6.
- No entity or schema changed.
- No migration was added or needed.
- No backup/restore format changed.
- Existing merchant data, checkout atomicity, historical receipt snapshots, stock mutation, and historical HPP data were not rewritten.
- The Phase 4 repository tests passed against an in-memory Room database; the broader emulator suite also ran the existing Room migration coverage successfully.

## 8. Existing functionality regression

Verified green in the aggregate evidence:
- Existing POS checkout and receipt tests.
- QRIS Static checkout/manual confirmation tests.
- Historical HPP and product-cost management tests.
- Sales Growth aggregation and chart tests.
- Predictive Intelligence repository and UI tests.
- Finance operating-expense repository tests.
- Room schema migration tests.

The Finance Compose test that failed in run #254 passed in run #255 without an application-source change. The aggregate regression suite is currently green; the earlier result remains documented for traceability.

## 9. Outstanding risks and blockers

1. **No current CI blocker.** The earlier Finance Compose test failure in run #254 did not reproduce in the passing 55/55 rerun #255. No Phase 3 source/test edit was needed to obtain the passing run.
2. **PR #43 remains open and unmerged.** Phase 4 is stacked on the Phase 3 branch. The Phase 4 PR base is set to `feat/profit-intelligence-phase-3` so the final PR diff represents Phase 4 only. Merge order remains Phase 3 first, then Phase 4.
3. Phase 5 UI is intentionally not implemented. These use cases are ready for a subsequent presentation phase after the Phase 3 → Phase 4 merge sequence is completed and reviewed.

## 10. Acceptance criteria

| Criterion | Result | Evidence |
|---|---|---|
| Analytics use persisted Room data | PASS | Room repository tests 5/5 |
| Period-bounded DAO queries | PASS | Half-open boundary instrumentation test |
| Sales/return/expense filtering | PASS | DAO query test; voided expense excluded |
| Historical HPP remains immutable | PASS | HPP revaluation repository test |
| Unknown HPP never backfilled | PASS | Partial HPP repository test |
| Return/refund period attribution | PASS | Previous-day sale/current-day return test |
| Expense totals/category totals reconcile | PASS | Multiple-category repository test |
| Product and summary attribution reconcile | PASS | Repository snapshot invariant and test |
| Daily/weekly/monthly comparison periods | PASS | JVM period comparison test |
| 500 persisted sales without N+1 reads | PASS | Room projection sanity test |
| Use cases wired into production and demo DI | PASS | AppContainer integration; Android CI passed |
| No schema/migration impact | PASS | Room v6 unchanged; schema build passed |
| Unit tests and Android build quality gate | PASS | Android CI run #372 |
| Complete aggregate Room/POS regression suite | PASS | Latest run #255: 55/55 passed, 0 skipped, 0 failed; prior #254 failure did not reproduce |
| No Phase 5 or SaaS/backend scope creep | PASS | PR file diff |

## 11. Next phase readiness

**Phase 4 source implementation:** complete and committed.  
**Phase 4-specific JVM/Room tests:** PASS.  
**Aggregate integration gate:** PASS — latest Android CI #373 and Room/POS instrumentation #255 are green.  
**Phase 5 readiness:** Phase 4 branch validation is complete. PR #43 remains the upstream merge dependency; Phase 4 must be integrated after Phase 3. Phase 5 code has not been started.

No Phase 5 code has been started. No code was merged to `main`, no release was signed/published, and no deployment was performed.


## Addendum — status integrasi GitHub per 4 Desember 2026

Status pada laporan utama di atas menggambarkan keadaan saat Phase 4 selesai dan PR #44 belum dapat digabungkan sebagai PR mandiri. Setelahnya, perubahan Phase 4 yang diperlukan dibawa bersama Phase 5 melalui PR #45. PR #44 sendiri ditutup tanpa merge; ini tidak berarti implementasi Phase 4 hilang dari produk. PR #45 kemudian merged ke `main` pada 4 Desember 2026, merge commit `ebb52b3c61b7c9473bcb255cd3758cc138eedce3`. Dengan demikian kode Phase 4 yang dibawa oleh PR #45 dan UI Phase 5 tercatat pada `main`.