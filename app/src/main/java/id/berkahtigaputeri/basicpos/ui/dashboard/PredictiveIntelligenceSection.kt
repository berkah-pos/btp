package id.berkahtigaputeri.basicpos.ui.dashboard

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import id.berkahtigaputeri.basicpos.ui.theme.BerkahDimens
import id.berkahtigaputeri.basicpos.core.money.Rupiah
import id.berkahtigaputeri.basicpos.core.money.formatIdr
import id.berkahtigaputeri.basicpos.domain.model.ProductCoverageStatus
import id.berkahtigaputeri.basicpos.domain.model.ProductSalesVelocityEstimate
import id.berkahtigaputeri.basicpos.domain.model.SalesAnomalyAnalysis
import id.berkahtigaputeri.basicpos.domain.model.SalesAnomalyCandidate
import id.berkahtigaputeri.basicpos.domain.model.SalesAnomalyMetric
import id.berkahtigaputeri.basicpos.domain.model.SalesForecastResult
import id.berkahtigaputeri.basicpos.domain.model.SalesForecastStatus
import java.math.BigDecimal
import java.math.RoundingMode
import java.text.NumberFormat
import java.util.Locale

@Composable
fun PredictiveIntelligenceSection(
    state: PredictiveIntelligenceUiState,
    modifier: Modifier = Modifier,
    onRetry: (() -> Unit)? = null
) {
    Card(
        modifier = modifier.fillMaxWidth().testTag("predictive.section"),
        shape = MaterialTheme.shapes.large,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
    ) {
        Column(
            modifier = Modifier.padding(BerkahDimens.cardPadding),
            verticalArrangement = Arrangement.spacedBy(BerkahDimens.componentGap)
        ) {
            Text("Prediksi & Pemantauan", style = MaterialTheme.typography.titleLarge)
            Text(
                "Analisis berdasarkan transaksi yang tersimpan di perangkat.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            when (state) {
                PredictiveIntelligenceUiState.Loading -> {
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        CircularProgressIndicator()
                        Text("Menghitung analisis penjualan lokal…")
                    }
                }
                is PredictiveIntelligenceUiState.Error -> {
                    Text(
                        state.message,
                        color = MaterialTheme.colorScheme.error,
                        modifier = Modifier.testTag("predictive.error")
                    )
                    onRetry?.let { retry ->
                        TextButton(
                            onClick = retry,
                            modifier = Modifier.testTag("predictive.retry")
                        ) {
                            Text("Coba lagi")
                        }
                    }
                }
                is PredictiveIntelligenceUiState.Available -> {
                    ForecastPanel(state.summary.forecast)
                    StockPanel(state.summary.productVelocity)
                    AnomalyPanel(state.summary.anomalies)
                }
            }
        }
    }
}

