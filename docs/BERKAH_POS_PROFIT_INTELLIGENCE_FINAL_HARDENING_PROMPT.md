# BERKAH POS — Profit Intelligence Final Hardening & Reconciliation

## Controlled Post-Phase-7 Agent Execution Prompt

**Repository:** `berkah-pos/btp`  
**Target branch:** `main`  
**Work type:** Minimal, additive corrective integration only  
**Primary objective:** Complete the missing Inventory Loss integration in Profit Intelligence, reconcile its financial outputs with the existing Finance/P&L source of truth, correct stale final documentation, and prove that all previously completed functionality remains intact.

> **Risk posture:** Preserve first, change only what is necessary, prove every change. This prompt does not authorize a rewrite, broad refactor, schema redesign, release, or merge to `main`. Absolute failure-proof software cannot be promised; the controls below are intended to minimize regression risk, make changes reviewable, and ensure a safe stop/rollback path.

---

# PART I — EXECUTION AUTHORITY AND NON-NEGOTIABLE GUARDRAILS

## 1. Mission

The BERKAH POS Profit Intelligence implementation (Phases 0–7) is already integrated into `main`. Do not repeat or replace completed phases.

Perform a narrowly scoped final hardening task:

1. Verify whether Profit Intelligence currently omits recorded inventory losses from its estimated operating profit.
2. If the omission is confirmed, integrate the existing inventory-loss ledger into Profit Intelligence using the existing Room data and Finance/P&L definitions.
3. Keep gross profit, HPP, operating expenses, and inventory loss as distinct financial concepts.
4. Ensure unknown inventory-loss values cannot be silently treated as zero or hidden in a definitive operating-profit result.
5. Reconcile selected-period summaries, daily trends, comparable-period insights, and the existing Finance/P&L calculation.
6. Add precise tests and update only the documentation affected by the correction.
7. Preserve every completed Phase 0–7 capability and all existing merchant data.

Do not assume the audit observation is automatically correct. Reinspect current `main` and reproduce the issue before coding. If the current source has already been fixed, do not duplicate the implementation; verify the fix, add only missing tests/documentation if justified, and report the evidence.

## 2. Repository baseline and branch safety

Repository: `https://github.com/berkah-pos/btp`

Before doing anything:

- Read the current `main` HEAD SHA from GitHub.
- Confirm that the repository is `berkah-pos/btp` and the default branch is `main`.
- Inspect repository `AGENTS.md`, README, coding standards, CI policy, and the current Profit Intelligence reports.
- Record the exact starting SHA in the report.
- Inspect branch state and working-tree status.
- Check existing open pull requests and branches to avoid collisions.

The previously audited main HEAD was `f7b5cd9ebe81379ad026834b611adbf8b94cb4c1`, but this is historical evidence only. **Always resolve the actual current main HEAD at execution time.** Do not reset, overwrite, or force-push that commit.

Create one dedicated branch from the current `main`, using a clear name such as:

`fix/profit-intelligence-inventory-loss-reconciliation`

### Branch and workspace safety

- Never commit directly to `main`.
- Never force-push.
- Never rewrite, squash, rebase, delete, or reset existing project history.
- Never discard, stash, clean, or overwrite pre-existing user changes. If the workspace is not clean or its ownership is unclear, stop and report the blocker.
- Do not reuse or modify another active feature branch.
- Do not merge the PR. The owner will review and authorize integration separately.
- Do not deploy, sign, distribute, or publish an APK/AAB.

## 3. Strict change boundary

### Allowed changes, only when required by the verified defect

- Profit Intelligence domain models and calculations.
- Profit Intelligence repository interface/implementation.
- Existing Room DAO query/projection for reading the current `inventory_adjustments` ledger.
- Profit Intelligence ViewModel and Compose UI.
- Existing manual AppContainer wiring, only if an additional dependency is genuinely required.
- Focused unit, repository, Room instrumentation, ViewModel, and Compose tests.
- Profit Intelligence architecture/implementation documentation and a new final-hardening report.

### Protected components — do not change

Unless a concrete, independently demonstrated blocker makes a change unavoidable, do not modify:

