package id.berkahtigaputeri.basicpos.ui.profit

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.WindowInsets

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import id.berkahtigaputeri.basicpos.core.money.Rupiah
import id.berkahtigaputeri.basicpos.core.money.formatIdr
import id.berkahtigaputeri.basicpos.domain.model.SalesPeriodType
import id.berkahtigaputeri.basicpos.domain.profit.model.HppCoverageStatus
import id.berkahtigaputeri.basicpos.domain.profit.model.InventoryLossFacts
import id.berkahtigaputeri.basicpos.domain.profit.model.ProductProfitability
import id.berkahtigaputeri.basicpos.domain.profit.model.ProductProfitabilityInsights
import id.berkahtigaputeri.basicpos.domain.profit.model.ProfitGrowthComparison
import id.berkahtigaputeri.basicpos.domain.profit.model.ProfitMetricComparison
import id.berkahtigaputeri.basicpos.domain.profit.model.ProfitMetricComparisonStatus
import id.berkahtigaputeri.basicpos.domain.profit.model.ProfitMetricIncompleteReason
import id.berkahtigaputeri.basicpos.domain.profit.model.ProductProfitabilityStatus
import id.berkahtigaputeri.basicpos.domain.profit.model.ProfitCalculationStatus
import id.berkahtigaputeri.basicpos.domain.profit.model.ProfitExpenseCategorySummary
import id.berkahtigaputeri.basicpos.domain.profit.model.ProfitIntelligenceSnapshot
import id.berkahtigaputeri.basicpos.domain.profit.model.ProfitSummary
import id.berkahtigaputeri.basicpos.domain.profit.model.ProfitTrendPoint
import id.berkahtigaputeri.basicpos.ui.components.BerkahPosSectionHeader
import id.berkahtigaputeri.basicpos.ui.theme.BerkahDimens
import id.berkahtigaputeri.basicpos.ui.components.BerkahPosTopAppBar
import java.math.BigDecimal
import java.text.NumberFormat
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

@Composable
fun ProfitIntelligenceRoute(
    viewModel: ProfitIntelligenceViewModel,
    onOpenFinance: () -> Unit
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val selectedPeriod by viewModel.selectedPeriod.collectAsStateWithLifecycle()

    ProfitIntelligenceScreen(
        state = state,
        selectedPeriod = selectedPeriod,
        onPeriodSelected = viewModel::selectPeriod,
        onOpenFinance = onOpenFinance,
        onRetryObservation = viewModel::retryObservation
    )
}

@Composable
fun ProfitIntelligenceScreen(
    state: ProfitIntelligenceUiState,
    selectedPeriod: SalesPeriodType,
    onPeriodSelected: (SalesPeriodType) -> Unit,
    onOpenFinance: () -> Unit,
    onRetryObservation: (() -> Unit)? = null
) {
    androidx.compose.material3.Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        topBar = { BerkahPosTopAppBar(pageTitle = "Profit Intelligence") }
    ) { innerPadding ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .padding(horizontal = BerkahDimens.screenHorizontal)
                .padding(vertical = BerkahDimens.screenVertical)
                .testTag("profit.screen"),
            verticalArrangement = Arrangement.spacedBy(BerkahDimens.sectionGap)
        ) {
            item {
                Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
                    BerkahPosSectionHeader(
                        title = "Kinerja keuntungan usaha",
                        supportingText = "Ringkasan keuntungan berdasarkan periode yang dipilih."
                    )
                    Text(
                        text = "Berdasarkan transaksi yang tersimpan di perangkat.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.testTag("profit.data-source")
                    )
                }
            }

            item {
                PeriodSelector(
                    selectedPeriod = selectedPeriod,
                    onPeriodSelected = onPeriodSelected
                )
            }

            when (state) {
                ProfitIntelligenceUiState.Loading -> item {
                    StateCard(tag = "profit.loading") {
                        CircularProgressIndicator(modifier = Modifier.size(24.dp))
                        Text("Memuat analisis keuntungan…")
                    }
                }

                is ProfitIntelligenceUiState.Error -> item {
                    StateCard(tag = "profit.error") {
                        Text(
                            text = "Analisis tidak tersedia",
                            style = MaterialTheme.typography.titleMedium
                        )
                        Text(
                            text = state.message,
                            color = MaterialTheme.colorScheme.error,
                            style = MaterialTheme.typography.bodyMedium
                        )
                        onRetryObservation?.let { retry ->
                            Button(
                                onClick = retry,
                                modifier = Modifier.testTag("profit.retry")
                            ) {
                                Text("Coba lagi")
                            }
                        }
                    }
                }

                is ProfitIntelligenceUiState.Empty -> profitContent(
                    presentationState = state,
                    selectedPeriod = selectedPeriod,
                    comparison = state.comparison,
                    productInsights = state.productInsights,
                    onOpenFinance = onOpenFinance
                )

                is ProfitIntelligenceUiState.Available -> profitContent(
                    presentationState = state,
                    selectedPeriod = selectedPeriod,
                    comparison = state.comparison,
                    productInsights = state.productInsights,
                    onOpenFinance = onOpenFinance
                )
            }
        }
    }
}

