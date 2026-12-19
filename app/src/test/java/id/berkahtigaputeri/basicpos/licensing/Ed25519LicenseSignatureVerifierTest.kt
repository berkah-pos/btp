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
    fun verifiesV1AndV2KeysConcurrentlyDuringRotation() {
        val v1 = KeyPairGenerator.getInstance("Ed25519").generateKeyPair()
        val v2 = KeyPairGenerator.getInstance("Ed25519").generateKeyPair()
        val bytesV1 = "signed with v1".toByteArray()
        val bytesV2 = "signed with v2".toByteArray()
        fun sign(pair: java.security.KeyPair, bytes: ByteArray) =
            Signature.getInstance("Ed25519").run {
                initSign(pair.private)
                update(bytes)
                sign()
            }
        val verifier = Ed25519LicenseSignatureVerifier(
            mapOf(
                1 to LicenseBase64.encodeStandard(v1.public.encoded),
                2 to LicenseBase64.encodeStandard(v2.public.encoded)
            )
        )
        assertEquals(LicenseSignatureStatus.VALID, verifier.verify(1, bytesV1, sign(v1, bytesV1)).status)
        assertEquals(LicenseSignatureStatus.VALID, verifier.verify(2, bytesV2, sign(v2, bytesV2)).status)
        assertEquals(
            LicenseSignatureStatus.UNSUPPORTED_VERSION,
            verifier.verify(3, bytesV2, sign(v2, bytesV2)).status
        )
        assertEquals(
            LicenseSignatureStatus.INVALID,
            verifier.verify(2, bytesV1, sign(v1, bytesV1)).status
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
