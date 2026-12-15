package id.berkahtigaputeri.basicpos.data.backup

import android.content.Context
import android.database.sqlite.SQLiteException
import android.net.Uri
import androidx.datastore.preferences.preferencesDataStoreFile
import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import id.berkahtigaputeri.basicpos.data.local.BerkahPosDatabase
import id.berkahtigaputeri.basicpos.data.local.entity.CategoryEntity
import id.berkahtigaputeri.basicpos.data.local.entity.ProductEntity
import id.berkahtigaputeri.basicpos.data.local.entity.QrisReconciliationEntity
import id.berkahtigaputeri.basicpos.data.local.entity.QrisStatementBatchEntity
import id.berkahtigaputeri.basicpos.data.local.entity.QrisStatementEntryEntity
import id.berkahtigaputeri.basicpos.data.local.entity.SalesTransactionEntity
import id.berkahtigaputeri.basicpos.data.local.entity.StoreProfileEntity
import id.berkahtigaputeri.basicpos.data.local.entity.TransactionItemEntity
import id.berkahtigaputeri.basicpos.data.preferences.UserPreferencesRepository
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

@RunWith(AndroidJUnit4::class)
class PosBackupServiceRoundTripTest {
    private lateinit var context: Context
    private val databases = mutableListOf<BerkahPosDatabase>()
    private val backupFiles = mutableListOf<File>()
    private val preferenceFiles = mutableListOf<File>()

    @Before
    fun setUp() {
        context = InstrumentationRegistry.getInstrumentation().targetContext
    }

    @After
    fun tearDown() {
        databases.forEach { runCatching { it.close() } }
        backupFiles.forEach { it.delete() }
        preferenceFiles.forEach { it.delete() }
    }

