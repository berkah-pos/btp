package id.berkahtigaputeri.basicpos.data.multiterminal

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DeviceIdentityMetadataTest {
    private fun publicKey(
        alias: String = "berkahpos-installation01",
        fingerprint: String = "a".repeat(64)
    ) = DevicePublicKey(
        keyAlias = alias,
        publicKeySpkiBase64Url = "cHVibGljLWtleS1zcGtp",
        fingerprintSha256Hex = fingerprint,
        securityLevel = "TRUSTED_ENVIRONMENT",
        hardwareBacked = true,
        strongBoxBacked = false
    )

    @Test
    fun metadataBindsInstallationToExactAliasPublicKeyAndFingerprint() {
        val key = publicKey()
        val metadata = DeviceIdentityMetadata.from(
            deviceId = "1".repeat(32),
            installationId = "2".repeat(32),
            publicKey = key,
            createdAtEpochMillis = 1L
        )

        assertTrue(metadata.matches(key))
        assertFalse(metadata.matches(publicKey(fingerprint = "b".repeat(64))))
        assertFalse(metadata.matches(publicKey(alias = "berkahpos-installation02")))
    }

    @Test
    fun metadataRejectsMalformedIdentityAndKeyFields() {
        org.junit.Assert.assertThrows(IllegalArgumentException::class.java) {
            DeviceIdentityMetadata(
                deviceId = "device-123",
                installationId = "2".repeat(32),
                keyAlias = "berkahpos-installation01",
                publicKeySpkiBase64Url = "cHVibGljLWtleS1zcGtp",
                fingerprintSha256Hex = "a".repeat(64),
                securityLevel = "SOFTWARE",
                hardwareBacked = false,
                strongBoxBacked = false,
                createdAtEpochMillis = 1L
            )
        }
    }
}
