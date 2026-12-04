package id.berkahtigaputeri.basicpos.domain.profit.model

import java.math.BigDecimal

/** The current POS supports whole stock units only; no conversion/fractional model exists. */
const val PRODUCT_STOCK_UNIT_BASIS = "PRODUCT_STOCK_UNIT"

data class ProfitSaleLineInput(
    val transactionItemId: Long,
    val productId: Long?,
    val productNameSnapshot: String,
    val quantity: Long,
    val lineTotalRupiah: Long,
    val lineDiscountRupiah: Long? = null,
    /** Exact historical extended cost; null is unknown, zero is known zero. */
    val lineCostRupiah: Long? = null,
    /**
     * Existing rounded informational cost per stock unit at checkout.
     * It is never multiplied back to reconstruct the authoritative line COGS.
     */
    val unitCostRupiah: Long? = null,
    val returnedSalesRupiah: Long = 0L,
    /** Cost reversal only for a return that restored stock. */
    val returnedCostRupiah: Long = 0L,
    /** Explicit checkout-time basis. Legacy exact line totals can have no marker. */
    val costingUnitBasisSnapshot: String? = null
) {
    init {
        require(transactionItemId > 0L)
        require(productId == null || productId > 0L)
        require(productNameSnapshot.isNotBlank())
        require(quantity > 0L)
        require(lineTotalRupiah >= 0L)
        require(lineDiscountRupiah == null || lineDiscountRupiah >= 0L)
        require(lineCostRupiah == null || lineCostRupiah >= 0L)
        require(unitCostRupiah == null || unitCostRupiah >= 0L)
        require(returnedSalesRupiah >= 0L)
        require(returnedCostRupiah >= 0L)
        require(lineCostRupiah != null || returnedCostRupiah == 0L)
        require(lineCostRupiah == null || returnedCostRupiah <= lineCostRupiah)
        require(costingUnitBasisSnapshot == null || lineCostRupiah != null)
        require(costingUnitBasisSnapshot == null ||
            costingUnitBasisSnapshot == PRODUCT_STOCK_UNIT_BASIS)
    }
}

data class ProfitSaleInput(
    val transactionId: Long,
    val subtotalRupiah: Long,
    val discountRupiah: Long,
    val lines: List<ProfitSaleLineInput>
) {
    init {
        require(transactionId > 0L)
        require(subtotalRupiah >= 0L)
        require(discountRupiah in 0L..subtotalRupiah)
        require(lines.isNotEmpty())
        require(lines.map { it.transactionItemId }.toSet().size == lines.size)
    }
}

data class ProfitReturnInput(
    val returnItemId: Long,
    val sourceTransactionId: Long,
    val sourceTransactionItemId: Long,
    val productId: Long?,
    val productNameSnapshot: String,
    val quantity: Long,
    val salesReversalRupiah: Long,
    /** Null is unknown only for a restocked return; non-restocked returns reverse no COGS. */
    val costReversalRupiah: Long?,
    val restocked: Boolean,
    /** False when the original immutable sale-line HPP was not recorded. */
    val sourceHppKnown: Boolean = true
) {
    init {
        require(returnItemId > 0L)
        require(sourceTransactionId > 0L)
        require(sourceTransactionItemId > 0L)
        require(productId == null || productId > 0L)
        require(productNameSnapshot.isNotBlank())
        require(quantity > 0L)
        require(salesReversalRupiah >= 0L)
        require(costReversalRupiah == null || costReversalRupiah >= 0L)
        require(restocked || costReversalRupiah == null || costReversalRupiah == 0L)
    }
}

data class ProfitOperatingExpenseInput(
    val category: String,
    val amountRupiah: Long,
    val description: String? = null
)

/**
 * Period-bounded facts from persisted inventory-adjustment rows of type LOSS only.
 *
 * [inventoryLossRupiah] sums non-null financialLossRupiah values. The known-record count
 * includes explicit zero values, so an empty period remains distinguishable from a recorded
 * zero-value loss. [unknownInventoryLossQuantity] sums quantities only where the financial
 * loss amount is null; it must never be inferred from inventory valuation or HPP.
 *
 * A null [ProfitCalculationInput.inventoryLossFacts] means these facts were not supplied,
 * not that the period is known to have zero inventory loss.
 */
data class InventoryLossFacts(
    val inventoryLossRupiah: Long,
    val knownInventoryLossRecordCount: Long,
    val unknownInventoryLossQuantity: Long
) {
    init {
        require(inventoryLossRupiah >= 0L)
        require(knownInventoryLossRecordCount >= 0L)
        require(unknownInventoryLossQuantity >= 0L)
    }

    /** Completeness is derived from the unknown quantity; no parallel mutable flag is stored. */
    val isComplete: Boolean
        get() = unknownInventoryLossQuantity == 0L
}

