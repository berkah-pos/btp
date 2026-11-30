package id.berkahtigaputeri.basicpos.data.demo

import androidx.room.withTransaction
import id.berkahtigaputeri.basicpos.data.local.BerkahPosDatabase
import id.berkahtigaputeri.basicpos.data.local.entity.CategoryEntity
import id.berkahtigaputeri.basicpos.data.local.entity.ProductEntity
import id.berkahtigaputeri.basicpos.data.local.entity.SalesTransactionEntity
import id.berkahtigaputeri.basicpos.data.local.entity.StoreProfileEntity
import id.berkahtigaputeri.basicpos.data.local.entity.TransactionItemEntity
import id.berkahtigaputeri.basicpos.data.local.entity.InventoryAdjustmentEntity
import id.berkahtigaputeri.basicpos.domain.model.InventoryCostingCalculator
import java.util.Calendar
import java.util.Locale
import java.util.TimeZone

/**
 * Deterministic synthetic dataset for the isolated demo database only.
 *
 * It deliberately writes through Room entities and transaction item snapshots so dashboard,
 * sales growth, forecast, stock velocity, anomaly detection, receipt history and checkout all
 * consume one coherent local dataset. No demo row is ever written to the production database.
 */
class DemoDataSeeder(
    private val database: BerkahPosDatabase,
    private val nowProvider: () -> Long = System::currentTimeMillis,
    private val timeZoneProvider: () -> TimeZone = { TimeZone.getDefault() }
) {
    private val dao = database.posDao()

    suspend fun seedIfEmpty() {
        database.withTransaction {
            if (dao.getProductCountOnce() == 0L) {
                seedLocked()
            }
        }
    }

    suspend fun resetAndSeed() {
        database.withTransaction {
            // Clear dependent ledgers before source rows. Demo resets must never retain
            // purchases, expenses, losses, or returns from a previous synthetic session.
            dao.deleteAllSalesReturnItems()
            dao.deleteAllSalesReturns()
            dao.deleteAllPurchaseItems()
            dao.deleteAllPurchases()
            dao.deleteAllOperatingExpenses()
            dao.deleteAllInventoryAdjustments()
            dao.deleteAllTransactionItems()
            dao.deleteAllTransactions()
            dao.deleteAllProducts()
            dao.deleteAllCategories()
            dao.deleteAllStoreProfiles()
            seedLocked()
        }
    }

    private suspend fun seedLocked() {
        val now = nowProvider()
        val zone = timeZoneProvider()
        val today = Calendar.getInstance(zone).apply {
            timeInMillis = now
            set(Calendar.HOUR_OF_DAY, 0)
            set(Calendar.MINUTE, 0)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
        }
        val todayStart = today.timeInMillis
        val products = demoProducts()
        val soldUnits = LongArray(products.size)
        val drafts = mutableListOf<TransactionDraft>()
        var transactionSequence = 0

        // 121 recorded dates produce 120 conservative complete days after the analytics engine
        // excludes the first date (its first transaction is not at midnight), plus today's partial day.
        for (dayOffset in -121 until 0) {
            val day = (today.clone() as Calendar).apply {
                add(Calendar.DAY_OF_YEAR, dayOffset)
            }
            val isAnomalyDay = dayOffset == -8
            val transactionCount = 4 + Math.floorMod(dayOffset + 120, 4) +
                if (isAnomalyDay) 10 else 0

            repeat(transactionCount) { transactionIndex ->
                val timestamp = day.timeInMillis +
                    9L * HOUR_MILLIS +
                    transactionIndex.toLong() * 30L * MINUTE_MILLIS
                val draft = createTransactionDraft(
                    day = day,
                    dayOffset = dayOffset,
                    transactionIndex = transactionIndex,
                    sequence = transactionSequence++,
                    timestamp = timestamp,
                    products = products,
                    soldUnits = soldUnits
                )
                drafts += draft
            }
        }

        repeat(TODAY_TRANSACTION_COUNT) { index ->
            val timestamp = (now - (TODAY_TRANSACTION_COUNT - index).toLong() * MINUTE_MILLIS)
                .coerceAtLeast(todayStart + 1_000L)
            drafts += createTransactionDraft(
                day = today,
                dayOffset = 0,
                transactionIndex = index,
                sequence = transactionSequence++,
                timestamp = timestamp,
                products = products,
                soldUnits = soldUnits
            )
        }

        dao.upsertStoreProfile(
            StoreProfileEntity(
                id = 1,
                storeName = "Toko Demo BERKAH",
                ownerName = "Pemilik Toko Demo",
                address = "Data sintetis untuk demonstrasi",
                phoneNumber = "0800-000-000",
                receiptFooter = "Transaksi demonstrasi — bukan penjualan nyata",
                updatedAtEpochMillis = now
            )
        )

        demoCategories().forEachIndexed { index, name ->
            dao.upsertCategory(
                CategoryEntity(
                    id = (index + 1).toLong(),
                    name = name,
                    createdAtEpochMillis = now
                )
            )
        }

        products.forEachIndexed { index, product ->
            check(soldUnits[index] > 0L) {
                "Setiap produk demo harus memiliki bukti penjualan sintetis."
            }
            dao.upsertProduct(
                ProductEntity(
                    id = (index + 1).toLong(),
                    name = product.name,
                    sku = product.sku,
                    priceRupiah = product.priceRupiah,
                    stockQuantity = DEMO_CURRENT_STOCK[index],
                    categoryId = product.categoryId,
                    updatedAtEpochMillis = now,
                    inventoryValueRupiah = Math.multiplyExact(
                        DEMO_CURRENT_STOCK[index],
                        product.demoCostRupiah
                    )
                )
            )
        }
        products.forEachIndexed { index, product ->
            val stock = DEMO_CURRENT_STOCK[index]
            if (stock > 0L) {
                dao.insertInventoryAdjustment(
                    InventoryAdjustmentEntity(
                        productId = (index + 1).toLong(),
                        productNameSnapshot = product.name,
                        adjustmentType = "OPENING",
                        quantity = stock,
                        inventoryValueChangeRupiah = Math.multiplyExact(stock, product.demoCostRupiah),
                        financialLossRupiah = null,
                        note = "Saldo awal persediaan demo sintetis",
                        createdAtEpochMillis = now
                    )
                )
            }
        }

        drafts.forEach { draft ->
            val transactionId = dao.insertTransaction(
                SalesTransactionEntity(
                    transactionNumber = draft.transactionNumber,
                    createdAtEpochMillis = draft.timestamp,
                    subtotalRupiah = draft.subtotalRupiah,
                    discountRupiah = draft.discountRupiah,
                    taxRupiah = 0L,
                    totalRupiah = draft.totalRupiah,
                    paidRupiah = draft.totalRupiah + DEMO_CHANGE_RUPIAH,
                    changeRupiah = DEMO_CHANGE_RUPIAH,
                    storeNameSnapshot = "Toko Demo BERKAH",
                    storeOwnerSnapshot = "Pemilik Toko Demo",
                    storeAddressSnapshot = "Data sintetis untuk demonstrasi",
                    storePhoneSnapshot = "0800-000-000",
                    receiptFooterSnapshot = "Transaksi demonstrasi — bukan penjualan nyata"
                )
            )
            dao.insertTransactionItems(
                draft.lines.map { line ->
                    val product = products[line.productIndex]
                    TransactionItemEntity(
                        transactionId = transactionId,
                        productId = (line.productIndex + 1).toLong(),
                        productNameSnapshot = product.name,
                        skuSnapshot = product.sku,
                        unitPriceRupiah = product.priceRupiah,
                        quantity = line.quantity,
                        lineTotalRupiah = line.lineTotalRupiah,
                        lineCostRupiah = line.lineCostRupiah,
                        unitCostRupiah = product.demoCostRupiah,
                        lineDiscountRupiah = line.lineDiscountRupiah,
                        lineTaxRupiah = 0L
                    )
                }
            )
        }
    }

    private fun createTransactionDraft(
        day: Calendar,
        dayOffset: Int,
        transactionIndex: Int,
        sequence: Int,
        timestamp: Long,
        products: List<DemoProduct>,
        soldUnits: LongArray
    ): TransactionDraft {
        val lineCount = 2 + Math.floorMod(dayOffset + transactionIndex, 2)
        val lines = buildList {
            repeat(lineCount) { lineIndex ->
                val productIndex = Math.floorMod(
                    (dayOffset + 120) * 7 + transactionIndex * 3 + lineIndex * 5,
                    products.size
                )
                val quantity = (1 + Math.floorMod(
                    dayOffset + transactionIndex * 2 + lineIndex,
                    3
                )).toLong()
                val product = products[productIndex]
                val lineTotal = Math.multiplyExact(product.priceRupiah, quantity)
                soldUnits[productIndex] = Math.addExact(soldUnits[productIndex], quantity)
                add(
                    DemoTransactionLine(
                        productIndex = productIndex,
                        quantity = quantity,
                        lineTotalRupiah = lineTotal,
                        lineCostRupiah = Math.multiplyExact(product.demoCostRupiah, quantity)
                    )
                )
            }
        }

        val subtotal = lines.fold(0L) { total, line ->
            Math.addExact(total, line.lineTotalRupiah)
        }
        val discount = if (sequence % 5 == 0) subtotal / 20L else 0L
        val discountAllocations = InventoryCostingCalculator.allocateProportionally(
            discount,
            lines.map { it.lineTotalRupiah }
        )
        val finalLines = lines.mapIndexed { index, line ->
            line.copy(lineDiscountRupiah = discountAllocations[index])
        }
        val total = subtotal - discount
        val year = day.get(Calendar.YEAR)
        val month = day.get(Calendar.MONTH) + 1
        val date = day.get(Calendar.DAY_OF_MONTH)
        val transactionNumber = String.format(
            Locale.US,
            "DEMO-%04d%02d%02d-%04d",
            year,
            month,
            date,
            sequence + 1
        )

        return TransactionDraft(
            transactionNumber = transactionNumber,
            timestamp = timestamp,
            subtotalRupiah = subtotal,
            discountRupiah = discount,
            totalRupiah = total,
            lines = finalLines
        )
    }

    private fun demoCategories() = listOf(
        "Sembako",
        "Minuman",
        "Makanan",
        "Perawatan",
        "Rumah Tangga",
        "Kebutuhan Harian"
    )

    private fun demoProducts() = listOf(
        DemoProduct("Beras Premium 5 kg", "DEMO-001", 78_000L, 1),
        DemoProduct("Minyak Goreng 1 L", "DEMO-002", 18_500L, 1),
        DemoProduct("Gula Pasir 1 kg", "DEMO-003", 17_000L, 1),
        DemoProduct("Telur Ayam 1 kg", "DEMO-004", 29_000L, 1),
        DemoProduct("Tepung Terigu 1 kg", "DEMO-005", 13_500L, 1),
        DemoProduct("Mi Instan", "DEMO-006", 3_500L, 3),
        DemoProduct("Kopi Sachet", "DEMO-007", 2_500L, 2),
        DemoProduct("Teh Celup", "DEMO-008", 8_500L, 2),
        DemoProduct("Air Mineral 600 ml", "DEMO-009", 4_000L, 2),
        DemoProduct("Susu UHT 1 L", "DEMO-010", 19_500L, 2),
        DemoProduct("Roti Tawar", "DEMO-011", 16_000L, 3),
        DemoProduct("Biskuit Keluarga", "DEMO-012", 12_000L, 3),
        DemoProduct("Sabun Mandi", "DEMO-013", 5_500L, 4),
        DemoProduct("Deterjen 1 kg", "DEMO-014", 21_000L, 5),
        DemoProduct("Pasta Gigi", "DEMO-015", 12_500L, 4),
        DemoProduct("Sampo 170 ml", "DEMO-016", 18_000L, 4),
        DemoProduct("Tisu Wajah", "DEMO-017", 9_000L, 5),
        DemoProduct("Gas LPG 3 kg", "DEMO-018", 22_000L, 6),
        DemoProduct("Kerupuk", "DEMO-019", 7_000L, 3),
        DemoProduct("Cokelat", "DEMO-020", 10_000L, 3),
        DemoProduct("Kecap Manis", "DEMO-021", 14_000L, 1),
        DemoProduct("Sarden Kaleng", "DEMO-022", 16_500L, 1),
        DemoProduct("Pembersih Lantai", "DEMO-023", 15_000L, 5),
        DemoProduct("Air Galon", "DEMO-024", 20_000L, 2)
    )

    private data class DemoProduct(
        val name: String,
        val sku: String,
        val priceRupiah: Long,
        val categoryId: Long
    ) {
        /** Synthetic 65% cost ratio for demo-only records; it is not merchant accounting data. */
        val demoCostRupiah: Long
            get() = Math.multiplyExact(priceRupiah, 65L) / 100L
    }

    private data class DemoTransactionLine(
        val productIndex: Int,
        val quantity: Long,
        val lineTotalRupiah: Long,
        val lineCostRupiah: Long = 0L,
        val lineDiscountRupiah: Long = 0L
    )

    private data class TransactionDraft(
        val transactionNumber: String,
        val timestamp: Long,
        val subtotalRupiah: Long,
        val discountRupiah: Long,
        val totalRupiah: Long,
        val lines: List<DemoTransactionLine>
    )

    private companion object {
        const val TODAY_TRANSACTION_COUNT = 3
        const val MINUTE_MILLIS = 60_000L
        const val HOUR_MILLIS = 60L * MINUTE_MILLIS
        const val DEMO_CHANGE_RUPIAH = 5_000L
        val DEMO_CURRENT_STOCK = listOf(
            0L, 2L, 3L, 4L, 5L, 8L, 12L, 18L, 25L, 30L, 7L, 15L,
            4L, 22L, 9L, 6L, 40L, 2L, 13L, 28L, 5L, 11L, 17L, 35L
        )
    }
}
