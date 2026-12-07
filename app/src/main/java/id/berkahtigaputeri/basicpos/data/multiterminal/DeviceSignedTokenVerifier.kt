package id.berkahtigaputeri.basicpos.data.multiterminal

import android.util.Base64
import android.util.JsonReader
import android.util.JsonToken
import id.berkahtigaputeri.basicpos.domain.multiterminal.DeviceCredentialClaims
import id.berkahtigaputeri.basicpos.domain.multiterminal.DeviceTrustEntry
import id.berkahtigaputeri.basicpos.domain.multiterminal.DeviceRevocationStatement
import id.berkahtigaputeri.basicpos.domain.multiterminal.DeviceTrustPolicy
import id.berkahtigaputeri.basicpos.domain.multiterminal.DeviceTrustSnapshot
import org.json.JSONObject
import java.math.BigInteger
import java.io.StringReader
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
internal object DeviceSignedTokenVerifier : DeviceCredentialVerifier {
    private const val MAX_TOKEN_LENGTH = 64 * 1024
    private val serialPattern = Regex("[A-Za-z0-9_-]{32,64}")
    private val opaqueIdPattern = Regex("[A-Za-z0-9_-]{8,128}")

    override fun verifyCredential(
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
        validateCredentialProfile(claims)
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

    override fun verifyCachedCredential(
        jws: String,
        issuerPublicJwk: String,
        expectedKeyId: String
    ): DeviceCredentialClaims? = runCatching {
        val claims = verifiedClaims(jws, issuerPublicJwk, expectedKeyId, "JWT")
        validateCredentialProfile(claims)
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

    fun verifyCachedTrustSnapshot(jws: String, issuerPublicJwk: String, expectedKeyId: String): DeviceTrustSnapshot? = runCatching {
        val claims = verifiedClaims(jws, issuerPublicJwk, expectedKeyId, "ocde-trust-snapshot+jwt")
        requireExactKeys(claims, setOf("iss", "aud", "sub", "jti", "merchant_id", "store_id", "requester_installation_id", "challenge_id", "challenge_nonce_sha256", "authority_device_id", "authority_epoch", "trust_version", "revocation_version", "revocation_statements", "protocol_version", "iat", "nbf", "exp", "devices"))
        val revocationVersion = requiredLong(claims, "revocation_version")
        val trustVersion = requiredLong(claims, "trust_version")
        require(revocationVersion >= 0L && revocationVersion == trustVersion)
        val issuedAt = requiredLong(claims, "iat"); val notBefore = requiredLong(claims, "nbf"); val expiresAt = requiredLong(claims, "exp"); val authorityEpoch = requiredLong(claims, "authority_epoch")
        require(issuedAt > 0L && notBefore > 0L && expiresAt > issuedAt && authorityEpoch >= 0L)
        require(requiredString(claims, "iss", 1, 128) == DeviceTrustPolicy.EXPECTED_ISSUER)
        require(requiredString(claims, "aud", 1, 64) == DeviceTrustPolicy.SNAPSHOT_AUDIENCE && requiredLong(claims, "protocol_version") == 1L)
        require(opaqueIdPattern.matches(requiredString(claims, "sub", 8, 128)))
        require(opaqueIdPattern.matches(requiredString(claims, "jti", 8, 128)))
        require(opaqueIdPattern.matches(requiredString(claims, "merchant_id", 8, 128)) && opaqueIdPattern.matches(requiredString(claims, "store_id", 8, 128)))
        require(opaqueIdPattern.matches(requiredString(claims, "requester_installation_id", 8, 128)) && opaqueIdPattern.matches(requiredString(claims, "challenge_id", 8, 128)))
        require(Regex("[A-Za-z0-9_-]{43}").matches(requiredString(claims, "challenge_nonce_sha256", 43, 43)))
        require(notBefore in (issuedAt - 30L)..(issuedAt + 30L) && expiresAt - issuedAt <= DeviceTrustPolicy.MAX_SNAPSHOT_LIFETIME_SECONDS)
        val authorityDeviceId = if (claims.opt("authority_device_id") == JSONObject.NULL) null else requiredString(claims, "authority_device_id", 8, 128).also { require(opaqueIdPattern.matches(it)) }
        val entriesJson = claims.getJSONArray("devices"); require(entriesJson.length() <= 128)
        val entries = buildList {
            for (index in 0 until entriesJson.length()) {
                val item = entriesJson.getJSONObject(index)
                requireExactKeys(item, setOf("device_id", "installation_id", "status", "device_role", "authority_epoch", "device_key_sha256", "credential_serial", "credential_version"))
                val deviceId = requiredString(item, "device_id", 8, 128); val installationId = requiredString(item, "installation_id", 8, 128)
                val status = requiredString(item, "status", 7, 16); val role = requiredString(item, "device_role", 1, 32); val fingerprint = requiredString(item, "device_key_sha256", 64, 64)
                require(opaqueIdPattern.matches(deviceId) && opaqueIdPattern.matches(installationId))
                require(status in setOf("APPROVED", "SUSPENDED", "REVOKED") && role in setOf("INVENTORY_AUTHORITY", "POS_REPLICA"))
                require(Regex("[a-f0-9]{64}").matches(fingerprint))
                val serialValue = item.opt("credential_serial")
                val credentialSerial = if (serialValue == JSONObject.NULL) null else requiredString(item, "credential_serial", 32, 64).also { require(serialPattern.matches(it)) }
                val entryEpoch = requiredLong(item, "authority_epoch"); val credentialVersion = requiredLong(item, "credential_version")
                require(entryEpoch >= 0L && credentialVersion >= 0L)
                add(DeviceTrustEntry(deviceId, installationId, status, role, entryEpoch, fingerprint, credentialSerial, credentialVersion))
            }
        }
        val statementsJson = claims.getJSONArray("revocation_statements"); require(statementsJson.length() <= 128)
        val statements = buildList {
            for (index in 0 until statementsJson.length()) {
                val statementJws = statementsJson.getString(index)
                val sc = verifiedClaims(statementJws, issuerPublicJwk, expectedKeyId, "ocde-revocation-statement+jwt")
                requireExactKeys(sc, setOf("iss", "aud", "sub", "jti", "merchant_id", "store_id", "device_id", "installation_id", "credential_serial", "device_key_sha256", "revocation_status", "reason_code", "revocation_version", "authority_epoch", "credential_authority_epoch", "protocol_version", "effective_at", "iat", "nbf"))
                val sh = strictJsonObject(String(decode(statementJws.substringBefore('.')), Charsets.UTF_8)); requireExactKeys(sh, setOf("alg", "typ", "kid"))
                val status = requiredString(sc, "revocation_status", 7, 16); val effectiveAt = requiredLong(sc, "effective_at")
                val statement = DeviceRevocationStatement(
                    issuer = requiredString(sc, "iss", 1, 128), audience = requiredString(sc, "aud", 1, 64),
                    statementId = requiredString(sc, "jti", 8, 128), merchantId = requiredString(sc, "merchant_id", 8, 128),
                    storeId = requiredString(sc, "store_id", 8, 128), deviceId = requiredString(sc, "device_id", 8, 128),
                    installationId = requiredString(sc, "installation_id", 8, 128), credentialSerial = requiredString(sc, "credential_serial", 32, 64),
                    deviceKeyFingerprint = requiredString(sc, "device_key_sha256", 64, 64), status = status,
                    reasonCode = requiredString(sc, "reason_code", 1, 64), revocationVersion = requiredLong(sc, "revocation_version"),
                    authorityEpoch = requiredLong(sc, "authority_epoch"), credentialAuthorityEpoch = requiredLong(sc, "credential_authority_epoch"),
                    issuedAtEpochSeconds = requiredLong(sc, "iat"), effectiveAtEpochSeconds = effectiveAt, issuerKeyId = requiredString(sh, "kid", 1, 64)
                )
                require(sh.getString("alg") == "ES256" && sh.getString("typ") == "ocde-revocation-statement+jwt")
                require(statement.issuer == DeviceTrustPolicy.EXPECTED_ISSUER && statement.audience == DeviceTrustPolicy.REVOCATION_AUDIENCE)
                require(opaqueIdPattern.matches(statement.statementId) && opaqueIdPattern.matches(statement.deviceId) && opaqueIdPattern.matches(statement.installationId))
                require(sc.getString("sub") == statement.deviceId && serialPattern.matches(statement.credentialSerial))
                require(Regex("[a-f0-9]{64}").matches(statement.deviceKeyFingerprint))
                require(statement.status in setOf("SUSPENDED", "REVOKED"))
                require(statement.reasonCode == if (statement.status == "REVOKED") "OWNER_REVOKED_TERMINAL" else "OWNER_SUSPENDED_TERMINAL")
                require(statement.merchantId == requiredString(claims, "merchant_id", 8, 128) && statement.storeId == requiredString(claims, "store_id", 8, 128))
                require(statement.revocationVersion in 1L..revocationVersion && statement.authorityEpoch == authorityEpoch)
                require(statement.credentialAuthorityEpoch in 0L..statement.authorityEpoch)
                require(statement.issuedAtEpochSeconds == issuedAt && statement.effectiveAtEpochSeconds <= issuedAt)
                require(requiredLong(sc, "nbf") == effectiveAt && statement.issuerKeyId == expectedKeyId)
                add(statement)
            }
        }
        val snapshot = DeviceTrustSnapshot(
            issuer = requiredString(claims, "iss", 1, 128), audience = requiredString(claims, "aud", 1, 64),
            snapshotId = requiredString(claims, "jti", 8, 128), merchantId = requiredString(claims, "merchant_id", 8, 128), storeId = requiredString(claims, "store_id", 8, 128),
            requesterDeviceId = requiredString(claims, "sub", 8, 128), requesterInstallationId = requiredString(claims, "requester_installation_id", 8, 128),
            challengeId = requiredString(claims, "challenge_id", 8, 128), challengeNonceSha256 = requiredString(claims, "challenge_nonce_sha256", 43, 43),
            authorityDeviceId = authorityDeviceId, authorityEpoch = authorityEpoch, trustVersion = trustVersion, issuedAtEpochSeconds = issuedAt,
            notBeforeEpochSeconds = notBefore, expiresAtEpochSeconds = expiresAt, entries = entries, revocationVersion = revocationVersion, revocationStatements = statements
        )
        require(DeviceTrustPolicy.validateOnlineSnapshot(snapshot, snapshot.merchantId, snapshot.storeId, snapshot.requesterDeviceId, snapshot.requesterInstallationId, snapshot.challengeId, snapshot.challengeNonceSha256, snapshot.issuedAtEpochSeconds * 1000L))
        snapshot
    }.getOrNull()
    private fun verifiedClaims(
        jws: String,
        issuerPublicJwk: String,
        expectedKeyId: String,
        expectedType: String
    ): JSONObject {
        require(jws.length in 1..MAX_TOKEN_LENGTH)
        require(jws.count { it == '.' } == 2)
        val segments = jws.split('.')
        require(segments.size == 3 && segments.all(String::isNotBlank))
        require(segments[0].length <= 1024 && segments[1].length <= MAX_TOKEN_LENGTH)
        val headerBytes = decode(segments[0])
        val payloadBytes = decode(segments[1])
        val signatureBytes = decode(segments[2])
        require(signatureBytes.size == 64)

        val header = strictJsonObject(String(headerBytes, Charsets.UTF_8))
        requireExactKeys(header, setOf("alg", "typ", "kid"))
        require(requiredString(header, "alg", 5, 5) == "ES256")
        require(requiredString(header, "typ", 1, 64) == expectedType)
        val keyId = requiredString(header, "kid", 1, 64)
        require(Regex("[A-Za-z0-9._-]{1,64}").matches(keyId))
        require(keyId == expectedKeyId)

        val jwk = strictJsonObject(issuerPublicJwk)
        val allowedJwkKeys = setOf("kty", "crv", "x", "y", "key_ops", "ext", "use", "alg", "kid")
        require(jwk.keys().asSequence().all(allowedJwkKeys::contains))
        require(requiredString(jwk, "kty", 2, 2) == "EC")
        require(requiredString(jwk, "crv", 5, 5) == "P-256")
        require(!jwk.has("d")) { "Pinned issuer JWK must not contain private material." }
        if (jwk.has("key_ops")) {
            val operations = jwk.opt("key_ops") as? org.json.JSONArray
                ?: throw IllegalArgumentException("Issuer JWK key_ops must be an array.")
            require(operations.length() == 1 && operations.opt(0) == "verify")
        }
        if (jwk.has("ext")) require(jwk.opt("ext") == true)
        if (jwk.has("use")) require(requiredString(jwk, "use", 3, 3) == "sig")
        if (jwk.has("alg")) require(requiredString(jwk, "alg", 5, 5) == "ES256")
        if (jwk.has("kid")) require(requiredString(jwk, "kid", 1, 64) == expectedKeyId)

        val x = decode(requiredString(jwk, "x", 43, 43))
        val y = decode(requiredString(jwk, "y", 43, 43))
        require(x.size == 32 && y.size == 32)
        val point = ECPoint(BigInteger(1, x), BigInteger(1, y))
        val parameters = AlgorithmParameters.getInstance("EC").apply {
            init(ECGenParameterSpec("secp256r1"))
        }.getParameterSpec(ECParameterSpec::class.java)
        val publicKey = KeyFactory.getInstance("EC").generatePublic(ECPublicKeySpec(point, parameters))
        val verifier = Signature.getInstance("SHA256withECDSA").apply {
            initVerify(publicKey)
            update((segments[0] + "." + segments[1]).toByteArray(Charsets.US_ASCII))
        }
        require(verifier.verify(rawSignatureToDer(signatureBytes)))
        return strictJsonObject(String(payloadBytes, Charsets.UTF_8))
    }

    private fun validateCredentialProfile(claims: JSONObject) {
        requireExactKeys(claims, setOf(
            "iss", "aud", "sub", "jti", "merchant_id", "store_id", "installation_id",
            "device_role", "capabilities", "authority_epoch", "device_key_sha256",
            "credential_version", "challenge_id", "challenge_nonce_sha256",
            "protocol_version", "iat", "nbf", "exp"
        ))
        require(requiredString(claims, "iss", 1, 128) == DeviceTrustPolicy.EXPECTED_ISSUER)
        require(requiredString(claims, "aud", 1, 64) == DeviceTrustPolicy.CREDENTIAL_AUDIENCE)
        require(opaqueIdPattern.matches(requiredString(claims, "sub", 8, 128)))
        require(serialPattern.matches(requiredString(claims, "jti", 32, 64)))
        require(opaqueIdPattern.matches(requiredString(claims, "merchant_id", 8, 128)))
        require(opaqueIdPattern.matches(requiredString(claims, "store_id", 8, 128)))
        require(opaqueIdPattern.matches(requiredString(claims, "installation_id", 8, 128)))
        val role = requiredString(claims, "device_role", 1, 32)
        val capabilities = stringSet(claims.getJSONArray("capabilities"))
        require(capabilities == expectedCapabilities(role))
        require(Regex("[a-f0-9]{64}").matches(requiredString(claims, "device_key_sha256", 64, 64)))
        require(opaqueIdPattern.matches(requiredString(claims, "challenge_id", 8, 128)))
        require(Regex("[A-Za-z0-9_-]{43}").matches(requiredString(claims, "challenge_nonce_sha256", 43, 43)))

        val authorityEpoch = requiredLong(claims, "authority_epoch")
        val credentialVersion = requiredLong(claims, "credential_version")
        val protocolVersion = requiredLong(claims, "protocol_version")
        val issuedAt = requiredLong(claims, "iat")
        val notBefore = requiredLong(claims, "nbf")
        val expiresAt = requiredLong(claims, "exp")
        require(authorityEpoch >= 0L)
        require(credentialVersion >= 1L)
        require(protocolVersion == 1L)
        require(issuedAt >= 1L && notBefore >= 1L && expiresAt >= 1L)
        require(notBefore in (issuedAt - 30)..(issuedAt + 30))
        require(expiresAt > issuedAt)
        require(expiresAt - issuedAt == DeviceTrustPolicy.MAX_CREDENTIAL_LIFETIME_SECONDS)
    }

    private fun strictJsonObject(source: String): JSONObject {
        validateJsonNoDuplicateKeys(source)
        return JSONObject(source)
    }

    private fun validateJsonNoDuplicateKeys(source: String) {
        val reader = JsonReader(StringReader(source)).apply { isLenient = false }
        fun readValue(depth: Int = 0) {
            require(depth <= 16) { "JSON nesting is too deep." }
            when (reader.peek()) {
                JsonToken.BEGIN_OBJECT -> {
                    reader.beginObject()
                    val names = HashSet<String>()
                    while (reader.hasNext()) {
                        val name = reader.nextName()
                        require(names.add(name)) { "Duplicate JSON property." }
                        readValue(depth + 1)
                    }
                    reader.endObject()
                }
                JsonToken.BEGIN_ARRAY -> {
                    reader.beginArray()
                    while (reader.hasNext()) readValue(depth + 1)
                    reader.endArray()
                }
                JsonToken.STRING -> reader.nextString()
                JsonToken.NUMBER -> reader.nextString()
                JsonToken.BOOLEAN -> reader.nextBoolean()
                JsonToken.NULL -> reader.nextNull()
                else -> throw IllegalArgumentException("Invalid JSON value.")
            }
        }
        readValue()
        require(reader.peek() == JsonToken.END_DOCUMENT)
        reader.close()
    }

    private fun requireExactKeys(json: JSONObject, expected: Set<String>) {
        require(json.keys().asSequence().toSet() == expected)
    }

    private fun requiredString(json: JSONObject, key: String, min: Int, max: Int): String {
        val value = json.opt(key) as? String
            ?: throw IllegalArgumentException("Claim $key must be a string.")
        require(value.length in min..max)
        return value
    }

    private fun requiredLong(json: JSONObject, key: String): Long {
        val raw = json.opt(key) as? Number
            ?: throw IllegalArgumentException("Claim $key must be an integer.")
        val value = raw.toString().toLongOrNull()
            ?: throw IllegalArgumentException("Claim $key must be an integer.")
        require(value in 0L..9_007_199_254_740_991L)
        return value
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
        require(array.length() in 1..4)
        val result = LinkedHashSet<String>()
        for (index in 0 until array.length()) {
            val value = array.opt(index) as? String
                ?: throw IllegalArgumentException("Capability must be a string.")
            require(Regex("[A-Z][A-Z0-9_]{1,63}").matches(value))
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
        val decoded = Base64.decode(value, Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING)
        val encoded = Base64.encodeToString(
            decoded,
            Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING
        )
        require(encoded == value)
        return decoded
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
