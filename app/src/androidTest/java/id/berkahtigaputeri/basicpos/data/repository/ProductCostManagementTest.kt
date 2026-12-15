package id.berkahtigaputeri.basicpos.data.repository

import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import id.berkahtigaputeri.basicpos.data.local.BerkahPosDatabase
import id.berkahtigaputeri.basicpos.data.local.entity.ProductEntity
import id.berkahtigaputeri.basicpos.domain.model.CheckoutLine
import id.berkahtigaputeri.basicpos.domain.model.CheckoutRequest
import id.berkahtigaputeri.basicpos.domain.model.Product
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class ProductCostManagementTest {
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
    fun productCreateDistinguishesUnknownHppFromExplicitZero() = runBlocking {
        repository.saveProduct(
            Product(
                name = "Produk HPP belum diisi",
                sku = "PHM-UNKNOWN",
                priceRupiah = 2_000L,
                stockQuantity = 3L
            )
        )
        repository.saveProduct(
            Product(
                name = "Produk HPP nol",
                sku = "PHM-ZERO",
                priceRupiah = 2_000L,
                stockQuantity = 3L,
                inputAverageCostRupiah = 0L
            )
        )

        val products = repository.observeProducts().first().associateBy { it.sku }
        assertNull(products["PHM-UNKNOWN"]?.inventoryValueRupiah)
        assertNull(products["PHM-UNKNOWN"]?.currentUnitCostRupiah)
        assertEquals(0L, products["PHM-ZERO"]?.inventoryValueRupiah)
        assertEquals(0L, products["PHM-ZERO"]?.currentUnitCostRupiah)
    }

    @Test
    fun updatingHppRevaluesOnlyCurrentStockAndLeavesHistoricalSaleSnapshotImmutable() = runBlocking {
        repository.saveProduct(
            Product(
                name = "Produk HPP dinilai ulang",
                sku = "PHM-REVALUE",
                priceRupiah = 5_000L,
                stockQuantity = 10L,
                inputAverageCostRupiah = 1_200L
            )
        )
        val created = repository.observeProducts().first().single()
        val receipt = repository.checkout(
            CheckoutRequest(
                lines = listOf(CheckoutLine(created.id, 2L)),
                paidRupiah = 10_000L
            )
        )
        assertEquals(2_400L, receipt.items.single().lineCostRupiah)

        val remaining = repository.observeProducts().first().single()
        repository.saveProduct(
            remaining.copy(
                inputAverageCostRupiah = 1_500L,
                currentUnitCostInputChanged = true
            )
        )

        val repriced = repository.observeProducts().first().single()
        assertEquals(8L, repriced.stockQuantity)
        assertEquals(12_000L, repriced.inventoryValueRupiah)
        assertEquals(1_500L, repriced.currentUnitCostRupiah)
        assertEquals(
            2_400L,
            repository.getTransactionReceipt(receipt.sale.id)!!.items.single().lineCostRupiah
        )

        val adjustment = database.posDao().getAllInventoryAdjustmentsForBackup()
            .first { it.adjustmentType == "COST_REVALUATION" }
        assertEquals(8L, adjustment.quantity)
        assertEquals(2_400L, adjustment.inventoryValueChangeRupiah)
        assertEquals(9_600L, adjustment.previousInventoryValueRupiah)
        assertEquals(12_000L, adjustment.nextInventoryValueRupiah)
        assertNull(adjustment.financialLossRupiah)

        repository.saveProduct(
            repriced.copy(
                inputAverageCostRupiah = null,
                currentUnitCostInputChanged = true
            )
        )
        val cleared = repository.observeProducts().first().single()
        assertNull(cleared.inventoryValueRupiah)
        val clearedAdjustment = database.posDao().getAllInventoryAdjustmentsForBackup()
            .last { it.adjustmentType == "COST_REVALUATION" }
        assertEquals(12_000L, clearedAdjustment.previousInventoryValueRupiah)
        assertNull(clearedAdjustment.nextInventoryValueRupiah)
        assertNull(clearedAdjustment.inventoryValueChangeRupiah)
        assertEquals(
            2_400L,
            repository.getTransactionReceipt(receipt.sale.id)!!.items.single().lineCostRupiah
        )

        val saleAfterClearingHpp = repository.checkout(
            CheckoutRequest(
                lines = listOf(CheckoutLine(cleared.id, 1L)),
                paidRupiah = 5_000L
            )
        )
        assertNull(saleAfterClearingHpp.items.single().lineCostRupiah)
        assertNull(saleAfterClearingHpp.items.single().costingUnitBasisSnapshot)
    }


    @Test
    fun unknownBaselineAndDownwardRevaluationStoreStructuredValues() = runBlocking {
        repository.saveProduct(
            Product(
                name = "Produk HPP baseline",
                sku = "PHM-BASELINE",
                priceRupiah = 7_000L,
                stockQuantity = 3L
            )
        )
        val unknown = repository.observeProducts().first().single()

        repository.saveProduct(
            unknown.copy(
                inputAverageCostRupiah = 5_000L,
                currentUnitCostInputChanged = true
            )
        )
        val baseline = database.posDao().getAllInventoryAdjustmentsForBackup()
            .single { it.adjustmentType == "COST_BASELINE" }
        assertNull(baseline.previousInventoryValueRupiah)
        assertEquals(15_000L, baseline.nextInventoryValueRupiah)

        val valued = repository.observeProducts().first().single()
        repository.saveProduct(
            valued.copy(
                inputAverageCostRupiah = 4_000L,
                currentUnitCostInputChanged = true
            )
        )
        val downward = database.posDao().getAllInventoryAdjustmentsForBackup()
            .single { it.adjustmentType == "COST_REVALUATION" }
        assertEquals(15_000L, downward.previousInventoryValueRupiah)
        assertEquals(12_000L, downward.nextInventoryValueRupiah)
        assertEquals(3L, repository.observeProducts().first().single().stockQuantity)
    }

    @Test
    fun savingDisplayedRoundedHppDoesNotOverwriteMorePreciseCarryingValue() = runBlocking {
        val productId = database.posDao().insertProductAndGetId(
            ProductEntity(
                name = "Produk HPP presisi",
                sku = "PHM-PRECISION",
                priceRupiah = 5_000L,
                stockQuantity = 3L,
                updatedAtEpochMillis = 1L,
                inventoryValueRupiah = 10_000L
            )
        )
        val product = repository.observeProducts().first().single()
        assertEquals(productId, product.id)
        assertEquals(3_333L, product.currentUnitCostRupiah)

        repository.saveProduct(
            product.copy(
                inputAverageCostRupiah = product.currentUnitCostRupiah,
                currentUnitCostInputChanged = true
            )
        )

        assertEquals(
            10_000L,
            repository.observeProducts().first().single().inventoryValueRupiah
        )
        assertTrue(
            database.posDao().getAllInventoryAdjustmentsForBackup().isEmpty()
        )
    }
}
