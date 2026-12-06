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
 * Durable, non-secret receipt for one in-flight issuance challenge.
 *
 * It stores only the server nonce and the proof signature already produced by Android Keystore;
 * the private key is never exported or copied here. The record is retained until the returned
 * issuer-signed credential and trust snapshot have both been verified and committed locally.
 */
data class PendingCredentialIssuance(
    val deviceId: String,
    val installationId: String,
    val challengeId: String,
    val nonce: String,
    val issuedAtEpochMillis: Long,
    val expiresAtEpochMillis: Long,
    val signatureDerBase64Url: String
) {
    init {
        require(deviceId.matches(Regex("[A-Za-z0-9_-]{8,128}")))
        require(installationId.matches(Regex("[A-Za-z0-9_-]{8,128}")))
        require(challengeId.isNotBlank() && challengeId.length <= 128)
        require(nonce.matches(Regex("[A-Za-z0-9_-]{16,128}")))
        require(issuedAtEpochMillis > 0L)
        require(expiresAtEpochMillis > issuedAtEpochMillis)
        require(signatureDerBase64Url.matches(Regex("[A-Za-z0-9_-]{32,512}")))
    }
}

class CredentialIssuanceJournal(
    context: Context,
    dataStoreName: String = DEFAULT_DATASTORE_NAME
) {
    private val appContext = context.applicationContext
    private val dataStore: DataStore<Preferences> = PreferenceDataStoreFactory.create(
        produceFile = { appContext.preferencesDataStoreFile(dataStoreName) }
    )

    suspend fun read(): PendingCredentialIssuance? {
        val values = dataStore.data.first()
        val deviceId = values[DEVICE_ID]
        val installationId = values[INSTALLATION_ID]
        val challengeId = values[CHALLENGE_ID]
        val nonce = values[NONCE]
        val issuedAt = values[ISSUED_AT]
        val expiresAt = values[EXPIRES_AT]
        val signature = values[SIGNATURE]
        val fields = listOf(deviceId, installationId, challengeId, nonce, issuedAt, expiresAt, signature)
        if (fields.all { it == null }) return null
        check(fields.all { it != null }) {
            "Journal issuance terminal tidak lengkap. Pemulihan otomatis dihentikan agar proof tidak diganti diam-diam."
        }
        return PendingCredentialIssuance(
            deviceId = deviceId!!,
            installationId = installationId!!,
            challengeId = challengeId!!,
            nonce = nonce!!,
            issuedAtEpochMillis = issuedAt!!,
            expiresAtEpochMillis = expiresAt!!,
            signatureDerBase64Url = signature!!
        )
    }

    suspend fun save(value: PendingCredentialIssuance) {
        dataStore.edit { preferences ->
            preferences[DEVICE_ID] = value.deviceId
            preferences[INSTALLATION_ID] = value.installationId
            preferences[CHALLENGE_ID] = value.challengeId
            preferences[NONCE] = value.nonce
            preferences[ISSUED_AT] = value.issuedAtEpochMillis
            preferences[EXPIRES_AT] = value.expiresAtEpochMillis
            preferences[SIGNATURE] = value.signatureDerBase64Url
        }
    }

    suspend fun clear() {
        dataStore.edit { preferences ->
            preferences.remove(DEVICE_ID)
            preferences.remove(INSTALLATION_ID)
            preferences.remove(CHALLENGE_ID)
            preferences.remove(NONCE)
            preferences.remove(ISSUED_AT)
            preferences.remove(EXPIRES_AT)
            preferences.remove(SIGNATURE)
        }
    }

    companion object {
        const val DEFAULT_DATASTORE_NAME = "berkah_pos_credential_issuance"

        private val DEVICE_ID = stringPreferencesKey("device_id")
        private val INSTALLATION_ID = stringPreferencesKey("installation_id")
        private val CHALLENGE_ID = stringPreferencesKey("challenge_id")
        private val NONCE = stringPreferencesKey("nonce")
        private val ISSUED_AT = longPreferencesKey("issued_at_epoch_millis")
        private val EXPIRES_AT = longPreferencesKey("expires_at_epoch_millis")
        private val SIGNATURE = stringPreferencesKey("signature_der_base64url")
    }
}
