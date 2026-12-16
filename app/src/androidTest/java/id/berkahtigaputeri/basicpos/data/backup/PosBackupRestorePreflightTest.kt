package id.berkahtigaputeri.basicpos.data.backup

import android.content.Context
import android.net.Uri
import androidx.datastore.preferences.preferencesDataStoreFile
import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import id.berkahtigaputeri.basicpos.data.local.BerkahPosDatabase
import id.berkahtigaputeri.basicpos.data.local.entity.CategoryEntity
import id.berkahtigaputeri.basicpos.data.local.entity.InventoryAdjustmentEntity
import id.berkahtigaputeri.basicpos.data.local.entity.InventoryPurchaseEntity
import id.berkahtigaputeri.basicpos.data.local.entity.InventoryPurchaseItemEntity
import id.berkahtigaputeri.basicpos.data.local.entity.OperatingExpenseEntity
import id.berkahtigaputeri.basicpos.data.local.entity.ProductEntity
import id.berkahtigaputeri.basicpos.data.local.entity.QrisReconciliationEntity
import id.berkahtigaputeri.basicpos.data.local.entity.QrisStatementBatchEntity
import id.berkahtigaputeri.basicpos.data.local.entity.QrisStatementEntryEntity
import id.berkahtigaputeri.basicpos.data.local.entity.SalesReturnEntity
import id.berkahtigaputeri.basicpos.data.local.entity.SalesReturnItemEntity
import id.berkahtigaputeri.basicpos.data.local.entity.SalesTransactionEntity
import id.berkahtigaputeri.basicpos.data.local.entity.StoreProfileEntity
import id.berkahtigaputeri.basicpos.data.local.entity.TransactionItemEntity
import id.berkahtigaputeri.basicpos.data.preferences.UserPreferencesRepository
import id.berkahtigaputeri.basicpos.domain.model.QrisVerificationMethods
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.UUID

@RunWith(AndroidJUnit4::class)
class PosBackupRestorePreflightTest {
    private lateinit var context: Context
    private val databases = mutableListOf<BerkahPosDatabase>()
    private val files = mutableListOf<File>()
    private val preferenceFiles = mutableListOf<File>()

    @Before
    fun setUp() {
        context = InstrumentationRegistry.getInstrumentation().targetContext
    }

    @After
    fun tearDown() {
        databases.forEach { runCatching { it.close() } }
        files.forEach { it.delete() }
        preferenceFiles.forEach { it.delete() }
    }

    @Test
    fun truncatedInconsistentAndOversizedFilesAreRejectedBeforeDatabaseReplacement() = runBlocking {
        val sourceDatabase = newDatabase()
        val activeDatabase = newDatabase()
        val sourcePreferences = newPreferences("source")
        val activePreferences = newPreferences("active")
        seedDatabase(sourceDatabase, "Sumber")
        seedDatabase(activeDatabase, "Toko Aktif")
        sourcePreferences.setLowStockThreshold(21L)
        activePreferences.setLowStockThreshold(7L)

        val backupFile = newFile("preflight")
        val backupUri = Uri.fromFile(backupFile)
        exportPlaintextJsonFixture(
            PosBackupService(sourceDatabase, context.contentResolver, sourcePreferences),
            backupFile
        )
        val validPayload = JSONObject(backupFile.readText(Charsets.UTF_8))

        val beforeActiveState = snapshotBackupState(activeDatabase, activePreferences)

        // Truncated JSON must fail during parsing, before any Room/DataStore mutation.
        backupFile.writeText("{\"format\":\"BERKAH_POS_BACKUP\"")
        assertRestoreFails(backupUri, activeDatabase, activePreferences)

        // Valid JSON with an invalid stock value must fail the preflight validator.
        val inconsistentPayload = JSONObject(validPayload.toString())
        inconsistentPayload.getJSONArray("products")
            .getJSONObject(0)
            .put("stockQuantity", -1L)
        backupFile.writeText(inconsistentPayload.toString())
        assertRestoreFails(backupUri, activeDatabase, activePreferences)

        // The stream reader must reject the first byte beyond the shared 25 MiB boundary.
        backupFile.writeBytes(ByteArray(POS_BACKUP_MAX_BYTES + 1))
        assertRestoreFails(backupUri, activeDatabase, activePreferences)

        assertEquals(beforeActiveState, snapshotBackupState(activeDatabase, activePreferences))
    }

