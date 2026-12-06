package id.berkahtigaputeri.basicpos.data.multiterminal

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStoreFile
import kotlinx.coroutines.flow.first

/**
 * Crash-recovery record for a two-phase device key rotation.
 *
 * Only public key metadata, nonces, signed proof bytes, and the public issuer credential are
 * stored. Both private keys remain non-exportable Android Keystore entries until activation
 * is confirmed by the issuer and the local metadata switch is durable.
 */
data class PendingDeviceKeyRotation(
    val oldKeyAlias: String,
    val newIdentity: DeviceIdentityMetadata,
    val rotationId: String,
    val stage: String,
    val requestNonce: String? = null,
    val requestIssuedAtEpochMillis: Long? = null,
    val requestExpiresAtEpochMillis: Long? = null,
    val requestOldSignatureDerBase64Url: String? = null,
    val requestNewSignatureDerBase64Url: String? = null,
    val activationNonce: String? = null,
    val activationIssuedAtEpochMillis: Long? = null,
    val candidateCredentialJws: String? = null,
    val activationOldSignatureDerBase64Url: String? = null,
    val activationNewSignatureDerBase64Url: String? = null
) {
    init {
        require(oldKeyAlias.matches(Regex("berkahpos-[A-Za-z0-9_-]{8,96}")))
        require(rotationId.matches(Regex("[A-Za-z0-9_-]{8,128}")))
        require(stage in setOf("KEY_GENERATED", "REQUEST_PROVED", "OWNER_APPROVED", "ACTIVATION_PROVED"))
        require(newIdentity.keyAlias != oldKeyAlias)
    }

    fun hasRequestProof(): Boolean =
        !requestNonce.isNullOrBlank() &&
            requestIssuedAtEpochMillis != null &&
            requestExpiresAtEpochMillis != null &&
            !requestOldSignatureDerBase64Url.isNullOrBlank() &&
            !requestNewSignatureDerBase64Url.isNullOrBlank()

    fun hasActivationProof(): Boolean =
        !activationNonce.isNullOrBlank() &&
            activationIssuedAtEpochMillis != null &&
            !activationOldSignatureDerBase64Url.isNullOrBlank() &&
            !activationNewSignatureDerBase64Url.isNullOrBlank()
}

