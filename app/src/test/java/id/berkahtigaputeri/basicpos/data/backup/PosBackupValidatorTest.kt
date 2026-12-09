package id.berkahtigaputeri.basicpos.data.backup

import id.berkahtigaputeri.basicpos.data.local.entity.CategoryEntity
import id.berkahtigaputeri.basicpos.data.local.entity.ProductEntity
import id.berkahtigaputeri.basicpos.data.local.entity.SalesTransactionEntity
import id.berkahtigaputeri.basicpos.data.local.entity.StoreProfileEntity
import id.berkahtigaputeri.basicpos.data.local.entity.TransactionItemEntity
import id.berkahtigaputeri.basicpos.data.local.entity.InventoryPurchaseEntity
import id.berkahtigaputeri.basicpos.data.local.entity.InventoryPurchaseItemEntity
import id.berkahtigaputeri.basicpos.data.local.entity.OperatingExpenseEntity
import id.berkahtigaputeri.basicpos.data.local.entity.InventoryAdjustmentEntity
import id.berkahtigaputeri.basicpos.data.local.entity.SalesReturnEntity
import id.berkahtigaputeri.basicpos.data.local.entity.SalesReturnItemEntity
import id.berkahtigaputeri.basicpos.data.local.entity.QrisStatementBatchEntity
import id.berkahtigaputeri.basicpos.data.local.entity.QrisStatementEntryEntity
import id.berkahtigaputeri.basicpos.data.local.entity.QrisReconciliationEntity
import id.berkahtigaputeri.basicpos.domain.profit.model.PRODUCT_STOCK_UNIT_BASIS
import org.junit.Assert.assertThrows
import org.junit.Test

class PosBackupValidatorTest {
    private val profile = StoreProfileEntity(
        id = 1,
        storeName = "Toko Berkah",
        ownerName = "Pemilik",
        updatedAtEpochMillis = 100
    )
    private val category = CategoryEntity(
        id = 1,
        name = "Minuman",
        createdAtEpochMillis = 100
    )
    private val product = ProductEntity(
        id = 1,
        name = "Kopi",
        sku = "KOPI-01",
        priceRupiah = 12_500,
        stockQuantity = 10,
        categoryId = 1,
        updatedAtEpochMillis = 100
    )
    private val transaction = SalesTransactionEntity(
        id = 1,
        transactionNumber = "BTP-20261127-0001",
        createdAtEpochMillis = 200,
        subtotalRupiah = 25_000,
        discountRupiah = 2_000,
        taxRupiah = 1_500,
        totalRupiah = 24_500,
        paidRupiah = 30_000,
        changeRupiah = 5_500,
        storeNameSnapshot = "Toko Berkah",
        storeOwnerSnapshot = "Pemilik"
    )
    private val item = TransactionItemEntity(
        id = 1,
        transactionId = 1,
        productId = 1,
        productNameSnapshot = "Kopi",
        skuSnapshot = "KOPI-01",
        unitPriceRupiah = 12_500,
        quantity = 2,
        lineTotalRupiah = 25_000
    )

    @Test
    fun acceptsOptionalExpenseDescriptionAndNewCostingBasisSnapshot() {
        val expense = OperatingExpenseEntity(
            id = 8,
            category = "BIAYA_MASA_DEPAN",
            description = null,
            amountRupiah = 500L,
            incurredAtEpochMillis = 400L,
            createdAtEpochMillis = 300L,
            updatedAtEpochMillis = 350L
        )
        val valuedLine = item.copy(
            lineCostRupiah = 0L,
            unitCostRupiah = 0L,
            costingUnitBasisSnapshot = PRODUCT_STOCK_UNIT_BASIS
        )
        PosBackupValidator.validate(
            profile = profile,
            categories = listOf(category),
            products = listOf(product),
            transactions = listOf(transaction),
            items = listOf(valuedLine),
            expenses = listOf(expense)
        )
    }

