package id.berkahtigaputeri.basicpos.data.repository

import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import id.berkahtigaputeri.basicpos.data.local.BerkahPosDatabase
import id.berkahtigaputeri.basicpos.data.local.entity.ProductEntity
import id.berkahtigaputeri.basicpos.data.local.entity.SalesTransactionEntity
import id.berkahtigaputeri.basicpos.data.local.entity.TransactionItemEntity
import id.berkahtigaputeri.basicpos.domain.model.ProductCoverageStatus
import id.berkahtigaputeri.basicpos.domain.model.SalesForecastMethod
import id.berkahtigaputeri.basicpos.domain.model.SalesForecastStatus
import java.util.Calendar
import java.util.TimeZone
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class PredictiveRepositoryTest {
    private lateinit var database: BerkahPosDatabase
    private lateinit var previousDefaultTimeZone: TimeZone
    private val utc = TimeZone.getTimeZone("UTC")

    @Before
    fun setUp() {
        previousDefaultTimeZone = TimeZone.getDefault()
        TimeZone.setDefault(utc)
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        database = Room.inMemoryDatabaseBuilder(context, BerkahPosDatabase::class.java)
            .addCallback(BerkahPosDatabase.INVENTORY_LEDGER_IMMUTABILITY_CALLBACK)
            .allowMainThreadQueries()
            .build()
    }

    @After
    fun tearDown() {
        database.close()
        TimeZone.setDefault(previousDefaultTimeZone)
    }

    @Test
    fun repositoryExcludesPartialFirstAndCurrentDaysAndBuildsForecastAndProductCoverage() = runBlocking {
        val dao = database.posDao()
        val productId = 7L
        val calendar = Calendar.getInstance(utc).apply {
            clear()
            set(2026, Calendar.JANUARY, 1, 0, 0, 0)
        }
        val firstDateStart = calendar.timeInMillis
        val todayStart = firstDateStart + 59L * MILLIS_PER_DAY
        val now = todayStart + 12L * 60L * 60L * 1_000L

        dao.upsertProduct(
            ProductEntity(
                id = productId,
                name = "Kopi",
                sku = "KOPI-7",
                priceRupiah = 10_000L,
                stockQuantity = 100L,
                updatedAtEpochMillis = firstDateStart
            )
        )

        // January 1 to February 28 are complete historical transaction dates.
        for (dayIndex in 0..58) {
            val transactionId = dao.insertTransaction(
                transaction(
                    number = "HIST-$dayIndex",
                    timestamp = firstDateStart + dayIndex.toLong() * MILLIS_PER_DAY + NOON_MILLIS,
                    subtotal = 10_000L,
                    discount = 1_000L,
                    tax = 2_000L,
                    total = 11_000L
                )
            )
            dao.insertTransactionItems(
                listOf(
                    TransactionItemEntity(
                        transactionId = transactionId,
                        productId = productId,
                        productNameSnapshot = "Kopi snapshot",
                        skuSnapshot = "KOPI-7",
                        unitPriceRupiah = 5_000L,
                        quantity = 2L,
                        lineTotalRupiah = 10_000L
                    )
                )
            )
        }

        // A large partial-current-day transaction must not enter training or product history.
        val currentDayId = dao.insertTransaction(
            transaction(
                number = "CURRENT-DAY",
                timestamp = todayStart + NOON_MILLIS,
                subtotal = 1_000_000L,
                discount = 0L,
                tax = 0L,
                total = 1_000_000L
            )
        )
        dao.insertTransactionItems(
            listOf(
                TransactionItemEntity(
                    transactionId = currentDayId,
                    productId = productId,
                    productNameSnapshot = "Kopi snapshot",
                    skuSnapshot = "KOPI-7",
                    unitPriceRupiah = 5_000L,
                    quantity = 50L,
                    lineTotalRupiah = 250_000L
                )
            )
        )

        val repository = PosRepositoryImpl(
            database = database,
            nowProvider = { now },
            timeZoneProvider = { utc }
        )
        val summary = repository.observePredictiveIntelligence().first()

        assertEquals(SalesForecastStatus.AVAILABLE, summary.forecast.status)
        assertEquals(58, summary.forecast.historyCoverageDays)
        assertEquals("2026-01-02", summary.forecast.coverageStartDate)
        assertEquals("2026-02-28", summary.forecast.coverageEndDate)
        assertEquals(4, summary.forecast.validationWindowCount)
        assertEquals(28, summary.forecast.validationDayCount)
        assertEquals(SalesForecastMethod.SEASONAL_NAIVE, summary.forecast.method)
        assertEquals(63_000L, summary.forecast.totalForecastRupiah)
        assertTrue(summary.forecast.dailyForecasts.all { it.turnoverRupiah == 9_000L })

        val product = summary.productVelocity.single()
        assertEquals(productId, product.productId)
        assertEquals(ProductCoverageStatus.ELIGIBLE, product.status)
        assertEquals(56L, product.unitsSoldInWindow)
        assertEquals(28L, product.distinctSalesDates)
        assertEquals(100L, product.currentStockQuantity)
        assertEquals("50.0", product.estimatedCoverageDays?.toPlainString())

        assertTrue(summary.anomalies.candidates.isEmpty())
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

    private companion object {
        const val MILLIS_PER_DAY = 86_400_000L
        const val NOON_MILLIS = 43_200_000L
    }
}
