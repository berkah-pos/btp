# BERKAH POS — Profit Intelligence Phase 7 Final QA Report

**Phase:** 7 — Final QA, Performance, Security, Integration & Documentation  
**Repository:** `berkah-pos/btp`  
**Base branch / commit:** `main` / `5eebc2fb8aa84bb6c4590403539e0c2a1b2f9324`  
**Implementation branch:** `qa/profit-intelligence-phase-7-final-gate`  
**Pull request:** [#50 — Profit Intelligence Phase 7](https://github.com/berkah-pos/btp/pull/50)  
**Report date:** 4 December 2026 (Asia/Jakarta)  
**Report state:** **QUALITY GATES PASSED — PR OPEN / NOT MERGED**

> Final test/build evidence is from the final validated PR head `37e30bba30eac9978948f2b6a0a1e2d7216b75ac`. Both required workflows passed. PR #50 remains open and has not been merged into `main`; passing its CI does not mean the changes are already in the production branch.

## 1. Scope and phase isolation

This execution read the Phase 1–6 prompt and repository work as dependencies and baseline context. It did not re-run those implementation phases or rewrite their production functionality.

Phase 7 scope was limited to:
- Final QA gaps that could be closed without changing production accounting behavior.
- Integration/navigation verification.
- A bounded Room analytics volume sanity test.
- Accurate current architecture and implementation documentation.
- Reconciliation of historical Phase 4–6 report statuses against current GitHub state.

No production financial calculator, repository behavior, Room entity, migration, DAO query, Android manifest, application permission, dependency, workflow, branch protection, secret, release signing configuration, or website was changed.

## 2. GitHub integration reconciliation

The supplied reconciliation report was a historical snapshot and is stale about the current integration state. Current GitHub metadata was checked:

- PR [#45](https://github.com/berkah-pos/btp/pull/45) is merged to `main` on 4 December 2026, merge commit `ebb52b3c61b7c9473bcb255cd3758cc138eedce3`. It carries the Phase 4 prerequisites and Phase 5 UI.
- PR [#48](https://github.com/berkah-pos/btp/pull/48) is merged to `main` on 4 December 2026, merge commit `9b145a899535a29c956ae8aac97b7f9546bba160`. It carries Phase 6.
- PR #44 was closed without merge; Phase 4 work needed by the product was carried forward through PR #45.
- The Phase 7 PR #50 is open, not merged. Its base was `main` at `5eebc2fb8aa84bb6c4590403539e0c2a1b2f9324`.

Historical reports were preserved, and addenda were appended to Phase 4, Phase 5 and Phase 6 reports to distinguish their historical execution status from the current merged GitHub state.

## 3. Phase 7 changes recorded in PR #50

| File | Change |
|---|---|
| `app/src/androidTest/java/id/berkahtigaputeri/basicpos/ProfitIntelligenceNavigationTest.kt` | New real-activity UI instrumentation test for Dashboard action → Profit Intelligence route and local data-source disclosure. |
| `app/src/androidTest/java/id/berkahtigaputeri/basicpos/data/repository/ProfitIntelligenceRepositoryTest.kt` | Expanded the bounded analytics volume sanity case to 500 sales, 500 operating expenses and 25 products; records elapsed time and asserts a 5-second budget. |
| `docs/ARSITEKTUR.md` | Corrected current Room version to 6, migration chain to 1→2→3→4→5→6, JSON backup version to 7 and restore compatibility to v2–v7; documented the integrated Profit Intelligence architecture and its accounting semantics. |
| `docs/IMPLEMENTASI_BASIC_POS.md` | Labeled the old project tree as an original blueprint snapshot; documented current Profit Intelligence integration, HPP rules, returns, expense ledger and local-only constraints. |
| `docs/reports/PROFIT_INTELLIGENCE_PHASE_4_REPORT.md` | Added current integration status: Phase 4 code is carried through merged PR #45; standalone PR #44 closed without merge. |
| `docs/reports/PROFIT_INTELLIGENCE_PHASE_5_REPORT.md` | Added current integration status: PR #45 merged. |
| `docs/reports/PROFIT_INTELLIGENCE_PHASE_6_REPORT.md` | Added current integration status: PR #48 merged. |

### 3.1 Navigation integration test

The new test launches the actual `MainActivity` using the instrumentation test application, waits for the Dashboard CTA test tag, taps it, waits for `profit.screen`, then asserts the exact on-device source statement:

`Berdasarkan transaksi yang tersimpan di perangkat.`

This closes the previously identified gap between testing the Profit screen in isolation and testing the real Dashboard-to-NavHost path.

### 3.2 Bounded data-volume sanity test

The repository test inserts:
- 500 transaction headers and 500 corresponding line items,
- 500 operating-expense rows,
- 25 distinct active product references.

It verifies the expected totals, counts, and product aggregation, then measures the selected-period repository aggregation using `System.nanoTime()`. The current test sets a 5,000 ms sanity threshold and prints a `PROFIT_INTELLIGENCE_PERF` measurement. This is a bounded CI sanity check, not a substitute for a full CPU, memory, or Compose recomposition profiling session.

## 4. Existing Phase 1–6 protections inspected as Phase 7 regression baseline

Source and existing tests were inspected for the following invariants:

- Checkout writes inventory decrement, immutable historical HPP snapshot, transaction header and receipt items within a Room transaction.
- HPP `null` remains unknown; known zero is represented as `0L`. Current product cost changes do not rewrite historical transaction-line HPP.
- Profit Intelligence uses period-bounded Room reads for sales, returns and non-voided expenses. The return period uses the return event date rather than importing an earlier sale into the current period.
- Expense edits preserve identity/audit timestamps; void is logical (soft void); persistence after closing and reopening the Room database is covered by existing instrumentation.
- Profit calculations preserve the difference between Sales Growth omzet (subtotal less discount, before tax, before returns) and Profit Intelligence net sales (period sales less returns recorded in that period).
- Definitive gross profit and estimated operating profit are withheld when required historical HPP coverage is incomplete.
- Product ranking is based on existing historical line facts and does not infer a current cost for legacy sale lines.
- Room migration tests exercise actual historical SQLite fixtures through the registered migrations; old unknown costing values remain null.
- Production and demo runtimes register local Profit Intelligence dependencies separately through the existing manual AppContainer.

The Phase 7 changes did not alter those business rules.

## 5. Current data and architectural constraints

- Room database schema: version 6.
- Room migration chain: 1→2, 2→3, 3→4, 4→5, 5→6.
- JSON backup payload schema: version 7; supported input versions 2 through 7.
- HPP is stored as an immutable extended line-cost snapshot; rounded unit average is informational only.
- Stock quantity in the current POS model is whole-unit `Long`; fractional quantity/conversion is not implemented and was not introduced during Phase 7.
- The transaction schema does not have a draft/cancel/void sales-status column. The current POS commits checkout header and item rows atomically; a header without line rows is excluded by the Profit Intelligence DAO inner join. No unsupported status semantics were invented.
- Profit Intelligence remains local-first and does not introduce a backend, remote AI, cloud synchronization, account system, telemetry or analytics.

## 6. Final CI validation — PASS

Both required GitHub Actions workflows completed successfully on the same final PR head commit `37e30bba30eac9978948f2b6a0a1e2d7216b75ac`:

| Gate | Run | Result |
|---|---|---|
| Android CI | [#419](https://github.com/berkah-pos/btp/actions/runs/47350580359) | **SUCCESS** |
| POS and Room Instrumentation | [#291](https://github.com/berkah-pos/btp/actions/runs/47350580532) | **SUCCESS** |

### 6.1 JVM/unit test evidence

The Android CI artifact `berkah-pos-debug-419` contains 20 JUnit XML suites:

- **163 tests**
- 0 failures
- 0 errors
- 0 skipped

The strict Gradle dependency verification, debug/instrumented Kotlin compilation, debug lint task, debug APK assembly, QA APK assembly, and release AAB bundle task all completed successfully.

### 6.2 Instrumentation evidence

The POS/Room Instrumentation artifact `berkah-pos-room-migration-291` contains the connected API 36 emulator JUnit report:

- **73 tests**
- 0 failures
- 0 errors
- 0 skipped
- JUnit elapsed time: 123.221 seconds

The two new Phase 7 tests both passed:

| Test | Result | Recorded time |
|---|---|---:|
| `ProfitIntelligenceNavigationTest.dashboardActionOpensProfitIntelligenceRoute` | PASS | 2.028 s |
| `ProfitIntelligenceRepositoryTest.boundedRoomAnalyticsAggregateFiveHundredSalesAndFiveHundredExpensesWithinBudget` | PASS | 0.127 s |

The bounded analytics case inserted 500 sales and their 500 line items, 500 operating expenses, and 25 products. Its measured repository aggregation time was **39 ms** on the GitHub-hosted API 36 emulator, below the 5,000 ms sanity threshold. This is a CI-runner result against an in-memory Room test database, not a benchmark guarantee for every physical device or a full memory/CPU/recomposition profile.

### 6.3 Failure and correction history

The first instrumentation execution on PR head `457c5b6834a3426bf7cace9e35b1aeb9b94b6e62`, run [#289](https://github.com/berkah-pos/btp/actions/runs/47348397503), failed one test: the new Dashboard navigation test timed out after 15 seconds while waiting for a child inside a `LazyColumn` to appear in the semantics tree.

The cause was the test's query order, not a failed production navigation callback: it waited for the off-screen CTA before scrolling the lazy list. The test was corrected to call:

```kotlin
composeRule.onNodeWithTag("dashboard.list")
    .performScrollToNode(hasTestTag("dashboard.open-profit-intelligence"))
```

It then asserted the CTA, tapped it, and verified the actual Profit Intelligence route and the exact local data-source statement. Rerun [#291](https://github.com/berkah-pos/btp/actions/runs/47350580532) completed all 73 instrumentation tests with zero failures, errors, or skips.

### 6.4 Lint and build notes

- `lintDebug` completed successfully with **0 errors**, **9 warnings**, and **1 hint**.
- The nine warnings are the existing targetSdk 36 `OldTargetApi` notice, newer-version notices for Gradle/AGP, Compose BOM, CameraX and the Kotlin Compose plugin.
- The single hint is an existing `AutoboxingStateCreation` suggestion in `FinanceScreen.kt`.
- The new instrumentation test also emits a compile deprecation warning for the legacy `createAndroidComposeRule` API; it did not fail compilation or execution. It remains a maintenance item, not a test failure.
- No dependency/toolchain upgrade was attempted in this phase; the validated project toolchain remains JDK 17, Gradle 9.7.0, AGP 9.3.1 and Kotlin 2.4.21.

### 6.5 Release and 16 KB validation evidence

The Android CI job successfully built and validated an unsigned release AAB on the runner:

- Bundletool 1.18.3 integrity check and `bundletool validate`: successful.
- Bundle configuration contains `PAGE_ALIGNMENT_16K`.
- Native ELF LOAD alignment passed for the four native libraries in both `arm64-v8a` and `x86_64` (eight checks total).
- AAB SHA-256 recorded in the CI log: `61c91a646140612f6f9534318ae8a8bdd3f79ccd73eb909e952ff514796d3535`.
- Merged release manifest confirms application ID `id.co.berkahtigaputeri.btp`, minSdk 24, targetSdk 36, and no `android.permission.INTERNET`.
- Strict dependency verification: successful.

The AAB validation passed, but the workflow's **Upload unsigned release AAB candidate** step was skipped. The AAB is not included in the retained artifacts for this run. The separate signed-release job was also skipped. Therefore this is not a signed/distributable Play Console release and no Play Store upload is claimed.

### 6.6 Retained GitHub artifacts

- `berkah-pos-room-migration-291` — instrumentation JUnit XML, HTML report and emulator logcat. Artifact ID: `15848184157`.
- `berkah-pos-debug-419` — JVM test XML/HTML, lint reports, merged release manifest, release runtime dependency inventory and Room schema snapshots. Artifact ID: `15849713439`.
- `berkah-pos-phone-screenshots-291` — emulator screenshot capture output. Artifact ID: `15848219192`.
- `berkah-pos-play-store-assets-419` — listing graphics output. Artifact ID: `15849783286`.

## 7. Remaining evidence gaps / limitations

The required CI/build and instrumentation gates passed. The following scope limits remain explicit:

1. Airplane-mode runtime verification was not performed. The merged release manifest has no `INTERNET` permission and the dependency verification/release runtime inventory passed; static evidence is not a separate airplane-mode end-to-end test.
2. The 500-sales/500-expenses/25-products test is a bounded CI sanity check (39 ms on this API 36 hosted emulator), not a full physical-device CPU, memory, database growth or Compose recomposition profile.
3. Fractional product quantities and unit conversion are unsupported by the current whole-unit stock model.
4. The transaction schema has no sale cancellation/void status; the implementation only treats atomically committed sale rows as eligible completed checkouts.
5. The current Profit Intelligence estimated operating profit is based on complete gross profit less recorded operating expenses. Do not interpret it as statutory net profit or a complete tax calculation; only costs actually recorded in supported ledgers are reflected.
6. No separate physical-device matrix or Play Store pre-launch report was run as part of Phase 7.
7. The new Compose instrumentation test compiles with a deprecation warning for the legacy `createAndroidComposeRule` API. This did not affect the successful run and may be modernized separately.

## 8. Phase 7 verdict

**Verdict: PASS — required CI quality gates and Phase 7 instrumentation tests passed.**

Evidence is from the final PR head `37e30bba30eac9978948f2b6a0a1e2d7216b75ac`:

- Android CI #419: SUCCESS.
- POS/Room Instrumentation #291: SUCCESS.
- JVM tests: 163 passed, 0 failed, 0 errors, 0 skipped.
- Instrumentation tests: 73 passed, 0 failed, 0 errors, 0 skipped.
- Navigation end-to-end test: PASS.
- Bounded analytics test: PASS, 39 ms on the hosted API 36 emulator.
- Lint: 0 errors; 9 warnings and 1 hint retained and documented.
- Unsigned AAB bundle validation and 16 KB checks: PASS.

**GitHub integration status:** PR [#50](https://github.com/berkah-pos/btp/pull/50) is open and mergeable but **not merged**. The eight Phase 7 files are recorded on branch `qa/profit-intelligence-phase-7-final-gate`; `main` has not been changed by this Phase 7 work. No signed AAB, Play Store submission, production deployment or publication was performed.

Accordingly, Phase 7's implementation and required CI acceptance are complete on the PR branch. Integration into `main` remains pending PR merge and is not represented as completed in this report.


## Addendum — status integrasi GitHub terkini (5 Desember 2026)

Pernyataan pada laporan utama bahwa PR [#50](https://github.com/berkah-pos/btp/pull/50) masih open dan belum merged adalah snapshot saat laporan dibuat. Status GitHub terkini telah diverifikasi: PR #50 **closed dan merged** ke `main` pada 4 Desember 2026 pukul 14:53:07 UTC (21:53:07 WIB), dengan merge commit `f7b5cd9ebe81379ad026834b611adbf8b94cb4c1`. Karena itu dokumentasi Phase 7 yang tercatat pada PR tersebut sekarang sudah berada di `main`; tidak ada release signing, Play Store publication, atau deployment yang disimpulkan dari status merge ini. Laporan utama dipertahankan sebagai catatan historis; addendum ini memperbarui status integrasi saja.
