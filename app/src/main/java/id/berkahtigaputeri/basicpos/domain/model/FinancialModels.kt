package id.berkahtigaputeri.basicpos.domain.model

import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID

data class PurchaseLineInput(
    val productId: Long,
    val quantity: Long,
    val unitPurchaseCostRupiah: Long
)

data class PurchaseRequest(
    val lines: List<PurchaseLineInput>,
    val supplierName: String? = null,
    val additionalCostRupiah: Long = 0,
    val note: String? = null
)

data class PurchaseRecord(
    val id: Long,
    val purchaseNumber: String,
    val supplierName: String?,
    val purchasedAtEpochMillis: Long,
    val subtotalRupiah: Long,
    val additionalCostRupiah: Long,
    val totalCostRupiah: Long,
    val note: String?
)

data class OperatingExpense(
    val id: Long = 0,
    val category: String,
    val description: String? = null,
    val amountRupiah: Long,
    val incurredAtEpochMillis: Long,
    val isVoided: Boolean = false
)

data class StockLossRequest(
    val productId: Long,
    val quantity: Long,
    val note: String
)

data class SalesReturnLineInput(
    val sourceTransactionItemId: Long,
    val quantity: Long,
    val restock: Boolean
)

fun newSalesReturnNumber(): String {
    val timestamp = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.ROOT).format(Date())
    val suffix = UUID.randomUUID().toString().take(8).uppercase(Locale.ROOT)
    return "BTP-RET-$timestamp-$suffix"
}

data class SalesReturnRequest(
    val sourceTransactionId: Long,
    val lines: List<SalesReturnLineInput>,
    val note: String? = null,
    /** Stable across retries of this same operation; persisted in the existing unique returnNumber. */
    val returnNumber: String = newSalesReturnNumber()
)

data class ProfitLossPeriod(
    val startInclusiveEpochMillis: Long,
    val endExclusiveEpochMillis: Long,
    val label: String
) {
    init {
        require(startInclusiveEpochMillis >= 0)
        require(endExclusiveEpochMillis > startInclusiveEpochMillis)
        require(label.isNotBlank())
    }
}

data class ProfitLossSummary(
    val period: ProfitLossPeriod,
    val grossSalesRupiah: Long,
    val discountRupiah: Long,
    val salesReturnRupiah: Long,
    val netSalesRupiah: Long,
    val costOfGoodsSoldRupiah: Long,
    val grossProfitRupiah: Long,
    val operatingExpenseRupiah: Long,
    val inventoryLossRupiah: Long,
    val netProfitRupiah: Long,
    val transactionCount: Long,
    val unknownCostQuantity: Long,
    val unknownInventoryLossQuantity: Long
) {
    val isCostComplete: Boolean
        get() = unknownCostQuantity == 0L && unknownInventoryLossQuantity == 0L
}

data class ProfitLossExpenseRow(
    val id: Long,
    val category: String,
    val description: String,
    val amountRupiah: Long,
    val incurredAtEpochMillis: Long,
    val isVoided: Boolean
)
