package id.berkahtigaputeri.basicpos.data.backup

import android.content.Context
import android.net.Uri
import androidx.datastore.preferences.preferencesDataStoreFile
import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import id.berkahtigaputeri.basicpos.data.local.BerkahPosDatabase
import id.berkahtigaputeri.basicpos.data.local.entity.CategoryEntity
import id.berkahtigaputeri.basicpos.data.local.entity.ProductEntity
import id.berkahtigaputeri.basicpos.data.local.entity.StoreProfileEntity
import id.berkahtigaputeri.basicpos.data.preferences.UserPreferencesRepository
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
        PosBackupService(sourceDatabase, context.contentResolver, sourcePreferences)
            .exportTo(backupUri)
        val validPayload = JSONObject(backupFile.readText(Charsets.UTF_8))

        val activeDao = activeDatabase.posDao()
        val beforeProfile = activeDao.getStoreProfileForBackup()
        val beforeCategories = activeDao.getAllCategoriesForBackup()
        val beforeProducts = activeDao.getAllProductsForBackup()
        val beforeThreshold = activePreferences.lowStockThreshold.first()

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

        assertEquals(beforeProfile, activeDao.getStoreProfileForBackup())
        assertEquals(beforeCategories, activeDao.getAllCategoriesForBackup())
        assertEquals(beforeProducts, activeDao.getAllProductsForBackup())
        assertEquals(beforeThreshold, activePreferences.lowStockThreshold.first())
    }

    @Test
    fun unavailableSafReadAndWriteTargetsFailWithoutChangingLocalData() = runBlocking {
        val database = newDatabase()
        val preferences = newPreferences("saf-failure")
        seedDatabase(database, "Toko SAF")
        preferences.setLowStockThreshold(13L)

        val dao = database.posDao()
        val beforeProfile = dao.getStoreProfileForBackup()
        val beforeCategories = dao.getAllCategoriesForBackup()
        val beforeProducts = dao.getAllProductsForBackup()
        val beforeThreshold = preferences.lowStockThreshold.first()
        val unavailableUri = Uri.parse("content://prompt10-missing-provider/backup.json")
        val service = PosBackupService(database, context.contentResolver, preferences)

        val readFailure = runCatching { service.restoreFrom(unavailableUri) }
        assertTrue("An unavailable SAF source must fail.", readFailure.isFailure)

        val writeFailure = runCatching { service.exportTo(unavailableUri) }
        assertTrue("An unavailable SAF destination must fail.", writeFailure.isFailure)

        assertEquals(beforeProfile, dao.getStoreProfileForBackup())
        assertEquals(beforeCategories, dao.getAllCategoriesForBackup())
        assertEquals(beforeProducts, dao.getAllProductsForBackup())
        assertEquals(beforeThreshold, preferences.lowStockThreshold.first())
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
                    updatedAtEpochMillis = 100L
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
        val name = "prompt10-preflight-$label-${UUID.randomUUID()}"
        preferenceFiles += context.preferencesDataStoreFile(name)
        return UserPreferencesRepository(context, name)
    }

    private fun newFile(label: String): File =
        File(context.cacheDir, "prompt10-$label-${UUID.randomUUID()}.json")
            .also { files += it }
}