    @Test
    fun rejectsMissingAndNonArrayFinanceCollectionsForSchemaVersionsFiveThroughTen() = runBlocking {
        val sourceDatabase = newDatabase()
        val activeDatabase = newDatabase()
        val sourcePreferences = newPreferences("finance-source")
        val activePreferences = newPreferences("finance-active")
        seedDatabase(sourceDatabase, "Sumber")
        seedDatabase(activeDatabase, "Aktif")
        sourcePreferences.setLowStockThreshold(21L)
        activePreferences.setLowStockThreshold(7L)

        val backupFile = newFile("finance-validation")
        val backupUri = Uri.fromFile(backupFile)
        exportPlaintextJsonFixture(
            PosBackupService(sourceDatabase, context.contentResolver, sourcePreferences),
            backupFile
        )
        val validPayload = JSONObject(backupFile.readText(Charsets.UTF_8))
        // Prove the unmodified fixture is valid before using it for negative schema tests.
        val validTargetDatabase = newDatabase()
        try {
            val validTargetPreferences = newPreferences("finance-valid-target")
            val validSummary = PosBackupService(
                validTargetDatabase, context.contentResolver, validTargetPreferences
            ).restoreFrom(backupUri)
            assertEquals(1, validSummary.categoryCount)
            assertEquals(1, validSummary.productCount)
            assertEquals(1, validSummary.transactionCount)
            assertEquals(1, validSummary.transactionItemCount)
            val validDao = validTargetDatabase.posDao()
            assertEquals(1, validDao.getAllPurchasesForBackup().size)
            assertEquals(1, validDao.getAllPurchaseItemsForBackup().size)
            assertEquals(1, validDao.getAllOperatingExpensesForBackup().size)
            assertTrue(validDao.getAllOperatingExpensesForBackup().single().isVoided)
            assertEquals(1, validDao.getAllInventoryAdjustmentsForBackup().size)
            assertEquals(1, validDao.getAllSalesReturnsForBackup().size)
            assertEquals(1, validDao.getAllSalesReturnItemsForBackup().size)
            assertEquals(1, validDao.getAllQrisReconciliationsForBackup().size)
        } finally {
            validTargetDatabase.close()
            databases.remove(validTargetDatabase)
        }
        val financeKeys = listOf(
            "purchases",
            "purchaseItems",
            "operatingExpenses",
            "inventoryAdjustments",
            "salesReturns",
            "salesReturnItems"
        )

        val beforeActiveState = snapshotBackupState(activeDatabase, activePreferences)

        suspend fun assertActiveStateUnchanged() {
            assertEquals(beforeActiveState, snapshotBackupState(activeDatabase, activePreferences))
        }

        for (schemaVersion in 5L..10L) {
            for (key in financeKeys) {
                val missingArray = JSONObject(validPayload.toString()).apply {
                    put("schemaVersion", schemaVersion)
                    remove(key)
                }
                backupFile.writeText(missingArray.toString(), Charsets.UTF_8)
                assertRestoreFails(backupUri, activeDatabase, activePreferences)
                assertActiveStateUnchanged()

                val wrongType = JSONObject(validPayload.toString()).apply {
                    put("schemaVersion", schemaVersion)
                    put(key, "not-an-array")
                }
                backupFile.writeText(wrongType.toString(), Charsets.UTF_8)
                assertRestoreFails(backupUri, activeDatabase, activePreferences)
                assertActiveStateUnchanged()

                val nullArray = JSONObject(validPayload.toString()).apply {
                    put("schemaVersion", schemaVersion)
                    put(key, JSONObject.NULL)
                }
                backupFile.writeText(nullArray.toString(), Charsets.UTF_8)
                assertRestoreFails(backupUri, activeDatabase, activePreferences)
                assertActiveStateUnchanged()
            }

            val allFinanceCollectionsMissing = JSONObject(validPayload.toString()).apply {
                put("schemaVersion", schemaVersion)
                financeKeys.forEach { remove(it) }
            }
            backupFile.writeText(allFinanceCollectionsMissing.toString(), Charsets.UTF_8)
            assertRestoreFails(backupUri, activeDatabase, activePreferences)
            assertActiveStateUnchanged()

            val missingVoidedFlag = JSONObject(validPayload.toString()).apply {
                put("schemaVersion", schemaVersion)
                getJSONArray("operatingExpenses").getJSONObject(0).remove("isVoided")
            }
            backupFile.writeText(missingVoidedFlag.toString(), Charsets.UTF_8)
            assertRestoreFails(backupUri, activeDatabase, activePreferences)
            assertActiveStateUnchanged()

            val stringVoidedFlag = JSONObject(validPayload.toString()).apply {
                put("schemaVersion", schemaVersion)
                getJSONArray("operatingExpenses").getJSONObject(0).put("isVoided", "false")
            }
            backupFile.writeText(stringVoidedFlag.toString(), Charsets.UTF_8)
            assertRestoreFails(backupUri, activeDatabase, activePreferences)
            assertActiveStateUnchanged()

            val nullVoidedFlag = JSONObject(validPayload.toString()).apply {
                put("schemaVersion", schemaVersion)
                getJSONArray("operatingExpenses").getJSONObject(0).put("isVoided", JSONObject.NULL)
            }
            backupFile.writeText(nullVoidedFlag.toString(), Charsets.UTF_8)
            assertRestoreFails(backupUri, activeDatabase, activePreferences)
            assertActiveStateUnchanged()
        }
    }


