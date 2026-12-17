package id.berkahtigaputeri.basicpos.data.licensing

import androidx.datastore.preferences.preferencesDataStoreFile
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import id.berkahtigaputeri.basicpos.domain.licensing.LicenseClockStatus
import kotlinx.coroutines.runBlocking
import java.util.UUID
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class AndroidKeystoreEncryptedClockStoreTest {
    @Test
    fun persistsOnlyAuthenticatedCiphertextAndDetectsRollback() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val dataStoreName = "license-clock-test-${UUID.randomUUID()}"
        val persistence = LicenseDataStore(context, dataStoreName)
        try {
            val clockStore = AndroidKeystoreEncryptedClockStore(persistence)
            assertEquals(
                LicenseClockStatus.INITIALIZED,
                clockStore.checkAndAdvance("2026-12-20").status
            )

            val ciphertext = persistence.readEncryptedClockState()
            assertNotNull(ciphertext)
            assertFalse(ciphertext!!.contains("2026-12-20"))

            assertEquals(
                LicenseClockStatus.CLOCK_ROLLBACK,
                clockStore.checkAndAdvance("2026-12-19").status
            )
            assertEquals(
                LicenseClockStatus.ADVANCED,
                clockStore.checkAndAdvance("2026-12-21").status
            )
        } finally {
            context.preferencesDataStoreFile(dataStoreName).delete()
        }
    }
}