    @Test
    fun versionTenExportRestorePreservesPaidPendingAndReconciliationGraph() = runBlocking {
        val sourceDatabase = newDatabase()
        val targetDatabase = newDatabase()
        val sourcePreferences = newPreferences("roundtrip-source")
        val targetPreferences = newPreferences("roundtrip-target")
        seedFullQrisSnapshot(sourceDatabase, "ROUNDTRIP")
        sourcePreferences.setLowStockThreshold(17L)
        targetPreferences.setLowStockThreshold(4L)

        val backupFile = newBackupFile("version-10-roundtrip")
        val backupUri = Uri.fromFile(backupFile)
        val backupPassword = "BerkahPOS-Test-Backup-2026"
        PosBackupService(sourceDatabase, context.contentResolver, sourcePreferences)
            .exportTo(backupUri, backupPassword.toCharArray())

        val encryptedEnvelope = backupFile.readBytes()
        assertTrue(PosBackupEncryption.isEncryptedBackup(encryptedEnvelope))
        val exportedBytes = PosBackupEncryption.decrypt(encryptedEnvelope, backupPassword.toCharArray())
        val exported = try {
            JSONObject(String(exportedBytes, Charsets.UTF_8))
        } finally {
            encryptedEnvelope.fill(0)
            exportedBytes.fill(0)
        }
        assertEquals(10L, exported.getLong("schemaVersion"))
        assertTrue(exported.has("qrisStatementBatches"))
        assertTrue(exported.has("qrisStatementEntries"))
        assertTrue(exported.has("qrisReconciliations"))
        val exportedPersonalSales = exported.getJSONArray("transactions")
            .let { rows -> (0 until rows.length()).map { rows.getJSONObject(it) } }
            .filter { it.optString("paymentMethod") == "PERSONAL_QRIS_TRANSFER" }
            .associateBy { it.getLong("id") }
        assertEquals("PERSONAL_QRIS_TRANSFER", exportedPersonalSales.getValue(103L).getString("paymentMethod"))
        assertEquals("PAID", exportedPersonalSales.getValue(103L).getString("paymentStatus"))
        assertEquals("PERSONAL_QRIS_TRANSFER", exportedPersonalSales.getValue(104L).getString("paymentMethod"))
        assertEquals("PENDING_VERIFICATION", exportedPersonalSales.getValue(104L).getString("paymentStatus"))

        val summary = PosBackupService(targetDatabase, context.contentResolver, targetPreferences)
            .restoreFrom(backupUri, backupPassword.toCharArray())

        assertEquals(1, summary.categoryCount)
        assertEquals(1, summary.productCount)
        assertEquals(4, summary.transactionCount)
        assertEquals(4, summary.transactionItemCount)

        val sourceDao = sourceDatabase.posDao()
        val restoredDao = targetDatabase.posDao()
        val restoredSales = restoredDao.getAllTransactionsForBackup().associateBy { it.id }
        assertEquals(
            sourceDao.getAllTransactionsForBackup(),
            restoredDao.getAllTransactionsForBackup()
        )
        assertEquals("PAID", restoredSales.getValue(101L).paymentStatus)
        assertEquals("PENDING_VERIFICATION", restoredSales.getValue(102L).paymentStatus)
        assertEquals(1_000L, restoredSales.getValue(101L).paidRupiah)
        assertEquals(0L, restoredSales.getValue(102L).paidRupiah)
        assertEquals(0L, restoredSales.getValue(102L).changeRupiah)
        assertEquals(null, restoredSales.getValue(102L).paymentConfirmedAtEpochMillis)
        assertEquals("PERSONAL_QRIS_TRANSFER", restoredSales.getValue(103L).paymentMethod)
        assertEquals("PAID", restoredSales.getValue(103L).paymentStatus)
        assertEquals(3_000L, restoredSales.getValue(103L).paidRupiah)
        assertEquals(0L, restoredSales.getValue(103L).changeRupiah)
        assertEquals(null, restoredSales.getValue(103L).paymentReference)
        assertEquals(3_500L, restoredSales.getValue(103L).paymentConfirmedAtEpochMillis)
        assertEquals("PERSONAL_QRIS_TRANSFER", restoredSales.getValue(104L).paymentMethod)
        assertEquals("PENDING_VERIFICATION", restoredSales.getValue(104L).paymentStatus)
        assertEquals(0L, restoredSales.getValue(104L).paidRupiah)
        assertEquals(0L, restoredSales.getValue(104L).changeRupiah)
        assertEquals(null, restoredSales.getValue(104L).paymentReference)
        assertEquals(null, restoredSales.getValue(104L).paymentConfirmedAtEpochMillis)

        assertEquals(
            sourceDao.getAllTransactionItemsForBackup(),
            restoredDao.getAllTransactionItemsForBackup()
        )
        assertEquals(
            sourceDao.getAllQrisStatementBatchesForBackup(),
            restoredDao.getAllQrisStatementBatchesForBackup()
        )
        assertEquals(
            sourceDao.getAllQrisStatementEntriesForBackup(),
            restoredDao.getAllQrisStatementEntriesForBackup()
        )
        assertEquals(
            sourceDao.getAllQrisReconciliationsForBackup(),
            restoredDao.getAllQrisReconciliationsForBackup()
        )

        val restoredReconciliation = restoredDao.getAllQrisReconciliationsForBackup().single()
        val restoredEntry = restoredDao.getAllQrisStatementEntriesForBackup().single()
        assertEquals(101L, restoredReconciliation.posTransactionId)
        assertEquals(restoredEntry.id, restoredReconciliation.statementEntryId)
        assertEquals("ROUNDTRIP-REF-PAID", restoredEntry.providerTransactionReference)
        assertEquals(17L, targetPreferences.lowStockThreshold.first())
    }

