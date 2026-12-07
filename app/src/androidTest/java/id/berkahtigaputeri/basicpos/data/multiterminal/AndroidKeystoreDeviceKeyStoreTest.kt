package id.berkahtigaputeri.basicpos.data.multiterminal

import android.security.keystore.KeyProperties
import android.util.Base64
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.security.KeyFactory
import java.security.KeyStore
import java.security.PrivateKey
import java.security.Signature
import java.security.spec.X509EncodedKeySpec
import java.util.UUID

@RunWith(AndroidJUnit4::class)
class AndroidKeystoreDeviceKeyStoreTest {
    private val deviceKeyStore = AndroidKeystoreDeviceKeyStore()

    @Test
    fun createsIndependentNonExportableP256SigningKeys() {
        val firstAlias = testAlias()
        val secondAlias = testAlias()
        try {
            val first = deviceKeyStore.create(firstAlias)
            val second = deviceKeyStore.create(secondAlias)

            assertNotEquals(first.publicKeySpkiBase64Url, second.publicKeySpkiBase64Url)
            assertNotEquals(first.fingerprintSha256Hex, second.fingerprintSha256Hex)
            assertTrue(first.securityLevel in setOf(
                "STRONGBOX", "TRUSTED_ENVIRONMENT", "HARDWARE_BACKED", "SOFTWARE", "UNKNOWN"
            ))

            val keyStore = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
            val privateKey = keyStore.getKey(firstAlias, null) as PrivateKey
            assertNull("Android Keystore private key must be non-exportable", privateKey.encoded)

            val payload = "BERKAH-POS-DEVICE-IDENTITY-TEST".toByteArray(Charsets.UTF_8)
            val signature = deviceKeyStore.sign(firstAlias, payload)
            val firstPublicKey = KeyFactory.getInstance(KeyProperties.KEY_ALGORITHM_EC)
                .generatePublic(
                    X509EncodedKeySpec(
                        Base64.decode(
                            first.publicKeySpkiBase64Url,
                            Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING
                        )
                    )
                )
            val secondPublicKey = KeyFactory.getInstance(KeyProperties.KEY_ALGORITHM_EC)
                .generatePublic(
                    X509EncodedKeySpec(
                        Base64.decode(
                            second.publicKeySpkiBase64Url,
                            Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING
                        )
                    )
                )

            assertTrue(deviceKeyStore.verify(firstPublicKey, payload, signature))
            assertFalse(
                deviceKeyStore.verify(
                    firstPublicKey,
                    "BERKAH-POS-TAMPERED".toByteArray(Charsets.UTF_8),
                    signature
                )
            )
            assertFalse(deviceKeyStore.verify(secondPublicKey, payload, signature))
            assertTrue(
                first.fingerprintSha256Hex ==
                    deviceKeyStore.getExisting(firstAlias).fingerprintSha256Hex
            )
        } finally {
            runCatching { deviceKeyStore.delete(firstAlias) }
            runCatching { deviceKeyStore.delete(secondAlias) }
        }
    }

    @Test
    fun generatedKeySupportsRawEcdsaDigestRequiredByMutualTls() {
        val alias = testAlias()
        try {
            deviceKeyStore.create(alias)
            val keyStore = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
            val privateKey = keyStore.getKey(alias, null) as PrivateKey
            val publicKey = keyStore.getCertificate(alias).publicKey
            val digest = ByteArray(32) { index -> (index + 1).toByte() }

            val signature = Signature.getInstance("NONEwithECDSA").run {
                initSign(privateKey)
                update(digest)
                sign()
            }
            val verified = Signature.getInstance("NONEwithECDSA").run {
                initVerify(publicKey)
                update(digest)
                verify(signature)
            }

            assertTrue(
                "The non-exportable P-256 key must authorize raw pre-hashed ECDSA for TLS.",
                verified
            )
        } finally {
            runCatching { deviceKeyStore.delete(alias) }
        }
    }

    @Test
    fun missingAliasIsReportedAndNeverSilentlyRecreated() {
        val alias = testAlias()
        deviceKeyStore.delete(alias)

        val failure = org.junit.Assert.assertThrows(DeviceKeyException::class.java) {
            deviceKeyStore.getExisting(alias)
        }

        assertTrue(failure.reason == DeviceKeyFailureReason.KEY_MISSING)
        val keyStore = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        assertFalse(keyStore.containsAlias(alias))
    }

    private fun testAlias(): String =
        "berkahpos-test-" + UUID.randomUUID().toString().replace("-", "")
}
