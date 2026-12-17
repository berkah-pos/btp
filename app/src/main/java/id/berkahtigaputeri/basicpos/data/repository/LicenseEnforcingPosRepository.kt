package id.berkahtigaputeri.basicpos.data.repository

import id.berkahtigaputeri.basicpos.domain.licensing.LicenseFeature
import id.berkahtigaputeri.basicpos.domain.licensing.LicenseRepository
import id.berkahtigaputeri.basicpos.domain.model.Category
import id.berkahtigaputeri.basicpos.domain.model.CheckoutRequest
import id.berkahtigaputeri.basicpos.domain.model.OperatingExpense
import id.berkahtigaputeri.basicpos.domain.model.Product
import id.berkahtigaputeri.basicpos.domain.model.PurchaseRecord
import id.berkahtigaputeri.basicpos.domain.model.PurchaseRequest
import id.berkahtigaputeri.basicpos.domain.model.QrisCandidateMatchResult
import id.berkahtigaputeri.basicpos.domain.model.QrisManualStatementEntryRequest
import id.berkahtigaputeri.basicpos.domain.model.QrisMerchantInformation
import id.berkahtigaputeri.basicpos.domain.model.QrisReconciliation
import id.berkahtigaputeri.basicpos.domain.model.QrisReconciliationResult
import id.berkahtigaputeri.basicpos.domain.model.QrisStatementEntry
import id.berkahtigaputeri.basicpos.domain.model.SaleReceipt
import id.berkahtigaputeri.basicpos.domain.model.SalesReturnRequest
import id.berkahtigaputeri.basicpos.domain.model.StockLossRequest
import id.berkahtigaputeri.basicpos.domain.model.StoreProfile
import id.berkahtigaputeri.basicpos.domain.repository.PosRepository

/**
 * Enforces licensing at the repository write boundary so direct ViewModel calls cannot
 * bypass UI visibility or navigation decisions. Read, export, backup and restore paths
 * remain delegated and available even when entitlement expires.
 */
class LicenseEnforcingPosRepository(
    private val delegate: PosRepository,
    private val licenseRepository: LicenseRepository
) : PosRepository by delegate {
    override suspend fun saveProduct(product: Product) {
        licenseRepository.requireAccess(LicenseFeature.PRODUCT_WRITE)
        delegate.saveProduct(product)
    }

    override suspend fun deleteProduct(productId: Long) {
        licenseRepository.requireAccess(LicenseFeature.PRODUCT_WRITE)
        delegate.deleteProduct(productId)
    }

    override suspend fun seedSampleProducts() {
        licenseRepository.requireAccess(LicenseFeature.PRODUCT_WRITE)
        delegate.seedSampleProducts()
    }

    override suspend fun saveCategory(category: Category) {
        licenseRepository.requireAccess(LicenseFeature.PRODUCT_WRITE)
        delegate.saveCategory(category)
    }

    override suspend fun saveStoreProfile(profile: StoreProfile) {
        licenseRepository.requireAccess(LicenseFeature.STORE_PROFILE_WRITE)
        delegate.saveStoreProfile(profile)
    }

    override suspend fun checkout(request: CheckoutRequest): SaleReceipt {
        licenseRepository.requireAccess(LicenseFeature.CHECKOUT)
        return delegate.checkout(request)
    }

    override suspend fun createPendingQrisTransaction(request: CheckoutRequest): SaleReceipt {
        licenseRepository.requireAccess(LicenseFeature.CHECKOUT)
        return delegate.createPendingQrisTransaction(request)
    }

    override suspend fun createPendingPersonalQrisTransferTransaction(
        request: CheckoutRequest
    ): SaleReceipt {
        licenseRepository.requireAccess(LicenseFeature.CHECKOUT)
        return delegate.createPendingPersonalQrisTransferTransaction(request)
    }

    override suspend fun confirmPersonalQrisTransferReceived(
        transactionId: Long,
        expectedTotalRupiah: Long,
        confirmedAtEpochMillis: Long
    ) {
        licenseRepository.requireAccess(LicenseFeature.PAYMENT_RECONCILIATION_WRITE)
        delegate.confirmPersonalQrisTransferReceived(
            transactionId,
            expectedTotalRupiah,
            confirmedAtEpochMillis
        )
    }

    override suspend fun createManualQrisStatementEntry(
        request: QrisManualStatementEntryRequest
    ): QrisStatementEntry {
        licenseRepository.requireAccess(LicenseFeature.PAYMENT_RECONCILIATION_WRITE)
        return delegate.createManualQrisStatementEntry(request)
    }

    override suspend fun confirmQrisReconciliation(
        posTransactionId: Long,
        statementEntryId: Long,
        expectedMerchantInformation: QrisMerchantInformation?,
        verificationMethod: String,
        reconciledAtEpochMillis: Long,
        reconciledByLabel: String?
    ): QrisReconciliationResult {
        licenseRepository.requireAccess(LicenseFeature.PAYMENT_RECONCILIATION_WRITE)
        return delegate.confirmQrisReconciliation(
            posTransactionId,
            statementEntryId,
            expectedMerchantInformation,
            verificationMethod,
            reconciledAtEpochMillis,
            reconciledByLabel
        )
    }

    override suspend fun recordPurchase(request: PurchaseRequest): PurchaseRecord {
        licenseRepository.requireAccess(LicenseFeature.INVENTORY_WRITE)
        return delegate.recordPurchase(request)
    }

    override suspend fun recordStockLoss(request: StockLossRequest) {
        licenseRepository.requireAccess(LicenseFeature.INVENTORY_WRITE)
        delegate.recordStockLoss(request)
    }

    override suspend fun recordOperatingExpense(expense: OperatingExpense) {
        licenseRepository.requireAccess(LicenseFeature.FINANCE_WRITE)
        delegate.recordOperatingExpense(expense)
    }

    override suspend fun updateOperatingExpense(expense: OperatingExpense) {
        licenseRepository.requireAccess(LicenseFeature.FINANCE_WRITE)
        delegate.updateOperatingExpense(expense)
    }

    override suspend fun voidOperatingExpense(expenseId: Long) {
        licenseRepository.requireAccess(LicenseFeature.FINANCE_WRITE)
        delegate.voidOperatingExpense(expenseId)
    }

    override suspend fun returnSaleItems(request: SalesReturnRequest) {
        licenseRepository.requireAccess(LicenseFeature.CHECKOUT)
        delegate.returnSaleItems(request)
    }
}