- Checkout calculation or checkout transaction flow.
- `InventoryCostingCalculator` behavior.
- Product HPP editing/revaluation behavior.
- Historical `transaction_items.lineCostRupiah` values or `costingUnitBasisSnapshot` behavior.
- Sales Growth Intelligence calculation or UI.
- Predictive Intelligence calculation or UI.
- QRIS Static behavior or confirmation flow.
- Operating-expense CRUD semantics, soft-void behavior, categories, or audit timestamps.
- Existing sales-return creation, stock-restock, or return-cost reversal behavior.
- Existing POS reports and receipts, except for read-only comparison tests.
- Android Manifest permissions.
- Gradle/plugin/dependency versions or dependency-verification files.
- GitHub Actions workflows, runner configuration, repository security policy, permissions, secrets, branch protection, or artifact-cleanup behavior.
- Room database schema version, Room entities, migration chain, or backup payload version.
- Website repository or SaaS infrastructure.

### Explicitly prohibited

- No SaaS, backend, cloud, synchronization, remote AI, Firebase, analytics, telemetry, account system, or network dependency.
- No Hilt, Dagger, Koin, or new DI framework.
- No new Gradle module or chart dependency.
- No broad refactoring, mass formatting, unrelated cleanup, or opportunistic feature work.
- No destructive migration, data rewrite, data backfill, or invented historical values.
- No fake, skipped, or fabricated test results.

**Schema-change rule:** `inventory_adjustments` already exists in the current application data model. The expected implementation is read-only integration with that existing table. If the agent concludes a Room schema or migration change is necessary, stop before making it and submit a technical explanation with evidence. Do not make that change under this prompt.

---

# PART II — VERIFIED DOMAIN CONTEXT TO RECONFIRM

## 4. Existing financial architecture

The application already has an inventory-costing ledger and an existing Finance/P&L aggregation. The Profit Intelligence correction must reuse these sources rather than inventing a second ledger.

Known repository findings from the prior audit, all subject to re-verification against current `main`:

- `InventoryAdjustmentEntity` is stored in `inventory_adjustments`.
- Its fields include `id`, nullable `productId`, `productNameSnapshot`, `adjustmentType`, `quantity`, nullable `inventoryValueChangeRupiah`, nullable `financialLossRupiah`, nullable `note`, and `createdAtEpochMillis`.
- The documented adjustment types include `OPENING`, `COST_BASELINE`, `COST_REVALUATION`, and `LOSS`.
- The existing Finance/P&L DAO aggregation already includes `financialLossRupiah` for `adjustmentType = 'LOSS'` in the selected timestamp range, plus the quantity of LOSS rows whose financial amount is unknown.
- The existing Finance UI displays “Kerugian persediaan” separately from “Biaya operasional”.
- Profit Intelligence currently reads sales, sale lines, returns, return items, and operating expenses. A prior audit observed that it does not yet read `inventory_adjustments`.
- Current Room schema was documented as version 6 and backup payload as version 7. Confirm the actual current versions before relying on these values.

Relevant files to inspect in the actual repository:

- `app/src/main/java/id/berkahtigaputeri/basicpos/data/local/entity/PosEntities.kt`
- `app/src/main/java/id/berkahtigaputeri/basicpos/data/local/dao/PosDao.kt`
- `app/src/main/java/id/berkahtigaputeri/basicpos/domain/profit/model/ProfitIntelligenceModels.kt`
- `app/src/main/java/id/berkahtigaputeri/basicpos/domain/profit/calculator/ProfitCalculator.kt`
- `app/src/main/java/id/berkahtigaputeri/basicpos/domain/profit/calculator/ProfitGrowthComparisonCalculator.kt`
- `app/src/main/java/id/berkahtigaputeri/basicpos/data/repository/ProfitIntelligenceRepositoryImpl.kt`
- `app/src/main/java/id/berkahtigaputeri/basicpos/domain/repository/ProfitIntelligenceRepository.kt`
- `app/src/main/java/id/berkahtigaputeri/basicpos/domain/profit/usecase/ProfitIntelligenceUseCases.kt`
- `app/src/main/java/id/berkahtigaputeri/basicpos/ui/profit/ProfitIntelligenceViewModel.kt`
- `app/src/main/java/id/berkahtigaputeri/basicpos/ui/profit/ProfitIntelligenceScreen.kt`
- `app/src/main/java/id/berkahtigaputeri/basicpos/ui/finance/FinanceScreen.kt`
- `app/src/main/java/id/berkahtigaputeri/basicpos/data/local/BerkahPosDatabase.kt`
- `app/src/main/java/id/berkahtigaputeri/basicpos/BerkahPosApplication.kt`
- Existing Phase 0–7 reports under `docs/reports/`.

