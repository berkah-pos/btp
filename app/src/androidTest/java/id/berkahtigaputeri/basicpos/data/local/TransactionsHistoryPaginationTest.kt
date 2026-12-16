package id.berkahtigaputeri.basicpos.data.local

import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import id.berkahtigaputeri.basicpos.data.local.entity.SalesTransactionEntity
import id.berkahtigaputeri.basicpos.data.repository.PosRepositoryImpl
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class TransactionsHistoryPaginationTest {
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
    fun boundedHistoryPagesHaveStableOrderNoDuplicateBoundariesAndCompleteCounts() = runBlocking {
        val dao = database.posDao()
        repeat(105) { index ->
            val pending = index % 3 == 0
            dao.insertTransaction(
                SalesTransactionEntity(
                    transactionNumber = "PAGE-${index.toString().padStart(3, '0')}",
                    // Several rows share timestamps to exercise the stable id tie-breaker.
                    createdAtEpochMillis = 1_000L + (index / 5) * 1_000L,
                    subtotalRupiah = 10_000L,
                    discountRupiah = 0L,
                    taxRupiah = 0L,
                    totalRupiah = 10_000L,
                    paidRupiah = if (pending) 0L else 10_000L,
                    changeRupiah = 0L,
                    paymentMethod = if (pending) "QRIS_STATIC" else "CASH",
                    paymentStatus = if (pending) "PENDING_VERIFICATION" else "PAID"
                )
            )
        }
        dao.insertTransaction(
            SalesTransactionEntity(
                transactionNumber = "OTHER-ONLY",
                createdAtEpochMillis = 99_000L,
                subtotalRupiah = 500L,
                discountRupiah = 0L,
                taxRupiah = 0L,
                totalRupiah = 500L,
                paidRupiah = 500L,
                changeRupiah = 0L
            )
        )

        val firstPage = repository.observeTransactions("PAGE", limit = 50).first()
        val secondPage = repository.observeTransactions("PAGE", limit = 100).first()
        val completeHistory = repository.observeTransactions("PAGE", limit = 200).first()
        val matchingCounts = repository.observeTransactionHistoryCounts("PAGE").first()
        val allCounts = repository.observeTransactionHistoryCounts("").first()

        assertEquals(50, firstPage.size)
        assertEquals(100, secondPage.size)
        assertEquals(105, completeHistory.size)
        assertEquals(firstPage.map { it.id }, secondPage.take(50).map { it.id })
        assertEquals(secondPage.map { it.id }, completeHistory.take(100).map { it.id })
        assertEquals(completeHistory.size, completeHistory.map { it.id }.distinct().size)
        assertTrue(
            completeHistory.zipWithNext().all { (newer, older) ->
                newer.createdAtEpochMillis > older.createdAtEpochMillis ||
                    (newer.createdAtEpochMillis == older.createdAtEpochMillis && newer.id > older.id)
            }
        )
        assertTrue(completeHistory.all { it.transactionNumber.startsWith("PAGE-") })
        assertEquals(105L, matchingCounts.totalCount)
        assertEquals(70L, matchingCounts.paidCount)
        assertEquals(35L, matchingCounts.pendingCount)
        assertEquals(106L, allCounts.totalCount)
    }
}
