package id.berkahtigaputeri.basicpos.ui.dashboard

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Typeface
import android.graphics.pdf.PdfDocument
import id.berkahtigaputeri.basicpos.core.money.Rupiah
import id.berkahtigaputeri.basicpos.core.money.formatIdr
import id.berkahtigaputeri.basicpos.domain.model.DashboardSummary
import id.berkahtigaputeri.basicpos.domain.model.PaymentStatus
import id.berkahtigaputeri.basicpos.domain.model.SaleSummary
import id.berkahtigaputeri.basicpos.domain.model.ProductCoverageStatus
import id.berkahtigaputeri.basicpos.domain.model.SalesAnomalyMetric
import id.berkahtigaputeri.basicpos.domain.model.SalesForecastStatus
import id.berkahtigaputeri.basicpos.domain.model.SalesGrowthCandle
import id.berkahtigaputeri.basicpos.domain.model.SalesPeriodType
import java.io.File
import java.io.FileOutputStream
import java.math.BigDecimal
import java.math.RoundingMode
import java.text.NumberFormat
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.TimeZone

internal data class DashboardPdfReportData(
    val summary: DashboardSummary?,
    val salesGrowth: SalesGrowthUiState,
    val predictive: PredictiveIntelligenceUiState,
    val selectedSalesPeriod: SalesPeriodType,
    val generatedAtEpochMillis: Long
)

internal fun dashboardSummaryReportRows(summary: DashboardSummary): List<Pair<String, String>> = listOf(
    "Total nilai transaksi terkonfirmasi hari ini (termasuk pajak)" to
        Rupiah.from(summary.totalSalesTodayRupiah).formatIdr(),
    "Transaksi terkonfirmasi hari ini" to summary.transactionCountToday.toString(),
    "QRIS menunggu verifikasi" to "${summary.pendingQrisTransactionCount} transaksi",
    "Total tagihan QRIS menunggu verifikasi" to
        Rupiah.from(summary.pendingQrisTotalRupiah).formatIdr(),
    "Catatan pembayaran pending" to
        "Mencakup QRIS Statis dan QRIS Transfer Pribadi yang masih pending, termasuk hari sebelumnya; tidak masuk omzet atau laba sampai pembayaran dikonfirmasi.",
    "Total produk" to summary.productCount.toString(),
    "Stok rendah" to summary.lowStockCount.toString(),
    "Ambang stok rendah" to "${summary.lowStockThreshold} unit"
)

internal fun dashboardPaymentStatusLabel(status: PaymentStatus): String = when (status) {
    PaymentStatus.PAID -> "PAID"
    PaymentStatus.PENDING_VERIFICATION -> "Menunggu verifikasi"
}

private fun dashboardPaymentConfirmationTimestamp(epochMillis: Long): String =
    SimpleDateFormat("dd MMM yyyy, HH:mm", Locale.forLanguageTag("id-ID"))
        .format(Date(epochMillis))

internal fun dashboardRecentTransactionReportRows(
    transaction: SaleSummary
): List<Pair<String, String>> = buildList {
    add("Metode pembayaran" to transaction.paymentMethod.label)
    add("Nilai tagihan" to Rupiah.from(transaction.totalRupiah).formatIdr())
    add("Status pembayaran" to dashboardPaymentStatusLabel(transaction.paymentStatus))
    transaction.paymentConfirmedAtEpochMillis?.let { confirmedAt ->
        add("Waktu konfirmasi" to dashboardPaymentConfirmationTimestamp(confirmedAt))
    }
}

/** Creates a PDF using only the data already held by the Ringkasan dashboard. */
internal class DashboardPdfReportGenerator(context: Context) {
    private val cacheDirectory = File(context.applicationContext.cacheDir, "reports")

    fun generate(report: DashboardPdfReportData): File {
        val document = PdfDocument()
        val fileName = "berkah-pos-ringkasan-${SimpleDateFormat("yyyyMMdd_HHmmss_SSS", Locale.ROOT)
            .format(Date(report.generatedAtEpochMillis))}.pdf"
        val outputFile = File(cacheDirectory, fileName)