Do not trust these file names or details blindly; locate the actual definitions and verify them.

## 5. Financial definitions — preserve and extend correctly

### Existing sales and HPP definitions

**Sales Growth canonical omzet** remains:

`transaction subtotal - transaction discount`

It is before tax and before returns. Do not change it.

**Profit Intelligence net sales** remains period sales after discounts, less returns recorded during the selected period, before tax.

**COGS / HPP** remains based on immutable exact historical line costs and recorded return-cost reversals. Do not reconstruct COGS from rounded unit-cost display values. Do not use current product HPP to backfill historical sale lines.

**Gross profit** remains:

`net sales - COGS`

**Gross margin** remains:

`gross profit / net sales × 100`

Gross profit and gross margin depend on sales/return HPP completeness. They do **not** depend on inventory-loss completeness.

### Operating expenses

Operating expenses remain the existing non-voided expense ledger only. Preserve current expense category totals and soft-void rules.

Do not add inventory losses into the operating-expense category total. Display and calculate them as a separate operating deduction to avoid obscuring their source and to reconcile with Finance.

### Inventory loss — new integration requirement

For the selected period:

- Include only rows with `adjustmentType = 'LOSS'`.
- Use the adjustment's `createdAtEpochMillis` as its accounting event timestamp, with inclusive start and exclusive end bounds.
- Sum only known `financialLossRupiah` values.
- Treat `financialLossRupiah = 0` as a known zero amount.
- Treat `financialLossRupiah = null` as unknown, never zero.
- Track the quantity associated with unknown loss values.
- Do not infer a missing loss amount from `inventoryValueChangeRupiah`, current stock quantity, current HPP, average cost, or any other source.
- Do not include `OPENING`, `COST_BASELINE`, `COST_REVALUATION`, or any other adjustment type in loss totals.
- Do not double-count inventory purchases, sale COGS, operating expenses, stock revaluation, or returns.
- Do not delete, mutate, or rewrite inventory adjustment rows.

**Required estimated operating profit formula:**

`gross profit - recorded operating expenses - known inventory losses`

A definitive estimated operating profit is available only when:

1. All HPP required for gross profit is known, including applicable return-cost history; and
2. Every selected-period `LOSS` row has a known `financialLossRupiah` amount.

If either condition is incomplete, do not display a definitive estimated operating profit or operating margin.

An optional partial estimate may be displayed only if clearly identified as provisional and accompanied by the missing-cost/loss warning. Prefer returning `null` for the definitive field and separately exposing known/partial amounts rather than overloading one field.

### Independent completeness dimensions

Do not collapse HPP and inventory-loss completeness into one ambiguous percentage or warning.

Maintain separate concepts:

- HPP coverage: existing sales-value-based HPP coverage.
- Inventory-loss coverage: whether selected-period LOSS adjustments have complete known financial loss values.

Suggested inventory-loss states (adapt names to existing conventions):

- `NOT_APPLICABLE`: no LOSS rows exist in the selected period. The ledger contributes zero recorded loss for this period; do not claim that no physical loss occurred outside recorded data.
- `COMPLETE`: LOSS rows exist and every row has a known amount, including an explicitly recorded zero.
- `PARTIAL`: some LOSS rows have known values and some have unknown values.
- `NONE` or `UNKNOWN`: LOSS rows exist but none has a known amount.

Do not introduce redundant enums if a smaller immutable value object can express these states clearly.

If the selected period has no sales but has operating expenses and/or inventory losses, inspect current Finance/P&L semantics and define behavior deliberately. Do not silently treat a financial-activity period as “no data” merely because it has no sale rows. Preserve existing behavior unless the Finance/P&L comparison demonstrates a correctness issue; document the decision and test it.

---

