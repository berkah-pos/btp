package id.berkahtigaputeri.basicpos.data.local

import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import id.berkahtigaputeri.basicpos.data.local.entity.SalesTransactionEntity
import id.berkahtigaputeri.basicpos.data.local.entity.TransactionItemEntity
import id.berkahtigaputeri.basicpos.data.local.dao.DailySalesGrowthProjection
import id.berkahtigaputeri.basicpos.data.repository.PosRepositoryImpl
import id.berkahtigaputeri.basicpos.domain.model.CheckoutLine
import id.berkahtigaputeri.basicpos.domain.model.CheckoutRequest
import id.berkahtigaputeri.basicpos.domain.model.Product
import id.berkahtigaputeri.basicpos.domain.model.SalesGrowthSummary
import id.berkahtigaputeri.basicpos.domain.model.SalesPeriodType
import java.util.TimeZone
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class SalesGrowthAggregationTest {
    private lateinit var database: BerkahPosDatabase

    @Before
    fun setUp() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        database = Room.inMemoryDatabaseBuilder(context, BerkahPosDatabase::class.java)
            .allowMainThreadQueries()
            .build()
    }

    @After
    fun tearDown() {
        database.close()
    }

    @Test
    fun aggregationSubtractsDiscountExcludesTaxAndUsesIdenticalExclusiveRanges() = runBlocking {
        val dao = database.posDao()
        dao.insertTransaction(transaction("OUTSIDE-START", 999L, 90_000L, 0L, 0L, 90_000L))
        dao.insertTransaction(transaction("OPEN-1", 1_000L, 1_000L, 100L, 200L, 1_100L))
        dao.insertTransaction(transaction("OPEN-2", 1_499L, 2_000L, 500L, 300L, 1_800L))
        dao.insertTransaction(transaction("CLOSE-1", 1_500L, 3_000L, 0L, 500L, 3_500L))
        dao.insertTransaction(transaction("CLOSE-2", 1_999L, 4_000L, 1_000L, 700L, 3_700L))
        dao.insertTransaction(transaction("OUTSIDE-END", 2_000L, 90_000L, 0L, 0L, 90_000L))

        val rows = dao.observeDailySalesGrowthBetween(
            startInclusive = 1_000L,
            endExclusive = 2_000L,
            comparisonCutoffEpochMillis = 1_500L
        ).first()

        val open = rows.single { it.cutoffSegment == 0 }
        val close = rows.single { it.cutoffSegment == 1 }
        assertEquals(2_400L, open.salesAmountRupiah)
        assertEquals(2L, open.transactionCount)
        assertEquals(6_000L, close.salesAmountRupiah)
        assertEquals(2L, close.transactionCount)

        // The original dashboard definition is deliberately unchanged: it still sums totalRupiah.
        assertEquals(10_100L, dao.observeSalesBetween(1_000L, 2_000L).first())
        assertEquals(4L, dao.observeTransactionCountBetween(1_000L, 2_000L).first())
    }

    @Test
    fun pendingQrisSummaryIncludesAllOutstandingQrisRegardlessOfCreationDate() = runBlocking {
        val dao = database.posDao()
        dao.insertTransaction(transaction("PAID-CASH", 1_100L, 10_000L, 0L, 0L, 10_000L))
        dao.insertTransaction(
            transaction("PAID-QRIS", 1_150L, 5_000L, 0L, 0L, 5_000L)
                .copy(paymentMethod = "QRIS_STATIC")
        )
        dao.insertTransaction(
            transaction("PENDING-QRIS-OLD", 900L, 9_000L, 0L, 0L, 9_000L)
                .copy(paymentMethod = "QRIS_STATIC", paymentStatus = "PENDING_VERIFICATION", paidRupiah = 0L)
        )
        dao.insertTransaction(
            transaction("PENDING-QRIS-1", 1_250L, 20_000L, 0L, 0L, 20_000L)
                .copy(paymentMethod = "QRIS_STATIC", paymentStatus = "PENDING_VERIFICATION", paidRupiah = 0L)
        )
        dao.insertTransaction(
            transaction("PENDING-QRIS-2", 1_500L, 7_000L, 0L, 0L, 7_000L)
                .copy(paymentMethod = "QRIS_STATIC", paymentStatus = "PENDING_VERIFICATION", paidRupiah = 0L)
        )
        dao.insertTransaction(
            transaction("PENDING-PERSONAL-QRIS", 1_750L, 4_000L, 0L, 0L, 4_000L)
                .copy(
                    paymentMethod = "PERSONAL_QRIS_TRANSFER",
                    paymentStatus = "PENDING_VERIFICATION",
                    paidRupiah = 0L,
                    paymentReference = null,
                    paymentConfirmedAtEpochMillis = null
                )
        )

        val pending = dao.observePendingQrisSummary().first()
        assertEquals(4L, pending.transactionCount)
        assertEquals(40_000L, pending.totalRupiah)

        // Pending amounts from every date stay outside paid revenue and transaction counts.
        assertEquals(15_000L, dao.observeSalesBetween(1_000L, 2_000L).first())
        assertEquals(2L, dao.observeTransactionCountBetween(1_000L, 2_000L).first())
    }

    @Test
    fun dashboardSummarySeparatesPendingSalesUntilPersonalTransferBecomesPaid() = runBlocking {
        val now = System.currentTimeMillis()
        val dao = database.posDao()
        dao.insertTransaction(transaction("PAID-CASH-TODAY", now, 10_000L, 0L, 0L, 10_000L))
        dao.insertTransaction(
            transaction("PENDING-QRIS-TODAY", now + 1L, 20_000L, 0L, 0L, 20_000L)
                .copy(
                    paymentMethod = "QRIS_STATIC",
                    paymentStatus = "PENDING_VERIFICATION",
                    paidRupiah = 0L
                )
        )
        val personalTransferId = dao.insertTransaction(
            transaction("PENDING-PERSONAL-TODAY", now + 2L, 15_000L, 0L, 0L, 15_000L)
                .copy(
                    paymentMethod = "PERSONAL_QRIS_TRANSFER",
                    paymentStatus = "PENDING_VERIFICATION",
                    paidRupiah = 0L,
                    paymentReference = null,
                    paymentConfirmedAtEpochMillis = null
                )
        )
        dao.insertTransactionItems(
            listOf(
                TransactionItemEntity(
                    transactionId = personalTransferId,
                    productNameSnapshot = "Personal QRIS item",
                    unitPriceRupiah = 15_000L,
                    quantity = 1L,
                    lineTotalRupiah = 15_000L,
                    lineCostRupiah = 9_000L,
                    unitCostRupiah = 9_000L
                )
            )
        )

        val repository = PosRepositoryImpl(
            database = database,
            nowProvider = { now },
            timeZoneProvider = { TimeZone.getDefault() }
        )
        val pendingSummary = repository.observeDashboardSummary().first()

        assertEquals(10_000L, pendingSummary.totalSalesTodayRupiah)
        assertEquals(1L, pendingSummary.transactionCountToday)
        assertEquals(2L, pendingSummary.pendingQrisTransactionCount)
        assertEquals(35_000L, pendingSummary.pendingQrisTotalRupiah)

        val beforeConfirmation = dao.observeProfitLossBetween(
            now - 1_000L,
            now + 60_000L
        ).first()
        assertEquals(1L, beforeConfirmation.transactionCount)
        assertEquals(10_000L, beforeConfirmation.grossSalesRupiah)
        assertEquals(0L, beforeConfirmation.grossHppRupiah)

        // The merchant-statement reconciliation feed stays restricted to QRIS_STATIC.
        assertEquals(1, dao.observePendingQrisSales().first().size)
        assertTrue(
            dao.getPendingQrisTransactionCandidates(
                15_000L,
                now,
                now + 60_000L
            ).none { it.id == personalTransferId }
        )

        assertEquals(
            1,
            dao.confirmPendingPersonalQrisTransfer(
                transactionId = personalTransferId,
                expectedTotalRupiah = 15_000L,
                paymentConfirmedAtEpochMillis = now + 3L
            )
        )

        val confirmedSummary = repository.observeDashboardSummary().first()
        assertEquals(25_000L, confirmedSummary.totalSalesTodayRupiah)
        assertEquals(2L, confirmedSummary.transactionCountToday)
        assertEquals(1L, confirmedSummary.pendingQrisTransactionCount)
        assertEquals(20_000L, confirmedSummary.pendingQrisTotalRupiah)

        val afterConfirmation = dao.observeProfitLossBetween(
            now - 1_000L,
            now + 60_000L
        ).first()
        assertEquals(2L, afterConfirmation.transactionCount)
        assertEquals(25_000L, afterConfirmation.grossSalesRupiah)
        assertEquals(9_000L, afterConfirmation.grossHppRupiah)
        assertEquals(
            16_000L,
            afterConfirmation.grossSalesRupiah - afterConfirmation.grossHppRupiah
        )
    }

    @Test
    fun observableSalesGrowthAggregationUpdatesAfterNewTransaction() = runBlocking {
        val dao = database.posDao()
        val emissions = Channel<List<DailySalesGrowthProjection>>(Channel.UNLIMITED)
        val job = launch {
            dao.observeDailySalesGrowthBetween(
                startInclusive = 0L,
                endExclusive = 10_000L,
                comparisonCutoffEpochMillis = 5_000L
            ).collect { emissions.send(it) }
        }

        try {
            val initial = withTimeout(5_000L) { emissions.receive() }
            assertTrue(initial.isEmpty())

            dao.insertTransaction(transaction("NEW-SALE", 6_000L, 15_000L, 2_000L, 1_000L, 14_000L))
            val updated = withTimeout(5_000L) { emissions.receive() }
            assertEquals(1, updated.size)
            assertEquals(13_000L, updated.single().salesAmountRupiah)
            assertEquals(1L, updated.single().transactionCount)
            assertEquals(1, updated.single().cutoffSegment)
        } finally {
            job.cancelAndJoin()
            emissions.close()
        }
    }


    @Test
    fun repositoryRefreshesGrowthWindowImmediatelyAfterCheckout() = runBlocking {
        val repository = PosRepositoryImpl(
            database = database,
            nowProvider = { System.currentTimeMillis() },
            timeZoneProvider = { TimeZone.getDefault() }
        )
        repository.saveProduct(
            Product(
                name = "Produk uji pertumbuhan",
                priceRupiah = 1_000L,
                stockQuantity = 5L,
                inputAverageCostRupiah = 600L
            )
        )
        val product = repository.observeProducts().first().single()
        val emissions = Channel<SalesGrowthSummary>(Channel.UNLIMITED)
        val job = launch {
            repository.observeSalesGrowth(SalesPeriodType.DAILY)
                .collect { emissions.send(it) }
        }

        try {
            val initial = withTimeout(5_000L) { emissions.receive() }
            assertEquals(0L, initial.candles.last().closeTransactionCount)

            repository.checkout(
                CheckoutRequest(
                    lines = listOf(CheckoutLine(productId = product.id, quantity = 1L)),
                    discountRupiah = 100L,
                    taxRupiah = 50L,
                    paidRupiah = 950L
                )
            )

            val updated = withTimeout(5_000L) {
                var candidate: SalesGrowthSummary
                do {
                    candidate = emissions.receive()
                } while (candidate.candles.last().closeTransactionCount != 1L)
                candidate
            }
            assertEquals(900L, updated.candles.last().closeSalesAmountRupiah)
            assertEquals(1L, updated.candles.last().closeTransactionCount)
        } finally {
            job.cancelAndJoin()
            emissions.close()
        }
    }

    private fun transaction(
        number: String,
        timestamp: Long,
        subtotal: Long,
        discount: Long,
        tax: Long,
        total: Long
    ) = SalesTransactionEntity(
        transactionNumber = number,
        createdAtEpochMillis = timestamp,
        subtotalRupiah = subtotal,
        discountRupiah = discount,
        taxRupiah = tax,
        totalRupiah = total,
        paidRupiah = total,
        changeRupiah = 0L
    )
}
