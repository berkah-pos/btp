package id.berkahtigaputeri.basicpos.data.repository

import androidx.room.withTransaction
import android.os.SystemClock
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
import id.berkahtigaputeri.basicpos.data.local.entity.InventoryLedgerEventEntity
import id.berkahtigaputeri.basicpos.data.local.entity.InventoryEventOutboxEntity
import id.berkahtigaputeri.basicpos.data.multiterminal.LocalTransportIdentity
import id.berkahtigaputeri.basicpos.data.multiterminal.StockReservationRepository
import id.berkahtigaputeri.basicpos.data.multiterminal.StockReservationLine
import id.berkahtigaputeri.basicpos.data.multiterminal.StockReservationGrant
import id.berkahtigaputeri.basicpos.data.multiterminal.StockReservationAttempt
import id.berkahtigaputeri.basicpos.data.multiterminal.LocalRevocationLanCoordinator
import id.berkahtigaputeri.basicpos.data.multiterminal.InventoryAuthoritySyncRepository
import id.berkahtigaputeri.basicpos.data.multiterminal.ProductCatalogChangeRepository
import id.berkahtigaputeri.basicpos.data.multiterminal.ProductCatalogChangeDraft
import id.berkahtigaputeri.basicpos.data.multiterminal.CatalogChangeReviewDecision
import id.berkahtigaputeri.basicpos.data.multiterminal.InventoryLedgerFingerprint
import id.berkahtigaputeri.basicpos.data.multiterminal.AuthorityAppendDecision
import id.berkahtigaputeri.basicpos.domain.multiterminal.StockMovementType
import id.berkahtigaputeri.basicpos.domain.multiterminal.TerminalRole
import id.berkahtigaputeri.basicpos.domain.model.InventoryCostingCalculator
import id.berkahtigaputeri.basicpos.domain.model.PurchaseRequest
import id.berkahtigaputeri.basicpos.domain.model.PurchaseRecord
import id.berkahtigaputeri.basicpos.domain.model.OperatingExpense
import id.berkahtigaputeri.basicpos.domain.model.StockLossRequest
import id.berkahtigaputeri.basicpos.domain.model.StockAdjustmentRequest
import id.berkahtigaputeri.basicpos.domain.model.StockAdjustmentKind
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
import id.berkahtigaputeri.basicpos.domain.model.ProductCatalogChangeRequest
import id.berkahtigaputeri.basicpos.domain.repository.PosRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import org.json.JSONObject
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.Dispatchers
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.UUID
import java.util.TimeZone

private const val OFFLINE_STOCK_WARNING = "Terminal otoritas tidak dapat dijangkau. Penjualan tersimpan lokal; data stok mungkin sudah usang dan dapat mengalami konflik saat sinkronisasi."
private const val COMMIT_PENDING_STOCK_WARNING = "Penjualan tersimpan di perangkat ini, tetapi COMMIT stok ke terminal otoritas belum terkonfirmasi. Status stok masih menunggu rekonsiliasi."