        try {
            val writer = DashboardPdfWriter(document)
            writeReport(writer, report)
            writer.finish()

            if (!cacheDirectory.isDirectory && !cacheDirectory.mkdirs()) {
                throw IllegalStateException("Direktori cache laporan tidak dapat dibuat.")
            }
            FileOutputStream(outputFile).use { output ->
                document.writeTo(output)
            }
            return outputFile
        } catch (failure: Throwable) {
            outputFile.delete()
            throw failure
        } finally {
            document.close()
        }
    }

    private fun writeReport(writer: DashboardPdfWriter, report: DashboardPdfReportData) {
        writer.title("BERKAH POS")
        writer.heading("Laporan Ringkasan Usaha")
        writer.paragraph("Dibuat pada: ${formatTimestamp(report.generatedAtEpochMillis)}")
        writer.paragraph("Periode laporan: ${formatReportingPeriod(report.generatedAtEpochMillis)}")
        writer.paragraph("Sumber: data lokal yang tersedia pada halaman Ringkasan.")

        writeSummary(writer, report.summary)
        writeSalesGrowth(writer, report.selectedSalesPeriod, report.salesGrowth)
        writePredictiveIntelligence(writer, report.predictive)
        writeLowStock(writer, report.summary)
        writeRecentTransactions(writer, report.summary)
    }

    private fun writeSummary(writer: DashboardPdfWriter, summary: DashboardSummary?) {
        writer.section("Ringkasan usaha")
        if (summary == null) {
            writer.paragraph("Data ringkasan belum tersedia saat laporan dibuat.")
            return
        }

        dashboardSummaryReportRows(summary).forEach { (label, value) ->
            writer.labelValue(label, value)
        }
    }

    private fun writeSalesGrowth(
        writer: DashboardPdfWriter,
        selectedPeriod: SalesPeriodType,
        state: SalesGrowthUiState
    ) {
        writer.section("Analisis pertumbuhan penjualan")
        when (state) {
            SalesGrowthUiState.Loading -> {
                writer.paragraph("Analisis pertumbuhan penjualan belum tersedia saat laporan dibuat.")
            }
            is SalesGrowthUiState.Error -> {
                writer.paragraph("Analisis pertumbuhan penjualan tidak tersedia: ${state.message}")
            }
            is SalesGrowthUiState.Available -> {
                writeGrowthSummary(
                    writer,
                    state.summary.periodType,
                    state.summary.candles,
                    state.selectedCandle,
                    state.selectedInsight.interpretation,
                    state.selectedInsight.historicalDirection,
                    state.selectedInsight.recommendation,
                    hasRecordedSales = true
                )
            }
            is SalesGrowthUiState.Empty -> {
                writeGrowthSummary(
                    writer,
                    state.summary.periodType,
                    state.summary.candles,
                    state.selectedCandle,
                    state.selectedInsight.interpretation,
                    state.selectedInsight.historicalDirection,
                    state.selectedInsight.recommendation,
                    hasRecordedSales = false
                )
            }
        }
        if (state is SalesGrowthUiState.Loading || state is SalesGrowthUiState.Error) {
            writer.labelValue("Periode yang dipilih", selectedPeriod.label)
        }
    }

    private fun writeGrowthSummary(
        writer: DashboardPdfWriter,
        periodType: SalesPeriodType,
        candles: List<SalesGrowthCandle>,
        selectedCandle: SalesGrowthCandle,
        interpretation: String,
        historicalDirection: String?,
        recommendation: String,
        hasRecordedSales: Boolean
    ) {
        writer.labelValue("Periode analisis", periodType.label)
        if (!hasRecordedSales) {
            writer.paragraph("Belum ada penjualan tercatat pada rentang analisis ini.")
        }

        writer.paragraph("Riwayat periode yang ditampilkan:")
        if (candles.isEmpty()) {
            writer.paragraph("Data periode pertumbuhan belum tersedia.")
        } else {
            candles.forEach { candle ->
                writer.paragraph(
                    "${formatDate(candle.periodStartEpochMillis)} – " +
                        "${formatDate(candle.periodEndExclusiveEpochMillis - 1L)} | " +
                        "Open ${Rupiah.from(candle.openSalesAmountRupiah).formatIdr()} | " +
                        "Close ${Rupiah.from(candle.closeSalesAmountRupiah).formatIdr()} | " +
                        "Pertumbuhan ${formatGrowth(candle)}"
                )
            }
        }

        writer.paragraph("Detail periode terpilih:")
        writer.labelValue(
            "Periode pembanding",
            formatHalfOpenPeriod(
                selectedCandle.comparisonStartEpochMillis,
                selectedCandle.comparisonEndExclusiveEpochMillis
            )
        )
        writer.labelValue(
            "Periode terpilih",
            formatHalfOpenPeriod(
                selectedCandle.periodStartEpochMillis,
                selectedCandle.selectedEndExclusiveEpochMillis
            )
        )
        writer.labelValue(
            "Nilai pembanding (Open)",
            Rupiah.from(selectedCandle.openSalesAmountRupiah).formatIdr()
        )
        writer.labelValue(
            "Nilai terpilih (Close)",
            Rupiah.from(selectedCandle.closeSalesAmountRupiah).formatIdr()
        )
        writer.labelValue("Selisih", formatSignedRupiah(selectedCandle.differenceRupiah))
        writer.labelValue("Pertumbuhan", formatGrowth(selectedCandle))
        writer.labelValue(
            "Jumlah transaksi pembanding",
            selectedCandle.openTransactionCount.toString()
        )
        writer.labelValue(
            "Jumlah transaksi terpilih",
            selectedCandle.closeTransactionCount.toString()
        )
        writer.paragraph("Insight: $interpretation")
        historicalDirection?.let { writer.paragraph("Arah historis: $it") }
        writer.paragraph("Rekomendasi: $recommendation")
    }

    private fun writePredictiveIntelligence(
        writer: DashboardPdfWriter,
        state: PredictiveIntelligenceUiState
    ) {
        writer.section("Prediksi dan pemantauan")
        when (state) {
            PredictiveIntelligenceUiState.Loading -> {
                writer.paragraph("Analisis prediktif belum tersedia saat laporan dibuat.")
            }
            is PredictiveIntelligenceUiState.Error -> {
                writer.paragraph("Analisis prediktif tidak tersedia: ${state.message}")
            }
            is PredictiveIntelligenceUiState.Available -> {
                val summary = state.summary
                val forecast = summary.forecast

                writer.subsection("Prediksi omzet")
                when (forecast.status) {
                    SalesForecastStatus.INSUFFICIENT_HISTORY -> {
                        writer.paragraph(
                            if (forecast.historyCoverageDays == 0) {
                                "Belum ada riwayat transaksi yang tersedia untuk membuat prediksi."
                            } else {
                                "Riwayat belum cukup untuk membuat prediksi. " +
                                    "Diperlukan minimal 56 hari kalender lengkap; " +
                                    "tersedia ${forecast.historyCoverageDays} hari."
                            }
                        )
                    }
                    SalesForecastStatus.NO_RECORDED_SALES -> {
                        writer.paragraph(
                            "Tidak ada transaksi atau omzet tercatat pada riwayat lengkap yang dianalisis. Prediksi belum dibuat."
                        )
                    }
                    SalesForecastStatus.AVAILABLE -> {
                        writer.labelValue(
                            "Estimasi omzet 7 hari berikutnya",
                            forecast.totalForecastRupiah?.let { Rupiah.from(it).formatIdr() }
                                ?: "Tidak tersedia"
                        )
                        if (forecast.dailyForecasts.isEmpty()) {
                            writer.paragraph("Rincian prediksi harian tidak tersedia.")
                        } else {
                            forecast.dailyForecasts.forEach { daily ->
                                writer.labelValue(
                                    daily.day.localDate,
                                    Rupiah.from(daily.turnoverRupiah).formatIdr()
                                )
                            }
                        }
                        writer.labelValue("Metode", forecast.method?.label ?: "Tidak tersedia")
                    }
                }
                writer.labelValue("Cakupan riwayat", "${forecast.historyCoverageDays} hari")
                writer.labelValue(
                    "Rentang riwayat",
                    "${forecast.coverageStartDate ?: "—"} sampai ${forecast.coverageEndDate ?: "—"}"
                )
                forecast.historicalMaeRupiah?.let { mae ->
                    writer.labelValue(
                        "MAE pengujian historis",
                        Rupiah.from(mae.setScale(0, RoundingMode.HALF_UP).longValueExact()).formatIdr() +
                            " per hari"
                    )
                }
                writer.paragraph(forecast.explanation)
                writer.paragraph("Hasil prediksi merupakan estimasi berdasarkan pola historis, bukan jaminan omzet.")

                writer.subsection("Pemantauan laju penjualan produk")
                if (summary.productVelocity.isEmpty()) {
                    writer.paragraph("Belum ada produk yang dapat dianalisis.")
                } else {
                    summary.productVelocity.forEach { product ->
                        writer.paragraph(
                            product.productName +
                                (product.sku?.takeIf(String::isNotBlank)?.let { " (SKU: $it)" } ?: "")
                        )
                        writer.labelValue("Status", productCoverageStatusLabel(product.status))
                        writer.labelValue(
                            "Penjualan dalam jendela analisis",
                            "${product.unitsSoldInWindow} unit pada ${product.distinctSalesDates} hari berbeda"
                        )
                        writer.labelValue("Stok saat ini", "${product.currentStockQuantity} unit")
                        product.averageUnitsPerCalendarDay?.let {
                            writer.labelValue("Rata-rata per hari", "${formatDecimal(it)} unit")
                        }
                        product.estimatedCoverageDays?.let {
                            writer.labelValue("Estimasi cakupan stok", "${formatDecimal(it)} hari")
                        }
                        writer.paragraph(product.explanation)
                    }
                }
                writer.paragraph(
                    "Estimasi cakupan stok mengasumsikan laju penjualan tercatat berlanjut; " +
                        "stok masuk, penyesuaian stok, atau perubahan ketersediaan produk tidak diperhitungkan."
                )

                writer.subsection("Pola penjualan tidak biasa")
                val anomalies = summary.anomalies
                writer.labelValue(
                    "Evaluasi metrik yang memenuhi syarat",
                    anomalies.eligibleMetricEvaluations.toString()
                )
                writer.labelValue(
                    "Evaluasi dengan data pembanding belum cukup",
                    anomalies.insufficientBaselineEvaluations.toString()
                )
                writer.labelValue(
                    "Evaluasi tanpa variasi MAD",
                    anomalies.zeroMadEvaluations.toString()
                )
                if (anomalies.candidates.isEmpty()) {
                    writer.paragraph(
                        if (anomalies.eligibleMetricEvaluations == 0) {
                            "Riwayat pembanding pada hari lokal yang sama belum cukup atau tidak memiliki variasi untuk diuji."
                        } else {
                            "Belum ada kandidat pola tidak biasa yang memenuhi ambang statistik."
                        }
                    )
                } else {
                    anomalies.candidates.forEach { candidate ->
                        writer.paragraph("${candidate.day.localDate} — ${candidate.metric.label}")
                        writer.labelValue(
                            "Nilai teramati",
                            formatAnomalyValue(candidate.metric, candidate.observedValue)
                        )
                        writer.labelValue(
                            "Median pembanding",
                            formatAnomalyMedian(candidate.metric, candidate.historicalMedian)
                        )
                        writer.labelValue(
                            "Skor deviasi",
                            "${formatDecimal(candidate.modifiedZScore)} (n=${candidate.baselineObservationCount})"
                        )
                    }
                }
                writer.paragraph(
                    "Kandidat anomali perlu diperiksa. Hasil ini bukan bukti penyebab atau pelanggaran."
                )
            }
        }
    }

    private fun writeLowStock(writer: DashboardPdfWriter, summary: DashboardSummary?) {
        writer.section("Produk dengan stok rendah")
        if (summary == null) {
            writer.paragraph("Informasi stok rendah belum tersedia saat laporan dibuat.")
            return
        }

        if (summary.lowStockProducts.isEmpty()) {
            writer.paragraph(
                "Tidak ada produk dengan stok ${summary.lowStockThreshold} unit atau kurang."
            )
        } else {
            summary.lowStockProducts.forEach { product ->
                writer.paragraph("${product.name} — ${product.stockQuantity} unit")
            }
        }
    }

    private fun writeRecentTransactions(writer: DashboardPdfWriter, summary: DashboardSummary?) {
        writer.section("Transaksi terbaru")
        if (summary == null) {
            writer.paragraph("Data transaksi terbaru belum tersedia saat laporan dibuat.")
            return
        }

        if (summary.recentTransactions.isEmpty()) {
            writer.paragraph("Belum ada transaksi tersimpan.")
            return
        }

        summary.recentTransactions.forEach { transaction ->
            writer.paragraph(transaction.transactionNumber)
            writer.labelValue("Tanggal", formatTimestamp(transaction.createdAtEpochMillis))
            dashboardRecentTransactionReportRows(transaction).forEach { (label, value) ->
                writer.labelValue(label, value)
            }
        }
    }

    private fun formatReportingPeriod(generatedAtEpochMillis: Long): String {
        val startOfDay = Calendar.getInstance().apply {
            timeInMillis = generatedAtEpochMillis
            set(Calendar.HOUR_OF_DAY, 0)
            set(Calendar.MINUTE, 0)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
        }.timeInMillis
        return "${formatTimestamp(startOfDay)} – ${formatTimestamp(generatedAtEpochMillis)} (waktu lokal)"
    }

    private fun formatTimestamp(epochMillis: Long): String =
        dateFormatter("dd MMM yyyy, HH:mm").format(Date(epochMillis))

    private fun formatDate(epochMillis: Long): String =
        dateFormatter("dd MMM yyyy").format(Date(epochMillis))

    private fun formatHalfOpenPeriod(start: Long, endExclusive: Long): String =
        "[${formatTimestamp(start)}, ${formatTimestamp(endExclusive)})"

    private fun dateFormatter(pattern: String): SimpleDateFormat =
        SimpleDateFormat(pattern, Locale.forLanguageTag("id-ID")).apply {
            timeZone = TimeZone.getDefault()
        }

    private fun formatGrowth(candle: SalesGrowthCandle): String {
        val value = candle.growthPercentage ?: return "—"
        val formatted = NumberFormat.getNumberInstance(Locale.forLanguageTag("id-ID")).apply {
            minimumFractionDigits = 1
            maximumFractionDigits = 1
        }.format(value)
        return if (value.signum() > 0) "+$formatted%" else "$formatted%"
    }

    private fun formatSignedRupiah(value: Long): String = when {
        value > 0L -> "+${Rupiah.from(value).formatIdr()}"
        value < 0L -> "−${Rupiah.from(-value).formatIdr()}"
        else -> Rupiah.from(0L).formatIdr()
    }

    private fun formatDecimal(value: BigDecimal): String =
        NumberFormat.getNumberInstance(Locale.forLanguageTag("id-ID")).apply {
            minimumFractionDigits = 1
            maximumFractionDigits = 2
        }.format(value)

    private fun formatAnomalyValue(metric: SalesAnomalyMetric, value: Long): String =
        when (metric) {
            SalesAnomalyMetric.TURNOVER -> Rupiah.from(value).formatIdr()
            SalesAnomalyMetric.TRANSACTION_COUNT -> "$value transaksi"
        }

    private fun formatAnomalyMedian(metric: SalesAnomalyMetric, value: BigDecimal): String =
        when (metric) {
            SalesAnomalyMetric.TURNOVER -> Rupiah.from(
                value.setScale(0, RoundingMode.HALF_UP).longValueExact()
            ).formatIdr()
            SalesAnomalyMetric.TRANSACTION_COUNT -> "${formatDecimal(value)} transaksi"
        }

    private fun productCoverageStatusLabel(status: ProductCoverageStatus): String = when (status) {
        ProductCoverageStatus.ELIGIBLE -> "Memenuhi bukti minimum"
        ProductCoverageStatus.OUT_OF_STOCK -> "Stok habis"
        ProductCoverageStatus.NO_RECORDED_SALES -> "Belum ada penjualan tercatat"
        ProductCoverageStatus.INSUFFICIENT_HISTORY -> "Riwayat belum cukup"
        ProductCoverageStatus.INSUFFICIENT_EVIDENCE -> "Bukti penjualan belum cukup"
        ProductCoverageStatus.INVALID_DATA -> "Data tidak valid untuk estimasi"
    }
}

