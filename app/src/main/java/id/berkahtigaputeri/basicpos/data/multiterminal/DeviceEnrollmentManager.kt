package id.berkahtigaputeri.basicpos.data.multiterminal

import android.content.Context
import android.content.SharedPreferences
import android.util.Base64
import id.berkahtigaputeri.basicpos.BuildConfig
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.security.AlgorithmParameters
import java.security.KeyFactory
import java.security.MessageDigest
import java.security.Signature
import java.security.spec.ECGenParameterSpec
import java.security.spec.ECParameterSpec
import java.security.spec.ECPoint
import java.security.spec.ECPublicKeySpec
import java.math.BigInteger
import java.util.UUID

data class DeviceEnrollmentSnapshot(
    val status: String,
    val message: String,
    val displayLabel: String = "",
    val role: String = "",
    val merchantId: String = "",
    val storeId: String = "",
    val credentialActive: Boolean = false
)

/** HTTPS enrollment client. Operational POS/stock data is never sent to this control plane. */
class DeviceEnrollmentManager(context: Context) {
    private val preferences: SharedPreferences =
        context.applicationContext.getSharedPreferences(PREFERENCES_NAME, Context.MODE_PRIVATE)
    private val keyStore = AndroidKeystoreDeviceKeyStore()

    fun readSnapshot(): DeviceEnrollmentSnapshot = DeviceEnrollmentSnapshot(
        status = preferences.getString(KEY_STATUS, "UNENROLLED") ?: "UNENROLLED",
        message = preferences.getString(KEY_MESSAGE, "Terminal belum didaftarkan.") ?: "",
        displayLabel = preferences.getString(KEY_LABEL, "") ?: "",
        role = preferences.getString(KEY_ROLE, "") ?: "",
        merchantId = preferences.getString(KEY_MERCHANT_ID, "") ?: "",
        storeId = preferences.getString(KEY_STORE_ID, "") ?: "",
        credentialActive = !preferences.getString(KEY_CREDENTIAL, null).isNullOrBlank()
    )

    suspend fun redeemInvitation(qrPayload: String): DeviceEnrollmentSnapshot = withContext(Dispatchers.IO) {
        try {
            val invitationToken = EnrollmentQrPayloadParser.invitationToken(qrPayload)
            val previous = readSnapshot()
            require(previous.status !in setOf("PENDING_APPROVAL", "APPROVED")) {
                "Terminal ini sudah terdaftar. Periksa statusnya sebelum menggunakan undangan lain."
            }
            if (previous.status in setOf("REJECTED", "REVOKED")) clearIdentityAndCredential()

            // Generate the installation P-256 key before requesting the server enrollment nonce.
            val identity = ensureIdentityAndKey()
            val publicKey = keyStore.getOrCreate(identity.keyAlias)
            val tokenHash = sha256Base64Url(invitationToken)
            val challenge = post(
                "device/enrollment/challenge",
                JSONObject()
                    .put("invitationToken", invitationToken)
                    .put("deviceId", identity.deviceId)
                    .put("installationId", identity.installationId)
                    .put("publicKeySpkiBase64Url", publicKey.publicKeySpkiBase64Url)
            )
            val challengeId = challenge.getString("challengeId")
            val nonce = challenge.getString("nonce")
            val proof = keyStore.sign(
                identity.keyAlias,
                EnrollmentProofMessages.claim(
                    identity.deviceId, identity.installationId, challengeId, nonce, tokenHash
                ).toByteArray(Charsets.UTF_8)
            )
            val claimed = post(
                "device/claim",
                JSONObject()
                    .put("deviceId", identity.deviceId)
                    .put("challengeId", challengeId)
                    .put("nonce", nonce)
                    .put("signatureDerBase64Url", encodeBase64Url(proof))
            )
            saveServerState(claimed, "PENDING_APPROVAL")
            saveMessage("Pendaftaran diterima. Menunggu persetujuan Owner melalui website administrasi.")
            readSnapshot()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            stateForError(error)
        }
    }

