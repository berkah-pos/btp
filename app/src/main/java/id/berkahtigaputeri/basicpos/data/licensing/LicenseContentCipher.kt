package id.berkahtigaputeri.basicpos.data.licensing

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.nio.charset.StandardCharsets
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Encrypts the complete signed .btplic envelope at rest. This protects its email, HWID,
 * dates and status-bearing payload in app-private storage using a non-exportable Keystore key.
 */
internal class LicenseContentCipher(
    private val keyAlias: String = DEFAULT_KEY_ALIAS
) {
    fun encrypt(plainText: String): String {
        val key = getOrCreateKey(createIfMissing = true)
            ?: error("Android Keystore tidak menyediakan kunci enkripsi lisensi.")
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, key)
        cipher.updateAAD(AAD)
        val encrypted = cipher.doFinal(plainText.toByteArray(StandardCharsets.UTF_8))
        val envelope = ByteArray(cipher.iv.size + encrypted.size)
        System.arraycopy(cipher.iv, 0, envelope, 0, cipher.iv.size)
        System.arraycopy(encrypted, 0, envelope, cipher.iv.size, encrypted.size)
        return PREFIX + Base64.encodeToString(envelope, Base64.NO_WRAP)
            .also { envelope.fill(0); encrypted.fill(0) }
    }

    fun decrypt(stored: String): String {
        require(stored.startsWith(PREFIX)) { "Format penyimpanan lisensi terenkripsi tidak valid." }
        val key = getOrCreateKey(createIfMissing = false)
            ?: error("Kunci Android Keystore untuk lisensi tidak tersedia.")
        val encoded = stored.removePrefix(PREFIX)
        val envelope = Base64.decode(encoded, Base64.NO_WRAP)
        require(envelope.size >= IV_BYTES + TAG_BYTES) { "Data lisensi terenkripsi terpotong." }
        val iv = envelope.copyOfRange(0, IV_BYTES)
        val ciphertext = envelope.copyOfRange(IV_BYTES, envelope.size)
        try {
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(TAG_BITS, iv))
            cipher.updateAAD(AAD)
            val plain = cipher.doFinal(ciphertext)
            return try {
                String(plain, StandardCharsets.UTF_8)
            } finally {
                plain.fill(0)
            }
        } finally {
            iv.fill(0)
            ciphertext.fill(0)
            envelope.fill(0)
        }
    }

    fun isEncrypted(value: String): Boolean = value.startsWith(PREFIX)

    private fun getOrCreateKey(createIfMissing: Boolean): SecretKey? {
        val keyStore = KeyStore.getInstance(ANDROID_KEY_STORE).apply { load(null) }
        val existing = keyStore.getKey(keyAlias, null) as? SecretKey
        if (existing != null) return existing
        if (!createIfMissing) return null
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEY_STORE)
        generator.init(
            KeyGenParameterSpec.Builder(
                keyAlias,
                KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
            )
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setRandomizedEncryptionRequired(true)
                .setKeySize(256)
                .build()
        )
        return generator.generateKey()
    }

    private companion object {
        const val PREFIX = "enc:v1:"
        const val DEFAULT_KEY_ALIAS = "berkah_pos_license_content_v1"
        const val ANDROID_KEY_STORE = "AndroidKeyStore"
        const val TRANSFORMATION = "AES/GCM/NoPadding"
        const val IV_BYTES = 12
        const val TAG_BITS = 128
        const val TAG_BYTES = TAG_BITS / 8
        val AAD = "BERKAH-POS-LICENSE-CONTENT-V1".toByteArray(StandardCharsets.UTF_8)
    }
}
