package id.berkahtigaputeri.basicpos.data.multiterminal

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import java.security.KeyPairGenerator
import java.security.KeyStore
import java.security.MessageDigest
import java.security.Signature
import java.security.spec.ECGenParameterSpec
import java.util.Base64

data class DevicePublicKey(
    val keyAlias: String,
    val publicKeySpkiBase64Url: String,
    val fingerprintSha256Hex: String
)

/**
 * Holds the installation's EC private key inside Android Keystore.
 *
 * The private key is never returned, serialized, backed up or sent to the website.
 * Only the public SubjectPublicKeyInfo and SHA-256 fingerprint may leave the device.
 */
class AndroidKeystoreDeviceKeyStore {
    fun getOrCreate(keyAlias: String): DevicePublicKey {
        require(keyAlias.matches(Regex("berkahpos-[A-Za-z0-9_-]{8,96}"))) {
            "Alias kunci terminal tidak valid."
        }
        val keyStore = loadKeyStore()
        if (!keyStore.containsAlias(keyAlias)) {
            val generator = KeyPairGenerator.getInstance(
                KeyProperties.KEY_ALGORITHM_EC,
                ANDROID_KEYSTORE
            )
            val spec = KeyGenParameterSpec.Builder(
                keyAlias,
                KeyProperties.PURPOSE_SIGN or KeyProperties.PURPOSE_VERIFY
            )
                .setAlgorithmParameterSpec(ECGenParameterSpec("secp256r1"))
                .setDigests(KeyProperties.DIGEST_SHA256)
                .setUserAuthenticationRequired(false)
                .build()
            generator.initialize(spec)
            generator.generateKeyPair()
        }
        val certificate = keyStore.getCertificate(keyAlias)
            ?: throw IllegalStateException("Public key terminal tidak tersedia.")
        val encoded = certificate.publicKey.encoded
            ?: throw IllegalStateException("Public key terminal tidak dapat dienkode.")
        val fingerprint = MessageDigest.getInstance("SHA-256")
            .digest(encoded)
            .joinToString("") { byte -> "%02x".format(byte) }
        return DevicePublicKey(
            keyAlias = keyAlias,
            publicKeySpkiBase64Url = Base64.getUrlEncoder().withoutPadding().encodeToString(encoded),
            fingerprintSha256Hex = fingerprint
        )
    }

    fun sign(keyAlias: String, payload: ByteArray): ByteArray {
        require(payload.isNotEmpty()) { "Payload tanda tangan tidak boleh kosong." }
        val key = loadKeyStore().getKey(keyAlias, null)
            ?: throw IllegalStateException("Private key terminal tidak ditemukan di Android Keystore.")
        val signer = Signature.getInstance(SIGNATURE_ALGORITHM)
        signer.initSign(key as java.security.PrivateKey)
        signer.update(payload)
        return signer.sign()
    }

    fun verify(publicKey: java.security.PublicKey, payload: ByteArray, signature: ByteArray): Boolean {
        if (payload.isEmpty() || signature.isEmpty()) return false
        return runCatching {
            Signature.getInstance(SIGNATURE_ALGORITHM).run {
                initVerify(publicKey)
                update(payload)
                verify(signature)
            }
        }.getOrDefault(false)
    }

    private fun loadKeyStore(): KeyStore =
        KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }

    private companion object {
        const val ANDROID_KEYSTORE = "AndroidKeyStore"
        const val SIGNATURE_ALGORITHM = "SHA256withECDSA"
    }
}
