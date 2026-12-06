package id.berkahtigaputeri.basicpos.data.multiterminal

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStoreFile
import kotlinx.coroutines.flow.first

/**
 * Persists non-secret installation identity metadata only. The Android Keystore private key
 * is deliberately absent from this DataStore and cannot be exported through this abstraction.
 */
data class DeviceIdentityMetadata(
    val deviceId: String,
    val installationId: String,
    val keyAlias: String,
    val publicKeySpkiBase64Url: String,
    val fingerprintSha256Hex: String,
    val securityLevel: String,
    val hardwareBacked: Boolean,
    val strongBoxBacked: Boolean,
    val createdAtEpochMillis: Long
) {
    init {
        require(deviceId.matches(Regex("[0-9a-f]{32}")))
        require(installationId.matches(Regex("[0-9a-f]{32}")))
        require(keyAlias.matches(Regex("berkahpos-[A-Za-z0-9_-]{8,96}")))
        require(publicKeySpkiBase64Url.matches(Regex("[A-Za-z0-9_-]+")))
        require(fingerprintSha256Hex.matches(Regex("[0-9a-f]{64}")))
        require(securityLevel in setOf(
            "STRONGBOX", "TRUSTED_ENVIRONMENT", "HARDWARE_BACKED", "SOFTWARE", "UNKNOWN"
        ))
        require(createdAtEpochMillis > 0L)
    }

    fun matches(publicKey: DevicePublicKey): Boolean =
        keyAlias == publicKey.keyAlias &&
            publicKeySpkiBase64Url == publicKey.publicKeySpkiBase64Url &&
            fingerprintSha256Hex == publicKey.fingerprintSha256Hex

    companion object {
        fun from(
            deviceId: String,
            installationId: String,
            publicKey: DevicePublicKey,
            createdAtEpochMillis: Long = System.currentTimeMillis()
        ): DeviceIdentityMetadata = DeviceIdentityMetadata(
            deviceId = deviceId,
            installationId = installationId,
            keyAlias = publicKey.keyAlias,
            publicKeySpkiBase64Url = publicKey.publicKeySpkiBase64Url,
            fingerprintSha256Hex = publicKey.fingerprintSha256Hex,
            securityLevel = publicKey.securityLevel,
            hardwareBacked = publicKey.hardwareBacked,
            strongBoxBacked = publicKey.strongBoxBacked,
            createdAtEpochMillis = createdAtEpochMillis
        )
    }
}

class DeviceIdentityMetadataStore(
    context: Context,
    dataStoreName: String = DEFAULT_DATASTORE_NAME
) {
    private val appContext = context.applicationContext
    private val dataStore: DataStore<Preferences> = PreferenceDataStoreFactory.create(
        produceFile = { appContext.preferencesDataStoreFile(dataStoreName) }
    )

    suspend fun read(): DeviceIdentityMetadata? {
        val preferences = dataStore.data.first()
        val deviceId = preferences[DEVICE_ID]
        val installationId = preferences[INSTALLATION_ID]
        val keyAlias = preferences[KEY_ALIAS]
        val publicKey = preferences[PUBLIC_KEY]
        val fingerprint = preferences[FINGERPRINT]
        val securityLevel = preferences[SECURITY_LEVEL]
        val hardwareBacked = preferences[HARDWARE_BACKED]
        val strongBoxBacked = preferences[STRONGBOX_BACKED]
        val createdAt = preferences[CREATED_AT]
        val fields = listOf(
            deviceId, installationId, keyAlias, publicKey, fingerprint, securityLevel,
            hardwareBacked, strongBoxBacked, createdAt
        )
        if (fields.all { it == null }) return null
        if (fields.any { it == null }) {
            throw DeviceKeyException(
                DeviceKeyFailureReason.METADATA_CORRUPTED,
                "Metadata identitas instalasi tidak lengkap."
            )
        }

        return try {
            DeviceIdentityMetadata(
                deviceId = deviceId!!,
                installationId = installationId!!,
                keyAlias = keyAlias!!,
                publicKeySpkiBase64Url = publicKey!!,
                fingerprintSha256Hex = fingerprint!!,
                securityLevel = securityLevel!!,
                hardwareBacked = hardwareBacked!!,
                strongBoxBacked = strongBoxBacked!!,
                createdAtEpochMillis = createdAt!!
            )
        } catch (error: Exception) {
            throw DeviceKeyException(
                DeviceKeyFailureReason.METADATA_CORRUPTED,
                "Metadata identitas instalasi tidak valid.",
                error
            )
        }
    }

    suspend fun save(metadata: DeviceIdentityMetadata) {
        dataStore.edit { preferences ->
            preferences[DEVICE_ID] = metadata.deviceId
            preferences[INSTALLATION_ID] = metadata.installationId
            preferences[KEY_ALIAS] = metadata.keyAlias
            preferences[PUBLIC_KEY] = metadata.publicKeySpkiBase64Url
            preferences[FINGERPRINT] = metadata.fingerprintSha256Hex
            preferences[SECURITY_LEVEL] = metadata.securityLevel
            preferences[HARDWARE_BACKED] = metadata.hardwareBacked
            preferences[STRONGBOX_BACKED] = metadata.strongBoxBacked
            preferences[CREATED_AT] = metadata.createdAtEpochMillis
        }
    }

    /** Clears metadata and returns the alias so the caller can delete its Keystore entry. */
    suspend fun clearAndReturnAlias(): String? {
        var alias: String? = null
        dataStore.edit { preferences ->
            alias = preferences[KEY_ALIAS]
            preferences.remove(DEVICE_ID)
            preferences.remove(INSTALLATION_ID)
            preferences.remove(KEY_ALIAS)
            preferences.remove(PUBLIC_KEY)
            preferences.remove(FINGERPRINT)
            preferences.remove(SECURITY_LEVEL)
            preferences.remove(HARDWARE_BACKED)
            preferences.remove(STRONGBOX_BACKED)
            preferences.remove(CREATED_AT)
        }
        return alias
    }

    companion object {
        const val DEFAULT_DATASTORE_NAME = "berkah_pos_device_identity"

        private val DEVICE_ID = stringPreferencesKey("device_id")
        private val INSTALLATION_ID = stringPreferencesKey("installation_id")
        private val KEY_ALIAS = stringPreferencesKey("key_alias")
        private val PUBLIC_KEY = stringPreferencesKey("public_key_spki_base64url")
        private val FINGERPRINT = stringPreferencesKey("public_key_sha256")
        private val SECURITY_LEVEL = stringPreferencesKey("key_security_level")
        private val HARDWARE_BACKED = booleanPreferencesKey("key_hardware_backed")
        private val STRONGBOX_BACKED = booleanPreferencesKey("key_strongbox_backed")
        private val CREATED_AT = longPreferencesKey("key_created_at_epoch_millis")
    }
}
