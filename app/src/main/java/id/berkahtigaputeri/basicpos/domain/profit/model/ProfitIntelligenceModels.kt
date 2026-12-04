package id.berkahtigaputeri.basicpos.domain.profit.model

import java.math.BigDecimal
import kotlinx.coroutines.flow.Flow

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

data class ProfitOperatingExpenseInput(
    val category: String,
    val amountRupiah: Long,
    val description: String? = null
)

data class ProfitCalculationInput(
    /** Only completed, eligible sales selected by the data layer belong here. */
    val sales: List<ProfitSaleInput>,
    val operatingExpenses: List<ProfitOperatingExpenseInput>
) {
    init {
        require(sales.map { it.transactionId }.toSet().size == sales.size) {
            "Snapshot transaksi duplikat tidak boleh dihitung lebih dari satu kali."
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
    NO_SALES
}

data class ProfitSummary(
    val status: ProfitCalculationStatus,
    val netSalesRupiah: Long,
    val knownCogsRupiah: Long,
    /** Null whenever any eligible sale line has unknown historical HPP. */
    val costOfGoodsSoldRupiah: Long?,
    val partialGrossProfitRupiah: Long?,
    /** Definitive gross profit only when HPP is complete. */
    val grossProfitRupiah: Long?,
    val grossMarginPercent: BigDecimal?,
    val operatingExpenseRupiah: Long,
    /** Management estimate; null unless sales exist and HPP is complete. */
    val estimatedOperatingProfitRupiah: Long?,
    val operatingMarginPercent: BigDecimal?,
    val hppCoverage: HppCoverage,
    val resolvedLines: List<ResolvedProfitLine>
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
    val status: ProductProfitabilityStatus
)

data class ExpenseValidationResult(val errors: List<String>) {
    val isValid: Boolean get() = errors.isEmpty()
}

interface ProfitIntelligenceRepository {
    fun observeCalculationInput(period: ProfitPeriod): Flow<ProfitCalculationInput>
}
