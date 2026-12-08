package id.berkahtigaputeri.basicpos.domain.model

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

enum class StockAdjustmentKind {
    MANUAL_ADJUSTMENT,
    OWNER_CORRECTION
}

/** Signed, whole-unit stock delta; negative values reduce current stock. */
data class StockAdjustmentRequest(
    val productId: Long,
    val quantityDelta: Long,
    val kind: StockAdjustmentKind,
    val note: String
) {
    init {
        require(productId > 0L)
        require(quantityDelta != 0L)
        require(note.isNotBlank())
    }
}

data class SalesReturnLineInput(
    val sourceTransactionItemId: Long,
    val quantity: Long,
    val restock: Boolean
)

data class SalesReturnRequest(
    val sourceTransactionId: Long,
    val lines: List<SalesReturnLineInput>,
    val note: String? = null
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