    suspend fun refreshStatus(): DeviceEnrollmentSnapshot = withContext(Dispatchers.IO) {
        try {
            val identity = readIdentity()
                ?: return@withContext setMessage("UNENROLLED", "Terminal belum memiliki identitas pendaftaran.")
            val challenge = post(
                "device/enrollment/status-challenge",
                JSONObject()
                    .put("deviceId", identity.deviceId)
                    .put("installationId", identity.installationId)
            )
            val challengeId = challenge.getString("challengeId")
            val nonce = challenge.getString("nonce")
            val proof = keyStore.sign(
                identity.keyAlias,
                EnrollmentProofMessages.status(
                    identity.deviceId, identity.installationId, challengeId, nonce
                ).toByteArray(Charsets.UTF_8)
            )
            val status = post(
                "device/enrollment/status",
                JSONObject()
                    .put("deviceId", identity.deviceId)
                    .put("installationId", identity.installationId)
                    .put("challengeId", challengeId)
                    .put("nonce", nonce)
                    .put("signatureDerBase64Url", encodeBase64Url(proof))
            )
            val state = status.optString("status", "RETRY_REQUIRED")
            saveServerState(status, state)
            when (state) {
                "APPROVED" -> acquireCredential(identity)
                "PENDING_APPROVAL" -> {
                    clearCredential()
                    saveMessage("Pendaftaran masih menunggu persetujuan Owner.")
                }
                "REJECTED" -> {
                    clearCredential()
                    saveMessage("Owner menolak pendaftaran ini. Gunakan undangan baru untuk identitas terminal baru.")
                }
                "REVOKED" -> {
                    clearCredential()
                    saveMessage("Akses terminal telah dicabut Owner. Credential lokal dihapus; buat identitas baru sebelum mendaftar kembali.")
                }
                else -> saveMessage("Status terminal: $state")
            }
            readSnapshot()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            stateForError(error, preserveApproved = true)
        }
    }

    private suspend fun acquireCredential(identity: EnrollmentIdentity) {
        if (BuildConfig.OCDE_ISSUER_PUBLIC_JWK.isBlank()) {
            saveMessage(
                "Owner telah menyetujui perangkat. APK ini belum memiliki public key issuer OCDE yang dipin; credential belum dianggap aktif."
            )
            return
        }
        val challenge = post(
            "device/challenge",
            JSONObject().put("deviceId", identity.deviceId).put("installationId", identity.installationId)
        )
        val challengeId = challenge.getString("challengeId")
        val nonce = challenge.getString("nonce")
        val proof = keyStore.sign(
            identity.keyAlias,
            EnrollmentProofMessages.credential(identity.deviceId, challengeId, nonce)
                .toByteArray(Charsets.UTF_8)
        )
        val response = post(
            "device/credential",
            JSONObject()
                .put("deviceId", identity.deviceId)
                .put("installationId", identity.installationId)
                .put("challengeId", challengeId)
                .put("nonce", nonce)
                .put("signatureDerBase64Url", encodeBase64Url(proof))
        )
        val credential = response.getString("credentialJws")
        val publicKey = keyStore.getOrCreate(identity.keyAlias)
        val keyFingerprint = sha256Base64Url(decodeBase64Url(publicKey.publicKeySpkiBase64Url))
        val verified = DeviceCredentialVerifier.verify(
            jws = credential,
            issuerPublicJwk = BuildConfig.OCDE_ISSUER_PUBLIC_JWK,
            expectedKeyId = BuildConfig.OCDE_ISSUER_KEY_ID,
            expectedDeviceId = identity.deviceId,
            expectedInstallationId = identity.installationId,
            expectedKeyFingerprint = keyFingerprint,
            expectedMerchantId = preferences.getString(KEY_MERCHANT_ID, "").orEmpty(),
            expectedStoreId = preferences.getString(KEY_STORE_ID, "").orEmpty(),
            expectedRole = preferences.getString(KEY_ROLE, "").orEmpty()
        )
        check(verified) {
            "Credential issuer, tanda tangan, atau pengikatan kunci tidak cocok. Credential tidak disimpan."
        }
        preferences.edit()
            .putString(KEY_CREDENTIAL, credential)
            .putString(KEY_TRUST_BUNDLE, response.optJSONArray("trustBundle")?.toString().orEmpty())
            .putString(KEY_MESSAGE, "Owner menyetujui terminal dan credential bertanda tangan telah diverifikasi.")
            .apply()
    }

    private fun ensureIdentityAndKey(): EnrollmentIdentity {
        val existing = readIdentity()
        if (existing != null) {
            keyStore.getOrCreate(existing.keyAlias)
            return existing
        }
        val deviceId = UUID.randomUUID().toString().replace("-", "")
        val installationId = UUID.randomUUID().toString().replace("-", "")
        val alias = "berkahpos-$deviceId"
        keyStore.getOrCreate(alias)
        preferences.edit()
            .putString(KEY_DEVICE_ID, deviceId)
            .putString(KEY_INSTALLATION_ID, installationId)
            .putString(KEY_KEY_ALIAS, alias)
            .apply()
        return EnrollmentIdentity(deviceId, installationId, alias)
    }

    private fun readIdentity(): EnrollmentIdentity? {
        val deviceId = preferences.getString(KEY_DEVICE_ID, null) ?: return null
        val installationId = preferences.getString(KEY_INSTALLATION_ID, null) ?: return null
        val alias = preferences.getString(KEY_KEY_ALIAS, null) ?: return null
        return EnrollmentIdentity(deviceId, installationId, alias)
    }

