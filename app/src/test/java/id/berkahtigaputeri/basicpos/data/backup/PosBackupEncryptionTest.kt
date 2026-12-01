package id.berkahtigaputeri.basicpos.data.backup

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.assertThrows
import org.junit.Test

class PosBackupEncryptionTest {
    private val password = "TokoBerkah-Backup-2026".toCharArray()

    @Test
    fun encryptedBackupRoundTripsExactPayload() {
        val plaintext = """{"format":"BERKAH_POS_BACKUP","storeName":"Toko Berkah"}"""
            .toByteArray(Charsets.UTF_8)

        val encrypted = PosBackupEncryption.encrypt(plaintext, password.copyOf())

        assertTrue(PosBackupEncryption.isEncryptedBackup(encrypted))
        assertFalse(encrypted.contentEquals(plaintext))
        assertArrayEquals(
            plaintext,
            PosBackupEncryption.decrypt(encrypted, password.copyOf())
        )
    }

    @Test
    fun eachExportUsesFreshSaltAndInitializationVector() {
        val plaintext = "same backup".toByteArray(Charsets.UTF_8)
        val first = PosBackupEncryption.encrypt(plaintext, password.copyOf())
        val second = PosBackupEncryption.encrypt(plaintext, password.copyOf())

        assertNotEquals(first.toList(), second.toList())
        assertArrayEquals(
            plaintext,
            PosBackupEncryption.decrypt(first, password.copyOf())
        )
        assertArrayEquals(
            plaintext,
            PosBackupEncryption.decrypt(second, password.copyOf())
        )
    }

    @Test
    fun wrongPasswordCannotDecryptBackup() {
        val encrypted = PosBackupEncryption.encrypt(
            "sensitive backup".toByteArray(Charsets.UTF_8),
            password.copyOf()
        )

        assertThrows(IllegalArgumentException::class.java) {
            PosBackupEncryption.decrypt(
                encrypted,
                "DifferentPassword-2026".toCharArray()
            )
        }
    }

    @Test
    fun tamperedCiphertextIsRejectedByAuthenticationTag() {
        val encrypted = PosBackupEncryption.encrypt(
            "sensitive backup".toByteArray(Charsets.UTF_8),
            password.copyOf()
        )
        encrypted[encrypted.lastIndex] = (encrypted.last().toInt() xor 0x01).toByte()

        assertThrows(IllegalArgumentException::class.java) {
            PosBackupEncryption.decrypt(encrypted, password.copyOf())
        }
    }

    @Test
    fun truncatedEnvelopeIsRejectedBeforeDecryption() {
        val truncated = byteArrayOf(0x42, 0x54, 0x50, 0x42, 0x4B, 0x50, 0x30, 0x31)

        assertThrows(IllegalArgumentException::class.java) {
            PosBackupEncryption.decrypt(truncated, password.copyOf())
        }
    }

    @Test
    fun exportRejectsPasswordsBelowMinimumLength() {
        assertThrows(IllegalArgumentException::class.java) {
            PosBackupEncryption.encrypt(
                "backup".toByteArray(Charsets.UTF_8),
                "short".toCharArray()
            )
        }
    }

    @Test
    fun pbkdf2HmacSha256MatchesKnownTestVector() {
        val key = PosBackupEncryption.deriveKey(
            password = "password".toCharArray(),
            salt = "salt".toByteArray(Charsets.US_ASCII),
            iterations = 1
        )

        assertArrayEquals(
            byteArrayOf(
                0x12, 0x0f, 0xb6, 0xcf.toByte(), 0xfc.toByte(), 0xf8.toByte(), 0xb3.toByte(), 0x2c,
                0x43, 0xe7.toByte(), 0x22, 0x52, 0x56, 0xc4.toByte(), 0xf8.toByte(), 0x37,
                0xa8.toByte(), 0x65.toByte(), 0x48, 0xc9.toByte(), 0x2c, 0xcc.toByte(), 0x35,
                0x48, 0x08, 0x05, 0x98.toByte(), 0x7c, 0xb7.toByte(), 0x0b, 0xe1.toByte(), 0x7b
            ),
            key
        )
        key.fill(0)
    }
}
