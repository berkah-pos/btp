package id.berkahtigaputeri.basicpos.data.multiterminal

import android.util.Base64
import id.berkahtigaputeri.basicpos.domain.multiterminal.DeviceTrustPolicy
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.math.BigInteger
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.MessageDigest
import java.security.Signature
import java.security.interfaces.ECPublicKey
import java.security.spec.ECGenParameterSpec

class DeviceSignedTokenVerifierTest {
    private data class Issuer(val pair: KeyPair, val publicJwk: String)

    private val now = 1_800_000_000L
    private val nonce = "nonce-12345678901234567890"
    private val challengeId = "challenge-000001"
    private val deviceId = "replica-00000001"
    private val installationId = "replica-install-001"
    private val merchantId = "merchant-0001"
    private val storeId = "store-000001"
    private val fingerprint = "r".repeat(43)
    private val serial = "credential-serial-00000000000000"

    private fun issuer(): Issuer {
        val generator = KeyPairGenerator.getInstance("EC")
        generator.initialize(ECGenParameterSpec("secp256r1"))
        val pair = generator.generateKeyPair()
        val public = pair.public as ECPublicKey
        val jwk = JSONObject()
            .put("kty", "EC")
            .put("crv", "P-256")
            .put("x", encode(fixed32(public.w.affineX)))
            .put("y", encode(fixed32(public.w.affineY)))
            .toString()
        return Issuer(pair, jwk)
    }

    private fun credentialClaims(
        store: String = storeId,
        role: String = "POS_REPLICA",
        key: String = fingerprint
    ) = JSONObject()
        .put("iss", DeviceTrustPolicy.EXPECTED_ISSUER)
        .put("aud", DeviceTrustPolicy.CREDENTIAL_AUDIENCE)
        .put("sub", deviceId)
        .put("jti", serial)
        .put("merchant_id", merchantId)
        .put("store_id", store)
        .put("installation_id", installationId)
        .put("device_role", role)
        .put("capabilities", JSONArray(
            if (role == "INVENTORY_AUTHORITY") {
                listOf("READ_CATALOG", "READ_STOCK_PROJECTION", "WRITE_CANONICAL_STOCK", "ACCEPT_STOCK_COMMANDS")
            } else {
                listOf("READ_CATALOG", "READ_STOCK_PROJECTION", "SUBMIT_STOCK_COMMAND")
            }
        ))
        .put("authority_epoch", 7)
        .put("device_key_sha256", key)
        .put("credential_version", 1)
        .put("challenge_id", challengeId)
        .put("challenge_nonce_sha256", sha256Url(nonce))
        .put("protocol_version", 1)
        .put("iat", now)
        .put("nbf", now)
        .put("exp", now + DeviceTrustPolicy.MAX_CREDENTIAL_LIFETIME_SECONDS)

    private fun trustClaims() = JSONObject()
        .put("iss", DeviceTrustPolicy.EXPECTED_ISSUER)
        .put("aud", DeviceTrustPolicy.SNAPSHOT_AUDIENCE)
        .put("sub", deviceId)
        .put("jti", "trust-snapshot-serial-000001")
        .put("merchant_id", merchantId)
        .put("store_id", storeId)
        .put("requester_installation_id", installationId)
        .put("challenge_id", challengeId)
        .put("challenge_nonce_sha256", sha256Url(nonce))
        .put("authority_device_id", "authority-00001")
        .put("authority_epoch", 7)
        .put("trust_version", 12)
        .put("revocation_version", 12)
        .put("revocation_statements", JSONArray())
        .put("protocol_version", 1)
        .put("iat", now)
        .put("nbf", now)
        .put("exp", now + 300)
        .put("devices", JSONArray()
            .put(JSONObject()
                .put("device_id", "authority-00001")
                .put("installation_id", "authority-install-01")
                .put("status", "APPROVED")
                .put("device_role", "INVENTORY_AUTHORITY")
                .put("authority_epoch", 7)
                .put("device_key_sha256", "authority-key-fingerprint")
                .put("credential_serial", "authority-credential-serial")
                .put("credential_version", 1))
            .put(JSONObject()
                .put("device_id", deviceId)
                .put("installation_id", installationId)
                .put("status", "APPROVED")
                .put("device_role", "POS_REPLICA")
                .put("authority_epoch", 7)
                .put("device_key_sha256", fingerprint)
                .put("credential_serial", serial)
                .put("credential_version", 1))
        )