    @Test
    fun restoresVersionEightCashNamedRefundFieldAsTenderNeutralAmount() = runBlocking {
        val sourceDatabase = newDatabase()
        val targetDatabase = newDatabase()
        val sourcePreferences = newPreferences("refund-v8-source")
        val targetPreferences = newPreferences("refund-v8-target")
        seedDatabase(sourceDatabase, "Refund compatibility")

        val backupFile = newFile("refund-v8-compatibility")
        val backupUri = Uri.fromFile(backupFile)
        exportPlaintextJsonFixture(
            PosBackupService(sourceDatabase, context.contentResolver, sourcePreferences),
            backupFile
        )

        val legacyPayload = JSONObject(backupFile.readText(Charsets.UTF_8)).apply {
            put("schemaVersion", 8L)
            val returnRow = getJSONArray("salesReturns").getJSONObject(0)
            returnRow.put("refundCashRupiah", returnRow.getLong("refundAmountRupiah"))
            returnRow.remove("refundAmountRupiah")
        }
        backupFile.writeText(legacyPayload.toString(), Charsets.UTF_8)

        PosBackupService(targetDatabase, context.contentResolver, targetPreferences)
            .restoreFrom(backupUri)

        val restoredReturn = targetDatabase.posDao().getAllSalesReturnsForBackup().single()
        assertEquals(100L, restoredReturn.refundAmountRupiah)
    }


    @Test
    fun rejectsMissingPaymentStatusForSchemaVersionsEightThroughTenWithoutChangingActiveData() = runBlocking {
        val sourceDatabase = newDatabase()
        val activeDatabase = newDatabase()
        val sourcePreferences = newPreferences("payment-status-source")
        val activePreferences = newPreferences("payment-status-active")
        seedDatabase(sourceDatabase, "Sumber status pembayaran")
        seedDatabase(activeDatabase, "Aktif status pembayaran")
        sourcePreferences.setLowStockThreshold(21L)
        activePreferences.setLowStockThreshold(7L)

        val backupFile = newFile("missing-payment-status")
        val backupUri = Uri.fromFile(backupFile)
        exportPlaintextJsonFixture(
            PosBackupService(sourceDatabase, context.contentResolver, sourcePreferences),
            backupFile
        )
        val validPayload = JSONObject(backupFile.readText(Charsets.UTF_8))
        val beforeActiveState = snapshotBackupState(activeDatabase, activePreferences)

        for (schemaVersion in 8L..10L) {
            val missingStatus = JSONObject(validPayload.toString()).apply {
                put("schemaVersion", schemaVersion)
                getJSONArray("transactions").getJSONObject(0).remove("paymentStatus")
                if (schemaVersion == 8L) {
                    val returnRow = getJSONArray("salesReturns").getJSONObject(0)
                    returnRow.put("refundCashRupiah", returnRow.getLong("refundAmountRupiah"))
                    returnRow.remove("refundAmountRupiah")
                }
            }
            backupFile.writeText(missingStatus.toString(), Charsets.UTF_8)
            assertRestoreFails(backupUri, activeDatabase, activePreferences)
            assertEquals(beforeActiveState, snapshotBackupState(activeDatabase, activePreferences))
        }
    }

