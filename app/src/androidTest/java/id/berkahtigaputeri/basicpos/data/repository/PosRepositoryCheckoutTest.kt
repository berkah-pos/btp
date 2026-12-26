package id.berkahtigaputeri.basicpos.data.repository

import android.database.sqlite.SQLiteException
import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import id.berkahtigaputeri.basicpos.BuildConfig
import id.berkahtigaputeri.basicpos.data.local.BerkahPosDatabase
import id.berkahtigaputeri.basicpos.data.local.entity.ProductEntity
import id.berkahtigaputeri.basicpos.data.local.entity.StoreProfileEntity
import id.berkahtigaputeri.basicpos.domain.model.CheckoutLine
import id.berkahtigaputeri.basicpos.domain.model.CheckoutRequest
import id.berkahtigaputeri.basicpos.domain.model.Product
import id.berkahtigaputeri.basicpos.domain.model.PaymentMethod
import id.berkahtigaputeri.basicpos.domain.model.PaymentStatus
import id.berkahtigaputeri.basicpos.domain.model.SalesPeriodType
import id.berkahtigaputeri.basicpos.domain.model.PurchaseLineInput
import id.berkahtigaputeri.basicpos.domain.model.PurchaseRequest
import id.berkahtigaputeri.basicpos.domain.profit.model.PRODUCT_STOCK_UNIT_BASIS
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class PosRepositoryCheckoutTest {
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
    fun checkoutPersistsExactHppBasisAndKeepsHistoricalSnapshotAfterLaterPurchase() = runBlocking {
        repository.saveProduct(
            Product(
                name = "Kopi HPP",
                sku = "HPP-001",
                priceRupiah = 5_000L,
                stockQuantity = 10L,
                inputAverageCostRupiah = 1_200L
            )
        )
        val product = repository.observeProducts().first().single()
        assertEquals(1_200L, product.currentUnitCostRupiah)
        assertEquals(product.currentUnitCostRupiah, product.averageCostRupiah)

        val receipt = repository.checkout(
            CheckoutRequest(
                lines = listOf(CheckoutLine(product.id, 2L)),
                paidRupiah = 10_000L
            )
        )
        val soldLine = receipt.items.single()
        assertEquals(2_400L, soldLine.lineCostRupiah)
        assertEquals(PRODUCT_STOCK_UNIT_BASIS, soldLine.costingUnitBasisSnapshot)
        assertEquals(10_000L, receipt.sale.subtotalRupiah)
        assertEquals(10_000L, receipt.sale.totalRupiah)

        repository.recordPurchase(
            PurchaseRequest(
                lines = listOf(PurchaseLineInput(product.id, 2L, 2_000L))
            )
        )
        val updatedProduct = repository.observeProducts().first().single()
        assertEquals(1_360L, updatedProduct.currentUnitCostRupiah)

        val historicalLine = repository.getTransactionReceipt(receipt.sale.id)!!.items.single()
        assertEquals(2_400L, historicalLine.lineCostRupiah)
        assertEquals(PRODUCT_STOCK_UNIT_BASIS, historicalLine.costingUnitBasisSnapshot)
    }

    @Test
    fun unknownHppKeepsBothHistoricalCostAndBasisNull() = runBlocking {
        val product = insertProduct("Produk HPP tidak diketahui", "HPP-UNKNOWN", 5_000L, 2L)
        val receipt = repository.checkout(
            CheckoutRequest(
                lines = listOf(CheckoutLine(product.id, 1L)),
                paidRupiah = 5_000L
            )
        )
        assertEquals(null, receipt.items.single().lineCostRupiah)
        assertEquals(null, receipt.items.single().costingUnitBasisSnapshot)
        val stored = database.posDao().getTransactionItems(receipt.sale.id).single()
        assertEquals(null, stored.lineCostRupiah)
        assertEquals(null, stored.costingUnitBasisSnapshot)
    }

    @Test
    fun explicitZeroHppIsKnownZeroWithStockUnitBasis() = runBlocking {
        repository.saveProduct(
            Product(
                name = "Produk HPP nol",
                sku = "HPP-ZERO",
                priceRupiah = 1_000L,
                stockQuantity = 2L,
                inputAverageCostRupiah = 0L
            )
        )
        val product = repository.observeProducts().first().single()
        assertEquals(0L, product.currentUnitCostRupiah)
        val receipt = repository.checkout(
            CheckoutRequest(
                lines = listOf(CheckoutLine(product.id, 1L)),
                paidRupiah = 1_000L
            )
        )
        assertEquals(0L, receipt.items.single().lineCostRupiah)
        assertEquals(PRODUCT_STOCK_UNIT_BASIS, receipt.items.single().costingUnitBasisSnapshot)
    }

    @Test
    fun productBarcodeLookupIsExactAndDuplicateBarcodesAreRejected() = runBlocking {
        val barcode = "8991234567890"
        repository.saveProduct(
            Product(
                name = "Susu UHT",
                sku = "SUSU-01",
                barcode = barcode,
                priceRupiah = 7_500,
                stockQuantity = 12,
                inputAverageCostRupiah = 4_500
            )
        )

        val found = repository.findProductByBarcode(barcode)
        assertNotNull(found)
        assertEquals("Susu UHT", found?.name)
        assertEquals(barcode, found?.barcode)
        assertEquals(null, repository.findProductByBarcode("8990000000000"))

        val duplicate = runCatching {
            repository.saveProduct(
                Product(
                    name = "Produk duplikat",
                    barcode = barcode,
                    priceRupiah = 1_000,
                    stockQuantity = 1,
                    inputAverageCostRupiah = 400
                )
            )
        }
        assertTrue("A barcode must identify one product only.", duplicate.isFailure)
        assertEquals(1L, database.posDao().getProductCountOnce())
        val retainedProduct = repository.findProductByBarcode(barcode)
        assertEquals(found?.id, retainedProduct?.id)
        assertEquals("Susu UHT", retainedProduct?.name)
    }

    @Test
    fun checkoutAggregatesDuplicateLinesAndKeepsHistoricalReceiptSnapshot() = runBlocking {
        val dao = database.posDao()
        dao.upsertStoreProfile(
            StoreProfileEntity(
                id = 1,
                storeName = "Toko Awal",
                ownerName = "Pemilik Awal",
                address = "Alamat Awal",
                phoneNumber = "081234567890",
                receiptFooter = "Terima kasih",
                updatedAtEpochMillis = 1
            )
        )
        val product = insertProduct("Kopi", "KOPI-01", 12_500, 10)

        val receipt = repository.checkout(
            CheckoutRequest(
                lines = listOf(
                    CheckoutLine(productId = product.id, quantity = 1),
                    CheckoutLine(productId = product.id, quantity = 2)
                ),
                discountRupiah = 2_500,
                taxRupiah = 1_000,
                paidRupiah = 40_000
            )
        )

        assertEquals(PaymentMethod.CASH, receipt.sale.paymentMethod)
        assertEquals(PaymentStatus.PAID, receipt.sale.paymentStatus)
        assertEquals(37_500L, receipt.sale.subtotalRupiah)
        assertEquals(36_000L, receipt.sale.totalRupiah)
        assertEquals(4_000L, receipt.sale.changeRupiah)
        assertEquals(7L, dao.getProductById(product.id)?.stockQuantity)
        assertEquals(1L, dao.observeTransactionCount().first())

        val growthSummary = repository.observeSalesGrowth(SalesPeriodType.DAILY).first()
        val currentCandle = growthSummary.candles.last()
        assertEquals(35_000L, currentCandle.closeSalesAmountRupiah)
        assertEquals(1L, currentCandle.closeTransactionCount)
        assertEquals(1, receipt.items.size)
        assertEquals(3L, receipt.items.single().quantity)

        dao.upsertStoreProfile(
            StoreProfileEntity(
                id = 1,
                storeName = "Toko Baru",
                ownerName = "Pemilik Baru",
                address = "Alamat Baru",
                phoneNumber = "089999999999",
                receiptFooter = "Footer baru",
                updatedAtEpochMillis = 2
            )
        )

        val historicalReceipt = repository.getTransactionReceipt(receipt.sale.id)
        assertNotNull(historicalReceipt)
        assertEquals("Toko Awal", historicalReceipt?.storeProfileSnapshot?.storeName)
        assertEquals("Pemilik Awal", historicalReceipt?.storeProfileSnapshot?.ownerName)
        assertEquals("Alamat Awal", historicalReceipt?.storeProfileSnapshot?.address)
        assertEquals("081234567890", historicalReceipt?.storeProfileSnapshot?.phoneNumber)
        assertEquals("Terima kasih", historicalReceipt?.storeProfileSnapshot?.receiptFooter)
        assertEquals("Kopi", historicalReceipt?.items?.single()?.productName)
        assertEquals("KOPI-01", historicalReceipt?.items?.single()?.sku)
        assertEquals(3L, historicalReceipt?.items?.single()?.quantity)
        assertEquals(37_500L, historicalReceipt?.items?.single()?.lineTotalRupiah)
    }

    @Test
    fun failedStockUpdateRollsBackEarlierDecrementsAndDoesNotCreateReceipt() = runBlocking {
        val dao = database.posDao()
        val first = insertProduct("Produk pertama", "FIRST", 1_000, 5)
        val second = insertProduct("Produk kedua", "SECOND", 2_000, 5)

        // Simulate a concurrent stock change after checkout has read both products but before
        // the second conditional decrement. RAISE(IGNORE) makes that UPDATE affect zero rows.
        database.openHelper.writableDatabase.execSQL(
            """
            CREATE TRIGGER fail_second_stock_decrement
            BEFORE UPDATE OF stockQuantity ON products
            WHEN OLD.id = ${second.id}
            BEGIN
                SELECT RAISE(IGNORE);
            END
            """.trimIndent()
        )

        var failure: IllegalStateException? = null
        try {
            repository.checkout(
                CheckoutRequest(
                    lines = listOf(
                        CheckoutLine(productId = first.id, quantity = 1),
                        CheckoutLine(productId = second.id, quantity = 1)
                    ),
                    paidRupiah = 3_000
                )
            )
        } catch (error: IllegalStateException) {
            failure = error
        }

        assertNotNull("The second conditional stock update must fail.", failure)
        assertEquals(5L, dao.getProductById(first.id)?.stockQuantity)
        assertEquals(5L, dao.getProductById(second.id)?.stockQuantity)
        assertEquals(0L, dao.observeTransactionCount().first())
    }

    @Test
    fun receiptItemInsertFailureRollsBackStockAndTransactionHeader() = runBlocking {
        val dao = database.posDao()
        val product = insertProduct("Produk rollback", "ROLLBACK-01", 2_500, 4)

        // The header and stock decrement happen before receipt-item insertion. A trigger forces
        // that final DAO call to fail so the Room transaction must roll back every prior write.
        database.openHelper.writableDatabase.execSQL(
            """
            CREATE TRIGGER fail_transaction_item_insert
            BEFORE INSERT ON transaction_items
            BEGIN
                SELECT RAISE(ABORT, 'simulated receipt item insertion failure');
            END
            """.trimIndent()
        )

        var failure: SQLiteException? = null
        try {
            repository.checkout(
                CheckoutRequest(
                    lines = listOf(CheckoutLine(productId = product.id, quantity = 2)),
                    paidRupiah = 5_000
                )
            )
        } catch (error: SQLiteException) {
            failure = error
        }

        assertNotNull("Receipt-item insertion must fail.", failure)
        assertEquals(4L, dao.getProductById(product.id)?.stockQuantity)
        assertEquals(0L, dao.observeTransactionCount().first())
        val itemCount = database.openHelper.readableDatabase.query(
            "SELECT COUNT(*) FROM transaction_items"
        ).use { cursor ->
            assertTrue(cursor.moveToFirst())
            cursor.getLong(0)
        }
        assertEquals(0L, itemCount)
    }


    @Test
    fun deletingProductWithRemainingStockIsRejectedWithoutLosingCarryingValue() = runBlocking {
        repository.saveProduct(
            Product(
                name = "Produk stok terlindungi",
                sku = "STOCK-DELETE-GUARD",
                priceRupiah = 5_000L,
                stockQuantity = 3L,
                inputAverageCostRupiah = 2_000L
            )
        )
        val product = repository.observeProducts().first().single { it.sku == "STOCK-DELETE-GUARD" }

        val deletion = runCatching { repository.deleteProduct(product.id) }

        assertTrue("A product with active stock must not be deleted.", deletion.isFailure)
        assertTrue(deletion.exceptionOrNull() is IllegalArgumentException)
        val retained = database.posDao().getProductById(product.id)
        assertNotNull(retained)
        assertEquals(3L, retained?.stockQuantity)
        assertEquals(6_000L, retained?.inventoryValueRupiah)
    }

    @Test
    fun deletingZeroStockProductWithRemainingCarryingValueIsRejected() = runBlocking {
        val productId = database.posDao().insertProductAndGetId(ProductEntity(
            name = "Produk nilai tersisa", sku = "STOCK-DELETE-VALUE",
            priceRupiah = 5_000L, stockQuantity = 0L, updatedAtEpochMillis = 1L,
            inventoryValueRupiah = 250L))
        val deletion = runCatching { repository.deleteProduct(productId) }
        assertTrue(deletion.isFailure)
        val retained = database.posDao().getProductById(productId)
        assertNotNull(retained)
        assertEquals(0L, retained?.stockQuantity)
        assertEquals(250L, retained?.inventoryValueRupiah)
    }

    @Test
    fun concurrentPurchaseAndDeleteCannotDiscardACommittedStockBalance() = runBlocking {
        val product = insertProduct("Produk race hapus dan beli", "STOCK-DELETE-RACE", 3_000L, 0L)
        val deleteAttempt = async(Dispatchers.IO) { runCatching { repository.deleteProduct(product.id) } }
        val purchaseAttempt = async(Dispatchers.IO) {
            runCatching {
                repository.recordPurchase(PurchaseRequest(
                    lines = listOf(PurchaseLineInput(product.id, 1L, 2_000L))))
            }
        }
        val deleteResult = deleteAttempt.await()
        val purchaseResult = purchaseAttempt.await()
        val retained = database.posDao().getProductById(product.id)
        if (retained == null) {
            assertTrue(purchaseResult.isFailure)
        } else {
            assertTrue(deleteResult.isFailure)
            assertEquals(1L, retained.stockQuantity)
            assertEquals(2_000L, retained.inventoryValueRupiah)
        }
    }

    @Test
    fun deletingProductPreservesHistoricalReceiptItemSnapshot() = runBlocking {
        val dao = database.posDao()
        val product = insertProduct("Produk historis", "HIST-01", 3_000, 2)
        val receipt = repository.checkout(
            CheckoutRequest(
                lines = listOf(CheckoutLine(productId = product.id, quantity = 2)),
                paidRupiah = 6_000
            )
        )

        repository.deleteProduct(product.id)

        assertEquals(null, dao.getProductById(product.id))
        val historicalReceipt = repository.getTransactionReceipt(receipt.sale.id)
        assertNotNull(historicalReceipt)
        val historicalItem = historicalReceipt!!.items.single()
        assertEquals(product.id, historicalItem.productId)
        assertEquals("Produk historis", historicalItem.productName)
        assertEquals("HIST-01", historicalItem.sku)
        assertEquals(3_000L, historicalItem.unitPriceRupiah)
        assertEquals(2L, historicalItem.quantity)
        assertEquals(6_000L, historicalItem.lineTotalRupiah)
    }

    @Test
    fun concurrentCheckoutsCannotSellTheLastUnitTwice() = runBlocking {
        val dao = database.posDao()
        val product = insertProduct("Produk terbatas", "LIMITED-01", 1_500, 1)
        val request = CheckoutRequest(
            lines = listOf(CheckoutLine(productId = product.id, quantity = 1)),
            paidRupiah = 1_500
        )

        // Execute from separate worker threads so both callers contend for the same Room database.
        val outcomes = listOf(
            async(Dispatchers.IO) { runCatching { repository.checkout(request) } },
            async(Dispatchers.IO) { runCatching { repository.checkout(request) } }
        ).awaitAll()

        assertEquals(1, outcomes.count { it.isSuccess })
        assertEquals(1, outcomes.count { it.isFailure })
        assertTrue(
            outcomes.single { it.isFailure }.exceptionOrNull() is IllegalArgumentException ||
                outcomes.single { it.isFailure }.exceptionOrNull() is IllegalStateException
        )
        assertEquals(0L, dao.getProductById(product.id)?.stockQuantity)
        assertEquals(1L, dao.observeTransactionCount().first())
    }

    @Test
    fun qrisStaticCheckoutWithoutCashierConfirmationIsRejectedWithoutChangingStock() = runBlocking {
        val dao = database.posDao()
        val product = insertProduct("Kopi Belum Dibayar", "QRIS-UNPAID", 4_000, 3)

        val outcome = runCatching {
            repository.checkout(
                CheckoutRequest(
                    lines = listOf(CheckoutLine(productId = product.id, quantity = 1)),
                    paidRupiah = 4_000,
                    paymentMethod = PaymentMethod.QRIS_STATIC,
                    paymentConfirmedByCashier = false
                )
            )
        }

        assertTrue("Unconfirmed QRIS must be rejected.", outcome.isFailure)
        assertEquals(3L, dao.getProductById(product.id)?.stockQuantity)
        assertEquals(0L, dao.observeTransactionCount().first())
        assertTrue(repository.observePendingQrisTransactions().first().isEmpty())
    }

    @Test
    fun qrisStaticCheckoutStoresManualConfirmationAndUsesExactPaidAmount() = runBlocking {
        val dao = database.posDao()
        val product = insertProduct("Teh QRIS", "QRIS-01", 2_500, 5)

        val receipt = repository.checkout(
            CheckoutRequest(
                lines = listOf(CheckoutLine(productId = product.id, quantity = 2)),
                paidRupiah = 5_000,
                paymentMethod = PaymentMethod.QRIS_STATIC,
                paymentReference = "  QRIS-REF-123  ",
                paymentConfirmedByCashier = true
            )
        )

        assertEquals(PaymentMethod.QRIS_STATIC, receipt.sale.paymentMethod)
        assertEquals(PaymentStatus.PAID, receipt.sale.paymentStatus)
        assertEquals("QRIS-REF-123", receipt.sale.paymentReference)
        assertNotNull(receipt.sale.paymentConfirmedAtEpochMillis)
        assertEquals(receipt.sale.createdAtEpochMillis, receipt.sale.paymentConfirmedAtEpochMillis)
        assertEquals(5_000L, receipt.sale.totalRupiah)
        assertEquals(5_000L, receipt.sale.paidRupiah)
        assertEquals(0L, receipt.sale.changeRupiah)
        assertEquals(3L, dao.getProductById(product.id)?.stockQuantity)

        val stored = dao.getTransactionById(receipt.sale.id)
        assertNotNull(stored)
        assertEquals("QRIS_STATIC", stored?.paymentMethod)
        assertEquals("PAID", stored?.paymentStatus)
        assertEquals("QRIS-REF-123", stored?.paymentReference)
        assertEquals(receipt.sale.paymentConfirmedAtEpochMillis, stored?.paymentConfirmedAtEpochMillis)
    }


    @Test
    fun explicitPendingQrisPersistsZeroPaymentAndMapsPendingStatusWithAtomicStockAndItems() = runBlocking {
        val dao = database.posDao()
        val product = insertProduct("Kopi QRIS Pending", "QRIS-PENDING-01", 7_500L, 8L)

        val receipt = repository.createPendingQrisTransaction(
            CheckoutRequest(
                lines = listOf(CheckoutLine(productId = product.id, quantity = 2L)),
                discountRupiah = 1_000L,
                taxRupiah = 500L,
                paidRupiah = 0L,
                paymentMethod = PaymentMethod.QRIS_STATIC,
                paymentStatus = PaymentStatus.PENDING_VERIFICATION
            )
        )

        assertEquals(PaymentStatus.PENDING_VERIFICATION, receipt.sale.paymentStatus)
        assertEquals(PaymentMethod.QRIS_STATIC, receipt.sale.paymentMethod)
        assertEquals(15_000L, receipt.sale.subtotalRupiah)
        assertEquals(14_500L, receipt.sale.totalRupiah)
        assertEquals(0L, receipt.sale.paidRupiah)
        assertEquals(0L, receipt.sale.changeRupiah)
        assertEquals(null, receipt.sale.paymentConfirmedAtEpochMillis)
        assertEquals(6L, dao.getProductById(product.id)?.stockQuantity)

        val storedSale = dao.getTransactionById(receipt.sale.id)
        assertNotNull(storedSale)
        assertEquals("QRIS_STATIC", storedSale?.paymentMethod)
        assertEquals("PENDING_VERIFICATION", storedSale?.paymentStatus)
        assertEquals(0L, storedSale?.paidRupiah)
        assertEquals(0L, storedSale?.changeRupiah)
        assertEquals(null, storedSale?.paymentConfirmedAtEpochMillis)

        val storedItems = dao.getTransactionItems(receipt.sale.id)
        assertEquals(1, storedItems.size)
        assertEquals(product.id, storedItems.single().productId)
        assertEquals("Kopi QRIS Pending", storedItems.single().productNameSnapshot)
        assertEquals("QRIS-PENDING-01", storedItems.single().skuSnapshot)
        assertEquals(7_500L, storedItems.single().unitPriceRupiah)
        assertEquals(2L, storedItems.single().quantity)
        assertEquals(15_000L, storedItems.single().lineTotalRupiah)

        val observed = repository.observeTransactions().first().single()
        assertEquals(PaymentStatus.PENDING_VERIFICATION, observed.paymentStatus)
        assertEquals(receipt.sale.id, observed.id)
        assertTrue(repository.observePendingQrisTransactions().first().any { it.id == receipt.sale.id })
        assertEquals(0L, dao.observeTransactionCount().first())
    }


    @Test
    fun pendingQrisItemInsertFailureRollsBackStockAndPendingSaleHeader() = runBlocking {
        val dao = database.posDao()
        val product = insertProduct("Produk pending rollback", "QRIS-PENDING-ROLLBACK", 9_000L, 4L)

        database.openHelper.writableDatabase.execSQL(
            """
            CREATE TRIGGER fail_pending_qris_item_insert
            BEFORE INSERT ON transaction_items
            BEGIN
                SELECT RAISE(ABORT, 'simulated pending QRIS item insertion failure');
            END
            """.trimIndent()
        )

        val outcome = runCatching {
            repository.createPendingQrisTransaction(
                CheckoutRequest(
                    lines = listOf(CheckoutLine(productId = product.id, quantity = 2L)),
                    paidRupiah = 0L,
                    paymentMethod = PaymentMethod.QRIS_STATIC,
                    paymentStatus = PaymentStatus.PENDING_VERIFICATION
                )
            )
        }

        assertTrue("Pending QRIS item insertion must fail.", outcome.isFailure)
        assertEquals(4L, dao.getProductById(product.id)?.stockQuantity)
        assertEquals(0, dao.observePendingQrisSales().first().size)

        val saleCount = database.openHelper.readableDatabase.query(
            "SELECT COUNT(*) FROM sales_transactions"
        ).use { cursor ->
            assertTrue(cursor.moveToFirst())
            cursor.getInt(0)
        }
        val itemCount = database.openHelper.readableDatabase.query(
            "SELECT COUNT(*) FROM transaction_items"
        ).use { cursor ->
            assertTrue(cursor.moveToFirst())
            cursor.getInt(0)
        }
        assertEquals(0, saleCount)
        assertEquals(0, itemCount)
    }

    @Test
    fun personalQrisTransferCheckoutPersistsPendingSaleAndDeductsStockExactlyOnce() = runBlocking {
        assertTrue(
            "Personal transfer test flag must be enabled in the debug test build.",
            BuildConfig.PERSONAL_QRIS_TRANSFER_TEST_ENABLED
        )
        val product = insertProduct("Produk Personal QRIS", "PERSONAL-QRIS-01", 12_500L, 5L)

        val receipt = repository.createPendingPersonalQrisTransferTransaction(
            CheckoutRequest(
                lines = listOf(CheckoutLine(productId = product.id, quantity = 2L)),
                paidRupiah = 0L,
                paymentMethod = PaymentMethod.PERSONAL_QRIS_TRANSFER,
                paymentConfirmedByCashier = false,
                paymentStatus = PaymentStatus.PENDING_VERIFICATION,
                expectedTotalRupiah = 25_000L
            )
        )

        assertEquals(PaymentMethod.PERSONAL_QRIS_TRANSFER, receipt.sale.paymentMethod)
        assertEquals(PaymentStatus.PENDING_VERIFICATION, receipt.sale.paymentStatus)
        assertEquals(25_000L, receipt.sale.totalRupiah)
        assertEquals(0L, receipt.sale.paidRupiah)
        assertEquals(0L, receipt.sale.changeRupiah)
        assertEquals(null, receipt.sale.paymentReference)
        assertEquals(null, receipt.sale.paymentConfirmedAtEpochMillis)
        assertEquals(3L, database.posDao().getProductById(product.id)?.stockQuantity)

        val persisted = repository.getPendingPersonalQrisTransferReceipt(receipt.sale.id)
        assertNotNull(persisted)
        assertEquals(receipt.sale.id, persisted?.sale?.id)
        assertEquals(3L, database.posDao().getProductById(product.id)?.stockQuantity)
    }

    @Test
    fun personalQrisCheckoutRejectsAmountChangedAfterQrValidationWithoutStockMutation() = runBlocking {
        val product = insertProduct("Produk Personal QRIS berubah", "PERSONAL-QRIS-02", 12_500L, 5L)

        val result = runCatching {
            repository.createPendingPersonalQrisTransferTransaction(
                CheckoutRequest(
                    lines = listOf(CheckoutLine(productId = product.id, quantity = 2L)),
                    paidRupiah = 0L,
                    paymentMethod = PaymentMethod.PERSONAL_QRIS_TRANSFER,
                    paymentConfirmedByCashier = false,
                    paymentStatus = PaymentStatus.PENDING_VERIFICATION,
                    expectedTotalRupiah = 24_999L
                )
            )
        }

        assertTrue(result.isFailure)
        assertEquals(5L, database.posDao().getProductById(product.id)?.stockQuantity)
        assertEquals(0, database.posDao().observeTransactions("", 50).first().size)
    }

    @Test
    fun personalQrisCheckoutItemInsertFailureRollsBackStockAndPendingSale() = runBlocking {
        val dao = database.posDao()
        val product = insertProduct(
            "Produk Personal QRIS rollback",
            "PERSONAL-QRIS-ROLLBACK",
            8_000L,
            4L
        )
        database.openHelper.writableDatabase.execSQL(
            """
            CREATE TRIGGER fail_personal_qris_item_insert
            BEFORE INSERT ON transaction_items
            BEGIN
                SELECT RAISE(ABORT, 'simulated personal QRIS item insertion failure');
            END
            """.trimIndent()
        )

        val outcome = runCatching {
            repository.createPendingPersonalQrisTransferTransaction(
                CheckoutRequest(
                    lines = listOf(CheckoutLine(productId = product.id, quantity = 2L)),
                    paidRupiah = 0L,
                    paymentMethod = PaymentMethod.PERSONAL_QRIS_TRANSFER,
                    paymentConfirmedByCashier = false,
                    paymentStatus = PaymentStatus.PENDING_VERIFICATION,
                    expectedTotalRupiah = 16_000L
                )
            )
        }

        assertTrue(outcome.isFailure)
        assertEquals(4L, dao.getProductById(product.id)?.stockQuantity)
        assertEquals(0, dao.observeTransactions("", limit = 50).first().size)
    }

    private suspend fun insertProduct(
        name: String,
        sku: String,
        priceRupiah: Long,
        stockQuantity: Long
    ): ProductEntity {
        database.posDao().upsertProduct(
            ProductEntity(
                name = name,
                sku = sku,
                priceRupiah = priceRupiah,
                stockQuantity = stockQuantity,
                updatedAtEpochMillis = 1
            )
        )
        return database.posDao().observeProducts("").first().single { it.name == name }
    }
}
