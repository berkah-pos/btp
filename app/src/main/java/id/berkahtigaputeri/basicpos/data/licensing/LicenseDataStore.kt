package id.berkahtigaputeri.basicpos.data.licensing

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStoreFile
import id.berkahtigaputeri.basicpos.domain.licensing.ArchivedLicense
import id.berkahtigaputeri.basicpos.domain.licensing.LicensePersistenceSnapshot
import id.berkahtigaputeri.basicpos.domain.licensing.LicenseState
import kotlinx.coroutines.flow.first
import org.json.JSONArray
import org.json.JSONObject
import java.nio.charset.StandardCharsets
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

interface LicensePersistence {
    suspend fun readLicenseContent(): String?
    suspend fun writeLicenseContent(content: String)
    suspend fun readEncryptedClockState(): String?
    suspend fun writeEncryptedClockState(ciphertext: String)

    suspend fun readLegacyEncryptedClockState(): String? = null
    suspend fun clearLegacyEncryptedClockState() = Unit
    suspend fun readGraceDays(): Int? = null
    suspend fun writeGraceDays(value: Int) = Unit

    /** Default adapter keeps in-memory test stores source-compatible. Production overrides atomically. */
    suspend fun readSnapshot(): LicensePersistenceSnapshot =
        LicensePersistenceSnapshot(currentLicenseContent = readLicenseContent())

    suspend fun writeSnapshot(snapshot: LicensePersistenceSnapshot) {
        writeLicenseContent(snapshot.currentLicenseContent.orEmpty())
    }
}

/**
 * Preferences DataStore keeps one AES-GCM encrypted record with current .btplic plus archives.
 * Clock snapshots are independently AES-GCM encrypted and atomically stored as a single value.
 */