    @Test
    fun rejectsCostingBasisWhenHistoricalCostIsUnknown() {
        assertThrows(IllegalArgumentException::class.java) {
            PosBackupValidator.validate(
                profile = profile,
                categories = listOf(category),
                products = listOf(product),
                transactions = listOf(transaction),
                items = listOf(item.copy(costingUnitBasisSnapshot = PRODUCT_STOCK_UNIT_BASIS))
            )
        }
    }

    @Test
    fun rejectsExpenseAuditTimestampEarlierThanCreationTimestamp() {
        val invalidExpense = OperatingExpenseEntity(
            id = 2,
            category = "SEWA",
            description = null,
            amountRupiah = 1_000L,
            incurredAtEpochMillis = 400L,
            createdAtEpochMillis = 500L,
            updatedAtEpochMillis = 499L
        )
        assertThrows(IllegalArgumentException::class.java) {
            PosBackupValidator.validate(
                profile = profile,
                categories = listOf(category),
                products = listOf(product),
                transactions = listOf(transaction),
                items = listOf(item),
                expenses = listOf(invalidExpense)
            )
        }
    }

    @Test
    fun acceptsCurrentInventoryCostRevaluationWithoutTreatingItAsFinancialLoss() {
        val revaluation = InventoryAdjustmentEntity(
            id = 3,
            productId = 1,
            productNameSnapshot = "Kopi",
            adjustmentType = "COST_REVALUATION",
            quantity = 8,
            inventoryValueChangeRupiah = 2_400L,
            financialLossRupiah = null,
            note = "Revaluasi HPP sisa persediaan",
            createdAtEpochMillis = 600L
        )
        PosBackupValidator.validate(
            profile = profile,
            categories = listOf(category),
            products = listOf(product.copy(inventoryValueRupiah = 12_000L)),
            transactions = listOf(transaction),
            items = listOf(item),
            adjustments = listOf(revaluation)
        )
    }

    @Test
    fun acceptsConsistentBackupWithStoreSnapshot() {
        PosBackupValidator.validate(
            profile,
            listOf(category),
            listOf(product),
            listOf(transaction),
            listOf(item)
        )
    }

    @Test
    fun acceptsLegacyTransactionWithoutStoreSnapshot() {
        val legacyTransaction = transaction.copy(
            storeNameSnapshot = null,
            storeOwnerSnapshot = null,
            storeAddressSnapshot = null,
            storePhoneSnapshot = null,
            receiptFooterSnapshot = null
        )

        PosBackupValidator.validate(
            profile,
            listOf(category),
            listOf(product),
            listOf(legacyTransaction),
            listOf(item)
        )
    }

    @Test
    fun acceptsQrisStaticSaleWithManualMerchantConfirmation() {
        val qrisTransaction = transaction.copy(
            paidRupiah = transaction.totalRupiah,
            changeRupiah = 0L,
            paymentMethod = "QRIS_STATIC",
            paymentReference = "BRI-REF-001",
            paymentConfirmedAtEpochMillis = transaction.createdAtEpochMillis
        )
        PosBackupValidator.validate(
            profile,
            listOf(category),
            listOf(product),
            listOf(qrisTransaction),
            listOf(item)
        )
    }

    @Test
    fun rejectsQrisStaticSaleWithoutManualConfirmationTimestamp() {
        val unconfirmedTransaction = transaction.copy(
            paidRupiah = transaction.totalRupiah,
            changeRupiah = 0L,
            paymentMethod = "QRIS_STATIC"
        )
        assertThrows(IllegalArgumentException::class.java) {
            PosBackupValidator.validate(
                profile,
                listOf(category),
                listOf(product),
                listOf(unconfirmedTransaction),
                listOf(item)
            )
        }
    }

    @Test
    fun acceptsPendingQrisSaleWithoutTreatingItAsPaid() {
        val pendingQrisTransaction = transaction.copy(
            paidRupiah = 0L,
            changeRupiah = 0L,
            paymentMethod = "QRIS_STATIC",
            paymentReference = null,
            paymentConfirmedAtEpochMillis = null,
            paymentStatus = "PENDING_VERIFICATION"
        )

        PosBackupValidator.validate(
            profile = profile,
            categories = listOf(category),
            products = listOf(product),
            transactions = listOf(pendingQrisTransaction),
            items = listOf(item)
        )
    }