    @Test
    fun legacyVersionsTwoThroughSevenDefaultMissingPaymentStatusToPaid() = runBlocking {
        val sourceDatabase = newDatabase()
        val sourcePreferences = newPreferences("legacy-source")
        seedLegacyCashSnapshot(sourceDatabase)

        val backupFile = newBackupFile("legacy-version-fixture")
        val backupUri = Uri.fromFile(backupFile)
        exportPlaintextJsonFixture(
            PosBackupService(sourceDatabase, context.contentResolver, sourcePreferences),
            backupFile
        )

        val currentPayload = JSONObject(backupFile.readText())
        for (schemaVersion in 2L..7L) {
            val legacyPayload = JSONObject(currentPayload.toString())
            legacyPayload.put("schemaVersion", schemaVersion)
            legacyPayload.getJSONArray("transactions")
                .getJSONObject(0)
                .apply {
                    remove("paymentStatus")
                    remove("paymentMethod")
                    remove("paymentReference")
                    remove("paymentConfirmedAtEpochMillis")
                }
            removeQrisArrays(legacyPayload)
            backupFile.writeText(legacyPayload.toString())

            val targetDatabase = newDatabase()
            try {
                val targetPreferences = newPreferences("legacy-target-$schemaVersion")
                PosBackupService(targetDatabase, context.contentResolver, targetPreferences)
                    .restoreFrom(backupUri)

                val restoredSale = targetDatabase.posDao().getAllTransactionsForBackup().single()
                assertEquals("Legacy schema $schemaVersion must default to PAID.", "PAID", restoredSale.paymentStatus)
                assertEquals("CASH", restoredSale.paymentMethod)
                assertTrue(targetDatabase.posDao().getAllQrisStatementBatchesForBackup().isEmpty())
                assertTrue(targetDatabase.posDao().getAllQrisStatementEntriesForBackup().isEmpty())
                assertTrue(targetDatabase.posDao().getAllQrisReconciliationsForBackup().isEmpty())
            } finally {
                targetDatabase.close()
                databases.remove(targetDatabase)
            }
        }
    }

    @Test
    fun legacyPlaintextSchemaTenRestoresWithoutPassword() = runBlocking {
        val sourceDatabase = newDatabase()
        val targetDatabase = newDatabase()
        val sourcePreferences = newPreferences("legacy-v10-source")
        val targetPreferences = newPreferences("legacy-v10-target")
        sourcePreferences.setLowStockThreshold(19L)
        targetPreferences.setLowStockThreshold(3L)
        seedLegacyCashSnapshot(sourceDatabase)

        val backupFile = newBackupFile("legacy-plaintext-v10")
        exportPlaintextJsonFixture(
            PosBackupService(sourceDatabase, context.contentResolver, sourcePreferences),
            backupFile
        )
        val legacyPayload = JSONObject(backupFile.readText(Charsets.UTF_8))
        assertEquals(10L, legacyPayload.getLong("schemaVersion"))
        assertFalse(PosBackupEncryption.isEncryptedBackup(backupFile.readBytes()))

        val summary = PosBackupService(targetDatabase, context.contentResolver, targetPreferences)
            .restoreFrom(Uri.fromFile(backupFile))

        assertEquals(1, summary.transactionCount)
        assertEquals("PAID", targetDatabase.posDao().getAllTransactionsForBackup().single().paymentStatus)
        assertEquals(19L, targetPreferences.lowStockThreshold.first())
    }

    @Test
    fun encryptedBackupWithWrongPasswordDoesNotMutateTargetState() = runBlocking {
        val sourceDatabase = newDatabase()
        val targetDatabase = newDatabase()
        val sourcePreferences = newPreferences("wrong-password-source")
        val targetPreferences = newPreferences("wrong-password-target")
        sourcePreferences.setLowStockThreshold(23L)
        targetPreferences.setLowStockThreshold(6L)
        seedLegacyCashSnapshot(sourceDatabase)

        val backupFile = newBackupFile("wrong-password")
        val backupPassword = "BerkahPOS-Test-Backup-2026"
        PosBackupService(sourceDatabase, context.contentResolver, sourcePreferences)
            .exportTo(Uri.fromFile(backupFile), backupPassword.toCharArray())

        val beforeTransactions = targetDatabase.posDao().getAllTransactionsForBackup()
        val beforeThreshold = targetPreferences.lowStockThreshold.first()
        val attempt = runCatching {
            PosBackupService(targetDatabase, context.contentResolver, targetPreferences)
                .restoreFrom(Uri.fromFile(backupFile), "Wrong-Backup-Password-2026".toCharArray())
        }

        assertTrue(attempt.isFailure)
        assertEquals(beforeTransactions, targetDatabase.posDao().getAllTransactionsForBackup())
        assertEquals(beforeThreshold, targetPreferences.lowStockThreshold.first())
    }