@Composable
private fun PeriodSelector(
    selectedPeriod: SalesPeriodType,
    onPeriodSelected: (SalesPeriodType) -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState())
            .testTag("profit.period.selector"),
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        SalesPeriodType.entries.forEach { period ->
            FilterChip(
                selected = selectedPeriod == period,
                onClick = { onPeriodSelected(period) },
                label = { Text(period.label) },
                modifier = Modifier.testTag("profit.period.${period.name}")
            )
        }
    }
}

private fun LazyListScope.profitContent(
    presentationState: ProfitIntelligenceSnapshotState,
    selectedPeriod: SalesPeriodType,
    comparison: ProfitGrowthComparison?,
    productInsights: ProductProfitabilityInsights,
    onOpenFinance: () -> Unit
) {
    val snapshot = presentationState.snapshot

    if (presentationState.isNoSales) {
        item {
            val hasRecordedDeductions = presentationState.hasRecordedDeductions
            val noSalesExplanation = when {
                hasRecordedDeductions ->
                    "Biaya operasional dan kerugian persediaan yang tercatat tetap ditampilkan. Hasil operasional mengikuti kelengkapan data yang tersedia."
                !presentationState.isInventoryLossComplete ->
                    "Belum ada penjualan atau biaya operasional yang tercatat. Data kerugian persediaan belum lengkap, sehingga jumlah dan nilainya belum dapat dipastikan."
                else ->
                    "Belum ada penjualan, biaya operasional, atau kerugian persediaan yang tercatat pada periode ini."
            }
            StateCard(
                tag = if (hasRecordedDeductions) {
                    "profit.no-sales.with-deductions"
                } else if (presentationState.isInventoryLossComplete) {
                    "profit.no-transactions"
                } else {
                    "profit.no-sales.loss-status-unknown"
                }
            ) {
                Text(
                    text = if (hasRecordedDeductions) {
                        "Tidak ada penjualan pada periode ini."
                    } else {
                        "Belum ada transaksi pada periode ini."
                    },
                    style = MaterialTheme.typography.titleMedium
                )
                Text(
                    text = noSalesExplanation,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    } else if (snapshot.summary.status == ProfitCalculationStatus.RETURNS_ONLY) {
        item {
            StateCard(tag = "profit.returns-only") {
                Text(
                    text = "Tidak ada penjualan baru pada periode ini.",
                    style = MaterialTheme.typography.titleMedium
                )
                Text(
                    text = "Periode ini memuat retur yang dicatat. Nilainya tetap diperhitungkan sesuai tanggal retur.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }

    item {
        FinancialOverview(
            summary = snapshot.summary,
            inventoryLossFacts = presentationState.inventoryLossFacts,
            isInventoryLossComplete = presentationState.isInventoryLossComplete
        )
    }
    item {
        InventoryLossCompletenessCard(presentationState)
    }
    item {
        HppCompletenessCard(snapshot.summary)
    }
    comparison?.let { comparable ->
        item { ProfitGrowthComparisonSection(comparable) }
    }
    item {
        ProfitTrendSection(snapshot.trend)
    }
    item {
        ProductProfitabilityInsightsSection(productInsights, selectedPeriod)
    }
    item {
        ProductProfitabilitySection(
            products = snapshot.products,
            unattributedNetSalesRupiah = snapshot.unattributedNetSalesRupiah,
            unattributedKnownCogsRupiah = snapshot.unattributedKnownCogsRupiah
        )
    }
    item {
        ExpenseSummarySection(
            totalRupiah = snapshot.expenses.totalRupiah,
            expenseCount = snapshot.expenses.expenseCount,
            categories = snapshot.expenses.categories,
            onOpenFinance = onOpenFinance
        )
    }
    item {
        DisclosureCard()
    }
}

@Composable
private fun FinancialOverview(
    summary: ProfitSummary,
    inventoryLossFacts: InventoryLossFacts?,
    isInventoryLossComplete: Boolean
) {
    val hppValue = when (summary.hppCoverage.status) {
        HppCoverageStatus.COMPLETE -> summary.costOfGoodsSoldRupiah
            ?.let(::formatSignedRupiah) ?: "Belum tersedia"
        HppCoverageStatus.PARTIAL -> "Diketahui ${formatSignedRupiah(summary.knownCogsRupiah)}"
        HppCoverageStatus.NONE -> "Belum tersedia"
        HppCoverageStatus.NOT_APPLICABLE -> "—"
    }
    val grossProfitLabel = if (
        summary.grossProfitRupiah == null && summary.partialGrossProfitRupiah != null
    ) {
        "Laba kotor sementara"
    } else {
        "Laba kotor"
    }
    val grossProfitValue = summary.grossProfitRupiah?.let(::formatSignedRupiah)
        ?: summary.partialGrossProfitRupiah?.let { "Sementara ${formatSignedRupiah(it)}" }
        ?: "Belum dapat dihitung"
    val inventoryLossValue = when {
        inventoryLossFacts == null -> "Belum tersedia"
        isInventoryLossComplete -> formatSignedRupiah(inventoryLossFacts.inventoryLossRupiah)
        else -> "Diketahui ${formatSignedRupiah(inventoryLossFacts.inventoryLossRupiah)}"
    }
    val operatingProfitValue = if (isInventoryLossComplete) {
        summary.estimatedOperatingProfitRupiah?.let(::formatSignedRupiah) ?: "Belum dapat dihitung"
    } else {
        "Belum dapat dihitung"
    }
    val operatingMarginValue = if (isInventoryLossComplete) {
        summary.operatingMarginPercent?.let(::formatPercent) ?: "Belum dapat dihitung"
    } else {
        "Belum dapat dihitung"
    }

    Card(
        modifier = Modifier.fillMaxWidth().testTag("profit.overview"),
        shape = MaterialTheme.shapes.extraLarge,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
    ) {
        Column(
            modifier = Modifier.padding(BerkahDimens.cardPadding),
            verticalArrangement = Arrangement.spacedBy(BerkahDimens.componentGap)
        ) {
            BerkahPosSectionHeader(title = "Kinerja keuangan")
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = MaterialTheme.shapes.large,
                color = MaterialTheme.colorScheme.primaryContainer
            ) {
                Column(Modifier.padding(BerkahDimens.cardPadding), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    Text(
                        "Omzet",
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.onPrimaryContainer
                    )
                    Text(
                        formatSignedRupiah(summary.netSalesRupiah),
                        style = MaterialTheme.typography.headlineMedium,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onPrimaryContainer,
                        modifier = Modifier.testTag("profit.metric.net-sales")
                    )
                    Text(
                        "Setelah diskon dan sebelum pajak",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onPrimaryContainer
                    )
                }
            }
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            FinancialMetricRow("HPP", hppValue, tag = "profit.metric.hpp")
            FinancialMetricRow(grossProfitLabel, grossProfitValue, tag = "profit.metric.gross-profit")
            FinancialMetricRow(
                "Biaya operasional",
                formatSignedRupiah(summary.operatingExpenseRupiah),
                tag = "profit.metric.expenses"
            )
            FinancialMetricRow(
                "Kerugian persediaan",
                inventoryLossValue,
                tag = "profit.metric.inventory-loss"
            )
            FinancialMetricRow(
                "Estimasi laba operasional",
                operatingProfitValue,
                tag = "profit.metric.operating-profit"
            )
            FinancialMetricRow(
                "Margin laba kotor",
                summary.grossMarginPercent?.let(::formatPercent) ?: "Belum dapat dihitung",
                tag = "profit.metric.gross-margin"
            )
            FinancialMetricRow(
                "Margin operasional",
                operatingMarginValue,
                tag = "profit.metric.operating-margin"
            )
        }
    }
}

@Composable
private fun FinancialMetricRow(
    label: String,
    value: String,
    tag: String
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = label,
            modifier = Modifier.weight(1f),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis
        )
        Spacer(Modifier.size(12.dp))
        Text(
            text = value,
            style = MaterialTheme.typography.bodyMedium,
            fontWeight = FontWeight.SemiBold,
            modifier = Modifier.testTag(tag),
            maxLines = 2,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
private fun HppCompletenessCard(summary: ProfitSummary) {
    val coverage = summary.hppCoverage
    val hasUnknownReturnHpp =
        summary.unknownReturnCostQuantity > 0L || summary.unknownReturnSourceHppQuantity > 0L
    val title: String
    val explanation: String
    val background: Color
    val tag: String

    when {
        coverage.status == HppCoverageStatus.NONE -> {
            title = "HPP belum tersedia"
            explanation = "Belum ada snapshot HPP historis yang diketahui untuk penjualan pada periode ini. Lengkapi HPP produk untuk transaksi berikutnya; transaksi lama tidak akan diisi otomatis."
            background = MaterialTheme.colorScheme.errorContainer
            tag = "profit.hpp.missing"
        }
        coverage.status == HppCoverageStatus.PARTIAL -> {
            title = "HPP sebagian"
            explanation = "Sebagian penjualan belum memiliki snapshot HPP historis. Nilai HPP yang tidak diketahui tidak dianggap nol."
            background = MaterialTheme.colorScheme.tertiaryContainer
            tag = "profit.hpp.warning"
        }
        hasUnknownReturnHpp -> {
            title = "HPP sebagian"
            explanation = if (coverage.status == HppCoverageStatus.NOT_APPLICABLE) {
                "Retur pada periode ini berasal dari transaksi yang snapshot HPP historisnya belum diketahui. HPP retur yang tidak diketahui tidak diasumsikan nol."
            } else {
                "Snapshot HPP baris penjualan tersedia, tetapi sebagian nilai HPP pada retur historis belum diketahui. Laba final tetap ditahan."
            }
            background = MaterialTheme.colorScheme.tertiaryContainer
            tag = "profit.hpp.warning"
        }
        else -> {
            when (coverage.status) {
                HppCoverageStatus.COMPLETE -> {
                    title = "HPP lengkap"
                    explanation = "Snapshot HPP historis tersedia untuk seluruh rincian penjualan pada periode ini."
                    background = MaterialTheme.colorScheme.primaryContainer
                    tag = "profit.hpp.complete"
                }
                HppCoverageStatus.PARTIAL -> {
                    title = "HPP sebagian"
                    explanation = "Sebagian transaksi lama belum memiliki snapshot HPP. Angka laba yang belum final ditampilkan sebagai sementara."
                    background = MaterialTheme.colorScheme.tertiaryContainer
                    tag = "profit.hpp.warning"
                }
                HppCoverageStatus.NONE -> {
                    title = "HPP belum tersedia"
                    explanation = "Belum ada snapshot HPP historis yang diketahui untuk penjualan pada periode ini."
                    background = MaterialTheme.colorScheme.errorContainer
                    tag = "profit.hpp.missing"
                }
                HppCoverageStatus.NOT_APPLICABLE -> {
                    title = "HPP belum perlu dihitung"
                    explanation = "Belum ada penjualan yang memerlukan perhitungan HPP pada periode ini."
                    background = MaterialTheme.colorScheme.surfaceVariant
                    tag = "profit.hpp.not-applicable"
                }
            }
        }
    }

    Card(
        colors = CardDefaults.cardColors(containerColor = background),
        modifier = Modifier
            .fillMaxWidth()
            .testTag(tag)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            coverage.coveragePercent?.let {
                Text(
                    "Cakupan HPP penjualan: ${formatPercent(it)}",
                    style = MaterialTheme.typography.titleSmall
                )
            }
            Text(
                explanation,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            if (tag == "profit.hpp.warning" || tag == "profit.hpp.missing") {
                Text(
                    "Mengisi HPP produk sekarang tidak mengubah snapshot biaya pada transaksi historis.",
                    style = MaterialTheme.typography.bodySmall,
                    fontWeight = FontWeight.Medium
                )
            }
        }
    }
}

@Composable
private fun InventoryLossCompletenessCard(state: ProfitIntelligenceSnapshotState) {
    if (state.isInventoryLossComplete) return

    val unknownQuantity = state.unknownInventoryLossQuantity?.takeIf { it > 0L }
    val explanation = when {
        state.inventoryLossFacts == null ->
            "Data nilai kerugian persediaan untuk periode ini belum tersedia. Nilai yang tidak diketahui tidak dianggap nol."
        unknownQuantity != null ->
            "Sebagian kerugian persediaan belum memiliki nilai Rupiah. Jumlah yang belum dinilai: ${NumberFormat.getIntegerInstance(Locale.forLanguageTag("id-ID")).format(unknownQuantity)}. Nilai yang belum diketahui tidak dianggap nol."
        else ->
            "Sebagian catatan kerugian persediaan belum memiliki nilai Rupiah. Nilai yang tidak diketahui tidak dianggap nol."
    }

    val containerColor = if (state.inventoryLossFacts == null) {
        MaterialTheme.colorScheme.errorContainer
    } else {
        MaterialTheme.colorScheme.tertiaryContainer
    }
    val contentColor = if (state.inventoryLossFacts == null) {
        MaterialTheme.colorScheme.onErrorContainer
    } else {
        MaterialTheme.colorScheme.onTertiaryContainer
    }

    Card(
        colors = CardDefaults.cardColors(containerColor = containerColor),
        modifier = Modifier
            .fillMaxWidth()
            .testTag("profit.inventory-loss.warning")
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Text(
                "Kerugian persediaan belum lengkap",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
                color = contentColor
            )
            Text(
                explanation,
                style = MaterialTheme.typography.bodySmall,
                color = contentColor
            )
            Text(
                "Estimasi laba operasional dan margin operasional tidak ditampilkan sampai data kerugian persediaan lengkap.",
                style = MaterialTheme.typography.bodySmall,
                color = contentColor
            )
        }
    }
}

@Composable
private fun ProfitTrendSection(points: List<ProfitTrendPoint>) {
    SectionCard(title = "Tren omzet dan laba kotor", tag = "profit.trend") {
        if (points.isEmpty()) {
            Text(
                "Belum ada data tren pada periode ini.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        } else {
            val salesColor = MaterialTheme.colorScheme.primary
            val profitColor = MaterialTheme.colorScheme.tertiary
            val baselineColor = MaterialTheme.colorScheme.outlineVariant
            val description = trendAccessibilityDescription(points)
            Canvas(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(176.dp)
                    .semantics { contentDescription = description }
                    .testTag("profit.trend.chart")
            ) {
                drawProfitBars(
                    points = points,
                    salesColor = salesColor,
                    profitColor = profitColor,
                    baselineColor = baselineColor
                )
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(16.dp)
            ) {
                ChartLegend(color = salesColor, label = "Omzet")
                ChartLegend(color = profitColor, label = "Laba kotor (HPP lengkap)")
            }
            Text(
                text = trendDateRange(points),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Text(
                "Laba kotor tidak digambar pada hari dengan HPP yang belum lengkap.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

private fun DrawScope.drawProfitBars(
    points: List<ProfitTrendPoint>,
    salesColor: Color,
    profitColor: Color,
    baselineColor: Color
) {
    val plottedValues = points.flatMap { point ->
        buildList {
            add(point.netSalesRupiah)
            point.grossProfitRupiah?.let(::add)
        }
    }
    val minimum = min(0.0, plottedValues.minOf { it.toDouble() })
    val maximum = max(0.0, plottedValues.maxOf { it.toDouble() })
    val range = (maximum - minimum).takeIf { it > 0.0 } ?: 1.0
    val zeroY = ((maximum / range) * size.height).toFloat()
    drawLine(
        color = baselineColor,
        start = Offset(0f, zeroY),
        end = Offset(size.width, zeroY),
        strokeWidth = 1.dp.toPx()
    )

    val step = size.width / points.size.toFloat()
    val barWidth = (step * 0.30f).coerceAtLeast(1.5f)

    points.forEachIndexed { index, point ->
        val center = (index + 0.5f) * step
        drawProfitBar(point.netSalesRupiah, center - barWidth - 1.dp.toPx(), barWidth, zeroY, minimum, maximum, range, salesColor)
        point.grossProfitRupiah?.let { profit ->
            drawProfitBar(profit, center + 1.dp.toPx(), barWidth, zeroY, minimum, maximum, range, profitColor)
        }
    }
}

private fun DrawScope.drawProfitBar(
    value: Long,
    left: Float,
    width: Float,
    zeroY: Float,
    minimum: Double,
    maximum: Double,
    range: Double,
    color: Color
) {
    val valueY = (((maximum - value.toDouble()) / range) * size.height).toFloat()
    val top = min(zeroY, valueY)
    val height = max(1f, abs(zeroY - valueY))
    drawRect(
        color = color,
        topLeft = Offset(left, top),
        size = Size(width, height)
    )
}

private fun trendAccessibilityDescription(points: List<ProfitTrendPoint>): String =
    buildString {
        append("Grafik batang omzet dan laba kotor. ")
        points.forEach { point ->
            append(point.localDate)
            append(": omzet ")
            append(formatSignedRupiah(point.netSalesRupiah))
            append(". ")
            append(
                point.grossProfitRupiah?.let { "laba kotor ${formatSignedRupiah(it)}" }
                    ?: "laba kotor tidak ditampilkan karena HPP belum lengkap"
            )
            append(". ")
        }
    }

private fun trendDateRange(points: List<ProfitTrendPoint>): String {
    val first = points.first().localDate
    val last = points.last().localDate
    return if (first == last) "Tanggal: $first" else "Rentang: $first – $last"
}

@Composable
private fun ChartLegend(color: Color, label: String) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Surface(
            modifier = Modifier.size(10.dp),
            shape = RoundedCornerShape(3.dp),
            color = color
        ) {}
        Text(label, style = MaterialTheme.typography.labelSmall)
    }
}

@Composable
private fun ProfitGrowthComparisonSection(comparison: ProfitGrowthComparison) {
    SectionCard(title = "Perbandingan periode setara", tag = "profit.comparison") {
        Text(
            "Omzet mengikuti metrik Sales Growth (subtotal − diskon) sebelum retur. Laba kotor dan estimasi laba operasional mengikuti retur pada tanggal pencatatannya; pertumbuhan omzet tidak otomatis berarti pertumbuhan laba.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Text(
            "Periode terpilih: ${formatProfitPeriod(comparison.currentPeriod)}",
            style = MaterialTheme.typography.labelSmall,
            modifier = Modifier.testTag("profit.comparison.current-period")
        )
        Text(
            "Periode pembanding: ${formatProfitPeriod(comparison.previousPeriod)}",
            style = MaterialTheme.typography.labelSmall,
            modifier = Modifier.testTag("profit.comparison.previous-period")
        )
        ProfitMetricComparisonContent(
            label = "Omzet setelah diskon (sebelum retur)",
            tag = "profit.comparison.metric.omzet",
            value = comparison.omzet
        )
        HorizontalDivider()
        ProfitMetricComparisonContent(
            label = "Laba kotor",
            tag = "profit.comparison.metric.gross-profit",
            value = comparison.grossProfit
        )
        HorizontalDivider()
        ProfitMetricComparisonContent(
            label = "Estimasi laba operasional",
            tag = "profit.comparison.metric.operating-profit",
            value = comparison.estimatedOperatingProfit
        )
    }
}

@Composable
private fun ProfitMetricComparisonContent(
    label: String,
    tag: String,
    value: ProfitMetricComparison
) {
    Column(
        modifier = Modifier.fillMaxWidth().testTag(tag),
        verticalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        Text(label, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
        FinancialMetricRow(
            "Periode terpilih",
            value.currentAmountRupiah?.let(::formatSignedRupiah) ?: "Belum dapat dihitung",
            tag = "$tag.current"
        )
        FinancialMetricRow(
            "Periode pembanding",
            value.previousAmountRupiah?.let(::formatSignedRupiah) ?: "Belum dapat dihitung",
            tag = "$tag.previous"
        )
        FinancialMetricRow(
            "Selisih",
            value.differenceRupiah?.let(::formatDeltaRupiah) ?: "Belum dapat dihitung",
            tag = "$tag.difference"
        )
        Text(
            value.growthPercent?.let { "Perubahan: ${formatSignedPercent(it)}" }
                ?: comparisonStatusMessage(value),
            style = MaterialTheme.typography.bodySmall,
            color = when (value.status) {
                ProfitMetricComparisonStatus.CURRENT_INCOMPLETE,
                ProfitMetricComparisonStatus.PREVIOUS_INCOMPLETE,
                ProfitMetricComparisonStatus.BOTH_INCOMPLETE -> MaterialTheme.colorScheme.error
                else -> MaterialTheme.colorScheme.onSurfaceVariant
            },
            modifier = Modifier.testTag("$tag.status")
        )
    }
}

@Composable
private fun ProductProfitabilityInsightsSection(
    insights: ProductProfitabilityInsights,
    selectedPeriod: SalesPeriodType
) {
    SectionCard(title = "Insight profitabilitas produk", tag = "profit.products.insights") {
        Text(
            "Berdasarkan periode ${selectedPeriod.label}. Peringkat laba dan margin hanya memakai produk dengan HPP historis lengkap.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        val hasAnyInsight = insights.highestGrossProfit != null ||
            insights.lowestGrossMargin != null ||
            insights.incompleteHppProducts.isNotEmpty() ||
            insights.negativeGrossProfitProducts.isNotEmpty()
        if (!hasAnyInsight) {
            Text(
                "Belum ada data produk dengan kelengkapan HPP yang cukup untuk insight laba dan margin.",
                style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.testTag("profit.insight.empty")
            )
        }
        insights.highestGrossProfit?.let { product ->
            Column(modifier = Modifier.testTag("profit.insight.highest-gross-profit")) {
                Text("Kontribusi laba kotor tertinggi", style = MaterialTheme.typography.labelLarge)
                Text(
                    "${product.productName}: ${formatSignedRupiah(product.grossProfitRupiah!!)}",
                    style = MaterialTheme.typography.bodyMedium
                )
            }
        }
        insights.lowestGrossMargin?.let { product ->
            Column(modifier = Modifier.testTag("profit.insight.lowest-margin")) {
                Text("Margin laba kotor terendah", style = MaterialTheme.typography.labelLarge)
                Text(
                    "${product.productName}: ${product.grossMarginPercent?.let(::formatPercent) ?: "Belum tersedia"}",
                    style = MaterialTheme.typography.bodyMedium
                )
            }
        }
        Column(modifier = Modifier.testTag("profit.insight.incomplete-hpp")) {
            Text("Produk dengan HPP belum lengkap", style = MaterialTheme.typography.labelLarge)
            if (insights.incompleteHppProducts.isEmpty()) {
                Text("Tidak ada produk dengan HPP parsial.", style = MaterialTheme.typography.bodySmall)
            } else {
                insights.incompleteHppProducts.forEach { product ->
                    Text("${product.productName} — HPP sebagian", style = MaterialTheme.typography.bodySmall)
                }
            }
        }
        Column(modifier = Modifier.testTag("profit.insight.negative-gross-profit")) {
            Text("Produk dengan laba kotor negatif", style = MaterialTheme.typography.labelLarge)
            if (insights.negativeGrossProfitProducts.isEmpty()) {
                Text(
                    "Tidak ada produk dengan laba kotor negatif pada data HPP lengkap.",
                    style = MaterialTheme.typography.bodySmall
                )
            } else {
                insights.negativeGrossProfitProducts.forEach { product ->
                    Text(
                        "${product.productName}: ${formatSignedRupiah(product.grossProfitRupiah!!)}",
                        style = MaterialTheme.typography.bodySmall
                    )
                }
            }
        }
    }
}

private fun comparisonStatusMessage(value: ProfitMetricComparison): String = when (value.status) {
    ProfitMetricComparisonStatus.COMPARABLE -> "Perbandingan tersedia."
    ProfitMetricComparisonStatus.ZERO_BASELINE_UNCHANGED ->
        "Kedua nilai periode adalah Rp0; persentase perubahan tidak dapat dihitung."
    ProfitMetricComparisonStatus.ZERO_BASELINE_WITH_ACTIVITY ->
        "Persentase tidak dapat dihitung karena nilai periode pembanding Rp0."
    ProfitMetricComparisonStatus.NON_POSITIVE_BASELINE ->
        "Persentase tidak ditampilkan karena nilai periode pembanding tidak positif."
    ProfitMetricComparisonStatus.CURRENT_INCOMPLETE ->
        "Tidak dapat dibandingkan: ${incompleteReasonLabel(value.currentIncompleteReason, "periode terpilih")}."
    ProfitMetricComparisonStatus.PREVIOUS_INCOMPLETE ->
        "Tidak dapat dibandingkan: ${incompleteReasonLabel(value.previousIncompleteReason, "periode pembanding")}."
    ProfitMetricComparisonStatus.BOTH_INCOMPLETE ->
        "Tidak dapat dibandingkan: ${incompleteReasonLabel(value.currentIncompleteReason, "periode terpilih")} dan ${incompleteReasonLabel(value.previousIncompleteReason, "periode pembanding")}."
    ProfitMetricComparisonStatus.CURRENT_NOT_APPLICABLE ->
        "Laba tidak berlaku pada periode terpilih karena tidak ada aktivitas penjualan/retur."
    ProfitMetricComparisonStatus.PREVIOUS_NOT_APPLICABLE ->
        "Laba tidak berlaku pada periode pembanding karena tidak ada aktivitas penjualan/retur."
    ProfitMetricComparisonStatus.BOTH_NOT_APPLICABLE ->
        "Laba tidak berlaku pada kedua periode karena tidak ada aktivitas penjualan/retur."
}

private fun incompleteReasonLabel(
    reason: ProfitMetricIncompleteReason?,
    periodLabel: String
): String = when (reason) {
    ProfitMetricIncompleteReason.HPP_DATA_INCOMPLETE ->
        "HPP $periodLabel belum lengkap"
    ProfitMetricIncompleteReason.INVENTORY_LOSS_DATA_INCOMPLETE ->
        "data kerugian persediaan $periodLabel belum lengkap"
    ProfitMetricIncompleteReason.HPP_AND_INVENTORY_LOSS_DATA_INCOMPLETE ->
        "HPP dan data kerugian persediaan $periodLabel belum lengkap"
    ProfitMetricIncompleteReason.METRIC_UNAVAILABLE ->
        "data $periodLabel belum lengkap"
    null ->
        "kelengkapan data $periodLabel belum diketahui"
}

private fun formatProfitPeriod(period: id.berkahtigaputeri.basicpos.domain.profit.model.ProfitPeriod): String {
    val formatter = SimpleDateFormat("dd MMM yyyy HH:mm", Locale.forLanguageTag("id-ID"))
    return "${formatter.format(Date(period.startInclusiveEpochMillis))} – " +
        formatter.format(Date(period.endExclusiveEpochMillis - 1L))
}

private fun formatDeltaRupiah(value: Long): String = when {
    value > 0L -> "+${formatSignedRupiah(value)}"
    value < 0L -> formatSignedRupiah(value)
    else -> formatSignedRupiah(0L)
}

private fun formatSignedPercent(value: BigDecimal): String {
    val formatted = formatPercent(value)
    return if (value.signum() > 0) "+$formatted" else formatted
}

@Composable
private fun ProductProfitabilitySection(
    products: List<ProductProfitability>,
    unattributedNetSalesRupiah: Long,
    unattributedKnownCogsRupiah: Long
) {
    SectionCard(title = "Profitabilitas produk", tag = "profit.products") {
        if (products.isEmpty()) {
            Text(
                "Belum ada rincian produk yang dapat dianalisis pada periode ini.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.testTag("profit.products.empty")
            )
        } else {
            products.forEach { product ->
                ProductProfitabilityRow(product)
            }
        }
        if (unattributedNetSalesRupiah != 0L || unattributedKnownCogsRupiah != 0L) {
            Text(
                "Rincian historis tanpa ID produk: omzet ${formatSignedRupiah(unattributedNetSalesRupiah)}; HPP diketahui ${formatSignedRupiah(unattributedKnownCogsRupiah)}. Nilai ini masuk ringkasan usaha, tetapi tidak dapat diatribusikan ke produk tertentu.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.testTag("profit.products.unattributed")
            )
        }
    }
}

@Composable
private fun ProductProfitabilityRow(product: ProductProfitability) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("profit.product.${product.productId}"),
        verticalArrangement = Arrangement.spacedBy(5.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                product.productName,
                modifier = Modifier.weight(1f),
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold
            )
            if (product.status == ProductProfitabilityStatus.COMPLETE) {
                Text(
                    "Laba #${product.rank}",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.primary
                )
            } else {
                Text(
                    "HPP sebagian",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.error
                )
            }
        }
        FinancialMetricRow(
            "Omzet setelah diskon",
            formatSignedRupiah(product.netSalesRupiah),
            tag = "profit.product.${product.productId}.sales"
        )
        FinancialMetricRow(
            if (product.status == ProductProfitabilityStatus.COMPLETE) "HPP" else "HPP diketahui",
            formatSignedRupiah(product.knownCogsRupiah),
            tag = "profit.product.${product.productId}.hpp"
        )
        if (product.status == ProductProfitabilityStatus.COMPLETE) {
            FinancialMetricRow(
                "Laba kotor",
                product.grossProfitRupiah?.let(::formatSignedRupiah) ?: "Belum tersedia",
                tag = "profit.product.${product.productId}.gross-profit"
            )
            FinancialMetricRow(
                "Margin laba kotor",
                product.grossMarginPercent?.let(::formatPercent) ?: "Belum tersedia",
                tag = "profit.product.${product.productId}.margin"
            )
        } else {
            Text(
                "Laba kotor sementara: ${formatSignedRupiah(product.partialGrossProfitRupiah)}. HPP historis belum lengkap, jadi angka ini bukan laba final.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.error
            )
        }
        HorizontalDivider()
    }
}

@Composable
private fun ExpenseSummarySection(
    totalRupiah: Long,
    expenseCount: Int,
    categories: List<ProfitExpenseCategorySummary>,
    onOpenFinance: () -> Unit
) {
    SectionCard(title = "Biaya operasional", tag = "profit.expenses") {
        Text(
            formatSignedRupiah(totalRupiah),
            style = MaterialTheme.typography.headlineSmall,
            fontWeight = FontWeight.Bold,
            modifier = Modifier.testTag("profit.expenses.total")
        )
        Text(
            "$expenseCount catatan biaya",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        if (categories.isEmpty()) {
            Text(
                "Belum ada biaya operasional yang dicatat pada periode ini.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.testTag("profit.expenses.empty")
            )
        } else {
            categories.forEach { category ->
                FinancialMetricRow(
                    category.category,
                    formatSignedRupiah(category.amountRupiah),
                    tag = "profit.expense.category.${category.category}"
                )
                Text(
                    "${category.expenseCount} catatan",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
        Button(
            onClick = onOpenFinance,
            modifier = Modifier
                .fillMaxWidth()
                .testTag("profit.expenses.manage")
        ) {
            Text("Kelola biaya operasional")
        }
    }
}

@Composable
private fun DisclosureCard() {
    StateCard(tag = "profit.disclosure") {
        Text(
            "Tentang estimasi keuntungan",
            style = MaterialTheme.typography.titleMedium
        )
        Text(
            "Estimasi laba operasional dihitung dari laba kotor yang didukung snapshot HPP historis, dikurangi biaya operasional dan kerugian persediaan yang tercatat serta telah diketahui nilainya. Data HPP atau kerugian persediaan yang belum lengkap dapat membuat estimasi tidak tersedia.",
            style = MaterialTheme.typography.bodySmall
        )
        Text(
            "Ringkasan ini bukan laporan akuntansi lengkap atau laporan pajak. Pajak, bunga, penyusutan, dan biaya lain yang belum dicatat tidak otomatis diperhitungkan.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

@Composable
private fun SectionCard(
    title: String,
    tag: String,
    content: @Composable () -> Unit
) {
    Card(
        modifier = Modifier.fillMaxWidth().testTag(tag),
        shape = MaterialTheme.shapes.large,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
    ) {
        Column(
            modifier = Modifier.padding(BerkahDimens.cardPadding),
            verticalArrangement = Arrangement.spacedBy(BerkahDimens.componentGap)
        ) {
            BerkahPosSectionHeader(title = title)
            content()
        }
    }
}

@Composable
private fun StateCard(
    tag: String,
    content: @Composable () -> Unit
) {
    Card(
        modifier = Modifier.fillMaxWidth().testTag(tag),
        shape = MaterialTheme.shapes.large,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)
    ) {
        Column(
            modifier = Modifier.padding(BerkahDimens.cardPadding),
            verticalArrangement = Arrangement.spacedBy(BerkahDimens.compactGap)
        ) {
            content()
        }
    }
}

private fun formatSignedRupiah(value: Long): String {
    val sign = if (value < 0L) "−" else ""
    val magnitude = if (value < 0L) Math.negateExact(value) else value
    return sign + Rupiah.from(magnitude).formatIdr()
}

private fun formatPercent(value: BigDecimal): String =
    NumberFormat.getNumberInstance(Locale.forLanguageTag("id-ID")).apply {
        minimumFractionDigits = 2
        maximumFractionDigits = 2
    }.format(value) + "%"
