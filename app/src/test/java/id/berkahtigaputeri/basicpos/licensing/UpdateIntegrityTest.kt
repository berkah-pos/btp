package id.berkahtigaputeri.basicpos.licensing

import id.berkahtigaputeri.basicpos.data.update.UpdateIntegrity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.nio.file.Files

class UpdateIntegrityTest {
    @Test
    fun streamsDownloadedBytesAndCalculatesExactSha256() {
        val bytes = "signed-production-apk-bytes".toByteArray()
        val file = File.createTempFile("berkah-update-", ".part")
        try {
            val result = UpdateIntegrity.copyAndHashSafely(
                ByteArrayInputStream(bytes),
                file,
                maximumBytes = 1024L
            )
            assertEquals(bytes.size.toLong(), result.bytesWritten)
            assertEquals(UpdateIntegrity.sha256(bytes), result.sha256)
            assertTrue(file.readBytes().contentEquals(bytes))
            assertTrue(UpdateIntegrity.matches(bytes, result.sha256))
            assertFalse(UpdateIntegrity.matches(bytes, "0".repeat(64)))
        } finally {
            file.delete()
        }
    }


    @Test
    fun failedPromotionPreservesPreviouslyVerifiedUpdateFile() {
        val directory = Files.createTempDirectory("berkah-update-preserve-").toFile()
        val previousVerifiedFile = File(directory, "berkah-pos-update-42.apk")
        val temporaryFile = File(directory, "berkah-pos-update-42.apk.download")
        val previousBytes = "previously-verified-apk".toByteArray()
        val replacementBytes = "replacement-apk".toByteArray()
        try {
            previousVerifiedFile.writeBytes(previousBytes)
            temporaryFile.writeBytes(replacementBytes)

            val promoted = UpdateIntegrity.promoteVerifiedDownload(
                temporaryFile,
                previousVerifiedFile,
                moveFile = { _: File, _: File -> false }
            )

            assertFalse(promoted)
            assertTrue(previousVerifiedFile.readBytes().contentEquals(previousBytes))
            assertTrue(temporaryFile.readBytes().contentEquals(replacementBytes))
        } finally {
            directory.deleteRecursively()
        }
    }

    @Test
    fun successfulPromotionReplacesPreviousVerifiedUpdateFile() {
        val directory = Files.createTempDirectory("berkah-update-promote-").toFile()
        val previousVerifiedFile = File(directory, "berkah-pos-update-43.apk")
        val temporaryFile = File(directory, "berkah-pos-update-43.apk.download")
        val previousBytes = "previously-verified-apk".toByteArray()
        val replacementBytes = "replacement-apk".toByteArray()
        try {
            previousVerifiedFile.writeBytes(previousBytes)
            temporaryFile.writeBytes(replacementBytes)

            val promoted = UpdateIntegrity.promoteVerifiedDownload(
                temporaryFile,
                previousVerifiedFile
            )

            assertTrue(promoted)
            assertTrue(previousVerifiedFile.readBytes().contentEquals(replacementBytes))
            assertFalse(temporaryFile.exists())
        } finally {
            directory.deleteRecursively()
        }
    }

    @Test
    fun deletesPartialOutputAfterOversizedOrInterruptedDownload() {
        val oversizedFile = File.createTempFile("berkah-update-large-", ".part")
        try {
            assertThrows(IllegalArgumentException::class.java) {
                UpdateIntegrity.copyAndHashSafely(
                    ByteArrayInputStream(ByteArray(20)),
                    oversizedFile,
                    maximumBytes = 10L
                )
            }
            assertFalse(oversizedFile.exists())
        } finally {
            oversizedFile.delete()
        }

        val interruptedFile = File.createTempFile("berkah-update-interrupted-", ".part")
        try {
            val interruptedInput = object : InputStream() {
                private var delivered = false

                override fun read(): Int {
                    if (delivered) throw IOException("stream interrupted")
                    delivered = true
                    return 1
                }

                override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
                    if (delivered) throw IOException("stream interrupted")
                    delivered = true
                    buffer[offset] = 1
                    return 1
                }
            }
            assertThrows(IOException::class.java) {
                UpdateIntegrity.copyAndHashSafely(
                    interruptedInput,
                    interruptedFile,
                    maximumBytes = 1024L
                )
            }
            assertFalse(interruptedFile.exists())
        } finally {
            interruptedFile.delete()
        }
    }
}
