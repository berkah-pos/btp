package id.berkahtigaputeri.basicpos.data.repository

import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import id.berkahtigaputeri.basicpos.data.local.BerkahPosDatabase
import id.berkahtigaputeri.basicpos.domain.model.Product
import id.berkahtigaputeri.basicpos.domain.model.StockLossRequest
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

@RunWith(AndroidJUnit4::class)
class StockLossSubmissionTest {
    private lateinit var database: BerkahPosDatabase
    private lateinit var repository: PosRepositoryImpl

    @Before
    fun setUp() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        database = Room.inMemoryDatabaseBuilder(context, BerkahPosDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        repository = PosRepositoryImpl(database)
    }

    @After
    fun tearDown() {
        database.close()
    }

    @Test
    fun concurrentIdenticalSubmissionIsRejectedButLaterIntentionalSubmissionStillWorks() = runBlocking {
        val product = insertProduct("LOSS-IDEMPOTENT-01", stock = 5L)
        val enteredTimestamp = CountDownLatch(1)
        val releaseTimestamp = CountDownLatch(1)
        val holdFirstTimestamp = AtomicBoolean(true)
        val guardedRepository = PosRepositoryImpl(
            database = database,
            nowProvider = {
                if (holdFirstTimestamp.compareAndSet(true, false)) {
                    enteredTimestamp.countDown()
                    check(releaseTimestamp.await(10, TimeUnit.SECONDS)) {
                        "Timed out waiting to release the test stock-loss transaction."
                    }
                }
                System.currentTimeMillis()
            }
        )
        val request = StockLossRequest(product.id, quantity = 1L, note = "Barang rusak")

        val first = async(Dispatchers.IO) {
            runCatching { guardedRepository.recordStockLoss(request) }
        }
        assertTrue("The first request did not reach its write boundary.", enteredTimestamp.await(5, TimeUnit.SECONDS))

        val repeatedWhileActive = runCatching {
            guardedRepository.recordStockLoss(request)
        }
        assertTrue(repeatedWhileActive.isFailure)
        assertTrue(
            repeatedWhileActive.exceptionOrNull()?.message.orEmpty()
                .contains("sedang diproses")
        )

        releaseTimestamp.countDown()
        assertTrue(first.await().isSuccess)

        // The in-flight guard must not become permanent deduplication: a new action
        // using the same product, quantity and reason is allowed after completion.
        guardedRepository.recordStockLoss(request)

        val losses = database.posDao().getAllInventoryAdjustmentsForBackup()
            .filter { it.adjustmentType == "LOSS" }
        val retained = repository.observeProducts().first().single { it.id == product.id }
        assertEquals(2, losses.size)
        assertEquals(3L, retained.stockQuantity)
        assertEquals(6_000L, retained.inventoryValueRupiah)
    }

    @Test
    fun concurrentDifferentLossRequestsCannotOverDeductStock() = runBlocking {
        val product = insertProduct("LOSS-CONCURRENT-02", stock = 3L)
        val requests = listOf(
            StockLossRequest(product.id, quantity = 2L, note = "Barang rusak"),
            StockLossRequest(product.id, quantity = 2L, note = "Barang kedaluwarsa")
        )

        val outcomes = requests.map { request ->
            async(Dispatchers.IO) {
                runCatching { repository.recordStockLoss(request) }
            }
        }.awaitAll()

        assertEquals(1, outcomes.count { it.isSuccess })
        assertEquals(1, outcomes.count { it.isFailure })
        val retained = repository.observeProducts().first().single { it.id == product.id }
        val losses = database.posDao().getAllInventoryAdjustmentsForBackup()
            .filter { it.adjustmentType == "LOSS" }
        assertEquals(1L, retained.stockQuantity)
        assertEquals(1, losses.size)
        assertEquals(2L, losses.single().quantity)
    }

    @Test
    fun failedLossAdjustmentInsertRollsBackStockAndAllowsLaterRetry() = runBlocking {
        val product = insertProduct("LOSS-ROLLBACK-03", stock = 4L)
        val request = StockLossRequest(product.id, quantity = 2L, note = "Barang rusak")
        val before = repository.observeProducts().first().single { it.id == product.id }

        database.openHelper.writableDatabase.execSQL(
            """
            CREATE TRIGGER fail_stock_loss_insert
            BEFORE INSERT ON inventory_adjustments
            WHEN NEW.adjustmentType = 'LOSS'
            BEGIN
                SELECT RAISE(ABORT, 'simulated stock-loss adjustment insert failure');
            END
            """.trimIndent()
        )
        val failed = runCatching { repository.recordStockLoss(request) }

        assertTrue(failed.isFailure)
        val afterFailure = repository.observeProducts().first().single { it.id == product.id }
        val lossRowsAfterFailure = database.posDao().getAllInventoryAdjustmentsForBackup()
            .filter { it.adjustmentType == "LOSS" }
        assertEquals(before.stockQuantity, afterFailure.stockQuantity)
        assertEquals(before.inventoryValueRupiah, afterFailure.inventoryValueRupiah)
        assertTrue(lossRowsAfterFailure.isEmpty())

        database.openHelper.writableDatabase.execSQL("DROP TRIGGER fail_stock_loss_insert")
        repository.recordStockLoss(request)

        val afterRetry = repository.observeProducts().first().single { it.id == product.id }
        val lossRowsAfterRetry = database.posDao().getAllInventoryAdjustmentsForBackup()
            .filter { it.adjustmentType == "LOSS" }
        assertEquals(2L, afterRetry.stockQuantity)
        assertEquals(4_000L, afterRetry.inventoryValueRupiah)
        assertEquals(1, lossRowsAfterRetry.size)
        assertEquals(2L, lossRowsAfterRetry.single().quantity)
        assertEquals("Barang rusak", lossRowsAfterRetry.single().note)
        assertEquals(4_000L, lossRowsAfterRetry.single().financialLossRupiah)
    }

    private suspend fun insertProduct(sku: String, stock: Long): Product {
        repository.saveProduct(
            Product(
                name = "Produk $sku",
                sku = sku,
                priceRupiah = 5_000L,
                stockQuantity = stock,
                inputAverageCostRupiah = 2_000L
            )
        )
        return repository.observeProducts().first().single { it.sku == sku }
    }
}