/** Small, dependency-free text layout helper with page breaks for long dashboard reports. */
private class DashboardPdfWriter(
    private val document: PdfDocument
) {
    private val pageWidth = 595
    private val pageHeight = 842
    private val marginLeft = 40f
    private val marginRight = 40f
    private val contentBottom = pageHeight - 54f
    private val contentWidth = pageWidth - marginLeft - marginRight

    private val titlePaint = textPaint(
        20f,
        bold = true,
        color = android.graphics.Color.WHITE
    )
    private val headingPaint = textPaint(
        14f,
        bold = true,
        color = android.graphics.Color.rgb(18, 88, 70)
    )
    private val sectionPaint = textPaint(
        12f,
        bold = true,
        color = android.graphics.Color.rgb(18, 88, 70)
    )
    private val bodyPaint = textPaint(9.5f, color = android.graphics.Color.rgb(35, 45, 40))
    private val mutedPaint = textPaint(8f, color = android.graphics.Color.DKGRAY)
    private val footerPaint = textPaint(8f, color = android.graphics.Color.DKGRAY)
    private val titleBackgroundPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = android.graphics.Color.rgb(18, 107, 85)
    }
    private val sectionBackgroundPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = android.graphics.Color.rgb(232, 243, 237)
    }
    private val accentLinePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = android.graphics.Color.rgb(18, 107, 85)
        strokeWidth = 0.9f
    }

    private var currentPage: PdfDocument.Page? = null
    private var currentCanvas: Canvas? = null
    private var pageNumber = 0
    private var cursorY = 0f

    init {
        startPage()
    }

    fun title(text: String) {
        ensureSpace(48f)
        val canvas = requireNotNull(currentCanvas)
        val bannerHeight = 36f
        canvas.drawRect(
            marginLeft,
            cursorY,
            pageWidth - marginRight,
            cursorY + bannerHeight,
            titleBackgroundPaint
        )
        val baseline = cursorY + (bannerHeight / 2f) -
            (titlePaint.fontMetrics.ascent + titlePaint.fontMetrics.descent) / 2f
        canvas.drawText(text, marginLeft + 12f, baseline, titlePaint)
        cursorY += bannerHeight + 12f
    }

    fun heading(text: String) {
        drawWrapped(text, headingPaint, extraSpacing = 8f)
    }

    fun section(text: String) {
        val lines = wrapText(text, sectionPaint)
        val lineHeight = (sectionPaint.fontMetrics.descent - sectionPaint.fontMetrics.ascent) * 1.18f
        val verticalPadding = 6f
        val backgroundHeight = (lines.size * lineHeight) + verticalPadding * 2f
        ensureSpace(backgroundHeight + 10f)
        val canvas = requireNotNull(currentCanvas)
        canvas.drawRect(
            marginLeft,
            cursorY - 2f,
            pageWidth - marginRight,
            cursorY + backgroundHeight - 2f,
            sectionBackgroundPaint
        )
        cursorY += verticalPadding
        lines.forEach { line ->
            val baseline = cursorY - sectionPaint.fontMetrics.ascent
            canvas.drawText(line, marginLeft + 8f, baseline, sectionPaint)
            cursorY += lineHeight
        }
        cursorY += verticalPadding + 8f
    }

    fun subsection(text: String) {
        drawWrapped(text, textPaint(10.5f, bold = true), extraSpacing = 2f)
    }

    fun paragraph(text: String) {
        if (text.isNotBlank()) {
            drawWrapped(text, bodyPaint, extraSpacing = 3f)
        }
    }

    fun labelValue(label: String, value: String) {
        paragraph("$label: $value")
    }

    fun finish() {
        finishPage()
    }

    private fun drawWrapped(text: String, paint: Paint, extraSpacing: Float) {
        val lineHeight = (paint.fontMetrics.descent - paint.fontMetrics.ascent) * 1.18f
        wrapText(text, paint).forEach { line ->
            ensureSpace(lineHeight)
            val baseline = cursorY - paint.fontMetrics.ascent
            requireNotNull(currentCanvas).drawText(line, marginLeft, baseline, paint)
            cursorY += lineHeight
        }
        cursorY += extraSpacing
    }

    private fun wrapText(text: String, paint: Paint): List<String> {
        val output = mutableListOf<String>()
        text.split('\n').forEach { paragraph ->
            val words = paragraph.trim().split(Regex("\\s+")).filter(String::isNotEmpty)
            if (words.isEmpty()) {
                output += ""
                return@forEach
            }

            var line = ""
            words.forEach { word ->
                val candidate = if (line.isEmpty()) word else "$line $word"
                if (paint.measureText(candidate) <= contentWidth) {
                    line = candidate
                } else {
                    if (line.isNotEmpty()) {
                        output += line
                        line = ""
                    }
                    if (paint.measureText(word) <= contentWidth) {
                        line = word
                    } else {
                        var part = ""
                        word.forEach { character ->
                            val candidatePart = part + character
                            if (part.isNotEmpty() && paint.measureText(candidatePart) > contentWidth) {
                                output += part
                                part = character.toString()
                            } else {
                                part = candidatePart
                            }
                        }
                        line = part
                    }
                }
            }
            if (line.isNotEmpty()) output += line
        }
        return output
    }

    private fun ensureSpace(requiredHeight: Float) {
        if (cursorY + requiredHeight > contentBottom) {
            finishPage()
            startPage()
        }
    }

    private fun startPage() {
        pageNumber += 1
        val pageInfo = PdfDocument.PageInfo.Builder(pageWidth, pageHeight, pageNumber).create()
        val page = document.startPage(pageInfo)
        currentPage = page
        currentCanvas = page.canvas
        cursorY = 42f

        if (pageNumber > 1) {
            drawWrapped("BERKAH POS — Laporan Ringkasan (lanjutan)", headingPaint, extraSpacing = 8f)
        }
    }

    private fun finishPage() {
        val page = currentPage ?: return
        requireNotNull(currentCanvas).drawLine(
            marginLeft,
            pageHeight - 38f,
            pageWidth - marginRight,
            pageHeight - 38f,
            accentLinePaint
        )
        requireNotNull(currentCanvas).drawText(
            "BERKAH POS  •  Laporan Ringkasan  •  Halaman $pageNumber",
            marginLeft,
            pageHeight - 22f,
            footerPaint
        )
        document.finishPage(page)
        currentPage = null
        currentCanvas = null
    }

    private fun textPaint(
        textSize: Float,
        bold: Boolean = false,
        color: Int = android.graphics.Color.BLACK
    ): Paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        this.color = color
        this.textSize = textSize
        typeface = Typeface.create(
            Typeface.DEFAULT,
            if (bold) Typeface.BOLD else Typeface.NORMAL
        )
    }
}
