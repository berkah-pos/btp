package id.berkahtigaputeri.basicpos.data.files

import java.io.File
import java.nio.file.Files
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class GeneratedPdfReportCacheCleanupTest {
    @Test
    fun removesOnlyGeneratedReportsOlderThanRetentionBoundary() {
        val root = Files.createTempDirectory("berkah-pdf-cache-test").toFile()
        try {
            val reports = File(root, "reports").apply { mkdirs() }
            val now = 2_000_000_000_000L
            val expired = File(reports, "berkah-pos-ringkasan-20261001_120000_000.pdf")
            val retained = File(reports, "berkah-pos-ringkasan-20261215_120000_000.pdf")
            val unrelated = File(reports, "user-document.pdf")
            val similarlyNamedText = File(reports, "berkah-pos-ringkasan-20261001_120000_000.txt")
            listOf(expired, retained, unrelated, similarlyNamedText).forEach { it.writeText("test") }
            expired.setLastModified(now - GeneratedPdfReportCacheCleanup.DEFAULT_RETENTION_MILLIS - 1L)
            retained.setLastModified(now - GeneratedPdfReportCacheCleanup.DEFAULT_RETENTION_MILLIS + 1L)
            unrelated.setLastModified(now - 90L * 24L * 60L * 60L * 1000L)
            similarlyNamedText.setLastModified(now - 90L * 24L * 60L * 60L * 1000L)

            val qrisDirectory = File(root, "qris-static").apply { mkdirs() }
            val qrisImage = File(qrisDirectory, "merchant.png").apply { writeText("image") }
            val backup = File(root, "merchant.btpbackup").apply { writeText("backup") }

            val removed = GeneratedPdfReportCacheCleanup(root).cleanExpiredReports(now)

            assertEquals(1, removed)
            assertFalse(expired.exists())
            assertTrue(retained.isFile)
            assertTrue(unrelated.isFile)
            assertTrue(similarlyNamedText.isFile)
            assertTrue(qrisImage.isFile)
            assertTrue(backup.isFile)
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun doesNotCreateReportDirectoryWhenNoReportsExist() {
        val root = Files.createTempDirectory("berkah-pdf-cache-empty").toFile()
        try {
            assertEquals(0, GeneratedPdfReportCacheCleanup(root).cleanExpiredReports(2_000_000_000_000L))
            assertFalse(File(root, "reports").exists())
        } finally {
            root.deleteRecursively()
        }
    }
}