    @Test
    fun rejectsPendingQrisStateOnCashOrWithPaymentMetadata() {
        assertThrows(IllegalArgumentException::class.java) {
            PosBackupValidator.validate(
                profile = profile,
                categories = listOf(category),
                products = listOf(product),
                transactions = listOf(transaction.copy(paymentStatus = "PENDING_VERIFICATION")),
                items = listOf(item)
            )
        }
        assertThrows(IllegalArgumentException::class.java) {
            PosBackupValidator.validate(
                profile = profile,
                categories = listOf(category),
                products = listOf(product),
                transactions = listOf(
                    transaction.copy(
                        paidRupiah = 0L,
                        changeRupiah = 0L,
                        paymentMethod = "QRIS_STATIC",
                        paymentReference = "SHOULD-NOT-EXIST",
                        paymentConfirmedAtEpochMillis = null,
                        paymentStatus = "PENDING_VERIFICATION"
                    )
                ),
                items = listOf(item)
            )
        }
    }

    @Test
    fun acceptsConsistentQrisStatementAndReconciliationBackupRecords() {
        val paidQrisTransaction = transaction.copy(
            paidRupiah = transaction.totalRupiah,
            changeRupiah = 0L,
            paymentMethod = "QRIS_STATIC",
            paymentReference = "BRI-REF-001",
            paymentConfirmedAtEpochMillis = 600L,
            paymentStatus = "PAID"
        )
        val batch = QrisStatementBatchEntity(
            id = 10L,
            provider = "BRI",
            sourceType = "CSV",
            fileName = "statement.csv",
            contentHash = "statement-hash-001",
            importedAtEpochMillis = 500L,
            totalEntries = 1,
            validEntries = 1,
            invalidEntries = 0,
            statementStartAtEpochMillis = 400L,
            statementEndAtEpochMillis = 400L,
            validationStatus = "VALID",
            importStatus = "IMPORTED"
        )
        val entry = QrisStatementEntryEntity(
            id = 11L,
            batchId = batch.id,
            provider = "BRI",
            providerTransactionReference = "BRI-REF-001",
            rrn = "RRN-001",
            amountRupiah = paidQrisTransaction.totalRupiah,
            providerTransactionDateEpochMillis = 400L,
            providerTransactionStatus = "SUCCESS",
            currencyCode = "IDR",
            validationStatus = "VALID"
        )
        val reconciliation = QrisReconciliationEntity(
            id = 12L,
            posTransactionId = paidQrisTransaction.id,
            statementEntryId = entry.id,
            verificationMethod = "STATEMENT_IMPORT",
            reconciledAtEpochMillis = 600L
        )

        PosBackupValidator.validate(
            profile = profile,
            categories = listOf(category),
            products = listOf(product),
            transactions = listOf(paidQrisTransaction),
            items = listOf(item),
            qrisBatches = listOf(batch),
            qrisEntries = listOf(entry),
            qrisReconciliations = listOf(reconciliation)
        )
    }

