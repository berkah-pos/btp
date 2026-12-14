package id.berkahtigaputeri.basicpos.ui.dashboard

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Fill
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import id.berkahtigaputeri.basicpos.ui.theme.BerkahDimens
import id.berkahtigaputeri.basicpos.core.money.Rupiah
import id.berkahtigaputeri.basicpos.core.money.formatIdr
import id.berkahtigaputeri.basicpos.domain.model.SalesGrowthCandle
import id.berkahtigaputeri.basicpos.domain.model.SalesGrowthComparisonState
import id.berkahtigaputeri.basicpos.domain.model.SalesGrowthSummary
import id.berkahtigaputeri.basicpos.domain.model.SalesPeriodType
import java.math.BigDecimal
import java.text.NumberFormat
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

private val SalesGrowthCandleWidth = 64.dp
private val SalesGrowthCandleSpacing = 6.dp

@Composable
fun SalesGrowthSection(
    periodType: SalesPeriodType,
    state: SalesGrowthUiState,
    onPeriodSelected: (SalesPeriodType) -> Unit,
    onCandleSelected: (Long) -> Unit,
    onOpenCashier: () -> Unit,
    modifier: Modifier = Modifier
) {
    Card(
        modifier = modifier.fillMaxWidth().testTag("sales-growth.section"),
        shape = MaterialTheme.shapes.large,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
    ) {
        Column(
            modifier = Modifier.padding(BerkahDimens.cardPadding),
            verticalArrangement = Arrangement.spacedBy(BerkahDimens.componentGap)
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text("Analisis Pertumbuhan Penjualan", style = MaterialTheme.typography.titleLarge)
                Text(
                    "Omzet setelah diskon (sebelum pajak)",
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Text(
                    "Analisis otomatis lokal",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            Row(
                modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                SalesPeriodType.entries.forEach { option ->
                    FilterChip(
                        selected = periodType == option,
                        onClick = { onPeriodSelected(option) },
                        label = { Text(option.label) },
                        modifier = Modifier.testTag("sales-growth-period-${option.name}")
                    )
                }
            }
            when (state) {
                SalesGrowthUiState.Loading ->
                    Text("Memuat analisis penjualan…", color = MaterialTheme.colorScheme.onSurfaceVariant)
                is SalesGrowthUiState.Error ->
                    Text(state.message, color = MaterialTheme.colorScheme.error)
                is SalesGrowthUiState.Empty -> {
                    if (state.selectedCandle.comparisonState == SalesGrowthComparisonState.ZERO_BASELINE_NO_SALES) {
                        Text(
                            "Tidak ada penjualan tercatat pada kedua periode.",
                            style = MaterialTheme.typography.bodyMedium
                        )
                    }
                    Text(
                        state.selectedInsight.interpretation,
                        style = MaterialTheme.typography.bodyMedium
                    )
                    Text(
                        "Analisis akan terbentuk setelah transaksi aktual tersimpan.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Button(
                        onClick = onOpenCashier,
                        modifier = Modifier.fillMaxWidth().testTag("sales-growth.open-cashier")
                    ) { Text("Buka kasir") }
                    Text(
                        "Berdasarkan transaksi yang tersimpan di perangkat.",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                is SalesGrowthUiState.Available ->
                    SalesGrowthContent(
                        summary = state.summary,
                        selectedCandle = state.selectedCandle,
                        selectedInsight = state.selectedInsight,
                        onCandleSelected = onCandleSelected
                    )
            }
        }
    }
}

@Composable
private fun SalesGrowthContent(
    summary: SalesGrowthSummary,
    selectedCandle: SalesGrowthCandle,
    selectedInsight: id.berkahtigaputeri.basicpos.domain.model.SalesInsightResult,
    onCandleSelected: (Long) -> Unit
) {
    val growthColor = growthColor(selectedCandle.comparisonState)
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    formatGrowth(selectedCandle),
                    style = MaterialTheme.typography.headlineMedium,
                    color = growthColor
                )
                Text(
                    "Dibandingkan periode sebelumnya",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            Text(
                directionSymbol(selectedCandle.comparisonState),
                style = MaterialTheme.typography.headlineMedium,
                color = growthColor,
                modifier = Modifier.semantics {
                    contentDescription = directionDescription(selectedCandle.comparisonState)
                }
            )
        }
        Text("Open — Periode pembanding", style = MaterialTheme.typography.labelSmall)
        Text("Close — Periode terpilih", style = MaterialTheme.typography.labelSmall)

        SalesGrowthChart(
            candles = summary.candles,
            periodType = summary.periodType,
            selectedPeriodStart = selectedCandle.periodStartEpochMillis,
            onCandleSelected = onCandleSelected
        )
        SalesGrowthCandleDetails(periodType = summary.periodType, candle = selectedCandle)

        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text("Insight Penjualan", style = MaterialTheme.typography.titleMedium)
            Text(selectedInsight.interpretation, style = MaterialTheme.typography.bodyMedium)
            selectedInsight.historicalDirection?.let {
                Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text("Rekomendasi", style = MaterialTheme.typography.titleMedium)
            Text(selectedInsight.recommendation, style = MaterialTheme.typography.bodyMedium)
        }
        Text(
            "Berdasarkan transaksi yang tersimpan di perangkat.",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

/** Every candle uses the same max(Open, Close) scale across the complete displayed history. */
@Composable
fun SalesGrowthChart(
    candles: List<SalesGrowthCandle>,
    periodType: SalesPeriodType,
    selectedPeriodStart: Long,
    onCandleSelected: (Long) -> Unit,
    modifier: Modifier = Modifier
) {
    val maxAmount = candles.maxOfOrNull {
        max(it.openSalesAmountRupiah, it.closeSalesAmountRupiah)
    }?.coerceAtLeast(1L) ?: 1L
    val scrollState = rememberScrollState()
    val density = LocalDensity.current

    // Position the selected candle deterministically. This avoids relying on bring-into-view
    // propagation through a horizontalScroll parent, which is not consistent on all Compose
    // Foundation versions used by the supported Android build.
    LaunchedEffect(selectedPeriodStart, candles.size, scrollState.maxValue) {
        val selectedIndex = candles.indexOfFirst {
            it.periodStartEpochMillis == selectedPeriodStart
        }
        if (selectedIndex >= 0) {
            val itemStride = SalesGrowthCandleWidth + SalesGrowthCandleSpacing
            val targetOffset = with(density) {
                (itemStride * selectedIndex.toFloat()).roundToPx()
            }
            scrollState.animateScrollTo(targetOffset.coerceAtMost(scrollState.maxValue))
        }
    }

    Row(
        modifier = modifier.fillMaxWidth().horizontalScroll(scrollState)
            .testTag("sales-growth.chart"),
        horizontalArrangement = Arrangement.spacedBy(SalesGrowthCandleSpacing),
        verticalAlignment = Alignment.Bottom
    ) {
        candles.forEach { candle ->
            SalesGrowthCandleItem(
                candle = candle,
                periodType = periodType,
                maxAmountRupiah = maxAmount,
                selected = candle.periodStartEpochMillis == selectedPeriodStart,
                onClick = { onCandleSelected(candle.periodStartEpochMillis) }
            )
        }
    }
}

@Composable
private fun SalesGrowthCandleItem(
    candle: SalesGrowthCandle,
    periodType: SalesPeriodType,
    maxAmountRupiah: Long,
    selected: Boolean,
    onClick: () -> Unit
) {
    val color = growthColor(candle.comparisonState)
    val description = buildString {
        append("Periode ${candleLabel(candle, periodType)}. Open ")
        append(Rupiah.from(candle.openSalesAmountRupiah).formatIdr())
        append(". Close ")
        append(Rupiah.from(candle.closeSalesAmountRupiah).formatIdr())
        append(". ")
        append(directionDescription(candle.comparisonState))
        append(". ")
        append(formatGrowth(candle))
    }
    Surface(
        modifier = Modifier
            .width(SalesGrowthCandleWidth)
            .clip(RoundedCornerShape(10.dp))
            .clickable(
                role = Role.Button,
                onClickLabel = "Pilih ${candleLabel(candle, periodType)}",
                onClick = onClick
            )
            .semantics {
                contentDescription = description
                role = Role.Button
                this.selected = selected
            }
            .testTag("sales-growth-candle-${candle.periodStartEpochMillis}"),
        shape = RoundedCornerShape(10.dp),
        color = if (selected) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.surface
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 4.dp, vertical = 8.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Text(formatGrowth(candle), style = MaterialTheme.typography.labelSmall, color = color, maxLines = 1)
            Canvas(modifier = Modifier.width(42.dp).height(104.dp)) {
                val topPadding = 6.dp.toPx()
                val bottomPadding = 6.dp.toPx()
                val chartHeight = (size.height - topPadding - bottomPadding).coerceAtLeast(1f)
                val scale = maxAmountRupiah.toDouble().coerceAtLeast(1.0)
                val openY = topPadding +
                    chartHeight * (1.0 - candle.openSalesAmountRupiah.toDouble() / scale).toFloat()
                val closeY = topPadding +
                    chartHeight * (1.0 - candle.closeSalesAmountRupiah.toDouble() / scale).toFloat()
                val bodyTop = min(openY, closeY)
                val bodyHeight = max(abs(openY - closeY), 2.dp.toPx())
                val bodyWidth = 18.dp.toPx()
                val bodyLeft = (size.width - bodyWidth) / 2f
                drawRoundRect(
                    color = color,
                    topLeft = androidx.compose.ui.geometry.Offset(bodyLeft, bodyTop),
                    size = androidx.compose.ui.geometry.Size(bodyWidth, bodyHeight),
                    cornerRadius = androidx.compose.ui.geometry.CornerRadius(3.dp.toPx()),
                    style = Fill
                )
            }
            Text(
                candleLabel(candle, periodType),
                style = MaterialTheme.typography.labelSmall,
                color = if (selected) MaterialTheme.colorScheme.onSecondaryContainer
                else MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1
            )
        }
    }
}

@Composable
private fun SalesGrowthCandleDetails(
    periodType: SalesPeriodType,
    candle: SalesGrowthCandle
) {
    val zeroBaselineMessage = when (candle.comparisonState) {
        SalesGrowthComparisonState.ZERO_BASELINE_NO_SALES ->
            "Tidak ada penjualan tercatat pada kedua periode."
        SalesGrowthComparisonState.ZERO_BASELINE_WITH_SALES ->
            "Ada penjualan tercatat pada periode terpilih. Persentase pertumbuhan tidak dapat dihitung karena nilai pembanding Rp0."
        else -> null
    }
    Surface(
        modifier = Modifier.fillMaxWidth().testTag("sales-growth.selected-details"),
        color = MaterialTheme.colorScheme.surfaceVariant,
        shape = RoundedCornerShape(12.dp)
    ) {
        Column(
            modifier = Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(7.dp)
        ) {
            Text("${periodType.label} — detail periode", style = MaterialTheme.typography.titleSmall)
            Text(
                "Periode pembanding [${formatInstant(candle.comparisonStartEpochMillis)}, ${formatInstant(candle.comparisonEndExclusiveEpochMillis)})",
                style = MaterialTheme.typography.bodySmall
            )
            Text(
                "Periode terpilih [${formatInstant(candle.periodStartEpochMillis)}, ${formatInstant(candle.selectedEndExclusiveEpochMillis)})",
                style = MaterialTheme.typography.bodySmall
            )
            if (candle.hasCommonElapsedCutoff) {
                Text(
                    "Cutoff bersama: pembanding berakhir ${formatInstant(candle.comparisonEndExclusiveEpochMillis)}; periode terpilih berakhir ${formatInstant(candle.selectedEndExclusiveEpochMillis)}.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            } else if (candle.isCurrentPeriodIncomplete) {
                Text(
                    "Cutoff setara: pembanding berakhir ${formatInstant(candle.comparisonEndExclusiveEpochMillis)}; periode terpilih berakhir ${formatInstant(candle.selectedEndExclusiveEpochMillis)}.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            DetailValue("Open", Rupiah.from(candle.openSalesAmountRupiah).formatIdr())
            DetailValue("Close", Rupiah.from(candle.closeSalesAmountRupiah).formatIdr())
            DetailValue("Selisih", formatSignedRupiah(candle.differenceRupiah))
            DetailValue("Pertumbuhan", formatGrowth(candle))
            DetailValue("Jumlah transaksi pembanding", candle.openTransactionCount.toString())
            DetailValue("Jumlah transaksi terpilih", candle.closeTransactionCount.toString())
            DetailValue(
                "Rata-rata per transaksi pembanding",
                formatAverage(candle.openAverageSalesPerTransactionRupiah)
            )
            DetailValue(
                "Rata-rata per transaksi terpilih",
                formatAverage(candle.closeAverageSalesPerTransactionRupiah)
            )
            zeroBaselineMessage?.let {
                Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

@Composable
private fun DetailValue(label: String, value: String) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.Top
    ) {
        Text(
            label,
            modifier = Modifier.weight(1f),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Text(value, style = MaterialTheme.typography.bodySmall)
    }
}

@Composable
private fun growthColor(state: SalesGrowthComparisonState): Color {
    val isDarkTheme = MaterialTheme.colorScheme.background.luminance() < 0.5f
    return when (state) {
        SalesGrowthComparisonState.POSITIVE ->
            if (isDarkTheme) Color(0xFF81C784) else Color(0xFF2E7D32)
        SalesGrowthComparisonState.NEGATIVE ->
            if (isDarkTheme) Color(0xFFEF9A9A) else Color(0xFFC62828)
        SalesGrowthComparisonState.UNCHANGED,
        SalesGrowthComparisonState.ZERO_BASELINE_NO_SALES,
        SalesGrowthComparisonState.ZERO_BASELINE_WITH_SALES -> MaterialTheme.colorScheme.onSurfaceVariant
    }
}

private fun directionSymbol(state: SalesGrowthComparisonState): String = when (state) {
    SalesGrowthComparisonState.POSITIVE -> "▲"
    SalesGrowthComparisonState.NEGATIVE -> "▼"
    SalesGrowthComparisonState.UNCHANGED,
    SalesGrowthComparisonState.ZERO_BASELINE_NO_SALES,
    SalesGrowthComparisonState.ZERO_BASELINE_WITH_SALES -> "●"
}

private fun directionDescription(state: SalesGrowthComparisonState): String = when (state) {
    SalesGrowthComparisonState.POSITIVE -> "Omzet meningkat"
    SalesGrowthComparisonState.NEGATIVE -> "Omzet menurun"
    SalesGrowthComparisonState.UNCHANGED -> "Omzet tidak berubah"
    SalesGrowthComparisonState.ZERO_BASELINE_NO_SALES -> "Tidak ada penjualan di kedua periode"
    SalesGrowthComparisonState.ZERO_BASELINE_WITH_SALES -> "Ada penjualan pada periode terpilih, nilai pembanding nol"
}

private fun formatGrowth(candle: SalesGrowthCandle): String {
    val value = candle.growthPercentage ?: return "—"
    val number = NumberFormat.getNumberInstance(Locale.forLanguageTag("id-ID")).apply {
        minimumFractionDigits = 1
        maximumFractionDigits = 1
    }.format(value)
    return if (value.signum() > 0) "+$number%" else "$number%"
}

private fun formatSignedRupiah(value: Long): String = when {
    value > 0L -> "+${Rupiah.from(value).formatIdr()}"
    value < 0L -> "-${Rupiah.from(-value).formatIdr()}"
    else -> Rupiah.from(0L).formatIdr()
}

private fun formatAverage(value: BigDecimal?): String {
    if (value == null) return "—"
    val number = NumberFormat.getNumberInstance(Locale.forLanguageTag("id-ID")).apply {
        minimumFractionDigits = 2
        maximumFractionDigits = 2
    }.format(value)
    return "Rp $number"
}

private fun formatInstant(epochMillis: Long): String =
    SimpleDateFormat("dd MMM yyyy, HH:mm:ss.SSS", Locale.forLanguageTag("id-ID"))
        .format(Date(epochMillis))

private fun candleLabel(candle: SalesGrowthCandle, periodType: SalesPeriodType): String = when (periodType) {
    SalesPeriodType.DAILY ->
        SimpleDateFormat("dd MMM", Locale.forLanguageTag("id-ID")).format(Date(candle.periodStartEpochMillis))
    SalesPeriodType.WEEKLY -> {
        val start = SimpleDateFormat("dd", Locale.forLanguageTag("id-ID")).format(Date(candle.periodStartEpochMillis))
        val end = SimpleDateFormat("dd MMM", Locale.forLanguageTag("id-ID"))
            .format(Date(candle.periodEndExclusiveEpochMillis - 1L))
        "$start–$end"
    }
    SalesPeriodType.MONTHLY ->
        SimpleDateFormat("MMM yy", Locale.forLanguageTag("id-ID")).format(Date(candle.periodStartEpochMillis))
}