data class ProfitCalculationInput(
    /** Only completed, eligible sales selected by the data layer belong here. */
    val sales: List<ProfitSaleInput>,
    val operatingExpenses: List<ProfitOperatingExpenseInput>,
    /** Returns are selected by the date the return was recorded, not the original sale date. */
    val returns: List<ProfitReturnInput> = emptyList(),
    /** Null means period inventory-loss facts have not been supplied; it is not known zero. */
    val inventoryLossFacts: InventoryLossFacts? = null
) {
    init {
        require(sales.map { it.transactionId }.toSet().size == sales.size) {
            "Snapshot transaksi duplikat tidak boleh dihitung lebih dari satu kali."
        }
        require(returns.map { it.returnItemId }.toSet().size == returns.size) {
            "Snapshot item retur duplikat tidak boleh dihitung lebih dari satu kali."
        }
    }
}

data class ProfitPeriod(
    val startInclusiveEpochMillis: Long,
    val endExclusiveEpochMillis: Long
) {
    init {
        require(startInclusiveEpochMillis >= 0L)
        require(endExclusiveEpochMillis > startInclusiveEpochMillis)
    }
}

/** Line facts after discount allocation and selected-period return attribution are resolved. */
data class ProfitPeriodComparison(
    val current: ProfitPeriod,
    val previous: ProfitPeriod
)

data class ProfitIntelligenceComparisonSnapshot(
    val current: ProfitIntelligenceSnapshot,
    val previous: ProfitIntelligenceSnapshot
)

data class ResolvedProfitLine(
    val transactionId: Long,
    val transactionItemId: Long,
    val productId: Long?,
    val productNameSnapshot: String,
    val quantity: Long,
    val netSalesRupiah: Long,
    val knownCogsRupiah: Long?
)

enum class HppCoverageStatus {
    COMPLETE,
    PARTIAL,
    NONE,
    NOT_APPLICABLE
}

data class HppCoverage(
    val status: HppCoverageStatus,
    val coveragePercent: BigDecimal?,
    val eligibleNetSalesRupiah: Long,
    val knownHppNetSalesRupiah: Long,
    val knownLineCount: Int,
    val unknownLineCount: Int
)

enum class ProfitCalculationStatus {
    COMPLETE,
    PARTIAL,
    NO_SALES,
    RETURNS_ONLY
}

data class ProfitSummary(
    val status: ProfitCalculationStatus,
    val netSalesRupiah: Long,
    /** Net known COGS after selected-period restocked-return reversals. */
    val knownCogsRupiah: Long,
    /** Null whenever any selected-period sale line or restocked return has unknown HPP. */
    val costOfGoodsSoldRupiah: Long?,
    val partialGrossProfitRupiah: Long?,
    /** Definitive gross profit only when all required historical HPP is known. */
    val grossProfitRupiah: Long?,
    val grossMarginPercent: BigDecimal?,
    val operatingExpenseRupiah: Long,
    /**
     * Management estimate; null unless historical HPP/return HPP and inventory-loss amounts
     * are complete. In a no-sales period it may reflect zero gross profit less recorded
     * operating expenses and known inventory losses; margins remain undefined.
     */
    val estimatedOperatingProfitRupiah: Long?,
    val operatingMarginPercent: BigDecimal?,
    val hppCoverage: HppCoverage,
    val resolvedLines: List<ResolvedProfitLine>,
    val salesReturnRupiah: Long = 0L,
    /** Canonical Sales Growth turnover: committed checkout subtotal less discount, before returns. */
    val salesGrowthOmzetRupiah: Long = Math.addExact(netSalesRupiah, salesReturnRupiah),
    val returnCostReversalRupiah: Long = 0L,
    /** Quantity from restocked return rows whose historical cost reversal is unknown. */
    val unknownReturnCostQuantity: Long = 0L,
    /** Includes non-restocked returns whose source sale line had no historical HPP. */
    val unknownReturnSourceHppQuantity: Long = 0L,
    /** Period inventory-loss facts, null only when the data layer has not supplied them. */
    val inventoryLossFacts: InventoryLossFacts? = null
)

enum class ProductProfitabilityStatus {
    COMPLETE,
    PARTIAL
}

data class ProductProfitability(
    val rank: Int,
    val productId: Long,
    val productName: String,
    val netSalesRupiah: Long,
    val knownCogsRupiah: Long,
    val partialGrossProfitRupiah: Long,
    val grossProfitRupiah: Long?,
    val grossMarginPercent: BigDecimal?,
    val status: ProductProfitabilityStatus,
    val salesReturnRupiah: Long = 0L,
    val returnCostReversalRupiah: Long = 0L
)