    @Test
    fun rejectsQrisReconciliationWithMismatchedSaleOrStatementReference() {
        val paidQrisTransaction = transaction.copy(
            paidRupiah = transaction.totalRupiah,
            changeRupiah = 0L,
            paymentMethod = "QRIS_STATIC",
            paymentReference = "OTHER-REF",
            paymentConfirmedAtEpochMillis = 600L,
            paymentStatus = "PAID"
        )
        val batch = QrisStatementBatchEntity(
            id = 10L,
            provider = "BRI",
            sourceType = "CSV",
            fileName = "statement.csv",
            contentHash = "statement-hash-002",
            importedAtEpochMillis = 500L,
            totalEntries = 1,
            validEntries = 1,
            invalidEntries = 0,
            validationStatus = "VALID",
            importStatus = "IMPORTED"
        )
        val entry = QrisStatementEntryEntity(
            id = 11L,
            batchId = batch.id,
            provider = "BRI",
            providerTransactionReference = "BRI-REF-001",
            amountRupiah = paidQrisTransaction.totalRupiah,
            providerTransactionDateEpochMillis = 400L,
            providerTransactionStatus = "SUCCESS"
        )
        val reconciliation = QrisReconciliationEntity(
            id = 12L,
            posTransactionId = paidQrisTransaction.id,
            statementEntryId = entry.id,
            verificationMethod = "STATEMENT_IMPORT",
            reconciledAtEpochMillis = 600L
        )

        assertThrows(IllegalArgumentException::class.java) {
            PosBackupValidator.validate(
                profile = profile,
                categories = listOf(category),
                products = listOf(product),
                transactions = listOf(paidQrisTransaction),
                items = listOf(item),
                qrisBatches = listOf(batch),
                qrisEntries = listOf(entry),
                qrisReconciliations = listOf(reconciliation)
            )
        }
    }

    @Test
    fun rejectsProductWithUnknownCategory() {
        assertThrows(IllegalArgumentException::class.java) {
            PosBackupValidator.validate(
                profile,
                listOf(category),
                listOf(product.copy(categoryId = 99)),
                listOf(transaction),
                listOf(item)
            )
        }
    }

    @Test
    fun rejectsDuplicateCategoryNamesAndProductSkusAfterTrimming() {
        assertThrows(IllegalArgumentException::class.java) {
            PosBackupValidator.validate(
                profile,
                listOf(category, category.copy(id = 2, name = " Minuman ")),
                listOf(product),
                listOf(transaction),
                listOf(item)
            )
        }
        assertThrows(IllegalArgumentException::class.java) {
            PosBackupValidator.validate(
                profile,
                listOf(category),
                listOf(
                    product.copy(barcode = "8991234567890"),
                    product.copy(id = 2, sku = "KOPI-02", barcode = " 8991234567890 ")
                ),
                listOf(transaction),
                listOf(item)
            )
        }
    }

    @Test
    fun rejectsBlankBarcodeInsteadOfRestoringNonCanonicalValue() {
        assertThrows(IllegalArgumentException::class.java) {
            PosBackupValidator.validate(
                profile,
                listOf(category),
                listOf(product.copy(barcode = "   ")),
                listOf(transaction),
                listOf(item)
            )
        }
    }

    @Test
    fun rejectsBlankSkuInsteadOfRestoringNonCanonicalValue() {
        assertThrows(IllegalArgumentException::class.java) {
            PosBackupValidator.validate(
                profile,
                listOf(category),
                listOf(product.copy(sku = "   ")),
                listOf(transaction),
                listOf(item)
            )
        }
    }

    @Test
    fun rejectsInconsistentPaymentTotalsAndStoreSnapshots() {
        assertThrows(IllegalArgumentException::class.java) {
            PosBackupValidator.validate(
                profile,
                listOf(category),
                listOf(product),
                listOf(transaction.copy(totalRupiah = 24_499)),
                listOf(item)
            )
        }
        assertThrows(IllegalArgumentException::class.java) {
            PosBackupValidator.validate(
                profile,
                listOf(category),
                listOf(product),
                listOf(transaction.copy(storeNameSnapshot = null)),
                listOf(item)
            )
        }
    }

    @Test
    fun rejectsOrphanItemsAndSubtotalMismatches() {
        assertThrows(IllegalArgumentException::class.java) {
            PosBackupValidator.validate(
                profile,
                listOf(category),
                listOf(product),
                listOf(transaction),
                listOf(item.copy(transactionId = 2))
            )
        }
        assertThrows(IllegalArgumentException::class.java) {
            PosBackupValidator.validate(
                profile,
                listOf(category),
                listOf(product),
                listOf(transaction),
                listOf(item.copy(quantity = 1, lineTotalRupiah = 12_500))
            )
        }
    }

