package id.berkahtigaputeri.basicpos.data.multiterminal

import android.util.Base64
import id.berkahtigaputeri.basicpos.domain.multiterminal.DeviceCredentialClaims
import id.berkahtigaputeri.basicpos.domain.multiterminal.DeviceTrustEntry
import id.berkahtigaputeri.basicpos.domain.multiterminal.DeviceRevocationStatement
import id.berkahtigaputeri.basicpos.domain.multiterminal.DeviceTrustPolicy
import id.berkahtigaputeri.basicpos.domain.multiterminal.DeviceTrustSnapshot
import org.json.JSONObject
import java.math.BigInteger
import java.security.AlgorithmParameters
import java.security.KeyFactory
import java.security.MessageDigest
import java.security.Signature
import java.security.spec.ECGenParameterSpec
import java.security.spec.ECParameterSpec
import java.security.spec.ECPoint
import java.security.spec.ECPublicKeySpec

/**
 * Verifies issuer-signed application credentials and revocation snapshots.
 * This is not X.509 or TLS client authentication; it is a scoped ES256 JWS protocol.
 */
internal object DeviceSignedTokenVerifier {
    private const val MAX_TOKEN_LENGTH = 64 * 1024
    private val serialPattern = Regex("[A-Za-z0-9_-]{32,64}")

    fun verifyCredential(
        jws: String,
        issuerPublicJwk: String,
        expectedKeyId: String,
        expectedDeviceId: String,
        expectedInstallationId: String,
        expectedKeyFingerprint: String,
        expectedMerchantId: String,
        expectedStoreId: String,
        expectedRole: String,
        expectedAuthorityEpoch: Long,
        expectedChallengeId: String,
        expectedNonce: String,
        challengeIssuedAtEpochMillis: Long
    ): DeviceCredentialClaims? = runCatching {
        val claims = verifiedClaims(jws, issuerPublicJwk, expectedKeyId, "JWT")
        val issuedAt = claims.getLong("iat")
        val notBefore = claims.getLong("nbf")
        val expiresAt = claims.getLong("exp")
        val expectedNonceHash = sha256Base64Url(expectedNonce)
        val capabilities = stringSet(claims.getJSONArray("capabilities"))
        require(claims.getString("iss") == DeviceTrustPolicy.EXPECTED_ISSUER)
        require(claims.getString("aud") == DeviceTrustPolicy.CREDENTIAL_AUDIENCE)
        require(claims.getString("sub") == expectedDeviceId)
        require(serialPattern.matches(claims.getString("jti")))
        require(claims.getString("merchant_id") == expectedMerchantId)
        require(claims.getString("store_id") == expectedStoreId)
        require(claims.getString("installation_id") == expectedInstallationId)
        require(claims.getString("device_role") == expectedRole)
        require(claims.getString("device_key_sha256") == expectedKeyFingerprint)
        require(claims.getLong("authority_epoch") == expectedAuthorityEpoch)
        require(claims.getLong("credential_version") >= 1)
        require(claims.getInt("protocol_version") == 1)
        require(claims.getString("challenge_id") == expectedChallengeId)
        require(constantTimeEqual(claims.getString("challenge_nonce_sha256"), expectedNonceHash))
        require(issuedAt in ((challengeIssuedAtEpochMillis / 1000) - 120)..((challengeIssuedAtEpochMillis / 1000) + 120))
        require(notBefore <= issuedAt + 30 && notBefore >= issuedAt - 30)
        require(expiresAt > issuedAt && expiresAt - issuedAt == DeviceTrustPolicy.MAX_CREDENTIAL_LIFETIME_SECONDS)
        require(capabilities == expectedCapabilities(expectedRole))
        DeviceCredentialClaims(
            issuer = claims.getString("iss"),
            audience = claims.getString("aud"),
            deviceId = claims.getString("sub"),
            serial = claims.getString("jti"),
            merchantId = claims.getString("merchant_id"),
            storeId = claims.getString("store_id"),
            installationId = claims.getString("installation_id"),
            role = claims.getString("device_role"),
            capabilities = capabilities,
            authorityEpoch = claims.getLong("authority_epoch"),
            keyFingerprint = claims.getString("device_key_sha256"),
            credentialVersion = claims.getLong("credential_version"),
            issuedAtEpochSeconds = issuedAt,
            notBeforeEpochSeconds = notBefore,
            expiresAtEpochSeconds = expiresAt
        )
    }.getOrNull()