# PART III — PHASED EXECUTION

Execute each phase in order. Each phase must produce evidence and stop at its gate if any required condition fails.

# PHASE A — READ-ONLY PRE-FLIGHT AUDIT

**Code changes: prohibited.**

### Agent role

Act as Principal Android Architect, Senior Kotlin Accountant/Domain Engineer, and QA Auditor.

### Tasks

1. Verify current branch, `main` HEAD, repository status, open PRs, and current CI workflows.
2. Read all Phase 0–7 implementation reports and current architecture/implementation documentation.
3. Inspect the exact current Finance/P&L query and calculation path for inventory loss.
4. Inspect inventory adjustment write paths to establish the meaning and sign of `financialLossRupiah` and the exact `LOSS` record lifecycle.
5. Inspect Profit Intelligence domain models, DAO queries, repository flow, trend builder, comparison calculator, ViewModel, and UI.
6. Reproduce whether inventory losses are omitted from Profit Intelligence's operating-profit calculation.
7. Determine whether `inventory_adjustments` writes trigger Profit Intelligence refresh. Check both DAO query observation and Room invalidation tracking.
8. Verify whether all currently passing tests are present and identify the exact regression suites affected by this correction.
9. Compare Finance and Profit Intelligence formula semantics line by line.

### Deliverables

Create an audit table containing:

- Current Finance/P&L formula and source fields.
- Current Profit Intelligence formula and source fields.
- Exact point of divergence, if any.
- Relevant file paths and methods.
- Current test coverage and missing cases.
- Proposed minimal file change list.
- Explicit list of files that must remain untouched.

### Gate A

Proceed only if the defect is reproduced or a specific missing acceptance test is demonstrated.

If the defect is not present, do not implement duplicate code. Report the evidence and proceed only with objectively missing tests or documentation corrections.

If Finance/P&L semantics are ambiguous, stop and report the ambiguity before changing financial calculations.

---

# PHASE B — DOMAIN-LEVEL INVENTORY LOSS MODEL AND CALCULATION

**Scope:** pure Kotlin domain logic and focused tests only.  
**No Room, Compose, checkout, or migration changes in this phase.**

### Tasks

1. Add immutable domain input/value models for a selected-period inventory-loss adjustment.
2. Preserve `Long` Rupiah arithmetic and checked addition/subtraction (`Math.addExact`, `Math.subtractExact`).
3. Preserve `null` versus explicit zero semantics.
4. Add an inventory-loss coverage calculator or an equally clear small domain policy.
5. Extend `ProfitCalculationInput` to accept inventory-loss facts without depending on Room entities or Android APIs.
6. Extend `ProfitSummary` with separate known inventory-loss amount, unknown-loss quantity/count as appropriate, and inventory-loss coverage status.
7. Calculate definitive estimated operating profit only when both HPP and inventory-loss inputs are complete.
8. Keep gross profit and gross margin available when HPP is complete even if an inventory-loss amount is unknown.
9. Ensure the known partial loss total is never misrepresented as the complete loss total.
10. Keep inventory loss separate from the expense category totals.
11. Extend `ProfitTrendPoint` and snapshot invariants only when their integration requires it.
12. Ensure comparison calculations mark estimated operating profit as incomplete when either period has unknown HPP or unknown inventory loss.

### Required domain tests

At minimum, cover:

- No LOSS adjustments: zero recorded loss and `NOT_APPLICABLE` completeness.
- One known positive loss.
- One explicit zero loss (known, not unknown).
- Multiple known LOSS rows.
- One unknown LOSS row with no known loss rows.
- Mixed known and unknown LOSS rows.
- Unknown LOSS amount must not become zero.
- `OPENING`, `COST_BASELINE`, and `COST_REVALUATION` are not supplied to the profit loss calculator as losses.
- Inventory loss is deducted exactly once.
- Inventory loss is not added to operating-expense category totals.
- Known HPP + unknown loss: gross profit remains available, estimated operating profit is unavailable/qualified.
- Unknown HPP + known loss: gross profit and estimated operating profit remain unavailable/qualified.
- Both HPP and loss complete: exact expected operating profit.
- Negative operating profit is represented correctly.
- Large Rupiah values and arithmetic overflow behavior.
- No sales with recorded expense/loss, aligned with the explicitly chosen Finance/P&L-compatible behavior.

