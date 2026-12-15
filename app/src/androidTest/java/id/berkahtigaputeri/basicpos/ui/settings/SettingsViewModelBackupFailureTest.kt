package id.berkahtigaputeri.basicpos.ui.settings

import android.net.Uri
import androidx.datastore.preferences.preferencesDataStoreFile
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import id.berkahtigaputeri.basicpos.data.backup.PosBackupService
import id.berkahtigaputeri.basicpos.data.local.BerkahPosDatabase
import id.berkahtigaputeri.basicpos.data.local.entity.StoreProfileEntity
import id.berkahtigaputeri.basicpos.data.preferences.UserPreferencesRepository
import id.berkahtigaputeri.basicpos.data.repository.PosRepositoryImpl
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.UUID

@RunWith(AndroidJUnit4::class)
class SettingsViewModelBackupFailureTest {
    @Test
    fun unavailableSafReadAndWriteTargetsNeverShowSuccess() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val database = Room.inMemoryDatabaseBuilder(context, BerkahPosDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        val preferencesName = "prompt10-vm-${UUID.randomUUID()}"
        val preferences = UserPreferencesRepository(context, preferencesName)
        val viewModelStore = ViewModelStore()
        val validBackupFile = File(context.cacheDir, "prompt10-vm-${UUID.randomUUID()}.json")

        try {
            database.posDao().upsertStoreProfile(
                StoreProfileEntity(
                    id = 1,
                    storeName = "Toko Uji",
                    ownerName = "Pemilik Uji",
                    updatedAtEpochMillis = 100L
                )
            )
            preferences.setLowStockThreshold(13L)
            val profileBefore = database.posDao().getStoreProfileForBackup()
            val thresholdBefore = preferences.lowStockThreshold.first()
            val repository = PosRepositoryImpl(database)
            val backupService = PosBackupService(database, context.contentResolver, preferences)
            val viewModel = ViewModelProvider(
                viewModelStore,
                SettingsViewModel.Factory(repository, backupService, preferences)
            )[SettingsViewModel::class.java]
            val validUri = Uri.fromFile(validBackupFile)
            val unavailableUri = Uri.parse("content://prompt10-no-provider/backup.json")

            // Establish a real prior success so the next failed operation must clear it.
            backupService.exportTo(validUri, "BerkahPOS-Test-Backup-2026".toCharArray())
            viewModel.exportBackup(validUri, "BerkahPOS-Test-Backup-2026".toCharArray())
            val priorExportSuccess = withTimeout(10_000L) {
                viewModel.message.first { it?.contains("berhasil", ignoreCase = true) == true }
            }
            assertFalse(priorExportSuccess.isNullOrBlank())
            withTimeout(10_000L) { viewModel.isBackupBusy.first { !it } }

            viewModel.exportBackup(unavailableUri, "BerkahPOS-Test-Backup-2026".toCharArray())
            val exportMessage = withTimeout(10_000L) {
                viewModel.message.first { it != null }
            }
            withTimeout(10_000L) { viewModel.isBackupBusy.first { !it } }
            assertFalse(exportMessage.orEmpty().contains("berhasil", ignoreCase = true))

            // Restore once successfully, then ensure an unavailable source cannot leave
            // that previous restore-success message visible.
            viewModel.restoreBackup(validUri, "BerkahPOS-Test-Backup-2026".toCharArray())
            val priorRestoreSuccess = withTimeout(10_000L) {
                viewModel.message.first { it?.startsWith("Pemulihan berhasil") == true }
            }
            assertFalse(priorRestoreSuccess.isNullOrBlank())
            withTimeout(10_000L) { viewModel.isBackupBusy.first { !it } }

            viewModel.restoreBackup(unavailableUri, "BerkahPOS-Test-Backup-2026".toCharArray())
            val restoreMessage = withTimeout(10_000L) {
                viewModel.message.first { it != null }
            }
            withTimeout(10_000L) { viewModel.isBackupBusy.first { !it } }
            assertFalse(restoreMessage.orEmpty().contains("berhasil", ignoreCase = true))

            assertEquals(profileBefore, database.posDao().getStoreProfileForBackup())
            assertEquals(thresholdBefore, preferences.lowStockThreshold.first())

            // Hold the shared gate, queue a new export, then cancel the ViewModel scope.
            // The earlier success must already be cleared and must not reappear.
            val lockAcquired = CompletableDeferred<Unit>()
            val releaseLock = CompletableDeferred<Unit>()
            val lockJob = launch {
                backupService.runExclusiveSettingsOperation {
                    lockAcquired.complete(Unit)
                    releaseLock.await()
                }
            }
            lockAcquired.await()
            viewModel.exportBackup(validUri, "BerkahPOS-Test-Backup-2026".toCharArray())
            withTimeout(10_000L) { viewModel.isBackupBusy.first { it } }
            viewModelStore.clear()
            withTimeout(10_000L) { viewModel.isBackupBusy.first { !it } }
            assertEquals(null, viewModel.message.value)
            releaseLock.complete(Unit)
            lockJob.join()
        } finally {
            viewModelStore.clear()
            database.close()
            validBackupFile.delete()
            context.preferencesDataStoreFile(preferencesName).delete()
        }
    }
}
