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
class PosBackupAllCollectionsRoundTripTest {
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
    fun schemaTenRoundTripPreservesEveryPersistedCollectionAndUtf8Text() = runBlocking {
        val sourceDatabase = newDatabase()
        val targetDatabase = newDatabase()
        val sourcePreferences = newPreferences("source")
        val targetPreferences = newPreferences("target")
        seedEveryCollection(sourceDatabase)
        sourcePreferences.setLowStockThreshold(17L)
        targetPreferences.setLowStockThreshold(3L)

        val backupFile = newBackupFile()
        val backupUri = Uri.fromFile(backupFile)
        val backupPassword = "BerkahPOS-Test-Backup-2026"
        PosBackupService(sourceDatabase, context.contentResolver, sourcePreferences)
            .exportTo(backupUri, backupPassword.toCharArray())

        assertTrue("Export must create a non-empty file.", backupFile.isFile && backupFile.length() > 0L)
        val encryptedEnvelope = backupFile.readBytes()
        assertTrue("New backup exports must use the authenticated encrypted envelope.", PosBackupEncryption.isEncryptedBackup(encryptedEnvelope))
        val payloadBytes = PosBackupEncryption.decrypt(encryptedEnvelope, backupPassword.toCharArray())
        val payload = try {
            JSONObject(String(payloadBytes, Charsets.UTF_8))
        } finally {
            encryptedEnvelope.fill(0)
            payloadBytes.fill(0)
        }
        assertEquals(10L, payload.getLong("schemaVersion"))
        val exportedReconciliation = payload.getJSONArray("qrisReconciliations").getJSONObject(0)
        val exportedSale = (0 until payload.getJSONArray("transactions").length())
            .map { payload.getJSONArray("transactions").getJSONObject(it) }
            .single { it.getLong("id") == 102L }
        assertTrue(
            "Accepted reconciliation timestamps must not precede the POS sale.",
            exportedReconciliation.getLong("reconciledAtEpochMillis") >=
                exportedSale.getLong("createdAtEpochMillis")
        )
        assertEquals(4_000L, exportedReconciliation.getLong("reconciledAtEpochMillis"))
        val exportedReturn = payload.getJSONArray("salesReturns").getJSONObject(0)
        assertEquals(110L, exportedReturn.getLong("refundAmountRupiah"))
        assertTrue(!exportedReturn.has("refundCashRupiah"))
        val exportedAdjustment = payload.getJSONArray("inventoryAdjustments").getJSONObject(0)
        assertEquals(500L, exportedAdjustment.getLong("previousInventoryValueRupiah"))
        assertEquals(380L, exportedAdjustment.getLong("nextInventoryValueRupiah"))
        listOf(
            "storeProfile",
            "categories",
            "products",
            "transactions",
            "transactionItems",
            "purchases",
            "purchaseItems",
            "operatingExpenses",
            "inventoryAdjustments",
            "salesReturns",
            "salesReturnItems",
            "qrisStatementBatches",
            "qrisStatementEntries",
            "qrisReconciliations",
            "settings"
        ).forEach { key -> assertTrue("Missing backup collection: $key", payload.has(key)) }

        val summary = PosBackupService(targetDatabase, context.contentResolver, targetPreferences)
            .restoreFrom(backupUri, backupPassword.toCharArray())
        assertEquals(1, summary.categoryCount)
        assertEquals(1, summary.productCount)
        assertEquals(3, summary.transactionCount)
        assertEquals(3, summary.transactionItemCount)

        val sourceDao = sourceDatabase.posDao()
        val restoredDao = targetDatabase.posDao()
        assertEquals(sourceDao.getStoreProfileForBackup(), restoredDao.getStoreProfileForBackup())
        assertEquals(sourceDao.getAllCategoriesForBackup(), restoredDao.getAllCategoriesForBackup())
        assertEquals(sourceDao.getAllProductsForBackup(), restoredDao.getAllProductsForBackup())
        assertEquals(sourceDao.getAllTransactionsForBackup(), restoredDao.getAllTransactionsForBackup())
        assertEquals(sourceDao.getAllTransactionItemsForBackup(), restoredDao.getAllTransactionItemsForBackup())
        assertEquals(sourceDao.getAllPurchasesForBackup(), restoredDao.getAllPurchasesForBackup())
        assertEquals(sourceDao.getAllPurchaseItemsForBackup(), restoredDao.getAllPurchaseItemsForBackup())
        assertEquals(sourceDao.getAllOperatingExpensesForBackup(), restoredDao.getAllOperatingExpensesForBackup())
        assertEquals(sourceDao.getAllInventoryAdjustmentsForBackup(), restoredDao.getAllInventoryAdjustmentsForBackup())
        assertEquals(sourceDao.getAllSalesReturnsForBackup(), restoredDao.getAllSalesReturnsForBackup())
        assertEquals(110L, restoredDao.getAllSalesReturnsForBackup().single().refundAmountRupiah)
        assertEquals(sourceDao.getAllSalesReturnItemsForBackup(), restoredDao.getAllSalesReturnItemsForBackup())
        assertEquals(sourceDao.getAllQrisStatementBatchesForBackup(), restoredDao.getAllQrisStatementBatchesForBackup())
        assertEquals(sourceDao.getAllQrisStatementEntriesForBackup(), restoredDao.getAllQrisStatementEntriesForBackup())
        assertEquals(sourceDao.getAllQrisReconciliationsForBackup(), restoredDao.getAllQrisReconciliationsForBackup())
        assertEquals(
            4_000L,
            restoredDao.getAllQrisReconciliationsForBackup().single().reconciledAtEpochMillis
        )

        assertEquals("Toko Berkah – Cabang Pagi", restoredDao.getStoreProfileForBackup()?.storeName)
        assertEquals("Listrik – toko pagi", restoredDao.getAllOperatingExpensesForBackup().single().description)
        assertEquals("PENDING_VERIFICATION", restoredDao.getAllTransactionsForBackup().single { it.id == 103L }.paymentStatus)
        assertEquals("PAID", restoredDao.getAllTransactionsForBackup().single { it.id == 102L }.paymentStatus)
        assertEquals(17L, targetPreferences.lowStockThreshold.first())
    }

