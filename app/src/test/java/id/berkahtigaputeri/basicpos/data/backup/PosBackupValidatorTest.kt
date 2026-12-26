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
import id.berkahtigaputeri.basicpos.data.local.entity.QrisReconciliationEntity
import id.berkahtigaputeri.basicpos.data.local.entity.QrisStatementBatchEntity
import id.berkahtigaputeri.basicpos.data.local.entity.QrisStatementEntryEntity
import id.berkahtigaputeri.basicpos.domain.model.QrisVerificationMethods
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
            createdAtEpochMillis = 600L,
            previousInventoryValueRupiah = 9_600L,
            nextInventoryValueRupiah = 12_000L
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
    fun rejectsNegativeStructuredInventoryCarryingValues() {
        val invalid = InventoryAdjustmentEntity(
            id = 4,
            productId = 1,
            productNameSnapshot = "Kopi",
            adjustmentType = "COST_REVALUATION",
            quantity = 8,
            inventoryValueChangeRupiah = 1_000L,
            financialLossRupiah = null,
            note = "Revaluasi tidak valid",
            createdAtEpochMillis = 700L,
            previousInventoryValueRupiah = 12_000L,
            nextInventoryValueRupiah = -1L
        )
        assertThrows(IllegalArgumentException::class.java) {
            PosBackupValidator.validate(
                profile = profile,
                categories = listOf(category),
                products = listOf(product.copy(inventoryValueRupiah = 11_000L)),
                transactions = listOf(transaction),
                items = listOf(item),
                adjustments = listOf(invalid)
            )
        }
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
            paymentReference = "QRIS-REF-001",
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
    fun acceptsExplicitPendingQrisWithoutPaymentOrConfirmationMetadata() {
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
    fun acceptsPendingPersonalQrisTransferWithNoPaymentMetadata() {
        val pendingPersonalTransfer = transaction.copy(
            paidRupiah = 0L,
            changeRupiah = 0L,
            paymentMethod = "PERSONAL_QRIS_TRANSFER",
            paymentReference = null,
            paymentConfirmedAtEpochMillis = null,
            paymentStatus = "PENDING_VERIFICATION"
        )

        PosBackupValidator.validate(
            profile,
            listOf(category),
            listOf(product),
            listOf(pendingPersonalTransfer),
            listOf(item)
        )
    }

    @Test
    fun acceptsPaidPersonalQrisTransferWithCashierConfirmationTimestamp() {
        val paidPersonalTransfer = transaction.copy(
            paidRupiah = transaction.totalRupiah,
            changeRupiah = 0L,
            paymentMethod = "PERSONAL_QRIS_TRANSFER",
            paymentReference = null,
            paymentConfirmedAtEpochMillis = transaction.createdAtEpochMillis,
            paymentStatus = "PAID"
        )

        PosBackupValidator.validate(
            profile,
            listOf(category),
            listOf(product),
            listOf(paidPersonalTransfer),
            listOf(item)
        )
    }

    @Test
    fun rejectsPersonalQrisTransferWithReferenceOrInvalidConfirmationTime() {
        val validPaidPersonalTransfer = transaction.copy(
            paidRupiah = transaction.totalRupiah,
            changeRupiah = 0L,
            paymentMethod = "PERSONAL_QRIS_TRANSFER",
            paymentReference = null,
            paymentConfirmedAtEpochMillis = transaction.createdAtEpochMillis,
            paymentStatus = "PAID"
        )
        val invalidSales = listOf(
            validPaidPersonalTransfer.copy(paymentReference = "PERSONAL-REF"),
            validPaidPersonalTransfer.copy(
                paymentConfirmedAtEpochMillis = transaction.createdAtEpochMillis - 1L
            ),
            validPaidPersonalTransfer.copy(paymentConfirmedAtEpochMillis = null),
            validPaidPersonalTransfer.copy(paidRupiah = transaction.totalRupiah + 1L)
        )

        invalidSales.forEach { invalidSale ->
            assertThrows(IllegalArgumentException::class.java) {
                PosBackupValidator.validate(
                    profile,
                    listOf(category),
                    listOf(product),
                    listOf(invalidSale),
                    listOf(item)
                )
            }
        }

        val pendingWithReference = transaction.copy(
            paidRupiah = 0L,
            changeRupiah = 0L,
            paymentMethod = "PERSONAL_QRIS_TRANSFER",
            paymentReference = "PERSONAL-REF",
            paymentConfirmedAtEpochMillis = null,
            paymentStatus = "PENDING_VERIFICATION"
        )
        assertThrows(IllegalArgumentException::class.java) {
            PosBackupValidator.validate(
                profile,
                listOf(category),
                listOf(product),
                listOf(pendingWithReference),
                listOf(item)
            )
        }
    }

    @Test
    fun acceptsQrisReconciliationTimestampEqualToSaleCreationTimestamp() {
        val sale = paidQrisSale().copy(
            paymentConfirmedAtEpochMillis = transaction.createdAtEpochMillis
        )
        val reconciliation = qrisReconciliation(
            reconciledAtEpochMillis = transaction.createdAtEpochMillis
        )

        validateQrisSnapshot(
            sales = listOf(sale),
            batches = listOf(qrisBatch()),
            entries = listOf(qrisEntry()),
            reconciliations = listOf(reconciliation)
        )
    }

    @Test
    fun acceptsBackupWithCompleteQrisStatementAndReconciliationLinks() {
        val batch = QrisStatementBatchEntity(
            id = 10,
            provider = "SAMPLE_PROVIDER",
            sourceType = "CSV",
            fileName = "statement.csv",
            contentHash = "a".repeat(64),
            importedAtEpochMillis = 150,
            totalEntries = 1,
            validEntries = 1,
            invalidEntries = 0
        )
        val entry = QrisStatementEntryEntity(
            id = 20,
            batchId = batch.id,
            provider = batch.provider,
            providerTransactionReference = "QRIS-REF-001",
            amountRupiah = transaction.totalRupiah,
            currencyCode = "IDR",
            providerTransactionDateEpochMillis = 250,
            providerTransactionStatus = "SUCCESS"
        )
        val reconciledSale = transaction.copy(
            paidRupiah = transaction.totalRupiah,
            changeRupiah = 0L,
            paymentMethod = "QRIS_STATIC",
            paymentReference = entry.providerTransactionReference,
            paymentConfirmedAtEpochMillis = 300L,
            paymentStatus = "PAID"
        )
        val reconciliation = QrisReconciliationEntity(
            id = 30,
            posTransactionId = reconciledSale.id,
            statementEntryId = entry.id,
            verificationMethod = "CSV_STATEMENT_MATCH",
            reconciledAtEpochMillis = 300L
        )

        PosBackupValidator.validate(
            profile = profile,
            categories = listOf(category),
            products = listOf(product),
            transactions = listOf(reconciledSale),
            items = listOf(item),
            qrisStatementBatches = listOf(batch),
            qrisStatementEntries = listOf(entry),
            qrisReconciliations = listOf(reconciliation)
        )
    }

    @Test
    fun rejectsQrisReconciliationWithMissingBatchOrSaleRelationship() {
        val batch = QrisStatementBatchEntity(
            id = 10,
            provider = "SAMPLE_PROVIDER",
            sourceType = "MANUAL",
            importedAtEpochMillis = 150,
            totalEntries = 1,
            validEntries = 1,
            invalidEntries = 0
        )
        val entry = QrisStatementEntryEntity(
            id = 20,
            batchId = 999,
            provider = "SAMPLE_PROVIDER",
            providerTransactionReference = "QRIS-REF-001",
            amountRupiah = transaction.totalRupiah,
            currencyCode = "IDR",
            providerTransactionDateEpochMillis = 250,
            providerTransactionStatus = "SUCCESS"
        )
        val reconciledSale = transaction.copy(
            paidRupiah = transaction.totalRupiah,
            changeRupiah = 0L,
            paymentMethod = "QRIS_STATIC",
            paymentReference = entry.providerTransactionReference,
            paymentConfirmedAtEpochMillis = 300L,
            paymentStatus = "PAID"
        )
        val reconciliation = QrisReconciliationEntity(
            id = 30,
            posTransactionId = reconciledSale.id,
            statementEntryId = entry.id,
            verificationMethod = "MANUAL_STATEMENT_ENTRY",
            reconciledAtEpochMillis = 300L
        )

        assertThrows(IllegalArgumentException::class.java) {
            PosBackupValidator.validate(
                profile = profile,
                categories = listOf(category),
                products = listOf(product),
                transactions = listOf(reconciledSale),
                items = listOf(item),
                qrisStatementBatches = listOf(batch),
                qrisStatementEntries = listOf(entry),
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
            refundAmountRupiah = 10_600,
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

    @Test
    fun acceptsPendingQrisWithOptionalCallerSuppliedReference() {
        val pendingQris = transaction.copy(
            paidRupiah = 0L,
            changeRupiah = 0L,
            paymentMethod = "QRIS_STATIC",
            paymentReference = "CASHIER-REF-001",
            paymentConfirmedAtEpochMillis = null,
            paymentStatus = "PENDING_VERIFICATION"
        )
        validateQrisSnapshot(
            sales = listOf(pendingQris),
            batches = emptyList(),
            entries = emptyList(),
            reconciliations = emptyList()
        )

        assertThrows(IllegalArgumentException::class.java) {
            validateQrisSnapshot(
                sales = listOf(pendingQris.copy(paymentReference = "   ")),
                batches = emptyList(),
                entries = emptyList(),
                reconciliations = emptyList()
            )
        }
        assertThrows(IllegalArgumentException::class.java) {
            validateQrisSnapshot(
                sales = listOf(pendingQris.copy(paymentReference = "R".repeat(101))),
                batches = emptyList(),
                entries = emptyList(),
                reconciliations = emptyList()
            )
        }
    }

    @Test
    fun rejectsPendingCashAndUnsupportedPaymentStatuses() {
        assertThrows(IllegalArgumentException::class.java) {
            validateQrisSnapshot(
                sales = listOf(transaction.copy(paymentStatus = "PENDING_VERIFICATION")),
                batches = emptyList(),
                entries = emptyList(),
                reconciliations = emptyList()
            )
        }
        assertThrows(IllegalArgumentException::class.java) {
            validateQrisSnapshot(
                sales = listOf(transaction.copy(paymentStatus = "SETTLED")),
                batches = emptyList(),
                entries = emptyList(),
                reconciliations = emptyList()
            )
        }
    }

    @Test
    fun rejectsPendingQrisWithNonZeroPaidAmountChangeOrConfirmationTimestamp() {
        val validPending = transaction.copy(
            paidRupiah = 0L,
            changeRupiah = 0L,
            paymentMethod = "QRIS_STATIC",
            paymentReference = null,
            paymentConfirmedAtEpochMillis = null,
            paymentStatus = "PENDING_VERIFICATION"
        )
        val invalidPendingVariants = listOf(
            validPending.copy(paidRupiah = 1L),
            validPending.copy(changeRupiah = 1L),
            validPending.copy(paymentConfirmedAtEpochMillis = 300L)
        )

        invalidPendingVariants.forEach { invalidPending ->
            assertThrows(IllegalArgumentException::class.java) {
                validateQrisSnapshot(
                    sales = listOf(invalidPending),
                    batches = emptyList(),
                    entries = emptyList(),
                    reconciliations = emptyList()
                )
            }
        }
    }

    @Test
    fun rejectsPaidQrisWithInvalidAmountChangeOrConfirmationTimestamp() {
        assertThrows(IllegalArgumentException::class.java) {
            validateQrisSnapshot(
                sales = listOf(
                    paidQrisSale().copy(
                        paidRupiah = transaction.totalRupiah - 1L,
                        changeRupiah = 0L
                    )
                ),
                batches = emptyList(),
                entries = emptyList(),
                reconciliations = emptyList()
            )
        }
        assertThrows(IllegalArgumentException::class.java) {
            validateQrisSnapshot(
                sales = listOf(paidQrisSale().copy(changeRupiah = 1L)),
                batches = emptyList(),
                entries = emptyList(),
                reconciliations = emptyList()
            )
        }
        assertThrows(IllegalArgumentException::class.java) {
            validateQrisSnapshot(
                sales = listOf(paidQrisSale().copy(paymentConfirmedAtEpochMillis = 199L)),
                batches = emptyList(),
                entries = emptyList(),
                reconciliations = emptyList()
            )
        }
    }

    @Test
    fun acceptsReconciliationTimestampEqualToSaleCreationTimestamp() {
        val sale = paidQrisSale().copy(
            createdAtEpochMillis = 300L,
            paymentConfirmedAtEpochMillis = 300L
        )

        validateQrisSnapshot(
            sales = listOf(sale),
            batches = listOf(qrisBatch()),
            entries = listOf(qrisEntry(providerTransactionDateEpochMillis = 300L)),
            reconciliations = listOf(qrisReconciliation(reconciledAtEpochMillis = 300L))
        )
    }

    @Test
    fun acceptsManualVerificationOnlyForManualBatchAndRejectsMethodMismatch() {
        val manualBatch = qrisBatch(sourceType = "MANUAL")
        val entry = qrisEntry()
        val sale = paidQrisSale()
        val manualReconciliation = qrisReconciliation(
            verificationMethod = QrisVerificationMethods.MANUAL_STATEMENT_ENTRY
        )
        validateQrisSnapshot(
            sales = listOf(sale),
            batches = listOf(manualBatch),
            entries = listOf(entry),
            reconciliations = listOf(manualReconciliation)
        )

        assertThrows(IllegalArgumentException::class.java) {
            validateQrisSnapshot(
                sales = listOf(sale),
                batches = listOf(manualBatch),
                entries = listOf(entry),
                reconciliations = listOf(
                    qrisReconciliation(verificationMethod = "CSV_STATEMENT_REVIEW")
                )
            )
        }
        assertThrows(IllegalArgumentException::class.java) {
            validateQrisSnapshot(
                sales = listOf(sale),
                batches = listOf(qrisBatch()),
                entries = listOf(entry),
                reconciliations = listOf(
                    qrisReconciliation(
                        verificationMethod = QrisVerificationMethods.MANUAL_STATEMENT_ENTRY
                    )
                )
            )
        }
        assertThrows(IllegalArgumentException::class.java) {
            validateQrisSnapshot(
                sales = listOf(sale),
                batches = listOf(qrisBatch()),
                entries = listOf(entry),
                reconciliations = listOf(qrisReconciliation(verificationMethod = "   "))
            )
        }
    }

    @Test
    fun rejectsDuplicateQrisIdentifiersAndProviderReferencesInMerchantScope() {
        assertThrows(IllegalArgumentException::class.java) {
            validateQrisSnapshot(
                batches = listOf(qrisBatch(), qrisBatch()),
                entries = emptyList(),
                reconciliations = emptyList()
            )
        }
        assertThrows(IllegalArgumentException::class.java) {
            validateQrisSnapshot(
                batches = listOf(qrisBatch(totalEntries = 2)),
                entries = listOf(qrisEntry(), qrisEntry()),
                reconciliations = emptyList()
            )
        }
        assertThrows(IllegalArgumentException::class.java) {
            validateQrisSnapshot(
                batches = listOf(qrisBatch(totalEntries = 2)),
                entries = listOf(qrisEntry(), qrisEntry(id = 21L)),
                reconciliations = emptyList()
            )
        }
        assertThrows(IllegalArgumentException::class.java) {
            val reconciliation = qrisReconciliation()
            validateQrisSnapshot(
                batches = listOf(qrisBatch()),
                entries = listOf(qrisEntry()),
                reconciliations = listOf(reconciliation, reconciliation)
            )
        }
    }

    @Test
    fun rejectsReconciliationsWithMissingOrReusedSaleAndStatementReferences() {
        assertThrows(IllegalArgumentException::class.java) {
            validateQrisSnapshot(
                batches = listOf(qrisBatch()),
                entries = listOf(qrisEntry()),
                reconciliations = listOf(qrisReconciliation(posTransactionId = 999L))
            )
        }
        assertThrows(IllegalArgumentException::class.java) {
            validateQrisSnapshot(
                batches = listOf(qrisBatch()),
                entries = listOf(qrisEntry()),
                reconciliations = listOf(qrisReconciliation(statementEntryId = 999L))
            )
        }

        val firstSale = paidQrisSale()
        val secondSale = paidQrisSale(id = 2L)
        assertThrows(IllegalArgumentException::class.java) {
            validateQrisSnapshot(
                sales = listOf(firstSale, secondSale),
                batches = listOf(qrisBatch()),
                entries = listOf(qrisEntry()),
                reconciliations = listOf(
                    qrisReconciliation(),
                    qrisReconciliation(id = 31L, posTransactionId = secondSale.id)
                )
            )
        }

        val secondBatch = qrisBatch(id = 11L, provider = "BNI")
        val secondEntry = qrisEntry(id = 21L, batchId = secondBatch.id, provider = "BNI")
        assertThrows(IllegalArgumentException::class.java) {
            validateQrisSnapshot(
                sales = listOf(firstSale),
                batches = listOf(qrisBatch(), secondBatch),
                entries = listOf(qrisEntry(), secondEntry),
                reconciliations = listOf(
                    qrisReconciliation(),
                    qrisReconciliation(id = 31L, statementEntryId = secondEntry.id)
                )
            )
        }
    }

    @Test
    fun rejectsReconciliationForCashPendingOrNonSuccessfulStatementEvidence() {
        val batch = qrisBatch()
        val entry = qrisEntry()
        val reconciliation = qrisReconciliation()

        assertThrows(IllegalArgumentException::class.java) {
            validateQrisSnapshot(
                sales = listOf(transaction),
                batches = listOf(batch),
                entries = listOf(entry),
                reconciliations = listOf(reconciliation)
            )
        }
        assertThrows(IllegalArgumentException::class.java) {
            validateQrisSnapshot(
                sales = listOf(
                    transaction.copy(
                        paidRupiah = 0L,
                        changeRupiah = 0L,
                        paymentMethod = "QRIS_STATIC",
                        paymentReference = null,
                        paymentConfirmedAtEpochMillis = null,
                        paymentStatus = "PENDING_VERIFICATION"
                    )
                ),
                batches = listOf(batch),
                entries = listOf(entry),
                reconciliations = listOf(reconciliation)
            )
        }
        assertThrows(IllegalArgumentException::class.java) {
            validateQrisSnapshot(
                batches = listOf(batch),
                entries = listOf(qrisEntry(providerTransactionStatus = "REVERSED")),
                reconciliations = listOf(reconciliation)
            )
        }
        assertThrows(IllegalArgumentException::class.java) {
            validateQrisSnapshot(
                batches = listOf(batch),
                entries = listOf(qrisEntry(currencyCode = "USD")),
                reconciliations = listOf(reconciliation)
            )
        }
        assertThrows(IllegalArgumentException::class.java) {
            validateQrisSnapshot(
                batches = listOf(batch),
                entries = listOf(qrisEntry(amountRupiah = transaction.totalRupiah + 1L)),
                reconciliations = listOf(reconciliation)
            )
        }
        assertThrows(IllegalArgumentException::class.java) {
            validateQrisSnapshot(
                batches = listOf(batch),
                entries = listOf(qrisEntry(providerTransactionDateEpochMillis = 0L)),
                reconciliations = listOf(reconciliation)
            )
        }
        assertThrows(IllegalArgumentException::class.java) {
            validateQrisSnapshot(
                batches = listOf(batch),
                entries = listOf(qrisEntry()),
                reconciliations = listOf(qrisReconciliation(reconciledAtEpochMillis = 199L))
            )
        }
    }

    private fun validateQrisSnapshot(
        sales: List<SalesTransactionEntity> = listOf(paidQrisSale()),
        batches: List<QrisStatementBatchEntity>,
        entries: List<QrisStatementEntryEntity>,
        reconciliations: List<QrisReconciliationEntity>
    ) {
        PosBackupValidator.validate(
            profile = profile,
            categories = listOf(category),
            products = listOf(product),
            transactions = sales,
            items = sales.mapIndexed { index, sale ->
                item.copy(id = index + 1L, transactionId = sale.id)
            },
            qrisStatementBatches = batches,
            qrisStatementEntries = entries,
            qrisReconciliations = reconciliations
        )
    }

    private fun paidQrisSale(
        id: Long = transaction.id,
        paymentReference: String = "QRIS-REF-001"
    ) = transaction.copy(
        id = id,
        transactionNumber = if (id == transaction.id) {
            transaction.transactionNumber
        } else {
            "${transaction.transactionNumber}-$id"
        },
        paidRupiah = transaction.totalRupiah,
        changeRupiah = 0L,
        paymentMethod = "QRIS_STATIC",
        paymentReference = paymentReference,
        paymentConfirmedAtEpochMillis = 300L,
        paymentStatus = "PAID"
    )

    private fun qrisBatch(
        id: Long = 10L,
        provider: String = "SAMPLE_PROVIDER",
        sourceType: String = "CSV",
        totalEntries: Int = 1
    ) = QrisStatementBatchEntity(
        id = id,
        provider = provider,
        sourceType = sourceType,
        fileName = if (sourceType == "CSV") "statement.csv" else null,
        contentHash = if (sourceType == "CSV") "a".repeat(64) else null,
        importedAtEpochMillis = 150L,
        totalEntries = totalEntries,
        validEntries = totalEntries,
        invalidEntries = 0
    )

    private fun qrisEntry(
        id: Long = 20L,
        batchId: Long = 10L,
        provider: String = "SAMPLE_PROVIDER",
        reference: String = "QRIS-REF-001",
        amountRupiah: Long = transaction.totalRupiah,
        currencyCode: String? = "IDR",
        providerTransactionDateEpochMillis: Long = 250L,
        providerTransactionStatus: String = "SUCCESS"
    ) = QrisStatementEntryEntity(
        id = id,
        batchId = batchId,
        provider = provider,
        providerTransactionReference = reference,
        amountRupiah = amountRupiah,
        currencyCode = currencyCode,
        providerTransactionDateEpochMillis = providerTransactionDateEpochMillis,
        providerTransactionStatus = providerTransactionStatus
    )

    private fun qrisReconciliation(
        id: Long = 30L,
        posTransactionId: Long = transaction.id,
        statementEntryId: Long = 20L,
        verificationMethod: String = "CSV_STATEMENT_REVIEW",
        reconciledAtEpochMillis: Long = 300L
    ) = QrisReconciliationEntity(
        id = id,
        posTransactionId = posTransactionId,
        statementEntryId = statementEntryId,
        verificationMethod = verificationMethod,
        reconciledAtEpochMillis = reconciledAtEpochMillis
    )

}
