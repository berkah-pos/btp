# BERKAH POS — Profit Intelligence Phase 5 Report

**Phase:** 5 — Profit Intelligence User Interface  
**Project:** BERKAH POS Android  
**Repository:** `berkah-pos/btp`  
**PR:** [#45 — Profit Intelligence Phase 5 UI](https://github.com/berkah-pos/btp/pull/45)  
**Implementation branch:** `feat/profit-intelligence-phase-5-main`  
**Previously validated pre-correction commit:** `57470ee9cb634a94527377627bb0b675d7ec1e75`  
**Report date:** 4 December 2026  
**Status:** BLOCKED — Phase 5 refresh and Room v5/v6 schema files are present; current-head CI/instrumentation revalidation after the idempotent baseline-job fix is running. Not merged to `main`.

---

## 1. Scope and execution contract

This work executes **Phase 5 only**.

- Phase 1–4 were read and treated as implementation dependencies. No Phase 1–4 financial calculation, persistence rule, schema, or business workflow was redesigned.
- Phase 4 had been implemented on `feat/profit-intelligence-phase-4`, but PR #44 was closed without merging after the Phase 3 base branch was removed following the Phase 3 squash merge.
- Phase 4 prerequisite files remain carried forward in PR #45. To support live selected-period refresh, the repository contract/adapter and use-case bundle now expose a read-only Room invalidation Flow for the five persisted source tables used by Profit Intelligence. No financial formula, persistence schema, or transaction workflow was changed.
- Phase 5 changes include the UI, ViewModel refresh orchestration, Dashboard entry point, navigation route, repository refresh signal, and regression tests.
- No merge, signed release, Play Store publication, or deployment was performed.

## 2. Phase 5 implementation

### Screen and navigation

Added `ProfitIntelligenceScreen.kt` and `ProfitIntelligenceViewModel.kt` under:

- `app/src/main/java/id/berkahtigaputeri/basicpos/ui/profit/`

The screen is reachable from a new **Buka Profit Intelligence** action in the Dashboard's existing **Keuangan usaha** card. Navigation adds an internal `profit-intelligence` route. It does not add a sixth bottom-navigation item; the existing five destinations remain unchanged.

### Period selection and data flow

The screen supports daily, weekly, and monthly periods. The ViewModel calculates the selected current period from its local start through `now + 1 ms`, and re-observes when the selector changes, when Room invalidates a relevant source table, and at each local midnight. This keeps an open screen current after a sale, return, or expense is recorded and advances the day/week/month window without requiring the user to reselect the period. The separate `BuildComparableProfitPeriods` logic retains its elapsed cutoff for explicit period comparisons; it is not used to truncate the selected-period summary.

The displayed snapshot comes from the Room-backed Phase 4 repository. The screen does not calculate sales, HPP, gross profit, operating profit, margin, or category totals in Composables.

The screen includes the local data-source statement:

> Berdasarkan transaksi yang tersimpan di perangkat.

### Financial summary and completeness

The screen presents:

- Omzet / net sales after discount and before tax.
- Historical HPP (cost of goods sold).
- Gross profit, clearly qualified as provisional when historical HPP is incomplete.
- Operating expenses.
- Estimated operating profit.
- Gross and operating margins when their denominators and HPP completeness permit calculation.

HPP state is surfaced distinctly:

- **HPP lengkap** — a final HPP-backed profit result is available.
- **HPP sebagian** — some required historical HPP, including return-cost history, remains unknown.
- **HPP belum tersedia** — no known historical HPP coverage is available for the selected sale lines.
- **HPP belum perlu dihitung** — the period has no sales/return activity requiring HPP calculation.

Unknown historical HPP is not presented as zero. The screen does not use a product's current HPP to backfill historical sale-line cost. If HPP is partial or unavailable, final gross-profit/margin and estimated operating-profit figures remain unavailable; any displayed partial gross profit is explicitly qualified as provisional.

Returns-only and no-sales states are presented separately. Operating expense records remain visible even when there are no sales in the selected period.

### Trend and product profitability

- Added a local Compose Canvas bar chart for net sales and gross profit.
- Gross-profit bars are omitted for dates where the domain snapshot does not provide complete HPP-backed gross profit.
- Added an accessibility content description containing the daily values and dates represented by the chart.
- Product profitability uses the product ranking and completeness supplied by the Phase 4 domain calculator. Products with partial HPP are not presented as final-profit rankings.
- Historical sales lines without a stable product ID are surfaced as unattributed totals rather than silently dropped from the business summary.

### Operating expenses

The screen displays the selected-period expense total, category subtotals, and record counts. The **Kelola biaya operasional** action navigates to the existing Finance screen; expense CRUD was not reimplemented in Phase 5.

## 3. Files changed

The PR currently contains 19 files before this report is added.

**Phase 5 presentation and tests (6 files)**

- `app/src/main/java/id/berkahtigaputeri/basicpos/ui/profit/ProfitIntelligenceScreen.kt`
- `app/src/main/java/id/berkahtigaputeri/basicpos/ui/profit/ProfitIntelligenceViewModel.kt`
- `app/src/main/java/id/berkahtigaputeri/basicpos/ui/dashboard/DashboardScreen.kt`
- `app/src/main/java/id/berkahtigaputeri/basicpos/navigation/PosNavigation.kt`
- `app/src/androidTest/java/id/berkahtigaputeri/basicpos/ui/profit/ProfitIntelligenceScreenTest.kt`
- `app/src/androidTest/java/id/berkahtigaputeri/basicpos/ui/profit/ProfitIntelligenceViewModelTest.kt`

**Phase 4 prerequisites (13 files, carried forward unchanged)**

- `BerkahPosApplication.kt` and the Room DAO/repository integration.
- Profit domain models, calculators, use cases, and repository contract.
- The Phase 4 repository/domain tests.
- `docs/reports/PROFIT_INTELLIGENCE_PHASE_4_REPORT.md`.

No Gradle dependency, permission, Room entity, Room schema, database version, or migration file was changed by Phase 5.

## 4. Validation evidence

All final validation below is tied to code commit `57470ee9cb634a94527377627bb0b675d7ec1e75`.

### Android CI — PASS

[Android CI run #380](https://github.com/berkah-pos/btp/actions/runs/47290982911)

Executed the repository's strict quality-gate tasks:

```bash
./gradlew --no-daemon --dependency-verification=strict \
  testDebugUnitTest compileDebugAndroidTestKotlin lintDebug \
  assembleDebug assembleQa :app:bundleRelease --console=plain
```

Observed results:

- JVM unit tests: **154 passed, 0 failures, 0 errors, 0 skipped**.
- Android-test Kotlin compilation: passed.
- `lintDebug`: passed.
- `assembleDebug`: passed.
- `assembleQa`: passed.
- `:app:bundleRelease`: passed.
- Debug APK 16 KB page-size alignment audit: passed.
- Unsigned release AAB validation and 16 KB alignment check: passed.
- Release manifest and runtime dependency inventory: completed.
- Room v5 baseline schema export/validation: passed.

The workflow skipped release signing and upload of an unsigned candidate in this PR context. This report does not claim a signed or published release.

### POS / Room / UI instrumentation — PASS

[POS and Room Instrumentation run #261](https://github.com/berkah-pos/btp/actions/runs/47290982869)

Executed:

```bash
./gradlew --no-daemon connectedDebugAndroidTest --stacktrace --console=plain
```

Environment: GitHub-hosted Android API 36 emulator.

Observed results from the generated JUnit XML:

- Total instrumentation tests: **66**.
- Passed: **66**.
- Failed: **0**.
- Errors: **0**.
- Skipped: **0**.

Phase 5-specific instrumented coverage: **11/11 passed**.

**ProfitIntelligenceScreenTest — 9/9 passed**

- Loading and error states.
- No-sales empty state.
- Partial historical HPP never presented as final operating profit.
- HPP unavailable distinguished from partial coverage.
- Return-driven unknown HPP overrides an apparently complete sale-line coverage state.
- Period selector and Finance navigation callbacks.
- Narrow phone viewport composition.

**ProfitIntelligenceViewModelTest — 2/2 passed**

- Selected-period changes re-query using existing local-calendar boundaries.
- Repository failures become an explicit UI error state.

The same 66-test run also passed the five Phase 4 `ProfitIntelligenceRepositoryTest` cases and the existing checkout, Room migration, Finance expense, product HPP, Sales Growth, Predictive Intelligence, and QRIS Static regression coverage included in the workflow.

### Test artifacts

- [Room/POS instrumentation XML and reports — run #261](https://github.com/berkah-pos/btp/actions/runs/47290982869/artifacts/15818919838)
- [Authentic Play Store phone screenshots — run #261](https://github.com/berkah-pos/btp/actions/runs/47290982869/artifacts/15819044737)
- [Android CI reports, unit-test XML, lint and schema material — run #380](https://github.com/berkah-pos/btp/actions/runs/47290982911/artifacts/15820350349)

### Non-blocking warning

The instrumentation log reports that the existing `createComposeRule` API used by the new Compose tests is deprecated in favor of Compose UI Test v2. It did not fail compilation, lint, or instrumentation. Migration to the v2 test dispatcher is deferred because it can change coroutine scheduling semantics and is not required for the current Phase 5 acceptance gate.

## 4.1 Current-head refresh correction and revalidation

The audit identified a stale selected-period cutoff: the prior ViewModel created a single `now + 1 ms` query boundary only when the user changed the period selector. A later Room invalidation could re-emit the old bounded query but could not include a later transaction. The prior monthly summary could also inherit the comparison clamp when the previous month was shorter.

The correction now:
- Observes Room invalidations for `sales_transactions`, `transaction_items`, `sales_returns`, `sales_return_items`, and `operating_expenses`.
- Rebuilds the selected-period query immediately on those invalidations.
- Emits a fresh local-time boundary at midnight and rebuilds the daily/weekly/monthly range.
- Uses the selected period's full month/week/day-to-date range, independent of the comparison-only cutoff.

Three regression tests were added:
1. Inserts a Room-backed sale beyond the initial query cutoff and verifies that the same selected period displays the sale without recreating the ViewModel.
2. Advances the injected local clock over midnight and verifies that the daily period moves to the new business date.
3. Verifies that a March 31 monthly summary extends through the current time rather than stopping at the prior-month comparison clamp.

The initial current-head check above was superseded by the subsequent Room schema artifact/commit reconciliation described in section 4.2. Its run IDs are retained as historical evidence only.

## 4.2 Room schema baseline commit-job reconciliation

The two screenshots supplied during the final review showed the schema artifact extraction and KSP/schema contract checks succeeding, followed by this job failure:

`Refusing unexpected paths in Room schema commit:`

The complete Android CI #402 job log establishes the exact cause:
- The v5 ZIP SHA-256 and KSP manifest matched.
- Room v5 and v6 JSON passed version, identity-hash, 11-entity, and migration-6 column checks.
- The workflow copied the generated v5/v6 JSON and README into the checkout. Those three files were already byte-identical to the verified artifact/current README on the branch.
- `git diff --cached --name-only` was therefore empty.
- The script compared that legitimate empty list to the three-path allowlist before checking whether there was anything to commit. It rejected a valid no-op.

**Fix committed:** `dfdb950a673dc13b27acdd042ec82b78ef6128fc`.

The baseline job now:
1. Continues to require artifact provenance, SHA-256, exact KSP manifest, Room version/hash/entity/column validation before staging.
2. Treats an empty staged index as a successful idempotent no-op: the committed schemas already match the freshly verified artifacts.
3. Applies the exact three-file allowlist only when a staged change exists. Unexpected staged paths still fail closed.
4. Creates a new schema commit and dispatches post-commit workflows only when schema files actually changed.

The v5/v6 schema files are present in the current PR tree:
- `5.json`: Room database version 5; identity hash `8588b238c67cbf373da89df6ebf5721d`.
- `6.json`: Room database version 6; identity hash `02f68a4418fcb2277ea0db9800353d04`.
- Both contain the same 11 expected Room entities. The v6 operating-expense description and audit timestamps are nullable as required.

**Current-head revalidation after the no-op fix:**
- [CI Admission #227](https://github.com/berkah-pos/btp/actions/runs/47324415603) — SUCCESS.
- [Android CI #403](https://github.com/berkah-pos/btp/actions/runs/47324415615) — RUNNING at report update.
- [POS / Room instrumentation #279](https://github.com/berkah-pos/btp/actions/runs/47324415599) — RUNNING at report update.

Diagnostic evidence from the preceding head:
- Android CI #402: the unit tests/lint/debug build quality job passed; only the baseline job's incorrect empty-index rejection failed.
- POS / Room instrumentation #278: **69/69 passed**, but this was the preceding head, not the current acceptance head.

The current-head #403 and #279 runs are the acceptance gates. Do not treat earlier-head successes as substitutes for those results.

## 5. Constraints and regression boundaries

Verified by the PR file diff and successful gates:

- No backend, SaaS service, remote model, Firebase, analytics, or telemetry introduced.
- No Internet permission or network data source introduced.
- No new chart or UI dependency; trend chart uses Compose Canvas.
- No Room entity, schema, database-version, migration, or backup-format change.
- No change to checkout calculations, subtotal, discount, tax, receipt snapshots, or QRIS Static flow.
- No change to Sales Growth or Predictive Intelligence calculation engines.
- No extra bottom-navigation destination.
- Existing Finance expense management remains the single CRUD workflow for operating expenses.

## 6. GitHub integration status

- PR: [#45 — Profit Intelligence Phase 5 UI](https://github.com/berkah-pos/btp/pull/45)
- Target: `main`
- Branch: `feat/profit-intelligence-phase-5-main`
- Latest branch head: `dfdb950a673dc13b27acdd042ec82b78ef6128fc`
- CI Admission #227: **SUCCESS**
- Android CI #403: **RUNNING at report update**
- POS/Room instrumentation #279: **RUNNING at report update**
- Prior Android CI #402: quality job **SUCCESS**; schema no-op allowlist check **FAILED**, fixed by the latest head.
- Prior POS/Room instrumentation #278: **69/69 SUCCESS** on the previous head.
- `main`: **unchanged by this work**
- PR #45: **open, not merged**
- Release signing/publication/deployment: **not performed**

Phase 5 refresh logic is validated on earlier heads, and authentic Room v5/v6 schema exports are present and verified in the PR tree. Final acceptance is still blocked until Android CI #403 and POS/Room instrumentation #279 both pass on the same current head. Phases 0–5 must not be declared complete before that condition is met and the remaining integration criteria are independently reviewed.

---

**Final phase status: BLOCKED — current-head CI/instrumentation revalidation running.**


## Addendum — status integrasi GitHub per 4 Desember 2026

Pernyataan “BLOCKED / Not merged to main” di bagian awal laporan adalah snapshot sebelum PR #45 ditutup. Status GitHub saat ini: PR [#45](https://github.com/berkah-pos/btp/pull/45) **merged** ke `main` pada 4 Desember 2026; merge commit `ebb52b3c61b7c9473bcb255cd3758cc138eedce3`. PR ini membawa integrasi Phase 4 yang sebelumnya berada pada PR #44 sekaligus UI Phase 5. Laporan historis di atas tidak diubah untuk mempertahankan konteks eksekusi; addendum ini adalah status integrasi yang berlaku.