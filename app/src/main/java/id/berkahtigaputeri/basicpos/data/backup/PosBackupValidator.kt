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
import id.berkahtigaputeri.basicpos.domain.model.QrisStatementSourceType
import id.berkahtigaputeri.basicpos.domain.model.QrisVerificationMethods
import id.berkahtigaputeri.basicpos.domain.profit.model.PRODUCT_STOCK_UNIT_BASIS

/** Validates every record and relationship before Room or DataStore is mutated. */
internal object PosBackupValidator {
    fun validate(
        profile: StoreProfileEntity?,
        categories: List<CategoryEntity>,
        products: List<ProductEntity>,
        transactions: List<SalesTransactionEntity>,
        items: List<TransactionItemEntity>,
        purchases: List<InventoryPurchaseEntity> = emptyList(),
        purchaseItems: List<InventoryPurchaseItemEntity> = emptyList(),
        expenses: List<OperatingExpenseEntity> = emptyList(),
        adjustments: List<InventoryAdjustmentEntity> = emptyList(),
        returns: List<SalesReturnEntity> = emptyList(),
        returnItems: List<SalesReturnItemEntity> = emptyList(),
        qrisStatementBatches: List<QrisStatementBatchEntity> = emptyList(),
        qrisStatementEntries: List<QrisStatementEntryEntity> = emptyList(),
        qrisReconciliations: List<QrisReconciliationEntity> = emptyList()
    ) {
        require(profile == null || (
            profile.id == 1 &&
                profile.storeName.isNotBlank() &&
                profile.updatedAtEpochMillis >= 0
        )) { "Profil toko pada file cadangan tidak valid." }

        uniqueIds(categories.map { it.id }, "kategori")
        uniqueIds(products.map { it.id }, "produk")
        uniqueIds(transactions.map { it.id }, "transaksi")
        uniqueIds(items.map { it.id }, "item transaksi")
        uniqueIds(purchases.map { it.id }, "pembelian")
        uniqueIds(purchaseItems.map { it.id }, "item pembelian")
        uniqueIds(expenses.map { it.id }, "biaya")
        uniqueIds(adjustments.map { it.id }, "penyesuaian persediaan")
        uniqueIds(returns.map { it.id }, "retur")
        uniqueIds(returnItems.map { it.id }, "item retur")
        uniqueIds(qrisStatementBatches.map { it.id }, "batch pernyataan QRIS")
        uniqueIds(qrisStatementEntries.map { it.id }, "entri pernyataan QRIS")
        uniqueIds(qrisReconciliations.map { it.id }, "rekonsiliasi QRIS")

        require(categories.all { it.name.isNotBlank() && it.createdAtEpochMillis >= 0 } &&
            categories.map { it.name.trim() }.toSet().size == categories.size
        ) { "Nama kategori kosong atau ganda." }

        val categoryIds = categories.map { it.id }.toSet()
        require(products.all {
            it.name.isNotBlank() && it.priceRupiah >= 0L && it.stockQuantity >= 0L &&
                (it.inventoryValueRupiah == null || it.inventoryValueRupiah >= 0L) &&
                it.updatedAtEpochMillis >= 0L &&
                (it.categoryId == null || it.categoryId in categoryIds) &&
                (it.sku == null || it.sku.isNotBlank()) &&
                (it.barcode == null || it.barcode.isNotBlank())
        }) { "Data produk atau nilai persediaan tidak valid." }
        require(products.mapNotNull { it.sku?.trim()?.takeIf(String::isNotEmpty) }.toSet().size ==
            products.count { !it.sku.isNullOrBlank() }) { "Terdapat SKU produk ganda." }
        require(products.mapNotNull { it.barcode?.trim()?.takeIf(String::isNotEmpty) }.toSet().size ==
            products.count { !it.barcode.isNullOrBlank() }) { "Terdapat barcode produk ganda." }

        val transactionIds = transactions.map { it.id }.toSet()
        require(transactions.all { sale ->
            sale.transactionNumber.isNotBlank() &&
                sale.createdAtEpochMillis > 0L &&
                sale.subtotalRupiah >= 0L &&
                sale.discountRupiah in 0L..sale.subtotalRupiah &&
                sale.taxRupiah >= 0L &&
                sale.totalRupiah == Math.addExact(
                    Math.subtractExact(sale.subtotalRupiah, sale.discountRupiah),
                    sale.taxRupiah
                ) &&
                sale.paymentMethod in setOf("CASH", "QRIS_STATIC", "PERSONAL_QRIS_TRANSFER") &&
                sale.paymentStatus in setOf("PAID", "PENDING_VERIFICATION") &&
                when (sale.paymentStatus) {
                    "PAID" -> sale.paidRupiah >= sale.totalRupiah &&
                        sale.changeRupiah == sale.paidRupiah - sale.totalRupiah
                    "PENDING_VERIFICATION" -> sale.paymentMethod in
                        setOf("QRIS_STATIC", "PERSONAL_QRIS_TRANSFER") &&
                        sale.paidRupiah == 0L && sale.changeRupiah == 0L &&
                        sale.paymentConfirmedAtEpochMillis == null
                    else -> false
                } &&
                (sale.paymentReference == null ||
                    (sale.paymentReference.isNotBlank() && sale.paymentReference.length <= 100)) &&
                when (sale.paymentMethod) {
                    "CASH" -> sale.paymentStatus == "PAID" &&
                        sale.paymentReference == null &&
                        sale.paymentConfirmedAtEpochMillis == null
                    "QRIS_STATIC" -> when (sale.paymentStatus) {
                        "PAID" -> sale.paidRupiah == sale.totalRupiah &&
                            sale.changeRupiah == 0L &&
                            sale.paymentConfirmedAtEpochMillis != null &&
                            sale.paymentConfirmedAtEpochMillis >= sale.createdAtEpochMillis
                        "PENDING_VERIFICATION" -> sale.paidRupiah == 0L &&
                            sale.changeRupiah == 0L &&
                            sale.paymentConfirmedAtEpochMillis == null
                        else -> false
                    }
                    "PERSONAL_QRIS_TRANSFER" -> when (sale.paymentStatus) {
                        "PAID" -> sale.paidRupiah == sale.totalRupiah &&
                            sale.changeRupiah == 0L &&
                            sale.paymentReference == null &&
                            sale.paymentConfirmedAtEpochMillis != null &&
                            sale.paymentConfirmedAtEpochMillis >= sale.createdAtEpochMillis
                        "PENDING_VERIFICATION" -> sale.paidRupiah == 0L &&
                            sale.changeRupiah == 0L &&
                            sale.paymentReference == null &&
                            sale.paymentConfirmedAtEpochMillis == null
                        else -> false
                    }
                    else -> false
                } &&
                (sale.storeNameSnapshot == null || sale.storeNameSnapshot.isNotBlank()) &&
                (sale.storeNameSnapshot != null ||
                    listOf(
                        sale.storeOwnerSnapshot,
                        sale.storeAddressSnapshot,
                        sale.storePhoneSnapshot,
                        sale.receiptFooterSnapshot
                    ).all { it == null })
        }) { "Nominal atau nomor transaksi pada cadangan tidak valid." }
        require(transactions.map { it.transactionNumber }.toSet().size == transactions.size) {
            "Nomor transaksi ganda pada cadangan."
        }

        require(items.all { item ->
            item.transactionId in transactionIds &&
                (item.productId == null || item.productId > 0L) &&
                item.productNameSnapshot.isNotBlank() &&
                item.unitPriceRupiah >= 0L &&
                item.quantity > 0L &&
                item.lineTotalRupiah == Math.multiplyExact(item.unitPriceRupiah, item.quantity) &&
                (item.lineCostRupiah == null || item.lineCostRupiah >= 0L) &&
                (item.unitCostRupiah == null || item.unitCostRupiah >= 0L) &&
                ((item.lineCostRupiah == null && item.unitCostRupiah == null) ||
                    (item.lineCostRupiah != null && item.unitCostRupiah != null)) &&
                (item.lineDiscountRupiah == null ||
                    item.lineDiscountRupiah in 0L..item.lineTotalRupiah) &&
                (item.lineTaxRupiah == null || item.lineTaxRupiah >= 0L) &&
                (item.costingUnitBasisSnapshot == null ||
                    (item.costingUnitBasisSnapshot == PRODUCT_STOCK_UNIT_BASIS &&
                        item.lineCostRupiah != null)) &&
                (item.skuSnapshot == null || item.skuSnapshot.isNotBlank())
        }) { "Rincian item transaksi tidak valid." }

        val itemTotals = items.groupBy { it.transactionId }.mapValues { (_, rows) ->
            rows.fold(0L) { sum, row -> Math.addExact(sum, row.lineTotalRupiah) }
        }
        require(transactions.all { itemTotals[it.id] == it.subtotalRupiah }) {
            "Subtotal transaksi tidak sama dengan jumlah rincian item."
        }
        require(transactions.all { sale ->
            val saleItems = items.filter { it.transactionId == sale.id }
            val allDiscountsAbsent = saleItems.all { it.lineDiscountRupiah == null }
            val allDiscountsPresent = saleItems.all { it.lineDiscountRupiah != null }
            val allTaxesAbsent = saleItems.all { it.lineTaxRupiah == null }
            val allTaxesPresent = saleItems.all { it.lineTaxRupiah != null }
            (allDiscountsAbsent || allDiscountsPresent) &&
                (allTaxesAbsent || allTaxesPresent) &&
                (!allDiscountsPresent || saleItems.fold(0L) { sum, row ->
                    Math.addExact(sum, row.lineDiscountRupiah!!)
                } == sale.discountRupiah) &&
                (!allTaxesPresent || saleItems.fold(0L) { sum, row ->
                    Math.addExact(sum, row.lineTaxRupiah!!)
                } == sale.taxRupiah)
        }) { "Alokasi diskon atau pajak item tidak sama dengan header transaksi." }

        require(purchases.all {
            it.purchaseNumber.isNotBlank() && it.purchasedAtEpochMillis > 0L &&
                it.subtotalRupiah >= 0L && it.additionalCostRupiah >= 0L &&
                it.totalCostRupiah == Math.addExact(it.subtotalRupiah, it.additionalCostRupiah) &&
                (it.supplierName == null || it.supplierName.isNotBlank())
        }) { "Header pembelian tidak valid." }
        require(purchases.map { it.purchaseNumber }.toSet().size == purchases.size) {
            "Nomor pembelian ganda."
        }
        val purchaseIds = purchases.map { it.id }.toSet()
        require(purchaseItems.all {
            it.purchaseId in purchaseIds &&
                (it.productId == null || it.productId > 0L) &&
                it.productNameSnapshot.isNotBlank() &&
                it.quantity > 0L && it.unitPurchaseCostRupiah >= 0L &&
                it.lineSubtotalRupiah == Math.multiplyExact(it.quantity, it.unitPurchaseCostRupiah) &&
                it.allocatedAdditionalCostRupiah >= 0L &&
                it.inventoryValueAfterRupiah >= 0L
        }) { "Rincian pembelian tidak valid." }
        val purchaseTotals = purchaseItems.groupBy { it.purchaseId }.mapValues { (_, rows) ->
            rows.fold(0L) { sum, row -> Math.addExact(sum, row.lineSubtotalRupiah) } to
                rows.fold(0L) { sum, row -> Math.addExact(sum, row.allocatedAdditionalCostRupiah) }
        }
        require(purchases.all { purchase ->
            val totals = purchaseTotals[purchase.id] ?: (0L to 0L)
            totals.first == purchase.subtotalRupiah &&
                totals.second == purchase.additionalCostRupiah
        }) { "Total header pembelian tidak sama dengan rincian item." }

        require(expenses.all {
            it.category.isNotBlank() &&
                (it.description == null || it.description.length <= 500) &&
                it.amountRupiah > 0L && it.incurredAtEpochMillis > 0L &&
                (it.createdAtEpochMillis == null || it.createdAtEpochMillis >= 0L) &&
                (it.updatedAtEpochMillis == null || it.updatedAtEpochMillis >= 0L) &&
                (it.createdAtEpochMillis == null || it.updatedAtEpochMillis == null ||
                    it.updatedAtEpochMillis >= it.createdAtEpochMillis)
        }) { "Catatan biaya operasional tidak valid." }

        require(adjustments.all { row ->
            row.adjustmentType in setOf("OPENING", "STOCK_BASELINE", "COST_BASELINE", "COST_REVALUATION", "LOSS") &&
                row.productNameSnapshot.isNotBlank() && row.quantity > 0L &&
                row.createdAtEpochMillis > 0L &&
                (row.productId == null || row.productId > 0L) &&
                (row.inventoryValueChangeRupiah == null || row.inventoryValueChangeRupiah >= 0L) &&
                (row.previousInventoryValueRupiah == null || row.previousInventoryValueRupiah >= 0L) &&
                (row.nextInventoryValueRupiah == null || row.nextInventoryValueRupiah >= 0L) &&
                (row.financialLossRupiah == null || row.financialLossRupiah >= 0L) &&
                when (row.adjustmentType) {
                    "LOSS" -> row.financialLossRupiah == row.inventoryValueChangeRupiah
                    else -> row.financialLossRupiah == null
                } &&
                (row.note == null || row.note.isNotBlank())
        }) { "Penyesuaian persediaan tidak valid." }

        require(returns.all {
            it.returnNumber.isNotBlank() && it.sourceTransactionId in transactionIds &&
                it.createdAtEpochMillis > 0L && it.salesReversalRupiah >= 0L &&
                it.taxReversalRupiah >= 0L &&
                it.refundAmountRupiah == Math.addExact(it.salesReversalRupiah, it.taxReversalRupiah) &&
                it.costReversalRupiah >= 0L
        }) { "Header retur tidak valid." }
        require(returns.map { it.returnNumber }.toSet().size == returns.size) {
            "Nomor retur ganda."
        }
        val returnIds = returns.map { it.id }.toSet()
        val sourceItems = items.associateBy { it.id }
        val returnById = returns.associateBy { it.id }
        require(returnItems.all { row ->
            val source = sourceItems[row.sourceTransactionItemId]
            row.returnId in returnIds &&
                source != null &&
                returnById[row.returnId]?.sourceTransactionId == source.transactionId &&
                (row.productId == null || row.productId > 0L) &&
                row.productNameSnapshot.isNotBlank() && row.quantity > 0L &&
                row.salesReversalRupiah >= 0L && row.taxReversalRupiah >= 0L &&
                if (row.restocked) {
                    source.lineCostRupiah != null && row.lineCostReversalRupiah != null &&
                        row.lineCostReversalRupiah <= source.lineCostRupiah
                } else {
                    if (source.lineCostRupiah == null) row.lineCostReversalRupiah == null
                    else row.lineCostReversalRupiah == 0L
                }
        }) { "Rincian retur tidak valid." }

        val returnTotals = returnItems.groupBy { it.returnId }.mapValues { (_, rows) ->
            Triple(
                rows.fold(0L) { sum, row -> Math.addExact(sum, row.salesReversalRupiah) },
                rows.fold(0L) { sum, row -> Math.addExact(sum, row.taxReversalRupiah) },
                rows.fold(0L) { sum, row ->
                    Math.addExact(sum, row.lineCostReversalRupiah ?: 0L)
                }
            )
        }
        require(returns.all { header ->
            val totals = returnTotals[header.id] ?: Triple(0L, 0L, 0L)
            totals.first == header.salesReversalRupiah &&
                totals.second == header.taxReversalRupiah &&
                totals.third == header.costReversalRupiah
        }) { "Total header retur tidak sama dengan rincian item." }

        require(returnItems.groupBy { it.sourceTransactionItemId }.all { (sourceId, rows) ->
            val source = sourceItems[sourceId]
            source != null && rows.fold(0L) { sum, row -> Math.addExact(sum, row.quantity) } <= source.quantity
        }) { "Jumlah retur melebihi jumlah barang yang terjual." }

        val batchesById = qrisStatementBatches.associateBy { it.id }
        require(qrisStatementBatches.all { batch ->
            batch.provider.isNotBlank() &&
                batch.sourceType in setOf("CSV", "MANUAL") &&
                batch.importedAtEpochMillis > 0L &&
                batch.totalEntries >= 0 &&
                batch.validEntries >= 0 &&
                batch.invalidEntries >= 0 &&
                batch.validEntries.toLong() + batch.invalidEntries.toLong() <= batch.totalEntries.toLong() &&
                (batch.sourceType != "MANUAL" || batch.contentHash == null) &&
                (batch.sourceType != "CSV" ||
                    batch.contentHash?.matches(Regex("[0-9a-fA-F]{64}")) == true)
        }) { "Metadata batch pernyataan QRIS tidak valid." }
        val csvHashes = qrisStatementBatches
            .filter { it.sourceType == "CSV" }
            .map { it.provider to it.contentHash }
        require(csvHashes.toSet().size == csvHashes.size) {
            "Hash file CSV QRIS ganda untuk provider yang sama."
        }

        val entriesById = qrisStatementEntries.associateBy { it.id }
        require(qrisStatementEntries.all { entry ->
            val batch = batchesById[entry.batchId]
            batch != null &&
                entry.provider == batch.provider &&
                entry.provider.isNotBlank() &&
                entry.providerTransactionReference.isNotBlank() &&
                entry.providerTransactionReference == entry.providerTransactionReference.trim() &&
                entry.merchantScopeKey == entry.merchantId?.trim().orEmpty() &&
                entry.amountRupiah > 0L &&
                entry.providerTransactionDateEpochMillis > 0L &&
                entry.providerTransactionStatus in setOf("SUCCESS", "FAILED", "REVERSED", "UNKNOWN")
        }) { "Entri pernyataan QRIS atau relasi batch tidak valid." }
        val providerReferences = qrisStatementEntries.map {
            Triple(it.provider, it.merchantScopeKey, it.providerTransactionReference)
        }
        require(providerReferences.toSet().size == providerReferences.size) {
            "Referensi transaksi provider QRIS ganda dalam cakupan merchant."
        }

        val transactionsById = transactions.associateBy { it.id }
        require(qrisReconciliations.all { reconciliation ->
            val sale = transactionsById[reconciliation.posTransactionId]
            val entry = entriesById[reconciliation.statementEntryId]
            val batch = entry?.let { batchesById[it.batchId] }
            val isManualVerification =
                reconciliation.verificationMethod == QrisVerificationMethods.MANUAL_STATEMENT_ENTRY
            val verificationMethodMatchesSource = when (batch?.sourceType) {
                QrisStatementSourceType.MANUAL.storageValue -> isManualVerification
                QrisStatementSourceType.CSV.storageValue -> !isManualVerification
                else -> false
            }
            sale != null &&
                entry != null &&
                batch != null &&
                reconciliation.verificationMethod.isNotBlank() &&
                verificationMethodMatchesSource &&
                reconciliation.reconciledAtEpochMillis > 0L &&
                reconciliation.reconciledAtEpochMillis >= sale.createdAtEpochMillis &&
                sale.paymentMethod == "QRIS_STATIC" &&
                sale.paymentStatus == "PAID" &&
                sale.paidRupiah == sale.totalRupiah &&
                sale.changeRupiah == 0L &&
                sale.paymentReference == entry.providerTransactionReference &&
                sale.paymentConfirmedAtEpochMillis == reconciliation.reconciledAtEpochMillis &&
                entry.providerTransactionStatus == "SUCCESS" &&
                entry.currencyCode == "IDR" &&
                entry.amountRupiah == sale.totalRupiah
        }) { "Relasi atau data audit rekonsiliasi QRIS tidak valid." }
        require(qrisReconciliations.map { it.posTransactionId }.toSet().size == qrisReconciliations.size) {
            "Satu transaksi POS tidak boleh direkonsiliasi lebih dari sekali."
        }
        require(qrisReconciliations.map { it.statementEntryId }.toSet().size == qrisReconciliations.size) {
            "Satu entri pernyataan QRIS tidak boleh direkonsiliasi lebih dari sekali."
        }
    }

    private fun uniqueIds(ids: List<Long>, label: String) {
        require(ids.all { it > 0L } && ids.toSet().size == ids.size) {
            "ID $label tidak valid atau ganda."
        }
    }
}