@Composable
private fun ForecastPanel(forecast: SalesForecastResult) {
    Column(
        modifier = Modifier.fillMaxWidth().testTag("predictive.forecast"),
        verticalArrangement = Arrangement.spacedBy(7.dp)
    ) {
        Text("Prediksi omzet", style = MaterialTheme.typography.titleMedium)
        when (forecast.status) {
            SalesForecastStatus.INSUFFICIENT_HISTORY -> {
                val message = if (forecast.historyCoverageDays == 0) {
                    "Belum ada transaksi yang tersimpan. Prediksi belum tersedia; diperlukan minimal 56 hari kalender lengkap."
                } else {
                    "Riwayat belum cukup untuk membuat prediksi. Diperlukan minimal 56 hari kalender lengkap dan berurutan; tersedia " +
                        forecast.historyCoverageDays + " hari."
                }
                Text(
                    message,
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.testTag(
                        if (forecast.historyCoverageDays == 0) "predictive.forecast.no-sales"
                        else "predictive.forecast.insufficient"
                    )
                )
            }
            SalesForecastStatus.NO_RECORDED_SALES -> {
                Text(
                    "Tidak ada transaksi atau omzet tercatat pada riwayat lengkap yang dianalisis. Prediksi belum dibuat.",
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.testTag("predictive.forecast.no-sales")
                )
            }
            SalesForecastStatus.AVAILABLE -> {
                Text("Estimasi omzet 7 hari berikutnya", style = MaterialTheme.typography.bodySmall)
                Text(
                    Rupiah.from(forecast.totalForecastRupiah ?: 0L).formatIdr(),
                    style = MaterialTheme.typography.headlineSmall,
                    modifier = Modifier.testTag("predictive.forecast.total")
                )
                forecast.dailyForecasts.forEach { daily ->
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(daily.day.localDate, style = MaterialTheme.typography.bodySmall)
                        Text(
                            Rupiah.from(daily.turnoverRupiah).formatIdr(),
                            style = MaterialTheme.typography.bodySmall
                        )
                    }
                }
                Text("Metode: " + (forecast.method?.label ?: "Tidak tersedia"), style = MaterialTheme.typography.bodySmall)
                Text(
                    "Riwayat: " + forecast.historyCoverageDays + " hari (" +
                        (forecast.coverageStartDate ?: "—") + " sampai " +
                        (forecast.coverageEndDate ?: "—") + ").",
                    style = MaterialTheme.typography.bodySmall
                )
                forecast.historicalMaeRupiah?.let {
                    Text(
                        "MAE pengujian historis: " + Rupiah.from(
                            it.setScale(0, RoundingMode.HALF_UP).longValueExact()
                        ).formatIdr() + " per hari.",
                        style = MaterialTheme.typography.bodySmall
                    )
                }
                Text(forecast.explanation, style = MaterialTheme.typography.bodySmall)
                Text(
                    "Hasil merupakan estimasi berdasarkan pola historis, bukan jaminan omzet.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}

@Composable
private fun StockPanel(products: List<ProductSalesVelocityEstimate>) {
    val eligible = products.filter { it.status == ProductCoverageStatus.ELIGIBLE }.take(5)
    val outOfStock = products.filter { it.status == ProductCoverageStatus.OUT_OF_STOCK }.take(3)
    val hasAnySales = products.any { it.unitsSoldInWindow > 0L }
    val hasInsufficientHistory = products.any {
        it.status == ProductCoverageStatus.INSUFFICIENT_HISTORY
    }
    Column(
        modifier = Modifier.fillMaxWidth().testTag("predictive.stock"),
        verticalArrangement = Arrangement.spacedBy(7.dp)
    ) {
        Text("Pemantauan stok", style = MaterialTheme.typography.titleMedium)
        Text("Estimasi berdasarkan penjualan tercatat", style = MaterialTheme.typography.bodySmall)
        if (eligible.isEmpty()) {
            Text(
                when {
                    products.isEmpty() -> "Belum ada produk yang dapat dianalisis."
                    hasInsufficientHistory && !hasAnySales ->
                        "Riwayat penjualan belum mencakup seluruh 28 hari kalender; status penjualan belum dapat dipastikan."
                    !hasAnySales -> "Belum ada penjualan produk yang tercatat dalam 28 hari kalender lengkap."
                    else -> "Belum ada produk yang memenuhi bukti minimum untuk estimasi cakupan stok."
                },
                style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.testTag("predictive.stock.empty")
            )
        }
        eligible.forEach { ProductCoverageRow(it) }
        if (outOfStock.isNotEmpty()) {
            Text("Produk dengan stok saat ini 0", style = MaterialTheme.typography.labelLarge)
            outOfStock.forEach { product ->
                Text(
                    product.productName + ": stok 0 unit — tidak dihitung cakupan hari.",
                    style = MaterialTheme.typography.bodySmall
                )
            }
        }
        products.filter {
            it.status == ProductCoverageStatus.INSUFFICIENT_HISTORY ||
                it.status == ProductCoverageStatus.INSUFFICIENT_EVIDENCE
        }.take(3).forEach {
            Text(
                it.productName + ": " + it.explanation,
                style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.testTag("predictive.stock.product-" + it.productId)
            )
        }
        Text(
            "Perkiraan ini mengasumsikan laju penjualan tercatat berlanjut dan tidak memperhitungkan stok masuk, penyesuaian stok, atau perubahan ketersediaan produk.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Text(
            "Tidak ada penjualan tercatat bukan berarti permintaan pelanggan nol. Estimasi menggunakan transaksi item yang terhubung ke produk aktif dalam 28 hari kalender lengkap.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

@Composable
private fun ProductCoverageRow(product: ProductSalesVelocityEstimate) {
    Surface(
        modifier = Modifier.fillMaxWidth().testTag("predictive.stock.product-" + product.productId),
        color = MaterialTheme.colorScheme.surfaceVariant,
        shape = MaterialTheme.shapes.medium
    ) {
        Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(product.productName, style = MaterialTheme.typography.titleSmall)
            product.sku?.let { Text("SKU: " + it, style = MaterialTheme.typography.bodySmall) }
            Text(
                "Terjual " + product.unitsSoldInWindow + " unit pada " +
                    product.distinctSalesDates + " hari berbeda dalam 28 hari.",
                style = MaterialTheme.typography.bodySmall
            )
            Text("Stok saat ini: " + product.currentStockQuantity + " unit", style = MaterialTheme.typography.bodySmall)
            product.averageUnitsPerCalendarDay?.let {
                Text("Rata-rata: " + formatDecimal(it) + " unit/hari", style = MaterialTheme.typography.bodySmall)
            }
            product.estimatedCoverageDays?.let {
                Text("Estimasi cakupan: " + formatDecimal(it) + " hari", style = MaterialTheme.typography.labelLarge)
            }
        }
    }
}

@Composable
private fun AnomalyPanel(analysis: SalesAnomalyAnalysis) {
    val candidates = analysis.candidates
    Column(
        modifier = Modifier.fillMaxWidth().testTag("predictive.anomalies"),
        verticalArrangement = Arrangement.spacedBy(7.dp)
    ) {
        Text("Pola penjualan tidak biasa", style = MaterialTheme.typography.titleMedium)
        if (candidates.isEmpty()) {
            Text(
                if (analysis.eligibleMetricEvaluations == 0) {
                    "Riwayat pembanding pada hari lokal yang sama belum cukup atau tidak memiliki variasi untuk diuji."
                } else {
                    "Belum ada kandidat pola tidak biasa yang memenuhi ambang statistik. Ini bukan jaminan bahwa seluruh pola penjualan normal."
                },
                style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.testTag("predictive.anomalies.empty")
            )
        } else {
            candidates.take(5).forEach { AnomalyRow(it) }
        }
        Text(
            "Pola ini berbeda dari data historis dan perlu diperiksa. Hasil bukan bukti penyebab atau pelanggaran.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Text(
            "Pembanding menggunakan hari lokal yang sama, minimal delapan observasi, median dan simpangan absolut median (MAD).",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

@Composable
private fun AnomalyRow(candidate: SalesAnomalyCandidate) {
    val observed = when (candidate.metric) {
        SalesAnomalyMetric.TURNOVER -> Rupiah.from(candidate.observedValue).formatIdr()
        SalesAnomalyMetric.TRANSACTION_COUNT -> candidate.observedValue.toString() + " transaksi"
    }
    val baseline = when (candidate.metric) {
        SalesAnomalyMetric.TURNOVER -> Rupiah.from(
            candidate.historicalMedian.setScale(0, RoundingMode.HALF_UP).longValueExact()
        ).formatIdr()
        SalesAnomalyMetric.TRANSACTION_COUNT ->
            formatDecimal(candidate.historicalMedian) + " transaksi"
    }
    Surface(
        modifier = Modifier.fillMaxWidth().testTag("predictive.anomaly.candidate"),
        color = MaterialTheme.colorScheme.surfaceVariant,
        shape = MaterialTheme.shapes.medium
    ) {
        Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text(candidate.day.localDate, style = MaterialTheme.typography.titleSmall)
            Text(candidate.metric.label, style = MaterialTheme.typography.bodySmall)
            Text("Teramati: " + observed, style = MaterialTheme.typography.bodySmall)
            Text("Median pembanding: " + baseline, style = MaterialTheme.typography.bodySmall)
            Text(
                "Skor deviasi: " + formatDecimal(candidate.modifiedZScore) +
                    " (n=" + candidate.baselineObservationCount + ")",
                style = MaterialTheme.typography.bodySmall
            )
        }
    }
}

private fun formatDecimal(value: BigDecimal): String =
    NumberFormat.getNumberInstance(Locale.forLanguageTag("id-ID")).apply {
        minimumFractionDigits = 1
        maximumFractionDigits = 2
    }.format(value)
