package id.berkahtigaputeri.basicpos.data.repository

import android.database.sqlite.SQLiteConstraintException
import androidx.room.withTransaction
import id.berkahtigaputeri.basicpos.BuildConfig
import id.berkahtigaputeri.basicpos.data.local.BerkahPosDatabase
import id.berkahtigaputeri.basicpos.data.local.dao.QrisReconciliationHistoryProjection
import id.berkahtigaputeri.basicpos.data.local.entity.CategoryEntity
import id.berkahtigaputeri.basicpos.data.local.entity.ProductEntity
import id.berkahtigaputeri.basicpos.data.local.entity.SalesTransactionEntity
import id.berkahtigaputeri.basicpos.data.local.entity.StoreProfileEntity
import id.berkahtigaputeri.basicpos.data.local.entity.TransactionItemEntity
import id.berkahtigaputeri.basicpos.data.local.dao.ProfitLossProjection
import id.berkahtigaputeri.basicpos.data.local.entity.InventoryPurchaseEntity
import id.berkahtigaputeri.basicpos.data.local.entity.InventoryPurchaseItemEntity
import id.berkahtigaputeri.basicpos.data.local.entity.OperatingExpenseEntity
import id.berkahtigaputeri.basicpos.data.local.entity.InventoryAdjustmentEntity
import id.berkahtigaputeri.basicpos.data.local.entity.SalesReturnEntity
import id.berkahtigaputeri.basicpos.data.local.entity.SalesReturnItemEntity
import id.berkahtigaputeri.basicpos.data.local.entity.QrisReconciliationEntity
import id.berkahtigaputeri.basicpos.data.local.entity.QrisStatementBatchEntity
import id.berkahtigaputeri.basicpos.data.local.entity.QrisStatementEntryEntity
import id.berkahtigaputeri.basicpos.domain.model.InventoryCostingCalculator
import id.berkahtigaputeri.basicpos.domain.model.PurchaseRequest
import id.berkahtigaputeri.basicpos.domain.model.PurchaseRecord
import id.berkahtigaputeri.basicpos.domain.model.OperatingExpense
import id.berkahtigaputeri.basicpos.domain.model.StockLossRequest
import id.berkahtigaputeri.basicpos.domain.model.SalesReturnRequest
import id.berkahtigaputeri.basicpos.domain.model.ProfitLossPeriod
import id.berkahtigaputeri.basicpos.domain.model.ProfitLossSummary
import id.berkahtigaputeri.basicpos.domain.model.ProfitLossExpenseRow
import id.berkahtigaputeri.basicpos.domain.model.Category
import id.berkahtigaputeri.basicpos.domain.model.CheckoutRequest
import id.berkahtigaputeri.basicpos.domain.model.CheckoutCalculator
import id.berkahtigaputeri.basicpos.domain.model.CheckoutLineAmount
import id.berkahtigaputeri.basicpos.domain.model.DashboardSummary
import id.berkahtigaputeri.basicpos.domain.model.Product
import id.berkahtigaputeri.basicpos.domain.model.PaymentMethod
import id.berkahtigaputeri.basicpos.domain.model.PaymentStatus
import id.berkahtigaputeri.basicpos.domain.model.QrisCandidateMatchResult
import id.berkahtigaputeri.basicpos.domain.model.QrisManualStatementEntryRequest
import id.berkahtigaputeri.basicpos.domain.model.QrisMerchantInformation
import id.berkahtigaputeri.basicpos.domain.model.QrisProviderTransaction
import id.berkahtigaputeri.basicpos.domain.model.QrisProviderTransactionStatus
import id.berkahtigaputeri.basicpos.domain.model.QrisReconciliation
import id.berkahtigaputeri.basicpos.domain.model.QrisReconciliationResult
import id.berkahtigaputeri.basicpos.domain.model.QrisReconciliationRules
import id.berkahtigaputeri.basicpos.domain.model.QrisStatementBatch
import id.berkahtigaputeri.basicpos.domain.model.QrisStatementEntry
import id.berkahtigaputeri.basicpos.domain.model.QrisStatementReconciliationState
import id.berkahtigaputeri.basicpos.domain.model.QrisStatementSourceType
import id.berkahtigaputeri.basicpos.domain.model.QrisVerificationMethods
import id.berkahtigaputeri.basicpos.domain.model.SaleItem
import id.berkahtigaputeri.basicpos.domain.model.SaleReceipt
import id.berkahtigaputeri.basicpos.domain.model.SaleSummary
import id.berkahtigaputeri.basicpos.domain.model.SalesDailyAggregate
import id.berkahtigaputeri.basicpos.domain.model.SalesGrowthCalculator
import id.berkahtigaputeri.basicpos.domain.model.SalesGrowthSummary
import id.berkahtigaputeri.basicpos.domain.model.SalesPeriodCalculator
import id.berkahtigaputeri.basicpos.domain.model.SalesPeriodType
import id.berkahtigaputeri.basicpos.domain.model.DailyTurnoverObservation
import id.berkahtigaputeri.basicpos.domain.model.PredictiveCalendar
import id.berkahtigaputeri.basicpos.domain.model.PredictiveCalendarDay
import id.berkahtigaputeri.basicpos.domain.model.PredictiveIntelligenceEngine
import id.berkahtigaputeri.basicpos.domain.model.PredictiveIntelligenceSummary
import id.berkahtigaputeri.basicpos.domain.profit.model.PRODUCT_STOCK_UNIT_BASIS
import id.berkahtigaputeri.basicpos.domain.profit.calculator.OperatingExpenseValidator
import id.berkahtigaputeri.basicpos.domain.profit.model.ProfitOperatingExpenseInput
import id.berkahtigaputeri.basicpos.domain.model.ProductVelocityInput
import id.berkahtigaputeri.basicpos.domain.model.StoreProfile
import id.berkahtigaputeri.basicpos.domain.repository.TransactionHistoryCounts
import id.berkahtigaputeri.basicpos.domain.repository.PosRepository
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.Dispatchers
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.UUID
import java.util.TimeZone
import java.util.concurrent.ConcurrentHashMap

