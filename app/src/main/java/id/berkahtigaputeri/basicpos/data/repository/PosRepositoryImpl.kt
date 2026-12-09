package id.berkahtigaputeri.basicpos.data.repository

import androidx.room.withTransaction
import id.berkahtigaputeri.basicpos.data.local.BerkahPosDatabase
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
import id.berkahtigaputeri.basicpos.domain.model.ProviderTransactionStatus
import id.berkahtigaputeri.basicpos.domain.model.ReconciliationStatus
import id.berkahtigaputeri.basicpos.domain.model.StatementSourceType
import id.berkahtigaputeri.basicpos.domain.model.VerificationMethod
import id.berkahtigaputeri.basicpos.domain.model.QrisReconciliation
import id.berkahtigaputeri.basicpos.domain.model.QrisCandidateMatchType
import id.berkahtigaputeri.basicpos.domain.model.QrisReconciliationCandidate
import id.berkahtigaputeri.basicpos.domain.model.QrisReconciliationResult
import id.berkahtigaputeri.basicpos.domain.model.QrisStatementBatch
import id.berkahtigaputeri.basicpos.domain.model.QrisStatementBatchValidationStatus
import id.berkahtigaputeri.basicpos.domain.model.QrisStatementEntry
import id.berkahtigaputeri.basicpos.domain.model.QrisStatementEntryValidationStatus
import id.berkahtigaputeri.basicpos.domain.model.QrisStatementImportStatus
import id.berkahtigaputeri.basicpos.domain.model.QrisStatementImportResult
import id.berkahtigaputeri.basicpos.domain.model.QrisStatementInvalidEntry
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
import id.berkahtigaputeri.basicpos.domain.repository.PosRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.Dispatchers
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.UUID
import java.util.TimeZone

