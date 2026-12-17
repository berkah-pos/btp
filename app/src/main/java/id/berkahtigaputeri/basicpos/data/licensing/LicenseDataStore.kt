package id.berkahtigaputeri.basicpos.data.licensing

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStoreFile
import kotlinx.coroutines.flow.first

interface LicensePersistence {
    suspend fun readLicenseContent(): String?
    suspend fun writeLicenseContent(content: String)
    suspend fun readEncryptedClockState(): String?
    suspend fun writeEncryptedClockState(ciphertext: String)
}

class LicenseDataStore(
    context: Context,
    dataStoreName: String = DEFAULT_DATASTORE_NAME
) : LicensePersistence {
    private val appContext = context.applicationContext
    private val dataStore: DataStore<Preferences> = PreferenceDataStoreFactory.create(
        produceFile = { appContext.preferencesDataStoreFile(dataStoreName) }
    )

    override suspend fun readLicenseContent(): String? =
        dataStore.data.first()[LICENSE_CONTENT_KEY]

    override suspend fun writeLicenseContent(content: String) {
        dataStore.edit { preferences -> preferences[LICENSE_CONTENT_KEY] = content }
    }

    override suspend fun readEncryptedClockState(): String? =
        dataStore.data.first()[CLOCK_CIPHERTEXT_KEY]

    override suspend fun writeEncryptedClockState(ciphertext: String) {
        dataStore.edit { preferences -> preferences[CLOCK_CIPHERTEXT_KEY] = ciphertext }
    }

    companion object {
        const val DEFAULT_DATASTORE_NAME = "berkah_pos_license_state"
        private val LICENSE_CONTENT_KEY = stringPreferencesKey("signed_license_content")
        private val CLOCK_CIPHERTEXT_KEY = stringPreferencesKey("encrypted_last_run_date")
    }
}
