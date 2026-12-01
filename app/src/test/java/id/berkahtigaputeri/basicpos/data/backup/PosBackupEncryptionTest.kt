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
    fun encryptionClearsCallerPasswordBuffer() {
        val suppliedPassword = "Backup-Password-2026".toCharArray()

        PosBackupEncryption.encrypt(
            "backup".toByteArray(Charsets.UTF_8),
            suppliedPassword
        )

        assertTrue(suppliedPassword.all { it == '\u0000' })
    }

    @Test
    fun failedDecryptionAlsoClearsCallerPasswordBuffer() {
        val encrypted = PosBackupEncryption.encrypt(
            "backup".toByteArray(Charsets.UTF_8),
            password.copyOf()
        )
        val wrongPassword = "Different-Password-2026".toCharArray()

        assertThrows(IllegalArgumentException::class.java) {
            PosBackupEncryption.decrypt(encrypted, wrongPassword)
        }
        assertTrue(wrongPassword.all { it == '\u0000' })
    }

    @Test
    fun legacyJsonIsRecognizedAsUnencryptedAndNotAsEnvelope() {
        val legacyJson = """{"format":"BERKAH_POS_BACKUP","schemaVersion":5}"""
            .toByteArray(Charsets.UTF_8)

        assertFalse(PosBackupEncryption.isEncryptedBackup(legacyJson))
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
    fun pbkdf2HmacSha256MatchesKnownTwoIterationTestVector() {
        val key = PosBackupEncryption.deriveKey(
            password = "password".toCharArray(),
            salt = "salt".toByteArray(Charsets.US_ASCII),
            iterations = 2
        )

        assertArrayEquals(
            byteArrayOf(
                0xae.toByte(), 0x4d, 0x0c, 0x95.toByte(), 0xaf.toByte(), 0x6b, 0x46,
                0xd3.toByte(), 0x2d, 0x0a, 0xdf.toByte(), 0xf9.toByte(), 0x28,
                0xf0.toByte(), 0x6d, 0xd0.toByte(), 0x2a, 0x30, 0x3f, 0x8e.toByte(),
                0xf3.toByte(), 0xc2.toByte(), 0x51, 0xdf.toByte(), 0xd6.toByte(),
                0xe2.toByte(), 0xd8.toByte(), 0x5a, 0x95.toByte(), 0x47, 0x4c, 0x43
            ),
            key
        )
        key.fill(0)
    }
}
