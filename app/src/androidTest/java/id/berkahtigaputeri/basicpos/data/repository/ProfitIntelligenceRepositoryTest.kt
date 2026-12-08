package id.berkahtigaputeri.basicpos.data.repository

import androidx.room.Room
import androidx.room.withTransaction
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import id.berkahtigaputeri.basicpos.data.local.BerkahPosDatabase
import id.berkahtigaputeri.basicpos.data.local.entity.InventoryAdjustmentEntity
import id.berkahtigaputeri.basicpos.data.local.entity.OperatingExpenseEntity
import id.berkahtigaputeri.basicpos.data.local.entity.ProductEntity
import id.berkahtigaputeri.basicpos.data.local.entity.SalesReturnEntity
import id.berkahtigaputeri.basicpos.data.local.entity.SalesReturnItemEntity
import id.berkahtigaputeri.basicpos.data.local.entity.SalesTransactionEntity
import id.berkahtigaputeri.basicpos.data.local.entity.TransactionItemEntity
import id.berkahtigaputeri.basicpos.domain.model.CheckoutLine
import id.berkahtigaputeri.basicpos.domain.model.CheckoutRequest
import id.berkahtigaputeri.basicpos.domain.model.OperatingExpense
import id.berkahtigaputeri.basicpos.domain.model.Product
import id.berkahtigaputeri.basicpos.domain.profit.model.InventoryLossFacts
import id.berkahtigaputeri.basicpos.domain.profit.model.ProfitIntelligenceSnapshot
import id.berkahtigaputeri.basicpos.domain.profit.model.ProfitPeriod
import id.berkahtigaputeri.basicpos.domain.model.SalesPeriodCalculator
import id.berkahtigaputeri.basicpos.domain.model.SalesPeriodType
import id.berkahtigaputeri.basicpos.domain.model.SalesReturnLineInput
import id.berkahtigaputeri.basicpos.domain.model.SalesReturnRequest
import id.berkahtigaputeri.basicpos.domain.profit.model.ProfitCalculationStatus
import id.berkahtigaputeri.basicpos.domain.profit.model.HppCoverageStatus
import id.berkahtigaputeri.basicpos.domain.profit.usecase.ProfitIntelligenceUseCases
import java.util.Calendar
import java.util.TimeZone
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.Executor
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class ProfitIntelligenceRepositoryTest {
    private lateinit var database: BerkahPosDatabase
    private val timeZone = TimeZone.getTimeZone("Asia/Jakarta")
    private val observedQueries = CopyOnWriteArrayList<String>()

    @Before
    fun setUp() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        database = Room.inMemoryDatabaseBuilder(context, BerkahPosDatabase::class.java)
            .addCallback(BerkahPosDatabase.INVENTORY_LEDGER_IMMUTABILITY_CALLBACK)
            .allowMainThreadQueries()
            .setQueryCallback(
                { sql, _ -> observedQueries += sql },
                Executor { command -> command.run() }
            )
            .build()
    }

    @After
    fun tearDown() {
        database.close()
    }

    @Test
    fun daoQueriesUseHalfOpenWindowsAndExcludeVoidedExpenses() = runBlocking {
        val dao = database.posDao()
        val timestamps = listOf(999L, 1_000L, 1_999L, 2_000L)
        val saleIds = mutableListOf<Long>()

        timestamps.forEachIndexed { index, timestamp ->
            val saleId = dao.insertTransaction(
                transaction(
                    number = "BOUNDARY-$index",
                    timestamp = timestamp,
                    subtotal = 1_000L
                )
            )
            val itemId = index + 101L
            dao.insertTransactionItems(
                listOf(
                    TransactionItemEntity(
                        id = itemId,
                        transactionId = saleId,
                        productId = 1L,
                        productNameSnapshot = "Produk Batas",
                        unitPriceRupiah = 1_000L,
                        quantity = 1L,
                        lineTotalRupiah = 1_000L,
                        lineDiscountRupiah = 0L,
                        lineCostRupiah = 400L
                    )
                )
            )
            saleIds += saleId

            val returnId = dao.insertSalesReturn(
                SalesReturnEntity(
                    returnNumber = "RET-BOUNDARY-$index",
                    sourceTransactionId = saleId,
                    createdAtEpochMillis = timestamp,
                    salesReversalRupiah = 100L,
                    taxReversalRupiah = 0L,
                    refundCashRupiah = 100L,
                    costReversalRupiah = 0L
                )
            )
            dao.insertSalesReturnItems(
                listOf(
                    SalesReturnItemEntity(
                        id = index + 201L,
                        returnId = returnId,
                        sourceTransactionItemId = itemId,
                        productId = 1L,
                        productNameSnapshot = "Produk Batas",
                        quantity = 1L,
                        salesReversalRupiah = 100L,
                        taxReversalRupiah = 0L,
                        lineCostReversalRupiah = 0L,
                        restocked = false
                    )
                )
            )
            dao.insertOperatingExpense(
                OperatingExpenseEntity(
                    id = index + 301L,
                    category = "SEWA",
                    description = null,
                    amountRupiah = 100L,
                    incurredAtEpochMillis = timestamp,
                    isVoided = index == 2
                )
            )
        }

        val sales = dao.observeProfitSaleLinesBetween(1_000L, 2_000L).first()
        val returns = dao.observeProfitReturnsBetween(1_000L, 2_000L).first()
        val expenses = dao.observeProfitExpensesBetween(1_000L, 2_000L).first()

        assertEquals(listOf(saleIds[1], saleIds[2]), sales.map { it.transactionId }.distinct())
        assertEquals(listOf(1_000L, 1_999L), sales.map { it.transactionCreatedAtEpochMillis }.distinct())
        assertEquals(2, returns.size)
        assertEquals(listOf(1_000L, 1_999L), returns.map { it.returnCreatedAtEpochMillis })
        assertEquals(1, expenses.size)
        assertEquals(302L, expenses.single().id)
    }

    @Test
    fun headerWithoutCommittedItemsIsExcludedFromEligibleAnalyticsSales() = runBlocking {
        val timestamp = localTime(2026, Calendar.DECEMBER, 4, 10, 0)
        val dayStart = SalesPeriodCalculator.startOfPeriod(
            SalesPeriodType.DAILY,
            timestamp,
            timeZone
        )
        val dayEnd = Calendar.getInstance(timeZone).apply {
            timeInMillis = dayStart
            add(Calendar.DAY_OF_MONTH, 1)
        }.timeInMillis

        // The current POS has no cancelled/voided transaction status column. A header without
        // committed line items is not a completed checkout and is excluded by the DAO INNER JOIN.
        database.posDao().insertTransaction(
            transaction(
                number = "INCOMPLETE-NO-LINES",
                timestamp = timestamp,
                subtotal = 5_000L
            )
        )

        assertTrue(database.posDao().observeProfitSaleLinesBetween(dayStart, dayEnd).first().isEmpty())
        val snapshot = ProfitIntelligenceRepositoryImpl(
            database = database,
            timeZoneProvider = { timeZone }
        ).observeProfitIntelligence(ProfitPeriod(dayStart, dayEnd)).first()

        assertEquals(ProfitCalculationStatus.NO_SALES, snapshot.summary.status)
        assertEquals(0L, snapshot.summary.netSalesRupiah)
        assertEquals(0, snapshot.trend.single().transactionCount)
    }

    @Test
    fun repositoryUsesHistoricalHppAndAttributesReturnsToTheirEventDate() = runBlocking {
        val currentTime = localTime(2026, Calendar.DECEMBER, 4, 12, 0)
        val currentDayStart = SalesPeriodCalculator.startOfPeriod(
            id.berkahtigaputeri.basicpos.domain.model.SalesPeriodType.DAILY,
            currentTime,
            timeZone
        )
        val previousDayStart = Calendar.getInstance(timeZone).apply {
            timeInMillis = currentDayStart
            add(Calendar.DAY_OF_MONTH, -1)
        }.timeInMillis
        val nextDayStart = Calendar.getInstance(timeZone).apply {
            timeInMillis = currentDayStart
            add(Calendar.DAY_OF_MONTH, 1)
        }.timeInMillis
        var clock = previousDayStart + 12 * 60 * 60 * 1_000L
        val posRepository = PosRepositoryImpl(
            database = database,
            nowProvider = { clock },
            timeZoneProvider = { timeZone }
        )

        posRepository.saveProduct(
            Product(
                name = "Kopi",
                sku = "PROFIT-001",
                priceRupiah = 2_000L,
                stockQuantity = 10L,
                inputAverageCostRupiah = 1_000L
            )
        )
        val product = posRepository.observeProducts().first().single()
        val receipt = posRepository.checkout(
            CheckoutRequest(
                lines = listOf(CheckoutLine(product.id, 2L)),
                discountRupiah = 500L,
                paidRupiah = 3_500L
            )
        )
        assertEquals(2_000L, receipt.items.single().lineCostRupiah)

        // The merchant revalues remaining inventory after the sale. The historical sale-line
        // COGS snapshot must remain the amount captured at checkout.
        val currentProduct = posRepository.observeProducts().first().single()
        posRepository.saveProduct(
            currentProduct.copy(
                inputAverageCostRupiah = 9_000L,
                currentUnitCostInputChanged = true
            )
        )
        val persistedSaleLine = database.posDao().getTransactionItems(receipt.sale.id).single()
        assertEquals(2_000L, persistedSaleLine.lineCostRupiah)
        assertEquals(500L, persistedSaleLine.lineDiscountRupiah)

        clock = currentTime
        posRepository.returnSaleItems(
            SalesReturnRequest(
                sourceTransactionId = receipt.sale.id,
                lines = listOf(
                    SalesReturnLineInput(
                        sourceTransactionItemId = receipt.items.single().id,
                        quantity = 1L,
                        restock = true
                    )
                )
            )
        )
        posRepository.recordOperatingExpense(
            OperatingExpense(
                category = "Sewa",
                amountRupiah = 5_000L,
                incurredAtEpochMillis = currentTime
            )
        )
        posRepository.recordOperatingExpense(
            OperatingExpense(
                category = "Gaji",
                amountRupiah = 1_000L,
                incurredAtEpochMillis = currentTime
            )
        )

        val analyticsRepository = ProfitIntelligenceRepositoryImpl(
            database = database,
            timeZoneProvider = { timeZone }
        )
        val useCases = ProfitIntelligenceUseCases(analyticsRepository)

        val salePeriod = ProfitPeriod(previousDayStart, currentDayStart)
        val historicalSnapshot = useCases.observe(salePeriod).first()
        assertEquals(3_500L, historicalSnapshot.summary.netSalesRupiah)
        assertEquals(2_000L, historicalSnapshot.summary.costOfGoodsSoldRupiah)
        assertEquals(1_500L, historicalSnapshot.summary.grossProfitRupiah)
        assertEquals("42.86", historicalSnapshot.summary.grossMarginPercent?.toPlainString())
        assertEquals(HppCoverageStatus.COMPLETE, historicalSnapshot.summary.hppCoverage.status)
        assertEquals("100.00", historicalSnapshot.summary.hppCoverage.coveragePercent?.toPlainString())
        assertEquals(3_500L, historicalSnapshot.products.single().netSalesRupiah)
        assertEquals(2_000L, historicalSnapshot.products.single().knownCogsRupiah)

        val returnPeriod = ProfitPeriod(currentDayStart, nextDayStart)
        val returnSnapshot = useCases.observe(returnPeriod).first()
        // No persisted LOSS rows is a known-complete zero, not missing inventory-loss data.
        assertEquals(ProfitCalculationStatus.RETURNS_ONLY, returnSnapshot.summary.status)
        assertEquals(-1_750L, returnSnapshot.summary.netSalesRupiah)
        assertEquals(-1_000L, returnSnapshot.summary.costOfGoodsSoldRupiah)
        assertEquals(-750L, returnSnapshot.summary.grossProfitRupiah)
        assertEquals(6_000L, returnSnapshot.summary.operatingExpenseRupiah)
        assertEquals(-6_750L, returnSnapshot.summary.estimatedOperatingProfitRupiah)
        assertEquals(
            InventoryLossFacts(
                inventoryLossRupiah = 0L,
                knownInventoryLossRecordCount = 0L,
                unknownInventoryLossQuantity = 0L
            ),
            returnSnapshot.summary.inventoryLossFacts
        )
        assertEquals(1_750L, returnSnapshot.summary.salesReturnRupiah)
        assertEquals(1_000L, returnSnapshot.summary.returnCostReversalRupiah)
        assertEquals(HppCoverageStatus.NOT_APPLICABLE, returnSnapshot.summary.hppCoverage.status)

        assertEquals(-1_750L, returnSnapshot.products.single().netSalesRupiah)
        assertEquals(-1_000L, returnSnapshot.products.single().knownCogsRupiah)
        assertEquals(-750L, returnSnapshot.products.single().grossProfitRupiah)
        assertEquals(6_000L, returnSnapshot.expenses.totalRupiah)
        assertEquals(listOf("Sewa", "Gaji"), returnSnapshot.expenses.categories.map { it.category })
        assertEquals(listOf(5_000L, 1_000L), returnSnapshot.expenses.categories.map { it.amountRupiah })
        assertEquals(2, returnSnapshot.expenses.expenseCount)
        assertEquals(1, returnSnapshot.trend.size)
        assertEquals(-1_750L, returnSnapshot.trend.single().netSalesRupiah)
        assertEquals(6_000L, returnSnapshot.trend.single().operatingExpenseRupiah)
        assertEquals(-6_750L, returnSnapshot.trend.single().estimatedOperatingProfitRupiah)

        assertEquals(
            returnSnapshot.summary,
            useCases.getProfitSummary(returnPeriod).first()
        )
        assertEquals(
            returnSnapshot.expenses,
            useCases.getExpenseSummary(returnPeriod).first()
        )
        assertEquals(
            returnSnapshot.products,
            useCases.getProductProfitability(returnPeriod).first()
        )
        assertEquals(
            returnSnapshot.trend,
            useCases.getProfitTrend(returnPeriod).first()
        )
        val comparable = useCases.getComparableProfitIntelligence(
            periodType = SalesPeriodType.DAILY,
            nowEpochMillis = currentTime,
            timeZone = timeZone
        ).first()
        assertEquals(returnPeriod.startInclusiveEpochMillis, comparable.current.period.startInclusiveEpochMillis)
        assertEquals(previousDayStart, comparable.previous.period.startInclusiveEpochMillis)
        assertEquals(
            comparable.current.period.endExclusiveEpochMillis - comparable.current.period.startInclusiveEpochMillis,
            comparable.previous.period.endExclusiveEpochMillis - comparable.previous.period.startInclusiveEpochMillis
        )
    }

    @Test
    fun currentProductHppNeverBackfillsAnUnknownHistoricalSaleLine() = runBlocking {
        val timestamp = localTime(2026, Calendar.DECEMBER, 4, 10, 0)
        val dayStart = SalesPeriodCalculator.startOfPeriod(
            id.berkahtigaputeri.basicpos.domain.model.SalesPeriodType.DAILY,
            timestamp,
            timeZone
        )
        val dayEnd = Calendar.getInstance(timeZone).apply {
            timeInMillis = dayStart
            add(Calendar.DAY_OF_MONTH, 1)
        }.timeInMillis
        val dao = database.posDao()
        val productId = dao.insertProductAndGetId(
            ProductEntity(
                name = "Stok Lama Tanpa HPP",
                sku = "UNKNOWN-HPP",
                priceRupiah = 5_000L,
                stockQuantity = 2L,
                updatedAtEpochMillis = timestamp,
                inventoryValueRupiah = null
            )
        )
        val posRepository = PosRepositoryImpl(
            database = database,
            nowProvider = { timestamp },
            timeZoneProvider = { timeZone }
        )
        val receipt = posRepository.checkout(
            CheckoutRequest(
                lines = listOf(CheckoutLine(productId, 1L)),
                paidRupiah = 5_000L
            )
        )
        assertNull(receipt.items.single().lineCostRupiah)

        // Establish HPP for remaining stock after the checkout, without altering the old sale line.
        assertEquals(
            1,
            dao.updateProductInventory(
                productId = productId,
                stockQuantity = 1L,
                inventoryValueRupiah = 9_000L
            )
        )
        val snapshot = ProfitIntelligenceRepositoryImpl(
            database = database,
            timeZoneProvider = { timeZone }
        ).observeProfitIntelligence(ProfitPeriod(dayStart, dayEnd)).first()

        assertEquals(ProfitCalculationStatus.PARTIAL, snapshot.summary.status)
        assertEquals(1L, snapshot.summary.hppCoverage.unknownLineCount.toLong())
        assertNull(snapshot.summary.costOfGoodsSoldRupiah)
        assertNull(snapshot.summary.grossProfitRupiah)
        assertEquals(HppCoverageStatus.NONE, snapshot.summary.hppCoverage.status)
        assertEquals(5_000L, snapshot.products.single().netSalesRupiah)
        assertNull(snapshot.products.single().grossProfitRupiah)
    }

    @Test
    fun boundedRoomAnalyticsAggregateFiveHundredSalesAndFiveHundredExpensesWithinBudget() = runBlocking {
        val dayStart = localTime(2026, Calendar.DECEMBER, 4, 0, 0)
        val dayEnd = Calendar.getInstance(timeZone).apply {
            timeInMillis = dayStart
            add(Calendar.DAY_OF_MONTH, 1)
        }.timeInMillis
        val sales = (1L..500L).map { id ->
            transaction(
                number = "LOAD-$id",
                timestamp = dayStart + 60_000L,
                subtotal = 1_000L
            ).copy(id = id)
        }
        val items = (1L..500L).map { id ->
            val productId = ((id - 1L) % 25L) + 1L
            TransactionItemEntity(
                id = id,
                transactionId = id,
                productId = productId,
                productNameSnapshot = "Produk Volume $productId",
                unitPriceRupiah = 1_000L,
                quantity = 1L,
                lineTotalRupiah = 1_000L,
                lineDiscountRupiah = 0L,
                lineCostRupiah = 500L
            )
        }
        val dao = database.posDao()
        dao.insertTransactionsForBackup(sales)
        dao.insertTransactionItemsForBackup(items)
        database.withTransaction {
            (1L..500L).forEach { id ->
                dao.insertOperatingExpense(
                    OperatingExpenseEntity(
                        id = id,
                        category = "SEWA",
                        description = "Biaya uji volume",
                        amountRupiah = 10_000L,
                        incurredAtEpochMillis = dayStart + 120_000L,
                        isVoided = false,
                        createdAtEpochMillis = dayStart + 120_000L,
                        updatedAtEpochMillis = dayStart + 120_000L
                    )
                )
            }
        }

        val rows = dao.observeProfitSaleLinesBetween(dayStart, dayEnd).first()
        assertEquals(500, rows.size)

        val startedAtNanos = System.nanoTime()
        val result = ProfitIntelligenceRepositoryImpl(
            database = database,
            timeZoneProvider = { timeZone }
        ).observeProfitIntelligence(ProfitPeriod(dayStart, dayEnd)).first()
        val elapsedMillis = (System.nanoTime() - startedAtNanos) / 1_000_000L

        assertEquals(500_000L, result.summary.netSalesRupiah)
        assertEquals(250_000L, result.summary.knownCogsRupiah)
        assertEquals(500, result.trend.single().transactionCount)
        assertEquals(500, result.expenses.expenseCount)
        assertEquals(5_000_000L, result.expenses.totalRupiah)
        assertEquals(25, result.products.size)
        assertTrue(
            "500 sales + 500 expenses exceeded the 5s analytics sanity budget: ${elapsedMillis}ms",
            elapsedMillis < 5_000L
        )
        println(
            "PROFIT_INTELLIGENCE_PERF sales=500 expenses=500 products=25 elapsedMs=$elapsedMillis"
        )
    }

    @Test
    fun periodSummaryAndDailyTrendUseLossEventDatesAndExcludeNonLossAdjustments() = runBlocking {
        val firstDayStart = localTime(2026, Calendar.DECEMBER, 4, 0, 0)
        val secondDayStart = Calendar.getInstance(timeZone).apply {
            timeInMillis = firstDayStart
            add(Calendar.DAY_OF_MONTH, 1)
        }.timeInMillis
        val thirdDayStart = Calendar.getInstance(timeZone).apply {
            timeInMillis = secondDayStart
            add(Calendar.DAY_OF_MONTH, 1)
        }.timeInMillis
        val dao = database.posDao()

        dao.insertInventoryAdjustment(
            inventoryAdjustment(
                adjustmentType = "LOSS",
                timestamp = firstDayStart + 60 * 60 * 1_000L,
                quantity = 2L,
                financialLossRupiah = 1_000L
            )
        )
        // A loss exactly at the next local-day boundary belongs to that day.
        dao.insertInventoryAdjustment(
            inventoryAdjustment(
                adjustmentType = "LOSS",
                timestamp = secondDayStart,
                quantity = 1L,
                financialLossRupiah = 2_000L
            )
        )
        dao.insertInventoryAdjustment(
            inventoryAdjustment(
                adjustmentType = "LOSS",
                timestamp = secondDayStart + 60 * 60 * 1_000L,
                quantity = 3L,
                financialLossRupiah = null
            )
        )
        // Even a populated amount on a non-LOSS adjustment must not become inventory loss.
        dao.insertInventoryAdjustment(
            inventoryAdjustment(
                adjustmentType = "COST_REVALUATION",
                timestamp = firstDayStart + 2 * 60 * 60 * 1_000L,
                quantity = 9L,
                financialLossRupiah = 90_000L
            )
        )
        // The selected period is end-exclusive.
        dao.insertInventoryAdjustment(
            inventoryAdjustment(
                adjustmentType = "LOSS",
                timestamp = thirdDayStart,
                quantity = 5L,
                financialLossRupiah = 45_000L
            )
        )

        val snapshot = ProfitIntelligenceRepositoryImpl(
            database = database,
            timeZoneProvider = { timeZone }
        ).observeProfitIntelligence(
            ProfitPeriod(firstDayStart, thirdDayStart)
        ).first()

        assertEquals(
            InventoryLossFacts(
                inventoryLossRupiah = 3_000L,
                knownInventoryLossRecordCount = 2L,
                unknownInventoryLossQuantity = 3L
            ),
            snapshot.summary.inventoryLossFacts
        )
        assertEquals(0L, snapshot.summary.netSalesRupiah)
        assertEquals(2, snapshot.trend.size)
        assertEquals(
            SalesPeriodCalculator.localDateKey(firstDayStart, timeZone),
            snapshot.trend[0].localDate
        )
        assertEquals(
            SalesPeriodCalculator.localDateKey(secondDayStart, timeZone),
            snapshot.trend[1].localDate
        )
        // No-sales daily operating result applies that day's known loss only.
        assertEquals(-1_000L, snapshot.trend[0].estimatedOperatingProfitRupiah)
        // The second day has a known subtotal plus an unknown loss quantity, so its
        // definitive operating result remains unavailable.
        assertNull(snapshot.trend[1].estimatedOperatingProfitRupiah)
        assertNull(snapshot.summary.estimatedOperatingProfitRupiah)
    }

    @Test
    fun lossInsertAndPersistedEditRefreshSummaryTrendAndRoomInvalidationFlow() = runBlocking {
        val dayStart = localTime(2026, Calendar.DECEMBER, 4, 0, 0)
        val dayEnd = Calendar.getInstance(timeZone).apply {
            timeInMillis = dayStart
            add(Calendar.DAY_OF_MONTH, 1)
        }.timeInMillis
        val period = ProfitPeriod(dayStart, dayEnd)
        val repository = ProfitIntelligenceRepositoryImpl(
            database = database,
            timeZoneProvider = { timeZone }
        )
        val snapshots = Channel<ProfitIntelligenceSnapshot>(Channel.UNLIMITED)
        val invalidations = Channel<Unit>(Channel.UNLIMITED)
        val snapshotJob = launch(start = CoroutineStart.UNDISPATCHED) {
            repository.observeProfitIntelligence(period).collect { snapshots.send(it) }
        }
        val invalidationJob = launch(start = CoroutineStart.UNDISPATCHED) {
            repository.observeProfitIntelligenceDataChanges().collect { invalidations.send(it) }
        }

        suspend fun awaitSnapshotForLossAmount(expectedAmount: Long): ProfitIntelligenceSnapshot =
            withTimeout(5_000L) {
                while (true) {
                    val candidate = snapshots.receive()
                    if (
                        candidate.summary.inventoryLossFacts?.inventoryLossRupiah == expectedAmount &&
                        candidate.trend.singleOrNull()?.estimatedOperatingProfitRupiah == -expectedAmount
                    ) {
                        return@withTimeout candidate
                    }
                }
                error("Unreachable")
            }

        try {
            val initial = withTimeout(5_000L) { snapshots.receive() }
            assertEquals(0L, initial.summary.inventoryLossFacts?.inventoryLossRupiah)
            assertEquals(0L, initial.trend.single().estimatedOperatingProfitRupiah)
            // Room createFlow emits its initial state as soon as collection starts.
            withTimeout(5_000L) { invalidations.receive() }

            val adjustmentId = database.posDao().insertInventoryAdjustment(
                inventoryAdjustment(
                    adjustmentType = "LOSS",
                    timestamp = dayStart + 60 * 60 * 1_000L,
                    quantity = 2L,
                    financialLossRupiah = 1_250L
                )
            )
            val afterInsert = awaitSnapshotForLossAmount(1_250L)
            assertEquals(-1_250L, afterInsert.trend.single().estimatedOperatingProfitRupiah)
            withTimeout(5_000L) { invalidations.receive() }

            // There is intentionally no public inventory-adjustment edit API in this phase.
            // Update the persisted row through SQLite to prove Room's table invalidation
            // observes an existing LOSS record changing, without changing stock-loss writes.
            database.withTransaction {
                database.openHelper.writableDatabase.execSQL(
                    "UPDATE inventory_adjustments SET financialLossRupiah = ? WHERE id = ?",
                    arrayOf(2_750L, adjustmentId)
                )
            }
            val afterUpdate = awaitSnapshotForLossAmount(2_750L)
            assertEquals(2_750L, afterUpdate.summary.inventoryLossFacts?.inventoryLossRupiah)
            assertEquals(-2_750L, afterUpdate.trend.single().estimatedOperatingProfitRupiah)
            withTimeout(5_000L) { invalidations.receive() }
        } finally {
            snapshotJob.cancelAndJoin()
            invalidationJob.cancelAndJoin()
            snapshots.close()
            invalidations.close()
        }
    }


    @Test
    fun selectedPeriodWithoutLossRowsMapsToCompleteZeroLossAtRepositoryBoundary() = runBlocking {
        val periodStart = localTime(2026, Calendar.DECEMBER, 4, 0, 0)
        val periodEnd = Calendar.getInstance(timeZone).apply {
            timeInMillis = periodStart
            add(Calendar.DAY_OF_MONTH, 1)
        }.timeInMillis

        val snapshot = ProfitIntelligenceRepositoryImpl(
            database = database,
            timeZoneProvider = { timeZone }
        ).observeProfitIntelligence(ProfitPeriod(periodStart, periodEnd)).first()

        assertEquals(
            InventoryLossFacts(0L, 0L, 0L),
            snapshot.summary.inventoryLossFacts
        )
        assertTrue(snapshot.summary.inventoryLossFacts!!.isComplete)
        assertEquals(0L, snapshot.summary.estimatedOperatingProfitRupiah)
    }

    @Test
    fun repositoryMapsKnownLossRowsToExactSummedRupiahAmount() = runBlocking {
        val dao = database.posDao()
        dao.insertInventoryAdjustment(
            inventoryAdjustment("LOSS", 1_100L, 2L, 12_750L)
        )
        dao.insertInventoryAdjustment(
            inventoryAdjustment("LOSS", 1_900L, 1L, 8_250L)
        )

        val snapshot = ProfitIntelligenceRepositoryImpl(
            database = database,
            timeZoneProvider = { timeZone }
        ).observeProfitIntelligence(ProfitPeriod(1_000L, 2_000L)).first()

        assertEquals(
            InventoryLossFacts(21_000L, 2L, 0L),
            snapshot.summary.inventoryLossFacts
        )
        assertEquals(-21_000L, snapshot.summary.estimatedOperatingProfitRupiah)
    }

    @Test
    fun explicitZeroLossRemainsCompleteKnownZeroInRepositorySnapshot() = runBlocking {
        database.posDao().insertInventoryAdjustment(
            inventoryAdjustment("LOSS", 1_500L, 4L, 0L)
        )

        val snapshot = ProfitIntelligenceRepositoryImpl(
            database = database,
            timeZoneProvider = { timeZone }
        ).observeProfitIntelligence(ProfitPeriod(1_000L, 2_000L)).first()
        val facts = snapshot.summary.inventoryLossFacts!!

        assertEquals(InventoryLossFacts(0L, 1L, 0L), facts)
        assertTrue(facts.isComplete)
        assertEquals(0L, snapshot.summary.estimatedOperatingProfitRupiah)
    }

    @Test
    fun nullFinancialLossMapsToUnknownQuantityWithoutInventingKnownAmount() = runBlocking {
        database.posDao().insertInventoryAdjustment(
            inventoryAdjustment("LOSS", 1_500L, 7L, null)
                .copy(inventoryValueChangeRupiah = -99_000L)
        )

        val snapshot = ProfitIntelligenceRepositoryImpl(
            database = database,
            timeZoneProvider = { timeZone }
        ).observeProfitIntelligence(ProfitPeriod(1_000L, 2_000L)).first()
        val facts = snapshot.summary.inventoryLossFacts!!

        assertEquals(0L, facts.inventoryLossRupiah)
        assertEquals(0L, facts.knownInventoryLossRecordCount)
        assertEquals(7L, facts.unknownInventoryLossQuantity)
        assertTrue(!facts.isComplete)
        assertNull(snapshot.summary.estimatedOperatingProfitRupiah)
    }

    @Test
    fun repositoryIncludesLossAtStartAndExcludesLossAtEndOfHalfOpenPeriod() = runBlocking {
        val periodStart = localTime(2026, Calendar.DECEMBER, 4, 0, 0)
        val periodEnd = Calendar.getInstance(timeZone).apply {
            timeInMillis = periodStart
            add(Calendar.DAY_OF_MONTH, 1)
        }.timeInMillis
        val dao = database.posDao()

        dao.insertInventoryAdjustment(
            inventoryAdjustment("LOSS", periodStart - 1L, 3L, 3_000L)
        )
        dao.insertInventoryAdjustment(
            inventoryAdjustment("LOSS", periodStart, 2L, 1_250L)
        )
        dao.insertInventoryAdjustment(
            inventoryAdjustment("LOSS", periodEnd, 5L, 9_000L)
        )

        val snapshot = ProfitIntelligenceRepositoryImpl(
            database = database,
            timeZoneProvider = { timeZone }
        ).observeProfitIntelligence(ProfitPeriod(periodStart, periodEnd)).first()

        assertEquals(
            InventoryLossFacts(1_250L, 1L, 0L),
            snapshot.summary.inventoryLossFacts
        )
        assertEquals(1, snapshot.trend.size)
        assertEquals(
            SalesPeriodCalculator.localDateKey(periodStart, timeZone),
            snapshot.trend.single().localDate
        )
        assertEquals(-1_250L, snapshot.trend.single().estimatedOperatingProfitRupiah)
    }

    @Test
    fun unrelatedNonLossAdjustmentLeavesExistingFinancialSnapshotUnchanged() = runBlocking {
        val saleTimestamp = localTime(2026, Calendar.DECEMBER, 4, 10, 0)
        val periodStart = SalesPeriodCalculator.startOfPeriod(
            SalesPeriodType.DAILY,
            saleTimestamp,
            timeZone
        )
        val periodEnd = Calendar.getInstance(timeZone).apply {
            timeInMillis = periodStart
            add(Calendar.DAY_OF_MONTH, 1)
        }.timeInMillis
        val dao = database.posDao()

        val saleId = dao.insertTransaction(
            transaction("NONLOSS-REGRESSION", saleTimestamp, 10_000L).copy(
                discountRupiah = 500L,
                totalRupiah = 9_500L,
                paidRupiah = 9_500L
            )
        )
        val saleItemId = 8_001L
        dao.insertTransactionItems(
            listOf(
                TransactionItemEntity(
                    id = saleItemId,
                    transactionId = saleId,
                    productId = 8_001L,
                    productNameSnapshot = "Produk Margin",
                    unitPriceRupiah = 10_000L,
                    quantity = 1L,
                    lineTotalRupiah = 10_000L,
                    lineDiscountRupiah = 500L,
                    lineCostRupiah = 4_000L
                )
            )
        )
        val returnId = dao.insertSalesReturn(
            SalesReturnEntity(
                returnNumber = "RET-NONLOSS-REGRESSION",
                sourceTransactionId = saleId,
                createdAtEpochMillis = saleTimestamp + 60 * 60 * 1_000L,
                salesReversalRupiah = 2_000L,
                taxReversalRupiah = 0L,
                refundCashRupiah = 2_000L,
                costReversalRupiah = 800L
            )
        )
        dao.insertSalesReturnItems(
            listOf(
                SalesReturnItemEntity(
                    id = 8_002L,
                    returnId = returnId,
                    sourceTransactionItemId = saleItemId,
                    productId = 8_001L,
                    productNameSnapshot = "Produk Margin",
                    quantity = 1L,
                    salesReversalRupiah = 2_000L,
                    taxReversalRupiah = 0L,
                    lineCostReversalRupiah = 800L,
                    restocked = true
                )
            )
        )
        dao.insertOperatingExpense(
            OperatingExpenseEntity(
                id = 8_003L,
                category = "SEWA",
                description = "Sewa periode uji",
                amountRupiah = 1_500L,
                incurredAtEpochMillis = saleTimestamp,
                isVoided = false
            )
        )

        val repository = ProfitIntelligenceRepositoryImpl(
            database = database,
            timeZoneProvider = { timeZone }
        )
        val period = ProfitPeriod(periodStart, periodEnd)
        val before = repository.observeProfitIntelligence(period).first()

        assertEquals(7_500L, before.summary.netSalesRupiah)
        assertEquals(2_000L, before.summary.salesReturnRupiah)
        assertEquals(1_500L, before.expenses.totalRupiah)
        assertEquals(1, before.expenses.expenseCount)
        assertEquals(1, before.products.size)
        assertEquals(7_500L, before.products.single().netSalesRupiah)
        assertEquals(3_200L, before.products.single().knownCogsRupiah)
        assertEquals(2_800L, before.summary.estimatedOperatingProfitRupiah)

        dao.insertInventoryAdjustment(
            inventoryAdjustment(
                "COST_REVALUATION",
                saleTimestamp + 2 * 60 * 60 * 1_000L,
                40L,
                88_888L
            ).copy(inventoryValueChangeRupiah = -88_888L)
        )

        val after = repository.observeProfitIntelligence(period).first()

        assertEquals(before.summary, after.summary)
        assertEquals(before.products, after.products)
        assertEquals(before.expenses, after.expenses)
        assertEquals(before.trend, after.trend)
        assertEquals(before.period, after.period)
        assertEquals(before, after)
    }

    @Test
    fun manyInventoryAdjustmentsUseTwoBoundedLossQueriesWithoutNPlusOneOrHistoryScan() = runBlocking {
        val periodStart = localTime(2026, Calendar.DECEMBER, 4, 0, 0)
        val periodEnd = Calendar.getInstance(timeZone).apply {
            timeInMillis = periodStart
            add(Calendar.DAY_OF_MONTH, 1)
        }.timeInMillis
        val dao = database.posDao()

        val selectedLosses = (1L..120L).map { index ->
            inventoryAdjustment("LOSS", periodStart + index * 60_000L, 1L, 100L)
        }
        val historicalLosses = (1L..120L).map { index ->
            inventoryAdjustment(
                "LOSS",
                periodStart - 2 * 24 * 60 * 60 * 1_000L + index * 60_000L,
                2L,
                200L
            )
        }
        val nonLossRows = (1L..30L).map { index ->
            inventoryAdjustment(
                "COST_REVALUATION",
                periodStart + index * 60_000L,
                3L,
                3_000L
            )
        }
        dao.insertInventoryAdjustmentsForBackup(selectedLosses + historicalLosses + nonLossRows)

        observedQueries.clear()
        val snapshot = ProfitIntelligenceRepositoryImpl(
            database = database,
            timeZoneProvider = { timeZone }
        ).observeProfitIntelligence(ProfitPeriod(periodStart, periodEnd)).first()

        val adjustmentSelects = observedQueries.filter { sql ->
            sql.trimStart().startsWith("SELECT", ignoreCase = true) &&
                sql.contains("inventory_adjustments", ignoreCase = true)
        }
        assertEquals(
            "Repository must issue one bounded summary query and one bounded event query, not one query per row.",
            2,
            adjustmentSelects.size
        )
        adjustmentSelects.forEach { sql ->
            val normalized = sql.replace(Regex("\\s+"), " ").lowercase()
            assertTrue(
                "Inventory-adjustment query is missing the inclusive lower bound: " + sql,
                normalized.contains("createdatepochmillis >= ?")
            )
            assertTrue(
                "Inventory-adjustment query is missing the exclusive upper bound: " + sql,
                normalized.contains("createdatepochmillis < ?")
            )
            assertTrue(
                "Inventory-adjustment query is not restricted to LOSS rows: " + sql,
                normalized.contains("adjustmenttype = 'loss'")
            )
            assertTrue(
                "Repository must not load every adjustment column: " + sql,
                !normalized.contains("select * from inventory_adjustments")
            )
        }
        assertEquals(12_000L, snapshot.summary.inventoryLossFacts?.inventoryLossRupiah)
        assertEquals(120L, snapshot.summary.inventoryLossFacts?.knownInventoryLossRecordCount)
        assertEquals(0L, snapshot.summary.inventoryLossFacts?.unknownInventoryLossQuantity)
        assertEquals(-12_000L, snapshot.summary.estimatedOperatingProfitRupiah)
        assertEquals(1, snapshot.trend.size)
    }


    private fun inventoryAdjustment(
        adjustmentType: String,
        timestamp: Long,
        quantity: Long,
        financialLossRupiah: Long?
    ) = InventoryAdjustmentEntity(
        productId = null,
        productNameSnapshot = "Produk uji",
        adjustmentType = adjustmentType,
        quantity = quantity,
        inventoryValueChangeRupiah = null,
        financialLossRupiah = financialLossRupiah,
        note = null,
        createdAtEpochMillis = timestamp
    )

    private fun transaction(
        number: String,
        timestamp: Long,
        subtotal: Long
    ) = SalesTransactionEntity(
        transactionNumber = number,
        createdAtEpochMillis = timestamp,
        subtotalRupiah = subtotal,
        discountRupiah = 0L,
        taxRupiah = 0L,
        totalRupiah = subtotal,
        paidRupiah = subtotal,
        changeRupiah = 0L
    )

    private fun localTime(
        year: Int,
        month: Int,
        day: Int,
        hour: Int,
        minute: Int
    ): Long = Calendar.getInstance(timeZone).apply {
        clear()
        set(year, month, day, hour, minute, 0)
        set(Calendar.MILLISECOND, 0)
    }.timeInMillis
}