    @Test
    fun legacyBackupWithoutQrisArraysRestoresWithEmptyQrisHistory() = runBlocking {
        val sourceDatabase = newDatabase()
        val targetDatabase = newDatabase()
        val preferences = newPreferences("legacy-no-qris")
        seedLegacyCashSnapshot(sourceDatabase)

        val backupFile = newBackupFile("legacy-without-qris-arrays")
        val backupUri = Uri.fromFile(backupFile)
        exportPlaintextJsonFixture(
            PosBackupService(sourceDatabase, context.contentResolver, preferences),
            backupFile
        )

        val legacyPayload = JSONObject(backupFile.readText()).apply {
            put("schemaVersion", 7L)
            removeQrisArrays(this)
        }
        backupFile.writeText(legacyPayload.toString())

        PosBackupService(targetDatabase, context.contentResolver, newPreferences("legacy-no-qris-target"))
            .restoreFrom(backupUri)

        assertEquals(1, targetDatabase.posDao().getAllTransactionsForBackup().size)
        assertTrue(targetDatabase.posDao().getAllQrisStatementBatchesForBackup().isEmpty())
        assertTrue(targetDatabase.posDao().getAllQrisStatementEntriesForBackup().isEmpty())
        assertTrue(targetDatabase.posDao().getAllQrisReconciliationsForBackup().isEmpty())
    }

    @Test
    fun failedRoomRestoreLeavesActiveDatabaseAndPreferencesUnchanged() = runBlocking {
        val sourceDatabase = newDatabase()
        val activeDatabase = newDatabase()
        val sourcePreferences = newPreferences("rollback-source")
        val activePreferences = newPreferences("rollback-active")
        seedFullQrisSnapshot(sourceDatabase, "INCOMING")
        seedFullQrisSnapshot(activeDatabase, "ACTIVE")
        sourcePreferences.setLowStockThreshold(19L)
        activePreferences.setLowStockThreshold(3L)

        val backupFile = newBackupFile("restore-rollback")
        val backupUri = Uri.fromFile(backupFile)
        exportPlaintextJsonFixture(
            PosBackupService(sourceDatabase, context.contentResolver, sourcePreferences),
            backupFile
        )

        val activeDao = activeDatabase.posDao()
        val beforeProfile = activeDao.getStoreProfileForBackup()
        val beforeCategories = activeDao.getAllCategoriesForBackup()
        val beforeProducts = activeDao.getAllProductsForBackup()
        val beforeSales = activeDao.getAllTransactionsForBackup()
        val beforeItems = activeDao.getAllTransactionItemsForBackup()
        val beforeBatches = activeDao.getAllQrisStatementBatchesForBackup()
        val beforeEntries = activeDao.getAllQrisStatementEntriesForBackup()
        val beforeReconciliations = activeDao.getAllQrisReconciliationsForBackup()

        activeDatabase.openHelper.writableDatabase.execSQL(
            """
            CREATE TRIGGER fail_prompt30_product_restore
            BEFORE INSERT ON products
            BEGIN
                SELECT RAISE(ABORT, 'simulated backup restore failure');
            END
            """.trimIndent()
        )

        assertThrows(SQLiteException::class.java) {
            runBlocking {
                PosBackupService(activeDatabase, context.contentResolver, activePreferences)
                    .restoreFrom(backupUri)
            }
        }

        assertEquals(beforeProfile, activeDao.getStoreProfileForBackup())
        assertEquals(beforeCategories, activeDao.getAllCategoriesForBackup())
        assertEquals(beforeProducts, activeDao.getAllProductsForBackup())
        assertEquals(beforeSales, activeDao.getAllTransactionsForBackup())
        assertEquals(beforeItems, activeDao.getAllTransactionItemsForBackup())
        assertEquals(beforeBatches, activeDao.getAllQrisStatementBatchesForBackup())
        assertEquals(beforeEntries, activeDao.getAllQrisStatementEntriesForBackup())
        assertEquals(beforeReconciliations, activeDao.getAllQrisReconciliationsForBackup())
        assertEquals(3L, activePreferences.lowStockThreshold.first())
    }