    @Test
    fun rejectsMissingQrisStatementCollectionsForSchemaVersionsEightThroughTen() = runBlocking {
        val sourceDatabase = newDatabase()
        val targetDatabase = newDatabase()
        val sourcePreferences = newPreferences("qris-schema-source")
        val targetPreferences = newPreferences("qris-schema-target")
        seedDatabase(sourceDatabase, "QRIS schema compatibility")

        val backupFile = newFile("qris-schema-preflight")
        val backupUri = Uri.fromFile(backupFile)
        exportPlaintextJsonFixture(
            PosBackupService(sourceDatabase, context.contentResolver, sourcePreferences),
            backupFile
        )
        val validPayload = JSONObject(backupFile.readText(Charsets.UTF_8))
        val qrisKeys = listOf(
            "qrisStatementBatches",
            "qrisStatementEntries",
            "qrisReconciliations"
        )

        for (schemaVersion in 8L..10L) {
            for (key in qrisKeys) {
                val missingCollection = JSONObject(validPayload.toString()).apply {
                    put("schemaVersion", schemaVersion)
                    remove(key)
                }
                backupFile.writeText(missingCollection.toString(), Charsets.UTF_8)
                assertRestoreFails(backupUri, targetDatabase, targetPreferences)
            }
        }
    }

    @Test
    fun restoresFrozenSchemaFaithfulFinanceFixturesForVersionsFiveThroughSeven() = runBlocking {
        val testAssets = InstrumentationRegistry.getInstrumentation().context.assets
        for (schemaVersion in 5L..7L) {
            val fixtureText = testAssets.open("backup-fixtures/schema-v$schemaVersion.json")
                .bufferedReader(Charsets.UTF_8)
                .use { it.readText() }
            assertEquals(schemaVersion, JSONObject(fixtureText).getLong("schemaVersion"))

            val backupFile = newFile("historical-schema-$schemaVersion")
            backupFile.writeText(fixtureText, Charsets.UTF_8)
            val targetDatabase = newDatabase()
            try {
                val targetPreferences = newPreferences("historical-schema-$schemaVersion")
                val summary = PosBackupService(
                    targetDatabase, context.contentResolver, targetPreferences
                ).restoreFrom(Uri.fromFile(backupFile))
                assertEquals(1, summary.categoryCount)
                assertEquals(1, summary.productCount)
                assertEquals(1, summary.transactionCount)
                assertEquals(1, summary.transactionItemCount)
                val dao = targetDatabase.posDao()
                val sale = dao.getAllTransactionsForBackup().single()
                assertEquals("PAID", sale.paymentStatus)
                assertEquals("CASH", sale.paymentMethod)
                assertTrue(dao.getAllPurchasesForBackup().isEmpty())
                assertTrue(dao.getAllPurchaseItemsForBackup().isEmpty())
                assertTrue(dao.getAllOperatingExpensesForBackup().isEmpty())
                assertTrue(dao.getAllInventoryAdjustmentsForBackup().isEmpty())
                assertTrue(dao.getAllSalesReturnsForBackup().isEmpty())
                assertTrue(dao.getAllSalesReturnItemsForBackup().isEmpty())
            } finally {
                targetDatabase.close()
                databases.remove(targetDatabase)
            }
        }
    }