enum class ProfitMetricComparisonStatus {
    COMPARABLE,
    ZERO_BASELINE_UNCHANGED,
    ZERO_BASELINE_WITH_ACTIVITY,
    NON_POSITIVE_BASELINE,
    CURRENT_INCOMPLETE,
    PREVIOUS_INCOMPLETE,
    BOTH_INCOMPLETE,
    CURRENT_NOT_APPLICABLE,
    PREVIOUS_NOT_APPLICABLE,
    BOTH_NOT_APPLICABLE
}

/**
 * Identifies why a period's profit metric is unavailable.
 *
 * HPP and inventory-loss completeness are independent inputs: gross profit depends on HPP,
 * while estimated operating profit depends on both.
 */
enum class ProfitMetricIncompleteReason {
    HPP_DATA_INCOMPLETE,
    INVENTORY_LOSS_DATA_INCOMPLETE,
    HPP_AND_INVENTORY_LOSS_DATA_INCOMPLETE,
    METRIC_UNAVAILABLE
}

/** A comparison value is null when the underlying period is incomplete or not applicable. */
data class ProfitMetricComparison(
    val currentAmountRupiah: Long?,
    val previousAmountRupiah: Long?,
    val differenceRupiah: Long?,
    val growthPercent: BigDecimal?,
    val status: ProfitMetricComparisonStatus,
    /** Reason the current-period metric is unavailable; null when available/not applicable. */
    val currentIncompleteReason: ProfitMetricIncompleteReason? = null,
    /** Reason the previous-period metric is unavailable; null when available/not applicable. */
    val previousIncompleteReason: ProfitMetricIncompleteReason? = null
)

data class ProfitGrowthComparison(
    val currentPeriod: ProfitPeriod,
    val previousPeriod: ProfitPeriod,
    val omzet: ProfitMetricComparison,
    val grossProfit: ProfitMetricComparison,
    val estimatedOperatingProfit: ProfitMetricComparison
)

/** Product facts are derived only from the selected-period profitability results. */
data class ProductProfitabilityInsights(
    val highestGrossProfit: ProductProfitability? = null,
    val lowestGrossMargin: ProductProfitability? = null,
    val incompleteHppProducts: List<ProductProfitability> = emptyList(),
    val negativeGrossProfitProducts: List<ProductProfitability> = emptyList()
)

data class ExpenseValidationResult(val errors: List<String>) {
    val isValid: Boolean get() = errors.isEmpty()
}

data class ProfitExpenseCategorySummary(
    val category: String,
    val amountRupiah: Long,
    val expenseCount: Int
)

data class ProfitExpenseSummary(
    val totalRupiah: Long,
    val expenseCount: Int,
    val categories: List<ProfitExpenseCategorySummary>
) {
    init {
        require(totalRupiah >= 0L)
        require(expenseCount >= 0)
        require(categories.fold(0L) { total, row -> Math.addExact(total, row.amountRupiah) } == totalRupiah)
        require(categories.sumOf { it.expenseCount } == expenseCount)
    }
}

data class ProfitTrendPoint(
    val localDate: String,
    val startInclusiveEpochMillis: Long,
    val endExclusiveEpochMillis: Long,
    val transactionCount: Int,
    val netSalesRupiah: Long,
    val knownCogsRupiah: Long,
    val costOfGoodsSoldRupiah: Long?,
    val partialGrossProfitRupiah: Long?,
    val grossProfitRupiah: Long?,
    val operatingExpenseRupiah: Long,
    val estimatedOperatingProfitRupiah: Long?,
    val hppCoverage: HppCoverage,
    val status: ProfitCalculationStatus
)

data class ProfitIntelligenceSnapshot(
    val period: ProfitPeriod,
    val summary: ProfitSummary,
    val products: List<ProductProfitability>,
    val expenses: ProfitExpenseSummary,
    val trend: List<ProfitTrendPoint>,
    /** Historical lines without a stable product ID remain visible in reconciliation totals. */
    val unattributedNetSalesRupiah: Long,
    val unattributedKnownCogsRupiah: Long
) {
    init {
        val productSales = products.fold(0L) { total, row -> Math.addExact(total, row.netSalesRupiah) }
        val productCogs = products.fold(0L) { total, row -> Math.addExact(total, row.knownCogsRupiah) }
        require(Math.addExact(productSales, unattributedNetSalesRupiah) == summary.netSalesRupiah)
        require(Math.addExact(productCogs, unattributedKnownCogsRupiah) == summary.knownCogsRupiah)
        require(trend.fold(0L) { total, row -> Math.addExact(total, row.netSalesRupiah) } == summary.netSalesRupiah)
        require(trend.fold(0L) { total, row -> Math.addExact(total, row.knownCogsRupiah) } == summary.knownCogsRupiah)
        require(trend.fold(0L) { total, row -> Math.addExact(total, row.operatingExpenseRupiah) } == summary.operatingExpenseRupiah)
        require(expenses.totalRupiah == summary.operatingExpenseRupiah)
    }
}