class DeviceKeyRotationJournal(
    context: Context,
    dataStoreName: String = DEFAULT_DATASTORE_NAME
) {
    private val appContext = context.applicationContext
    private val dataStore: DataStore<Preferences> = PreferenceDataStoreFactory.create(
        produceFile = { appContext.preferencesDataStoreFile(dataStoreName) }
    )

    suspend fun read(): PendingDeviceKeyRotation? {
        val values = dataStore.data.first()
        val oldAlias = values[OLD_ALIAS]
        val deviceId = values[DEVICE_ID]
        val installationId = values[INSTALLATION_ID]
        val newAlias = values[NEW_ALIAS]
        val spki = values[PUBLIC_KEY]
        val fingerprint = values[FINGERPRINT]
        val securityLevel = values[SECURITY_LEVEL]
        val hardwareBacked = values[HARDWARE_BACKED]
        val strongBoxBacked = values[STRONGBOX_BACKED]
        val createdAt = values[CREATED_AT]
        val rotationId = values[ROTATION_ID]
        val stage = values[STAGE]
        val core = listOf(
            oldAlias, deviceId, installationId, newAlias, spki, fingerprint,
            securityLevel, hardwareBacked, strongBoxBacked, createdAt, rotationId, stage
        )
        if (core.all { it == null }) return null
        check(core.all { it != null }) {
            "Journal rotasi kunci tidak lengkap. Pemulihan dihentikan agar identitas tidak berganti sebagian."
        }
        val identity = DeviceIdentityMetadata(
            deviceId = deviceId!!,
            installationId = installationId!!,
            keyAlias = newAlias!!,
            publicKeySpkiBase64Url = spki!!,
            fingerprintSha256Hex = fingerprint!!,
            securityLevel = securityLevel!!,
            hardwareBacked = hardwareBacked!!,
            strongBoxBacked = strongBoxBacked!!,
            createdAtEpochMillis = createdAt!!
        )
        return PendingDeviceKeyRotation(
            oldKeyAlias = oldAlias!!,
            newIdentity = identity,
            rotationId = rotationId!!,
            stage = stage!!,
            requestNonce = values[REQUEST_NONCE],
            requestIssuedAtEpochMillis = values[REQUEST_ISSUED_AT],
            requestExpiresAtEpochMillis = values[REQUEST_EXPIRES_AT],
            requestOldSignatureDerBase64Url = values[REQUEST_OLD_SIGNATURE],
            requestNewSignatureDerBase64Url = values[REQUEST_NEW_SIGNATURE],
            activationNonce = values[ACTIVATION_NONCE],
            activationIssuedAtEpochMillis = values[ACTIVATION_ISSUED_AT],
            candidateCredentialJws = values[CANDIDATE_CREDENTIAL],
            activationOldSignatureDerBase64Url = values[ACTIVATION_OLD_SIGNATURE],
            activationNewSignatureDerBase64Url = values[ACTIVATION_NEW_SIGNATURE]
        )
    }

    suspend fun save(rotation: PendingDeviceKeyRotation) {
        dataStore.edit { values ->
            values[OLD_ALIAS] = rotation.oldKeyAlias
            values[DEVICE_ID] = rotation.newIdentity.deviceId
            values[INSTALLATION_ID] = rotation.newIdentity.installationId
            values[NEW_ALIAS] = rotation.newIdentity.keyAlias
            values[PUBLIC_KEY] = rotation.newIdentity.publicKeySpkiBase64Url
            values[FINGERPRINT] = rotation.newIdentity.fingerprintSha256Hex
            values[SECURITY_LEVEL] = rotation.newIdentity.securityLevel
            values[HARDWARE_BACKED] = rotation.newIdentity.hardwareBacked
            values[STRONGBOX_BACKED] = rotation.newIdentity.strongBoxBacked
            values[CREATED_AT] = rotation.newIdentity.createdAtEpochMillis
            values[ROTATION_ID] = rotation.rotationId
            values[STAGE] = rotation.stage
            putOrRemove(values, REQUEST_NONCE, rotation.requestNonce)
            putOrRemove(values, REQUEST_OLD_SIGNATURE, rotation.requestOldSignatureDerBase64Url)
            putOrRemove(values, REQUEST_NEW_SIGNATURE, rotation.requestNewSignatureDerBase64Url)
            putOrRemove(values, ACTIVATION_NONCE, rotation.activationNonce)
            putOrRemove(values, CANDIDATE_CREDENTIAL, rotation.candidateCredentialJws)
            putOrRemove(values, ACTIVATION_OLD_SIGNATURE, rotation.activationOldSignatureDerBase64Url)
            putOrRemove(values, ACTIVATION_NEW_SIGNATURE, rotation.activationNewSignatureDerBase64Url)
            putOrRemove(values, REQUEST_ISSUED_AT, rotation.requestIssuedAtEpochMillis)
            putOrRemove(values, REQUEST_EXPIRES_AT, rotation.requestExpiresAtEpochMillis)
            putOrRemove(values, ACTIVATION_ISSUED_AT, rotation.activationIssuedAtEpochMillis)
        }
    }

    suspend fun clear() {
        dataStore.edit { values ->
            values.remove(OLD_ALIAS)
            values.remove(DEVICE_ID)
            values.remove(INSTALLATION_ID)
            values.remove(NEW_ALIAS)
            values.remove(PUBLIC_KEY)
            values.remove(FINGERPRINT)
            values.remove(SECURITY_LEVEL)
            values.remove(HARDWARE_BACKED)
            values.remove(STRONGBOX_BACKED)
            values.remove(CREATED_AT)
            values.remove(ROTATION_ID)
            values.remove(STAGE)
            values.remove(REQUEST_NONCE)
            values.remove(REQUEST_ISSUED_AT)
            values.remove(REQUEST_EXPIRES_AT)
            values.remove(REQUEST_OLD_SIGNATURE)
            values.remove(REQUEST_NEW_SIGNATURE)
            values.remove(ACTIVATION_NONCE)
            values.remove(ACTIVATION_ISSUED_AT)
            values.remove(CANDIDATE_CREDENTIAL)
            values.remove(ACTIVATION_OLD_SIGNATURE)
            values.remove(ACTIVATION_NEW_SIGNATURE)
        }
    }

    private fun putOrRemove(
        values: androidx.datastore.preferences.core.MutablePreferences,
        key: androidx.datastore.preferences.core.Preferences.Key<String>,
        value: String?
    ) {
        if (value == null) values.remove(key) else values[key] = value
    }

    private fun putOrRemove(
        values: androidx.datastore.preferences.core.MutablePreferences,
        key: androidx.datastore.preferences.core.Preferences.Key<Long>,
        value: Long?
    ) {
        if (value == null) values.remove(key) else values[key] = value
    }

    companion object {
        const val DEFAULT_DATASTORE_NAME = "berkah_pos_device_key_rotation"

        private val OLD_ALIAS = stringPreferencesKey("old_key_alias")
        private val DEVICE_ID = stringPreferencesKey("device_id")
        private val INSTALLATION_ID = stringPreferencesKey("installation_id")
        private val NEW_ALIAS = stringPreferencesKey("new_key_alias")
        private val PUBLIC_KEY = stringPreferencesKey("new_public_key_spki_base64url")
        private val FINGERPRINT = stringPreferencesKey("new_public_key_sha256")
        private val SECURITY_LEVEL = stringPreferencesKey("new_key_security_level")
        private val HARDWARE_BACKED = androidx.datastore.preferences.core.booleanPreferencesKey("new_key_hardware_backed")
        private val STRONGBOX_BACKED = androidx.datastore.preferences.core.booleanPreferencesKey("new_key_strongbox_backed")
        private val CREATED_AT = longPreferencesKey("new_key_created_at_epoch_millis")
        private val ROTATION_ID = stringPreferencesKey("rotation_id")
        private val STAGE = stringPreferencesKey("stage")
        private val REQUEST_NONCE = stringPreferencesKey("request_nonce")
        private val REQUEST_ISSUED_AT = longPreferencesKey("request_issued_at_epoch_millis")
        private val REQUEST_EXPIRES_AT = longPreferencesKey("request_expires_at_epoch_millis")
        private val REQUEST_OLD_SIGNATURE = stringPreferencesKey("request_old_signature_der_base64url")
        private val REQUEST_NEW_SIGNATURE = stringPreferencesKey("request_new_signature_der_base64url")
        private val ACTIVATION_NONCE = stringPreferencesKey("activation_nonce")
        private val ACTIVATION_ISSUED_AT = longPreferencesKey("activation_issued_at_epoch_millis")
        private val CANDIDATE_CREDENTIAL = stringPreferencesKey("candidate_credential_jws")
        private val ACTIVATION_OLD_SIGNATURE = stringPreferencesKey("activation_old_signature_der_base64url")
        private val ACTIVATION_NEW_SIGNATURE = stringPreferencesKey("activation_new_signature_der_base64url")
    }
}
