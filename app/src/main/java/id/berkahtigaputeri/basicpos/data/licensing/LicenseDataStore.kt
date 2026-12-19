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

    /** Public configuration is cacheable without exposing POS records or license secrets. */
    suspend fun readCachedPublicConfig(): String? = null
    suspend fun writeCachedPublicConfig(value: String) = Unit
}

class LicenseDataStore(
    context: Context,
    dataStoreName: String = DEFAULT_DATASTORE_NAME
) : LicensePersistence {
    private val appContext = context.applicationContext
    private val licenseCipher = LicenseContentCipher()
    private val dataStore: DataStore<Preferences> = PreferenceDataStoreFactory.create(
        produceFile = { appContext.preferencesDataStoreFile(dataStoreName) }
    )

    override suspend fun readLicenseContent(): String? {
        val stored = dataStore.data.first()[LICENSE_CONTENT_KEY] ?: return null
        if (licenseCipher.isEncrypted(stored)) {
            return licenseCipher.decrypt(stored)
        }

        // One-time migration from the earlier app-private plaintext preference value.
        val encrypted = licenseCipher.encrypt(stored)
        dataStore.edit { preferences ->
            if (preferences[LICENSE_CONTENT_KEY] == stored) {
                preferences[LICENSE_CONTENT_KEY] = encrypted
            }
        }
        return stored
    }

    override suspend fun writeLicenseContent(content: String) {
        require(content.isNotBlank()) { "Konten lisensi tidak boleh kosong." }
        val encrypted = licenseCipher.encrypt(content)
        dataStore.edit { preferences ->
            preferences[LICENSE_CONTENT_KEY] = encrypted
        }
    }

    override suspend fun readEncryptedClockState(): String? =
        dataStore.data.first()[CLOCK_CIPHERTEXT_KEY]

    override suspend fun writeEncryptedClockState(ciphertext: String) {
        dataStore.edit { preferences -> preferences[CLOCK_CIPHERTEXT_KEY] = ciphertext }
    }

    override suspend fun readCachedPublicConfig(): String? =
        dataStore.data.first()[PUBLIC_CONFIG_CACHE_KEY]

    override suspend fun writeCachedPublicConfig(value: String) {
        dataStore.edit { preferences -> preferences[PUBLIC_CONFIG_CACHE_KEY] = value }
    }

    companion object {
        const val DEFAULT_DATASTORE_NAME = "berkah_pos_license_state"
        private val LICENSE_CONTENT_KEY = stringPreferencesKey("signed_license_content")
        private val CLOCK_CIPHERTEXT_KEY = stringPreferencesKey("encrypted_clock_state")
        private val PUBLIC_CONFIG_CACHE_KEY = stringPreferencesKey("public_config_cache")
    }
}
