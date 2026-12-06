package id.berkahtigaputeri.basicpos.data.multiterminal

import android.content.Context
import android.content.SharedPreferences
import android.os.SystemClock
import android.provider.Settings
import android.util.Base64
import android.util.Log
import id.berkahtigaputeri.basicpos.BuildConfig
import id.berkahtigaputeri.basicpos.domain.multiterminal.DeviceCredentialClaims
import id.berkahtigaputeri.basicpos.domain.multiterminal.DeviceTrustDecision
import id.berkahtigaputeri.basicpos.domain.multiterminal.DeviceTrustPolicy
import id.berkahtigaputeri.basicpos.domain.multiterminal.DeviceTrustReceipt
import id.berkahtigaputeri.basicpos.domain.multiterminal.DeviceTrustSnapshot
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import java.util.UUID

data class DeviceEnrollmentSnapshot(
    val status: String,
    val message: String,
    val displayLabel: String = "",
    val role: String = "",
    val merchantId: String = "",
    val storeId: String = "",
    val credentialActive: Boolean = false,
    val trustFreshness: String = "MISSING",
    val trustVersion: Long = 0,
    val keyRotationStatus: String = ""
)

data class LocalTransportIdentity(
    val deviceId: String,
    val installationId: String,
    val merchantId: String,
    val storeId: String,
    val role: String,
    val keyAlias: String,
    val publicKeySpkiBase64Url: String,
    val keyFingerprintSha256Hex: String,
    val trustSnapshotJws: String,
    val trustSnapshot: DeviceTrustSnapshot,
    val receivedElapsedRealtimeMillis: Long
)

