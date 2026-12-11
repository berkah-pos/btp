package id.berkahtigaputeri.basicpos.ui.dashboard

import android.content.ClipData
import android.content.Context
import android.content.Intent
import androidx.core.content.FileProvider
import java.io.File

/** Creates a read-only share intent for a generated Ringkasan PDF only. */
internal class DashboardPdfReportSharer(context: Context) {
    private val applicationContext = context.applicationContext
    private val reportDirectory = File(applicationContext.cacheDir, REPORTS_DIRECTORY).canonicalFile

    fun createShareIntent(reportFile: File): Intent {
        val canonicalFile = reportFile.canonicalFile
        require(canonicalFile.isFile) {
            "File laporan tidak ditemukan."
        }
        require(canonicalFile.extension.equals("pdf", ignoreCase = true)) {
            "Hanya file PDF yang dapat dibagikan."
        }
        require(canonicalFile.parentFile == reportDirectory) {
            "File harus berada di direktori cache laporan."
        }

        val contentUri = FileProvider.getUriForFile(
            applicationContext,
            "${applicationContext.packageName}.fileprovider",
            canonicalFile
        )

        return Intent(Intent.ACTION_SEND).apply {
            type = PDF_MIME_TYPE
            putExtra(Intent.EXTRA_STREAM, contentUri)
            clipData = ClipData.newUri(
                applicationContext.contentResolver,
                "Ringkasan PDF",
                contentUri
            )
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
    }

    private companion object {
        const val REPORTS_DIRECTORY = "reports"
        const val PDF_MIME_TYPE = "application/pdf"
    }
}