    @Test
    fun productionAndDemoBackupServicesKeepQrisDataAndPreferencesSeparate() = runBlocking {
        val productionDatabase = newDatabase()
        val demoDatabase = newDatabase()
        val productionPreferences = newPreferences("production-runtime")
        val demoPreferences = newPreferences("demo-runtime")
        val productionReference = "PRODUCTION-ONLY-REF"
        val demoReference = "DEMO-ONLY-REF"

        seedStatementOnly(productionDatabase, productionReference, "a".repeat(64), "Production")
        seedStatementOnly(demoDatabase, demoReference, "b".repeat(64), "Demo")
        productionPreferences.setLowStockThreshold(2L)
        demoPreferences.setLowStockThreshold(9L)

        val productionFile = newBackupFile("production-isolated")
        val demoFile = newBackupFile("demo-isolated")
        exportPlaintextJsonFixture(
            PosBackupService(productionDatabase, context.contentResolver, productionPreferences),
            productionFile
        )
        exportPlaintextJsonFixture(
            PosBackupService(demoDatabase, context.contentResolver, demoPreferences),
            demoFile
        )

        val productionBackup = JSONObject(productionFile.readText())
        val demoBackup = JSONObject(demoFile.readText())
        val productionEntries = productionBackup.getJSONArray("qrisStatementEntries")
        val demoEntries = demoBackup.getJSONArray("qrisStatementEntries")

        assertEquals(1, productionEntries.length())
        assertEquals(productionReference, productionEntries.getJSONObject(0).getString("providerTransactionReference"))
        assertEquals(1, demoEntries.length())
        assertEquals(demoReference, demoEntries.getJSONObject(0).getString("providerTransactionReference"))
        assertFalse(productionFile.readText().contains(demoReference))
        assertFalse(demoFile.readText().contains(productionReference))
        assertEquals(2L, productionBackup.getJSONObject("settings").getLong("lowStockThreshold"))
        assertEquals(9L, demoBackup.getJSONObject("settings").getLong("lowStockThreshold"))
    }

    private fun newDatabase(): BerkahPosDatabase =
        Room.inMemoryDatabaseBuilder(context, BerkahPosDatabase::class.java)
            .allowMainThreadQueries()
            .build()
            .also { databases.add(it) }

    private fun newPreferences(label: String): UserPreferencesRepository {
        val name = "prompt30-$label-" + System.nanoTime()
        preferenceFiles += context.preferencesDataStoreFile(name)
        return UserPreferencesRepository(context, name)
    }

    private fun newBackupFile(label: String): File =
        File(context.cacheDir, "prompt30-$label-" + System.nanoTime() + ".json")
            .also { backupFiles.add(it) }

