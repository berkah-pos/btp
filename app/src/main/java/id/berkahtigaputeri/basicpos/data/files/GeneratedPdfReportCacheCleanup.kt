package id.berkahtigaputeri.basicpos.data.files

import java.io.File

/**
 * Removes only generated Ringkasan PDFs that have exceeded the retention boundary.
 *
 * Run at application startup, not while a share intent is being handed to another app.
 * Recent files remain available to Android Sharesheet/FileProvider readers; unrelated cache
 * content, user-selected backups, and QRIS images are never candidates for deletion.
 */
internal class GeneratedPdfReportCacheCleanup(
    private val cacheDirectory: File,
    private val retentionMillis: Long = DEFAULT_RETENTION_MILLIS
) {
    init {
        require(retentionMillis > 0L) { "PDF cache retention must be positive." }
    }

    fun cleanExpiredReports(nowEpochMillis: Long = System.currentTimeMillis()): Int {
        val reportDirectory = File(cacheDirectory, REPORT_DIRECTORY).canonicalFile
        if (!reportDirectory.isDirectory) return 0

        val cutoffEpochMillis = runCatching {
            Math.subtractExact(nowEpochMillis, retentionMillis)
        }.getOrDefault(Long.MIN_VALUE)

        var removedCount = 0
        reportDirectory.listFiles()?.forEach { candidate ->
            val canonicalCandidate = runCatching { candidate.canonicalFile }.getOrNull()
                ?: return@forEach

            // Refuse directories, symlinks escaping the report folder, and arbitrary PDF files.
            if (!candidate.isFile || canonicalCandidate.parentFile != reportDirectory) {
                return@forEach
            }
            if (!GENERATED_REPORT_NAME.matches(candidate.name)) return@forEach

            val lastModified = candidate.lastModified()
            if (lastModified <= 0L || lastModified > nowEpochMillis) return@forEach
            if (lastModified > cutoffEpochMillis) return@forEach

            if (candidate.delete()) removedCount += 1
        }
        return removedCount
    }

    companion object {
        const val DEFAULT_RETENTION_DAYS = 30L
        const val DEFAULT_RETENTION_MILLIS =
            DEFAULT_RETENTION_DAYS * 24L * 60L * 60L * 1000L
        private const val REPORT_DIRECTORY = "reports"
        private val GENERATED_REPORT_NAME =
            Regex("""^berkah-pos-ringkasan-\\d{8}_\\d{6}_\\d{3}\\.pdf$""")
    }
}
