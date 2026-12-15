package id.berkahtigaputeri.basicpos.data.backup

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class PosBackupPayloadReaderTest {
    private val passphrase = "TokoBerkah-Backup-2026"

    @Test
    fun opensEncryptedBackupAndClearsSuppliedPassword() {
        val plaintext = """{"format":"BERKAH_POS_BACKUP","schemaVersion":5}"""
            .toByteArray(Charsets.UTF_8)
        val encrypted = PosBackupEncryption.encrypt(
            plaintext.copyOf(),
            passphrase.toCharArray()
        )
        val suppliedPassword = passphrase.toCharArray()

        val decoded = PosBackupPayloadReader.unwrap(encrypted, suppliedPassword)

        assertArrayEquals(plaintext, decoded)
        assertTrue(suppliedPassword.all { it == '\u0000' })
        decoded.fill(0)
        plaintext.fill(0)
    }

    @Test
    fun legacyJsonRemainsImportableWithoutPassword() {
        val legacyJson = """{"format":"BERKAH_POS_BACKUP","schemaVersion":5}"""
            .toByteArray(Charsets.UTF_8)

        val decoded = PosBackupPayloadReader.unwrap(legacyJson, null)

        assertArrayEquals(legacyJson, decoded)
        decoded.fill(0)
    }

    @Test
    fun encryptedBackupCannotBeOpenedWithoutPassword() {
        val encrypted = PosBackupEncryption.encrypt(
            "backup".toByteArray(Charsets.UTF_8),
            passphrase.toCharArray()
        )

        assertThrows(IllegalArgumentException::class.java) {
            PosBackupPayloadReader.unwrap(encrypted, null)
        }
        assertTrue(encrypted.all { it == 0.toByte() })
    }

    @Test
    fun plaintextLegacyBackupRejectsNonblankPasswordAndClearsBuffers() {
        val legacyJson = """{"format":"BERKAH_POS_BACKUP","schemaVersion":5}"""
            .toByteArray(Charsets.UTF_8)
        val suppliedPassword = passphrase.toCharArray()

        assertThrows(IllegalArgumentException::class.java) {
            PosBackupPayloadReader.unwrap(legacyJson, suppliedPassword)
        }

        assertTrue(suppliedPassword.all { it == '\u0000' })
        assertTrue(legacyJson.all { it == 0.toByte() })
    }

    @Test
    fun wrongPasswordRejectsEncryptedBackupAndClearsInput() {
        val encrypted = PosBackupEncryption.encrypt(
            "backup".toByteArray(Charsets.UTF_8),
            passphrase.toCharArray()
        )
        val wrongPassword = "WrongPassword-2026".toCharArray()

        assertThrows(IllegalArgumentException::class.java) {
            PosBackupPayloadReader.unwrap(encrypted, wrongPassword)
        }

        assertTrue(wrongPassword.all { it == '\u0000' })
        assertTrue(encrypted.all { it == 0.toByte() })
    }
}