@OptIn(ExperimentalCoroutinesApi::class)
class PosRepositoryImpl(
    private val database: BerkahPosDatabase,
    private val nowProvider: () -> Long = { System.currentTimeMillis() },
    private val timeZoneProvider: () -> TimeZone = { TimeZone.getDefault() }
) : PosRepository {
    private val dao = database.posDao()
    private data class StockLossSubmissionKey(
        val productId: Long,
        val quantity: Long,
        val normalizedNote: String
    )
    private val activeStockLossSubmissions =
        ConcurrentHashMap.newKeySet<StockLossSubmissionKey>()

    override fun observeProducts(query: String): Flow<List<Product>> =
        dao.observeProducts(query.trim()).map { rows -> rows.map(::toDomain) }

    override suspend fun findProductByBarcode(barcode: String): Product? =
        barcode.trim().takeIf(String::isNotEmpty)
            ?.let { dao.getProductByBarcode(it)?.let(::toDomain) }

    override fun observeCategories(): Flow<List<Category>> =
        dao.observeCategories().map { rows ->
            rows.map { Category(id = it.id, name = it.name) }
        }

    override fun observeStoreProfile(): Flow<StoreProfile?> =
        dao.observeStoreProfile().map { row -> row?.let(::toDomain) }

    override fun observeRecentTransactions(limit: Int): Flow<List<SaleSummary>> =
        dao.observeRecentTransactions(limit.coerceIn(1, 100)).map { rows -> rows.map(::toDomain) }

    override fun observeTransactions(query: String, limit: Int): Flow<List<SaleSummary>> =
        dao.observeTransactions(query.trim(), limit.coerceAtLeast(1)).map { rows -> rows.map(::toDomain) }

    override fun observeTransactionHistoryCounts(query: String): Flow<TransactionHistoryCounts> =
        dao.observeTransactionHistoryCounts(query.trim()).map { counts ->
            TransactionHistoryCounts(
                totalCount = counts.totalCount,
                paidCount = counts.paidCount,
                pendingCount = counts.pendingCount
            )
        }

    override fun observeLowStockProducts(threshold: Long, limit: Int): Flow<List<Product>> =
        dao.observeLowStockProducts(threshold.coerceAtLeast(0), limit.coerceIn(1, 100))
            .map { rows -> rows.map(::toDomain) }

    override fun observePredictiveIntelligence(): Flow<PredictiveIntelligenceSummary> =
        combine(
            predictiveRefreshClock(),
            dao.observeEarliestTransactionTimestamp()
        ) { now, earliestTimestamp ->
            val timeZone = timeZoneProvider()
            val today = PredictiveCalendar.dayAt(now, timeZone)
            val historyLookbackStart = PredictiveCalendar.shift(today, -365, timeZone)
            val productWindowStart = PredictiveCalendar.shift(
                today,
                -PredictiveIntelligenceEngine.PRODUCT_WINDOW_DAYS,
                timeZone
            )
            PredictiveWindow(
                timeZone = timeZone,
                today = today,
                historyLookbackStart = historyLookbackStart,
                productWindowStart = productWindowStart,
                earliestTimestamp = earliestTimestamp
            )
        }.flatMapLatest { window ->
            combine(
                dao.observeDailyPredictiveSalesBetween(
                    startInclusive = window.historyLookbackStart.startEpochMillis,
                    endExclusive = window.today.startEpochMillis
                ),
                dao.observeProductSalesVelocityBetween(
                    startInclusive = window.productWindowStart.startEpochMillis,
                    endExclusive = window.today.startEpochMillis
                )
            ) { dailyRows, productRows ->
                val firstFullHistoryDay = window.earliestTimestamp?.let { earliest ->
                    PredictiveCalendar.shift(
                        PredictiveCalendar.dayAt(earliest, window.timeZone),
                        1,
                        window.timeZone
                    ).let { firstFull ->
                        if (firstFull.ordinal < window.historyLookbackStart.ordinal) {
                            window.historyLookbackStart
                        } else {
                            firstFull
                        }
                    }
                }
                val historyStart = firstFullHistoryDay
                    ?: window.today
                val dailyByDate = dailyRows.associateBy { it.localDate }
                val dailyHistory = buildList {
                    var day = historyStart
                    while (day.ordinal < window.today.ordinal) {
                        val row = dailyByDate[day.localDate]
                        add(
                            DailyTurnoverObservation(
                                day = day,
                                turnoverRupiah = row?.turnoverRupiah ?: 0L,
                                transactionCount = row?.transactionCount ?: 0L
                            )
                        )
                        day = PredictiveCalendar.shift(day, 1, window.timeZone)
                    }
                }
                val futureDays = (1..PredictiveIntelligenceEngine.FORECAST_HORIZON_DAYS)
                    .map { offset -> PredictiveCalendar.shift(window.today, offset, window.timeZone) }
                val productHistoryCovered = window.earliestTimestamp != null &&
                    window.earliestTimestamp <= window.productWindowStart.startEpochMillis
                val productInputs = productRows.map { row ->
                    ProductVelocityInput(
                        productId = row.productId,
                        productName = row.productName,
                        sku = row.sku,
                        currentStockQuantity = row.currentStockQuantity,
                        unitsSold = row.unitsSold,
                        distinctSalesDates = row.distinctSalesDates,
                        historyCoverageSufficient = productHistoryCovered
                    )
                }

                PredictiveIntelligenceSummary(
                    forecast = PredictiveIntelligenceEngine.forecast(dailyHistory, futureDays),
                    productVelocity = PredictiveIntelligenceEngine.estimateProductSalesVelocity(
                        products = productInputs,
                        calendarDays = PredictiveIntelligenceEngine.PRODUCT_WINDOW_DAYS
                    ),
                    anomalies = PredictiveIntelligenceEngine.detectSalesAnomalies(dailyHistory)
                )
            }
        }.flowOn(Dispatchers.Default)

    /**
     * Predictive observations use complete local calendar days only. A new committed
     * transaction invalidates Room flows; the clock re-evaluates at the next local midnight.
     */
    private fun predictiveRefreshClock(): Flow<Long> = flow {
        while (true) {
            val now = nowProvider()
            emit(now)
            val zone = timeZoneProvider()
            val tomorrow = PredictiveCalendar.shift(
                PredictiveCalendar.dayAt(now, zone),
                1,
                zone
            )
            delay((tomorrow.startEpochMillis - now).coerceAtLeast(1_000L))
        }
    }

    private data class PredictiveWindow(
        val timeZone: TimeZone,
        val today: PredictiveCalendarDay,
        val historyLookbackStart: PredictiveCalendarDay,
        val productWindowStart: PredictiveCalendarDay,
        val earliestTimestamp: Long?
    )

    override fun observeSalesGrowth(periodType: SalesPeriodType): Flow<SalesGrowthSummary> =
        combine(
            salesGrowthClock(),
            dao.observeTransactionCount()
        ) { _, _ ->
            // Rebuild the bounded query using a fresh cutoff whenever a checkout is committed.
            nowProvider()
        }.flatMapLatest { now ->
            val timeZone = timeZoneProvider()
            val windows = SalesPeriodCalculator.buildWindows(
                periodType = periodType,
                nowEpochMillis = now,
                timeZone = timeZone
            )
            val latestWindow = windows.last()
            dao.observeDailySalesGrowthBetween(
                startInclusive = windows.first().comparisonStartEpochMillis,
                endExclusive = latestWindow.selectedEndExclusiveEpochMillis,
                comparisonCutoffEpochMillis = latestWindow.comparisonEndExclusiveEpochMillis
            ).map { rows ->
                SalesGrowthCalculator.buildSummary(
                    periodType = periodType,
                    windows = windows,
                    dailyAggregates = rows.map { row ->
                        SalesDailyAggregate(
                            localDate = row.localDate,
                            cutoffSegment = row.cutoffSegment,
                            salesAmountRupiah = row.salesAmountRupiah,
                            transactionCount = row.transactionCount
                        )
                    },
                    generatedAtEpochMillis = now,
                    timeZone = timeZone
                )
            }
        }


    /**
     * Refreshes partial-period cutoffs at minute boundaries. Transaction-count invalidations
     * also rebuild the bounded query so a newly committed checkout is included immediately.
     */
    private fun salesGrowthClock(): Flow<Long> = flow {
        while (true) {
            val now = nowProvider()
            emit(now)
            val millisIntoMinute = Math.floorMod(now, 60_000L)
            delay((60_000L - millisIntoMinute).coerceIn(1L, 60_000L))
        }
    }

    override fun observeDashboardSummary(lowStockThreshold: Long): Flow<DashboardSummary> {
        val threshold = lowStockThreshold.coerceIn(0L, 1_000_000L)
        return currentLocalDayWindow().flatMapLatest { (start, end) ->
            val salesSummary = combine(
                dao.observeSalesBetween(start, end),
                dao.observeTransactionCountBetween(start, end)
            ) { sales, transactions -> sales to transactions }

            val lowStockSummary = combine(
                dao.observeLowStockCount(threshold),
                dao.observeLowStockProducts(threshold = threshold, limit = 5)
            ) { count, preview -> count to preview }
            val pendingQrisSummary = dao.observePendingQrisSummary()

            combine(
                salesSummary,
                dao.observeProductCount(),
                lowStockSummary,
                pendingQrisSummary,
                dao.observeRecentTransactions(limit = 5)
            ) { sales, productCount, lowStock, pendingQris, recent ->
                DashboardSummary(
                    totalSalesTodayRupiah = sales.first,
                    transactionCountToday = sales.second,
                    productCount = productCount,
                    lowStockThreshold = threshold,
                    lowStockCount = lowStock.first,
                    lowStockProducts = lowStock.second.map(::toDomain),
                    recentTransactions = recent.map(::toDomain),
                    pendingQrisTransactionCount = pendingQris.transactionCount,
                    pendingQrisTotalRupiah = pendingQris.totalRupiah
                )
            }
        }
    }

    private fun currentLocalDayWindow(): Flow<Pair<Long, Long>> = flow {
        while (true) {
            val calendar = Calendar.getInstance()
            calendar.set(Calendar.HOUR_OF_DAY, 0)
            calendar.set(Calendar.MINUTE, 0)
            calendar.set(Calendar.SECOND, 0)
            calendar.set(Calendar.MILLISECOND, 0)
            val start = calendar.timeInMillis
            calendar.add(Calendar.DAY_OF_YEAR, 1)
            val end = calendar.timeInMillis
            emit(start to end)

            // Recreate the aggregate query at the next local midnight.
            delay((end - System.currentTimeMillis()).coerceAtLeast(1_000L))
        }
    }

    override suspend fun saveProduct(product: Product) {
        require(product.name.isNotBlank()) { "Nama produk wajib diisi." }
        require(product.priceRupiah >= 0) { "Harga jual tidak boleh negatif." }
        require(product.stockQuantity >= 0) { "Stok tidak boleh negatif." }
        require(product.inputAverageCostRupiah == null || product.inputAverageCostRupiah >= 0) {
            "Harga Pokok (HPP) tidak boleh negatif."
        }
        val timestamp = nowProvider()
        database.withTransaction {
            val existing = if (product.id > 0L) {
                dao.getProductById(product.id)
                    ?: throw IllegalArgumentException("Produk yang akan diedit tidak ditemukan.")
            } else null
            val inventoryValue = if (existing == null) {
                when {
                    product.stockQuantity == 0L -> 0L
                    product.inputAverageCostRupiah == null -> null
                    else -> Math.multiplyExact(product.stockQuantity, product.inputAverageCostRupiah)
                }
            } else {
                require(product.stockQuantity == existing.stockQuantity) {
                    "Stok tidak dapat diubah melalui form produk. Gunakan menu Pembelian & persediaan."
                }
                val displayedExistingUnitCost = existing.inventoryValueRupiah?.let {
                    InventoryCostingCalculator.averageCost(it, existing.stockQuantity)
                }
                if (
                    !product.currentUnitCostInputChanged ||
                    product.inputAverageCostRupiah == displayedExistingUnitCost
                ) {
                    existing.inventoryValueRupiah
                } else {
                    require(existing.stockQuantity > 0L || product.inputAverageCostRupiah == null) {
                        "HPP hanya dapat ditetapkan jika stok tersedia."
                    }
                    val nextValue = if (existing.stockQuantity == 0L) {
                        existing.inventoryValueRupiah
                    } else {
                        product.inputAverageCostRupiah?.let {
                            Math.multiplyExact(existing.stockQuantity, it)
                        }
                    }
                    if (nextValue != existing.inventoryValueRupiah) {
                        val wasUnknown = existing.inventoryValueRupiah == null && nextValue != null
                        val recordedValueChange = when {
                            wasUnknown -> nextValue
                            existing.inventoryValueRupiah != null && nextValue != null ->
                                Math.subtractExact(
                                    maxOf(nextValue, existing.inventoryValueRupiah),
                                    minOf(nextValue, existing.inventoryValueRupiah)
                                )
                            else -> null
                        }
                        dao.insertInventoryAdjustment(
                            InventoryAdjustmentEntity(
                                productId = existing.id,
                                productNameSnapshot = existing.name,
                                adjustmentType = if (wasUnknown) "COST_BASELINE" else "COST_REVALUATION",
                                quantity = existing.stockQuantity,
                                inventoryValueChangeRupiah = recordedValueChange,
                                financialLossRupiah = null,
                                previousInventoryValueRupiah = existing.inventoryValueRupiah,
                                nextInventoryValueRupiah = nextValue,
                                note = if (wasUnknown) {
                                    "Penetapan HPP untuk saldo stok yang sebelumnya belum diketahui; tidak mengubah HPP transaksi historis"
                                } else if (nextValue == null) {
                                    "HPP sisa persediaan dikosongkan karena nilainya tidak diketahui; transaksi historis tetap"
                                } else {
                                    "Revaluasi HPP sisa persediaan dari total Rp${existing.inventoryValueRupiah} menjadi Rp$nextValue; selisih disimpan sebagai nilai absolut dan bukan biaya operasional"
                                },
                                createdAtEpochMillis = timestamp
                            )
                        )
                    }
                    nextValue
                }
            }
            val entity = ProductEntity(
                id = existing?.id ?: 0L,
                name = product.name.trim(),
                sku = product.sku?.trim()?.takeIf(String::isNotEmpty),
                barcode = product.barcode?.trim()?.takeIf(String::isNotEmpty),
                priceRupiah = product.priceRupiah,
                stockQuantity = existing?.stockQuantity ?: product.stockQuantity,
                categoryId = product.categoryId,
                updatedAtEpochMillis = timestamp,
                inventoryValueRupiah = inventoryValue
            )
            val savedId = dao.upsertProductWithUniqueIdentifiers(entity)
            if (existing == null && product.stockQuantity > 0L) {
                dao.insertInventoryAdjustment(
                    InventoryAdjustmentEntity(
                        productId = savedId,
                        productNameSnapshot = product.name.trim(),
                        adjustmentType = "OPENING",
                        quantity = product.stockQuantity,
                        inventoryValueChangeRupiah = inventoryValue,
                        financialLossRupiah = null,
                        note = "Saldo awal persediaan",
                        createdAtEpochMillis = timestamp,
                        previousInventoryValueRupiah = 0L,
                        nextInventoryValueRupiah = inventoryValue
                    )
                )
            }
        }
    }

    override suspend fun seedSampleProducts() {
        database.withTransaction {
            require(dao.getProductCountOnce() == 0L) {
                "Data contoh hanya dapat ditambahkan saat daftar produk kosong."
            }
            val timestamp = nowProvider()
            val samples = listOf(
                ProductEntity(
                    name = "[CONTOH] Kopi Susu",
                    sku = "CONTOH-001",
                    priceRupiah = 15_000,
                    stockQuantity = 20,
                    updatedAtEpochMillis = timestamp,
                    inventoryValueRupiah = 20L * 9_000L
                ),
                ProductEntity(
                    name = "[CONTOH] Teh Manis",
                    sku = "CONTOH-002",
                    priceRupiah = 8_000,
                    stockQuantity = 25,
                    updatedAtEpochMillis = timestamp,
                    inventoryValueRupiah = 25L * 4_000L
                ),
                ProductEntity(
                    name = "[CONTOH] Roti Bakar",
                    sku = "CONTOH-003",
                    priceRupiah = 18_000,
                    stockQuantity = 12,
                    updatedAtEpochMillis = timestamp,
                    inventoryValueRupiah = 12L * 10_000L
                )
            )
            dao.insertSampleProducts(samples)
            samples.forEach { sample ->
                val inserted = dao.getProductBySku(sample.sku!!)
                    ?: throw IllegalStateException("Produk contoh gagal disimpan.")
                dao.insertInventoryAdjustment(
                    InventoryAdjustmentEntity(
                        productId = inserted.id,
                        productNameSnapshot = inserted.name,
                        adjustmentType = "OPENING",
                        quantity = inserted.stockQuantity,
                        inventoryValueChangeRupiah = inserted.inventoryValueRupiah,
                        financialLossRupiah = null,
                        note = "Saldo awal data contoh",
                        createdAtEpochMillis = timestamp,
                        previousInventoryValueRupiah = 0L,
                        nextInventoryValueRupiah = inserted.inventoryValueRupiah
                    )
                )
            }
        }
    }

    override suspend fun deleteProduct(productId: Long) {
        database.withTransaction {
            val existing = dao.getProductById(productId) ?: return@withTransaction
            require(
                existing.stockQuantity == 0L &&
                    (existing.inventoryValueRupiah == null || existing.inventoryValueRupiah == 0L)
            ) {
                "Produk masih memiliki stok atau nilai persediaan. Habiskan stok atau catat kehilangan persediaan sebelum menghapus produk."
            }
            require(dao.deleteProductIfInventoryEmpty(productId) == 1) {
                "Stok atau nilai persediaan berubah saat produk dihapus. Periksa kembali sebelum mencoba."
            }
        }
    }

    override suspend fun saveCategory(category: Category) {
        val name = category.name.trim()
        require(name.isNotEmpty()) { "Nama kategori wajib diisi." }
        dao.upsertCategory(
            CategoryEntity(
                id = category.id,
                name = name,
                createdAtEpochMillis = System.currentTimeMillis()
            )
        )
    }

    override suspend fun saveStoreProfile(profile: StoreProfile) {
        val storeName = profile.storeName.trim()
        require(storeName.isNotEmpty()) { "Nama toko wajib diisi." }
        dao.upsertStoreProfile(
            StoreProfileEntity(
                id = 1,
                storeName = storeName,
                ownerName = profile.ownerName?.trim()?.takeIf(String::isNotEmpty),
                address = profile.address?.trim()?.takeIf(String::isNotEmpty),
                phoneNumber = profile.phoneNumber?.trim()?.takeIf(String::isNotEmpty),
                receiptFooter = profile.receiptFooter?.trim()?.takeIf(String::isNotEmpty),
                updatedAtEpochMillis = System.currentTimeMillis()
            )
        )
    }

    override suspend fun checkout(request: CheckoutRequest): SaleReceipt {
        require(request.lines.isNotEmpty()) { "Keranjang masih kosong." }
        require(request.discountRupiah >= 0) { "Diskon tidak boleh negatif." }
        require(request.taxRupiah >= 0) { "Pajak tidak boleh negatif." }
        require(request.paidRupiah >= 0) { "Pembayaran tidak boleh negatif." }
        require(request.paymentReference == null || request.paymentReference.length <= 100) {
            "Nomor referensi pembayaran maksimal 100 karakter."
        }

        val pendingQris = request.paymentMethod == PaymentMethod.QRIS_STATIC &&
            request.paymentStatus == PaymentStatus.PENDING_VERIFICATION
        val pendingPersonalQrisTransfer =
            request.paymentMethod == PaymentMethod.PERSONAL_QRIS_TRANSFER &&
                request.paymentStatus == PaymentStatus.PENDING_VERIFICATION
        val pendingQrisPayment = pendingQris || pendingPersonalQrisTransfer
        when (request.paymentMethod) {
            PaymentMethod.CASH -> require(request.paymentStatus == PaymentStatus.PAID) {
                "Pembayaran tunai harus berstatus PAID."
            }
            PaymentMethod.QRIS_STATIC -> if (pendingQris) {
                require(!request.paymentConfirmedByCashier && request.paidRupiah == 0L) {
                    "QRIS pending harus belum dikonfirmasi dan tidak boleh mencatat pembayaran."
                }
                // Keep only a caller-supplied reference; never generate a provider reference for pending QRIS.
            } else {
                require(
                    request.paymentStatus == PaymentStatus.PAID &&
                        request.paymentConfirmedByCashier
                ) {
                    "QRIS tanpa verifikasi hanya boleh dibuat dengan status PENDING_VERIFICATION."
                }
            }
            PaymentMethod.PERSONAL_QRIS_TRANSFER -> require(
                BuildConfig.PERSONAL_QRIS_TRANSFER_TEST_ENABLED &&
                    pendingPersonalQrisTransfer &&
                    !request.paymentConfirmedByCashier &&
                    request.paidRupiah == 0L &&
                    request.paymentReference == null &&
                    request.expectedTotalRupiah != null
            ) {
                "Personal QRIS Transfer hanya tersedia pada build pengujian dan harus disimpan sebagai pending."
            }
        }

        return database.withTransaction {
            val distinctLines = request.lines.groupBy { it.productId }.map { (productId, rows) ->
                val quantity = rows.fold(0L) { total, line ->
                    require(line.quantity > 0L) { "Jumlah item harus lebih dari nol." }
                    Math.addExact(total, line.quantity)
                }
                productId to quantity
            }
            val products = distinctLines.map { (productId, quantity) ->
                val product = dao.getProductById(productId)
                    ?: throw IllegalArgumentException("Produk sudah tidak tersedia.")
                require(product.stockQuantity >= quantity) { "Stok ${product.name} tidak mencukupi." }
                product to quantity
            }
            val receiptProfile = dao.getStoreProfileForBackup()
            val checkoutLines = products.map { (product, quantity) ->
                CheckoutLineAmount(product.priceRupiah, quantity)
            }
            val totals = if (pendingQrisPayment) {
                CheckoutCalculator.calculatePending(
                    lines = checkoutLines,
                    discountRupiah = request.discountRupiah,
                    taxRupiah = request.taxRupiah
                )
            } else {
                CheckoutCalculator.calculate(
                    lines = checkoutLines,
                    discountRupiah = request.discountRupiah,
                    taxRupiah = request.taxRupiah,
                    paidRupiah = request.paidRupiah
                )
            }
            if (request.paymentMethod != PaymentMethod.CASH) {
                require(totals.totalRupiah > 0L) {
                    "Total pembayaran QRIS harus lebih dari nol."
                }
                if (pendingQrisPayment) {
                    require(
                        request.paidRupiah == 0L &&
                            totals.paidRupiah == 0L &&
                            totals.changeRupiah == 0L
                    ) {
                        "QRIS pending harus menyimpan pembayaran dan kembalian nol."
                    }
                } else {
                    require(request.paidRupiah == totals.totalRupiah) {
                        "Pembayaran QRIS harus sesuai dengan total tagihan."
                    }
                }
                if (pendingPersonalQrisTransfer) {
                    require(request.expectedTotalRupiah == totals.totalRupiah) {
                        "Total transaksi berubah setelah QR divalidasi. Pindai QR baru dengan total terbaru."
                    }
                }
            }
            val paymentReference = request.paymentReference
                ?.trim()
                ?.takeIf(String::isNotEmpty)
                ?.takeIf { request.paymentMethod == PaymentMethod.QRIS_STATIC }
            val discountByLine = InventoryCostingCalculator.allocateProportionally(
                request.discountRupiah, totals.lineTotalsRupiah
            )
            val netLineAmounts = totals.lineTotalsRupiah.mapIndexed { index, value ->
                Math.subtractExact(value, discountByLine[index])
            }
            val taxBases = when {
                netLineAmounts.any { it > 0L } -> netLineAmounts
                totals.lineTotalsRupiah.any { it > 0L } -> totals.lineTotalsRupiah
                else -> products.map { it.second }
            }
            val taxByLine = InventoryCostingCalculator.allocateProportionally(request.taxRupiah, taxBases)
            val now = nowProvider()
            val transactionNumber = createTransactionNumber(now)

            val itemRows = products.mapIndexed { index, (product, quantity) ->
                val lineCost = InventoryCostingCalculator.costOfIssue(
                    product.inventoryValueRupiah, product.stockQuantity, quantity
                )
                val nextQuantity = Math.subtractExact(product.stockQuantity, quantity)
                val nextValue = when {
                    lineCost != null -> Math.subtractExact(product.inventoryValueRupiah!!, lineCost)
                    nextQuantity == 0L -> 0L
                    else -> null
                }
                check(dao.updateProductInventory(product.id, nextQuantity, nextValue) == 1) {
                    "Stok ${product.name} berubah. Silakan ulangi checkout."
                }
                TransactionItemEntity(
                    transactionId = 0L,
                    productId = product.id,
                    productNameSnapshot = product.name,
                    skuSnapshot = product.sku,
                    unitPriceRupiah = product.priceRupiah,
                    quantity = quantity,
                    lineTotalRupiah = totals.lineTotalsRupiah[index],
                    lineCostRupiah = lineCost,
                    unitCostRupiah = lineCost?.let { InventoryCostingCalculator.averageCost(it, quantity) },
                    lineDiscountRupiah = discountByLine[index],
                    lineTaxRupiah = taxByLine[index],
                    costingUnitBasisSnapshot = lineCost?.let { PRODUCT_STOCK_UNIT_BASIS }
                )
            }
            val paymentConfirmedAt = if (
                request.paymentMethod == PaymentMethod.QRIS_STATIC && !pendingQris
            ) now else null
            val transactionId = dao.insertTransaction(
                SalesTransactionEntity(
                    transactionNumber = transactionNumber,
                    createdAtEpochMillis = now,
                    subtotalRupiah = totals.subtotalRupiah,
                    discountRupiah = request.discountRupiah,
                    taxRupiah = request.taxRupiah,
                    totalRupiah = totals.totalRupiah,
                    paidRupiah = request.paidRupiah,
                    changeRupiah = totals.changeRupiah,
                    storeNameSnapshot = receiptProfile?.storeName,
                    storeOwnerSnapshot = receiptProfile?.ownerName,
                    storeAddressSnapshot = receiptProfile?.address,
                    storePhoneSnapshot = receiptProfile?.phoneNumber,
                    receiptFooterSnapshot = receiptProfile?.receiptFooter,
                    paymentMethod = request.paymentMethod.storageValue,
                    paymentReference = paymentReference,
                    paymentConfirmedAtEpochMillis = paymentConfirmedAt,
                    paymentStatus = request.paymentStatus.name
                )
            )
            dao.insertTransactionItems(itemRows.map { it.copy(transactionId = transactionId) })
            val receiptItems = dao.getTransactionItems(transactionId).map(::toDomain)
            SaleReceipt(
                sale = SaleSummary(
                    id = transactionId,
                    transactionNumber = transactionNumber,
                    createdAtEpochMillis = now,
                    subtotalRupiah = totals.subtotalRupiah,
                    discountRupiah = request.discountRupiah,
                    taxRupiah = request.taxRupiah,
                    totalRupiah = totals.totalRupiah,
                    paidRupiah = request.paidRupiah,
                    changeRupiah = totals.changeRupiah,
                    paymentMethod = request.paymentMethod,
                    paymentReference = paymentReference,
                    paymentConfirmedAtEpochMillis = paymentConfirmedAt,
                    paymentStatus = request.paymentStatus
                ),
                subtotalRupiah = totals.subtotalRupiah,
                discountRupiah = request.discountRupiah,
                taxRupiah = request.taxRupiah,
                items = receiptItems,
                storeProfileSnapshot = receiptProfile?.let(::toDomain)
            )
        }
    }

    override suspend fun getTransactionItems(transactionId: Long): List<SaleItem> =
        dao.getTransactionItems(transactionId).map(::toDomain)

    override suspend fun getTransactionReceipt(transactionId: Long): SaleReceipt? {
        val transaction = dao.getTransactionById(transactionId) ?: return null
        val items = dao.getTransactionItems(transactionId).map { item ->
            toDomain(item).copy(returnedQuantity = dao.getReturnedQuantity(item.id))
        }
        return SaleReceipt(
            sale = toDomain(transaction),
            subtotalRupiah = transaction.subtotalRupiah,
            discountRupiah = transaction.discountRupiah,
            taxRupiah = transaction.taxRupiah,
            items = items,
            storeProfileSnapshot = toStoreProfileSnapshot(transaction)
        )
    }

    override suspend fun createPendingQrisTransaction(request: CheckoutRequest): SaleReceipt {
        require(
            request.paymentMethod == PaymentMethod.QRIS_STATIC &&
                request.paymentStatus == PaymentStatus.PENDING_VERIFICATION &&
                !request.paymentConfirmedByCashier &&
                request.paidRupiah == 0L
        ) {
            "Pending QRIS checkout must be explicitly selected and must record zero payment."
        }
        return checkout(request)
    }

    override suspend fun createPendingPersonalQrisTransferTransaction(
        request: CheckoutRequest
    ): SaleReceipt {
        require(BuildConfig.PERSONAL_QRIS_TRANSFER_TEST_ENABLED) {
            "Personal QRIS Transfer is disabled in this build."
        }
        require(
            request.paymentMethod == PaymentMethod.PERSONAL_QRIS_TRANSFER &&
                request.paymentStatus == PaymentStatus.PENDING_VERIFICATION &&
                !request.paymentConfirmedByCashier &&
                request.paidRupiah == 0L &&
                request.expectedTotalRupiah != null &&
                request.paymentReference == null
        ) {
            "Personal QRIS Transfer must be explicitly pending with zero recorded payment."
        }
        return checkout(request)
    }

    override suspend fun getPendingPersonalQrisTransferReceipt(
        transactionId: Long
    ): SaleReceipt? {
        if (transactionId <= 0L) return null
        val pending = dao.getPendingPersonalQrisTransferById(transactionId) ?: return null
        val receipt = getTransactionReceipt(transactionId) ?: return null
        return receipt.takeIf {
            it.sale.id == pending.id &&
                it.sale.paymentMethod == PaymentMethod.PERSONAL_QRIS_TRANSFER &&
                it.sale.paymentStatus == PaymentStatus.PENDING_VERIFICATION &&
                it.sale.paidRupiah == 0L &&
                it.sale.changeRupiah == 0L &&
                it.sale.paymentConfirmedAtEpochMillis == null
        }
    }

    override suspend fun confirmPersonalQrisTransferReceived(
        transactionId: Long,
        expectedTotalRupiah: Long,
        confirmedAtEpochMillis: Long
    ) {
        require(transactionId > 0L) {
            "Personal QRIS Transfer transaction ID is invalid."
        }
        require(expectedTotalRupiah > 0L) {
            "Personal QRIS Transfer confirmation amount must be positive."
        }
        require(confirmedAtEpochMillis > 0L) {
            "Personal QRIS Transfer confirmation timestamp is invalid."
        }

        val transaction = dao.getTransactionById(transactionId)
            ?: throw IllegalArgumentException("Personal QRIS Transfer transaction does not exist.")
        require(transaction.paymentMethod == PaymentMethod.PERSONAL_QRIS_TRANSFER.storageValue) {
            "Only PERSONAL_QRIS_TRANSFER transactions can use this confirmation."
        }
        require(transaction.paymentStatus == PaymentStatus.PENDING_VERIFICATION.name) {
            "Personal QRIS Transfer transaction is no longer pending or has already been paid."
        }
        require(transaction.totalRupiah > 0L) {
            "Personal QRIS Transfer transaction amount must be positive."
        }
        require(transaction.totalRupiah == expectedTotalRupiah) {
            "Personal QRIS Transfer amount changed; reopen the transaction before confirming."
        }
        require(
            transaction.paidRupiah == 0L &&
                transaction.changeRupiah == 0L &&
                transaction.paymentConfirmedAtEpochMillis == null &&
                transaction.paymentReference == null
        ) {
            "Pending Personal QRIS Transfer contains unexpected payment or reference data."
        }

        val updatedRows = dao.confirmPendingPersonalQrisTransfer(
            transactionId = transactionId,
            expectedTotalRupiah = expectedTotalRupiah,
            paymentConfirmedAtEpochMillis = confirmedAtEpochMillis
        )
        check(updatedRows == 1) {
            "Personal QRIS Transfer state changed before confirmation; reload the transaction."
        }
    }

    override fun observePendingQrisTransactions(): Flow<List<SaleSummary>> =
        dao.observePendingQrisSales().map { rows -> rows.map(::toDomain) }

    override fun observeQrisStatementBatches(): Flow<List<QrisStatementBatch>> =
        dao.observeQrisStatementBatches().map { rows -> rows.map(::toDomain) }

    override fun observeUnmatchedQrisStatementEntries(): Flow<List<QrisStatementEntry>> =
        dao.observeUnmatchedQrisStatementEntries().map { rows ->
            rows.map { row ->
                toDomain(row, QrisStatementReconciliationState.UNMATCHED)
            }
        }

    override fun observeQrisReconciliationHistory(): Flow<List<QrisReconciliation>> =
        dao.observeQrisReconciliationHistoryWithDetails().map { rows ->
            rows.map(::toDomain)
        }

    override suspend fun createManualQrisStatementEntry(
        request: QrisManualStatementEntryRequest
    ): QrisStatementEntry {
        require(request.attestedAgainstActualStatement) {
            "Manual QRIS entry requires cashier attestation against the actual provider statement."
        }
        val provider = request.provider.trim().uppercase(Locale.ROOT)
        require(provider.isNotEmpty()) { "Statement provider is required." }
        val transaction = request.transaction
        val reference = transaction.providerTransactionReference
            ?.trim()
            ?.takeIf(String::isNotEmpty)
            ?: throw IllegalArgumentException("Provider transaction reference is required.")
        require(transaction.status == QrisProviderTransactionStatus.SUCCESS && !transaction.isReversed) {
            "Manual QRIS entry must refer to a successful, non-reversed statement transaction."
        }
        require(transaction.amountRupiah > 0L) { "Statement amount must be positive." }
        require(transaction.transactionAtEpochMillis != null && transaction.transactionAtEpochMillis > 0L) {
            "Provider transaction date is required."
        }
        val currency = transaction.currency?.trim()?.uppercase(Locale.ROOT)
        require(currency == QrisReconciliationRules.IDR_CURRENCY) {
            "Manual QRIS entry must use IDR."
        }
        require(request.enteredAtEpochMillis > 0L) { "Manual statement entry timestamp is invalid." }

        val merchantId = transaction.merchantInformation?.merchantId
            ?.trim()
            ?.takeIf(String::isNotEmpty)
        val merchantScope = merchantId.orEmpty()
        return database.withTransaction {
            require(
                !dao.hasExistingQrisProviderTransactionReference(
                    provider = provider,
                    merchantScopeKey = merchantScope,
                    providerTransactionReference = reference
                )
            ) {
                "Provider transaction reference already exists for this provider and merchant."
            }
            val batchId = dao.insertQrisStatementBatch(
                QrisStatementBatchEntity(
                    provider = provider,
                    sourceType = QrisStatementSourceType.MANUAL.storageValue,
                    fileName = null,
                    contentHash = null,
                    importedAtEpochMillis = request.enteredAtEpochMillis,
                    importedByLabel = request.enteredByLabel?.trim()?.takeIf(String::isNotEmpty),
                    totalEntries = 1,
                    validEntries = 1,
                    invalidEntries = 0
                )
            )
            val entity = QrisStatementEntryEntity(
                batchId = batchId,
                provider = provider,
                providerTransactionReference = reference,
                rrn = request.rrn?.trim()?.takeIf(String::isNotEmpty),
                merchantId = merchantId,
                merchantScopeKey = merchantScope,
                amountRupiah = transaction.amountRupiah,
                currencyCode = currency,
                providerTransactionDateEpochMillis = transaction.transactionAtEpochMillis,
                providerTransactionStatus = QrisProviderTransactionStatus.SUCCESS.name
            )
            val insertedId = dao.insertQrisStatementEntries(listOf(entity)).single()
            toDomain(entity.copy(id = insertedId))
        }
    }

    override suspend fun findQrisMatchingCandidates(
        statementEntryId: Long,
        maxTimeDifferenceMillis: Long
    ): QrisCandidateMatchResult {
        require(statementEntryId > 0L) { "QRIS statement entry ID is invalid." }
        require(maxTimeDifferenceMillis >= 0L) { "Maximum time difference cannot be negative." }
        val entry = dao.getQrisStatementEntryById(statementEntryId)
            ?: throw IllegalArgumentException("QRIS statement entry does not exist.")
        val providerTransaction = entry.toProviderTransaction()

        val exactReferenceCandidates = dao.getPendingQrisTransactionsByPaymentReference(
            providerTransaction.providerTransactionReference.orEmpty().trim()
        )
        val amountAndTimeCandidates = if (
            providerTransaction.amountRupiah > 0L &&
            providerTransaction.transactionAtEpochMillis != null
        ) {
            val timestamp = providerTransaction.transactionAtEpochMillis
            val startInclusive = if (
                timestamp < Long.MIN_VALUE + maxTimeDifferenceMillis
            ) {
                Long.MIN_VALUE
            } else {
                timestamp - maxTimeDifferenceMillis
            }
            val endInclusive = if (
                timestamp > Long.MAX_VALUE - maxTimeDifferenceMillis
            ) {
                Long.MAX_VALUE
            } else {
                timestamp + maxTimeDifferenceMillis
            }
            dao.getPendingQrisTransactionCandidates(
                amountRupiah = providerTransaction.amountRupiah,
                startInclusive = startInclusive,
                endInclusive = endInclusive
            )
        } else {
            emptyList()
        }

        val candidates = (exactReferenceCandidates + amountAndTimeCandidates)
            .distinctBy(SalesTransactionEntity::id)
            .map(::toDomain)
        return QrisReconciliationRules.findCandidates(
            providerTransaction = providerTransaction,
            posTransactions = candidates,
            maxTimeDifferenceMillis = maxTimeDifferenceMillis
        )
    }

    override suspend fun confirmQrisReconciliation(
        posTransactionId: Long,
        statementEntryId: Long,
        expectedMerchantInformation: QrisMerchantInformation?,
        verificationMethod: String,
        reconciledAtEpochMillis: Long,
        reconciledByLabel: String?
    ): QrisReconciliationResult {
        if (posTransactionId <= 0L || statementEntryId <= 0L) {
            return QrisReconciliationResult(
                success = false,
                message = "POS transaction or QRIS statement entry ID is invalid."
            )
        }
        val normalizedMethod = verificationMethod.trim()
        if (normalizedMethod.isEmpty()) {
            return QrisReconciliationResult(
                success = false,
                message = "QRIS verification method is required."
            )
        }
        if (reconciledAtEpochMillis <= 0L) {
            return QrisReconciliationResult(
                success = false,
                message = "QRIS reconciliation timestamp is invalid."
            )
        }
        val sale = dao.getTransactionById(posTransactionId)
            ?: return QrisReconciliationResult(
                success = false,
                message = "POS transaction does not exist."
            )
        if (reconciledAtEpochMillis < sale.createdAtEpochMillis) {
            return QrisReconciliationResult(
                success = false,
                message = "QRIS reconciliation timestamp cannot be earlier than POS transaction time."
            )
        }
        val entry = dao.getQrisStatementEntryById(statementEntryId)
            ?: return QrisReconciliationResult(
                success = false,
                message = "QRIS statement entry does not exist."
            )
        val batch = dao.getQrisStatementBatchById(entry.batchId)
            ?: return QrisReconciliationResult(
                success = false,
                message = "QRIS statement batch does not exist."
            )

        if (dao.isPosTransactionReconciled(posTransactionId)) {
            return QrisReconciliationResult(
                success = false,
                message = "POS transaction has already been reconciled."
            )
        }
        if (dao.isQrisStatementEntryReconciled(statementEntryId)) {
            return QrisReconciliationResult(
                success = false,
                message = "QRIS statement entry has already been reconciled."
            )
        }

        if (sale.paymentMethod != PaymentMethod.QRIS_STATIC.storageValue ||
            sale.paymentStatus != PaymentStatus.PENDING_VERIFICATION.name
        ) {
            return QrisReconciliationResult(
                success = false,
                message = "Only pending QRIS transactions can be reconciled."
            )
        }
        if (
            sale.paidRupiah != 0L ||
            sale.changeRupiah != 0L ||
            sale.paymentConfirmedAtEpochMillis != null
        ) {
            return QrisReconciliationResult(
                success = false,
                message = "Pending QRIS transaction contains payment or confirmation data."
            )
        }

        val isManualEntry = batch.sourceType == QrisStatementSourceType.MANUAL.storageValue
        if (
            (isManualEntry && normalizedMethod != QrisVerificationMethods.MANUAL_STATEMENT_ENTRY) ||
            (!isManualEntry && normalizedMethod == QrisVerificationMethods.MANUAL_STATEMENT_ENTRY)
        ) {
            return QrisReconciliationResult(
                success = false,
                message = if (isManualEntry) {
                    "Manual statement entries must use MANUAL_STATEMENT_ENTRY verification."
                } else {
                    "MANUAL_STATEMENT_ENTRY can only be used for manually attested statement entries."
                }
            )
        }

        val referenceAlreadyUsed = dao.hasOtherQrisProviderTransactionReference(
            provider = entry.provider,
            merchantScopeKey = entry.merchantScopeKey,
            providerTransactionReference = entry.providerTransactionReference,
            statementEntryId = entry.id
        )
        val validation = QrisReconciliationRules.validate(
            providerTransaction = entry.toProviderTransaction(),
            posTransaction = toDomain(sale),
            expectedMerchantInformation = expectedMerchantInformation,
            providerTransactionReferenceAlreadyUsed = referenceAlreadyUsed
        )
        if (!validation.isValid) {
            return QrisReconciliationResult(
                success = false,
                violations = validation.violations,
                warnings = validation.warnings,
                message = "QRIS statement validation failed: ${validation.violations.joinToString()}."
            )
        }

        val reconciliation = QrisReconciliationEntity(
            posTransactionId = posTransactionId,
            statementEntryId = statementEntryId,
            verificationMethod = normalizedMethod,
            reconciledAtEpochMillis = reconciledAtEpochMillis,
            reconciledByLabel = reconciledByLabel?.trim()?.takeIf(String::isNotEmpty)
        )
        return try {
            val reconciliationId = dao.insertQrisReconciliationRecord(
                reconciliation = reconciliation,
                expectedMerchantId = expectedMerchantInformation?.merchantId
                    ?.trim()
                    ?.takeIf(String::isNotEmpty)
            )
            QrisReconciliationResult(
                success = true,
                reconciliationId = reconciliationId,
                warnings = validation.warnings,
                message = "QRIS reconciliation was recorded and the POS transaction is now PAID."
            )
        } catch (error: IllegalArgumentException) {
            QrisReconciliationResult(
                success = false,
                warnings = validation.warnings,
                message = error.message ?: "QRIS reconciliation validation failed."
            )
        } catch (error: IllegalStateException) {
            QrisReconciliationResult(
                success = false,
                warnings = validation.warnings,
                message = error.message ?: "QRIS reconciliation could not be committed."
            )
        } catch (error: SQLiteConstraintException) {
            QrisReconciliationResult(
                success = false,
                warnings = validation.warnings,
                message = "QRIS reconciliation conflicts with an existing sale, statement entry, or provider reference."
            )
        }
    }

    override fun observePurchases(): Flow<List<PurchaseRecord>> =
        dao.observePurchases().map { rows -> rows.map(::toDomain) }

    override suspend fun recordPurchase(request: PurchaseRequest): PurchaseRecord {
        require(request.lines.isNotEmpty()) { "Minimal satu produk harus ada pada pembelian." }
        require(request.additionalCostRupiah >= 0L) { "Biaya perolehan tambahan tidak boleh negatif." }
        require(request.lines.map { it.productId }.toSet().size == request.lines.size) {
            "Satu produk hanya boleh muncul sekali dalam satu dokumen pembelian."
        }
        request.lines.forEach { line ->
            require(line.productId > 0L && line.quantity > 0L && line.unitPurchaseCostRupiah >= 0L) {
                "Produk, kuantitas, atau harga beli tidak valid."
            }
        }
        return database.withTransaction {
            val rows = request.lines.map { line ->
                val product = dao.getProductById(line.productId)
                    ?: throw IllegalArgumentException("Produk pembelian tidak ditemukan.")
                require(product.stockQuantity == 0L || product.inventoryValueRupiah != null) {
                    "Nilai stok lama ${product.name} belum diketahui. Tetapkan modal baseline sebelum mencatat pembelian."
                }
                product to line
            }
            val lineSubtotals = rows.map { (_, line) ->
                Math.multiplyExact(line.unitPurchaseCostRupiah, line.quantity)
            }
            val subtotal = lineSubtotals.fold(0L) { total, value -> Math.addExact(total, value) }
            val acquisitionCostBases = if (lineSubtotals.any { it > 0L }) {
                lineSubtotals
            } else {
                rows.map { (_, line) -> line.quantity }
            }
            val costAllocations = InventoryCostingCalculator.allocateProportionally(
                request.additionalCostRupiah, acquisitionCostBases
            )
            val totalCost = Math.addExact(subtotal, request.additionalCostRupiah)
            val now = nowProvider()
            val number = createReference("PB", now)
            val purchaseId = dao.insertPurchase(
                InventoryPurchaseEntity(
                    purchaseNumber = number,
                    supplierName = request.supplierName?.trim()?.takeIf(String::isNotEmpty),
                    purchasedAtEpochMillis = now,
                    subtotalRupiah = subtotal,
                    additionalCostRupiah = request.additionalCostRupiah,
                    totalCostRupiah = totalCost,
                    note = request.note?.trim()?.takeIf(String::isNotEmpty)
                )
            )
            val items = rows.mapIndexed { index, (product, line) ->
                val landedCost = Math.addExact(lineSubtotals[index], costAllocations[index])
                val nextValue = Math.addExact(product.inventoryValueRupiah ?: 0L, landedCost)
                val nextQuantity = Math.addExact(product.stockQuantity, line.quantity)
                check(dao.updateProductInventory(product.id, nextQuantity, nextValue) == 1) {
                    "Stok ${product.name} berubah saat pembelian diproses."
                }
                InventoryPurchaseItemEntity(
                    purchaseId = purchaseId,
                    productId = product.id,
                    productNameSnapshot = product.name,
                    skuSnapshot = product.sku,
                    quantity = line.quantity,
                    unitPurchaseCostRupiah = line.unitPurchaseCostRupiah,
                    lineSubtotalRupiah = lineSubtotals[index],
                    allocatedAdditionalCostRupiah = costAllocations[index],
                    inventoryValueAfterRupiah = nextValue
                )
            }
            dao.insertPurchaseItems(items)
            PurchaseRecord(
                id = purchaseId,
                purchaseNumber = number,
                supplierName = request.supplierName?.trim()?.takeIf(String::isNotEmpty),
                purchasedAtEpochMillis = now,
                subtotalRupiah = subtotal,
                additionalCostRupiah = request.additionalCostRupiah,
                totalCostRupiah = totalCost,
                note = request.note?.trim()?.takeIf(String::isNotEmpty)
            )
        }
    }

    override suspend fun recordStockLoss(request: StockLossRequest) {
        require(request.productId > 0L && request.quantity > 0L) {
            "Produk dan jumlah kehilangan stok tidak valid."
        }
        val normalizedNote = request.note.trim()
        require(normalizedNote.isNotEmpty()) { "Alasan kehilangan stok wajib diisi." }

        // Suppress a duplicate request only while the matching operation is in flight.
        // Removing the key in finally keeps a later, intentional loss with the same
        // product/quantity/reason valid after the earlier transaction completes or fails.
        val submissionKey = StockLossSubmissionKey(
            productId = request.productId,
            quantity = request.quantity,
            normalizedNote = normalizedNote
        )
        check(activeStockLossSubmissions.add(submissionKey)) {
            "Permintaan kehilangan stok yang sama sedang diproses."
        }

        try {
            database.withTransaction {
                val product = dao.getProductById(request.productId)
                    ?: throw IllegalArgumentException("Produk tidak ditemukan.")
                require(product.stockQuantity >= request.quantity) {
                    "Jumlah kehilangan melebihi stok yang tersedia."
                }
                val lossValue = InventoryCostingCalculator.costOfIssue(
                    product.inventoryValueRupiah, product.stockQuantity, request.quantity
                )
                val nextQuantity = Math.subtractExact(product.stockQuantity, request.quantity)
                val nextValue = when {
                    lossValue != null -> Math.subtractExact(product.inventoryValueRupiah!!, lossValue)
                    nextQuantity == 0L -> 0L
                    else -> null
                }
                check(dao.reduceInventoryForLoss(product.id, request.quantity, nextValue) == 1) {
                    "Stok berubah saat kehilangan persediaan diproses."
                }
                dao.insertInventoryAdjustment(
                    InventoryAdjustmentEntity(
                        productId = product.id,
                        productNameSnapshot = product.name,
                        adjustmentType = "LOSS",
                        quantity = request.quantity,
                        inventoryValueChangeRupiah = lossValue,
                        financialLossRupiah = lossValue,
                        note = normalizedNote,
                        createdAtEpochMillis = nowProvider(),
                        previousInventoryValueRupiah = product.inventoryValueRupiah,
                        nextInventoryValueRupiah = nextValue
                    )
                )
            }
        } finally {
            activeStockLossSubmissions.remove(submissionKey)
        }
    }

    override fun observeProfitLoss(period: ProfitLossPeriod): Flow<ProfitLossSummary> =
        dao.observeProfitLossBetween(
            period.startInclusiveEpochMillis,
            period.endExclusiveEpochMillis
        ).map { it.toDomain(period) }

    override fun observeOperatingExpenses(period: ProfitLossPeriod): Flow<List<ProfitLossExpenseRow>> =
        dao.observeOperatingExpensesBetween(
            period.startInclusiveEpochMillis,
            period.endExclusiveEpochMillis
        ).map { rows ->
            rows.map {
                ProfitLossExpenseRow(
                    id = it.id,
                    category = OperatingExpenseValidator.toDisplayCategory(it.category),
                    description = it.description.orEmpty(),
                    amountRupiah = it.amountRupiah,
                    incurredAtEpochMillis = it.incurredAtEpochMillis,
                    isVoided = it.isVoided
                )
            }
        }

    override suspend fun recordOperatingExpense(expense: OperatingExpense) {
        require(expense.id == 0L) { "Biaya baru tidak boleh menggunakan ID catatan lain." }
        validateOperatingExpense(expense)
        val now = nowProvider()
        dao.insertOperatingExpense(
            OperatingExpenseEntity(
                category = OperatingExpenseValidator.normalizeCategory(expense.category),
                description = expense.description?.trim()?.takeIf(String::isNotEmpty),
                amountRupiah = expense.amountRupiah,
                incurredAtEpochMillis = expense.incurredAtEpochMillis,
                isVoided = false,
                createdAtEpochMillis = now,
                updatedAtEpochMillis = now
            )
        )
    }

    override suspend fun updateOperatingExpense(expense: OperatingExpense) {
        require(expense.id > 0L) { "ID biaya tidak valid untuk perubahan." }
        validateOperatingExpense(expense)
        require(
            dao.updateOperatingExpense(
                expenseId = expense.id,
                category = OperatingExpenseValidator.normalizeCategory(expense.category),
                description = expense.description?.trim()?.takeIf(String::isNotEmpty),
                amountRupiah = expense.amountRupiah,
                incurredAtEpochMillis = expense.incurredAtEpochMillis,
                updatedAtEpochMillis = nowProvider()
            ) == 1
        ) { "Biaya tidak ditemukan atau sudah dihapus." }
    }

    private fun validateOperatingExpense(expense: OperatingExpense) {
        require(expense.incurredAtEpochMillis > 0L) { "Tanggal biaya tidak valid." }
        OperatingExpenseValidator.requireValid(
            ProfitOperatingExpenseInput(
                category = expense.category,
                amountRupiah = expense.amountRupiah,
                description = expense.description
            )
        )
    }

    override suspend fun voidOperatingExpense(expenseId: Long) {
        require(dao.voidOperatingExpense(expenseId, nowProvider()) == 1) {
            "Biaya tidak ditemukan atau sudah dibatalkan."
        }
    }

    override suspend fun returnSaleItems(request: SalesReturnRequest) {
        require(request.sourceTransactionId > 0L && request.lines.isNotEmpty()) {
            "Transaksi asal dan minimal satu item retur wajib dipilih."
        }
        require(request.lines.map { it.sourceTransactionItemId }.toSet().size == request.lines.size) {
            "Item yang sama tidak boleh muncul dua kali dalam satu retur."
        }
        require(request.returnNumber.isNotBlank()) {
            "Nomor permintaan retur wajib diisi."
        }
        database.withTransaction {
            require(!dao.salesReturnNumberExists(request.returnNumber)) {
                "Permintaan retur ini sudah pernah diproses."
            }
            val sale = dao.getTransactionById(request.sourceTransactionId)
                ?: throw IllegalArgumentException("Transaksi asal tidak ditemukan.")
            val sourceItems = dao.getTransactionItems(request.sourceTransactionId)
            require(sale.paymentStatus == PaymentStatus.PAID.name) {
                "Transaksi yang belum dibayar tidak dapat diproses melalui alur retur."
            }
            require(sourceItems.isNotEmpty()) { "Rincian transaksi asal tidak tersedia." }

            val discounts = if (sourceItems.all { it.lineDiscountRupiah != null }) {
                sourceItems.map { it.lineDiscountRupiah!! }
            } else {
                InventoryCostingCalculator.allocateProportionally(
                    sale.discountRupiah, sourceItems.map { it.lineTotalRupiah }
                )
            }
            val netLineAmounts = sourceItems.mapIndexed { index, row ->
                Math.subtractExact(row.lineTotalRupiah, discounts[index])
            }
            val taxBases = when {
                netLineAmounts.any { it > 0L } -> netLineAmounts
                sourceItems.any { it.lineTotalRupiah > 0L } -> sourceItems.map { it.lineTotalRupiah }
                else -> sourceItems.map { it.quantity }
            }
            val taxes = if (sourceItems.all { it.lineTaxRupiah != null }) {
                sourceItems.map { it.lineTaxRupiah!! }
            } else {
                InventoryCostingCalculator.allocateProportionally(sale.taxRupiah, taxBases)
            }
            val byId = sourceItems.mapIndexed { index, row ->
                row.id to Triple(row, netLineAmounts[index], taxes[index])
            }.toMap()

            var salesTotal = 0L
            var taxTotal = 0L
            var costTotal = 0L
            val returnRows = mutableListOf<SalesReturnItemEntity>()

            request.lines.forEach { input ->
                require(input.quantity > 0L) { "Jumlah retur harus lebih dari nol." }
                val (item, lineNetSales, lineTax) = byId[input.sourceTransactionItemId]
                    ?: throw IllegalArgumentException("Item tidak termasuk dalam transaksi asal.")
                val priorReturned = dao.getReturnedQuantity(item.id)
                val nextReturned = Math.addExact(priorReturned, input.quantity)
                require(nextReturned <= item.quantity) {
                    "Jumlah retur ${item.productNameSnapshot} melebihi sisa jumlah yang dapat diretur."
                }
                val cumulativeSales = InventoryCostingCalculator.cumulativeProportion(
                    lineNetSales, nextReturned, item.quantity
                )
                val cumulativeTax = InventoryCostingCalculator.cumulativeProportion(
                    lineTax, nextReturned, item.quantity
                )
                val salesReversal = Math.subtractExact(
                    cumulativeSales, dao.getReturnedSalesReversal(item.id)
                )
                val taxReversal = Math.subtractExact(
                    cumulativeTax, dao.getReturnedTaxReversal(item.id)
                )

                val costReversal: Long? = when {
                    item.lineCostRupiah == null -> {
                        require(!input.restock) {
                            "HPP transaksi lama tidak tercatat. Barang ini tidak dapat direstok otomatis."
                        }
                        null
                    }
                    input.restock -> {
                        val nextRestocked = Math.addExact(
                            dao.getRestockedReturnQuantity(item.id), input.quantity
                        )
                        val cumulativeRestockedCost = InventoryCostingCalculator.cumulativeProportion(
                            item.lineCostRupiah, nextRestocked, item.quantity
                        )
                        Math.subtractExact(
                            cumulativeRestockedCost,
                            dao.getReturnedCostReversal(item.id)
                        )
                    }
                    else -> 0L
                }

                if (input.restock) {
                    require(item.productId != null) {
                        "Produk asal sudah dihapus dan tidak dapat ditambahkan kembali ke stok."
                    }
                    val product = dao.getProductById(item.productId)
                        ?: throw IllegalArgumentException("Produk asal tidak ditemukan.")
                    require(product.inventoryValueRupiah != null || product.stockQuantity == 0L) {
                        "Nilai stok saat ini belum diketahui. Tetapkan modal baseline sebelum restock retur."
                    }
                    val restoredValue = costReversal
                        ?: throw IllegalArgumentException("Nilai modal retur tidak tersedia.")
                    val nextStock = Math.addExact(product.stockQuantity, input.quantity)
                    val nextValue = Math.addExact(product.inventoryValueRupiah ?: 0L, restoredValue)
                    check(dao.updateProductInventory(product.id, nextStock, nextValue) == 1) {
                        "Stok berubah saat retur diproses."
                    }
                    costTotal = Math.addExact(costTotal, restoredValue)
                }

                salesTotal = Math.addExact(salesTotal, salesReversal)
                taxTotal = Math.addExact(taxTotal, taxReversal)
                returnRows += SalesReturnItemEntity(
                    returnId = 0L,
                    sourceTransactionItemId = item.id,
                    productId = item.productId,
                    productNameSnapshot = item.productNameSnapshot,
                    quantity = input.quantity,
                    salesReversalRupiah = salesReversal,
                    taxReversalRupiah = taxReversal,
                    lineCostReversalRupiah = costReversal,
                    restocked = input.restock
                )
            }

            val now = nowProvider()
            val returnId = dao.insertSalesReturn(
                SalesReturnEntity(
                    returnNumber = request.returnNumber,
                    sourceTransactionId = sale.id,
                    createdAtEpochMillis = now,
                    salesReversalRupiah = salesTotal,
                    taxReversalRupiah = taxTotal,
                    refundAmountRupiah = Math.addExact(salesTotal, taxTotal),
                    costReversalRupiah = costTotal,
                    note = request.note?.trim()?.takeIf(String::isNotEmpty)
                )
            )
            dao.insertSalesReturnItems(returnRows.map { it.copy(returnId = returnId) })
        }
    }

    private fun ProfitLossProjection.toDomain(period: ProfitLossPeriod): ProfitLossSummary {
        val netSales = Math.subtractExact(
            Math.subtractExact(grossSalesRupiah, discountRupiah), salesReturnRupiah
        )
        val netHpp = Math.subtractExact(grossHppRupiah, returnCostRupiah)
        val grossProfit = Math.subtractExact(netSales, netHpp)
        val netProfit = Math.subtractExact(
            Math.subtractExact(grossProfit, operatingExpenseRupiah), inventoryLossRupiah
        )
        return ProfitLossSummary(
            period = period,
            grossSalesRupiah = grossSalesRupiah,
            discountRupiah = discountRupiah,
            salesReturnRupiah = salesReturnRupiah,
            netSalesRupiah = netSales,
            costOfGoodsSoldRupiah = netHpp,
            grossProfitRupiah = grossProfit,
            operatingExpenseRupiah = operatingExpenseRupiah,
            inventoryLossRupiah = inventoryLossRupiah,
            netProfitRupiah = netProfit,
            transactionCount = transactionCount,
            unknownCostQuantity = unknownCostQuantity,
            unknownInventoryLossQuantity = unknownInventoryLossQuantity
        )
    }

    private fun toDomain(row: InventoryPurchaseEntity) = PurchaseRecord(
        id = row.id,
        purchaseNumber = row.purchaseNumber,
        supplierName = row.supplierName,
        purchasedAtEpochMillis = row.purchasedAtEpochMillis,
        subtotalRupiah = row.subtotalRupiah,
        additionalCostRupiah = row.additionalCostRupiah,
        totalCostRupiah = row.totalCostRupiah,
        note = row.note
    )

    private fun createReference(prefix: String, epochMillis: Long): String {
        val stamp = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.ROOT).format(Date(epochMillis))
        return "BTP-$prefix-$stamp-${UUID.randomUUID().toString().take(8).uppercase(Locale.ROOT)}"
    }

    private fun toDomain(row: ProductEntity) = Product(
        id = row.id,
        name = row.name,
        sku = row.sku,
        barcode = row.barcode,
        priceRupiah = row.priceRupiah,
        stockQuantity = row.stockQuantity,
        categoryId = row.categoryId,
        inventoryValueRupiah = row.inventoryValueRupiah,
        inputAverageCostRupiah = null
    )

    private fun toDomain(row: StoreProfileEntity) = StoreProfile(
        storeName = row.storeName,
        ownerName = row.ownerName,
        address = row.address,
        phoneNumber = row.phoneNumber,
        receiptFooter = row.receiptFooter
    )

    private fun toStoreProfileSnapshot(row: SalesTransactionEntity): StoreProfile? =
        row.storeNameSnapshot?.let { storeName ->
            StoreProfile(
                storeName = storeName,
                ownerName = row.storeOwnerSnapshot,
                address = row.storeAddressSnapshot,
                phoneNumber = row.storePhoneSnapshot,
                receiptFooter = row.receiptFooterSnapshot
            )
        }

    private fun toDomain(row: QrisStatementBatchEntity) = QrisStatementBatch(
        id = row.id,
        provider = row.provider,
        sourceType = QrisStatementSourceType.entries.firstOrNull {
            it.storageValue == row.sourceType
        } ?: throw IllegalStateException("Unknown QRIS statement batch source: ${row.sourceType}"),
        fileName = row.fileName,
        contentHash = row.contentHash,
        importedAtEpochMillis = row.importedAtEpochMillis,
        importedByLabel = row.importedByLabel,
        totalEntries = row.totalEntries,
        validEntries = row.validEntries,
        invalidEntries = row.invalidEntries
    )

    private fun toDomain(
        row: QrisStatementEntryEntity,
        reconciliationState: QrisStatementReconciliationState =
            QrisStatementReconciliationState.UNMATCHED
    ) = QrisStatementEntry(
        id = row.id,
        batchId = row.batchId,
        provider = row.provider,
        providerTransactionReference = row.providerTransactionReference,
        rrn = row.rrn,
        merchantId = row.merchantId,
        amountRupiah = row.amountRupiah,
        currency = row.currencyCode,
        providerTransactionDateEpochMillis = row.providerTransactionDateEpochMillis,
        providerTransactionStatus = QrisProviderTransactionStatus.entries.firstOrNull {
            it.name == row.providerTransactionStatus
        } ?: QrisProviderTransactionStatus.UNKNOWN,
        originalProviderStatusText = row.originalProviderStatusText,
        reconciliationState = reconciliationState
    )

    private fun toDomain(row: QrisReconciliationHistoryProjection) = QrisReconciliation(
        id = row.reconciliationId,
        posTransactionId = row.posTransactionId,
        statementEntryId = row.statementEntryId,
        verificationMethod = row.verificationMethod,
        reconciledAtEpochMillis = row.reconciledAtEpochMillis,
        reconciledByLabel = row.reconciledByLabel
    )

    private fun QrisStatementEntryEntity.toProviderTransaction() = QrisProviderTransaction(
        providerTransactionReference = providerTransactionReference,
        status = QrisProviderTransactionStatus.entries.firstOrNull {
            it.name == providerTransactionStatus
        } ?: QrisProviderTransactionStatus.UNKNOWN,
        amountRupiah = amountRupiah,
        currency = currencyCode,
        transactionAtEpochMillis = providerTransactionDateEpochMillis,
        merchantInformation = merchantId?.let { QrisMerchantInformation(merchantId = it) },
        isReversed = providerTransactionStatus == QrisProviderTransactionStatus.REVERSED.name
    )

    private fun String.toPaymentStatus(): PaymentStatus =
        PaymentStatus.entries.firstOrNull { it.name == this }
            ?: throw IllegalStateException("Unsupported persisted payment status: $this")

    private fun toDomain(row: SalesTransactionEntity) = SaleSummary(
        id = row.id,
        transactionNumber = row.transactionNumber,
        createdAtEpochMillis = row.createdAtEpochMillis,
        subtotalRupiah = row.subtotalRupiah,
        discountRupiah = row.discountRupiah,
        taxRupiah = row.taxRupiah,
        totalRupiah = row.totalRupiah,
        paidRupiah = row.paidRupiah,
        changeRupiah = row.changeRupiah,
        paymentMethod = PaymentMethod.fromStorage(row.paymentMethod),
        paymentReference = row.paymentReference,
        paymentConfirmedAtEpochMillis = row.paymentConfirmedAtEpochMillis,
        paymentStatus = row.paymentStatus.toPaymentStatus()
    )

    private fun toDomain(row: TransactionItemEntity) = SaleItem(
        productId = row.productId,
        productName = row.productNameSnapshot,
        sku = row.skuSnapshot,
        unitPriceRupiah = row.unitPriceRupiah,
        quantity = row.quantity,
        lineTotalRupiah = row.lineTotalRupiah,
        id = row.id,
        lineCostRupiah = row.lineCostRupiah,
        unitCostRupiah = row.unitCostRupiah,
        lineDiscountRupiah = row.lineDiscountRupiah ?: 0L,
        lineTaxRupiah = row.lineTaxRupiah ?: 0L,
        costingUnitBasisSnapshot = row.costingUnitBasisSnapshot
    )

    private fun createTransactionNumber(epochMillis: Long): String {
        val stamp = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.ROOT).format(Date(epochMillis))
        return "BTP-$stamp-${UUID.randomUUID().toString().take(8).uppercase(Locale.ROOT)}"
    }

    companion object {
        const val DEFAULT_LOW_STOCK_THRESHOLD = 5L
    }
}