### Gate B

- Domain tests pass.
- Existing ProfitCalculator and ProfitGrowthComparison tests remain green.
- No Android, Room, or Compose dependency is imported into the domain package.
- No existing HPP or sales calculation definition changes.

Stop and report Phase B before continuing.

---

# PHASE C — ROOM DAO AND REPOSITORY INTEGRATION

**Scope:** read-only access to the existing inventory adjustment ledger.  
**No entity/schema/migration modification is expected or authorized.**

### DAO requirements

1. Add a narrow projection for the fields actually required by Profit Intelligence. It should include at least the stable adjustment ID, adjustment timestamp, quantity, and nullable financial loss amount; include `productId` only if needed for explicit reporting.
2. Add a period-bounded query over `inventory_adjustments`:
   - `createdAtEpochMillis >= :startInclusive`
   - `createdAtEpochMillis < :endExclusive`
   - `adjustmentType = 'LOSS'`
3. Do not use `inventoryValueChangeRupiah` as a substitute for a missing `financialLossRupiah`.
4. Do not select baseline, opening, or revaluation rows.
5. Use deterministic ordering if projection order affects test/reconciliation output.
6. Keep query bounded; do not scan or load the full history for a selected-period summary.

### Repository requirements

1. Load the period inventory-loss stream with the existing sales, returns, and expenses streams.
2. Map projections into immutable domain inputs; keep all financial calculations in the domain layer.
3. Add `inventory_adjustments` to `RoomDatabase.invalidationTracker.createFlow(...)` for Profit Intelligence data refresh.
4. Ensure the selected-period Profit Intelligence Flow re-emits when a LOSS row is inserted/updated by the existing repository path.
5. Feed period loss rows into the domain calculation.
6. Feed each day's loss rows into the daily trend calculation using the adjustment event timestamp and the same local-calendar boundaries as the other trend series.
7. Ensure selected-period summary loss totals equal the sum of its daily trend loss totals.
8. Preserve return attribution by return event date and expense attribution by incurred date.
9. Avoid N+1 database reads.
10. Keep operating-expense summaries independent of inventory losses.

### Required Room/repository tests

- Query includes only `LOSS` adjustment rows.
- Query excludes `OPENING`, `COST_BASELINE`, and `COST_REVALUATION` rows.
- Query start boundary is inclusive.
- Query end boundary is exclusive.
- Unknown `financialLossRupiah` remains null.
- Explicit zero remains zero.
- Period summary and daily trend reconcile exactly.
- Updating/inserting a loss adjustment refreshes observed Profit Intelligence data.
- No duplicated loss rows or duplicate financial deductions.
- Summary matches the existing Finance/P&L inventory-loss query for identical period boundaries.
- Inventory loss does not contaminate expense category subtotals.

### Gate C

- Repository and Room tests pass.
- No Room entity, database version, migration, schema JSON, backup schema, or backup validator changes are introduced.
- No changes are made to checkout, inventory costing, HPP snapshots, returns, or Finance write paths.

If any schema change appears necessary, stop and request separate authorization.

Stop and report Phase C before continuing.

---

# PHASE D — PRESENTATION AND COMPARISON INTEGRATION

**Scope:** Profit Intelligence UI/ViewModel and focused presentation tests only.

### UI requirements

1. Add a distinct line/metric named **“Kerugian persediaan”**.
2. Keep **“Biaya operasional”** and its category breakdown separate.
3. Keep **“Laba kotor”** independent of inventory-loss completeness.
4. Keep **“Estimasi laba operasional”** definitive only when HPP and inventory-loss completeness are both sufficient.
5. When loss data is partial/unknown, explain that known recorded losses are incomplete and the final operating-profit estimate is withheld.
6. Explicitly display known loss subtotal and unknown loss quantity where useful.
7. When no LOSS row exists, explain that no inventory-loss adjustment is recorded for the selected period; do not make a broader claim about unrecorded physical shrinkage.
8. Keep existing HPP completeness warning as its own concept. Do not replace HPP status with a combined vague warning.
9. Keep existing data-source disclosure:

   `Berdasarkan transaksi yang tersimpan di perangkat.`