    private fun revocationClaims() = JSONObject()
        .put("iss", DeviceTrustPolicy.EXPECTED_ISSUER)
        .put("aud", DeviceTrustPolicy.REVOCATION_AUDIENCE)
        .put("sub", deviceId)
        .put("jti", "revocation-statement-000001")
        .put("merchant_id", merchantId)
        .put("store_id", storeId)
        .put("device_id", deviceId)
        .put("installation_id", installationId)
        .put("credential_serial", serial)
        .put("device_key_sha256", fingerprint)
        .put("revocation_status", "REVOKED")
        .put("reason_code", "OWNER_REVOKED_TERMINAL")
        .put("revocation_version", 11)
        .put("authority_epoch", 7)
        .put("credential_authority_epoch", 7)
        .put("protocol_version", 1)
        .put("effective_at", now - 5)
        .put("iat", now)
        .put("nbf", now - 5)

    private fun revokedTrustClaims(issuer: Issuer): JSONObject {
        val claims = trustClaims()
        claims.getJSONArray("devices").getJSONObject(1).put("status", "REVOKED")
        claims.put(
            "revocation_statements",
            JSONArray().put(signJws(issuer, "ocde-revocation-statement+jwt", revocationClaims()))
        )
        return claims
    }

    private fun signJws(issuer: Issuer, type: String, claims: JSONObject): String {
        val header = encode(JSONObject()
            .put("alg", "ES256")
            .put("typ", type)
            .put("kid", "issuer-test-1")
            .toString().toByteArray(Charsets.UTF_8))
        val payload = encode(claims.toString().toByteArray(Charsets.UTF_8))
        val input = "$header.$payload"
        val der = Signature.getInstance("SHA256withECDSA").run {
            initSign(issuer.pair.private)
            update(input.toByteArray(Charsets.US_ASCII))
            sign()
        }
        return "$input.${encode(derToRaw(der))}"
    }

    @Test
    fun issuerSignedCredentialIsVerifiedAgainstChallengeAndInstallationBinding() {
        val issuer = issuer()
        val token = signJws(issuer, "JWT", credentialClaims())
        val verified = verifyCredential(token, issuer)
        assertNotNull(verified)
        assertEquals(deviceId, verified?.deviceId)
        assertEquals(serial, verified?.serial)
        assertEquals(3, verified?.capabilities?.size)
    }

    @Test
    fun forgedPayloadAndWrongScopeRoleOrKeyAreRejected() {
        val issuer = issuer()
        val token = signJws(issuer, "JWT", credentialClaims())
        val parts = token.split(".")
        val forged = parts[0] + "." + encode(credentialClaims(store = "foreign-store").toString().toByteArray()) + "." + parts[2]
        assertNull(verifyCredential(forged, issuer))
        assertNull(verifyCredential(token, issuer, store = "foreign-store"))
        assertNull(verifyCredential(token, issuer, role = "INVENTORY_AUTHORITY"))
        assertNull(verifyCredential(token, issuer, key = "forged-key"))
        assertNull(verifyCredential(token, issuer, device = "other-device"))
        assertNull(verifyCredential(token + "x", issuer))
    }

    @Test
    fun signedTrustSnapshotRequiresExactNonceScopeAndUniqueAuthority() {
        val issuer = issuer()
        val token = signJws(issuer, "ocde-trust-snapshot+jwt", trustClaims())
        val verified = DeviceSignedTokenVerifier.verifyTrustSnapshot(
            token, issuer.publicJwk, "issuer-test-1",
            merchantId, storeId, deviceId, installationId,
            challengeId, nonce, now * 1000
        )
        assertNotNull(verified)
        assertEquals(12L, verified?.trustVersion)
        assertNull(DeviceSignedTokenVerifier.verifyTrustSnapshot(
            token, issuer.publicJwk, "issuer-test-1",
            merchantId, storeId, deviceId, installationId,
            challengeId, "different-nonce", now * 1000
        ))
        assertNull(DeviceSignedTokenVerifier.verifyTrustSnapshot(
            token, issuer.publicJwk, "issuer-test-1",
            merchantId, "foreign-store", deviceId, installationId,
            challengeId, nonce, now * 1000
        ))
    }

