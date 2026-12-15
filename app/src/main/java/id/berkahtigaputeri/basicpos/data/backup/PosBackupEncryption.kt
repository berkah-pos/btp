package id.berkahtigaputeri.basicpos.data.backup

import java.nio.CharBuffer
import java.nio.charset.CodingErrorAction
import java.nio.charset.StandardCharsets
import java.security.GeneralSecurityException
import java.security.SecureRandom
import javax.crypto.AEADBadTagException
import javax.crypto.Cipher
import javax.crypto.Mac
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * Portable, authenticated encryption for backup files.
 *
 * Format v1: 8-byte magic || 16-byte random salt || 12-byte random GCM IV ||
 * AES-256-GCM ciphertext (including the 16-byte authentication tag).
 *
 * PBKDF2-HMAC-SHA256 is implemented with the platform HmacSHA256 primitive so
 * it remains available on the app's minimum API level (24).
 */
internal object PosBackupEncryption {
    private const val PBKDF2_ITERATIONS = 600_000
    private const val KEY_BYTES = 32
    private const val SALT_BYTES = 16
    private const val IV_BYTES = 12
    private const val TAG_BITS = 128
    private const val TAG_BYTES = TAG_BITS / 8

    const val MIN_PASSWORD_LENGTH = 12
    const val MAX_PASSWORD_LENGTH = 128
    const val ENVELOPE_OVERHEAD_BYTES = 8 + SALT_BYTES + IV_BYTES + TAG_BYTES

    private val magic = byteArrayOf(
        0x42, 0x54, 0x50, 0x42, 0x4B, 0x50, 0x30, 0x31
    ) // "BTPBKP01"

    fun isEncryptedBackup(payload: ByteArray): Boolean =
        payload.size >= magic.size &&
            magic.indices.all { index -> payload[index] == magic[index] }

    fun encrypt(plaintext: ByteArray, password: CharArray): ByteArray {
        try {
            validatePassword(password)
            require(plaintext.isNotEmpty()) { "Data backup kosong dan tidak dapat dienkripsi." }

            val salt = ByteArray(SALT_BYTES).also(SecureRandom()::nextBytes)
            val iv = ByteArray(IV_BYTES).also(SecureRandom()::nextBytes)
            val header = magic + salt + iv
            val key = deriveKey(password, salt, PBKDF2_ITERATIONS)
            try {
                val cipher = Cipher.getInstance("AES/GCM/NoPadding")
                cipher.init(
                    Cipher.ENCRYPT_MODE,
                    SecretKeySpec(key, "AES"),
                    GCMParameterSpec(TAG_BITS, iv)
                )
                cipher.updateAAD(header)
                val ciphertext = cipher.doFinal(plaintext)
                return header + ciphertext
            } finally {
                key.fill(0)
            }
        } finally {
            password.fill('\u0000')
        }
    }

    fun decrypt(envelope: ByteArray, password: CharArray): ByteArray {
        try {
            require(isEncryptedBackup(envelope)) {
                "Format file backup terenkripsi tidak dikenali."
            }
            require(envelope.size >= ENVELOPE_OVERHEAD_BYTES) {
                "File backup terenkripsi terpotong atau tidak lengkap."
            }
            validatePassword(password)

            val headerLength = magic.size + SALT_BYTES + IV_BYTES
            val header = envelope.copyOfRange(0, headerLength)
            val salt = envelope.copyOfRange(magic.size, magic.size + SALT_BYTES)
            val iv = envelope.copyOfRange(magic.size + SALT_BYTES, headerLength)
            val ciphertext = envelope.copyOfRange(headerLength, envelope.size)
            val key = deriveKey(password, salt, PBKDF2_ITERATIONS)
            try {
                val cipher = Cipher.getInstance("AES/GCM/NoPadding")
                cipher.init(
                    Cipher.DECRYPT_MODE,
                    SecretKeySpec(key, "AES"),
                    GCMParameterSpec(TAG_BITS, iv)
                )
                cipher.updateAAD(header)
                return try {
                    cipher.doFinal(ciphertext)
                } catch (error: AEADBadTagException) {
                    throw IllegalArgumentException(
                        "Kata sandi salah atau file backup terenkripsi rusak.",
                        error
                    )
                } catch (error: GeneralSecurityException) {
                    throw IllegalArgumentException(
                        "File backup terenkripsi tidak dapat dibuka atau telah rusak.",
                        error
                    )
                }
            } finally {
                key.fill(0)
                salt.fill(0)
                iv.fill(0)
                ciphertext.fill(0)
            }
        } finally {
            password.fill('\u0000')
        }
    }

    internal fun deriveKey(
        password: CharArray,
        salt: ByteArray,
        iterations: Int
    ): ByteArray {
        require(iterations > 0) { "Jumlah iterasi PBKDF2 harus lebih dari nol." }
        require(salt.isNotEmpty()) { "Salt PBKDF2 tidak boleh kosong." }

        val passwordBytes = try {
            val encoded = StandardCharsets.UTF_8.newEncoder()
                .onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT)
                .encode(CharBuffer.wrap(password))
            try {
                ByteArray(encoded.remaining()).also(encoded::get)
            } finally {
                if (encoded.hasArray()) encoded.array().fill(0)
            }
        } catch (error: Exception) {
            throw IllegalArgumentException("Kata sandi backup bukan teks yang valid.", error)
        }

        val block = ByteArray(salt.size + 4)
        salt.copyInto(block)
        block[block.lastIndex - 3] = 0
        block[block.lastIndex - 2] = 0
        block[block.lastIndex - 1] = 0
        block[block.lastIndex] = 1

        var u = ByteArray(KEY_BYTES)
        var next = ByteArray(KEY_BYTES)
        try {
            val mac = Mac.getInstance("HmacSHA256")
            mac.init(SecretKeySpec(passwordBytes, "HmacSHA256"))
            mac.update(block)
            mac.doFinal(u, 0)

            val result = u.copyOf()
            repeat(iterations - 1) {
                mac.update(u)
                mac.doFinal(next, 0)
                for (index in result.indices) {
                    result[index] = (result[index].toInt() xor next[index].toInt()).toByte()
                }
                val previous = u
                u = next
                next = previous
            }
            return result
        } finally {
            passwordBytes.fill(0)
            block.fill(0)
            u.fill(0)
            next.fill(0)
        }
    }

    private fun validatePassword(password: CharArray) {
        require(password.size in MIN_PASSWORD_LENGTH..MAX_PASSWORD_LENGTH) {
            "Kata sandi backup harus terdiri dari 12 sampai 128 karakter."
        }
    }
}