    private suspend fun seedFullQrisSnapshot(database: BerkahPosDatabase, label: String) {
        val prefix = label.uppercase()
        val storeName = "Toko $prefix"
        val ownerName = "Pemilik $prefix"
        val productName = "Produk $prefix"
        val merchantId = "MID-$prefix"
        val providerReference = "$prefix-REF-PAID"
        val dao = database.posDao()

        dao.upsertStoreProfile(
            StoreProfileEntity(
                id = 1,
                storeName = storeName,
                ownerName = ownerName,
                updatedAtEpochMillis = 100L
            )
        )
        dao.insertCategoriesForBackup(
            listOf(CategoryEntity(id = 10L, name = "Kategori $prefix", createdAtEpochMillis = 100L))
        )
        dao.insertProductsForBackup(
            listOf(
                ProductEntity(
                    id = 20L,
                    name = productName,
                    sku = "$prefix-SKU",
                    priceRupiah = 1_000L,
                    stockQuantity = 25L,
                    categoryId = 10L,
                    updatedAtEpochMillis = 100L,
                    inventoryValueRupiah = 25_000L
                )
            )
        )

        val paidSale = SalesTransactionEntity(
            id = 101L,
            transactionNumber = "$prefix-PAID-001",
            createdAtEpochMillis = 1_000L,
            subtotalRupiah = 1_000L,
            discountRupiah = 0L,
            taxRupiah = 0L,
            totalRupiah = 1_000L,
            paidRupiah = 1_000L,
            changeRupiah = 0L,
            storeNameSnapshot = storeName,
            storeOwnerSnapshot = ownerName,
            paymentMethod = "QRIS_STATIC",
            paymentReference = providerReference,
            paymentConfirmedAtEpochMillis = 3_000L,
            paymentStatus = "PAID"
        )
        val pendingSale = SalesTransactionEntity(
            id = 102L,
            transactionNumber = "$prefix-PENDING-001",
            createdAtEpochMillis = 1_100L,
            subtotalRupiah = 2_000L,
            discountRupiah = 0L,
            taxRupiah = 0L,
            totalRupiah = 2_000L,
            paidRupiah = 0L,
            changeRupiah = 0L,
            storeNameSnapshot = storeName,
            storeOwnerSnapshot = ownerName,
            paymentMethod = "QRIS_STATIC",
            paymentStatus = "PENDING_VERIFICATION"
        )
        val paidPersonalTransfer = SalesTransactionEntity(
            id = 103L,
            transactionNumber = "$prefix-PERSONAL-PAID-001",
            createdAtEpochMillis = 1_200L,
            subtotalRupiah = 3_000L,
            discountRupiah = 0L,
            taxRupiah = 0L,
            totalRupiah = 3_000L,
            paidRupiah = 3_000L,
            changeRupiah = 0L,
            storeNameSnapshot = storeName,
            storeOwnerSnapshot = ownerName,
            paymentMethod = "PERSONAL_QRIS_TRANSFER",
            paymentReference = null,
            paymentConfirmedAtEpochMillis = 3_500L,
            paymentStatus = "PAID"
        )
        val pendingPersonalTransfer = SalesTransactionEntity(
            id = 104L,
            transactionNumber = "$prefix-PERSONAL-PENDING-001",
            createdAtEpochMillis = 1_300L,
            subtotalRupiah = 4_000L,
            discountRupiah = 0L,
            taxRupiah = 0L,
            totalRupiah = 4_000L,
            paidRupiah = 0L,
            changeRupiah = 0L,
            storeNameSnapshot = storeName,
            storeOwnerSnapshot = ownerName,
            paymentMethod = "PERSONAL_QRIS_TRANSFER",
            paymentReference = null,
            paymentConfirmedAtEpochMillis = null,
            paymentStatus = "PENDING_VERIFICATION"
        )
        dao.insertTransactionsForBackup(
            listOf(paidSale, pendingSale, paidPersonalTransfer, pendingPersonalTransfer)
        )
        dao.insertTransactionItemsForBackup(
            listOf(
                TransactionItemEntity(
                    id = 301L,
                    transactionId = paidSale.id,
                    productId = 20L,
                    productNameSnapshot = productName,
                    skuSnapshot = "$prefix-SKU",
                    unitPriceRupiah = 1_000L,
                    quantity = 1L,
                    lineTotalRupiah = 1_000L
                ),
                TransactionItemEntity(
                    id = 302L,
                    transactionId = pendingSale.id,
                    productId = 20L,
                    productNameSnapshot = productName,
                    skuSnapshot = "$prefix-SKU",
                    unitPriceRupiah = 2_000L,
                    quantity = 1L,
                    lineTotalRupiah = 2_000L
                ),
                TransactionItemEntity(
                    id = 303L,
                    transactionId = paidPersonalTransfer.id,
                    productId = 20L,
                    productNameSnapshot = productName,
                    skuSnapshot = "$prefix-SKU",
                    unitPriceRupiah = 3_000L,
                    quantity = 1L,
                    lineTotalRupiah = 3_000L
                ),
                TransactionItemEntity(
                    id = 304L,
                    transactionId = pendingPersonalTransfer.id,
                    productId = 20L,
                    productNameSnapshot = productName,
                    skuSnapshot = "$prefix-SKU",
                    unitPriceRupiah = 4_000L,
                    quantity = 1L,
                    lineTotalRupiah = 4_000L
                )
            )
        )

        val batch = QrisStatementBatchEntity(
            id = 201L,
            provider = "BRI",
            sourceType = "CSV",
            fileName = "$prefix-statement.csv",
            contentHash = "a".repeat(64),
            importedAtEpochMillis = 1_500L,
            importedByLabel = "Kasir $prefix",
            totalEntries = 1,
            validEntries = 1,
            invalidEntries = 0
        )
        val entry = QrisStatementEntryEntity(
            id = 501L,
            batchId = batch.id,
            provider = batch.provider,
            providerTransactionReference = providerReference,
            merchantId = merchantId,
            merchantScopeKey = merchantId,
            amountRupiah = paidSale.totalRupiah,
            currencyCode = "IDR",
            providerTransactionDateEpochMillis = 2_000L,
            providerTransactionStatus = "SUCCESS",
            originalProviderStatusText = "SUKSES"
        )
        val reconciliation = QrisReconciliationEntity(
            id = 601L,
            posTransactionId = paidSale.id,
            statementEntryId = entry.id,
            verificationMethod = "CSV_STATEMENT_REVIEW",
            reconciledAtEpochMillis = 3_000L,
            reconciledByLabel = "Kasir $prefix"
        )
        dao.insertQrisStatementBatchesForRestore(listOf(batch))
        dao.insertQrisStatementEntriesForRestore(listOf(entry))
        dao.insertQrisReconciliationsForRestore(listOf(reconciliation))
    }