@OptIn(ExperimentalCoroutinesApi::class)
class PosRepositoryImpl(
    private val database: BerkahPosDatabase,
    private val nowProvider: () -> Long = { System.currentTimeMillis() },
    private val timeZoneProvider: () -> TimeZone = { TimeZone.getDefault() },
    private val localTransportIdentityProvider: suspend () -> LocalTransportIdentity? = { null },
    private val stockReservationRepository: StockReservationRepository? = null,
    private val reservationCoordinator: LocalRevocationLanCoordinator? = null,
    private val productCatalogChangeRepository: ProductCatalogChangeRepository? = null
) : PosRepository {
    private val dao = database.posDao()

    override fun observeProducts(query: String): Flow<List<Product>> =
        kotlinx.coroutines.flow.flow { emit(safeLocalTransportIdentity()) }.flatMapLatest { identity ->
            val products = dao.observeProducts(query.trim())
            val authorityId = identity?.trustSnapshot?.authorityDeviceId
            if (identity?.role == TerminalRole.POS_REPLICA.name && !authorityId.isNullOrBlank()) {
                combine(
                    products,
                    inventoryAuthoritySyncRepository.observeReplicaStockProjections(
                        identity.merchantId,
                        identity.storeId,
                        authorityId,
                        identity.trustSnapshot.authorityEpoch
                    )
                ) { rows, projections ->
                    val bySyncId = projections.associateBy { it.productSyncId }
                    rows.mapNotNull { row ->
                        val projection = bySyncId[row.syncId]
                        if (projection?.isTombstoned == true) {
                            null
                        } else {
                            toDomain(row).copy(
                                authorityStockQuantity = projection?.stockQuantity,
                                authorityStockSequence = projection?.lastAuthoritySequence,
                                authorityStockAtEpochMillis = projection?.authorityRecordedAtEpochMillis,
                                authorityCatalogTombstoned = false
                            )
                        }
                    }
                }
            } else {
                products.map { rows -> rows.map(::toDomain) }
            }
        }

    override suspend fun findProductByBarcode(barcode: String): Product? {
        val normalized = barcode.trim().takeIf(String::isNotEmpty) ?: return null
        val product = dao.getProductByBarcode(normalized) ?: return null
        val identity = safeLocalTransportIdentity()
        val authorityId = identity?.trustSnapshot?.authorityDeviceId
        if (identity?.role == TerminalRole.POS_REPLICA.name && !authorityId.isNullOrBlank()) {
            val projection = database.inventoryAuthoritySyncDao().findReplicaStockProjection(
                identity.merchantId,
                identity.storeId,
                authorityId,
                identity.trustSnapshot.authorityEpoch,
                product.syncId
            )
            if (projection?.isTombstoned == true) return null
        }
        return toDomain(product)
    }

    override fun observePendingProductCatalogChanges(): Flow<List<ProductCatalogChangeRequest>> =
        flow { emit(safeLocalTransportIdentity()) }.flatMapLatest { identity ->
            if (
                identity?.role == TerminalRole.INVENTORY_AUTHORITY.name &&
                identity.deviceId == identity.trustSnapshot.authorityDeviceId
            ) {
                productCatalogChangeRepository?.observePendingRequests(identity) ?: flowOf(emptyList())
            } else {
                flowOf(emptyList())
            }
        }

    override suspend fun approveProductCatalogChange(requestId: String) {
        val identity = safeLocalTransportIdentity()
            ?: throw SecurityException("INVENTORY_AUTHORITY_IDENTITY_REQUIRED")
        val repository = productCatalogChangeRepository
            ?: throw IllegalStateException("CATALOG_CHANGE_REPOSITORY_UNAVAILABLE")
        val decision = repository.approve(identity, requestId)
        check(decision == CatalogChangeReviewDecision.APPROVED) {
            "CATALOG_CHANGE_APPROVAL_${decision.name}"
        }
    }

    override suspend fun rejectProductCatalogChange(requestId: String) {
        val identity = safeLocalTransportIdentity()
            ?: throw SecurityException("INVENTORY_AUTHORITY_IDENTITY_REQUIRED")
        val repository = productCatalogChangeRepository
            ?: throw IllegalStateException("CATALOG_CHANGE_REPOSITORY_UNAVAILABLE")
        val decision = repository.reject(identity, requestId)
        check(decision == CatalogChangeReviewDecision.REJECTED) {
            "CATALOG_CHANGE_REJECTION_${decision.name}"
        }
    }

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
        val syncIdentity = safeLocalTransportIdentity()
        var catalogChangeDraft: ProductCatalogChangeDraft? = null
        database.withTransaction {
            val existing = if (product.id > 0L) {
                dao.getProductById(product.id)
                    ?: throw IllegalArgumentException("Produk yang akan diedit tidak ditemukan.")
            } else null
            if (syncIdentity?.role == TerminalRole.POS_REPLICA.name) {
                require(syncIdentity.canSubmitStockCommands) {
                    "Replica belum memiliki otorisasi katalog yang berlaku dari Inventory Authority."
                }
            }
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
                syncId = existing?.syncId ?: UUID.randomUUID().toString(),
                name = product.name.trim(),
                sku = product.sku?.trim()?.takeIf(String::isNotEmpty),
                barcode = product.barcode?.trim()?.takeIf(String::isNotEmpty),
                priceRupiah = product.priceRupiah,
                stockQuantity = existing?.stockQuantity ?: product.stockQuantity,
                categoryId = product.categoryId,
                updatedAtEpochMillis = timestamp,
                inventoryValueRupiah = inventoryValue
            )
            // Replica edits can change local-only price/cost fields immediately, but shared
            // identity (name, SKU, barcode) stays canonical until the Authority approves.
            val localEntity = if (syncIdentity?.role == TerminalRole.POS_REPLICA.name && existing != null) {
                entity.copy(
                    name = existing.name,
                    sku = existing.sku,
                    barcode = existing.barcode,
                    stockQuantity = existing.stockQuantity
                )
            } else entity
            val savedId = dao.upsertProductWithUniqueIdentifiers(localEntity)
            if (syncIdentity?.role == TerminalRole.POS_REPLICA.name &&
                (existing == null ||
                    product.name.trim() != existing.name ||
                    product.sku?.trim()?.takeIf(String::isNotEmpty) != existing.sku ||
                    product.barcode?.trim()?.takeIf(String::isNotEmpty) != existing.barcode)
            ) {
                catalogChangeDraft = ProductCatalogChangeDraft(
                    productSyncId = entity.syncId,
                    operation = if (existing == null) ProductCatalogChangeRepository.OP_CREATE
                        else ProductCatalogChangeRepository.OP_UPDATE,
                    productName = product.name.trim(),
                    sku = product.sku?.trim()?.takeIf(String::isNotEmpty),
                    barcode = product.barcode?.trim()?.takeIf(String::isNotEmpty)
                )
            }
            if (existing == null) {
                if (syncIdentity?.role != TerminalRole.POS_REPLICA.name) {
                    appendInventoryMovement(
                        identity = syncIdentity,
                        product = dao.getProductById(savedId)
                            ?: throw IllegalStateException("Produk baru tidak ditemukan after saving."),
                        movementType = StockMovementType.OPENING_BALANCE,
                        quantityDelta = product.stockQuantity,
                        resultingStockQuantity = product.stockQuantity,
                        occurredAtEpochMillis = timestamp
                    )
                }
                if (product.stockQuantity > 0L) {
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
        catalogChangeDraft?.let { draft ->
            val identity = syncIdentity ?: throw SecurityException("REPLICA_IDENTITY_UNAVAILABLE")
            val catalogRepository = productCatalogChangeRepository
                ?: throw IllegalStateException("CATALOG_CHANGE_REPOSITORY_UNAVAILABLE")
            val request = catalogRepository.createReplicaRequest(identity, draft, timestamp)
            reservationCoordinator?.submitProductCatalogChangeRequest(identity, request.requestId)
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
        val identity = safeLocalTransportIdentity()
        val existing = dao.getProductById(productId) ?: return
        if (identity?.role == TerminalRole.POS_REPLICA.name) {
            require(identity.canSubmitStockCommands) {
                "Replica belum memiliki otorisasi katalog yang berlaku dari Inventory Authority."
            }
            val catalogRepository = productCatalogChangeRepository
                ?: throw IllegalStateException("CATALOG_CHANGE_REPOSITORY_UNAVAILABLE")
            val request = catalogRepository.createReplicaRequest(
                identity = identity,
                draft = ProductCatalogChangeDraft(
                    productSyncId = existing.syncId,
                    operation = ProductCatalogChangeRepository.OP_DELETE,
                    productName = existing.name,
                    sku = existing.sku,
                    barcode = existing.barcode
                ),
                nowEpochMillis = nowProvider()
            )
            reservationCoordinator?.submitProductCatalogChangeRequest(identity, request.requestId)
            return
        }
        database.withTransaction {
            val current = dao.getProductById(productId) ?: return@withTransaction
            if (
                identity != null &&
                identity.role == TerminalRole.INVENTORY_AUTHORITY.name &&
                identity.deviceId == identity.trustSnapshot.authorityDeviceId
            ) {
                require(current.stockQuantity == 0L) {
                    "Stok harus nol sebelum produk dihapus dari katalog bersama."
                }
                appendInventoryMovement(
                    identity = identity,
                    product = current,
                    movementType = StockMovementType.PRODUCT_TOMBSTONE,
                    quantityDelta = 0L,
                    resultingStockQuantity = 0L,
                    occurredAtEpochMillis = nowProvider()
                )
            }
            dao.deleteProduct(current)
        }
    }

    override suspend fun saveCategory(category: Category) {
        val name = category.name.trim()
        require(name.isNotEmpty()) { "Nama kategori wajib diisi." }
        val existing = if (category.id > 0L) dao.getCategoryById(category.id) else null
        dao.upsertCategory(
            CategoryEntity(
                id = existing?.id ?: category.id,
                syncId = existing?.syncId ?: UUID.randomUUID().toString(),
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
        val syncIdentity = safeLocalTransportIdentity()
        require(request.lines.isNotEmpty()) { "Keranjang masih kosong." }
        require(request.discountRupiah >= 0) { "Diskon tidak boleh negatif." }
        require(request.taxRupiah >= 0) { "Pajak tidak boleh negatif." }
        require(request.paidRupiah >= 0) { "Pembayaran tidak boleh negatif." }
        require(request.paymentReference == null || request.paymentReference.length <= 100) {
            "Nomor referensi pembayaran maksimal 100 karakter."
        }
        require(
            request.paymentMethod != PaymentMethod.QRIS_STATIC || request.paymentConfirmedByCashier
        ) {
            "Pembayaran QRIS belum dikonfirmasi oleh kasir."
        }

        val distinctQuantities = request.lines.groupBy { it.productId }.map { (productId, rows) ->
            val quantity = rows.fold(0L) { total, line ->
                require(line.quantity > 0L) { "Jumlah item harus lebih dari nol." }
                Math.addExact(total, line.quantity)
            }
            productId to quantity
        }
        // PREPARE is a LAN round-trip to a different device/database, so it must remain
        // outside the local Room checkout transaction.
        var reservationGrant: StockReservationGrant? = null
        var offlineStockWarning: String? = null
        var commitQueuedInLocalTransaction = false
        if (syncIdentity?.role == TerminalRole.POS_REPLICA.name) {
            if (distinctQuantities.size > StockReservationRepository.MAX_RESERVATION_LINES) {
                offlineStockWarning =
                    "Keranjang melebihi batas 64 produk untuk reservasi LAN. Penjualan tetap tersimpan lokal; stok perlu direkonsiliasi."
            } else {
                val reservationLines = distinctQuantities.map { (productId, quantity) ->
                    val product = dao.getProductById(productId)
                        ?: throw IllegalArgumentException("Produk sudah tidak tersedia.")
                    val authorityId = syncIdentity.trustSnapshot.authorityDeviceId
                    if (!authorityId.isNullOrBlank()) {
                        val projection = database.inventoryAuthoritySyncDao().findReplicaStockProjection(
                            syncIdentity.merchantId,
                            syncIdentity.storeId,
                            authorityId,
                            syncIdentity.trustSnapshot.authorityEpoch,
                            product.syncId
                        )
                        require(projection?.isTombstoned != true) {
                            "Produk sudah dihapus dari katalog Inventory Authority."
                        }
                    }
                    StockReservationLine(product.syncId, quantity)
                }
                val cartFingerprint = StockReservationRepository.fingerprint(reservationLines)
                val reservationKey = "stock-reserve:" + UUID.randomUUID().toString()
                when {
                    reservationCoordinator == null || stockReservationRepository == null ->
                        offlineStockWarning = OFFLINE_STOCK_WARNING
                    else -> when (
                        val attempt = reservationCoordinator.prepareStockReservation(
                            identity = syncIdentity,
                            lines = reservationLines,
                            cartFingerprint = cartFingerprint,
                            idempotencyKey = reservationKey
                        )
                    ) {
                        is StockReservationAttempt.Granted -> reservationGrant = attempt.grant
                        is StockReservationAttempt.Rejected -> {
                            val reason = attempt.reason
                            throw IllegalStateException(
                                if (reason == "STOCK_RESERVATION_INSUFFICIENT_STOCK") {
                                    "Stok di terminal otoritas tidak mencukupi."
                                } else {
                                    "Otoritas menolak reservasi stok ($reason)."
                                }
                            )
                        }
                        StockReservationAttempt.Unavailable -> offlineStockWarning = OFFLINE_STOCK_WARNING
                    }
                }
            }
        }

        suspend fun queueReservationCancel() {
            val grant = reservationGrant ?: return
            val repository = stockReservationRepository ?: return
            runCatching { repository.markClientCancelPending(grant.reservationId, nowProvider()) }
            val coordinator = reservationCoordinator ?: return
            runCatching { coordinator.completeStockReservationNow(grant.reservationId) }
        }

        val receipt = try {
            database.withTransaction {
                val products = distinctQuantities.map { (productId, quantity) ->
                    val product = dao.getProductById(productId)
                        ?: throw IllegalArgumentException("Produk sudah tidak tersedia.")
                    if (syncIdentity?.role == TerminalRole.POS_REPLICA.name) {
                        val authorityId = syncIdentity.trustSnapshot.authorityDeviceId
                        if (!authorityId.isNullOrBlank()) {
                            val projection = database.inventoryAuthoritySyncDao().findReplicaStockProjection(
                                syncIdentity.merchantId,
                                syncIdentity.storeId,
                                authorityId,
                                syncIdentity.trustSnapshot.authorityEpoch,
                                product.syncId
                            )
                            require(projection?.isTombstoned != true) {
                                "Produk sudah dihapus dari katalog Inventory Authority."
                            }
                        }
                    }
                    if (syncIdentity?.role == TerminalRole.INVENTORY_AUTHORITY.name &&
                        stockReservationRepository != null
                    ) {
                        val trustedNow = syncIdentity.trustSnapshot.issuedAtEpochSeconds +
                            ((SystemClock.elapsedRealtime() - syncIdentity.receivedElapsedRealtimeMillis)
                                .coerceAtLeast(0L) / 1_000L)
                        stockReservationRepository.requireAvailableForAuthoritySale(
                            merchantId = syncIdentity.merchantId,
                            storeId = syncIdentity.storeId,
                            authorityEpoch = syncIdentity.trustSnapshot.authorityEpoch,
                            productSyncId = product.syncId,
                            currentStockQuantity = product.stockQuantity,
                            requestedQuantity = quantity,
                            trustedNowEpochSeconds = trustedNow,
                            nowEpochMillis = nowProvider()
                        )
                    }
                    require(product.stockQuantity >= quantity) { "Stok ${product.name} tidak mencukupi." }
                    product to quantity
                }
                val receiptProfile = dao.getStoreProfileForBackup()
                val totals = CheckoutCalculator.calculate(
                    lines = products.map { (product, quantity) ->
                        CheckoutLineAmount(product.priceRupiah, quantity)
                    },
                    discountRupiah = request.discountRupiah,
                    taxRupiah = request.taxRupiah,
                    paidRupiah = request.paidRupiah
                )
                require(
                    request.paymentMethod != PaymentMethod.QRIS_STATIC ||
                        (totals.totalRupiah > 0L && request.paidRupiah == totals.totalRupiah)
                ) {
                    "Pembayaran QRIS harus sesuai dengan total tagihan dan lebih dari nol."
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
                    appendInventoryMovement(
                        identity = syncIdentity,
                        product = product,
                        movementType = StockMovementType.SALE,
                        quantityDelta = Math.negateExact(quantity),
                        resultingStockQuantity = nextQuantity,
                        occurredAtEpochMillis = now
                    )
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
                        paymentConfirmedAtEpochMillis = if (
                            request.paymentMethod == PaymentMethod.QRIS_STATIC
                        ) now else null
                    )
                )
                dao.insertTransactionItems(itemRows.map { it.copy(transactionId = transactionId) })
                if (reservationGrant != null) {
                    commitQueuedInLocalTransaction =
                        stockReservationRepository?.markClientCommitPending(reservationGrant!!.reservationId, now) == true
                    check(commitQueuedInLocalTransaction) {
                        "STOCK_RESERVATION_COMMIT_QUEUE_MISSING"
                    }
                }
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
                        paymentConfirmedAtEpochMillis = if (
                            request.paymentMethod == PaymentMethod.QRIS_STATIC
                        ) now else null
                    ),
                    subtotalRupiah = totals.subtotalRupiah,
                    discountRupiah = request.discountRupiah,
                    taxRupiah = request.taxRupiah,
                    items = receiptItems,
                    storeProfileSnapshot = receiptProfile?.let(::toDomain)
                )
            }
        } catch (cancelled: CancellationException) {
            withContext(NonCancellable) { queueReservationCancel() }
            throw cancelled
        } catch (error: Exception) {
            queueReservationCancel()
            throw error
        }

        val grant = reservationGrant
        if (grant != null) {
            val coordinator = reservationCoordinator
            val confirmed = if (commitQueuedInLocalTransaction && coordinator != null) {
                runCatching { coordinator.completeStockReservationNow(grant.reservationId) }.getOrDefault(false)
            } else {
                false
            }
            if (!confirmed) return receipt.copy(stockSyncWarning = COMMIT_PENDING_STOCK_WARNING)
        } else if (offlineStockWarning != null) {
            return receipt.copy(stockSyncWarning = offlineStockWarning)
        }
        return receipt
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

    override fun observePurchases(): Flow<List<PurchaseRecord>> =
        dao.observePurchases().map { rows -> rows.map(::toDomain) }

    override suspend fun recordPurchase(request: PurchaseRequest): PurchaseRecord {
        val syncIdentity = safeLocalTransportIdentity()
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
                appendInventoryMovement(
                    identity = syncIdentity,
                    product = product,
                    movementType = StockMovementType.PURCHASE_RECEIPT,
                    quantityDelta = line.quantity,
                    resultingStockQuantity = nextQuantity,
                    occurredAtEpochMillis = now
                )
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

    override suspend fun recordStockAdjustment(request: StockAdjustmentRequest) {
        require(request.productId > 0L && request.quantityDelta != 0L) {
            "Produk dan perubahan stok tidak valid."
        }
        require(request.note.isNotBlank()) { "Alasan penyesuaian stok wajib diisi." }
        val syncIdentity = safeLocalTransportIdentity()
        val movementType = when (request.kind) {
            StockAdjustmentKind.MANUAL_ADJUSTMENT -> StockMovementType.MANUAL_ADJUSTMENT
            StockAdjustmentKind.OWNER_CORRECTION -> StockMovementType.OWNER_CORRECTION
        }
        database.withTransaction {
            val product = dao.getProductById(request.productId)
                ?: throw IllegalArgumentException("Produk tidak ditemukan.")
            val nextQuantity = Math.addExact(product.stockQuantity, request.quantityDelta)
            require(nextQuantity >= 0L) { "Penyesuaian stok tidak boleh membuat stok negatif." }

            val inventoryValueChange: Long?
            val nextValue: Long?
            if (request.quantityDelta < 0L) {
                val issueQuantity = Math.negateExact(request.quantityDelta)
                val issueValue = InventoryCostingCalculator.costOfIssue(
                    product.inventoryValueRupiah,
                    product.stockQuantity,
                    issueQuantity
                )
                inventoryValueChange = issueValue
                nextValue = when {
                    issueValue != null -> Math.subtractExact(product.inventoryValueRupiah!!, issueValue)
                    nextQuantity == 0L -> 0L
                    else -> null
                }
            } else {
                val addedValue = if (
                    product.stockQuantity > 0L && product.inventoryValueRupiah != null
                ) {
                    val averageCost = InventoryCostingCalculator.averageCost(
                        product.inventoryValueRupiah,
                        product.stockQuantity
                    ) ?: throw IllegalStateException("HPP rata-rata stok tidak tersedia.")
                    Math.multiplyExact(request.quantityDelta, averageCost)
                } else {
                    null
                }
                inventoryValueChange = addedValue
                nextValue = addedValue?.let {
                    Math.addExact(product.inventoryValueRupiah!!, it)
                }
            }

            check(dao.updateProductInventory(product.id, nextQuantity, nextValue) == 1) {
                "Stok berubah saat penyesuaian diproses."
            }
            val now = nowProvider()
            dao.insertInventoryAdjustment(
                InventoryAdjustmentEntity(
                    productId = product.id,
                    productNameSnapshot = product.name,
                    adjustmentType = request.kind.name,
                    quantity = if (request.quantityDelta < 0L) {
                        Math.negateExact(request.quantityDelta)
                    } else {
                        request.quantityDelta
                    },
                    inventoryValueChangeRupiah = inventoryValueChange,
                    financialLossRupiah = null,
                    note = request.note.trim(),
                    createdAtEpochMillis = now
                )
            )
            appendInventoryMovement(
                identity = syncIdentity,
                product = product,
                movementType = movementType,
                quantityDelta = request.quantityDelta,
                resultingStockQuantity = nextQuantity,
                occurredAtEpochMillis = now
            )
        }
    }

    override suspend fun recordStockLoss(request: StockLossRequest) {
        val syncIdentity = safeLocalTransportIdentity()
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
            appendInventoryMovement(
                identity = syncIdentity,
                product = product,
                movementType = StockMovementType.LOSS,
                quantityDelta = Math.negateExact(request.quantity),
                resultingStockQuantity = nextQuantity,
                occurredAtEpochMillis = nowProvider()
            )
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
        val syncIdentity = safeLocalTransportIdentity()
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
                    appendInventoryMovement(
                        identity = syncIdentity,
                        product = product,
                        movementType = StockMovementType.RETURN_RESTOCK,
                        quantityDelta = input.quantity,
                        resultingStockQuantity = nextStock,
                        occurredAtEpochMillis = nowProvider()
                    )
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
        paymentConfirmedAtEpochMillis = row.paymentConfirmedAtEpochMillis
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

    private suspend fun safeLocalTransportIdentity(): LocalTransportIdentity? = try {
        localTransportIdentityProvider()
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (_: Exception) {
        null
    }

    /**
     * Appends an immutable stock event in the caller's Room transaction.
     * The authority's monotonic sequence is allocated from the existing ledger in
     * that same transaction, so a failed balance write cannot consume a sequence.
     */
    private val inventoryAuthoritySyncRepository = InventoryAuthoritySyncRepository(database)

    private suspend fun appendInventoryMovement(
        identity: LocalTransportIdentity?,
        product: ProductEntity,
        movementType: StockMovementType,
        quantityDelta: Long,
        resultingStockQuantity: Long,
        occurredAtEpochMillis: Long
    ) {
        require((quantityDelta != 0L || movementType in setOf(StockMovementType.OPENING_BALANCE, StockMovementType.PRODUCT_TOMBSTONE)) &&
            resultingStockQuantity >= 0L)
        val authorityId = identity?.trustSnapshot?.authorityDeviceId
        val authorityEpoch = identity?.trustSnapshot?.authorityEpoch
        val isLocalAuthority = identity != null &&
            identity.role == TerminalRole.INVENTORY_AUTHORITY.name &&
            identity.deviceId == authorityId &&
            authorityEpoch != null
        val eventId = UUID.randomUUID().toString()
        val event = InventoryLedgerEventEntity(
            eventId = eventId,
            merchantId = identity?.merchantId,
            storeId = identity?.storeId,
            productSyncId = product.syncId,
            productNameSnapshot = product.name,
            skuSnapshot = product.sku,
            movementType = movementType.name,
            quantityDelta = quantityDelta,
            resultingStockQuantity = resultingStockQuantity,
            originatingDeviceId = identity?.deviceId,
            authorityDeviceId = authorityId,
            authorityEpoch = authorityEpoch,
            authoritySequence = null,
            idempotencyKey = "inventory-event:$eventId",
            occurredAtEpochMillis = occurredAtEpochMillis,
            recordedAtEpochMillis = nowProvider()
        )
        val persistedEvent = if (isLocalAuthority) {
            val result = inventoryAuthoritySyncRepository.appendAuthorityEventWithinTransaction(event)
            check(result.decision != AuthorityAppendDecision.IDEMPOTENCY_CONFLICT) {
                "INVENTORY_EVENT_IDEMPOTENCY_CONFLICT"
            }
            result.event
        } else {
            val localEvent = event.copy(
                requestSha256 = InventoryLedgerFingerprint.sha256(event),
                resultCode = if (identity?.role == TerminalRole.POS_REPLICA.name) {
                    "INVENTORY_EVENT_PENDING_AUTHORITY"
                } else {
                    "LOCAL_INVENTORY_EVENT_RECORDED"
                },
                resultPayload = eventId
            )
            database.inventoryLedgerDao().append(localEvent)
            localEvent
        }
        enqueueReplicaInventoryMovement(identity, persistedEvent)
    }

    /**
     * A replica enqueues an inventory-only movement for its designated authority inside the
     * same Room transaction as stock and ledger writes. No receipt/financial/customer data is sent.
     */
    private suspend fun enqueueReplicaInventoryMovement(
        identity: LocalTransportIdentity?,
        event: InventoryLedgerEventEntity
    ) {
        if (identity == null || identity.role != TerminalRole.POS_REPLICA.name) return
        val snapshot = identity.trustSnapshot
        val authorityId = snapshot.authorityDeviceId ?: return
        val authority = snapshot.entries.singleOrNull { it.deviceId == authorityId } ?: return
        val sender = snapshot.entries.singleOrNull {
            it.deviceId == identity.deviceId && it.installationId == identity.installationId
        } ?: return
        if (sender.status != "APPROVED" || sender.role != TerminalRole.POS_REPLICA.name ||
            sender.authorityEpoch != snapshot.authorityEpoch ||
            authority.status != "APPROVED" ||
            authority.role != TerminalRole.INVENTORY_AUTHORITY.name ||
            authority.authorityEpoch != snapshot.authorityEpoch
        ) return

        val commandDao = database.deviceCommandDao()
        val currentSequence = commandDao.getSequence(
            merchantId = identity.merchantId,
            storeId = identity.storeId,
            localDeviceId = identity.deviceId,
            peerDeviceId = authorityId,
            authorityEpoch = snapshot.authorityEpoch
        )?.lastSequence ?: 0L
        val sequence = Math.addExact(currentSequence, 1L)
        val now = nowProvider()
        commandDao.putSequence(
            id.berkahtigaputeri.basicpos.data.local.entity.DeviceCommandSequenceEntity(
                merchantId = identity.merchantId,
                storeId = identity.storeId,
                localDeviceId = identity.deviceId,
                peerDeviceId = authorityId,
                authorityEpoch = snapshot.authorityEpoch,
                lastSequence = sequence,
                updatedAtEpochMillis = now
            )
        )
        val trustedNow = Math.addExact(
            snapshot.issuedAtEpochSeconds,
            ((SystemClock.elapsedRealtime() - identity.receivedElapsedRealtimeMillis)
                .coerceAtLeast(0L) / 1_000L)
        )
        val payload = JSONObject()
            .put("eventId", event.eventId)
            .put("productSyncId", event.productSyncId)
            .put("productNameSnapshot", event.productNameSnapshot)
            .put("skuSnapshot", event.skuSnapshot)
            .put("movementType", event.movementType)
            .put("quantityDelta", event.quantityDelta)
            .put("occurredAtEpochMillis", event.occurredAtEpochMillis)
            .toString()
        require(payload.toByteArray(Charsets.UTF_8).size in 1..InventoryEventOutboxEntity.MAX_PAYLOAD_BYTES) {
            "Inventory event payload exceeds the LAN outbox limit."
        }
        database.inventoryEventOutboxDao().enqueue(
            InventoryEventOutboxEntity(
                outboxId = UUID.randomUUID().toString(),
                eventId = event.eventId,
                merchantId = identity.merchantId,
                storeId = identity.storeId,
                senderDeviceId = identity.deviceId,
                senderInstallationId = identity.installationId,
                senderKeyFingerprint = identity.keyFingerprintSha256Hex,
                senderCredentialSerial = sender.credentialSerial
                    ?: throw IllegalStateException("Approved replica has no credential serial."),
                recipientDeviceId = authorityId,
                authorityEpoch = snapshot.authorityEpoch,
                idempotencyKey = event.idempotencyKey,
                messageId = UUID.randomUUID().toString(),
                sequenceNumber = sequence,
                nonce = UUID.randomUUID().toString().replace("-", ""),
                expiresAtEpochSeconds = Math.addExact(trustedNow, 120L),
                payloadVersion = 1,
                payloadJson = payload,
                state = InventoryEventOutboxEntity.STATE_PENDING,
                attemptCount = 0,
                nextAttemptAtEpochMillis = now,
                lastAttemptAtEpochMillis = null,
                leaseExpiresAtEpochMillis = null,
                acknowledgedAtEpochMillis = null,
                resultCode = null,
                resultPayload = null,
                lastFailureCode = null,
                createdAtEpochMillis = now
            )
        )
    }

    companion object {
        const val DEFAULT_LOW_STOCK_THRESHOLD = 5L
    }
}