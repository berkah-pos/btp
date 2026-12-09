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
import id.berkahtigaputeri.basicpos.domain.model.QrisReconciliation
import id.berkahtigaputeri.basicpos.domain.model.QrisReconciliationCandidate
import id.berkahtigaputeri.basicpos.domain.model.QrisReconciliationResult
import id.berkahtigaputeri.basicpos.domain.model.QrisStatementBatch
import id.berkahtigaputeri.basicpos.domain.model.QrisStatementEntry
import id.berkahtigaputeri.basicpos.domain.model.QrisStatementImportResult
import kotlinx.coroutines.flow.Flow

interface PosRepository {
    fun observeDashboardSummary(lowStockThreshold: Long = 5L): Flow<DashboardSummary>
    fun observeSalesGrowth(periodType: SalesPeriodType): Flow<SalesGrowthSummary>
    fun observePredictiveIntelligence(): Flow<PredictiveIntelligenceSummary>
    fun observeProducts(query: String = ""): Flow<List<Product>>
    suspend fun findProductByBarcode(barcode: String): Product?
    fun observeCategories(): Flow<List<Category>>
    fun observeStoreProfile(): Flow<StoreProfile?>
    fun observeRecentTransactions(limit: Int = 20): Flow<List<SaleSummary>>
    fun observeTransactions(query: String = ""): Flow<List<SaleSummary>>
    fun observeLowStockProducts(threshold: Long = 5, limit: Int = 20): Flow<List<Product>>

    suspend fun saveProduct(product: Product)
    suspend fun seedSampleProducts()
    suspend fun deleteProduct(productId: Long)
    suspend fun saveCategory(category: Category)
    suspend fun saveStoreProfile(profile: StoreProfile)

    /**
     * Creates a QRIS sale that remains pending until it is reconciled against a statement.
     * The existing checkout contract remains available for CASH and immediately confirmed QRIS.
     */
    suspend fun createPendingQrisTransaction(request: CheckoutRequest): SaleReceipt
    fun observePendingQrisTransactions(): Flow<List<SaleSummary>>

    suspend fun checkout(request: CheckoutRequest): SaleReceipt
    suspend fun getTransactionItems(transactionId: Long): List<SaleItem>
    suspend fun getTransactionReceipt(transactionId: Long): SaleReceipt?

    suspend fun importQrisStatementBatch(
        batch: QrisStatementBatch,
        entries: List<QrisStatementEntry>
    ): QrisStatementImportResult
    fun observeImportedQrisStatementBatches(): Flow<List<QrisStatementBatch>>
    fun observeImportedQrisStatementEntries(): Flow<List<QrisStatementEntry>>
    suspend fun createManualQrisStatementEntry(entry: QrisStatementEntry): QrisStatementEntry
    suspend fun findMatchingPosTransactionCandidates(
        statementEntry: QrisStatementEntry
    ): List<QrisReconciliationCandidate>
    suspend fun confirmQrisReconciliation(
        reconciliation: QrisReconciliation
    ): QrisReconciliationResult
    fun observeQrisReconciliationHistory(): Flow<List<QrisReconciliation>>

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