    private fun clearCredential() {
        preferences.edit()
            .remove(KEY_CREDENTIAL)
            .remove(KEY_TRUST_BUNDLE)
            .apply()
    }

    private fun clearIdentityAndCredential() {
        val alias = preferences.getString(KEY_KEY_ALIAS, null)
        if (alias != null) {
            runCatching {
                java.security.KeyStore.getInstance("AndroidKeyStore").apply {
                    load(null)
                    deleteEntry(alias)
                }
            }
        }
        preferences.edit()
            .remove(KEY_DEVICE_ID).remove(KEY_INSTALLATION_ID).remove(KEY_KEY_ALIAS)
            .remove(KEY_CREDENTIAL).remove(KEY_TRUST_BUNDLE)
            .remove(KEY_LABEL).remove(KEY_ROLE).remove(KEY_MERCHANT_ID).remove(KEY_STORE_ID)
            .putString(KEY_STATUS, "UNENROLLED")
            .apply()
    }

    private fun saveServerState(payload: JSONObject, fallbackState: String) {
        preferences.edit()
            .putString(KEY_STATUS, payload.optString("status", fallbackState))
            .putString(KEY_LABEL, payload.optString("displayLabel", preferences.getString(KEY_LABEL, "").orEmpty()))
            .putString(KEY_ROLE, payload.optString("role", preferences.getString(KEY_ROLE, "").orEmpty()))
            .putString(KEY_MERCHANT_ID, payload.optString("merchantId", preferences.getString(KEY_MERCHANT_ID, "").orEmpty()))
            .putString(KEY_STORE_ID, payload.optString("storeId", preferences.getString(KEY_STORE_ID, "").orEmpty()))
            .apply()
    }

    private fun saveMessage(message: String) {
        preferences.edit().putString(KEY_MESSAGE, message).apply()
    }

    private fun setMessage(status: String, message: String): DeviceEnrollmentSnapshot {
        preferences.edit().putString(KEY_STATUS, status).putString(KEY_MESSAGE, message).apply()
        return readSnapshot()
    }

    private fun stateForError(error: Exception, preserveApproved: Boolean = false): DeviceEnrollmentSnapshot {
        val apiError = error as? EnrollmentApiException
        val state = when {
            apiError?.state == "EXPIRED" -> "EXPIRED"
            apiError?.state == "REJECTED" -> "REJECTED"
            apiError?.state == "REVOKED" -> "REVOKED"
            preserveApproved && readSnapshot().status == "APPROVED" -> "APPROVED"
            else -> "RETRY_REQUIRED"
        }
        val message = apiError?.message ?: when (error) {
            is java.net.UnknownHostException, is java.net.SocketTimeoutException ->
                "Control plane tidak terjangkau. Periksa internet lalu coba kembali."
            else -> "Pendaftaran belum selesai. Periksa koneksi dan coba kembali."
        }
        return setMessage(state, message)
    }

    private fun post(path: String, body: JSONObject): JSONObject {
        val connection = (URL("$CONTROL_PLANE_URL/$path").openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            connectTimeout = CONNECT_TIMEOUT_MS
            readTimeout = READ_TIMEOUT_MS
            doInput = true
            doOutput = true
            useCaches = false
            instanceFollowRedirects = false
            setRequestProperty("Accept", "application/json")
            setRequestProperty("Content-Type", "application/json; charset=utf-8")
            setRequestProperty("Cache-Control", "no-store")
        }
        try {
            connection.outputStream.use { it.write(body.toString().toByteArray(Charsets.UTF_8)) }
            val statusCode = connection.responseCode
            val stream = if (statusCode in 200..299) connection.inputStream else connection.errorStream
            val responseBytes = stream?.use { input ->
                val output = ByteArrayOutputStream()
                val buffer = ByteArray(4096)
                var total = 0
                while (true) {
                    val count = input.read(buffer)
                    if (count < 0) break
                    total += count
                    require(total <= MAX_RESPONSE_BYTES) { "Respons control plane terlalu besar." }
                    output.write(buffer, 0, count)
                }
                output.toByteArray()
            } ?: ByteArray(0)
            val payload = JSONObject(String(responseBytes, Charsets.UTF_8))
            if (statusCode !in 200..299 || !payload.optBoolean("ok", false)) {
                throw EnrollmentApiException(
                    statusCode, payload.optString("status", ""),
                    payload.optString("error", "Permintaan enrollment gagal.")
                )
            }
            return payload
        } finally {
            connection.disconnect()
        }
    }

    private data class EnrollmentIdentity(val deviceId: String, val installationId: String, val keyAlias: String)

    private class EnrollmentApiException(
        val httpStatus: Int,
        val state: String,
        override val message: String
    ) : IllegalStateException(message)

