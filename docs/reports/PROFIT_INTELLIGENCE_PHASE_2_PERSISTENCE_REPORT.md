# BERKAH POS Profit Intelligence — Phase 2 Persistence Report

**Date:** 4 December 2026 (Asia/Jakarta)  
**Repository:** `berkah-pos/btp`  
**Working branch:** `feat/profit-intelligence-phases-0-2`  
**Baseline:** `main` at `398d800f8b862a82b086ba935f22179a17977019`  
**Phase 0 report:** `docs/reports/PROFIT_INTELLIGENCE_PHASE_0_DISCOVERY.md`  
**Phase 1 report:** `docs/reports/PROFIT_INTELLIGENCE_PHASE_1_REPORT.md`

## 1. Scope

Phase 2 adds the persistence and historical-snapshot foundation on top of the existing inventory-costing implementation. It does not change sales price, transaction subtotal, discount, tax, total, QRIS confirmation, inventory-value calculation, Sales Growth KPI, or Predictive Intelligence behavior. No backend, network permission, cloud service, new dependency, or DI framework is introduced.

## 2. Persisted data changes

### Product current unit HPP

- `inventoryValueRupiah` remains the one authoritative exact persisted carrying value for current stock.
- `Product.currentUnitCostRupiah` is a nullable derived property using the existing exact carrying value and stock quantity. Existing `averageCostRupiah` remains a source-compatible display alias.
- No second persisted per-unit HPP column is introduced. Persisting a rounded per-unit value beside the exact stock carrying value would create two competing accounting values.
- A null inventory value remains unknown; an explicit zero inventory value remains known zero.

### Historical sale-line HPP basis

- Added nullable `transaction_items.costingUnitBasisSnapshot`.
- New checkout records the basis token `PRODUCT_STOCK_UNIT` in the same existing Room `withTransaction` that updates stock and inserts the transaction and item snapshots.
- The basis token is written only when exact `lineCostRupiah` is known. Unknown HPP produces both a null line cost and null basis. A known zero HPP produces zero line cost plus the basis token.
- Historical exact `lineCostRupiah` remains untouched; rounded `unitCostRupiah` is still informational and is never multiplied back to obtain COGS.
- The application currently supports integer `Long` stock/sale quantities with a single implicit product stock unit. No pack/base-unit conversion or fractional quantity feature is claimed or inferred.

### Operating expense

- `description` is nullable.
- Added nullable `createdAtEpochMillis` and `updatedAtEpochMillis`.
- New records receive real repository-clock timestamps. Voiding preserves the row and updates only its update timestamp.
- Migrated pre-v6 rows have NULL audit timestamps because historical creation/update times were not stored and cannot be reconstructed.
- Known categories use stable storage keys: `SEWA`, `LISTRIK_AIR`, `GAJI`, `TRANSPORTASI`, `PEMASARAN`, `PEMELIHARAAN`, `LAINNYA`. Known old labels are normalized on migration and backup restore; display labels remain Indonesian. Unknown non-empty future categories are kept losslessly.

## 3. Room migration

The database runtime is version 6. Migration 5→6:

1. Adds nullable `costingUnitBasisSnapshot` to `transaction_items`.
2. Rebuilds `operating_expenses` with nullable description and nullable created/updated timestamps.
3. Copies IDs, category, description, amount, expense date and void state exactly; audit timestamps are NULL for all legacy rows.
4. Recreates the existing expense date and category indexes.
5. Normalizes only recognized legacy category labels; unknown category strings are not rewritten.

The migration is registered for both production and isolated demo Room databases.

## 4. Backup/restore compatibility

The JSON backup payload schema is now version 7. The reader continues to accept payload versions 2, 3, 4, 5 and 6. New fields are optional while parsing older backups:

- Missing sale-line basis remains NULL.
- Missing optional expense description remains NULL.
- Missing creation/update audit timestamps remain NULL.
- Known category labels are normalized on restore; unknown categories remain unchanged.

Backup validation rejects an explicit unit-basis token when historical line HPP is unknown and validates expense audit timestamp ordering.

## 5. Tests added or extended

### JVM unit tests

- Existing new Phase 1 ProfitCalculator, discount-allocation, product ranking and expense-validation tests.
- Backup validator tests for optional descriptions, timestamp ordering, future category preservation, valid HPP basis and rejection of a basis without known HPP.

### Room/repository instrumentation tests

- Existing v1 and historical intermediate-v1 migration paths still run through v6.
- Existing v3→v4 fixture now runs 3→4→5→6 and checks historical unknown HPP/basis remain NULL.
- A v5-shape fixture is built from a real Room/KSP-generated v6 database by removing only v6 columns and restoring the v5 expense table shape. It then opens through migration 5→6 and checks preservation of inventory carrying value, exact line HPP and expense records, while legacy audit timestamps stay NULL.
- Checkout tests cover known, unknown and explicitly zero HPP; exact basis capture; unchanged sale totals; and historical HPP immutability after a later inventory purchase.
- Finance repository tests cover optional expense description, creation timestamp, update timestamp on void, and Indonesian category label display.

## 6. Historical schema-export gap

The inspected `main` source already declared Room runtime version 5, but its checked-in schema folder contained only schema JSON files 1–4, and `app/schemas/README.md` incorrectly identified v4 as current. A search of Git history for the v5 schema path returned no file history. This Phase 2 change does **not** fabricate a v5 identity hash or JSON.

The v5→v6 test therefore validates a real SQLite v5 shape reconstructed from a KSP-generated Room v6 database. The current v6 KSP JSON must be obtained from the actual branch CI artifact and committed unchanged. The absence of the historical v5 KSP JSON remains disclosed as a baseline repository gap.

## 7. Acceptance checkpoint

| Criterion | Status before branch CI | Evidence |
|---|---|---|
| Current HPP source remains exact carrying value | PASS | Existing inventory valuation source retained; current-unit cost is derived |
| Exact historical sale-line HPP remains authoritative | PASS | `lineCostRupiah` retained; basis token captured alongside it |
| Unknown HPP differs from explicit zero | PASS — implementation | Checkout and domain tests added |
| Checkout and stock mutation remain atomic | PASS — implementation | Basis set in existing `withTransaction` path; rollback tests retained |
| Room 5→6 migration added and registered for production/demo | PASS — implementation | `BerkahPosDatabase.kt`, `BerkahPosApplication.kt` |
| Historical expense data preserved, no invented audit dates | PASS — implementation | Migration copies existing data and sets new legacy timestamps NULL |
| Backup v2–v6 compatibility and v7 output | PASS — implementation | Serializer/parser and validator updated |
| Room KSP v6 schema export committed | BLOCKED | Awaiting actual GitHub Actions KSP artifact |
| Historical v5 schema JSON | BLOCKED / BASELINE GAP | Absent from inspected `main`; no fabricated JSON |
| JVM, lint, Android compile/build, Room migration and checkout CI | NOT RUN ON THIS BRANCH YET | Draft PR CI is the next validation gate |

**PHASE 2 STATUS: IMPLEMENTED — CI AND AUTHENTIC SCHEMA EXPORT PENDING.**

The three phases are not to be marked fully GREEN until the branch workflows pass, the KSP-generated v6 schema is checked in, and the final diff is reviewed. This report intentionally does not claim those future checks have already run.