/** HTTPS enrollment client. Operational POS/stock data is never sent to this control plane. */
class DeviceEnrollmentManager(
    context: Context,
    private val replayRepository: DeviceCommandReplayRepository
) {
    private val appContext = context.applicationContext
    private val preferences: SharedPreferences =
        appContext.getSharedPreferences(PREFERENCES_NAME, Context.MODE_PRIVATE)
    private val keyStore = AndroidKeystoreDeviceKeyStore()
    private val identityMetadataStore = DeviceIdentityMetadataStore(context.applicationContext)
    private val issuanceJournal = CredentialIssuanceJournal(context.applicationContext)
    private val rotationJournal = DeviceKeyRotationJournal(context.applicationContext)

    fun readSnapshot(): DeviceEnrollmentSnapshot {
        val status = preferences.getString(KEY_STATUS, "UNENROLLED") ?: "UNENROLLED"
        val merchantId = preferences.getString(KEY_MERCHANT_ID, "").orEmpty()
        val storeId = preferences.getString(KEY_STORE_ID, "").orEmpty()
        val role = preferences.getString(KEY_ROLE, "").orEmpty()
        val credential = readCachedCredential()
        val receipt = readTrustReceipt()
        val nowElapsed = SystemClock.elapsedRealtime()
        val freshness = DeviceTrustPolicy.freshness(receipt, nowElapsed)
        val decision = DeviceTrustPolicy.authorizeHighRiskCommand(
            credential = credential,
            receipt = receipt,
            expectedMerchantId = merchantId,
            expectedStoreId = storeId,
            expectedDeviceId = credential?.deviceId.orEmpty(),
            expectedInstallationId = credential?.installationId.orEmpty(),
            expectedRole = role,
            expectedKeyFingerprint = credential?.keyFingerprint.orEmpty(),
            requiredCapability = "READ_STOCK_PROJECTION",
            nowElapsedRealtimeMillis = nowElapsed
        )
        return DeviceEnrollmentSnapshot(
            status = status,
            message = preferences.getString(KEY_MESSAGE, "Terminal belum didaftarkan.") ?: "",
            displayLabel = preferences.getString(KEY_LABEL, "") ?: "",
            role = role,
            merchantId = merchantId,
            storeId = storeId,
            credentialActive = decision == DeviceTrustDecision.ALLOW,
            trustFreshness = freshness.name,
            trustVersion = receipt?.snapshot?.trustVersion ?: 0,
            keyRotationStatus = preferences.getString(KEY_ROTATION_STATUS, "").orEmpty()
        )
    }

    /** Validates the persisted key binding before an enrolled identity is trusted. */
    suspend fun validateInstallationKey(): DeviceEnrollmentSnapshot = withContext(Dispatchers.IO) {
        try {
            val identity = readIdentity()
            if (identity == null && hasEnrollmentBinding()) {
                markKeyLost()
            } else {
                readSnapshot()
            }
        } catch (error: DeviceKeyException) {
            stateForDeviceKeyError(error, preserveApproved = true)
        } catch (error: Exception) {
            setMessage(
                "RETRY_REQUIRED",
                "Metadata identitas perangkat belum dapat dibaca. Periksa penyimpanan perangkat lalu coba kembali."
            )
        }
    }

    /** Explicit recovery clears enrollment metadata only; POS Room data is not touched. */
    suspend fun recoverLostIdentity(): DeviceEnrollmentSnapshot = withContext(Dispatchers.IO) {
        require(readSnapshot().status == "KEY_LOST") {
            "Pemulihan identitas hanya tersedia setelah kehilangan kunci terdeteksi."
        }
        clearIdentityAndCredential()
        setMessage(
            "UNENROLLED",
            "Identitas terminal lama telah direset. Data produk dan transaksi POS tetap utuh. Pindai QR undangan Owner untuk mendaftar kembali."
        )
    }

    suspend fun redeemInvitation(qrPayload: String): DeviceEnrollmentSnapshot = withContext(Dispatchers.IO) {
        try {
            val invitationToken = EnrollmentQrPayloadParser.invitationToken(qrPayload)
            val previous = readSnapshot()
            require(previous.status !in setOf("PENDING_APPROVAL", "APPROVED", "SUSPENDED", "KEY_LOST")) {
                "Terminal ini sudah terdaftar atau memerlukan pemulihan identitas. Periksa statusnya sebelum menggunakan undangan lain."
            }
            if (previous.status in setOf("REJECTED", "REVOKED")) clearIdentityAndCredential()

            // Generate the installation P-256 key before requesting the server enrollment nonce.
            val identity = ensureIdentityAndKey()
            val publicKey = keyStore.getExisting(identity.keyAlias)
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
        } catch (error: DeviceKeyException) {
            stateForDeviceKeyError(error)
        } catch (error: Exception) {
            stateForError(error)
        }
    }

    suspend fun refreshStatus(): DeviceEnrollmentSnapshot = withContext(Dispatchers.IO) {
        try {
            val pendingAtStartup = rotationJournal.read()
            if (pendingAtStartup != null) {
                if (pendingAtStartup.hasActivationProof()) {
                    try {
                        return@withContext completeApprovedKeyRotation(pendingAtStartup)
                    } catch (error: EnrollmentApiException) {
                        if (error.state != "ROTATION_OWNER_APPROVAL_PENDING") throw error
                        // Owner approval is not yet available. The existing key remains active;
                        // continue with the old-key status exchange below.
                    }
                } else {
                    // Resume the exact durable dual-key request before status polling. This
                    // covers process death after local proof persistence but before the server
                    // acknowledged request consumption. The endpoint is idempotent for the same
                    // rotation ID, nonce and signatures.
                    submitKeyRotationRequest(pendingAtStartup)
                }
            }
            val identity = readIdentity()
                ?: return@withContext if (hasEnrollmentBinding()) {
                    markKeyLost()
                } else {
                    setMessage("UNENROLLED", "Terminal belum memiliki identitas pendaftaran.")
                }
            val challenge = post(
                "device/enrollment/status-challenge",
                JSONObject()
                    .put("deviceId", identity.deviceId)
                    .put("installationId", identity.installationId)
            )
            val challengeId = challenge.getString("challengeId")
            val nonce = challenge.getString("nonce")
            val challengeIssuedAt = challenge.getLong("issuedAtEpochMillis")
            val proof = keyStore.sign(
                identity.keyAlias,
                EnrollmentProofMessages.status(
                    identity.deviceId, identity.installationId, challengeId, nonce
                ).toByteArray(Charsets.UTF_8)
            )
            val statusPayload = post(
                "device/enrollment/status",
                JSONObject()
                    .put("deviceId", identity.deviceId)
                    .put("installationId", identity.installationId)
                    .put("challengeId", challengeId)
                    .put("nonce", nonce)
                    .put("signatureDerBase64Url", encodeBase64Url(proof))
            )
            val state = statusPayload.optString("status", "RETRY_REQUIRED")
            saveServerState(statusPayload, state)

            if (BuildConfig.OCDE_ISSUER_PUBLIC_JWK.isNotBlank()) {
                val snapshotJws = statusPayload.optString("trustSnapshotJws", "")
                if (snapshotJws.isBlank()) {
                    clearCredential()
                    clearTrustSnapshot()
                    throw IllegalStateException(
                        "Control plane tidak mengirim trust snapshot bertanda tangan; otorisasi offline ditutup."
                    )
                }
                val snapshot = DeviceSignedTokenVerifier.verifyTrustSnapshot(
                    jws = snapshotJws,
                    issuerPublicJwk = BuildConfig.OCDE_ISSUER_PUBLIC_JWK,
                    expectedKeyId = BuildConfig.OCDE_ISSUER_KEY_ID,
                    expectedMerchantId = statusPayload.getString("merchantId"),
                    expectedStoreId = statusPayload.getString("storeId"),
                    expectedDeviceId = identity.deviceId,
                    expectedInstallationId = identity.installationId,
                    expectedChallengeId = challengeId,
                    expectedNonce = nonce,
                    challengeIssuedAtEpochMillis = challengeIssuedAt
                )
                if (snapshot == null) {
                    clearCredential()
                    clearTrustSnapshot()
                    throw IllegalStateException(
                        "Trust snapshot tidak valid, nonce tidak cocok, atau issuer bukan kunci yang dipin."
                    )
                }
                persistOnlineTrustSnapshot(snapshot, snapshotJws)
            } else {
                clearTrustSnapshot()
                clearCredential()
                saveMessage("Public key issuer belum dipin pada build ini; terminal tidak dipercaya untuk operasi multi-terminal.")
            }

            when (state) {
                "APPROVED" -> {
                    val rotationStatus = statusPayload.optString("keyRotationStatus", "")
                    val pending = rotationJournal.read()
                    when {
                        rotationStatus == "OWNER_APPROVED" || rotationStatus == "PREPARED" -> {
                            if (pending != null) completeApprovedKeyRotation(pending)
                            else saveMessage("Owner menyetujui rotasi, tetapi journal kunci baru tidak tersedia. Kunci lama tidak diubah.")
                        }
                        rotationStatus == "DENIED" || rotationStatus == "EXPIRED" || rotationStatus == "CANCELLED" -> {
                            discardPendingKeyRotation(pending)
                            ensureCredential(identity)
                        }
                        rotationStatus == "ACTIVATED" && pending == null -> {
                            clearCredential()
                            saveMessage("Server mencatat rotasi aktif, tetapi journal pemulihan lokal tidak tersedia. Otorisasi ditutup sampai identitas dipulihkan.")
                        }
                        pending != null -> saveMessage("Permintaan rotasi menunggu persetujuan Owner. Kunci lama tetap aktif.")
                        else -> ensureCredential(identity)
                    }
                }
                "PENDING_APPROVAL" -> {
                    clearCredential()
                    saveMessage("Pendaftaran masih menunggu persetujuan Owner.")
                }
                "SUSPENDED" -> {
                    clearCredential()
                    saveMessage("Akses terminal ditangguhkan Owner. Snapshot revocation tersimpan; operasi berisiko ditolak.")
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
        } catch (error: DeviceKeyException) {
            stateForDeviceKeyError(error, preserveApproved = true)
        } catch (error: Exception) {
            stateForError(error, preserveApproved = true)
        }
    }

    /** Starts or resumes an Owner-approved, two-phase Android Keystore key rotation. */
    suspend fun requestDeviceKeyRotation(): DeviceEnrollmentSnapshot = withContext(Dispatchers.IO) {
        try {
            require(BuildConfig.OCDE_ISSUER_PUBLIC_JWK.isNotBlank()) {
                "Rotasi kunci memerlukan issuer public key yang dipin pada build ini."
            }
            val identity = readIdentity()
                ?: throw IllegalStateException("Terminal belum memiliki identitas yang dapat dirotasi.")
            require(readSnapshot().status == "APPROVED") {
                "Rotasi kunci hanya tersedia untuk terminal dengan status APPROVED."
            }
            val existing = rotationJournal.read()
            // A persisted activation proof must resume the activation transaction itself.
            // Re-submitting it to the request endpoint would be rejected after server activation
            // and could strand the client between the server-side key switch and local commit.
            if (existing?.hasActivationProof() == true) {
                return@withContext completeApprovedKeyRotation(existing)
            }
            val rotation = if (existing != null) {
                existing
            } else {
                val current = identityMetadataStore.read()
                    ?: throw IllegalStateException("Metadata identitas aktif tidak tersedia.")
                val alias = "berkahpos-${identity.deviceId.take(8)}-rot-${UUID.randomUUID().toString().replace("-", "")}"
                val newPublicKey = keyStore.create(alias)
                val newMetadata = DeviceIdentityMetadata.from(identity.deviceId, identity.installationId, newPublicKey)
                PendingDeviceKeyRotation(
                    oldKeyAlias = identity.keyAlias,
                    newIdentity = newMetadata,
                    rotationId = UUID.randomUUID().toString(),
                    stage = "KEY_GENERATED"
                ).also { rotationJournal.save(it) }
            }
            val submitted = submitKeyRotationRequest(rotation)
            preferences.edit().putString(KEY_ROTATION_STATUS, "PENDING_OWNER_APPROVAL").apply()
            setMessage(
                "APPROVED",
                if (submitted.stage == "REQUEST_PROVED") {
                    "Permintaan rotasi dikirim. Credential lama tetap aktif sampai Owner menyetujui dan aktivasi kunci baru selesai."
                } else {
                    "Proses rotasi tersimpan secara lokal dan sedang dipulihkan. Credential lama tetap aktif."
                }
            )
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: DeviceKeyException) {
            stateForDeviceKeyError(error, preserveApproved = true)
        } catch (error: Exception) {
            stateForError(error, preserveApproved = true)
        }
    }

    private suspend fun submitKeyRotationRequest(
        initial: PendingDeviceKeyRotation,
        allowChallengeRefresh: Boolean = true
    ): PendingDeviceKeyRotation {
        var rotation = initial
        if (!rotation.hasRequestProof()) {
            val challenge = post(
                "device/key-rotation/challenge",
                JSONObject()
                    .put("deviceId", rotation.newIdentity.deviceId)
                    .put("installationId", rotation.newIdentity.installationId)
                    .put("rotationId", rotation.rotationId)
                    .put("newPublicKeySpkiBase64Url", rotation.newIdentity.publicKeySpkiBase64Url)
            )
            val nonce = challenge.optString("nonce", "")
            if (nonce.isBlank()) {
                val status = challenge.optString("status", "")
                if (status == "PENDING_OWNER_APPROVAL" || status == "OWNER_APPROVED" || status == "PREPARED") {
                    return rotation
                }
                throw IllegalStateException("Server tidak mengembalikan nonce rotasi yang dapat diverifikasi.")
            }
            val message = EnrollmentProofMessages.keyRotationRequest(
                rotation.newIdentity.deviceId,
                rotation.newIdentity.installationId,
                rotation.rotationId,
                challenge.getString("oldKeySha256"),
                challenge.getString("newKeySha256"),
                nonce
            )
            val oldProof = keyStore.sign(rotation.oldKeyAlias, message.toByteArray(Charsets.UTF_8))
            val newProof = keyStore.sign(rotation.newIdentity.keyAlias, message.toByteArray(Charsets.UTF_8))
            rotation = rotation.copy(
                stage = "REQUEST_PROVED",
                requestNonce = nonce,
                requestIssuedAtEpochMillis = challenge.getLong("issuedAtEpochMillis"),
                requestExpiresAtEpochMillis = challenge.getLong("expiresAtEpochMillis"),
                requestOldSignatureDerBase64Url = encodeBase64Url(oldProof),
                requestNewSignatureDerBase64Url = encodeBase64Url(newProof)
            )
            rotationJournal.save(rotation)
        }

        val body = JSONObject()
            .put("deviceId", rotation.newIdentity.deviceId)
            .put("installationId", rotation.newIdentity.installationId)
            .put("rotationId", rotation.rotationId)
            .put("nonce", rotation.requestNonce)
            .put("oldSignatureDerBase64Url", rotation.requestOldSignatureDerBase64Url)
            .put("newSignatureDerBase64Url", rotation.requestNewSignatureDerBase64Url)
        try {
            try {
                post("device/key-rotation/request", body)
            } catch (error: IOException) {
                // Keep the exact same nonce and dual proof after a lost response.
                post("device/key-rotation/request", body)
            }
        } catch (error: EnrollmentApiException) {
            if (error.state != "ROTATION_CHALLENGE_EXPIRED" || !allowChallengeRefresh) throw error
            // The server never consumed the expired proof. Reuse the same rotation ID and
            // replacement Keystore key, but fetch a new nonce and produce fresh dual proofs.
            rotation = rotation.copy(
                stage = "KEY_GENERATED",
                requestNonce = null,
                requestIssuedAtEpochMillis = null,
                requestExpiresAtEpochMillis = null,
                requestOldSignatureDerBase64Url = null,
                requestNewSignatureDerBase64Url = null
            )
            rotationJournal.save(rotation)
            return submitKeyRotationRequest(rotation, allowChallengeRefresh = false)
        }
        return rotation
    }

    private suspend fun completeApprovedKeyRotation(
        initial: PendingDeviceKeyRotation
    ): DeviceEnrollmentSnapshot {
        require(initial.hasRequestProof()) {
            "Journal rotasi belum memiliki dual-key proof. Identitas lama tetap dipertahankan."
        }
        var rotation = initial
        var attempt = 0
        while (attempt < 2) {
            if (!rotation.hasActivationProof()) {
                val prepared = post(
                    "device/key-rotation/prepare",
                    JSONObject()
                        .put("deviceId", rotation.newIdentity.deviceId)
                        .put("installationId", rotation.newIdentity.installationId)
                        .put("rotationId", rotation.rotationId)
                        .put("nonce", rotation.requestNonce)
                        .put("oldSignatureDerBase64Url", rotation.requestOldSignatureDerBase64Url)
                        .put("newSignatureDerBase64Url", rotation.requestNewSignatureDerBase64Url)
                )
                val activationNonce = prepared.getString("activationNonce")
                val issuedAt = prepared.getLong("activationIssuedAtEpochMillis")
                val serial = prepared.getString("credentialSerial")
                val credentialJws = prepared.getString("credentialJws")
                val merchantId = preferences.getString(KEY_MERCHANT_ID, "").orEmpty()
                val storeId = preferences.getString(KEY_STORE_ID, "").orEmpty()
                val role = preferences.getString(KEY_ROLE, "").orEmpty()
                val epoch = preferences.getLong(KEY_AUTHORITY_EPOCH, -1L)
                require(epoch >= 0L) { "Authority epoch lokal belum tersedia." }
                val claims = DeviceSignedTokenVerifier.verifyCredential(
                    jws = credentialJws,
                    issuerPublicJwk = BuildConfig.OCDE_ISSUER_PUBLIC_JWK,
                    expectedKeyId = BuildConfig.OCDE_ISSUER_KEY_ID,
                    expectedDeviceId = rotation.newIdentity.deviceId,
                    expectedInstallationId = rotation.newIdentity.installationId,
                    expectedKeyFingerprint = rotation.newIdentity.fingerprintSha256Hex,
                    expectedMerchantId = merchantId,
                    expectedStoreId = storeId,
                    expectedRole = role,
                    expectedAuthorityEpoch = epoch,
                    expectedChallengeId = rotation.rotationId,
                    expectedNonce = activationNonce,
                    challengeIssuedAtEpochMillis = issuedAt
                ) ?: throw IllegalStateException("Candidate credential tidak valid untuk kunci pengganti.")
                require(claims.serial == serial)
                require(prepared.getString("deviceKeySha256") == rotation.newIdentity.fingerprintSha256Hex)
                val message = EnrollmentProofMessages.keyRotationActivation(
                    rotation.newIdentity.deviceId,
                    rotation.newIdentity.installationId,
                    rotation.rotationId,
                    rotation.newIdentity.fingerprintSha256Hex,
                    serial,
                    activationNonce
                )
                val oldProof = keyStore.sign(rotation.oldKeyAlias, message.toByteArray(Charsets.UTF_8))
                val newProof = keyStore.sign(rotation.newIdentity.keyAlias, message.toByteArray(Charsets.UTF_8))
                rotation = rotation.copy(
                    stage = "ACTIVATION_PROVED",
                    activationNonce = activationNonce,
                    activationIssuedAtEpochMillis = issuedAt,
                    candidateCredentialJws = credentialJws,
                    activationOldSignatureDerBase64Url = encodeBase64Url(oldProof),
                    activationNewSignatureDerBase64Url = encodeBase64Url(newProof)
                )
                rotationJournal.save(rotation)
            }

            val activateBody = JSONObject()
                .put("deviceId", rotation.newIdentity.deviceId)
                .put("installationId", rotation.newIdentity.installationId)
                .put("rotationId", rotation.rotationId)
                .put("activationNonce", rotation.activationNonce)
                .put("oldSignatureDerBase64Url", rotation.activationOldSignatureDerBase64Url)
                .put("newSignatureDerBase64Url", rotation.activationNewSignatureDerBase64Url)
            val activated = try {
                try {
                    post("device/key-rotation/activate", activateBody)
                } catch (error: IOException) {
                    post("device/key-rotation/activate", activateBody)
                }
            } catch (error: EnrollmentApiException) {
                if (error.state == "ROTATION_CANDIDATE_EXPIRED" && attempt == 0) {
                    rotation = rotation.copy(
                        stage = "OWNER_APPROVED",
                        activationNonce = null,
                        activationIssuedAtEpochMillis = null,
                        candidateCredentialJws = null,
                        activationOldSignatureDerBase64Url = null,
                        activationNewSignatureDerBase64Url = null
                    )
                    rotationJournal.save(rotation)
                    attempt++
                    continue
                }
                throw error
            }

            val credentialJws = activated.getString("credentialJws")
            val challengeIssuedAt = activated.getLong("activationIssuedAtEpochMillis")
            val merchantId = preferences.getString(KEY_MERCHANT_ID, "").orEmpty()
            val storeId = preferences.getString(KEY_STORE_ID, "").orEmpty()
            val role = preferences.getString(KEY_ROLE, "").orEmpty()
            val epoch = preferences.getLong(KEY_AUTHORITY_EPOCH, -1L)
            val credential = DeviceSignedTokenVerifier.verifyCredential(
                jws = credentialJws,
                issuerPublicJwk = BuildConfig.OCDE_ISSUER_PUBLIC_JWK,
                expectedKeyId = BuildConfig.OCDE_ISSUER_KEY_ID,
                expectedDeviceId = rotation.newIdentity.deviceId,
                expectedInstallationId = rotation.newIdentity.installationId,
                expectedKeyFingerprint = rotation.newIdentity.fingerprintSha256Hex,
                expectedMerchantId = merchantId,
                expectedStoreId = storeId,
                expectedRole = role,
                expectedAuthorityEpoch = epoch,
                expectedChallengeId = rotation.rotationId,
                expectedNonce = rotation.activationNonce.orEmpty(),
                challengeIssuedAtEpochMillis = challengeIssuedAt
            ) ?: throw IllegalStateException("Credential hasil aktivasi tidak cocok dengan identitas baru.")
            require(activated.getString("credentialSerial") == credential.serial)
            require(activated.getString("deviceKeySha256") == rotation.newIdentity.fingerprintSha256Hex)

            val snapshotJws = activated.getString("trustSnapshotJws")
            val snapshotIssuedAt = activated.getLong("trustSnapshotIssuedAtEpochMillis")
            val snapshot = DeviceSignedTokenVerifier.verifyTrustSnapshot(
                jws = snapshotJws,
                issuerPublicJwk = BuildConfig.OCDE_ISSUER_PUBLIC_JWK,
                expectedKeyId = BuildConfig.OCDE_ISSUER_KEY_ID,
                expectedMerchantId = merchantId,
                expectedStoreId = storeId,
                expectedDeviceId = rotation.newIdentity.deviceId,
                expectedInstallationId = rotation.newIdentity.installationId,
                expectedChallengeId = rotation.rotationId,
                expectedNonce = rotation.activationNonce.orEmpty(),
                challengeIssuedAtEpochMillis = snapshotIssuedAt
            ) ?: throw IllegalStateException("Trust snapshot pasca-rotasi tidak valid.")
            val receipt = persistOnlineTrustSnapshot(snapshot, snapshotJws)
            val decision = DeviceTrustPolicy.authorizeHighRiskCommand(
                credential = credential,
                receipt = receipt,
                expectedMerchantId = merchantId,
                expectedStoreId = storeId,
                expectedDeviceId = rotation.newIdentity.deviceId,
                expectedInstallationId = rotation.newIdentity.installationId,
                expectedRole = role,
                expectedKeyFingerprint = rotation.newIdentity.fingerprintSha256Hex,
                requiredCapability = if (role == "INVENTORY_AUTHORITY") "WRITE_CANONICAL_STOCK" else "SUBMIT_STOCK_COMMAND",
                nowElapsedRealtimeMillis = SystemClock.elapsedRealtime()
            )
            check(decision == DeviceTrustDecision.ALLOW || decision == DeviceTrustDecision.CREDENTIAL_EXPIRED) {
                "Trust snapshot tidak mengizinkan identitas hasil rotasi: $decision"
            }

            val editor = preferences.edit()
                .remove(KEY_TRUST_BUNDLE)
                .putString(KEY_MESSAGE, "Rotasi kunci terkonfirmasi oleh issuer. Fingerprint baru telah aktif.")
                .putString(KEY_ROTATION_STATUS, "ACTIVATED")
            if (decision == DeviceTrustDecision.ALLOW) editor.putString(KEY_CREDENTIAL, credentialJws)
            else editor.remove(KEY_CREDENTIAL)
            check(editor.commit()) { "Hasil aktivasi belum dapat disimpan secara durable." }

            // Switch the durable local identity only after the server's atomic activation and
            // signed trust snapshot have been verified. Keep both Keystore keys until then.
            identityMetadataStore.save(rotation.newIdentity)
            keyStore.delete(rotation.oldKeyAlias)
            rotationJournal.clear()
            preferences.edit()
                .putString(KEY_STATUS, "APPROVED")
                .putString(KEY_MESSAGE, "Rotasi kunci selesai. Kunci lama telah dipensiunkan; credential baru terikat ke Android Keystore.")
                .commit()

            val newIdentity = EnrollmentIdentity(
                rotation.newIdentity.deviceId,
                rotation.newIdentity.installationId,
                rotation.newIdentity.keyAlias
            )
            if (decision == DeviceTrustDecision.CREDENTIAL_EXPIRED) {
                acquireCredential(newIdentity)
            }
            return readSnapshot()
        }
        throw IllegalStateException("Rotasi kunci belum dapat diselesaikan. Kunci lama tetap tersedia untuk pemulihan.")
    }

    private suspend fun discardPendingKeyRotation(rotation: PendingDeviceKeyRotation?) {
        if (rotation == null) return
        if (rotation.newIdentity.keyAlias != rotation.oldKeyAlias) {
            runCatching { keyStore.delete(rotation.newIdentity.keyAlias) }
        }
        rotationJournal.clear()
        preferences.edit().putString(KEY_ROTATION_STATUS, "DENIED_OR_EXPIRED").apply()
    }

    /**
     * Avoid minting a new serial on every status refresh. Renew only when the existing
     * credential is no longer authorized by the latest signed roster or enters its
     * bounded 24-hour renewal window.
     */
    private suspend fun ensureCredential(identity: EnrollmentIdentity) {
        val cached = readCachedCredential()
        val receipt = readTrustReceipt()
        val publicKey = keyStore.getExisting(identity.keyAlias)
        val nowElapsed = SystemClock.elapsedRealtime()
        val merchantId = preferences.getString(KEY_MERCHANT_ID, "").orEmpty()
        val storeId = preferences.getString(KEY_STORE_ID, "").orEmpty()
        val role = preferences.getString(KEY_ROLE, "").orEmpty()
        val decision = DeviceTrustPolicy.authorizeHighRiskCommand(
            credential = cached,
            receipt = receipt,
            expectedMerchantId = merchantId,
            expectedStoreId = storeId,
            expectedDeviceId = identity.deviceId,
            expectedInstallationId = identity.installationId,
            expectedRole = role,
            expectedKeyFingerprint = publicKey.fingerprintSha256Hex,
            requiredCapability = "READ_STOCK_PROJECTION",
            nowElapsedRealtimeMillis = nowElapsed
        )
        val renewalDue = if (receipt == null) {
            true
        } else {
            val ageMillis = nowElapsed - receipt.receivedElapsedRealtimeMillis
            if (ageMillis < 0L) {
                true
            } else {
                val trustedServerNow = receipt.snapshot.issuedAtEpochSeconds + ageMillis / 1000
                DeviceTrustPolicy.isCredentialRenewalDue(cached, trustedServerNow)
            }
        }
        if (decision == DeviceTrustDecision.ALLOW && !renewalDue) {
            saveMessage(
                "Credential aktif. Renewal dijadwalkan dalam 24 jam sebelum kedaluwarsa; " +
                    "serial aktif tidak dirotasi pada refresh status biasa."
            )
            return
        }
        acquireCredential(identity)
    }

    private suspend fun acquireCredential(identity: EnrollmentIdentity) {
        if (BuildConfig.OCDE_ISSUER_PUBLIC_JWK.isBlank()) {
            clearCredential()
            saveMessage(
                "Owner telah menyetujui perangkat, tetapi public key issuer OCDE belum dipin; credential tidak akan diaktifkan."
            )
            return
        }
        suspend fun createPendingIssuance(): PendingCredentialIssuance {
            val challenge = post(
                "device/challenge",
                JSONObject().put("deviceId", identity.deviceId).put("installationId", identity.installationId)
            )
            val challengeId = challenge.getString("challengeId")
            val nonce = challenge.getString("nonce")
            val issuedAt = challenge.getLong("issuedAtEpochMillis")
            val expiresAt = challenge.getLong("expiresAtEpochMillis")
            val proof = keyStore.sign(
                identity.keyAlias,
                EnrollmentProofMessages.credential(identity.deviceId, challengeId, nonce)
                    .toByteArray(Charsets.UTF_8)
            )
            return PendingCredentialIssuance(
                deviceId = identity.deviceId,
                installationId = identity.installationId,
                challengeId = challengeId,
                nonce = nonce,
                issuedAtEpochMillis = issuedAt,
                expiresAtEpochMillis = expiresAt,
                signatureDerBase64Url = encodeBase64Url(proof)
            ).also { issuanceJournal.save(it) }
        }

        val storedIssuance = issuanceJournal.read()
        var pending = if (storedIssuance == null) {
            createPendingIssuance()
        } else if (
            storedIssuance.deviceId == identity.deviceId &&
            storedIssuance.installationId == identity.installationId
        ) {
            storedIssuance
        } else {
            issuanceJournal.clear()
            createPendingIssuance()
        }

        fun requestFor(value: PendingCredentialIssuance) = JSONObject()
            .put("deviceId", value.deviceId)
            .put("installationId", value.installationId)
            .put("challengeId", value.challengeId)
            .put("nonce", value.nonce)
            .put("signatureDerBase64Url", value.signatureDerBase64Url)

        suspend fun submit(value: PendingCredentialIssuance): JSONObject {
            val request = requestFor(value)
            return try {
                post("device/credential", request)
            } catch (error: IOException) {
                // A timed-out response may follow a successful server commit. Keep the exact
                // nonce and proof and retry the same idempotency key, never a new challenge.
                post("device/credential", request)
            }
        }

        // This record survives process death between server commit and local credential commit.
        // A consumed challenge returns the exact current JWS even after its original 2-minute TTL.
        val response = try {
            submit(pending)
        } catch (error: EnrollmentApiException) {
            if (error.state !in setOf("CHALLENGE_EXPIRED", "ISSUANCE_RETRY_UNAVAILABLE")) throw error
            issuanceJournal.clear()
            pending = createPendingIssuance()
            submit(pending)
        }
        val challengeId = pending.challengeId
        val nonce = pending.nonce
        val challengeIssuedAt = pending.issuedAtEpochMillis
        val credentialJws = response.getString("credentialJws")
        val publicKey = keyStore.getExisting(identity.keyAlias)
        val keyFingerprint = publicKey.fingerprintSha256Hex
        val merchantId = preferences.getString(KEY_MERCHANT_ID, "").orEmpty()
        val storeId = preferences.getString(KEY_STORE_ID, "").orEmpty()
        val role = preferences.getString(KEY_ROLE, "").orEmpty()
        val authorityEpoch = preferences.getLong(KEY_AUTHORITY_EPOCH, -1L)
        require(authorityEpoch >= 0L) { "Authority epoch belum tersedia dari control plane." }
        val credential = DeviceSignedTokenVerifier.verifyCredential(
            jws = credentialJws,
            issuerPublicJwk = BuildConfig.OCDE_ISSUER_PUBLIC_JWK,
            expectedKeyId = BuildConfig.OCDE_ISSUER_KEY_ID,
            expectedDeviceId = identity.deviceId,
            expectedInstallationId = identity.installationId,
            expectedKeyFingerprint = keyFingerprint,
            expectedMerchantId = merchantId,
            expectedStoreId = storeId,
            expectedRole = role,
            expectedAuthorityEpoch = authorityEpoch,
            expectedChallengeId = challengeId,
            expectedNonce = nonce,
            challengeIssuedAtEpochMillis = challengeIssuedAt
        ) ?: throw IllegalStateException(
            "Credential issuer, signature, serial, validity, role, capabilities, scope, or Keystore binding is invalid."
        )
        require(response.getString("credentialSerial") == credential.serial)
        require(response.getLong("credentialVersion") == credential.credentialVersion)
        require(response.getString("deviceKeySha256") == keyFingerprint)

        val snapshotJws = response.optString("trustSnapshotJws", "")
        require(snapshotJws.isNotBlank()) { "Control plane tidak mengirim trust snapshot setelah rotasi credential." }
        val snapshot = DeviceSignedTokenVerifier.verifyTrustSnapshot(
            jws = snapshotJws,
            issuerPublicJwk = BuildConfig.OCDE_ISSUER_PUBLIC_JWK,
            expectedKeyId = BuildConfig.OCDE_ISSUER_KEY_ID,
            expectedMerchantId = merchantId,
            expectedStoreId = storeId,
            expectedDeviceId = identity.deviceId,
            expectedInstallationId = identity.installationId,
            expectedChallengeId = challengeId,
            expectedNonce = nonce,
            challengeIssuedAtEpochMillis = challengeIssuedAt
        ) ?: throw IllegalStateException("Trust snapshot credential tidak dapat diverifikasi.")
        val receipt = persistOnlineTrustSnapshot(snapshot, snapshotJws)
        val decision = DeviceTrustPolicy.authorizeHighRiskCommand(
            credential = credential,
            receipt = receipt,
            expectedMerchantId = merchantId,
            expectedStoreId = storeId,
            expectedDeviceId = identity.deviceId,
            expectedInstallationId = identity.installationId,
            expectedRole = role,
            expectedKeyFingerprint = keyFingerprint,
            requiredCapability = if (role == "INVENTORY_AUTHORITY") "WRITE_CANONICAL_STOCK" else "SUBMIT_STOCK_COMMAND",
            nowElapsedRealtimeMillis = SystemClock.elapsedRealtime()
        )
        check(decision == DeviceTrustDecision.ALLOW) {
            "Credential ditolak oleh signed trust snapshot: $decision"
        }
        check(preferences.edit()
            .putString(KEY_CREDENTIAL, credentialJws)
            .remove(KEY_TRUST_BUNDLE)
            .putString(KEY_MESSAGE, "Credential ES256 diverifikasi. Serial " + credential.serial.take(8) +
                "…; trust version " + snapshot.trustVersion + ".")
            .commit()) { "Credential terverifikasi tetapi belum dapat disimpan secara durable." }
        issuanceJournal.clear()
    }

    /**
     * Must be called by any future local stock-command path immediately before applying a
     * high-risk command. This deliberately re-reads the Keystore public key to bind the
     * signed credential to the live installation identity.
     */
    suspend fun authorizeHighRiskCommand(requiredCapability: String): DeviceTrustDecision =
        withContext(Dispatchers.IO) {
            try {
                if (!restoreDurableTrustSnapshot()) {
                    return@withContext DeviceTrustDecision.TRUST_SNAPSHOT_MISSING
                }
                val identity = readIdentity() ?: return@withContext DeviceTrustDecision.CREDENTIAL_MISSING
                val publicKey = keyStore.getExisting(identity.keyAlias)
                val fingerprint = publicKey.fingerprintSha256Hex
                DeviceTrustPolicy.authorizeHighRiskCommand(
                    credential = readCachedCredential(),
                    receipt = readTrustReceipt(),
                    expectedMerchantId = preferences.getString(KEY_MERCHANT_ID, "").orEmpty(),
                    expectedStoreId = preferences.getString(KEY_STORE_ID, "").orEmpty(),
                    expectedDeviceId = identity.deviceId,
                    expectedInstallationId = identity.installationId,
                    expectedRole = preferences.getString(KEY_ROLE, "").orEmpty(),
                    expectedKeyFingerprint = fingerprint,
                    requiredCapability = requiredCapability,
                    nowElapsedRealtimeMillis = SystemClock.elapsedRealtime()
                )
            } catch (error: DeviceKeyException) {
                stateForDeviceKeyError(error, preserveApproved = true)
                DeviceTrustDecision.INVALID_TRUST_STATE
            } catch (_: Exception) {
                DeviceTrustDecision.INVALID_TRUST_STATE
            }
        }

    private fun readCachedCredential(): DeviceCredentialClaims? {
        if (BuildConfig.OCDE_ISSUER_PUBLIC_JWK.isBlank()) return null
        val jws = preferences.getString(KEY_CREDENTIAL, null) ?: return null
        return DeviceSignedTokenVerifier.verifyCachedCredential(
            jws = jws,
            issuerPublicJwk = BuildConfig.OCDE_ISSUER_PUBLIC_JWK,
            expectedKeyId = BuildConfig.OCDE_ISSUER_KEY_ID
        )
    }

    private fun readTrustReceipt(): DeviceTrustReceipt? {
        if (BuildConfig.OCDE_ISSUER_PUBLIC_JWK.isBlank()) return null
        val jws = preferences.getString(KEY_TRUST_SNAPSHOT, null) ?: return null
        val snapshot = DeviceSignedTokenVerifier.verifyCachedTrustSnapshot(
            jws = jws,
            issuerPublicJwk = BuildConfig.OCDE_ISSUER_PUBLIC_JWK,
            expectedKeyId = BuildConfig.OCDE_ISSUER_KEY_ID
        ) ?: return null
        val receivedAt = preferences.getLong(KEY_TRUST_RECEIVED_ELAPSED, -1L)
        if (receivedAt < 0) return null
        val receivedBootCount = preferences.getInt(KEY_TRUST_RECEIVED_BOOT_COUNT, -1)
        val currentBootCount = currentBootCount()
        val anchoredElapsed = if (receivedBootCount >= 0 && receivedBootCount == currentBootCount) {
            receivedAt
        } else {
            // elapsedRealtime resets after a physical reboot. A mismatched or unavailable
            // boot counter preserves the signed roster for recovery-only transport, while
            // forcing freshness() to fail closed until an HTTPS snapshot re-anchors it.
            DeviceTrustPolicy.RECOVERY_ONLY_RECEIPT_ELAPSED_MILLIS
        }
        return DeviceTrustReceipt(snapshot, anchoredElapsed)
    }

    private suspend fun persistOnlineTrustSnapshot(
        snapshot: DeviceTrustSnapshot,
        signedJws: String
    ): DeviceTrustReceipt {
        val current = readTrustReceipt()
        val receivedBootCount = currentBootCount()
        if (receivedBootCount < 0) {
            throw IllegalStateException("Boot counter is unavailable; trust freshness cannot be anchored safely.")
        }
        val receivedAt = SystemClock.elapsedRealtime()
        val receipt = DeviceTrustPolicy.applyOnlineSnapshot(current, snapshot, receivedAt)
            ?: throw IllegalStateException("Trust version atau authority epoch mengalami rollback.")
        val persisted = try {
            replayRepository.persistOnlineTrustSnapshot(
                snapshot = snapshot,
                signedJws = signedJws,
                receivedElapsedRealtimeMillis = receivedAt,
                receivedBootCount = receivedBootCount
            )
        } catch (error: Exception) {
            clearCredential()
            clearTrustSnapshot()
            throw IllegalStateException(
                "Trust snapshot tidak dapat dipersist ke Room; cache otorisasi lama dihapus.",
                error
            )
        }
        if (!persisted) {
            clearCredential()
            clearTrustSnapshot()
            throw IllegalStateException(
                "Trust snapshot ditolak oleh persistensi Room; cache otorisasi lama dihapus."
            )
        }
        preferences.edit()
            .putString(KEY_TRUST_SNAPSHOT, signedJws)
            .putLong(KEY_TRUST_RECEIVED_ELAPSED, receipt.receivedElapsedRealtimeMillis)
            .putInt(KEY_TRUST_RECEIVED_BOOT_COUNT, receivedBootCount)
            .remove(KEY_TRUST_BUNDLE)
            .apply()
        return receipt
    }

    /**
     * Room is the authoritative durable trust source. SharedPreferences is only a
     * non-authoritative cache and must never be used for high-risk authorization when
     * the corresponding signed snapshot cannot be restored from Room.
     */
    suspend fun restoreDurableTrustSnapshot(): Boolean = withContext(Dispatchers.IO) {
        if (BuildConfig.OCDE_ISSUER_PUBLIC_JWK.isBlank()) {
            clearCachedTrustAndCredential()
            return@withContext false
        }
        val merchantId = preferences.getString(KEY_MERCHANT_ID, "").orEmpty()
        val storeId = preferences.getString(KEY_STORE_ID, "").orEmpty()
        if (merchantId.isBlank() || storeId.isBlank()) {
            clearCachedTrustAndCredential()
            return@withContext false
        }
        val stored = try {
            replayRepository.loadTrustSnapshot(merchantId, storeId)
        } catch (error: Exception) {
            clearCachedTrustAndCredential()
            Log.e("DeviceEnrollmentManager", "Durable trust snapshot could not be read from Room; cached authorization was cleared.", error)
            return@withContext false
        }
        if (stored == null) {
            clearCachedTrustAndCredential()
            return@withContext false
        }
        val snapshot = DeviceSignedTokenVerifier.verifyCachedTrustSnapshot(
            jws = stored.signedJws,
            issuerPublicJwk = BuildConfig.OCDE_ISSUER_PUBLIC_JWK,
            expectedKeyId = BuildConfig.OCDE_ISSUER_KEY_ID
        )
        if (snapshot == null ||
            snapshot.snapshotId != stored.snapshotId ||
            snapshot.merchantId != stored.merchantId ||
            snapshot.storeId != stored.storeId ||
            snapshot.trustVersion != stored.trustVersion ||
            snapshot.authorityEpoch != stored.authorityEpoch ||
            snapshot.issuedAtEpochSeconds != stored.issuedAtEpochSeconds ||
            snapshot.notBeforeEpochSeconds != stored.notBeforeEpochSeconds ||
            snapshot.expiresAtEpochSeconds != stored.expiresAtEpochSeconds ||
            stored.receivedElapsedRealtimeMillis < 0L ||
            stored.receivedBootCount < -1 ||
            stored.receivedAtEpochMillis < 1L
        ) {
            clearCachedTrustAndCredential()
            return@withContext false
        }
        preferences.edit()
            .putString(KEY_TRUST_SNAPSHOT, stored.signedJws)
            .putLong(KEY_TRUST_RECEIVED_ELAPSED, stored.receivedElapsedRealtimeMillis)
            .putInt(KEY_TRUST_RECEIVED_BOOT_COUNT, stored.receivedBootCount)
            .apply()
        true
    }

    private fun clearCachedTrustAndCredential() {
        clearCredential()
        clearTrustSnapshot()
    }

    suspend fun localTransportIdentity(): LocalTransportIdentity? = withContext(Dispatchers.IO) {
        if (!restoreDurableTrustSnapshot()) return@withContext null
        if (preferences.getString(KEY_STATUS, "") !in setOf("APPROVED", "SUSPENDED")) {
            return@withContext null
        }
        val identity = readIdentity() ?: return@withContext null
        val receipt = readTrustReceipt() ?: return@withContext null
        val publicKey = keyStore.getExisting(identity.keyAlias)
        val fingerprint = publicKey.fingerprintSha256Hex
        val selfEntry = receipt.snapshot.entries.singleOrNull {
            it.deviceId == identity.deviceId && it.installationId == identity.installationId
        } ?: return@withContext null
        if (selfEntry.status !in setOf("APPROVED", "SUSPENDED") ||
            selfEntry.keyFingerprint != fingerprint ||
            !DeviceTrustPolicy.isTrustedTransportPeer(
                receipt = receipt,
                peerDeviceId = identity.deviceId,
                peerInstallationId = identity.installationId,
                peerFingerprint = fingerprint,
                nowElapsedRealtimeMillis = SystemClock.elapsedRealtime()
            )
        ) return@withContext null
        val signedJws = preferences.getString(KEY_TRUST_SNAPSHOT, null)
            ?: return@withContext null
        LocalTransportIdentity(
            deviceId = identity.deviceId,
            installationId = identity.installationId,
            merchantId = receipt.snapshot.merchantId,
            storeId = receipt.snapshot.storeId,
            role = selfEntry.role,
            keyAlias = identity.keyAlias,
            publicKeySpkiBase64Url = publicKey.publicKeySpkiBase64Url,
            keyFingerprintSha256Hex = fingerprint,
            trustSnapshotJws = signedJws,
            trustSnapshot = receipt.snapshot,
            receivedElapsedRealtimeMillis = receipt.receivedElapsedRealtimeMillis
        )
    }

    suspend fun currentTrustSnapshotJws(): String? = withContext(Dispatchers.IO) {
        if (!restoreDurableTrustSnapshot()) return@withContext null
        preferences.getString(KEY_TRUST_SNAPSHOT, null)
    }

    /**
     * Apply a relayed issuer-signed trust snapshot only after the TLS layer has mapped its peer
     * certificate to this exact previously enrolled device/install/fingerprint tuple.
     * Room persists the inbox receipt, sequence cursor and signed JWS atomically before success.
     */
    suspend fun acceptRelayedTrustSnapshot(
        senderDeviceId: String,
        senderInstallationId: String,
        senderKeyFingerprint: String,
        signedJws: String,
        expectedSnapshotId: String,
        expectedAuthorityDeviceId: String,
        expectedAuthorityEpoch: Long,
        expectedSnapshotIssuedAtEpochSeconds: Long,
        messageId: String,
        sequenceNumber: Long,
        nonce: String,
        expiresAtEpochSeconds: Long
    ): DurableReplayResult = withContext(Dispatchers.IO) {
        if (!restoreDurableTrustSnapshot()) {
            return@withContext DurableReplayResult(DurableReplayDecision.STALE_TRUST)
        }
        val incoming = DeviceSignedTokenVerifier.verifyCachedTrustSnapshot(
            jws = signedJws,
            issuerPublicJwk = BuildConfig.OCDE_ISSUER_PUBLIC_JWK,
            expectedKeyId = BuildConfig.OCDE_ISSUER_KEY_ID
        ) ?: return@withContext DurableReplayResult(DurableReplayDecision.INVALID_ENVELOPE)
        if (incoming.snapshotId != expectedSnapshotId ||
            incoming.authorityDeviceId != expectedAuthorityDeviceId ||
            incoming.authorityEpoch != expectedAuthorityEpoch ||
            incoming.issuedAtEpochSeconds != expectedSnapshotIssuedAtEpochSeconds
        ) return@withContext DurableReplayResult(DurableReplayDecision.INVALID_ENVELOPE)
        val current = readTrustReceipt()
            ?: return@withContext DurableReplayResult(DurableReplayDecision.STALE_TRUST)
        val localIdentity = readIdentity()
            ?: return@withContext DurableReplayResult(DurableReplayDecision.WRONG_SCOPE)
        val localDeviceId = localIdentity.deviceId
        val accepted = DeviceTrustPolicy.acceptRelayedSnapshot(
            current = current,
            incoming = incoming,
            senderDeviceId = senderDeviceId,
            senderInstallationId = senderInstallationId,
            senderKeyFingerprint = senderKeyFingerprint,
            nowElapsedRealtimeMillis = SystemClock.elapsedRealtime()
        ) ?: return@withContext DurableReplayResult(DurableReplayDecision.STALE_TRUST)
        val receivedBootCount = if (
            accepted.receivedElapsedRealtimeMillis ==
            DeviceTrustPolicy.RECOVERY_ONLY_RECEIPT_ELAPSED_MILLIS
        ) -1 else currentBootCount()
        if (receivedBootCount < -1) {
            return@withContext DurableReplayResult(DurableReplayDecision.INVALID_ENVELOPE)
        }

        val nowEpochSeconds = current.snapshot.issuedAtEpochSeconds +
            ((SystemClock.elapsedRealtime() - current.receivedElapsedRealtimeMillis).coerceAtLeast(0L) / 1000L)
        val envelope = DurableMessageEnvelope(
            messageId = messageId,
            idempotencyKey = incoming.snapshotId,
            requestSha256 = sha256Hex(signedJws),
            messageType = "TRUST_SNAPSHOT",
            senderDeviceId = senderDeviceId,
            senderInstallationId = senderInstallationId,
            senderKeyFingerprint = senderKeyFingerprint,
            recipientDeviceId = localDeviceId,
            sequenceNumber = sequenceNumber,
            nonce = nonce,
            expiresAtEpochSeconds = expiresAtEpochSeconds
        )
        val result = replayRepository.acceptRelayedTrustSnapshot(
            snapshot = incoming,
            signedJws = signedJws,
            priorSnapshotId = current.snapshot.snapshotId,
            envelope = envelope,
            receivedElapsedRealtimeMillis = accepted.receivedElapsedRealtimeMillis,
            receivedBootCount = receivedBootCount,
            nowEpochSeconds = nowEpochSeconds,
            nowEpochMillis = System.currentTimeMillis()
        )
        when (result.decision) {
            DurableReplayDecision.ACCEPTED -> {
                persistRelayedState(
                    incoming, signedJws, accepted.receivedElapsedRealtimeMillis, receivedBootCount
                )
            }
            DurableReplayDecision.DUPLICATE -> {
                restoreDurableTrustSnapshot()
            }
            else -> Unit
        }
        result
    }

    private suspend fun persistRelayedState(
        snapshot: DeviceTrustSnapshot,
        signedJws: String,
        receivedElapsedRealtimeMillis: Long,
        receivedBootCount: Int
    ) {
        val self = runCatching { readIdentity() }.getOrNull() ?: return
        val entry = snapshot.entries.singleOrNull {
            it.deviceId == self.deviceId && it.installationId == self.installationId
        }
        preferences.edit()
            .putString(KEY_TRUST_SNAPSHOT, signedJws)
            .putLong(KEY_TRUST_RECEIVED_ELAPSED, receivedElapsedRealtimeMillis)
            .putInt(KEY_TRUST_RECEIVED_BOOT_COUNT, receivedBootCount)
            .apply()
        if (entry == null || entry.status != "APPROVED") {
            clearCredential()
            val status = entry?.status ?: "REVOKED"
            preferences.edit()
                .putString(KEY_STATUS, status)
                .putString(KEY_MESSAGE, "Status terminal berubah melalui trust snapshot issuer: $status.")
                .apply()
            return
        }
        val priorRole = preferences.getString(KEY_ROLE, "").orEmpty()
        preferences.edit()
            .putString(KEY_ROLE, entry.role)
            .putLong(KEY_AUTHORITY_EPOCH, entry.authorityEpoch)
            .apply()
        if (priorRole != entry.role) {
            clearCredential()
            saveMessage("Role terminal berubah melalui handover Owner. Credential baru wajib diverifikasi sebelum menerima perintah stok.")
        }
    }

    private fun cachedCredentialMatches(
        snapshot: DeviceTrustSnapshot,
        identity: EnrollmentIdentity
    ): Boolean {
        val credential = readCachedCredential() ?: return false
        val entry = snapshot.entries.singleOrNull {
            it.deviceId == identity.deviceId && it.installationId == identity.installationId
        } ?: return false
        return entry.status == "APPROVED" &&
            entry.role == credential.role &&
            entry.credentialSerial == credential.serial &&
            entry.credentialVersion == credential.credentialVersion &&
            entry.authorityEpoch == credential.authorityEpoch &&
            credential.deviceId == identity.deviceId &&
            credential.installationId == identity.installationId &&
            credential.merchantId == snapshot.merchantId &&
            credential.storeId == snapshot.storeId &&
            credential.expiresAtEpochSeconds - snapshot.issuedAtEpochSeconds > 60 * 60
    }

    private fun clearTrustSnapshot() {
        preferences.edit()
            .remove(KEY_TRUST_SNAPSHOT)
            .remove(KEY_TRUST_RECEIVED_ELAPSED)
            .remove(KEY_TRUST_RECEIVED_BOOT_COUNT)
            .remove(KEY_TRUST_BUNDLE)
            .apply()
    }

    private suspend fun ensureIdentityAndKey(): EnrollmentIdentity {
        val existing = readIdentity()
        if (existing != null) return existing
        if (hasEnrollmentBinding()) {
            throw DeviceKeyException(
                DeviceKeyFailureReason.KEY_MISSING,
                "Identitas terminal terdaftar tidak lagi memiliki metadata kunci."
            )
        }

        val deviceId = UUID.randomUUID().toString().replace("-", "")
        val installationId = UUID.randomUUID().toString().replace("-", "")
        val alias = "berkahpos-$deviceId"
        val publicKey = keyStore.create(alias)
        val metadata = DeviceIdentityMetadata.from(deviceId, installationId, publicKey)
        try {
            identityMetadataStore.save(metadata)
        } catch (error: Exception) {
            runCatching { keyStore.delete(alias) }
            throw error
        }
        return EnrollmentIdentity(deviceId, installationId, alias)
    }

    /**
     * Reads DataStore metadata and verifies it against the live Keystore public key.
     * Legacy SharedPreferences identity fields are migrated only if the original key exists.
     */
    private suspend fun readIdentity(): EnrollmentIdentity? {
        val stored = identityMetadataStore.read()
        if (stored != null) {
            val publicKey = keyStore.getExisting(stored.keyAlias)
            if (!stored.matches(publicKey)) {
                throw DeviceKeyException(
                    DeviceKeyFailureReason.KEY_MISMATCH,
                    "Public key Android Keystore tidak cocok dengan metadata identitas instalasi."
                )
            }
            return EnrollmentIdentity(stored.deviceId, stored.installationId, stored.keyAlias)
        }

        val legacyDeviceId = preferences.getString(KEY_DEVICE_ID, null)
        val legacyInstallationId = preferences.getString(KEY_INSTALLATION_ID, null)
        val legacyAlias = preferences.getString(KEY_KEY_ALIAS, null)
        val legacyValues = listOf(legacyDeviceId, legacyInstallationId, legacyAlias)
        if (legacyValues.all { it.isNullOrBlank() }) return null
        if (legacyValues.any { it.isNullOrBlank() }) {
            throw DeviceKeyException(
                DeviceKeyFailureReason.METADATA_CORRUPTED,
                "Metadata identitas terminal versi lama tidak lengkap."
            )
        }

        val publicKey = keyStore.getExisting(legacyAlias!!)
        val metadata = try {
            DeviceIdentityMetadata.from(legacyDeviceId!!, legacyInstallationId!!, publicKey)
        } catch (error: Exception) {
            throw DeviceKeyException(
                DeviceKeyFailureReason.METADATA_CORRUPTED,
                "Metadata identitas terminal versi lama tidak valid.",
                error
            )
        }
        identityMetadataStore.save(metadata)
        preferences.edit()
            .remove(KEY_DEVICE_ID)
            .remove(KEY_INSTALLATION_ID)
            .remove(KEY_KEY_ALIAS)
            .apply()
        return EnrollmentIdentity(legacyDeviceId, legacyInstallationId, legacyAlias)
    }

    private fun hasEnrollmentBinding(): Boolean {
        val snapshot = readSnapshot()
        return snapshot.status in setOf("PENDING_APPROVAL", "APPROVED", "SUSPENDED") ||
            snapshot.credentialActive
    }

    private fun stateForDeviceKeyError(
        error: DeviceKeyException,
        preserveApproved: Boolean = false
    ): DeviceEnrollmentSnapshot = when (error.reason) {
        DeviceKeyFailureReason.KEY_MISSING,
        DeviceKeyFailureReason.KEY_INVALIDATED,
        DeviceKeyFailureReason.KEY_MISMATCH,
        DeviceKeyFailureReason.METADATA_CORRUPTED -> markKeyLost(error)
        else -> {
            val state = if (preserveApproved && readSnapshot().status == "APPROVED") {
                "APPROVED"
            } else {
                "RETRY_REQUIRED"
            }
            setMessage(state, error.message)
        }
    }

    private fun markKeyLost(error: DeviceKeyException? = null): DeviceEnrollmentSnapshot {
        clearCredential()
        val detail = when (error?.reason) {
            DeviceKeyFailureReason.KEY_INVALIDATED -> "Kunci keamanan perangkat sudah tidak berlaku."
            DeviceKeyFailureReason.KEY_MISMATCH -> "Public key tidak cocok dengan identitas instalasi tersimpan."
            DeviceKeyFailureReason.KEY_MISSING -> "Kunci privat instalasi tidak ditemukan."
            DeviceKeyFailureReason.METADATA_CORRUPTED -> "Metadata identitas instalasi tidak lengkap atau rusak."
            else -> "Kunci identitas instalasi tidak dapat diverifikasi."
        }
        return setMessage(
            "KEY_LOST",
            "$detail Terminal harus didaftarkan ulang. Data POS lokal tidak dihapus."
        )
    }

    private fun clearCredential() {
        preferences.edit()
            .remove(KEY_CREDENTIAL)
            .remove(KEY_TRUST_BUNDLE)
            .apply()
    }

    private suspend fun clearIdentityAndCredential() {
        issuanceJournal.clear()
        val storedAlias = identityMetadataStore.clearAndReturnAlias()
        val legacyAlias = preferences.getString(KEY_KEY_ALIAS, null)
        listOfNotNull(storedAlias, legacyAlias).distinct().forEach { alias ->
            runCatching { keyStore.delete(alias) }
        }
        preferences.edit()
            .remove(KEY_DEVICE_ID).remove(KEY_INSTALLATION_ID).remove(KEY_KEY_ALIAS)
            .remove(KEY_CREDENTIAL).remove(KEY_TRUST_BUNDLE)
            .remove(KEY_TRUST_SNAPSHOT).remove(KEY_TRUST_RECEIVED_ELAPSED).remove(KEY_AUTHORITY_EPOCH)
            .remove(KEY_LABEL).remove(KEY_ROLE).remove(KEY_MERCHANT_ID).remove(KEY_STORE_ID)
            .remove(KEY_ROTATION_STATUS)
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
            .putLong(KEY_AUTHORITY_EPOCH, payload.optLong("authorityEpoch", preferences.getLong(KEY_AUTHORITY_EPOCH, -1L)))
            .putString(KEY_ROTATION_STATUS, payload.optString("keyRotationStatus", preferences.getString(KEY_ROTATION_STATUS, "").orEmpty()))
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
            apiError?.state == "SUSPENDED" -> "SUSPENDED"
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

    private fun currentBootCount(): Int =
        Settings.Global.getInt(appContext.contentResolver, Settings.Global.BOOT_COUNT, -1)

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
        private const val MAX_RESPONSE_BYTES = 256 * 1024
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
        private const val KEY_TRUST_BUNDLE = "trust_bundle_legacy"
        private const val KEY_TRUST_SNAPSHOT = "trust_snapshot_jws"
        private const val KEY_TRUST_RECEIVED_ELAPSED = "trust_received_elapsed_realtime"
        private const val KEY_TRUST_RECEIVED_BOOT_COUNT = "trust_received_boot_count"
        private const val KEY_AUTHORITY_EPOCH = "authority_epoch"
        private const val KEY_ROTATION_STATUS = "key_rotation_status"

        private fun encodeBase64Url(value: ByteArray): String =
            Base64.encodeToString(value, Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING)

        private fun sha256Base64Url(value: String): String =
            encodeBase64Url(MessageDigest.getInstance("SHA-256").digest(value.toByteArray(Charsets.UTF_8)))

        private fun sha256Hex(value: String): String =
            MessageDigest.getInstance("SHA-256").digest(value.toByteArray(Charsets.UTF_8))
                .joinToString("") { "%02x".format(it.toInt() and 0xff) }

    }
}