    fun verifyCachedCredential(
        jws: String,
        issuerPublicJwk: String,
        expectedKeyId: String
    ): DeviceCredentialClaims? = runCatching {
        val claims = verifiedClaims(jws, issuerPublicJwk, expectedKeyId, "JWT")
        val role = claims.getString("device_role")
        val capabilities = stringSet(claims.getJSONArray("capabilities"))
        require(capabilities == expectedCapabilities(role))
        val issuedAt = claims.getLong("iat")
        val notBefore = claims.getLong("nbf")
        val expiresAt = claims.getLong("exp")
        require(claims.getString("iss") == DeviceTrustPolicy.EXPECTED_ISSUER)
        require(claims.getString("aud") == DeviceTrustPolicy.CREDENTIAL_AUDIENCE)
        require(serialPattern.matches(claims.getString("jti")))
        require(claims.getInt("protocol_version") == 1)
        require(claims.getLong("authority_epoch") >= 0)
        require(claims.getLong("credential_version") >= 1)
        require(notBefore <= issuedAt + 30 && notBefore >= issuedAt - 30)
        require(expiresAt > issuedAt && expiresAt - issuedAt == DeviceTrustPolicy.MAX_CREDENTIAL_LIFETIME_SECONDS)
        DeviceCredentialClaims(
            issuer = claims.getString("iss"),
            audience = claims.getString("aud"),
            deviceId = claims.getString("sub"),
            serial = claims.getString("jti"),
            merchantId = claims.getString("merchant_id"),
            storeId = claims.getString("store_id"),
            installationId = claims.getString("installation_id"),
            role = role,
            capabilities = capabilities,
            authorityEpoch = claims.getLong("authority_epoch"),
            keyFingerprint = claims.getString("device_key_sha256"),
            credentialVersion = claims.getLong("credential_version"),
            issuedAtEpochSeconds = issuedAt,
            notBeforeEpochSeconds = notBefore,
            expiresAtEpochSeconds = expiresAt
        )
    }.getOrNull()

    fun verifyTrustSnapshot(
        jws: String,
        issuerPublicJwk: String,
        expectedKeyId: String,
        expectedMerchantId: String,
        expectedStoreId: String,
        expectedDeviceId: String,
        expectedInstallationId: String,
        expectedChallengeId: String,
        expectedNonce: String,
        challengeIssuedAtEpochMillis: Long
    ): DeviceTrustSnapshot? = runCatching {
        val snapshot = verifyCachedTrustSnapshot(jws, issuerPublicJwk, expectedKeyId)
            ?: throw IllegalArgumentException("Trust snapshot signature or profile is invalid.")
        require(DeviceTrustPolicy.validateOnlineSnapshot(
            snapshot = snapshot,
            expectedMerchantId = expectedMerchantId,
            expectedStoreId = expectedStoreId,
            expectedDeviceId = expectedDeviceId,
            expectedInstallationId = expectedInstallationId,
            expectedChallengeId = expectedChallengeId,
            expectedNonceSha256 = sha256Base64Url(expectedNonce),
            challengeIssuedAtEpochMillis = challengeIssuedAtEpochMillis
        ))
        snapshot
    }.getOrNull()