@OptIn(ExperimentalCoroutinesApi::class)
class PosRepositoryImpl(
    private val database: BerkahPosDatabase,
    private val nowProvider: () -> Long = { System.currentTimeMillis() },
    private val timeZoneProvider: () -> TimeZone = { TimeZone.getDefault() },
    private val configuredQrisMerchantIdProvider: suspend () -> String? = { null }
) : PosRepository {
    private val dao = database.posDao()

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

    override fun observeTransactions(query: String): Flow<List<SaleSummary>> =
        dao.observeTransactions(query.trim()).map { rows -> rows.map(::toDomain) }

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

            combine(
                salesSummary,
                dao.observeProductCount(),
                lowStockSummary,
                dao.observeRecentTransactions(limit = 5)
            ) { sales, productCount, lowStock, recent ->
                DashboardSummary(
                    totalSalesTodayRupiah = sales.first,
                    transactionCountToday = sales.second,
                    productCount = productCount,
                    lowStockThreshold = threshold,
                    lowStockCount = lowStock.first,
                    lowStockProducts = lowStock.second.map(::toDomain),
                    recentTransactions = recent.map(::toDomain)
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
                        createdAtEpochMillis = timestamp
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
                        createdAtEpochMillis = timestamp
                    )
                )
            }
        }
    }

    override suspend fun deleteProduct(productId: Long) {
        val existing = dao.getProductById(productId) ?: return
        dao.deleteProduct(existing)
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

    override suspend fun checkout(request: CheckoutRequest): SaleReceipt =
        persistCheckout(request, allowPendingQris = false)

    override suspend fun createPendingQrisTransaction(request: CheckoutRequest): SaleReceipt {
        require(request.paymentMethod == PaymentMethod.QRIS_STATIC) {
            "Transaksi pending hanya tersedia untuk QRIS."
        }
        require(request.paymentStatus == PaymentStatus.PENDING_VERIFICATION) {
            "Transaksi QRIS pending harus disimpan dengan status PENDING_VERIFICATION."
        }
        require(!request.paymentConfirmedByCashier && request.paidRupiah == 0L) {
            "Transaksi QRIS pending tidak boleh memiliki pembayaran atau konfirmasi kasir."
        }
        return persistCheckout(request, allowPendingQris = true)
    }

    /**
     * One transaction owns stock deduction, sale insertion, immutable item snapshots,
     * and the selected payment status. Normal checkout never creates pending QRIS sales;
     * that transition is available only through createPendingQrisTransaction().
     */
    private suspend fun persistCheckout(
        request: CheckoutRequest,
        allowPendingQris: Boolean
    ): SaleReceipt {
        require(request.lines.isNotEmpty()) { "Keranjang masih kosong." }
        require(request.discountRupiah >= 0) { "Diskon tidak boleh negatif." }
        require(request.taxRupiah >= 0) { "Pajak tidak boleh negatif." }
        require(request.paidRupiah >= 0) { "Pembayaran tidak boleh negatif." }
        require(request.paymentReference == null || request.paymentReference.length <= 100) {
            "Nomor referensi pembayaran maksimal 100 karakter."
        }

        val isPendingQris = request.paymentMethod == PaymentMethod.QRIS_STATIC &&
            request.paymentStatus == PaymentStatus.PENDING_VERIFICATION
        require(!isPendingQris || allowPendingQris) {
            "Gunakan penyimpanan transaksi QRIS pending yang eksplisit."
        }
        require(
            request.paymentMethod != PaymentMethod.QRIS_STATIC ||
                isPendingQris ||
                request.paymentConfirmedByCashier
        ) {
            "Pembayaran QRIS belum dikonfirmasi oleh kasir."
        }
        require(
            !isPendingQris ||
                (!request.paymentConfirmedByCashier &&
                    request.paidRupiah == 0L &&
                    request.paymentReference.isNullOrBlank())
        ) {
            "Transaksi QRIS pending harus belum dibayar dan belum memiliki referensi provider."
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
            val totals = if (isPendingQris) {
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
            require(
                request.paymentMethod != PaymentMethod.QRIS_STATIC ||
                    (totals.totalRupiah > 0L &&
                        if (isPendingQris) {
                            request.paidRupiah == 0L
                        } else {
                            request.paidRupiah == totals.totalRupiah
                        })
            ) {
                "Pembayaran QRIS harus sesuai dengan total tagihan dan lebih dari nol."
            }

            val paymentReference = request.paymentReference
                ?.trim()
                ?.takeIf(String::isNotEmpty)
                ?.takeIf { request.paymentMethod == PaymentMethod.QRIS_STATIC && !isPendingQris }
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
                request.paymentMethod == PaymentMethod.QRIS_STATIC && !isPendingQris
            ) now else null
            val transactionId = dao.insertTransaction(
                SalesTransactionEntity(
                    transactionNumber = transactionNumber,
                    createdAtEpochMillis = now,
                    subtotalRupiah = totals.subtotalRupiah,
                    discountRupiah = request.discountRupiah,
                    taxRupiah = request.taxRupiah,
                    totalRupiah = totals.totalRupiah,
                    paidRupiah = totals.paidRupiah,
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
                    paidRupiah = totals.paidRupiah,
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

    override fun observePendingQrisTransactions(): Flow<List<SaleSummary>> =
        dao.observePendingQrisSales().map { rows -> rows.map(::toDomain) }

    override fun observeImportedQrisStatementBatches(): Flow<List<QrisStatementBatch>> =
        dao.observeAllQrisStatementBatches().map { rows -> rows.map(::toDomain) }

    override suspend fun importQrisStatementBatch(
        batch: QrisStatementBatch,
        entries: List<QrisStatementEntry>
    ): QrisStatementImportResult = database.withTransaction {
        require(batch.id == 0L) { "Batch mutasi baru tidak boleh menggunakan ID yang sudah ada." }
        require(batch.sourceType == StatementSourceType.CSV) {
            "Impor batch hanya menerima mutasi berbasis file; gunakan entri manual untuk pencatatan kasir."
        }
        val provider = batch.provider.trim().uppercase(Locale.ROOT)
        require(provider.isNotEmpty() && provider.length <= 100) {
            "Provider mutasi QRIS wajib diisi dan maksimal 100 karakter."
        }
        val fileName = batch.fileName?.trim().orEmpty()
        require(fileName.isNotEmpty() && fileName.length <= 255) {
            "Nama file mutasi wajib diisi dan maksimal 255 karakter."
        }
        val contentHash = batch.contentHash?.trim()?.lowercase(Locale.ROOT).orEmpty()
        require(contentHash.isNotEmpty()) { "Hash isi mutasi wajib diisi." }
        require(batch.totalEntries > 0 && batch.totalEntries >= entries.size) {
            "Jumlah baris laporan tidak konsisten dengan data transaksi yang diterima."
        }
        require(batch.statementStartAtEpochMillis == null ||
            batch.statementStartAtEpochMillis > 0L) {
            "Awal periode laporan tidak valid."
        }
        require(batch.statementEndAtEpochMillis == null ||
            batch.statementEndAtEpochMillis > 0L) {
            "Akhir periode laporan tidak valid."
        }
        require(
            batch.statementStartAtEpochMillis == null ||
                batch.statementEndAtEpochMillis == null ||
                batch.statementStartAtEpochMillis <= batch.statementEndAtEpochMillis
        ) {
            "Rentang tanggal laporan QRIS tidak valid."
        }
        require(dao.getQrisStatementBatchByContentHash(contentHash) == null) {
            "Mutasi dengan hash isi yang sama sudah pernah diimpor."
        }

        val statementTimestamps = entries.mapNotNull { entry ->
            entry.transactionAtEpochMillis.takeIf { it > 0L }
        }
        val statementStartAt = batch.statementStartAtEpochMillis
            ?: statementTimestamps.minOrNull()
        val statementEndAt = batch.statementEndAtEpochMillis
            ?: statementTimestamps.maxOrNull()
        require(statementStartAt == null || statementEndAt == null ||
            statementStartAt <= statementEndAt) {
            "Rentang tanggal laporan QRIS tidak valid."
        }

        val validRows = mutableListOf<QrisStatementEntryEntity>()
        val invalidRows = mutableListOf<QrisStatementInvalidEntry>()
        val duplicateRows = mutableListOf<QrisStatementEntry>()
        val seenReferences = mutableSetOf<String>()
        val seenRrns = mutableSetOf<String>()

        entries.forEachIndexed { index, input ->
            val reference = input.providerTransactionId.trim()
            val rrn = input.retrievalReferenceNumber?.trim()?.takeIf(String::isNotEmpty)
            val merchantId = input.merchantId?.trim()?.takeIf(String::isNotEmpty)
            val merchantScopeKey = merchantId.orEmpty()
            val currencyCode = input.currencyCode.trim().uppercase(Locale.ROOT)
            val invalidReason = when {
                reference.isEmpty() -> "Referensi transaksi provider wajib diisi."
                reference.length > 100 -> "Referensi transaksi provider melebihi 100 karakter."
                merchantId != null && merchantId.length > 100 -> "ID merchant melebihi 100 karakter."
                rrn?.length?.let { it > 100 } == true -> "RRN melebihi 100 karakter."
                input.amountRupiah <= 0L -> "Nominal mutasi harus lebih besar dari nol."
                currencyCode != "IDR" -> "Mata uang laporan tidak didukung; gunakan IDR."
                input.transactionAtEpochMillis <= 0L -> "Tanggal transaksi provider tidak valid."
                input.validationStatus != QrisStatementEntryValidationStatus.VALID ->
                    input.validationMessage ?: "Baris laporan belum lolos validasi."
                else -> null
            }
            if (invalidReason != null) {
                invalidRows += QrisStatementInvalidEntry(rowNumber = index + 1, reason = invalidReason)
                return@forEachIndexed
            }

            val referenceKey = "$provider\u0000$merchantScopeKey\u0000$reference"
            val rrnKey = rrn?.let { "$provider\u0000$merchantScopeKey\u0000$it" }
            val duplicateReferenceInBatch = !seenReferences.add(referenceKey)
            val duplicateRrnInBatch = rrnKey?.let { !seenRrns.add(it) } ?: false
            val duplicateInDatabase = dao.hasExistingQrisProviderTransactionReference(
                provider = provider,
                merchantScopeKey = merchantScopeKey,
                providerTransactionReference = reference,
                rrn = rrn
            )
            if (duplicateReferenceInBatch || duplicateRrnInBatch || duplicateInDatabase) {
                duplicateRows += input.copy(
                    id = 0L,
                    batchId = 0L,
                    provider = provider,
                    providerTransactionId = reference,
                    retrievalReferenceNumber = rrn,
                    merchantId = merchantId,
                    currencyCode = currencyCode
                )
                return@forEachIndexed
            }

            validRows += QrisStatementEntryEntity(
                batchId = 0L,
                provider = provider,
                providerTransactionReference = reference,
                rrn = rrn,
                merchantId = merchantId,
                merchantScopeKey = merchantScopeKey,
                amountRupiah = input.amountRupiah,
                providerTransactionDateEpochMillis = input.transactionAtEpochMillis,
                providerTransactionStatus = input.providerStatus.name,
                currencyCode = currencyCode,
                validationStatus = QrisStatementEntryValidationStatus.VALID.name,
                validationMessage = null
            )
        }

        // Parser-rejected rows are counted in batch.totalEntries but are not passed as
        // candidate entries. Repository-rejected and duplicate candidates are added here.
        val parserRejectedRows = batch.totalEntries - entries.size
        val totalInvalidEntries = parserRejectedRows + invalidRows.size + duplicateRows.size
        val batchValidationStatus = when {
            totalInvalidEntries == 0 -> QrisStatementBatchValidationStatus.VALID
            validRows.isEmpty() -> QrisStatementBatchValidationStatus.INVALID
            else -> QrisStatementBatchValidationStatus.PARTIALLY_VALID
        }
        val batchId = dao.insertQrisStatementBatch(
            QrisStatementBatchEntity(
                provider = provider,
                sourceType = batch.sourceType.name,
                fileName = fileName,
                contentHash = contentHash,
                importedAtEpochMillis = nowProvider(),
                importedByLabel = batch.importedByLabel?.trim()?.takeIf(String::isNotEmpty),
                totalEntries = batch.totalEntries,
                validEntries = validRows.size,
                invalidEntries = totalInvalidEntries,
                statementStartAtEpochMillis = statementStartAt,
                statementEndAtEpochMillis = statementEndAt,
                validationStatus = batchValidationStatus.name,
                importStatus = QrisStatementImportStatus.IMPORTED.name
            )
        )
        val insertedIds = if (validRows.isEmpty()) {
            emptyList()
        } else {
            dao.insertQrisStatementEntries(validRows.map { it.copy(batchId = batchId) })
        }
        val savedEntries = validRows.mapIndexed { index, entity ->
            toDomain(entity.copy(id = insertedIds[index], batchId = batchId))
        }

        QrisStatementImportResult(
            validEntries = savedEntries,
            invalidEntries = invalidRows,
            duplicateEntries = duplicateRows,
            batch = batch.copy(
                id = batchId,
                provider = provider,
                fileName = fileName,
                contentHash = contentHash,
                validEntries = validRows.size,
                invalidEntries = totalInvalidEntries,
                statementStartAtEpochMillis = statementStartAt,
                statementEndAtEpochMillis = statementEndAt,
                validationStatus = batchValidationStatus,
                importStatus = QrisStatementImportStatus.IMPORTED
            ),
            duplicateReasons = duplicateRows.map {
                "Referensi provider atau RRN sudah pernah digunakan."
            },
            warnings = buildList {
                if (parserRejectedRows > 0) {
                    add("$parserRejectedRows baris ditolak oleh parser sebelum penyimpanan.")
                }
                if (duplicateRows.isNotEmpty()) {
                    add("${duplicateRows.size} baris duplikat referensi/RRN dilewati.")
                }
                if (invalidRows.isNotEmpty()) {
                    add("${invalidRows.size} baris tidak valid dilewati.")
                }
            }
        )
    }

    override suspend fun createManualQrisStatementEntry(
        entry: QrisStatementEntry
    ): QrisStatementEntry = database.withTransaction {
        require(entry.id == 0L) { "Catatan mutasi manual baru tidak boleh menggunakan ID lain." }
        val provider = entry.provider?.trim()?.uppercase(Locale.ROOT).orEmpty()
        val reference = entry.providerTransactionId.trim()
        val rrn = entry.retrievalReferenceNumber?.trim()?.takeIf(String::isNotEmpty)
        val merchantId = entry.merchantId?.trim()?.takeIf(String::isNotEmpty)
        val currencyCode = entry.currencyCode.trim().uppercase(Locale.ROOT)
        require(provider.isNotEmpty() && provider.length <= 100) {
            "Provider QRIS wajib diisi dan maksimal 100 karakter."
        }
        require(reference.isNotEmpty() && reference.length <= 100) {
            "Referensi transaksi provider wajib diisi dan maksimal 100 karakter."
        }
        require(merchantId == null || merchantId.length <= 100) {
            "ID merchant maksimal 100 karakter."
        }
        require(rrn?.length?.let { it <= 100 } != false) {
            "RRN maksimal 100 karakter."
        }
        require(entry.amountRupiah > 0L) { "Nominal mutasi harus lebih besar dari nol." }
        require(currencyCode == "IDR") { "Mata uang laporan tidak didukung; gunakan IDR." }
        require(entry.transactionAtEpochMillis > 0L) { "Tanggal transaksi provider tidak valid." }
        require(entry.validationStatus == QrisStatementEntryValidationStatus.VALID) {
            entry.validationMessage ?: "Catatan mutasi manual belum lolos validasi."
        }

        val merchantScopeKey = merchantId.orEmpty()
        val existing = dao.getQrisStatementEntryByProviderReferenceOrRrn(
            provider = provider,
            merchantScopeKey = merchantScopeKey,
            providerTransactionReference = reference,
            rrn = rrn
        )
        if (existing != null) {
            require(
                existing.providerTransactionReference == reference &&
                    existing.rrn == rrn &&
                    existing.amountRupiah == entry.amountRupiah &&
                    existing.providerTransactionDateEpochMillis == entry.transactionAtEpochMillis &&
                    existing.providerTransactionStatus == entry.providerStatus.name &&
                    existing.currencyCode == currencyCode &&
                    existing.validationStatus == QrisStatementEntryValidationStatus.VALID.name
            ) {
                "Referensi provider atau RRN sudah digunakan untuk data yang berbeda."
            }
            val matched = dao.getQrisReconciliationHistory()
                .any { it.statementEntryId == existing.id }
            return@withTransaction toDomain(existing, matched)
        }

        val fingerprint = listOf(
            provider,
            merchantScopeKey,
            reference,
            rrn.orEmpty(),
            entry.amountRupiah.toString(),
            currencyCode,
            entry.transactionAtEpochMillis.toString(),
            entry.providerStatus.name
        ).joinToString("\u0000")
        val contentHash = sha256Hex(fingerprint)
        require(dao.getQrisStatementBatchByContentHash(contentHash) == null) {
            "Catatan mutasi manual yang sama sudah pernah dibuat."
        }

        val batchId = dao.insertQrisStatementBatch(
            QrisStatementBatchEntity(
                provider = provider,
                sourceType = StatementSourceType.MANUAL.name,
                fileName = "manual-entry",
                contentHash = contentHash,
                importedAtEpochMillis = nowProvider(),
                totalEntries = 1,
                validEntries = 1,
                invalidEntries = 0,
                statementStartAtEpochMillis = entry.transactionAtEpochMillis,
                statementEndAtEpochMillis = entry.transactionAtEpochMillis,
                validationStatus = QrisStatementBatchValidationStatus.VALID.name,
                importStatus = QrisStatementImportStatus.IMPORTED.name
            )
        )
        val entity = QrisStatementEntryEntity(
            batchId = batchId,
            provider = provider,
            providerTransactionReference = reference,
            rrn = rrn,
            merchantId = merchantId,
            merchantScopeKey = merchantScopeKey,
            amountRupiah = entry.amountRupiah,
            providerTransactionDateEpochMillis = entry.transactionAtEpochMillis,
            providerTransactionStatus = entry.providerStatus.name,
            currencyCode = currencyCode,
            validationStatus = QrisStatementEntryValidationStatus.VALID.name,
            validationMessage = null
        )
        val id = dao.insertQrisStatementEntries(listOf(entity)).single()
        toDomain(entity.copy(id = id))
    }

    override fun observeImportedQrisStatementEntries(): Flow<List<QrisStatementEntry>> =
        combine(
            dao.observeAllQrisStatementEntries(),
            dao.observeQrisReconciliationHistory()
        ) { entries, reconciliations ->
            val matchedEntryIds = reconciliations.mapTo(mutableSetOf()) { it.statementEntryId }
            entries.map { entry -> toDomain(entry, entry.id in matchedEntryIds) }
        }

    override suspend fun findMatchingPosTransactionCandidates(
        statementEntry: QrisStatementEntry
    ): List<QrisReconciliationCandidate> {
        require(statementEntry.id > 0L) { "Pilih catatan mutasi yang sudah tersimpan." }
        val entry = dao.getQrisStatementEntryById(statementEntry.id)
            ?: throw IllegalArgumentException("Catatan mutasi QRIS tidak ditemukan.")
        val batch = dao.getQrisStatementBatchById(entry.batchId)
            ?: throw IllegalArgumentException("Batch mutasi QRIS tidak ditemukan.")
        if (
            entry.validationStatus != QrisStatementEntryValidationStatus.VALID.name ||
            entry.currencyCode != "IDR" ||
            batch.importStatus != QrisStatementImportStatus.IMPORTED.name ||
            batch.validationStatus == QrisStatementBatchValidationStatus.INVALID.name
        ) {
            return emptyList()
        }
        if (dao.getQrisReconciliationHistory().any { it.statementEntryId == entry.id }) {
            return emptyList()
        }

        val (startInclusive, endExclusive) = qrisMatchingWindow(
            entry.providerTransactionDateEpochMillis
        )
        val merchantWarning = merchantCompatibilityWarning(entry.merchantId)
        val formatter = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.ROOT).apply {
            timeZone = timeZoneProvider()
        }
        return dao.getPendingQrisTransactionCandidates(
            amountRupiah = entry.amountRupiah,
            startInclusive = startInclusive,
            endExclusive = endExclusive
        ).sortedBy { kotlin.math.abs(it.createdAtEpochMillis - entry.providerTransactionDateEpochMillis) }
            .map { sale ->
                QrisReconciliationCandidate(
                    saleId = sale.id,
                    transactionNumber = sale.transactionNumber,
                    saleAmountRupiah = sale.totalRupiah,
                    saleDate = formatter.format(Date(sale.createdAtEpochMillis)),
                    saleAtEpochMillis = sale.createdAtEpochMillis,
                    matchType = QrisCandidateMatchType.AMOUNT_AND_TIME_SUGGESTION,
                    matchWarnings = buildList {
                        if (providerStatusFromStorage(entry.providerTransactionStatus) != ProviderTransactionStatus.SUCCESS) {
                            add("Status provider bukan SUCCESS; transaksi tidak dapat dikonfirmasi.")
                        }
                        if (merchantWarning != null) add(merchantWarning)
                    }
                )
            }
    }

    override suspend fun confirmQrisReconciliation(
        reconciliation: QrisReconciliation
    ): QrisReconciliationResult {
        return try {
            database.withTransaction {
                val history = dao.getQrisReconciliationHistory()
                val existingForSale = history.firstOrNull {
                    it.posTransactionId == reconciliation.saleId
                }
                val existingForEntry = history.firstOrNull {
                    it.statementEntryId == reconciliation.statementEntryId
                }

                // An exact retry is successful and read-only; either side paired elsewhere fails.
                if (existingForSale != null || existingForEntry != null) {
                    require(
                        existingForSale != null &&
                            existingForEntry != null &&
                            existingForSale.id == existingForEntry.id
                    ) {
                        "Transaksi atau catatan mutasi sudah direkonsiliasi dengan pasangan lain."
                    }
                    val sale = dao.getTransactionById(reconciliation.saleId)
                        ?: throw IllegalArgumentException("Transaksi POS tidak ditemukan.")
                    require(sale.paymentStatus == PaymentStatus.PAID.name) {
                        "Catatan rekonsiliasi sudah ada tetapi status transaksi tidak konsisten."
                    }
                    require(sale.paymentMethod == PaymentMethod.QRIS_STATIC.storageValue) {
                        "Catatan rekonsiliasi terhubung ke transaksi non-QRIS."
                    }
                    require(existingForSale.verificationMethod == reconciliation.verificationMethod.name) {
                        "Metode verifikasi pada permintaan ulang tidak sesuai dengan catatan tersimpan."
                    }
                    val entry = dao.getQrisStatementEntryById(reconciliation.statementEntryId)
                        ?: throw IllegalArgumentException("Catatan mutasi QRIS tidak ditemukan.")
                    require(sale.totalRupiah == entry.amountRupiah) {
                        "Nominal transaksi dan catatan mutasi tidak lagi konsisten."
                    }
                    require(sale.paymentReference == entry.providerTransactionReference) {
                        "Referensi provider pada transaksi tidak sesuai dengan catatan mutasi."
                    }
                    QrisReconciliationResult(
                        success = true,
                        reconciledTransaction = toDomain(sale),
                        verificationMetadata = toDomain(existingForSale)
                    )
                } else {
                    val sale = dao.getTransactionById(reconciliation.saleId)
                        ?: throw IllegalArgumentException("Transaksi POS tidak ditemukan.")
                    require(sale.paymentMethod == PaymentMethod.QRIS_STATIC.storageValue) {
                        "Hanya transaksi QRIS yang dapat direkonsiliasi."
                    }
                    require(sale.paymentStatus == PaymentStatus.PENDING_VERIFICATION.name) {
                        "Transaksi POS bukan lagi berstatus PENDING_VERIFICATION."
                    }

                    val entry = dao.getQrisStatementEntryById(reconciliation.statementEntryId)
                        ?: throw IllegalArgumentException("Catatan mutasi QRIS tidak ditemukan.")
                    require(history.none { it.statementEntryId == entry.id }) {
                        "Catatan mutasi sudah digunakan oleh rekonsiliasi lain."
                    }
                    val batch = dao.getQrisStatementBatchById(entry.batchId)
                        ?: throw IllegalArgumentException("Batch mutasi QRIS tidak ditemukan.")
                    require(batch.provider == entry.provider) {
                        "Provider pada catatan mutasi tidak sesuai dengan batch."
                    }
                    require(batch.importStatus == QrisStatementImportStatus.IMPORTED.name) {
                        "Batch mutasi belum berhasil diimpor."
                    }
                    require(batch.validationStatus != QrisStatementBatchValidationStatus.INVALID.name) {
                        "Batch mutasi tidak memiliki baris yang lolos validasi."
                    }
                    require(entry.validationStatus == QrisStatementEntryValidationStatus.VALID.name) {
                        entry.validationMessage ?: "Catatan mutasi belum lolos validasi."
                    }
                    require(entry.currencyCode == "IDR") {
                        "Mata uang catatan mutasi tidak didukung."
                    }
                    require(
                        providerStatusFromStorage(entry.providerTransactionStatus) ==
                            ProviderTransactionStatus.SUCCESS
                    ) {
                        "Status provider harus SUCCESS sebelum pembayaran dikonfirmasi."
                    }
                    requireMerchantCompatibility(entry.merchantId)
                    require(sale.totalRupiah == entry.amountRupiah) {
                        "Nominal mutasi harus sama persis dengan total transaksi POS."
                    }

                    // The caller-selected sale must still be an eligible pending candidate.
                    val (startInclusive, endExclusive) = qrisMatchingWindow(
                        entry.providerTransactionDateEpochMillis
                    )
                    val eligibleCandidates = dao.getPendingQrisTransactionCandidates(
                        amountRupiah = entry.amountRupiah,
                        startInclusive = startInclusive,
                        endExclusive = endExclusive
                    )
                    require(eligibleCandidates.any { it.id == sale.id }) {
                        "Transaksi yang dipilih bukan kandidat pending yang sesuai nominal dan tanggal."
                    }

                    val sourceType = StatementSourceType.entries.firstOrNull {
                        it.name == batch.sourceType
                    } ?: throw IllegalArgumentException("Sumber batch mutasi tidak dikenal.")
                    val expectedMethod = if (sourceType == StatementSourceType.MANUAL) {
                        VerificationMethod.MANUAL_STATEMENT_ENTRY
                    } else {
                        VerificationMethod.STATEMENT_IMPORT
                    }
                    require(reconciliation.verificationMethod == expectedMethod) {
                        "Metode verifikasi tidak sesuai dengan sumber catatan mutasi."
                    }
                    require(
                        entry.providerTransactionReference.isNotBlank() &&
                            entry.providerTransactionReference.length <= 100
                    ) {
                        "Referensi provider wajib diisi dan maksimal 100 karakter."
                    }

                    val confirmedAt = nowProvider()
                    val record = QrisReconciliationEntity(
                        posTransactionId = sale.id,
                        statementEntryId = entry.id,
                        verificationMethod = reconciliation.verificationMethod.name,
                        reconciledAtEpochMillis = confirmedAt,
                        reconciledByLabel = reconciliation.cashierLabel
                            ?.trim()
                            ?.takeIf(String::isNotEmpty)
                    )
                    // The repository owns all payment-state rules. Both writes run inside
                    // this Room transaction; a failed conditional transition rolls the record back.
                    val recordId = dao.insertQrisReconciliationRecordUnchecked(record)
                    val updatedRows = dao.updatePosQrisPaymentStatusToPaid(
                        transactionId = sale.id,
                        paymentConfirmedAtEpochMillis = confirmedAt,
                        paymentReference = entry.providerTransactionReference
                    )
                    check(updatedRows == 1) {
                        "Pembayaran QRIS berubah sebelum rekonsiliasi dapat diselesaikan."
                    }
                    val updatedSale = dao.getTransactionById(sale.id)
                        ?: throw IllegalStateException("Transaksi POS hilang setelah rekonsiliasi.")
                    QrisReconciliationResult(
                        success = true,
                        reconciledTransaction = toDomain(updatedSale),
                        verificationMetadata = toDomain(record.copy(id = recordId))
                    )
                }
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            QrisReconciliationResult(
                success = false,
                error = error.message ?: "Rekonsiliasi QRIS gagal.",
                validationViolations = listOf(error.message ?: "Rekonsiliasi QRIS gagal."),
                explanatoryMessage = error.message ?: "Rekonsiliasi QRIS gagal."
            )
        }
    }

    override fun observeQrisReconciliationHistory(): Flow<List<QrisReconciliation>> =
        dao.observeQrisReconciliationHistory().map { rows -> rows.map(::toDomain) }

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
        require(request.note.isNotBlank()) { "Alasan kehilangan stok wajib diisi." }
        database.withTransaction {
            val product = dao.getProductById(request.productId)
                ?: throw IllegalArgumentException("Produk tidak ditemukan.")
            require(product.stockQuantity >= request.quantity) { "Jumlah kehilangan melebihi stok yang tersedia." }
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
                    note = request.note.trim(),
                    createdAtEpochMillis = nowProvider()
                )
            )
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
        database.withTransaction {
            val sale = dao.getTransactionById(request.sourceTransactionId)
                ?: throw IllegalArgumentException("Transaksi asal tidak ditemukan.")
            val sourceItems = dao.getTransactionItems(request.sourceTransactionId)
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
                    returnNumber = createReference("RET", now),
                    sourceTransactionId = sale.id,
                    createdAtEpochMillis = now,
                    salesReversalRupiah = salesTotal,
                    taxReversalRupiah = taxTotal,
                    refundCashRupiah = Math.addExact(salesTotal, taxTotal),
                    costReversalRupiah = costTotal,
                    note = request.note?.trim()?.takeIf(String::isNotEmpty)
                )
            )
            dao.insertSalesReturnItems(returnRows.map { it.copy(returnId = returnId) })
        }
    }

    private fun qrisMatchingWindow(timestamp: Long): Pair<Long, Long> {
        val windowMillis = 24L * 60L * 60L * 1_000L
        val startInclusive = if (timestamp > windowMillis) {
            timestamp - windowMillis
        } else {
            0L
        }
        val endInclusive = if (timestamp > Long.MAX_VALUE - windowMillis) {
            Long.MAX_VALUE
        } else {
            timestamp + windowMillis
        }
        val endExclusive = if (endInclusive == Long.MAX_VALUE) {
            Long.MAX_VALUE
        } else {
            endInclusive + 1L
        }
        return startInclusive to endExclusive
    }

    private suspend fun merchantCompatibilityWarning(merchantId: String?): String? {
        val suppliedMerchantId = merchantId?.trim()?.takeIf(String::isNotEmpty) ?: return null
        val configuredMerchantId = configuredQrisMerchantIdProvider()
            ?.trim()
            ?.takeIf(String::isNotEmpty)
            ?: return "ID merchant pada mutasi belum dapat diverifikasi terhadap konfigurasi toko."
        return if (suppliedMerchantId == configuredMerchantId) {
            null
        } else {
            "ID merchant pada mutasi tidak sesuai dengan konfigurasi toko."
        }
    }

    private suspend fun requireMerchantCompatibility(merchantId: String?) {
        val warning = merchantCompatibilityWarning(merchantId)
        require(warning == null) { warning ?: "ID merchant tidak valid." }
    }

    private fun sha256Hex(value: String): String {
        val digest = MessageDigest.getInstance("SHA-256")
            .digest(value.toByteArray(StandardCharsets.UTF_8))
        val hex = "0123456789abcdef"
        return buildString(digest.size * 2) {
            digest.forEach { byte ->
                val unsigned = byte.toInt() and 0xff
                append(hex[unsigned ushr 4])
                append(hex[unsigned and 0x0f])
            }
        }
    }

    private fun providerStatusFromStorage(value: String): ProviderTransactionStatus =
        ProviderTransactionStatus.entries.firstOrNull {
            it.name == value.trim().uppercase(Locale.ROOT)
        } ?: ProviderTransactionStatus.UNKNOWN

    private fun toDomain(row: QrisStatementBatchEntity) = QrisStatementBatch(
        id = row.id,
        provider = row.provider,
        sourceType = StatementSourceType.entries.firstOrNull { it.name == row.sourceType }
            ?: StatementSourceType.CSV,
        fileName = row.fileName,
        contentHash = row.contentHash,
        importedAtEpochMillis = row.importedAtEpochMillis,
        importedByLabel = row.importedByLabel,
        totalEntries = row.totalEntries,
        validEntries = row.validEntries,
        invalidEntries = row.invalidEntries,
        statementStartAtEpochMillis = row.statementStartAtEpochMillis,
        statementEndAtEpochMillis = row.statementEndAtEpochMillis,
        validationStatus = QrisStatementBatchValidationStatus.entries.firstOrNull {
            it.name == row.validationStatus
        } ?: QrisStatementBatchValidationStatus.INVALID,
        importStatus = QrisStatementImportStatus.entries.firstOrNull {
            it.name == row.importStatus
        } ?: QrisStatementImportStatus.PENDING
    )

    private fun toDomain(
        row: QrisStatementEntryEntity,
        isMatched: Boolean = false
    ) = QrisStatementEntry(
        id = row.id,
        batchId = row.batchId,
        providerTransactionId = row.providerTransactionReference,
        retrievalReferenceNumber = row.rrn,
        merchantId = row.merchantId,
        amountRupiah = row.amountRupiah,
        transactionAtEpochMillis = row.providerTransactionDateEpochMillis,
        providerStatus = providerStatusFromStorage(row.providerTransactionStatus),
        matchingStatus = if (isMatched) ReconciliationStatus.MATCHED else ReconciliationStatus.UNMATCHED,
        provider = row.provider,
        currencyCode = row.currencyCode,
        validationStatus = QrisStatementEntryValidationStatus.entries.firstOrNull {
            it.name == row.validationStatus
        } ?: QrisStatementEntryValidationStatus.INVALID,
        validationMessage = row.validationMessage
    )

    private fun toDomain(row: QrisReconciliationEntity) = QrisReconciliation(
        id = row.id,
        saleId = row.posTransactionId,
        statementEntryId = row.statementEntryId,
        verificationMethod = VerificationMethod.entries.firstOrNull {
            it.name == row.verificationMethod
        } ?: VerificationMethod.STATEMENT_IMPORT,
        reconciledAtEpochMillis = row.reconciledAtEpochMillis,
        cashierLabel = row.reconciledByLabel
    )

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
        paymentStatus = PaymentStatus.entries.firstOrNull { it.name == row.paymentStatus }
            ?: PaymentStatus.PAID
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