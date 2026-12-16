package id.berkahtigaputeri.basicpos.data.repository

import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import id.berkahtigaputeri.basicpos.data.local.BerkahPosDatabase
import id.berkahtigaputeri.basicpos.data.local.entity.ProductEntity
import id.berkahtigaputeri.basicpos.domain.model.CheckoutLine
import id.berkahtigaputeri.basicpos.domain.model.CheckoutRequest
import id.berkahtigaputeri.basicpos.domain.model.OperatingExpense
import id.berkahtigaputeri.basicpos.domain.model.PaymentMethod
import id.berkahtigaputeri.basicpos.domain.model.ProfitLossPeriod
import id.berkahtigaputeri.basicpos.domain.model.Product
import id.berkahtigaputeri.basicpos.domain.model.PurchaseLineInput
import id.berkahtigaputeri.basicpos.domain.model.PurchaseRequest
import id.berkahtigaputeri.basicpos.domain.model.SalesReturnLineInput
import id.berkahtigaputeri.basicpos.domain.model.SalesReturnRequest
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class PosRepositoryFinanceTest {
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
    fun purchaseCheckoutPartialReturnAndExpenseProduceConsistentProfitLoss() = runBlocking {
        repository.saveProduct(
            Product(
                name = "Kopi",
                sku = "FIN-001",
                priceRupiah = 15_000L,
                stockQuantity = 10L,
                inputAverageCostRupiah = 10_000L
            )
        )
        val product = repository.observeProducts().first().single()
        assertEquals(100_000L, product.inventoryValueRupiah)
        assertEquals(10_000L, product.averageCostRupiah)

        repository.recordPurchase(
            PurchaseRequest(
                lines = listOf(PurchaseLineInput(product.id, 10L, 12_000L)),
                supplierName = "Pemasok Uji",
                additionalCostRupiah = 20_000L
            )
        )
        val afterPurchase = repository.observeProducts().first().single()
        assertEquals(20L, afterPurchase.stockQuantity)
        assertEquals(240_000L, afterPurchase.inventoryValueRupiah)
        assertEquals(12_000L, afterPurchase.averageCostRupiah)

        val receipt = repository.checkout(
            CheckoutRequest(
                lines = listOf(CheckoutLine(product.id, 5L)),
                discountRupiah = 1_000L,
                taxRupiah = 0L,
                paidRupiah = 74_000L
            )
        )
        assertEquals(60_000L, receipt.items.single().lineCostRupiah)
        assertEquals(1_000L, receipt.items.single().lineDiscountRupiah)
        assertEquals(15L, repository.observeProducts().first().single().stockQuantity)

        repository.recordOperatingExpense(
            OperatingExpense(
                category = "Listrik",
                description = "Biaya listrik toko",
                amountRupiah = 4_000L,
                incurredAtEpochMillis = System.currentTimeMillis()
            )
        )
        repository.returnSaleItems(
            SalesReturnRequest(
                sourceTransactionId = receipt.sale.id,
                lines = listOf(
                    SalesReturnLineInput(
                        sourceTransactionItemId = receipt.items.single().id,
                        quantity = 2L,
                        restock = true
                    )
                )
            )
        )

        val restoredProduct = repository.observeProducts().first().single()
        assertEquals(17L, restoredProduct.stockQuantity)
        assertEquals(204_000L, restoredProduct.inventoryValueRupiah)
        val historicalReceipt = repository.getTransactionReceipt(receipt.sale.id)
        assertNotNull(historicalReceipt)
        assertEquals(2L, historicalReceipt!!.items.single().returnedQuantity)

        val summary = repository.observeProfitLoss(
            ProfitLossPeriod(0L, Long.MAX_VALUE, "Semua data")
        ).first()
        assertEquals(44_400L, summary.netSalesRupiah)
        assertEquals(36_000L, summary.costOfGoodsSoldRupiah)
        assertEquals(8_400L, summary.grossProfitRupiah)
        assertEquals(4_000L, summary.operatingExpenseRupiah)
        assertEquals(4_400L, summary.netProfitRupiah)
        assertEquals(0L, summary.unknownCostQuantity)
        assertTrue(summary.isCostComplete)
    }


    @Test
    fun qrisReturnStoresTenderNeutralCalculatedRefundAmount() = runBlocking {
        repository.saveProduct(
            Product(
                name = "Produk QRIS retur",
                sku = "FIN-QRIS-RETUR",
                priceRupiah = 10_000L,
                stockQuantity = 1L,
                inputAverageCostRupiah = 5_000L
            )
        )
        val product = repository.observeProducts().first().single()
        val receipt = repository.checkout(
            CheckoutRequest(
                lines = listOf(CheckoutLine(product.id, 1L)),
                taxRupiah = 1_000L,
                paidRupiah = 11_000L,
                paymentMethod = PaymentMethod.QRIS_STATIC,
                paymentReference = "QRIS-RETURN-001",
                paymentConfirmedByCashier = true
            )
        )

        repository.returnSaleItems(
            SalesReturnRequest(
                sourceTransactionId = receipt.sale.id,
                lines = listOf(
                    SalesReturnLineInput(
                        sourceTransactionItemId = receipt.items.single().id,
                        quantity = 1L,
                        restock = false
                    )
                )
            )
        )

        val recordedReturn = database.posDao().getAllSalesReturnsForBackup().single()
        assertEquals(10_000L, recordedReturn.salesReversalRupiah)
        assertEquals(1_000L, recordedReturn.taxReversalRupiah)
        assertEquals(11_000L, recordedReturn.refundAmountRupiah)
        assertEquals(PaymentMethod.QRIS_STATIC, receipt.sale.paymentMethod)
    }

    @Test
    fun cashReturnStoresTenderNeutralCalculatedRefundAmount() = runBlocking {
        repository.saveProduct(Product(name = "Produk CASH retur", sku = "FIN-CASH-RETUR",
            priceRupiah = 10_000L, stockQuantity = 1L, inputAverageCostRupiah = 5_000L))
        val product = repository.observeProducts().first().single()
        val receipt = repository.checkout(CheckoutRequest(
            lines = listOf(CheckoutLine(product.id, 1L)), taxRupiah = 1_000L, paidRupiah = 11_000L))
        repository.returnSaleItems(SalesReturnRequest(
            sourceTransactionId = receipt.sale.id,
            lines = listOf(SalesReturnLineInput(receipt.items.single().id, 1L, restock = false))))
        val recorded = database.posDao().getAllSalesReturnsForBackup().single()
        assertEquals(PaymentMethod.CASH, receipt.sale.paymentMethod)
        assertEquals(10_000L, recorded.salesReversalRupiah)
        assertEquals(1_000L, recorded.taxReversalRupiah)
        assertEquals(11_000L, recorded.refundAmountRupiah)
    }

    @Test
    fun replayingTheSameReturnRequestCannotDuplicateRowsOrRestock() = runBlocking {
        repository.saveProduct(Product(name = "Produk idempotensi retur", sku = "FIN-RETURN-IDEMPOTENT",
            priceRupiah = 10_000L, stockQuantity = 2L, inputAverageCostRupiah = 5_000L))
        val product = repository.observeProducts().first().single()
        val receipt = repository.checkout(CheckoutRequest(
            lines = listOf(CheckoutLine(product.id, 2L)), paidRupiah = 20_000L))
        val request = SalesReturnRequest(sourceTransactionId = receipt.sale.id,
            lines = listOf(SalesReturnLineInput(receipt.items.single().id, 1L, restock = true)))
        repository.returnSaleItems(request)
        val replay = runCatching { repository.returnSaleItems(request) }
        assertTrue(replay.isFailure)
        assertTrue(replay.exceptionOrNull() is IllegalArgumentException)
        assertTrue(replay.exceptionOrNull()?.message.orEmpty().contains("sudah pernah diproses"))
        assertEquals(1, database.posDao().getAllSalesReturnsForBackup().size)
        assertEquals(1, database.posDao().getAllSalesReturnItemsForBackup().size)
        assertEquals(request.returnNumber, database.posDao().getAllSalesReturnsForBackup().single().returnNumber)
        val retained = repository.observeProducts().first().single()
        assertEquals(1L, retained.stockQuantity)
        assertEquals(5_000L, retained.inventoryValueRupiah)
        assertEquals(1L, database.posDao().getReturnedQuantity(receipt.items.single().id))
    }

    @Test
    fun concurrentReplayOfOnePartialReturnRequestCanOnlyRestockOnce() = runBlocking {
        repository.saveProduct(Product(name = "Produk retur paralel", sku = "FIN-RETURN-CONCURRENT",
            priceRupiah = 8_000L, stockQuantity = 2L, inputAverageCostRupiah = 3_000L))
        val product = repository.observeProducts().first().single()
        val receipt = repository.checkout(CheckoutRequest(
            lines = listOf(CheckoutLine(product.id, 2L)), paidRupiah = 16_000L))
        val request = SalesReturnRequest(sourceTransactionId = receipt.sale.id,
            lines = listOf(SalesReturnLineInput(receipt.items.single().id, 1L, restock = true)))
        val outcomes = listOf(
            async(Dispatchers.IO) { runCatching { repository.returnSaleItems(request) } },
            async(Dispatchers.IO) { runCatching { repository.returnSaleItems(request) } }
        ).awaitAll()
        assertEquals(1, outcomes.count { it.isSuccess })
        assertEquals(1, outcomes.count { it.isFailure })
        assertEquals(1, database.posDao().getAllSalesReturnsForBackup().size)
        assertEquals(1, database.posDao().getAllSalesReturnItemsForBackup().size)
        val retained = repository.observeProducts().first().single()
        assertEquals(1L, retained.stockQuantity)
        assertEquals(3_000L, retained.inventoryValueRupiah)
        assertEquals(1L, database.posDao().getReturnedQuantity(receipt.items.single().id))
    }

    @Test
    fun concurrentDifferentReturnRequestsCannotExceedTheRemainingQuantity() = runBlocking {
        repository.saveProduct(Product(name = "Produk sisa retur satu", sku = "FIN-RETURN-LAST-UNIT",
            priceRupiah = 6_000L, stockQuantity = 1L, inputAverageCostRupiah = 2_000L))
        val product = repository.observeProducts().first().single()
        val receipt = repository.checkout(CheckoutRequest(
            lines = listOf(CheckoutLine(product.id, 1L)), paidRupiah = 6_000L))
        fun request() = SalesReturnRequest(sourceTransactionId = receipt.sale.id,
            lines = listOf(SalesReturnLineInput(receipt.items.single().id, 1L, restock = true)))
        val outcomes = listOf(
            async(Dispatchers.IO) { runCatching { repository.returnSaleItems(request()) } },
            async(Dispatchers.IO) { runCatching { repository.returnSaleItems(request()) } }
        ).awaitAll()
        assertEquals(1, outcomes.count { it.isSuccess })
        assertEquals(1, outcomes.count { it.isFailure })
        assertEquals(1L, database.posDao().getReturnedQuantity(receipt.items.single().id))
        assertEquals(1, database.posDao().getAllSalesReturnsForBackup().size)
        val retained = repository.observeProducts().first().single()
        assertEquals(1L, retained.stockQuantity)
        assertEquals(2_000L, retained.inventoryValueRupiah)
    }

    @Test
    fun partialReturnThenRemainingReturnPreservesCumulativeSalesAndTaxArithmetic() = runBlocking {
        repository.saveProduct(Product(name = "Produk retur parsial", sku = "FIN-RETURN-PARTIAL",
            priceRupiah = 1_000L, stockQuantity = 3L, inputAverageCostRupiah = 300L))
        val product = repository.observeProducts().first().single()
        val receipt = repository.checkout(CheckoutRequest(
            lines = listOf(CheckoutLine(product.id, 3L)), discountRupiah = 1_000L,
            taxRupiah = 100L, paidRupiah = 2_100L))
        repository.returnSaleItems(SalesReturnRequest(sourceTransactionId = receipt.sale.id,
            lines = listOf(SalesReturnLineInput(receipt.items.single().id, 1L, restock = false))))
        repository.returnSaleItems(SalesReturnRequest(sourceTransactionId = receipt.sale.id,
            lines = listOf(SalesReturnLineInput(receipt.items.single().id, 2L, restock = false))))
        val returns = database.posDao().getAllSalesReturnsForBackup()
        assertEquals(2, returns.size)
        assertEquals(2_000L, returns.sumOf { it.salesReversalRupiah })
        assertEquals(100L, returns.sumOf { it.taxReversalRupiah })
        assertEquals(2_100L, returns.sumOf { it.refundAmountRupiah })
        assertEquals(3L, database.posDao().getReturnedQuantity(receipt.items.single().id))
    }

    @Test
    fun returnItemWriteFailureRollsBackRestockAndReturnHeader() = runBlocking {
        repository.saveProduct(Product(name = "Produk rollback retur", sku = "FIN-RETURN-ROLLBACK",
            priceRupiah = 5_000L, stockQuantity = 1L, inputAverageCostRupiah = 2_000L))
        val product = repository.observeProducts().first().single()
        val receipt = repository.checkout(CheckoutRequest(
            lines = listOf(CheckoutLine(product.id, 1L)), paidRupiah = 5_000L))
        database.openHelper.writableDatabase.execSQL(
            """
            CREATE TRIGGER fail_sales_return_item_insert
            BEFORE INSERT ON sales_return_items
            BEGIN
                SELECT RAISE(ABORT, 'simulated sales return item insertion failure');
            END
            """.trimIndent())
        val outcome = runCatching {
            repository.returnSaleItems(SalesReturnRequest(sourceTransactionId = receipt.sale.id,
                lines = listOf(SalesReturnLineInput(receipt.items.single().id, 1L, restock = true))))
        }
        assertTrue(outcome.isFailure)
        val retained = repository.observeProducts().first().single()
        assertEquals(0L, retained.stockQuantity)
        assertEquals(0L, retained.inventoryValueRupiah)
        assertTrue(database.posDao().getAllSalesReturnsForBackup().isEmpty())
        assertTrue(database.posDao().getAllSalesReturnItemsForBackup().isEmpty())
        assertEquals(0L, database.posDao().getReturnedQuantity(receipt.items.single().id))
    }

    @Test
    fun optionalExpenseDescriptionAndAuditTimestampsArePersistedAndUpdatedOnVoid() = runBlocking {
        repository.recordOperatingExpense(
            OperatingExpense(
                category = "Listrik & Air",
                description = null,
                amountRupiah = 1_500L,
                incurredAtEpochMillis = 123_000L
            )
        )
        val dao = database.posDao()
        val created = dao.getAllOperatingExpensesForBackup().single()
        assertEquals("LISTRIK_AIR", created.category)
        assertNull(created.description)
        assertEquals(1_500L, created.amountRupiah)
        assertEquals(123_000L, created.incurredAtEpochMillis)
        assertNotNull(created.createdAtEpochMillis)
        assertEquals(created.createdAtEpochMillis, created.updatedAtEpochMillis)
        assertTrue(created.createdAtEpochMillis!! > 0L)
        val displayedRows = repository.observeOperatingExpenses(
            ProfitLossPeriod(0L, Long.MAX_VALUE, "Semua data")
        ).first()
        assertEquals("Listrik & Air", displayedRows.single().category)
        assertEquals("", displayedRows.single().description)

        repository.voidOperatingExpense(created.id)
        val voided = dao.getAllOperatingExpensesForBackup().single()
        assertTrue(voided.isVoided)
        assertNotNull(voided.updatedAtEpochMillis)
        assertTrue(voided.updatedAtEpochMillis!! >= created.createdAtEpochMillis!!)
    }

    @Test
    fun legacyUnvaluedStockStillAllowsCheckoutButFlagsProfitAsIncomplete() = runBlocking {
        val productId = database.posDao().insertProductAndGetId(
            ProductEntity(
                name = "Produk warisan",
                sku = "FIN-LEGACY",
                priceRupiah = 5_000L,
                stockQuantity = 2L,
                updatedAtEpochMillis = System.currentTimeMillis(),
                inventoryValueRupiah = null
            )
        )
        val receipt = repository.checkout(
            CheckoutRequest(
                lines = listOf(CheckoutLine(productId, 1L)),
                paidRupiah = 5_000L
            )
        )
        assertEquals(null, receipt.items.single().lineCostRupiah)
        val summary = repository.observeProfitLoss(
            ProfitLossPeriod(0L, Long.MAX_VALUE, "Semua data")
        ).first()
        assertEquals(1L, summary.unknownCostQuantity)
        assertTrue(!summary.isCostComplete)
    }
}