    fun verifyCachedTrustSnapshot(
        jws: String,
        issuerPublicJwk: String,
        expectedKeyId: String
    ): DeviceTrustSnapshot? = runCatching {
        val claims = verifiedClaims(jws, issuerPublicJwk, expectedKeyId, "ocde-trust-snapshot+jwt")
        val entriesJson = claims.getJSONArray("devices")
        require(entriesJson.length() <= 128)
        val entries = buildList {
            for (index in 0 until entriesJson.length()) {
                val item = entriesJson.getJSONObject(index)
                add(
                    DeviceTrustEntry(
                        deviceId = item.getString("device_id"),
                        installationId = item.getString("installation_id"),
                        status = item.getString("status"),
                        role = item.getString("device_role"),
                        authorityEpoch = item.getLong("authority_epoch"),
                        keyFingerprint = item.getString("device_key_sha256"),
                        credentialSerial = if (item.isNull("credential_serial")) null else item.getString("credential_serial"),
                        credentialVersion = item.getLong("credential_version")
                    )
                )
            }
        }
        val revocationVersion = claims.getLong("revocation_version")
        require(revocationVersion >= 0)
        require(revocationVersion == claims.getLong("trust_version"))
        val statementsJson = claims.getJSONArray("revocation_statements")
        require(statementsJson.length() <= 128)
        val revocationStatements = buildList {
            for (index in 0 until statementsJson.length()) {
                val statementJws = statementsJson.getString(index)
                val statementClaims = verifiedClaims(
                    statementJws,
                    issuerPublicJwk,
                    expectedKeyId,
                    "ocde-revocation-statement+jwt"
                )
                val statementHeader = JSONObject(
                    String(decode(statementJws.substringBefore('.')), Charsets.UTF_8)
                )
                val statementStatus = statementClaims.getString("revocation_status")
                val statementReason = statementClaims.getString("reason_code")
                val effectiveAt = statementClaims.getLong("effective_at")
                val issuedAt = statementClaims.getLong("iat")
                val statement = DeviceRevocationStatement(
                    issuer = statementClaims.getString("iss"),
                    audience = statementClaims.getString("aud"),
                    statementId = statementClaims.getString("jti"),
                    merchantId = statementClaims.getString("merchant_id"),
                    storeId = statementClaims.getString("store_id"),
                    deviceId = statementClaims.getString("device_id"),
                    installationId = statementClaims.getString("installation_id"),
                    credentialSerial = statementClaims.getString("credential_serial"),
                    deviceKeyFingerprint = statementClaims.getString("device_key_sha256"),
                    status = statementStatus,
                    reasonCode = statementReason,
                    revocationVersion = statementClaims.getLong("revocation_version"),
                    authorityEpoch = statementClaims.getLong("authority_epoch"),
                    credentialAuthorityEpoch = statementClaims.getLong("credential_authority_epoch"),
                    issuedAtEpochSeconds = issuedAt,
                    effectiveAtEpochSeconds = effectiveAt,
                    issuerKeyId = statementHeader.getString("kid")
                )
                require(statement.issuer == DeviceTrustPolicy.EXPECTED_ISSUER)
                require(statement.audience == DeviceTrustPolicy.REVOCATION_AUDIENCE)
                require(statement.statementId.isNotBlank())
                require(statement.deviceId.isNotBlank() && statement.installationId.isNotBlank())
                require(serialPattern.matches(statement.credentialSerial))
                require(statement.deviceKeyFingerprint.matches(Regex("[A-Za-z0-9_-]{43}")))
                require(statement.status in setOf("SUSPENDED", "REVOKED"))
                require(statement.reasonCode == if (statement.status == "REVOKED") {
                    "OWNER_REVOKED_TERMINAL"
                } else {
                    "OWNER_SUSPENDED_TERMINAL"
                })
                require(statement.revocationVersion in 1..revocationVersion)
                require(statement.credentialAuthorityEpoch in 0L..statement.authorityEpoch)
                require(statement.issuedAtEpochSeconds == claims.getLong("iat"))
                require(statement.effectiveAtEpochSeconds <= statement.issuedAtEpochSeconds)
                require(statementClaims.getLong("nbf") == effectiveAt)
                require(!statementClaims.has("exp"))
                require(statementClaims.getInt("protocol_version") == 1)
                add(statement)
            }
        }
        val snapshot = DeviceTrustSnapshot(
            issuer = claims.getString("iss"),
            audience = claims.getString("aud"),
            snapshotId = claims.getString("jti"),
            merchantId = claims.getString("merchant_id"),
            storeId = claims.getString("store_id"),
            requesterDeviceId = claims.getString("sub"),
            requesterInstallationId = claims.getString("requester_installation_id"),
            challengeId = claims.getString("challenge_id"),
            challengeNonceSha256 = claims.getString("challenge_nonce_sha256"),
            authorityDeviceId = if (claims.isNull("authority_device_id")) null else claims.getString("authority_device_id"),
            authorityEpoch = claims.getLong("authority_epoch"),
            trustVersion = claims.getLong("trust_version"),
            issuedAtEpochSeconds = claims.getLong("iat"),
            notBeforeEpochSeconds = claims.getLong("nbf"),
            expiresAtEpochSeconds = claims.getLong("exp"),
            entries = entries,
            revocationVersion = revocationVersion,
            revocationStatements = revocationStatements
        )
        require(claims.getString("aud") == DeviceTrustPolicy.SNAPSHOT_AUDIENCE)
        require(claims.getInt("protocol_version") == 1)
        require(DeviceTrustPolicy.validateOnlineSnapshot(
            snapshot = snapshot,
            expectedMerchantId = snapshot.merchantId,
            expectedStoreId = snapshot.storeId,
            expectedDeviceId = snapshot.requesterDeviceId,
            expectedInstallationId = snapshot.requesterInstallationId,
            expectedChallengeId = snapshot.challengeId,
            expectedNonceSha256 = snapshot.challengeNonceSha256,
            challengeIssuedAtEpochMillis = snapshot.issuedAtEpochSeconds * 1000
        ))
        snapshot
    }.getOrNull()