    @Test
    fun acceptsHistoricalSchemaVersionsTwoThroughFourWithoutFinanceCollections() = runBlocking {
        val backupFile = newFile("legacy-finance-omissions")
        val backupUri = Uri.fromFile(backupFile)
        val financeKeys = listOf(
            "purchases",
            "purchaseItems",
            "operatingExpenses",
            "inventoryAdjustments",
            "salesReturns",
            "salesReturnItems",
            "qrisStatementBatches",
            "qrisStatementEntries",
            "qrisReconciliations"
        )

        for (schemaVersion in 2L..4L) {
            val legacyPayload = historicalBackupPayload(schemaVersion)
            financeKeys.forEach { key ->
                assertTrue("Historical schema $schemaVersion must omit $key.", !legacyPayload.has(key))
            }
            backupFile.writeText(legacyPayload.toString(2), Charsets.UTF_8)

            val targetDatabase = newDatabase()
            try {
                val targetPreferences = newPreferences("legacy-finance-target-$schemaVersion")
                val summary = PosBackupService(targetDatabase, context.contentResolver, targetPreferences)
                    .restoreFrom(backupUri)
                val restoredDao = targetDatabase.posDao()
                val restoredProduct = restoredDao.getAllProductsForBackup().single()
                val restoredSale = restoredDao.getAllTransactionsForBackup().single()

                assertEquals(1, summary.categoryCount)
                assertEquals(1, summary.productCount)
                assertEquals(1, summary.transactionCount)
                assertEquals(1, summary.transactionItemCount)
                assertEquals("PAID", restoredSale.paymentStatus)
                assertEquals("CASH", restoredSale.paymentMethod)
                assertEquals(1_000L, restoredSale.paidRupiah)
                assertEquals(0L, restoredSale.changeRupiah)
                if (schemaVersion == 2L) {
                    assertEquals(null, restoredSale.storeNameSnapshot)
                } else {
                    assertEquals("Toko Historis", restoredSale.storeNameSnapshot)
                }
                if (schemaVersion == 4L) {
                    assertEquals("KODE-LEGACY-04", restoredProduct.barcode)
                } else {
                    assertEquals(null, restoredProduct.barcode)
                }

                assertTrue(restoredDao.getAllPurchasesForBackup().isEmpty())
                assertTrue(restoredDao.getAllPurchaseItemsForBackup().isEmpty())
                assertTrue(restoredDao.getAllOperatingExpensesForBackup().isEmpty())
                assertTrue(restoredDao.getAllInventoryAdjustmentsForBackup().isEmpty())
                assertTrue(restoredDao.getAllSalesReturnsForBackup().isEmpty())
                assertTrue(restoredDao.getAllSalesReturnItemsForBackup().isEmpty())
                assertTrue(restoredDao.getAllQrisStatementBatchesForBackup().isEmpty())
                assertTrue(restoredDao.getAllQrisStatementEntriesForBackup().isEmpty())
                assertTrue(restoredDao.getAllQrisReconciliationsForBackup().isEmpty())
                assertEquals(5L, targetPreferences.lowStockThreshold.first())
            } finally {
                targetDatabase.close()
                databases.remove(targetDatabase)
            }
        }
    }

    @Test
    fun unavailableSafReadAndWriteTargetsFailWithoutChangingLocalData() = runBlocking {
        val database = newDatabase()
        val preferences = newPreferences("saf-failure")
        seedDatabase(database, "Toko SAF")
        preferences.setLowStockThreshold(13L)

        val beforeState = snapshotBackupState(database, preferences)
        val unavailableUri = Uri.parse("content://prompt10-missing-provider/backup.json")
        val service = PosBackupService(database, context.contentResolver, preferences)

        val readFailure = runCatching { service.restoreFrom(unavailableUri) }
        assertTrue("An unavailable SAF source must fail.", readFailure.isFailure)

        val writeFailure = runCatching {
            service.exportTo(unavailableUri, "BerkahPOS-Test-Backup-2026".toCharArray())
        }
        assertTrue("An unavailable SAF destination must fail.", writeFailure.isFailure)

        assertEquals(beforeState, snapshotBackupState(database, preferences))
    }

    private suspend fun assertRestoreFails(
        uri: Uri,
        database: BerkahPosDatabase,
        preferences: UserPreferencesRepository
    ) {
        val failure = runCatching {
            PosBackupService(database, context.contentResolver, preferences).restoreFrom(uri)
        }
        assertTrue("Invalid backup input must be rejected.", failure.isFailure)
    }