    companion object {
        private const val CONTROL_PLANE_URL = "https://berkahtigaputeri.co.id/api/ocde"
        private const val PREFERENCES_NAME = "berkahpos_ocde_enrollment"
        private const val CONNECT_TIMEOUT_MS = 10_000
        private const val READ_TIMEOUT_MS = 15_000
        private const val MAX_RESPONSE_BYTES = 64 * 1024
        private const val KEY_DEVICE_ID = "device_id"
        private const val KEY_INSTALLATION_ID = "installation_id"
        private const val KEY_KEY_ALIAS = "key_alias"
        private const val KEY_STATUS = "status"
        private const val KEY_MESSAGE = "message"
        private const val KEY_LABEL = "display_label"
        private const val KEY_ROLE = "device_role"
        private const val KEY_MERCHANT_ID = "merchant_id"
        private const val KEY_STORE_ID = "store_id"
        private const val KEY_CREDENTIAL = "credential_jws"
        private const val KEY_TRUST_BUNDLE = "trust_bundle"

        private fun encodeBase64Url(value: ByteArray): String =
            Base64.encodeToString(value, Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING)

        private fun decodeBase64Url(value: String): ByteArray =
            Base64.decode(value, Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING)

        private fun sha256Base64Url(value: String): String =
            encodeBase64Url(MessageDigest.getInstance("SHA-256").digest(value.toByteArray(Charsets.UTF_8)))

        private fun sha256Base64Url(value: ByteArray): String =
            encodeBase64Url(MessageDigest.getInstance("SHA-256").digest(value))
    }
}

private object DeviceCredentialVerifier {
    fun verify(
        jws: String,
        issuerPublicJwk: String,
        expectedKeyId: String,
        expectedDeviceId: String,
        expectedInstallationId: String,
        expectedKeyFingerprint: String,
        expectedMerchantId: String,
        expectedStoreId: String,
        expectedRole: String
    ): Boolean = runCatching {
        val segments = jws.split('.')
        require(segments.size == 3)
        val header = JSONObject(String(decode(segments[0]), Charsets.UTF_8))
        val claims = JSONObject(String(decode(segments[1]), Charsets.UTF_8))
        require(header.getString("alg") == "ES256")
        require(header.getString("typ") == "JWT")
        require(header.getString("kid") == expectedKeyId)

        val jwk = JSONObject(issuerPublicJwk)
        require(jwk.getString("kty") == "EC" && jwk.getString("crv") == "P-256")
        require(!jwk.has("d")) { "Public JWK tidak boleh memuat private component." }
        val point = ECPoint(
            BigInteger(1, decode(jwk.getString("x"))),
            BigInteger(1, decode(jwk.getString("y")))
        )
        val parameters = AlgorithmParameters.getInstance("EC").apply {
            init(ECGenParameterSpec("secp256r1"))
        }.getParameterSpec(ECParameterSpec::class.java)
        val publicKey = KeyFactory.getInstance("EC").generatePublic(ECPublicKeySpec(point, parameters))
        val input = segments[0] + "." + segments[1]
        val verifier = Signature.getInstance("SHA256withECDSA").apply {
            initVerify(publicKey)
            update(input.toByteArray(Charsets.US_ASCII))
        }
        require(verifier.verify(rawSignatureToDer(decode(segments[2]))))

        val now = System.currentTimeMillis() / 1000
        val issuedAt = claims.getLong("iat")
        val expiresAt = claims.getLong("exp")
        require(claims.getString("iss") == "https://berkahtigaputeri.co.id")
        require(claims.getString("sub") == expectedDeviceId)
        require(claims.getString("installation_id") == expectedInstallationId)
        require(claims.getString("merchant_id") == expectedMerchantId)
        require(claims.getString("store_id") == expectedStoreId)
        require(claims.getString("device_role") == expectedRole)
        require(claims.getString("device_key_sha256") == expectedKeyFingerprint)
        require(claims.getInt("protocol_version") == 1)
        require(issuedAt <= now + 120 && expiresAt > now && expiresAt - issuedAt <= 31L * 24 * 60 * 60)
        true
    }.getOrDefault(false)

    private fun decode(value: String): ByteArray =
        Base64.decode(value, Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING)

    private fun rawSignatureToDer(raw: ByteArray): ByteArray {
        require(raw.size == 64)
        fun integerPart(source: ByteArray): ByteArray {
            var offset = 0
            while (offset < source.lastIndex && source[offset] == 0.toByte()) offset++
            val value = source.copyOfRange(offset, source.size)
            val prefix = if ((value[0].toInt() and 0x80) != 0) byteArrayOf(0) else byteArrayOf()
            val body = prefix + value
            return byteArrayOf(0x02, body.size.toByte()) + body
        }
        val r = integerPart(raw.copyOfRange(0, 32))
        val s = integerPart(raw.copyOfRange(32, 64))
        val content = r + s
        return byteArrayOf(0x30, content.size.toByte()) + content
    }
}