    private suspend fun seedEveryCollection(database: BerkahPosDatabase) {
        val dao = database.posDao()
        val storeName = "Toko Berkah – Cabang Pagi"
        dao.upsertStoreProfile(
            StoreProfileEntity(
                id = 1,
                storeName = storeName,
                ownerName = "Pemilik Uji",
                address = "Jalan Melati",
                phoneNumber = "081200000000",
                receiptFooter = "Terima kasih",
                updatedAtEpochMillis = 900L
            )
        )
        dao.insertCategoriesForBackup(
            listOf(CategoryEntity(id = 10L, name = "Minuman", createdAtEpochMillis = 900L))
        )
        dao.insertProductsForBackup(
            listOf(
                ProductEntity(
                    id = 20L,
                    name = "Kopi",
                    sku = "KOPI-UJI-01",
                    priceRupiah = 2_000L,
                    stockQuantity = 20L,
                    categoryId = 10L,
                    updatedAtEpochMillis = 900L,
                    inventoryValueRupiah = 550L
                )
            )
        )

        val sales = listOf(
            SalesTransactionEntity(
                id = 101L,
                transactionNumber = "BTP-20261213-0001",
                createdAtEpochMillis = 1_000L,
                subtotalRupiah = 1_000L,
                discountRupiah = 0L,
                taxRupiah = 100L,
                totalRupiah = 1_100L,
                paidRupiah = 1_200L,
                changeRupiah = 100L,
                storeNameSnapshot = storeName,
                storeOwnerSnapshot = "Pemilik Uji",
                paymentMethod = "CASH",
                paymentStatus = "PAID"
            ),
            SalesTransactionEntity(
                id = 102L,
                transactionNumber = "BTP-20261213-0002",
                createdAtEpochMillis = 2_000L,
                subtotalRupiah = 2_000L,
                discountRupiah = 0L,
                taxRupiah = 0L,
                totalRupiah = 2_000L,
                paidRupiah = 2_000L,
                changeRupiah = 0L,
                storeNameSnapshot = storeName,
                paymentMethod = "QRIS_STATIC",
                paymentReference = "MANUAL-STATEMENT-REF-001",
                paymentConfirmedAtEpochMillis = 4_000L,
                paymentStatus = "PAID"
            ),
            SalesTransactionEntity(
                id = 103L,
                transactionNumber = "BTP-20261213-0003",
                createdAtEpochMillis = 2_500L,
                subtotalRupiah = 500L,
                discountRupiah = 0L,
                taxRupiah = 0L,
                totalRupiah = 500L,
                paidRupiah = 0L,
                changeRupiah = 0L,
                storeNameSnapshot = storeName,
                paymentMethod = "QRIS_STATIC",
                paymentStatus = "PENDING_VERIFICATION"
            )
        )
        dao.insertTransactionsForBackup(sales)
        dao.insertTransactionItemsForBackup(
            listOf(
                TransactionItemEntity(
                    id = 1001L,
                    transactionId = 101L,
                    productId = 20L,
                    productNameSnapshot = "Kopi",
                    skuSnapshot = "KOPI-UJI-01",
                    unitPriceRupiah = 1_000L,
                    quantity = 1L,
                    lineTotalRupiah = 1_000L
                ),
                TransactionItemEntity(
                    id = 1002L,
                    transactionId = 102L,
                    productId = 20L,
                    productNameSnapshot = "Kopi",
                    skuSnapshot = "KOPI-UJI-01",
                    unitPriceRupiah = 2_000L,
                    quantity = 1L,
                    lineTotalRupiah = 2_000L
                ),
                TransactionItemEntity(
                    id = 1003L,
                    transactionId = 103L,
                    productId = 20L,
                    productNameSnapshot = "Kopi",
                    skuSnapshot = "KOPI-UJI-01",
                    unitPriceRupiah = 500L,
                    quantity = 1L,
                    lineTotalRupiah = 500L
                )
            )
        )

        dao.insertPurchase(
            InventoryPurchaseEntity(
                id = 301L,
                purchaseNumber = "BELI-UJI-001",
                supplierName = "Pemasok Uji",
                purchasedAtEpochMillis = 1_500L,
                subtotalRupiah = 500L,
                additionalCostRupiah = 50L,
                totalCostRupiah = 550L,
                note = "Pembelian awal"
            )
        )
        dao.insertPurchaseItems(
            listOf(
                InventoryPurchaseItemEntity(
                    id = 401L,
                    purchaseId = 301L,
                    productId = 20L,
                    productNameSnapshot = "Kopi",
                    skuSnapshot = "KOPI-UJI-01",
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
                id = 501L,
                category = "UTILITAS",
                description = "Listrik – toko pagi",
                amountRupiah = 75_000L,
                incurredAtEpochMillis = 1_600L,
                isVoided = true,
                createdAtEpochMillis = 1_550L,
                updatedAtEpochMillis = 1_700L
            )
        )
        dao.insertInventoryAdjustment(
            InventoryAdjustmentEntity(
                id = 601L,
                productId = 20L,
                productNameSnapshot = "Kopi",
                adjustmentType = "LOSS",
                quantity = 1L,
                inventoryValueChangeRupiah = 120L,
                financialLossRupiah = 120L,
                note = "Barang rusak",
                createdAtEpochMillis = 1_800L,
                previousInventoryValueRupiah = 500L,
                nextInventoryValueRupiah = 380L
            )
        )
        dao.insertSalesReturn(
            SalesReturnEntity(
                id = 701L,
                returnNumber = "RETUR-UJI-001",
                sourceTransactionId = 101L,
                createdAtEpochMillis = 2_100L,
                salesReversalRupiah = 100L,
                taxReversalRupiah = 10L,
                refundAmountRupiah = 110L,
                costReversalRupiah = 0L,
                note = "Retur contoh"
            )
        )
        dao.insertSalesReturnItems(
            listOf(
                SalesReturnItemEntity(
                    id = 801L,
                    returnId = 701L,
                    sourceTransactionItemId = 1001L,
                    productId = 20L,
                    productNameSnapshot = "Kopi",
                    quantity = 1L,
                    salesReversalRupiah = 100L,
                    taxReversalRupiah = 10L,
                    lineCostReversalRupiah = null,
                    restocked = false
                )
            )
        )

        val batch = QrisStatementBatchEntity(
            id = 901L,
            provider = "MERCHANT_STATEMENT",
            sourceType = "MANUAL",
            importedAtEpochMillis = 3_500L,
            importedByLabel = "Kasir Uji",
            totalEntries = 1,
            validEntries = 1,
            invalidEntries = 0
        )
        val entry = QrisStatementEntryEntity(
            id = 902L,
            batchId = batch.id,
            provider = batch.provider,
            providerTransactionReference = "MANUAL-STATEMENT-REF-001",
            amountRupiah = 2_000L,
            currencyCode = "IDR",
            providerTransactionDateEpochMillis = 3_600L,
            providerTransactionStatus = "SUCCESS",
            originalProviderStatusText = "Berhasil"
        )
        dao.insertQrisStatementBatchesForRestore(listOf(batch))
        dao.insertQrisStatementEntriesForRestore(listOf(entry))
        dao.insertQrisReconciliationsForRestore(
            listOf(
                QrisReconciliationEntity(
                    id = 903L,
                    posTransactionId = 102L,
                    statementEntryId = 902L,
                    verificationMethod = QrisVerificationMethods.MANUAL_STATEMENT_ENTRY,
                    reconciledAtEpochMillis = 4_000L,
                    reconciledByLabel = "Kasir Uji"
                )
            )
        )
    }

    private fun newDatabase(): BerkahPosDatabase =
        Room.inMemoryDatabaseBuilder(context, BerkahPosDatabase::class.java)
            .allowMainThreadQueries()
            .build()
            .also { databases += it }

    private fun newPreferences(label: String): UserPreferencesRepository {
        val name = "prompt10-roundtrip-$label-${UUID.randomUUID()}"
        preferenceFiles += context.preferencesDataStoreFile(name)
        return UserPreferencesRepository(context, name)
    }

    private fun newBackupFile(): File =
        File(context.cacheDir, "prompt10-roundtrip-${UUID.randomUUID()}.json")
            .also { backupFiles += it }
}
