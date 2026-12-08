package id.berkahtigaputeri.basicpos.data.local

import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import id.berkahtigaputeri.basicpos.data.local.dao.DailyPredictiveSalesProjection
import id.berkahtigaputeri.basicpos.data.local.entity.ProductEntity
import id.berkahtigaputeri.basicpos.data.local.entity.SalesTransactionEntity
import id.berkahtigaputeri.basicpos.data.local.entity.TransactionItemEntity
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
class PredictiveAggregationTest {
    private lateinit var database: BerkahPosDatabase

    @Before
    fun setUp() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        database = Room.inMemoryDatabaseBuilder(context, BerkahPosDatabase::class.java)
            .addCallback(BerkahPosDatabase.INVENTORY_LEDGER_IMMUTABILITY_CALLBACK)
            .allowMainThreadQueries()
            .build()
    }

    @After
    fun tearDown() {
        database.close()
    }

    @Test
    fun dailyPredictiveTurnoverSubtractsDiscountExcludesTaxAndUsesHalfOpenRange() = runBlocking {
        val dao = database.posDao()
        dao.insertTransaction(transaction("BEFORE", 999L, 90_000L, 0L, 0L, 90_000L))
        dao.insertTransaction(transaction("START", 1_000L, 1_000L, 100L, 200L, 1_100L))
        dao.insertTransaction(transaction("INSIDE", 1_999L, 2_000L, 500L, 300L, 1_800L))
        dao.insertTransaction(transaction("END", 2_000L, 90_000L, 0L, 0L, 90_000L))

        val rows = dao.observeDailyPredictiveSalesBetween(1_000L, 2_000L).first()

        assertEquals(1, rows.size)
        assertEquals(2_400L, rows.single().turnoverRupiah)
        assertEquals(2L, rows.single().transactionCount)
    }

    @Test
    fun productVelocityUsesTransactionTimeAndOnlyCurrentProductIds() = runBlocking {
        val dao = database.posDao()
        dao.upsertProduct(
            ProductEntity(
                id = 1L,
                name = "Kopi",
                sku = "KOPI-01",
                priceRupiah = 10_000L,
                stockQuantity = 8L,
                updatedAtEpochMillis = 0L
            )
        )
        dao.upsertProduct(
            ProductEntity(
                id = 2L,
                name = "Produk tanpa penjualan",
                sku = null,
                priceRupiah = 5_000L,
                stockQuantity = 0L,
                updatedAtEpochMillis = 0L
            )
        )

        val firstTransactionId = dao.insertTransaction(
            transaction("PREDICTIVE-1", 1_000L, 5_000L, 0L, 0L, 5_000L)
        )
        val secondTransactionId = dao.insertTransaction(
            transaction("PREDICTIVE-2", 86_401_000L, 7_000L, 0L, 0L, 7_000L)
        )
        val endTransactionId = dao.insertTransaction(
            transaction("PREDICTIVE-END", 172_800_000L, 9_000L, 0L, 0L, 9_000L)
        )

        dao.insertTransactionItems(
            listOf(
                item(firstTransactionId, productId = 1L, quantity = 2L),
                item(firstTransactionId, productId = null, quantity = 100L),
                item(firstTransactionId, productId = 999L, quantity = 99L),
                item(secondTransactionId, productId = 1L, quantity = 3L),
                item(endTransactionId, productId = 1L, quantity = 7L)
            )
        )

        val rows = dao.observeProductSalesVelocityBetween(
            startInclusive = 1_000L,
            endExclusive = 172_800_000L
        ).first()

        assertEquals(setOf(1L, 2L), rows.map { it.productId }.toSet())
        val coffee = rows.single { it.productId == 1L }
        assertEquals("Kopi", coffee.productName)
        assertEquals("KOPI-01", coffee.sku)
        assertEquals(8L, coffee.currentStockQuantity)
        assertEquals(5L, coffee.unitsSold)
        assertEquals(2L, coffee.distinctSalesDates)

        val noSales = rows.single { it.productId == 2L }
        assertEquals(0L, noSales.unitsSold)
        assertEquals(0L, noSales.distinctSalesDates)
        assertEquals(0L, noSales.currentStockQuantity)
    }

    @Test
    fun dailyObservationFlowInvalidatesAfterTransactionInsert() = runBlocking {
        val dao = database.posDao()
        val emissions = Channel<List<DailyPredictiveSalesProjection>>(Channel.UNLIMITED)
        val job = launch {
            dao.observeDailyPredictiveSalesBetween(0L, 10_000L)
                .collect { emissions.send(it) }
        }

        try {
            val initial = withTimeout(5_000L) { emissions.receive() }
            assertTrue(initial.isEmpty())

            dao.insertTransaction(
                transaction("NEW-PREDICTIVE-SALE", 5_000L, 15_000L, 2_000L, 1_000L, 14_000L)
            )
            val updated = withTimeout(5_000L) { emissions.receive() }
            assertEquals(1, updated.size)
            assertEquals(13_000L, updated.single().turnoverRupiah)
            assertEquals(1L, updated.single().transactionCount)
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

    private fun item(
        transactionId: Long,
        productId: Long?,
        quantity: Long
    ) = TransactionItemEntity(
        transactionId = transactionId,
        productId = productId,
        productNameSnapshot = "Snapshot",
        skuSnapshot = null,
        unitPriceRupiah = 1_000L,
        quantity = quantity,
        lineTotalRupiah = quantity * 1_000L
    )
}