    @Test
    fun signedRevocationStatementMustIndependentlyVerifyAndMatchTheRosterEntry() {
        val issuer = issuer()
        val token = signJws(issuer, "ocde-trust-snapshot+jwt", revokedTrustClaims(issuer))
        val verified = DeviceSignedTokenVerifier.verifyTrustSnapshot(
            token, issuer.publicJwk, "issuer-test-1",
            merchantId, storeId, deviceId, installationId,
            challengeId, nonce, now * 1000
        )
        assertNotNull(verified)
        assertEquals(12L, verified?.revocationVersion)
        assertEquals(1, verified?.revocationStatements?.size)
        assertEquals("REVOKED", verified?.revocationStatements?.single()?.status)
        assertEquals("OWNER_REVOKED_TERMINAL", verified?.revocationStatements?.single()?.reasonCode)

        val forgedClaims = revokedTrustClaims(issuer)
        val forgedArray = forgedClaims.getJSONArray("revocation_statements")
        val validStatement = forgedArray.getString(0).split(".")
        val forgedPayload = JSONObject(String(Base64.decode(
            validStatement[1], Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING
        ), Charsets.UTF_8)).put("merchant_id", "foreign-merchant")
        val forgedJws = validStatement[0] + "." +
            encode(forgedPayload.toString().toByteArray(Charsets.UTF_8)) + "." + validStatement[2]
        forgedClaims.put("revocation_statements", JSONArray().put(forgedJws))
        assertNull(DeviceSignedTokenVerifier.verifyTrustSnapshot(
            signJws(issuer, "ocde-trust-snapshot+jwt", forgedClaims),
            issuer.publicJwk, "issuer-test-1",
            merchantId, storeId, deviceId, installationId,
            challengeId, nonce, now * 1000
        ))

        val wrongKeyStatementClaims = revocationClaims().put("device_key_sha256", "x".repeat(43))
        val wrongKeySnapshot = trustClaims()
        wrongKeySnapshot.getJSONArray("devices").getJSONObject(1).put("status", "REVOKED")
        wrongKeySnapshot.put("revocation_statements", JSONArray().put(
            signJws(issuer, "ocde-revocation-statement+jwt", wrongKeyStatementClaims)
        ))
        assertNull(DeviceSignedTokenVerifier.verifyTrustSnapshot(
            signJws(issuer, "ocde-trust-snapshot+jwt", wrongKeySnapshot),
            issuer.publicJwk, "issuer-test-1",
            merchantId, storeId, deviceId, installationId,
            challengeId, nonce, now * 1000
        ))
    }

    @Test
    fun wrongIssuerKeyAndWrongTokenTypeAreRejected() {
        val issuer = issuer()
        val otherIssuer = issuer()
        val token = signJws(issuer, "JWT", credentialClaims())
        assertNull(DeviceSignedTokenVerifier.verifyCredential(
            token, otherIssuer.publicJwk, "issuer-test-1",
            deviceId, installationId, fingerprint, merchantId, storeId,
            "POS_REPLICA", 7, challengeId, nonce, now * 1000
        ))
        val wrongType = signJws(issuer, "not-a-jwt", credentialClaims())
        assertNull(verifyCredential(wrongType, issuer))
    }

    @Test
    fun snapshotHasNoPrivateIssuerKeyAndUsesPinnedKeyId() {
        val issuer = issuer()
        assertTrue(!JSONObject(issuer.publicJwk).has("d"))
        val token = signJws(issuer, "ocde-trust-snapshot+jwt", trustClaims())
        assertNull(DeviceSignedTokenVerifier.verifyTrustSnapshot(
            token, issuer.publicJwk, "wrong-key-id",
            merchantId, storeId, deviceId, installationId,
            challengeId, nonce, now * 1000
        ))
    }

    private fun verifyCredential(
        token: String,
        issuer: Issuer,
        store: String = storeId,
        role: String = "POS_REPLICA",
        key: String = fingerprint,
        device: String = deviceId
    ) = DeviceSignedTokenVerifier.verifyCredential(
        token, issuer.publicJwk, "issuer-test-1",
        device, installationId, key, merchantId, store,
        role, 7, challengeId, nonce, now * 1000
    )

    private fun encode(value: ByteArray): String =
        Base64.encodeToString(value, Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING)

    private fun fixed32(value: BigInteger): ByteArray {
        val bytes = value.toByteArray().let { if (it.size == 33 && it[0] == 0.toByte()) it.copyOfRange(1, 33) else it }
        require(bytes.size <= 32)
        return ByteArray(32 - bytes.size) + bytes
    }

    private fun derToRaw(der: ByteArray): ByteArray {
        var index = 0
        require(der[index++].toInt() == 0x30)
        var sequenceLength = der[index++].toInt() and 0xff
        if (sequenceLength and 0x80 != 0) {
            val count = sequenceLength and 0x7f
            sequenceLength = 0
            repeat(count) { sequenceLength = (sequenceLength shl 8) or (der[index++].toInt() and 0xff) }
        }
        require(index + sequenceLength <= der.size)
        fun readInteger(): ByteArray {
            require(der[index++].toInt() == 0x02)
            var length = der[index++].toInt() and 0xff
            if (length and 0x80 != 0) {
                val count = length and 0x7f
                length = 0
                repeat(count) { length = (length shl 8) or (der[index++].toInt() and 0xff) }
            }
            var value = der.copyOfRange(index, index + length)
            index += length
            while (value.size > 32 && value[0] == 0.toByte()) value = value.copyOfRange(1, value.size)
            require(value.size <= 32)
            return ByteArray(32 - value.size) + value
        }
        val r = readInteger()
        val s = readInteger()
        return r + s
    }

    private fun sha256Url(value: String): String =
        encode(MessageDigest.getInstance("SHA-256").digest(value.toByteArray(Charsets.UTF_8)))
}
