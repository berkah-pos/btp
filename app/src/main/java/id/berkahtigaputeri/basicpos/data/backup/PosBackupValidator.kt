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
        qrisBatches: List<QrisStatementBatchEntity> = emptyList(),
        qrisEntries: List<QrisStatementEntryEntity> = emptyList(),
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
        uniqueIds(qrisBatches.map { it.id }, "batch laporan QRIS")
        uniqueIds(qrisEntries.map { it.id }, "entri laporan QRIS")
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
                sale.paymentMethod in setOf("CASH", "QRIS_STATIC") &&
                sale.paymentStatus in setOf("PAID", "PENDING_VERIFICATION") &&
                (sale.paymentReference == null ||
                    (sale.paymentReference.isNotBlank() && sale.paymentReference.length <= 100)) &&
                when (sale.paymentMethod) {
                    "CASH" -> sale.paymentStatus == "PAID" &&
                        sale.paidRupiah >= sale.totalRupiah &&
                        sale.changeRupiah == sale.paidRupiah - sale.totalRupiah &&
                        sale.paymentReference == null &&
                        sale.paymentConfirmedAtEpochMillis == null
                    "QRIS_STATIC" -> when (sale.paymentStatus) {
                        "PENDING_VERIFICATION" -> sale.paidRupiah == 0L &&
                            sale.changeRupiah == 0L &&
                            sale.paymentReference == null &&
                            sale.paymentConfirmedAtEpochMillis == null
                        "PAID" -> sale.paidRupiah == sale.totalRupiah &&
                            sale.changeRupiah == 0L &&
                            sale.paymentConfirmedAtEpochMillis != null &&
                            sale.paymentConfirmedAtEpochMillis >= sale.createdAtEpochMillis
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

        val qrisBatchById = qrisBatches.associateBy { it.id }
        val qrisEntryById = qrisEntries.associateBy { it.id }
        require(qrisBatches.all { batch ->
            batch.provider.isNotBlank() && batch.provider.length <= 100 &&
                batch.sourceType in setOf("CSV", "MANUAL") &&
                batch.fileName.isNotBlank() && batch.fileName.length <= 255 &&
                batch.contentHash.isNotBlank() &&
                batch.importedAtEpochMillis > 0L &&
                batch.totalEntries > 0 && batch.validEntries >= 0 && batch.invalidEntries >= 0 &&
                batch.totalEntries == batch.validEntries + batch.invalidEntries &&
                (batch.statementStartAtEpochMillis == null || batch.statementStartAtEpochMillis > 0L) &&
                (batch.statementEndAtEpochMillis == null || batch.statementEndAtEpochMillis > 0L) &&
                (batch.statementStartAtEpochMillis == null || batch.statementEndAtEpochMillis == null ||
                    batch.statementStartAtEpochMillis <= batch.statementEndAtEpochMillis) &&
                batch.validationStatus in setOf("PENDING", "VALID", "PARTIALLY_VALID", "INVALID") &&
                batch.importStatus in setOf("PENDING", "IMPORTED")
        }) { "Metadata batch laporan QRIS pada cadangan tidak valid." }
        require(qrisBatches.map { it.contentHash }.toSet().size == qrisBatches.size) {
            "Hash batch laporan QRIS ganda pada cadangan."
        }
        require(qrisEntries.all { entry ->
            val parent = qrisBatchById[entry.batchId]
            parent != null && parent.provider == entry.provider &&
                entry.provider.isNotBlank() && entry.providerTransactionReference.isNotBlank() &&
                entry.providerTransactionReference.length <= 100 &&
                (entry.rrn == null || entry.rrn.length <= 100) &&
                (entry.merchantId == null || entry.merchantId.length <= 100) &&
                entry.merchantScopeKey == entry.merchantId.orEmpty() &&
                entry.amountRupiah > 0L && entry.providerTransactionDateEpochMillis > 0L &&
                entry.providerTransactionStatus in setOf("SUCCESS", "FAILED", "PENDING", "REVERSED", "UNKNOWN") &&
                entry.currencyCode == "IDR" &&
                entry.validationStatus in setOf("VALID", "INVALID") &&
                (entry.validationMessage == null || entry.validationMessage.isNotBlank())
        }) { "Entri laporan QRIS pada cadangan tidak valid atau tidak memiliki batch." }
        require(qrisEntries.map {
            "${it.provider}\u0000${it.merchantScopeKey}\u0000${it.providerTransactionReference}"
        }.toSet().size == qrisEntries.size) {
            "Referensi transaksi provider ganda pada cadangan."
        }
        require(qrisEntries.filter { it.rrn != null }.map {
            "${it.provider}\u0000${it.merchantScopeKey}\u0000${it.rrn}"
        }.toSet().size == qrisEntries.count { it.rrn != null }) {
            "RRN provider ganda pada cadangan."
        }
        require(qrisReconciliations.all { reconciliation ->
            val sale = transactions.firstOrNull { it.id == reconciliation.posTransactionId }
            val entry = qrisEntryById[reconciliation.statementEntryId]
            val batch = entry?.let { qrisBatchById[it.batchId] }
            sale != null && entry != null && batch != null &&
                sale.paymentMethod == "QRIS_STATIC" && sale.paymentStatus == "PAID" &&
                sale.totalRupiah == entry.amountRupiah && sale.paidRupiah == sale.totalRupiah &&
                sale.paymentReference == entry.providerTransactionReference &&
                entry.providerTransactionStatus == "SUCCESS" &&
                entry.validationStatus == "VALID" && batch.importStatus == "IMPORTED" &&
                batch.validationStatus != "INVALID" &&
                reconciliation.verificationMethod == (
                    if (batch.sourceType == "MANUAL") {
                        "MANUAL_STATEMENT_ENTRY"
                    } else {
                        "STATEMENT_IMPORT"
                    }
                ) && reconciliation.reconciledAtEpochMillis > 0L
        }) { "Relasi rekonsiliasi QRIS pada cadangan tidak konsisten." }
        require(qrisReconciliations.map { it.posTransactionId }.toSet().size ==
            qrisReconciliations.size &&
            qrisReconciliations.map { it.statementEntryId }.toSet().size == qrisReconciliations.size
        ) { "Transaksi POS atau entri laporan QRIS digunakan lebih dari satu rekonsiliasi." }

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
            row.adjustmentType in setOf("OPENING", "COST_BASELINE", "COST_REVALUATION", "LOSS") &&
                row.productNameSnapshot.isNotBlank() && row.quantity > 0L &&
                row.createdAtEpochMillis > 0L &&
                (row.productId == null || row.productId > 0L) &&
                (row.inventoryValueChangeRupiah == null || row.inventoryValueChangeRupiah >= 0L) &&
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
                it.refundCashRupiah == Math.addExact(it.salesReversalRupiah, it.taxReversalRupiah) &&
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
    }

    private fun uniqueIds(ids: List<Long>, label: String) {
        require(ids.all { it > 0L } && ids.toSet().size == ids.size) {
            "ID $label tidak valid atau ganda."
        }
    }
}
