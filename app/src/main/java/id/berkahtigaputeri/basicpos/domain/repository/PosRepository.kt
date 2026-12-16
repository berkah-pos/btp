package id.berkahtigaputeri.basicpos.domain.repository

import id.berkahtigaputeri.basicpos.domain.model.Category
import id.berkahtigaputeri.basicpos.domain.model.CheckoutRequest
import id.berkahtigaputeri.basicpos.domain.model.DashboardSummary
import id.berkahtigaputeri.basicpos.domain.model.Product
import id.berkahtigaputeri.basicpos.domain.model.SaleItem
import id.berkahtigaputeri.basicpos.domain.model.SaleReceipt
import id.berkahtigaputeri.basicpos.domain.model.SaleSummary
import id.berkahtigaputeri.basicpos.domain.model.SalesGrowthSummary
import id.berkahtigaputeri.basicpos.domain.model.PredictiveIntelligenceSummary
import id.berkahtigaputeri.basicpos.domain.model.SalesPeriodType
import id.berkahtigaputeri.basicpos.domain.model.StoreProfile
import id.berkahtigaputeri.basicpos.domain.model.PurchaseRequest
import id.berkahtigaputeri.basicpos.domain.model.PurchaseRecord
import id.berkahtigaputeri.basicpos.domain.model.OperatingExpense
import id.berkahtigaputeri.basicpos.domain.model.StockLossRequest
import id.berkahtigaputeri.basicpos.domain.model.SalesReturnRequest
import id.berkahtigaputeri.basicpos.domain.model.ProfitLossPeriod
import id.berkahtigaputeri.basicpos.domain.model.ProfitLossSummary
import id.berkahtigaputeri.basicpos.domain.model.ProfitLossExpenseRow
import id.berkahtigaputeri.basicpos.domain.model.QrisCandidateMatchResult
import id.berkahtigaputeri.basicpos.domain.model.QrisManualStatementEntryRequest
import id.berkahtigaputeri.basicpos.domain.model.QrisMerchantInformation
import id.berkahtigaputeri.basicpos.domain.model.QrisReconciliation
import id.berkahtigaputeri.basicpos.domain.model.QrisReconciliationResult
import id.berkahtigaputeri.basicpos.domain.model.QrisStatementBatch
import id.berkahtigaputeri.basicpos.domain.model.QrisStatementEntry
import kotlinx.coroutines.flow.Flow

data class TransactionHistoryCounts(
    val totalCount: Long = 0L,
    val paidCount: Long = 0L,
    val pendingCount: Long = 0L
)

interface PosRepository {
    fun observeDashboardSummary(lowStockThreshold: Long = 5L): Flow<DashboardSummary>
    fun observeSalesGrowth(periodType: SalesPeriodType): Flow<SalesGrowthSummary>
    fun observePredictiveIntelligence(): Flow<PredictiveIntelligenceSummary>
    fun observeProducts(query: String = ""): Flow<List<Product>>
    suspend fun findProductByBarcode(barcode: String): Product?
    fun observeCategories(): Flow<List<Category>>
    fun observeStoreProfile(): Flow<StoreProfile?>
    fun observeRecentTransactions(limit: Int = 20): Flow<List<SaleSummary>>
    fun observeTransactions(query: String = "", limit: Int = 50): Flow<List<SaleSummary>>
    fun observeTransactionHistoryCounts(query: String = ""): Flow<TransactionHistoryCounts>
    fun observeLowStockProducts(threshold: Long = 5, limit: Int = 20): Flow<List<Product>>

    suspend fun saveProduct(product: Product)
    suspend fun seedSampleProducts()
    suspend fun deleteProduct(productId: Long)
    suspend fun saveCategory(category: Category)
    suspend fun saveStoreProfile(profile: StoreProfile)
    suspend fun checkout(request: CheckoutRequest): SaleReceipt

    /**
     * Creates a QRIS sale explicitly marked PENDING_VERIFICATION.
     * Implementations must reject requests that are not explicitly pending QRIS.
     *
     * The default fails closed until the Room-backed implementation is supplied.
     */
    suspend fun createPendingQrisTransaction(request: CheckoutRequest): SaleReceipt {
        throw UnsupportedOperationException(
            "Pending QRIS checkout is not implemented by this repository yet."
        )
    }