10. Preserve all current Indonesian UI labels, Material 3 visual conventions, loading/empty/error states, daily/weekly/monthly period selection, and small-screen behavior.
11. No hardcoded sample metrics.
12. No new external chart library.
13. Daily trend must show the loss deduction separately or make its inclusion explicit in the operating-profit series.
14. Comparable-period estimated operating-profit growth must be withheld when either period has incomplete HPP or inventory-loss data. Omzet and gross-profit comparisons must retain their independent completeness rules.
15. Do not insert inventory losses into product gross margin or product gross-profit ranking. Product loss attribution is a separate feature and is outside this patch unless the current data model supports an unambiguous, tested use case.

### Required presentation tests

- Complete HPP + complete inventory loss shows the correct estimated operating profit.
- Incomplete inventory loss does not show a definitive estimated operating profit or operating margin.
- Gross profit remains visible when HPP is complete even if inventory loss is incomplete.
- HPP warning remains independent from inventory-loss warning.
- Expense category summary excludes inventory loss.
- No-loss period renders correctly.
- Loss-only / no-sales period follows the explicitly selected Finance-compatible behavior.
- Selected period updates summary and trend.
- Room loss insertion/update refreshes the screen.
- Comparison hides definitive operating-profit growth when either period has unknown loss.
- Existing dashboard navigation and data-source statement remain intact.

### Gate D

- ViewModel and Compose tests pass.
- No financial calculations are implemented in Composables.
- Existing Profit Intelligence screen tests remain green.
- UI does not claim statutory net profit or complete tax/accounting results.

Stop and report Phase D before continuing.

---

# PHASE E — FINANCIAL RECONCILIATION AND REGRESSION PROOF

This phase is mandatory. It is the central correctness gate.

## 1. Finance/P&L parity

For identical time-zone rules and `[startInclusive, endExclusive)` period boundaries, reconcile Profit Intelligence with the existing Finance/P&L projection.

Compare at least:

- Gross sales and discounts / canonical omzet distinction.
- Sales returns and net sales.
- Gross HPP and return-cost reversal.
- Net COGS.
- Gross profit.
- Operating expense total.
- Inventory loss total.
- Unknown HPP quantity.
- Unknown inventory-loss quantity.
- Final operating result when all inputs are complete.

Do not change Finance/P&L formulas merely to force equality. If a difference exists, determine whether it is an intended definition difference (for example canonical Sales Growth omzet before returns versus Profit Intelligence net sales after period returns) or a defect. Document the result clearly.

### Exact financial reconciliation invariant

When the same financial event population and period semantics are used:

`Profit Intelligence estimated operating profit`

must reconcile to:

`existing Finance/P&L operating result`

subject only to a clearly documented naming/qualification distinction. The value must not omit or double-count inventory losses.

If the existing Finance/P&L includes a cost component not in Profit Intelligence, the agent must either integrate that component only when its accounting meaning is compatible and within this authorized scope, or report the remaining mismatch. Do not silently expand scope into a full accounting rewrite.

## 2. Regression suite

Run all applicable existing tests for:

- Checkout and transaction atomicity.
- Inventory purchase and costing.
- Product HPP create/edit/revaluation.
- Historical sale-line HPP snapshots.
- Returns, restock, and return-cost reversal.
- Operating-expense create/edit/void.
- Room migration chain and historical data preservation.
- Backup/restore compatibility.
- Sales Growth Intelligence.
- Predictive Intelligence.
- Profit Intelligence domain, repository, ViewModel, Compose, and navigation.
- QRIS Static checkout and cashier confirmation.

No pre-existing test may be deleted, weakened, skipped, or made conditional merely to obtain a green result.

## 3. Offline and security regression

Verify:

- No `INTERNET` permission was introduced.
- No backend, network, telemetry, Firebase, or remote AI dependency was added.
- No sensitive information or secrets are introduced.
- No dependency or permission changes were made.
- All calculations remain on-device.

## 4. Build and CI

Use the repository's actual current CI workflow and exact Gradle/toolchain configuration.

At minimum, execute the applicable current equivalents of:

