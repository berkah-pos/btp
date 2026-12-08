package id.berkahtigaputeri.basicpos.domain.repository

import id.berkahtigaputeri.basicpos.domain.model.Category
import id.berkahtigaputeri.basicpos.domain.model.CheckoutRequest
import id.berkahtigaputeri.basicpos.domain.model.DashboardSummary
import id.berkahtigaputeri.basicpos.domain.model.Product
import id.berkahtigaputeri.basicpos.domain.model.ProductCatalogChangeRequest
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
import id.berkahtigaputeri.basicpos.domain.model.StockAdjustmentRequest
import id.berkahtigaputeri.basicpos.domain.model.SalesReturnRequest
import id.berkahtigaputeri.basicpos.domain.model.ProfitLossPeriod
import id.berkahtigaputeri.basicpos.domain.model.ProfitLossSummary
import id.berkahtigaputeri.basicpos.domain.model.ProfitLossExpenseRow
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
    fun observePendingProductCatalogChanges(): Flow<List<ProductCatalogChangeRequest>>
    suspend fun approveProductCatalogChange(requestId: String)
    suspend fun rejectProductCatalogChange(requestId: String)
    suspend fun saveCategory(category: Category)
    suspend fun saveStoreProfile(profile: StoreProfile)
    suspend fun checkout(request: CheckoutRequest): SaleReceipt
    suspend fun getTransactionItems(transactionId: Long): List<SaleItem>
    suspend fun getTransactionReceipt(transactionId: Long): SaleReceipt?

    fun observePurchases(): Flow<List<PurchaseRecord>>
    suspend fun recordPurchase(request: PurchaseRequest): PurchaseRecord
    suspend fun recordStockLoss(request: StockLossRequest)
    suspend fun recordStockAdjustment(request: StockAdjustmentRequest)
    fun observeProfitLoss(period: ProfitLossPeriod): Flow<ProfitLossSummary>
    fun observeOperatingExpenses(period: ProfitLossPeriod): Flow<List<ProfitLossExpenseRow>>
    suspend fun recordOperatingExpense(expense: OperatingExpense)
    suspend fun updateOperatingExpense(expense: OperatingExpense)
    suspend fun voidOperatingExpense(expenseId: Long)
    suspend fun returnSaleItems(request: SalesReturnRequest)
}