    private suspend fun seedDatabase(database: BerkahPosDatabase, label: String) {
        val dao = database.posDao()
        dao.upsertStoreProfile(
            StoreProfileEntity(
                id = 1,
                storeName = label,
                ownerName = "Pemilik $label",
                updatedAtEpochMillis = 100L
            )
        )
        dao.insertCategoriesForBackup(
            listOf(CategoryEntity(id = 1L, name = "Kategori $label", createdAtEpochMillis = 100L))
        )
        dao.insertProductsForBackup(
            listOf(
                ProductEntity(
                    id = 1L,
                    name = "Produk $label",
                    sku = "SKU-$label",
                    priceRupiah = 1_000L,
                    stockQuantity = 8L,
                    categoryId = 1L,
                    updatedAtEpochMillis = 100L,
                    inventoryValueRupiah = 1_200L
                )
            )
        )

        val sale = SalesTransactionEntity(
            id = 11L,
            transactionNumber = "TRANSAKSI-$label",
            createdAtEpochMillis = 1_000L,
            subtotalRupiah = 1_000L,
            discountRupiah = 0L,
            taxRupiah = 0L,
            totalRupiah = 1_000L,
            paidRupiah = 1_000L,
            changeRupiah = 0L,
            storeNameSnapshot = label,
            paymentMethod = "QRIS_STATIC",
            paymentReference = "REF-$label",
            paymentConfirmedAtEpochMillis = 1_200L,
            paymentStatus = "PAID"
        )
        dao.insertTransactionsForBackup(listOf(sale))
        dao.insertTransactionItemsForBackup(
            listOf(
                TransactionItemEntity(
                    id = 12L,
                    transactionId = sale.id,
                    productId = 1L,
                    productNameSnapshot = "Produk $label",
                    skuSnapshot = "SKU-$label",
                    unitPriceRupiah = 1_000L,
                    quantity = 1L,
                    lineTotalRupiah = 1_000L,
                    lineCostRupiah = 150L,
                    unitCostRupiah = 150L
                )
            )
        )

        val purchase = InventoryPurchaseEntity(
            id = 21L,
            purchaseNumber = "PEMBELIAN-$label",
            supplierName = "Pemasok $label",
            purchasedAtEpochMillis = 1_300L,
            subtotalRupiah = 500L,
            additionalCostRupiah = 50L,
            totalCostRupiah = 550L,
            note = "Snapshot $label"
        )
        dao.insertPurchase(purchase)
        dao.insertPurchaseItems(
            listOf(
                InventoryPurchaseItemEntity(
                    id = 22L,
                    purchaseId = purchase.id,
                    productId = 1L,
                    productNameSnapshot = "Produk $label",
                    skuSnapshot = "SKU-$label",
                    quantity = 1L,
                    unitPurchaseCostRupiah = 500L,
                    lineSubtotalRupiah = 500L,
                    allocatedAdditionalCostRupiah = 50L,
                    inventoryValueAfterRupiah = 550L
                )
            )
        )
        dao.insertOperatingExpense(
            OperatingExpenseEntity(
                id = 31L,
                category = "UTILITAS",
                description = "Biaya $label",
                amountRupiah = 25_000L,
                incurredAtEpochMillis = 1_400L,
                isVoided = true,
                createdAtEpochMillis = 1_350L,
                updatedAtEpochMillis = 1_450L
            )
        )
        dao.insertInventoryAdjustment(
            InventoryAdjustmentEntity(
                id = 41L,
                productId = 1L,
                productNameSnapshot = "Produk $label",
                adjustmentType = "OPENING",
                quantity = 8L,
                inventoryValueChangeRupiah = 800L,
                financialLossRupiah = null,
                note = "Saldo awal $label",
                createdAtEpochMillis = 1_500L
            )
        )
        val saleReturn = SalesReturnEntity(
            id = 51L,
            returnNumber = "RETUR-$label",
            sourceTransactionId = sale.id,
            createdAtEpochMillis = 1_600L,
            salesReversalRupiah = 100L,
            taxReversalRupiah = 0L,
            refundAmountRupiah = 100L,
            costReversalRupiah = 0L,
            note = "Retur $label"
        )
        dao.insertSalesReturn(saleReturn)
        dao.insertSalesReturnItems(
            listOf(
                SalesReturnItemEntity(
                    id = 61L,
                    returnId = saleReturn.id,
                    sourceTransactionItemId = 12L,
                    productId = 1L,
                    productNameSnapshot = "Produk $label",
                    quantity = 1L,
                    salesReversalRupiah = 100L,
                    taxReversalRupiah = 0L,
                    lineCostReversalRupiah = 0L,
                    restocked = false
                )
            )
        )

        val batch = QrisStatementBatchEntity(
            id = 71L,
            provider = "MERCHANT_STATEMENT",
            sourceType = "MANUAL",
            fileName = null,
            contentHash = null,
            importedAtEpochMillis = 1_700L,
            importedByLabel = label,
            totalEntries = 1,
            validEntries = 1,
            invalidEntries = 0
        )
        val entry = QrisStatementEntryEntity(
            id = 72L,
            batchId = batch.id,
            provider = batch.provider,
            providerTransactionReference = "REF-$label",
            merchantId = "MID-$label",
            merchantScopeKey = "MID-$label",
            amountRupiah = 1_000L,
            currencyCode = "IDR",
            providerTransactionDateEpochMillis = 1_100L,
            providerTransactionStatus = "SUCCESS",
            originalProviderStatusText = "Berhasil"
        )
        dao.insertQrisStatementBatchesForRestore(listOf(batch))
        dao.insertQrisStatementEntriesForRestore(listOf(entry))
        dao.insertQrisReconciliationsForRestore(
            listOf(
                QrisReconciliationEntity(
                    id = 73L,
                    posTransactionId = sale.id,
                    statementEntryId = entry.id,
                    verificationMethod = QrisVerificationMethods.MANUAL_STATEMENT_ENTRY,
                    reconciledAtEpochMillis = 1_200L,
                    reconciledByLabel = label
                )
            )
        )
    }

