# BERKAH POS Profit Intelligence — Phase 1 Domain Report

**Date:** 4 December 2026  
**Branch:** `feat/profit-intelligence-phases-0-2`  
**Baseline:** `main` at `398d800f8b862a82b086ba935f22179a17977019`  
**Phase 0 report:** `docs/reports/PROFIT_INTELLIGENCE_PHASE_0_DISCOVERY.md`

## Scope implemented

Phase 1 adds a pure Kotlin domain package under `domain/profit`. It does not import Room entities, Android UI classes or Compose, and does not change checkout, database schema, persistence, manifest permissions or dependency declarations.

### Domain components

- Immutable sale, sale-line, expense, period, resolved-line, coverage, summary and product-profitability models.
- Sale-line model carries both exact `lineCostRupiah` and the existing rounded historical `unitCostRupiah` snapshot. The unit amount is informational only; COGS is never reconstructed by multiplying it by quantity.
- `DiscountAllocationPolicy`: exact proportional largest-remainder allocation using immutable transaction-item IDs for deterministic ties; persisted line discounts are authoritative and must reconcile to the transaction header.
- `HppCoverageCalculator`: complete, partial, none and not-applicable states; explicit zero cost is known, null cost is unknown; coverage is calculated from eligible net sales.
- `ProfitCalculator`: net sales after discounts and return reversals; exact historical line HPP only; partial known-cost output is qualified; definitive gross/operating profit and margin are withheld while any eligible line HPP is unknown.
- `ProductProfitabilityCalculator`: deterministic grouping and ranking; deleted-product references with null IDs do not become phantom products.
- `OperatingExpenseValidator`: positive Long Rupiah amounts, optional bounded description and forward-compatible unknown category preservation.
- `CalculateProfitSummary`: focused use-case wrapper around the domain calculator.
- `ProfitIntelligenceRepository`: domain-side Flow contract for later Room/repository integration.

## Numeric policy

Money remains Long whole Rupiah. Monetary addition/subtraction uses checked `Math.*Exact` arithmetic. Discount allocation uses BigInteger rational shares, largest remainders and stable ID tie-breaking. Margins/coverage use BigDecimal with HALF_UP rounding to two decimal places. No Float/Double is used for financial arithmetic.

No fractional quantity or unit conversion is claimed: the existing repository stores stock/sale quantities as integer Long and has no unit-conversion representation. Exact historical `lineCostRupiah` is the canonical line COGS input; rounded unit cost is not multiplied back.

## Tests added

- `ProfitCalculatorTest`
- `DiscountAllocationPolicyTest`
- `ProductProfitabilityCalculatorTest`
- `OperatingExpenseValidatorTest`

Scenarios cover complete, unknown, explicit-zero and partial HPP; no sales; expenses beyond gross profit; zero denominators; no-expense profit; BigDecimal HALF_UP margin rounding; exact line HPP taking precedence over rounded unit-cost snapshots; transaction-level and line-level discounts; mixed/unreconciled discount allocations; deterministic remainder allocation; returns; invalid negative/over-reversed values; arithmetic overflow; forward-compatible expense categories; and stable product ranking.

## Phase 1 status

**IMPLEMENTED — CI EXECUTION PENDING.** The phase must not be labelled GREEN until the branch's Android CI executes the new unit tests and they pass. Phase 2 must not begin until that quality gate is satisfied.
