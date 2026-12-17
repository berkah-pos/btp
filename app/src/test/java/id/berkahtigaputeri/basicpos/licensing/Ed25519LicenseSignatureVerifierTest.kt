package id.berkahtigaputeri.basicpos.licensing

import id.berkahtigaputeri.basicpos.data.licensing.Ed25519LicenseSignatureVerifier
import id.berkahtigaputeri.basicpos.data.licensing.LicenseBase64
import id.berkahtigaputeri.basicpos.data.licensing.LicenseSignatureStatus
import java.security.KeyPairGenerator
import java.security.Signature
import org.junit.Assert.assertEquals
import org.junit.Test

class Ed25519LicenseSignatureVerifierTest {
    @Test
    fun verifiesSignatureUsingInjectedEphemeralTestKey() {
        val pair = KeyPairGenerator.getInstance("Ed25519").generateKeyPair()
        val payload = "canonical licence payload".toByteArray()
        val signature = Signature.getInstance("Ed25519").run {
            initSign(pair.private)
            update(payload)
            sign()
        }
        val verifier = Ed25519LicenseSignatureVerifier(
            LicenseBase64.encodeStandard(pair.public.encoded)
        )
        assertEquals(LicenseSignatureStatus.VALID, verifier.verify(payload, signature).status)
    }

    @Test
    fun rejectsChangedPayloadAndWrongSignature() {
        val pair = KeyPairGenerator.getInstance("Ed25519").generateKeyPair()
        val payload = "signed payload".toByteArray()
        val signature = Signature.getInstance("Ed25519").run {
            initSign(pair.private)
            update(payload)
            sign()
        }
        val verifier = Ed25519LicenseSignatureVerifier(
            LicenseBase64.encodeStandard(pair.public.encoded)
        )
        assertEquals(
            LicenseSignatureStatus.INVALID,
            verifier.verify("altered payload".toByteArray(), signature).status
        )
    }

    @Test
    fun rejectsUnconfiguredAndUnsupportedKeys() {
        val payload = byteArrayOf(1, 2, 3)
        val signature = ByteArray(64)
        assertEquals(
            LicenseSignatureStatus.PUBLIC_KEY_NOT_CONFIGURED,
            Ed25519LicenseSignatureVerifier("").verify(payload, signature).status
        )
        assertEquals(
            LicenseSignatureStatus.UNSUPPORTED_PUBLIC_KEY,
            Ed25519LicenseSignatureVerifier("AQID").verify(payload, signature).status
        )
    }
}