    /**
     * Mirrors the historical JSON serializers rather than downgrading a schema-v8 export.
     * Schema v2 omitted transaction store snapshots; v3 added them; v4 added product barcode.
     * Source history: v2/v3 serializer 1e102e5, v4 serializer 9a45dde7, finance schema v5 8bf3f91.
     * No actual user-exported v2-v4 backup files are checked into this repository.
     */
    private fun historicalBackupPayload(schemaVersion: Long): JSONObject {
        require(schemaVersion in 2L..4L)

        val product = JSONObject()
            .put("id", 1L)
            .put("name", "Produk Historis")
            .put("sku", "SKU-HISTORIS")
        if (schemaVersion == 4L) {
            product.put("barcode", "KODE-LEGACY-04")
        }
        product
            .put("priceRupiah", 1_000L)
            .put("stockQuantity", 4L)
            .put("categoryId", 1L)
            .put("updatedAtEpochMillis", 1_000L)

        val transaction = JSONObject()
            .put("id", 1L)
            .put("transactionNumber", "TRANSAKSI-HISTORIS-$schemaVersion")
            .put("createdAtEpochMillis", 1_100L)
            .put("subtotalRupiah", 1_000L)
            .put("discountRupiah", 0L)
            .put("taxRupiah", 0L)
            .put("totalRupiah", 1_000L)
            .put("paidRupiah", 1_000L)
            .put("changeRupiah", 0L)
        if (schemaVersion >= 3L) {
            transaction
                .put("storeNameSnapshot", "Toko Historis")
                .put("storeOwnerSnapshot", "Pemilik Historis")
                .put("storeAddressSnapshot", "Jalan Historis")
                .put("storePhoneSnapshot", "081200000000")
                .put("receiptFooterSnapshot", "Terima kasih")
        }

        return JSONObject()
            .put("format", "BERKAH_POS_BACKUP")
            .put("schemaVersion", schemaVersion)
            .put("exportedAtEpochMillis", 1_200L)
            .put("settings", JSONObject().put("lowStockThreshold", 5L))
            .put(
                "storeProfile",
                JSONObject()
                    .put("id", 1L)
                    .put("storeName", "Toko Historis")
                    .put("ownerName", "Pemilik Historis")
                    .put("address", "Jalan Historis")
                    .put("phoneNumber", "081200000000")
                    .put("receiptFooter", "Terima kasih")
                    .put("updatedAtEpochMillis", 1_000L)
            )
            .put(
                "categories",
                org.json.JSONArray().put(
                    JSONObject()
                        .put("id", 1L)
                        .put("name", "Kategori Historis")
                        .put("createdAtEpochMillis", 900L)
                )
            )
            .put("products", org.json.JSONArray().put(product))
            .put("transactions", org.json.JSONArray().put(transaction))
            .put(
                "transactionItems",
                org.json.JSONArray().put(
                    JSONObject()
                        .put("id", 1L)
                        .put("transactionId", 1L)
                        .put("productId", 1L)
                        .put("productNameSnapshot", "Produk Historis")
                        .put("skuSnapshot", "SKU-HISTORIS")
                        .put("unitPriceRupiah", 1_000L)
                        .put("quantity", 1L)
                        .put("lineTotalRupiah", 1_000L)
                )
            )
    }