    /** Save a validated personal-transfer QR sale as pending in the normal atomic checkout. */
    suspend fun createPendingPersonalQrisTransferTransaction(
        request: CheckoutRequest
    ): SaleReceipt {
        throw UnsupportedOperationException(
            "Personal QRIS Transfer checkout is not implemented by this repository yet."
        )
    }

    /** Retrieve only an existing pending personal-transfer sale for QR-session refresh. */
    suspend fun getPendingPersonalQrisTransferReceipt(transactionId: Long): SaleReceipt? {
        throw UnsupportedOperationException(
            "Pending Personal QRIS Transfer lookup is not implemented by this repository yet."
        )
    }

    /**
     * Record the cashier's explicit receipt confirmation for one selected personal transfer.
     * Implementations must revalidate the expected amount and current pending state and perform
     * only the PERSONAL_QRIS_TRANSFER PENDING_VERIFICATION -> PAID transition.
     */
    suspend fun confirmPersonalQrisTransferReceived(
        transactionId: Long,
        expectedTotalRupiah: Long,
        confirmedAtEpochMillis: Long
    ) {
        throw UnsupportedOperationException(
            "Personal QRIS Transfer receipt confirmation is not implemented by this repository yet."
        )
    }

    /** Observe only QRIS_STATIC sales whose payment status is PENDING_VERIFICATION. */
    fun observePendingQrisTransactions(): Flow<List<SaleSummary>> {
        throw UnsupportedOperationException(
            "Pending QRIS observation is not implemented by this repository yet."
        )
    }

    fun observeQrisStatementBatches(): Flow<List<QrisStatementBatch>> {
        throw UnsupportedOperationException(
            "QRIS statement batch observation is not implemented by this repository yet."
        )
    }

    fun observeUnmatchedQrisStatementEntries(): Flow<List<QrisStatementEntry>> {
        throw UnsupportedOperationException(
            "Unmatched QRIS statement observation is not implemented by this repository yet."
        )
    }

    /**
     * Creates a MANUAL statement batch/entry only after explicit attestation against
     * an actual provider statement. This does not represent a bank API verification.
     */
    suspend fun createManualQrisStatementEntry(
        request: QrisManualStatementEntryRequest
    ): QrisStatementEntry {
        throw UnsupportedOperationException(
            "Manual QRIS statement entry is not implemented by this repository yet."
        )
    }

    /** Finds suggestions for one statement entry; suggestions never confirm payment. */
    suspend fun findQrisMatchingCandidates(
        statementEntryId: Long,
        maxTimeDifferenceMillis: Long
    ): QrisCandidateMatchResult {
        throw UnsupportedOperationException(
            "QRIS candidate matching is not implemented by this repository yet."
        )
    }

    /**
     * Revalidates and confirms one selected sale/statement pair.
     * The repository implementation must commit the audit and PAID transition atomically.
     */
    suspend fun confirmQrisReconciliation(
        posTransactionId: Long,
        statementEntryId: Long,
        expectedMerchantInformation: QrisMerchantInformation?,
        verificationMethod: String,
        reconciledAtEpochMillis: Long,
        reconciledByLabel: String? = null
    ): QrisReconciliationResult {
        throw UnsupportedOperationException(
            "QRIS reconciliation confirmation is not implemented by this repository yet."
        )
    }

    fun observeQrisReconciliationHistory(): Flow<List<QrisReconciliation>> {
        throw UnsupportedOperationException(
            "QRIS reconciliation history is not implemented by this repository yet."
        )
    }

    suspend fun getTransactionItems(transactionId: Long): List<SaleItem>
    suspend fun getTransactionReceipt(transactionId: Long): SaleReceipt?

    fun observePurchases(): Flow<List<PurchaseRecord>>
    suspend fun recordPurchase(request: PurchaseRequest): PurchaseRecord
    suspend fun recordStockLoss(request: StockLossRequest)
    fun observeProfitLoss(period: ProfitLossPeriod): Flow<ProfitLossSummary>
    fun observeOperatingExpenses(period: ProfitLossPeriod): Flow<List<ProfitLossExpenseRow>>
    suspend fun recordOperatingExpense(expense: OperatingExpense)
    suspend fun updateOperatingExpense(expense: OperatingExpense)
    suspend fun voidOperatingExpense(expenseId: Long)
    suspend fun returnSaleItems(request: SalesReturnRequest)
}