```bash
./gradlew --no-daemon --dependency-verification=strict \
  testDebugUnitTest \
  compileDebugAndroidTestKotlin \
  lintDebug \
  assembleDebug \
  assembleQa \
  :app:bundleRelease \
  --console=plain
```

And the existing hosted-emulator instrumentation workflow, normally equivalent to:

```bash
./gradlew --no-daemon connectedDebugAndroidTest --stacktrace --console=plain
```

Do not assume these exact tasks are still correct; inspect current workflow definitions first and use their current commands.

Required evidence:

- Exact commit SHA tested.
- Workflow run URLs and final conclusions.
- JVM test count, failures, errors, skips.
- Instrumentation test count, failures, errors, skips.
- Lint count and remaining warnings/hints.
- Debug/QA/release bundle task result.
- Dependency verification result.
- 16 KB alignment result if included by current CI.
- Relevant migration and financial reconciliation test names/results.

A passing build on a previous commit is not proof for a changed current commit. The final source PR head must receive the required CI and instrumentation validation. If only documentation changes after source validation, record exact changed paths and prove no application source changed; preferably run final PR-head CI anyway when feasible.

## 5. Physical-device and performance honesty

Do not claim physical-device testing unless it was actually performed.

A hosted-emulator test is not a physical-device benchmark. A bounded volume sanity test is not a complete memory/CPU/recomposition profile.

Do not expand this patch into performance optimization without a measured regression.

### Gate E

The phase is GREEN only when:

- Finance/P&L reconciliation tests pass.
- All relevant existing regression suites pass.
- No previous coverage is weakened.
- Final PR-head CI and instrumentation evidence is available.
- No unresolved critical/high-severity defect remains.

Stop and report Phase E before documentation finalization.

---

# PHASE F — DOCUMENTATION, REVIEW, AND HANDOFF

## 1. Documentation updates

Create:

`docs/reports/PROFIT_INTELLIGENCE_FINAL_HARDENING_REPORT.md`

Update the existing architecture/implementation documentation only where required by the new inventory-loss behavior, preferably:

- `docs/ARSITEKTUR.md`
- `docs/IMPLEMENTASI_BASIC_POS.md`

Add a dated addendum to:

`docs/reports/PROFIT_INTELLIGENCE_PHASE_7_FINAL_QA_REPORT.md`

The addendum must correct any stale statement that PR #50 remains unmerged. Preserve historical sections; do not rewrite the past execution narrative. Clearly label the addendum as the current integration status.

The report must include:

1. Starting `main` SHA and final PR head SHA.
2. Pre-flight finding and whether the original omission was reproduced.
3. Exact financial definitions and inventory-loss treatment.
4. Data flow from existing Room `inventory_adjustments` to domain, repository, and UI.
5. Completeness semantics for HPP and inventory losses.
6. Reconciliation results against existing Finance/P&L.
7. Exact file list and why each changed file was necessary.
8. Exact tests/commands and actual results.
9. CI and instrumentation URLs.
10. Confirmation of unchanged Room version/migrations/backup schema, or a blocker if that invariant could not be preserved.
11. Confirmation that checkout, historical HPP, returns, expense CRUD, QRIS, Sales Growth, and Predictive Intelligence were not rewritten.
12. Offline/security verification.
13. Known limitations and untested environments.
14. Rollback instructions using a normal revert of the single merge commit/PR, not force-push or destructive data operations.
15. Final verdict: GREEN / BLOCKED / FAILED, with evidence.

## 2. Pull request

Open exactly one focused PR targeting `main`.

Suggested title:

`fix(profit): reconcile inventory loss in Profit Intelligence`

The PR description must state:

- This is a minimal post-Phase-7 corrective integration.
- Existing feature implementation is preserved.
- No Room migration/schema/backup version change is included.
- No checkout/HPP snapshot/QRIS/analytics rewrite is included.
- The exact reconciliation behavior.
- The evidence and test runs.
- Explicit known limitations.

Do not merge the PR. Do not mark the work as integrated into `main` until the owner approves and GitHub confirms the merge.

## 3. Final agent report format

**TASK:** Profit Intelligence Final Hardening & Reconciliation  
**STATUS:** GREEN / BLOCKED / FAILED  
**BASE MAIN SHA:**  
**FEATURE BRANCH:**  
**PULL REQUEST:**  
**FINAL TESTED SHA:**