    @Test
    fun validatesPurchasesExpensesStockAdjustmentsAndReturnsAsOneSnapshot() {
        val purchase = InventoryPurchaseEntity(
            id = 1,
            purchaseNumber = "BTP-PB-20261201-001",
            supplierName = "Pemasok",
            purchasedAtEpochMillis = 300,
            subtotalRupiah = 5_000,
            additionalCostRupiah = 500,
            totalCostRupiah = 5_500
        )
        val purchaseItem = InventoryPurchaseItemEntity(
            id = 1,
            purchaseId = 1,
            productId = 1,
            productNameSnapshot = "Kopi",
            skuSnapshot = "KOPI-01",
            quantity = 1,
            unitPurchaseCostRupiah = 5_000,
            lineSubtotalRupiah = 5_000,
            allocatedAdditionalCostRupiah = 500,
            inventoryValueAfterRupiah = 105_500
        )
        val expense = OperatingExpenseEntity(
            id = 1,
            category = "Listrik",
            description = "Tagihan bulan berjalan",
            amountRupiah = 25_000,
            incurredAtEpochMillis = 400
        )
        val opening = InventoryAdjustmentEntity(
            id = 1,
            productId = 1,
            productNameSnapshot = "Kopi",
            adjustmentType = "OPENING",
            quantity = 10,
            inventoryValueChangeRupiah = 100_000,
            financialLossRupiah = null,
            note = "Saldo awal",
            createdAtEpochMillis = 100
        )
        val saleReturn = SalesReturnEntity(
            id = 1,
            returnNumber = "BTP-RET-20261201-001",
            sourceTransactionId = 1,
            createdAtEpochMillis = 500,
            salesReversalRupiah = 10_000,
            taxReversalRupiah = 600,
            refundCashRupiah = 10_600,
            costReversalRupiah = 0
        )
        val returnItem = SalesReturnItemEntity(
            id = 1,
            returnId = 1,
            sourceTransactionItemId = 1,
            productId = 1,
            productNameSnapshot = "Kopi",
            quantity = 1,
            salesReversalRupiah = 10_000,
            taxReversalRupiah = 600,
            lineCostReversalRupiah = null,
            restocked = false
        )

        PosBackupValidator.validate(
            profile = profile,
            categories = listOf(category),
            products = listOf(product.copy(inventoryValueRupiah = 100_000)),
            transactions = listOf(transaction),
            items = listOf(item),
            purchases = listOf(purchase),
            purchaseItems = listOf(purchaseItem),
            expenses = listOf(expense),
            adjustments = listOf(opening),
            returns = listOf(saleReturn),
            returnItems = listOf(returnItem)
        )
    }

    @Test
    fun rejectsPurchaseHeaderThatDoesNotMatchAllocatedItemCosts() {
        val purchase = InventoryPurchaseEntity(
            id = 1,
            purchaseNumber = "BTP-PB-001",
            purchasedAtEpochMillis = 300,
            subtotalRupiah = 5_000,
            additionalCostRupiah = 500,
            totalCostRupiah = 5_500
        )
        val purchaseItem = InventoryPurchaseItemEntity(
            id = 1,
            purchaseId = 1,
            productId = 1,
            productNameSnapshot = "Kopi",
            quantity = 1,
            unitPurchaseCostRupiah = 5_000,
            lineSubtotalRupiah = 5_000,
            allocatedAdditionalCostRupiah = 400,
            inventoryValueAfterRupiah = 105_400
        )
        assertThrows(IllegalArgumentException::class.java) {
            PosBackupValidator.validate(
                profile, listOf(category), listOf(product), listOf(transaction), listOf(item),
                purchases = listOf(purchase), purchaseItems = listOf(purchaseItem)
            )
        }
    }

    @Test
    fun rejectsArithmeticOverflowRatherThanWrappingTotals() {
        assertThrows(ArithmeticException::class.java) {
            PosBackupValidator.validate(
                profile,
                listOf(category),
                listOf(product),
                listOf(transaction),
                listOf(
                    item.copy(
                        unitPriceRupiah = Long.MAX_VALUE,
                        quantity = 2,
                        lineTotalRupiah = 0
                    )
                )
            )
        }
    }
}
