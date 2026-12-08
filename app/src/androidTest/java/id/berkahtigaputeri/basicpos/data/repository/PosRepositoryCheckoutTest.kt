package id.berkahtigaputeri.basicpos.data.repository

import android.database.sqlite.SQLiteException
import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import id.berkahtigaputeri.basicpos.data.local.BerkahPosDatabase
import id.berkahtigaputeri.basicpos.data.local.entity.ProductEntity
import id.berkahtigaputeri.basicpos.data.local.entity.StoreProfileEntity
import id.berkahtigaputeri.basicpos.data.multiterminal.LocalTransportIdentity
import id.berkahtigaputeri.basicpos.domain.multiterminal.DeviceTrustEntry
import id.berkahtigaputeri.basicpos.domain.multiterminal.DeviceTrustPolicy
import id.berkahtigaputeri.basicpos.domain.multiterminal.DeviceTrustSnapshot
import id.berkahtigaputeri.basicpos.domain.model.CheckoutLine
import id.berkahtigaputeri.basicpos.domain.model.CheckoutRequest
import id.berkahtigaputeri.basicpos.domain.model.Product
import id.berkahtigaputeri.basicpos.domain.model.PaymentMethod
import id.berkahtigaputeri.basicpos.domain.model.SalesPeriodType
import id.berkahtigaputeri.basicpos.domain.model.PurchaseLineInput
import id.berkahtigaputeri.basicpos.domain.model.PurchaseRequest
import id.berkahtigaputeri.basicpos.domain.model.StockAdjustmentKind
import id.berkahtigaputeri.basicpos.domain.model.StockAdjustmentRequest
import id.berkahtigaputeri.basicpos.domain.model.StockLossRequest
import id.berkahtigaputeri.basicpos.domain.model.SalesReturnLineInput
import id.berkahtigaputeri.basicpos.domain.model.SalesReturnRequest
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
            .addCallback(BerkahPosDatabase.INVENTORY_LEDGER_IMMUTABILITY_CALLBACK)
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
    fun stockLedgerRecordsOpeningSaleAndPurchaseAndRejectsMutation() = runBlocking {
        repository.saveProduct(
            Product(
                name = "Kopi Ledger",
                sku = "LEDGER-01",
                priceRupiah = 4_000L,
                stockQuantity = 5L,
                inputAverageCostRupiah = 1_000L
            )
        )
        val product = repository.observeProducts().first().single()
        val persistedProduct = database.posDao().getProductById(product.id)!!
        val ledgerDao = database.inventoryLedgerDao()

        val opening = ledgerDao.eventsForProduct(persistedProduct.syncId).single()
        assertEquals("OPENING_BALANCE", opening.movementType)
        assertEquals(5L, opening.quantityDelta)
        assertEquals(5L, opening.resultingStockQuantity)
        assertEquals(persistedProduct.syncId, opening.productSyncId)

        repository.checkout(
            CheckoutRequest(
                lines = listOf(CheckoutLine(product.id, 2L)),
                paidRupiah = 8_000L
            )
        )
        repository.recordPurchase(
            PurchaseRequest(
                lines = listOf(PurchaseLineInput(product.id, 4L, 2_000L))
            )
        )

        val events = ledgerDao.eventsForProduct(persistedProduct.syncId)
        assertEquals(3, events.size)
        val sale = events.single { it.movementType == "SALE" }
        assertEquals(-2L, sale.quantityDelta)
        assertEquals(3L, sale.resultingStockQuantity)
        val purchase = events.single { it.movementType == "PURCHASE_RECEIPT" }
        assertEquals(4L, purchase.quantityDelta)
        assertEquals(7L, purchase.resultingStockQuantity)
        assertTrue(events.all { it.eventId.isNotBlank() && it.idempotencyKey.isNotBlank() })
        val duplicateIdempotency = runCatching {
            ledgerDao.append(
                opening.copy(
                    eventId = "duplicate-event-0001",
                    idempotencyKey = opening.idempotencyKey
                )
            )
        }
        assertTrue("Inventory ledger idempotency keys must be unique.", duplicateIdempotency.isFailure)

        val update = runCatching {
            database.openHelper.writableDatabase.execSQL(
                "UPDATE inventory_ledger_events SET quantityDelta = 99 WHERE eventId = '${opening.eventId}'"
            )
        }
        assertTrue("Inventory ledger events must reject updates.", update.isFailure)
        val delete = runCatching {
            database.openHelper.writableDatabase.execSQL(
                "DELETE FROM inventory_ledger_events WHERE eventId = '${opening.eventId}'"
            )
        }
        assertTrue("Inventory ledger events must reject deletions.", delete.isFailure)
        assertEquals(3, ledgerDao.eventsForProduct(persistedProduct.syncId).size)
    }

    @Test
    fun zeroStockProductStillGetsAnExplicitOpeningBaselineEvent() = runBlocking {
        repository.saveProduct(
            Product(
                name = "Produk Tanpa Stok",
                sku = "ZERO-OPENING",
                priceRupiah = 1_000L,
                stockQuantity = 0L
            )
        )
        val product = repository.observeProducts().first().single()
        val persisted = database.posDao().getProductById(product.id)!!
        val event = database.inventoryLedgerDao().eventsForProduct(persisted.syncId).single()
        assertEquals("OPENING_BALANCE", event.movementType)
        assertEquals(0L, event.quantityDelta)
        assertEquals(0L, event.resultingStockQuantity)
    }

    @Test
    fun manualAdjustmentAndOwnerCorrectionAppendSignedStockDeltas() = runBlocking {
        repository.saveProduct(
            Product(
                name = "Produk Koreksi",
                sku = "ADJUST-01",
                priceRupiah = 5_000L,
                stockQuantity = 10L,
                inputAverageCostRupiah = 1_000L
            )
        )
        val product = repository.observeProducts().first().single()

        repository.recordStockAdjustment(
            StockAdjustmentRequest(
                productId = product.id,
                quantityDelta = -2L,
                kind = StockAdjustmentKind.MANUAL_ADJUSTMENT,
                note = "Hitung fisik kurang dua"
            )
        )
        repository.recordStockAdjustment(
            StockAdjustmentRequest(
                productId = product.id,
                quantityDelta = 1L,
                kind = StockAdjustmentKind.OWNER_CORRECTION,
                note = "Koreksi pemilik satu unit"
            )
        )

        val persisted = database.posDao().getProductById(product.id)!!
        assertEquals(9L, persisted.stockQuantity)
        assertEquals(9_000L, persisted.inventoryValueRupiah)
        val events = database.inventoryLedgerDao().eventsForProduct(persisted.syncId)
        val manual = events.single { it.movementType == "MANUAL_ADJUSTMENT" }
        assertEquals(-2L, manual.quantityDelta)
        assertEquals(8L, manual.resultingStockQuantity)
        val correction = events.single { it.movementType == "OWNER_CORRECTION" }
        assertEquals(1L, correction.quantityDelta)
        assertEquals(9L, correction.resultingStockQuantity)
        assertEquals(3, events.size)
    }

    @Test
    fun lossAndRestockedReturnAreRepresentedAsSeparateLedgerEvents() = runBlocking {
        repository.saveProduct(
            Product(
                name = "Produk Pergerakan",
                sku = "MOVE-01",
                priceRupiah = 2_500L,
                stockQuantity = 5L,
                inputAverageCostRupiah = 1_000L
            )
        )
        val product = repository.observeProducts().first().single()
        repository.recordStockLoss(
            StockLossRequest(
                productId = product.id,
                quantity = 1L,
                note = "Barang rusak"
            )
        )
        val saleReceipt = repository.checkout(
            CheckoutRequest(
                lines = listOf(CheckoutLine(product.id, 1L)),
                paidRupiah = 2_500L
            )
        )
        repository.returnSaleItems(
            SalesReturnRequest(
                sourceTransactionId = saleReceipt.sale.id,
                lines = listOf(
                    SalesReturnLineInput(
                        sourceTransactionItemId = saleReceipt.items.single().id,
                        quantity = 1L,
                        restock = true
                    )
                )
            )
        )

        val persisted = database.posDao().getProductById(product.id)!!
        val events = database.inventoryLedgerDao().eventsForProduct(persisted.syncId)
        val loss = events.single { it.movementType == "LOSS" }
        assertEquals(-1L, loss.quantityDelta)
        assertEquals(4L, loss.resultingStockQuantity)
        val returned = events.single { it.movementType == "RETURN_RESTOCK" }
        assertEquals(1L, returned.quantityDelta)
        assertEquals(4L, returned.resultingStockQuantity)
    }

    @Test
    fun inventoryAuthorityAllocatesMonotonicSequenceWithEachLedgerEvent() = runBlocking {
        val deviceId = "authority-device-001"
        val installationId = "authority-install-001"
        val snapshot = DeviceTrustSnapshot(
            issuer = DeviceTrustPolicy.EXPECTED_ISSUER,
            audience = DeviceTrustPolicy.SNAPSHOT_AUDIENCE,
            snapshotId = "snapshot-000001",
            merchantId = "merchant-000001",
            storeId = "store-000001",
            requesterDeviceId = deviceId,
            requesterInstallationId = installationId,
            challengeId = "challenge-000001",
            challengeNonceSha256 = "a".repeat(64),
            authorityDeviceId = deviceId,
            authorityEpoch = 4L,
            trustVersion = 1L,
            issuedAtEpochSeconds = 1_800_000_000L,
            notBeforeEpochSeconds = 1_800_000_000L,
            expiresAtEpochSeconds = 1_800_000_300L,
            entries = listOf(
                DeviceTrustEntry(
                    deviceId = deviceId,
                    installationId = installationId,
                    status = "APPROVED",
                    role = "INVENTORY_AUTHORITY",
                    authorityEpoch = 4L,
                    keyFingerprint = "a".repeat(64),
                    credentialSerial = "authority-serial-000001",
                    credentialVersion = 1L
                )
            )
        )
        val identity = LocalTransportIdentity(
            deviceId = deviceId,
            installationId = installationId,
            merchantId = snapshot.merchantId,
            storeId = snapshot.storeId,
            role = "INVENTORY_AUTHORITY",
            keyAlias = "test-authority-key",
            publicKeySpkiBase64Url = "c3Bp",
            keyFingerprintSha256Hex = "a".repeat(64),
            trustSnapshotJws = "signed-snapshot",
            trustSnapshot = snapshot,
            receivedElapsedRealtimeMillis = 100L,
            canRelayTrustSnapshots = true
        )
        val authorityRepository = PosRepositoryImpl(
            database = database,
            nowProvider = { 1_800_000_000_100L },
            localTransportIdentityProvider = { identity }
        )
        authorityRepository.saveProduct(
            Product(
                name = "Produk Authority",
                sku = "AUTH-01",
                priceRupiah = 3_000L,
                stockQuantity = 3L,
                inputAverageCostRupiah = 1_000L
            )
        )
        val product = authorityRepository.observeProducts().first().single()
        authorityRepository.checkout(
            CheckoutRequest(
                lines = listOf(CheckoutLine(product.id, 1L)),
                paidRupiah = 3_000L
            )
        )

        val events = database.inventoryLedgerDao().eventsForProduct(
            database.posDao().getProductById(product.id)!!.syncId
        ).sortedBy { it.authoritySequence }
        assertEquals(2, events.size)
        assertEquals(listOf(1L, 2L), events.map { it.authoritySequence })
        assertTrue(events.all {
            it.authorityDeviceId == deviceId &&
                it.authorityEpoch == 4L &&
                it.originatingDeviceId == deviceId
        })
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
        assertTrue("A rolled-back checkout must not leave inventory ledger events.",
            database.inventoryLedgerDao().allEvents().isEmpty())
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
        assertTrue("A rolled-back checkout must roll back its stock ledger entries.",
            database.inventoryLedgerDao().allEvents().isEmpty())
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
                paymentReference = "  BRI-REF-123  ",
                paymentConfirmedByCashier = true
            )
        )

        assertEquals(PaymentMethod.QRIS_STATIC, receipt.sale.paymentMethod)
        assertEquals("BRI-REF-123", receipt.sale.paymentReference)
        assertNotNull(receipt.sale.paymentConfirmedAtEpochMillis)
        assertEquals(receipt.sale.createdAtEpochMillis, receipt.sale.paymentConfirmedAtEpochMillis)
        assertEquals(5_000L, receipt.sale.totalRupiah)
        assertEquals(5_000L, receipt.sale.paidRupiah)
        assertEquals(0L, receipt.sale.changeRupiah)
        assertEquals(3L, dao.getProductById(product.id)?.stockQuantity)

        val stored = dao.getTransactionById(receipt.sale.id)
        assertNotNull(stored)
        assertEquals("QRIS_STATIC", stored?.paymentMethod)
        assertEquals("BRI-REF-123", stored?.paymentReference)
        assertEquals(receipt.sale.paymentConfirmedAtEpochMillis, stored?.paymentConfirmedAtEpochMillis)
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