    private fun verifiedClaims(
        jws: String,
        issuerPublicJwk: String,
        expectedKeyId: String,
        expectedType: String
    ): JSONObject {
        require(jws.length in 1..MAX_TOKEN_LENGTH)
        val segments = jws.split('.')
        require(segments.size == 3 && segments.all(String::isNotBlank))
        val header = JSONObject(String(decode(segments[0]), Charsets.UTF_8))
        require(header.getString("alg") == "ES256")
        require(header.getString("typ") == expectedType)
        require(header.getString("kid") == expectedKeyId)
        require(!header.has("crit") && !header.has("jku") && !header.has("x5u"))

        val jwk = JSONObject(issuerPublicJwk)
        require(jwk.getString("kty") == "EC" && jwk.getString("crv") == "P-256")
        require(!jwk.has("d")) { "Pinned issuer JWK must not contain private material." }
        val point = ECPoint(
            BigInteger(1, decode(jwk.getString("x"))),
            BigInteger(1, decode(jwk.getString("y")))
        )
        val parameters = AlgorithmParameters.getInstance("EC").apply {
            init(ECGenParameterSpec("secp256r1"))
        }.getParameterSpec(ECParameterSpec::class.java)
        val publicKey = KeyFactory.getInstance("EC").generatePublic(ECPublicKeySpec(point, parameters))
        val verifier = Signature.getInstance("SHA256withECDSA").apply {
            initVerify(publicKey)
            update((segments[0] + "." + segments[1]).toByteArray(Charsets.US_ASCII))
        }
        require(verifier.verify(rawSignatureToDer(decode(segments[2]))))
        return JSONObject(String(decode(segments[1]), Charsets.UTF_8))
    }

    private fun expectedCapabilities(role: String): Set<String> = when (role) {
        "INVENTORY_AUTHORITY" -> setOf(
            "READ_CATALOG", "READ_STOCK_PROJECTION", "WRITE_CANONICAL_STOCK", "ACCEPT_STOCK_COMMANDS"
        )
        "POS_REPLICA" -> setOf(
            "READ_CATALOG", "READ_STOCK_PROJECTION", "SUBMIT_STOCK_COMMAND"
        )
        else -> throw IllegalArgumentException("Unsupported device role.")
    }

    private fun stringSet(array: org.json.JSONArray): Set<String> {
        val result = LinkedHashSet<String>()
        for (index in 0 until array.length()) {
            val value = array.getString(index)
            require(result.add(value))
        }
        return result
    }

    private fun sha256Base64Url(value: String): String =
        Base64.encodeToString(
            MessageDigest.getInstance("SHA-256").digest(value.toByteArray(Charsets.UTF_8)),
            Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING
        )

    private fun constantTimeEqual(left: String, right: String): Boolean {
        val a = left.toByteArray(Charsets.UTF_8)
        val b = right.toByteArray(Charsets.UTF_8)
        if (a.size != b.size) return false
        var result = 0
        for (index in a.indices) result = result or (a[index].toInt() xor b[index].toInt())
        return result == 0
    }

    private fun decode(value: String): ByteArray {
        require(value.matches(Regex("[A-Za-z0-9_-]+")))
        return Base64.decode(value, Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING)
    }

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