### A. Pre-flight verdict

Was inventory-loss omission reproduced? State the exact code/query evidence.

### B. Financial correctness

Report HPP, gross profit, expenses, inventory loss, completeness, and operating-profit reconciliation separately.

### C. Architecture and scope

List files changed and confirm all protected components remained untouched.

### D. Data integrity

Confirm no existing data was mutated, no historical HPP was backfilled, and no schema/migration/backup change was made.

### E. Test evidence

List exact commands, test totals, CI URLs, and failures/skips/warnings.

### F. Regression evidence

State results for checkout, inventory, returns, expenses, Room migration, backup/restore, Sales Growth, Predictive Intelligence, QRIS Static, and Profit Intelligence.

### G. Remaining risks

Do not hide unresolved issues or untested scenarios.

### H. Merge readiness

State whether the PR is ready for owner review. Do not merge.

---

# PART IV — FINAL ACCEPTANCE CHECKLIST

The patch may be reported **GREEN** only when every applicable item below is proven.

## Financial correctness

- [ ] Inventory loss is sourced only from existing `LOSS` adjustments.
- [ ] `OPENING`, `COST_BASELINE`, and `COST_REVALUATION` are excluded.
- [ ] Only `financialLossRupiah` is used as the loss amount.
- [ ] `null` is unknown; explicit zero is known zero.
- [ ] Unknown loss is never inferred from current stock/HPP or inventory value change.
- [ ] Inventory losses are not added to expense categories.
- [ ] Inventory loss is deducted exactly once from estimated operating profit.
- [ ] Gross profit remains independent of inventory-loss completeness.
- [ ] Definitive estimated operating profit and operating margin are withheld when HPP or loss inputs are incomplete.
- [ ] Comparable operating-profit growth respects both completeness dimensions.
- [ ] Selected-period and daily trends reconcile.
- [ ] Finance/P&L parity is demonstrated for identical periods and event populations.

## Integration

- [ ] Room observation/invalidation refreshes Profit Intelligence after inventory-adjustment writes.
- [ ] Dashboard and Profit Intelligence navigation still work.
- [ ] Existing data-source disclosure remains visible.
- [ ] Indonesian UI explains known and unknown inventory loss.
- [ ] No hardcoded financial metrics exist.

## Preservation

- [ ] No checkout or inventory-costing behavior was changed.
- [ ] No historical HPP snapshot was changed or reconstructed.
- [ ] No sales return or return-cost behavior was changed.
- [ ] No operating-expense CRUD/audit behavior was changed.
- [ ] No QRIS Static behavior was changed.
- [ ] Sales Growth and Predictive Intelligence remain unchanged and pass regression tests.
- [ ] No Room migration, Room schema, entity, or backup-version change was introduced.
- [ ] No cloud/network/telemetry/dependency/permission change was introduced.
- [ ] No user data, historical commit, active artifact, or unrelated repository content was deleted.

## Quality and delivery

- [ ] Unit tests pass.
- [ ] Repository and Room tests pass.
- [ ] ViewModel and Compose tests pass.
- [ ] Existing POS regression suite passes.
- [ ] Final PR-head Android CI passes.
- [ ] Final PR-head instrumentation passes.
- [ ] Documentation reflects the actual merged state of Phases 0–7 and the new patch's actual PR state.
- [ ] One focused PR exists and targets `main`.
- [ ] No merge, deployment, signing, or publication has occurred without separate authorization.

**If any mandatory checkbox fails, the status is BLOCKED or FAILED — never GREEN.**

---

# PART V — ENGINEERING PRINCIPLE

Protect the working system before improving it.

Do not rewrite completed phases to make this patch aesthetically uniform. Do not add accounting complexity that the existing data model cannot support. Prefer the smallest correct, testable, reversible change that makes Profit Intelligence financially consistent with the established BERKAH POS Finance/P&L ledger.

**One repository. One local database. One authoritative inventory ledger. Immutable historical HPP. Distinct operating expenses and inventory losses. Reconciled profit results. No unnecessary infrastructure.**

**END OF FINAL HARDENING PROMPT**