    private suspend fun seedLegacyCashSnapshot(database: BerkahPosDatabase) {
        val dao = database.posDao()
        val sale = SalesTransactionEntity(
            id = 1L,
            transactionNumber = "LEGACY-CASH-001",
            createdAtEpochMillis = 1_000L,
            subtotalRupiah = 1_000L,
            discountRupiah = 0L,
            taxRupiah = 0L,
            totalRupiah = 1_000L,
            paidRupiah = 1_000L,
            changeRupiah = 0L,
            paymentMethod = "CASH",
            paymentStatus = "PAID"
        )
        dao.insertTransactionsForBackup(listOf(sale))
        dao.insertTransactionItemsForBackup(
            listOf(
                TransactionItemEntity(
                    id = 1L,
                    transactionId = sale.id,
                    productId = null,
                    productNameSnapshot = "Produk historis",
                    unitPriceRupiah = 1_000L,
                    quantity = 1L,
                    lineTotalRupiah = 1_000L
                )
            )
        )
    }

    private suspend fun seedStatementOnly(
        database: BerkahPosDatabase,
        reference: String,
        contentHash: String,
        label: String
    ) {
        val batch = QrisStatementBatchEntity(
            id = 201L,
            provider = "BRI",
            sourceType = "CSV",
            fileName = "$label-statement.csv",
            contentHash = contentHash,
            importedAtEpochMillis = 100L,
            importedByLabel = label,
            totalEntries = 1,
            validEntries = 1,
            invalidEntries = 0
        )
        database.posDao().insertQrisStatementBatchesForRestore(listOf(batch))
        database.posDao().insertQrisStatementEntriesForRestore(
            listOf(
                QrisStatementEntryEntity(
                    id = 301L,
                    batchId = batch.id,
                    provider = batch.provider,
                    providerTransactionReference = reference,
                    amountRupiah = 1_000L,
                    currencyCode = "IDR",
                    providerTransactionDateEpochMillis = 200L,
                    providerTransactionStatus = "SUCCESS"
                )
            )
        )
    }

    private fun removeQrisArrays(payload: JSONObject) {
        payload.remove("qrisStatementBatches")
        payload.remove("qrisStatementEntries")
        payload.remove("qrisReconciliations")
    }
}
