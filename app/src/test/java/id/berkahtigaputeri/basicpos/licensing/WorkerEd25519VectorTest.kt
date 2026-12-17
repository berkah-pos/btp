package id.berkahtigaputeri.basicpos.licensing

import id.berkahtigaputeri.basicpos.data.licensing.Ed25519LicenseSignatureVerifier
import id.berkahtigaputeri.basicpos.data.licensing.LicenseBase64
import id.berkahtigaputeri.basicpos.data.licensing.LicenseSignatureStatus
import id.berkahtigaputeri.basicpos.domain.licensing.CanonicalLicensePayload
import id.berkahtigaputeri.basicpos.domain.licensing.CanonicalPayloadResult
import java.security.KeyPairGenerator
import java.security.MessageDigest
import java.util.Properties
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class WorkerEd25519VectorTest {
    private fun loadVector(): Properties {
        val stream = checkNotNull(
            javaClass.classLoader?.getResourceAsStream("licensing/worker-ed25519-vector.properties")
        ) { "Shared Worker Ed25519 vector resource is missing." }
        return Properties().apply { stream.use(::load) }
    }

    @Test
    fun verifiesSharedWebCryptoVectorThroughBouncyCastleAndCanonicalParser() {
        val vector = loadVector()
        val payload = LicenseBase64.decodeStandard(vector.getProperty("payloadBase64"))
        val signature = LicenseBase64.decodeUrlNoPadding(vector.getProperty("signatureBase64Url"))
        val publicKey = vector.getProperty("publicKeySpkiBase64")
        val publicKeyBytes = LicenseBase64.decodeStandard(publicKey)
        val licenseFile = vector.getProperty("licenseFile")

        assertEquals(vector.getProperty("canonicalJson"), payload.toString(Charsets.UTF_8))
        assertEquals(
            vector.getProperty("publicKeySha256"),
            MessageDigest.getInstance("SHA-256").digest(publicKeyBytes)
                .joinToString("") { "%02x".format(it) }
        )
        assertEquals(
            licenseFile,
            vector.getProperty("payloadBase64") + "." + vector.getProperty("signatureBase64Url")
        )
        assertEquals(
            LicenseSignatureStatus.VALID,
            Ed25519LicenseSignatureVerifier(publicKey).verify(payload, signature).status
        )
        assertTrue(CanonicalLicensePayload.parseCanonical(payload) is CanonicalPayloadResult.Valid)
    }

    @Test
    fun rejectsAlteredPayloadAndWrongPublicKeyForSharedWorkerVector() {
        val vector = loadVector()
        val payload = LicenseBase64.decodeStandard(vector.getProperty("payloadBase64"))
        val signature = LicenseBase64.decodeUrlNoPadding(vector.getProperty("signatureBase64Url"))

        val alteredPayload = payload.copyOf()
        alteredPayload[0] = (alteredPayload[0].toInt() xor 1).toByte()
        assertEquals(
            LicenseSignatureStatus.INVALID,
            Ed25519LicenseSignatureVerifier(vector.getProperty("publicKeySpkiBase64"))
                .verify(alteredPayload, signature).status
        )

        val wrongPair = KeyPairGenerator.getInstance("Ed25519").generateKeyPair()
        val wrongPublicKey = LicenseBase64.encodeStandard(wrongPair.public.encoded)
        assertEquals(
            LicenseSignatureStatus.INVALID,
            Ed25519LicenseSignatureVerifier(wrongPublicKey).verify(payload, signature).status
        )
    }
}
