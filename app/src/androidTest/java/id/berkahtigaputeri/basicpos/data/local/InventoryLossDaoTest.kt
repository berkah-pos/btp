package id.berkahtigaputeri.basicpos.data.local

import android.database.sqlite.SQLiteException
import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import id.berkahtigaputeri.basicpos.data.local.entity.InventoryAdjustmentEntity
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class InventoryLossDaoTest {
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
    fun emptyPeriodReturnsZeroKnownLossAndZeroUnknownQuantity() = runBlocking {
        val result = database.posDao()
            .observeProfitLossBetween(START_INCLUSIVE, END_EXCLUSIVE)
            .first()

        assertEquals(0L, result.inventoryLossRupiah)
        assertEquals(0L, result.knownInventoryLossRecordCount)
        assertEquals(0L, result.unknownInventoryLossQuantity)
    }

    @Test
    fun lossWithPositiveFinancialAmountContributesExactKnownAmount() = runBlocking {
        insertLoss(timestamp = 1_500L, quantity = 3L, financialLossRupiah = 12_750L)

        val result = readProfitLoss()

        assertEquals(12_750L, result.inventoryLossRupiah)
        assertEquals(1L, result.knownInventoryLossRecordCount)
        assertEquals(0L, result.unknownInventoryLossQuantity)
    }

    @Test
    fun lossWithExplicitZeroAmountIsKnownZeroAndNotUnknown() = runBlocking {
        insertLoss(timestamp = 1_500L, quantity = 4L, financialLossRupiah = 0L)

        val result = readProfitLoss()

        assertEquals(0L, result.inventoryLossRupiah)
        assertEquals(1L, result.knownInventoryLossRecordCount)
        assertEquals(0L, result.unknownInventoryLossQuantity)
    }

    @Test
    fun lossWithNullFinancialAmountAddsQuantityToUnknownWithoutFabricatingAmount() = runBlocking {
        insertLoss(
            timestamp = 1_500L,
            quantity = 7L,
            financialLossRupiah = null,
            inventoryValueChangeRupiah = -99_000L
        )

        val result = readProfitLoss()

        assertEquals(0L, result.inventoryLossRupiah)
        assertEquals(0L, result.knownInventoryLossRecordCount)
        assertEquals(7L, result.unknownInventoryLossQuantity)
    }

    @Test
    fun mixedKnownAndUnknownLossRowsAggregateAmountAndQuantityIndependently() = runBlocking {
        insertLoss(timestamp = 1_100L, quantity = 2L, financialLossRupiah = 1_250L)
        insertLoss(timestamp = 1_200L, quantity = 5L, financialLossRupiah = 0L)
        insertLoss(timestamp = 1_300L, quantity = 3L, financialLossRupiah = null)
        insertLoss(timestamp = 1_400L, quantity = 4L, financialLossRupiah = null)

        val result = readProfitLoss()

        assertEquals(1_250L, result.inventoryLossRupiah)
        assertEquals(2L, result.knownInventoryLossRecordCount)
        assertEquals(7L, result.unknownInventoryLossQuantity)
    }

    @Test
    fun nonLossAdjustmentTypesAreExcludedEvenWhenFinancialAmountsArePopulated() = runBlocking {
        listOf("OPENING", "COST_BASELINE", "COST_REVALUATION", "PURCHASE", "TRANSFER")
            .forEachIndexed { index, type ->
                database.posDao().insertInventoryAdjustment(
                    adjustment(
                        adjustmentType = type,
                        timestamp = 1_100L + index,
                        quantity = 10L + index,
                        financialLossRupiah = 50_000L + index,
                        inventoryValueChangeRupiah = -75_000L
                    )
                )
            }

        val result = readProfitLoss()

        assertEquals(0L, result.inventoryLossRupiah)
        assertEquals(0L, result.knownInventoryLossRecordCount)
        assertEquals(0L, result.unknownInventoryLossQuantity)
    }

    @Test
    fun lossExactlyAtStartInclusiveIsIncluded() = runBlocking {
        insertLoss(
            timestamp = START_INCLUSIVE,
            quantity = 2L,
            financialLossRupiah = 8_500L
        )

        val result = readProfitLoss()

        assertEquals(8_500L, result.inventoryLossRupiah)
        assertEquals(1L, result.knownInventoryLossRecordCount)
    }

    @Test
    fun lossExactlyAtEndExclusiveIsExcluded() = runBlocking {
        insertLoss(
            timestamp = END_EXCLUSIVE,
            quantity = 6L,
            financialLossRupiah = 18_000L
        )

        val result = readProfitLoss()

        assertEquals(0L, result.inventoryLossRupiah)
        assertEquals(0L, result.knownInventoryLossRecordCount)
        assertEquals(0L, result.unknownInventoryLossQuantity)
    }

    @Test
    fun lossRowsBeforeAndAfterSelectedPeriodAreExcluded() = runBlocking {
        insertLoss(timestamp = 999L, quantity = 2L, financialLossRupiah = 1_000L)
        insertLoss(timestamp = 2_001L, quantity = 3L, financialLossRupiah = null)

        val result = readProfitLoss()

        assertEquals(0L, result.inventoryLossRupiah)
        assertEquals(0L, result.knownInventoryLossRecordCount)
        assertEquals(0L, result.unknownInventoryLossQuantity)
    }

    @Test
    fun multipleLossRowsPreserveLongPrecisionForAmountsAndUnknownQuantities() = runBlocking {
        insertLoss(timestamp = 1_100L, quantity = 1L, financialLossRupiah = 3_000_000_000L)
        insertLoss(timestamp = 1_200L, quantity = 2L, financialLossRupiah = 4_500_000_000L)
        insertLoss(timestamp = 1_300L, quantity = 1_900_000_000L, financialLossRupiah = null)
        insertLoss(timestamp = 1_400L, quantity = 1_700_000_000L, financialLossRupiah = null)

        val result = readProfitLoss()

        assertEquals(7_500_000_000L, result.inventoryLossRupiah)
        assertEquals(2L, result.knownInventoryLossRecordCount)
        assertEquals(3_600_000_000L, result.unknownInventoryLossQuantity)
    }

    @Test
    fun knownLossSumOverflowRaisesSqliteIntegerOverflowInsteadOfWrapping() = runBlocking {
        insertLoss(timestamp = 1_100L, quantity = 1L, financialLossRupiah = Long.MAX_VALUE)
        insertLoss(timestamp = 1_200L, quantity = 1L, financialLossRupiah = 1L)

        val failure = runCatching { readProfitLoss() }.exceptionOrNull()

        assertTrue(
            "Expected SQLite integer overflow for the known-loss SUM, but got: $failure",
            failure.containsSqliteIntegerOverflow()
        )
    }

    @Test
    fun unknownLossQuantitySumOverflowRaisesSqliteIntegerOverflowInsteadOfWrapping() = runBlocking {
        insertLoss(timestamp = 1_100L, quantity = Long.MAX_VALUE, financialLossRupiah = null)
        insertLoss(timestamp = 1_200L, quantity = 1L, financialLossRupiah = null)

        val failure = runCatching { readProfitLoss() }.exceptionOrNull()

        assertTrue(
            "Expected SQLite integer overflow for the unknown-loss quantity SUM, but got: $failure",
            failure.containsSqliteIntegerOverflow()
        )
    }

    private suspend fun insertLoss(
        timestamp: Long,
        quantity: Long,
        financialLossRupiah: Long?,
        inventoryValueChangeRupiah: Long? = -1_000L
    ) {
        database.posDao().insertInventoryAdjustment(
            adjustment(
                adjustmentType = LOSS,
                timestamp = timestamp,
                quantity = quantity,
                financialLossRupiah = financialLossRupiah,
                inventoryValueChangeRupiah = inventoryValueChangeRupiah
            )
        )
    }

    private suspend fun readProfitLoss() = database.posDao()
        .observeProfitLossBetween(START_INCLUSIVE, END_EXCLUSIVE)
        .first()

    private fun adjustment(
        adjustmentType: String,
        timestamp: Long,
        quantity: Long,
        financialLossRupiah: Long?,
        inventoryValueChangeRupiah: Long?
    ) = InventoryAdjustmentEntity(
        productId = null,
        productNameSnapshot = "Produk uji",
        adjustmentType = adjustmentType,
        quantity = quantity,
        inventoryValueChangeRupiah = inventoryValueChangeRupiah,
        financialLossRupiah = financialLossRupiah,
        note = null,
        createdAtEpochMillis = timestamp
    )

    private fun Throwable?.containsSqliteIntegerOverflow(): Boolean {
        var current = this
        while (current != null) {
            if (
                current is SQLiteException &&
                current.message.orEmpty().contains("integer overflow", ignoreCase = true)
            ) {
                return true
            }
            current = current.cause
        }
        return false
    }

    private companion object {
        const val START_INCLUSIVE = 1_000L
        const val END_EXCLUSIVE = 2_000L
        const val LOSS = "LOSS"
    }
}
