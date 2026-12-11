package id.berkahtigaputeri.basicpos.ui.dashboard

import android.content.Intent
import android.net.Uri
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

@RunWith(AndroidJUnit4::class)
class DashboardPdfReportSharerTest {
    private val context
        get() = InstrumentationRegistry.getInstrumentation().targetContext

    @Test
    fun shareIntentUsesContentUriAndTemporaryReadPermission() {
        val reportDirectory = File(context.cacheDir, "reports").apply { mkdirs() }
        val reportFile = File(reportDirectory, "share-test.pdf").apply {
            writeText("%PDF-1.4")
        }

        try {
            val intent = DashboardPdfReportSharer(context).createShareIntent(reportFile)
            val uri = intent.getParcelableExtra<Uri>(Intent.EXTRA_STREAM)

            assertEquals(Intent.ACTION_SEND, intent.action)
            assertEquals("application/pdf", intent.type)
            assertNotNull(uri)
            val contentUri = requireNotNull(uri)
            assertEquals("content", contentUri.scheme)
            assertEquals("${context.packageName}.fileprovider", contentUri.authority)
            val sharedBytes = requireNotNull(context.contentResolver.openInputStream(contentUri)).use {
                it.readBytes()
            }
            assertArrayEquals(reportFile.readBytes(), sharedBytes)
            assertTrue((intent.flags and Intent.FLAG_GRANT_READ_URI_PERMISSION) != 0)
            assertTrue((intent.flags and Intent.FLAG_GRANT_WRITE_URI_PERMISSION) == 0)
            assertEquals(contentUri, intent.clipData?.getItemAt(0)?.uri)
        } finally {
            reportFile.delete()
        }
    }

    @Test
    fun fileOutsideReportCacheDirectoryCannotBeShared() {
        val reportFile = File(context.cacheDir, "outside-report.pdf").apply {
            writeText("%PDF-1.4")
        }

        try {
            assertThrows(IllegalArgumentException::class.java) {
                DashboardPdfReportSharer(context).createShareIntent(reportFile)
            }
        } finally {
            reportFile.delete()
        }
    }

    @Test
    fun nonPdfFileInsideReportCacheDirectoryCannotBeShared() {
        val reportDirectory = File(context.cacheDir, "reports").apply { mkdirs() }
        val reportFile = File(reportDirectory, "not-a-pdf.txt").apply {
            writeText("not a PDF")
        }

        try {
            assertThrows(IllegalArgumentException::class.java) {
                DashboardPdfReportSharer(context).createShareIntent(reportFile)
            }
        } finally {
            reportFile.delete()
        }
    }
}