class LicenseDataStore(
    context: Context,
    dataStoreName: String = DEFAULT_DATASTORE_NAME
) : LicensePersistence {
    private val appContext = context.applicationContext
    private val dataStore: DataStore<Preferences> = PreferenceDataStoreFactory.create(
        produceFile = { appContext.preferencesDataStoreFile(dataStoreName) }
    )

    override suspend fun readLicenseContent(): String? = readSnapshot().currentLicenseContent

    override suspend fun writeLicenseContent(content: String) {
        val existing = readSnapshot()
        writeSnapshot(existing.copy(currentLicenseContent = content.takeIf(String::isNotEmpty)))
    }

    override suspend fun readSnapshot(): LicensePersistenceSnapshot {
        val preferences = dataStore.data.first()
        val encrypted = preferences[LICENSE_STATE_CIPHERTEXT_KEY]
        if (!encrypted.isNullOrBlank()) {
            return decodeSnapshot(decrypt(encrypted, getOrCreateKey(createIfMissing = false)))
        }

        // Migrate the previous plaintext single-license preference to encrypted storage.
        val legacy = preferences[LEGACY_LICENSE_CONTENT_KEY]
        val snapshot = LicensePersistenceSnapshot(currentLicenseContent = legacy)
        if (legacy != null) writeSnapshot(snapshot)
        return snapshot
    }

    override suspend fun writeSnapshot(snapshot: LicensePersistenceSnapshot) {
        val encrypted = encrypt(encodeSnapshot(snapshot), getOrCreateKey(createIfMissing = true))
        dataStore.edit { preferences ->
            preferences[LICENSE_STATE_CIPHERTEXT_KEY] = encrypted
            preferences.remove(LEGACY_LICENSE_CONTENT_KEY)
        }
    }

    override suspend fun readEncryptedClockState(): String? =
        dataStore.data.first()[CLOCK_CIPHERTEXT_KEY]

    override suspend fun writeEncryptedClockState(ciphertext: String) {
        dataStore.edit { preferences -> preferences[CLOCK_CIPHERTEXT_KEY] = ciphertext }
    }

    override suspend fun readLegacyEncryptedClockState(): String? =
        dataStore.data.first()[LEGACY_CLOCK_CIPHERTEXT_KEY]

    override suspend fun clearLegacyEncryptedClockState() {
        dataStore.edit { preferences -> preferences.remove(LEGACY_CLOCK_CIPHERTEXT_KEY) }
    }

    override suspend fun readGraceDays(): Int? =
        dataStore.data.first()[GRACE_DAYS_KEY]

    override suspend fun writeGraceDays(value: Int) {
        require(value >= 0) { "grace_days tidak boleh negatif." }
        dataStore.edit { preferences -> preferences[GRACE_DAYS_KEY] = value }
    }

    private fun encodeSnapshot(snapshot: LicensePersistenceSnapshot): String {
        val json = JSONObject()
        json.put("current", snapshot.currentLicenseContent ?: JSONObject.NULL)
        val archives = JSONArray()
        snapshot.archivedLicenses.forEach { item ->
            archives.put(
                JSONObject()
                    .put("content", item.content)
                    .put("status", item.status.name)
                    .put("archived_at_utc", item.archivedAtUtc)
            )
        }
        json.put("archives", archives)
        return json.toString()
    }

    private fun decodeSnapshot(value: String): LicensePersistenceSnapshot {
        val json = JSONObject(value)
        val current = if (json.isNull("current")) null else json.getString("current")
        val archives = mutableListOf<ArchivedLicense>()
        val array = json.optJSONArray("archives") ?: JSONArray()
        for (index in 0 until array.length()) {
            val item = array.getJSONObject(index)
            val status = runCatching {
                LicenseState.valueOf(item.getString("status"))
            }.getOrDefault(LicenseState.INVALID)
            archives += ArchivedLicense(
                content = item.getString("content"),
                status = status,
                archivedAtUtc = item.getString("archived_at_utc")
            )
        }
        return LicensePersistenceSnapshot(current, archives)
    }

    private fun getOrCreateKey(createIfMissing: Boolean): SecretKey? {
        val keyStore = KeyStore.getInstance(ANDROID_KEY_STORE).apply { load(null) }
        val existing = keyStore.getKey(LICENSE_KEY_ALIAS, null) as? SecretKey
        if (existing != null) return existing
        if (!createIfMissing) return null

        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEY_STORE)
        generator.init(
            KeyGenParameterSpec.Builder(
                LICENSE_KEY_ALIAS,
                KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
            )
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setRandomizedEncryptionRequired(true)
                .setKeySize(256)
                .build()
        )
        return generator.generateKey()
    }

    private fun encrypt(value: String, key: SecretKey?): String {
        require(key != null) { "Kunci Android Keystore untuk lisensi tidak tersedia." }
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key)
        cipher.updateAAD(LICENSE_AAD)
        val encrypted = cipher.doFinal(value.toByteArray(StandardCharsets.UTF_8))
        return Base64.encodeToString(cipher.iv + encrypted, Base64.NO_WRAP)
    }

    private fun decrypt(encoded: String, key: SecretKey?): String {
        require(key != null) { "Kunci Android Keystore untuk lisensi tidak tersedia." }
        val envelope = Base64.decode(encoded, Base64.NO_WRAP)
        require(envelope.size >= IV_BYTES + TAG_BYTES) { "Data lisensi terenkripsi terpotong." }
        val iv = envelope.copyOfRange(0, IV_BYTES)
        val ciphertext = envelope.copyOfRange(IV_BYTES, envelope.size)
        try {
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(TAG_BITS, iv))
            cipher.updateAAD(LICENSE_AAD)
            val plaintext = cipher.doFinal(ciphertext)
            return try {
                String(plaintext, StandardCharsets.UTF_8)
            } finally {
                plaintext.fill(0)
            }
        } finally {
            iv.fill(0)
            ciphertext.fill(0)
            envelope.fill(0)
        }
    }

    companion object {
        const val DEFAULT_DATASTORE_NAME = "berkah_pos_license_state"
        private const val ANDROID_KEY_STORE = "AndroidKeyStore"
        private const val LICENSE_KEY_ALIAS = "berkah_pos_license_records_v1"
        private const val IV_BYTES = 12
        private const val TAG_BITS = 128
        private const val TAG_BYTES = TAG_BITS / 8
        private val LICENSE_AAD =
            "BERKAH-POS-LICENSE-RECORDS-V1".toByteArray(StandardCharsets.UTF_8)

        private val LICENSE_STATE_CIPHERTEXT_KEY =
            stringPreferencesKey("encrypted_license_state_v1")
        private val LEGACY_LICENSE_CONTENT_KEY =
            stringPreferencesKey("signed_license_content")
        private val CLOCK_CIPHERTEXT_KEY =
            stringPreferencesKey("encrypted_clock_state_v2")
        private val LEGACY_CLOCK_CIPHERTEXT_KEY =
            stringPreferencesKey("encrypted_last_run_date")
        private val GRACE_DAYS_KEY = intPreferencesKey("license_grace_days")
    }
}