    private data class BackupStateSnapshot(
        val storeProfile: StoreProfileEntity?,
        val categories: List<CategoryEntity>,
        val products: List<ProductEntity>,
        val transactions: List<SalesTransactionEntity>,
        val transactionItems: List<TransactionItemEntity>,
        val purchases: List<InventoryPurchaseEntity>,
        val purchaseItems: List<InventoryPurchaseItemEntity>,
        val operatingExpenses: List<OperatingExpenseEntity>,
        val inventoryAdjustments: List<InventoryAdjustmentEntity>,
        val salesReturns: List<SalesReturnEntity>,
        val salesReturnItems: List<SalesReturnItemEntity>,
        val qrisStatementBatches: List<QrisStatementBatchEntity>,
        val qrisStatementEntries: List<QrisStatementEntryEntity>,
        val qrisReconciliations: List<QrisReconciliationEntity>,
        val lowStockThreshold: Long
    )

    private suspend fun snapshotBackupState(
        database: BerkahPosDatabase,
        preferences: UserPreferencesRepository
    ): BackupStateSnapshot {
        val dao = database.posDao()
        return BackupStateSnapshot(
            storeProfile = dao.getStoreProfileForBackup(),
            categories = dao.getAllCategoriesForBackup(),
            products = dao.getAllProductsForBackup(),
            transactions = dao.getAllTransactionsForBackup(),
            transactionItems = dao.getAllTransactionItemsForBackup(),
            purchases = dao.getAllPurchasesForBackup(),
            purchaseItems = dao.getAllPurchaseItemsForBackup(),
            operatingExpenses = dao.getAllOperatingExpensesForBackup(),
            inventoryAdjustments = dao.getAllInventoryAdjustmentsForBackup(),
            salesReturns = dao.getAllSalesReturnsForBackup(),
            salesReturnItems = dao.getAllSalesReturnItemsForBackup(),
            qrisStatementBatches = dao.getAllQrisStatementBatchesForBackup(),
            qrisStatementEntries = dao.getAllQrisStatementEntriesForBackup(),
            qrisReconciliations = dao.getAllQrisReconciliationsForBackup(),
            lowStockThreshold = preferences.lowStockThreshold.first()
        )
    }

    private fun newDatabase(): BerkahPosDatabase =
        Room.inMemoryDatabaseBuilder(context, BerkahPosDatabase::class.java)
            .allowMainThreadQueries()
            .build()
            .also { databases += it }

    private fun newPreferences(label: String): UserPreferencesRepository {
        val name = "prompt10-preflight-$label-${UUID.randomUUID()}"
        preferenceFiles += context.preferencesDataStoreFile(name)
        return UserPreferencesRepository(context, name)
    }

    private fun newFile(label: String): File =
        File(context.cacheDir, "prompt10-$label-${UUID.randomUUID()}.json")
            .also { files += it }
}
