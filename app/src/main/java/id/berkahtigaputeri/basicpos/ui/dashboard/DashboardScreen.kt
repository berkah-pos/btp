package id.berkahtigaputeri.basicpos.ui.dashboard

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.shape.CircleShape

import android.content.Intent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AccountBalanceWallet
import androidx.compose.material.icons.filled.Inventory2
import androidx.compose.material.icons.filled.PointOfSale
import androidx.compose.material.icons.filled.QrCode2
import androidx.compose.material.icons.filled.ReceiptLong
import androidx.compose.material.icons.filled.WarningAmber
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import id.berkahtigaputeri.basicpos.ui.components.BerkahPosTopAppBar
import id.berkahtigaputeri.basicpos.ui.components.BerkahPosSectionHeader
import id.berkahtigaputeri.basicpos.ui.components.ObservationErrorCard
import id.berkahtigaputeri.basicpos.ui.theme.BerkahDimens
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import id.berkahtigaputeri.basicpos.core.money.Rupiah
import id.berkahtigaputeri.basicpos.core.money.formatIdr
import id.berkahtigaputeri.basicpos.domain.model.PaymentStatus
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private fun formatDashboardTimestamp(epochMillis: Long): String =
    SimpleDateFormat("dd MMM yyyy, HH:mm", Locale.forLanguageTag("id-ID"))
        .format(Date(epochMillis))

@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
fun DashboardScreen(
    viewModel: DashboardViewModel,
    onAddFirstProduct: () -> Unit,
    onOpenCashier: () -> Unit,
    onOpenFinance: () -> Unit,
    onOpenProfitIntelligence: () -> Unit
) {
    val summary by viewModel.summary.collectAsStateWithLifecycle()
    val observationError by viewModel.observationError.collectAsStateWithLifecycle()
    val growthState by viewModel.salesGrowth.collectAsStateWithLifecycle()
    val selectedSalesPeriod by viewModel.selectedSalesPeriod.collectAsStateWithLifecycle()
    val predictiveState by viewModel.predictiveIntelligence.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val applicationContext = context.applicationContext
    val reportGenerator = remember(applicationContext) {
        DashboardPdfReportGenerator(applicationContext)
    }
    val reportSharer = remember(applicationContext) {
        DashboardPdfReportSharer(applicationContext)
    }
    val coroutineScope = rememberCoroutineScope()
    var isSharingReport by remember { mutableStateOf(false) }
    var reportStatusMessage by remember { mutableStateOf<String?>(null) }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        topBar = { BerkahPosTopAppBar(pageTitle = "Ringkasan usaha") }
    ) { innerPadding ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .padding(horizontal = BerkahDimens.screenHorizontal)
                .testTag("dashboard.list"),
            contentPadding = androidx.compose.foundation.layout.PaddingValues(
                top = BerkahDimens.screenVertical,
                bottom = BerkahDimens.screenVertical + 16.dp
            ),
            verticalArrangement = Arrangement.spacedBy(BerkahDimens.sectionGap)
        ) {
            item {
                ObservationErrorCard(message = observationError, onRetry = viewModel::retrySummary)
            }
            item {
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    shape = MaterialTheme.shapes.extraLarge,
                    colors = CardDefaults.cardColors(
                        containerColor = MaterialTheme.colorScheme.primaryContainer
                    )
                ) {
                    Column(
                        modifier = Modifier.padding(BerkahDimens.cardPadding),
                        verticalArrangement = Arrangement.spacedBy(BerkahDimens.compactGap)
                    ) {
                        Text(
                            text = "Hari ini",
                            style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.primary
                        )
                        Text(
                            text = "Ringkasan usaha",
                            style = MaterialTheme.typography.headlineSmall,
                            color = MaterialTheme.colorScheme.onPrimaryContainer
                        )
                        Text(
                            text = "Data diambil langsung dari database lokal perangkat.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onPrimaryContainer
                        )
                    }
                }
                Button(
                    onClick = {
                        if (isSharingReport) return@Button
                        val currentSummary = summary ?: return@Button
                        val reportData = DashboardPdfReportData(
                            summary = currentSummary,
                            salesGrowth = growthState,
                            predictive = predictiveState,
                            selectedSalesPeriod = selectedSalesPeriod,
                            generatedAtEpochMillis = System.currentTimeMillis()
                        )
                        isSharingReport = true
                        reportStatusMessage = null
                        coroutineScope.launch {
                            try {
                                val reportFile = withContext(Dispatchers.IO) {
                                    reportGenerator.generate(reportData)
                                }
                                try {
                                    val sendIntent = reportSharer.createShareIntent(reportFile)
                                    context.startActivity(
                                        Intent.createChooser(
                                            sendIntent,
                                            "Bagikan Ringkasan"
                                        )
                                    )
                                } catch (failure: Exception) {
                                    reportStatusMessage =
                                        "Gagal membuka menu berbagi: ${failure.message ?: "Terjadi kesalahan."}"
                                }
                            } catch (failure: Exception) {
                                reportStatusMessage =
                                    "Gagal membuat PDF Ringkasan: ${failure.message ?: "Terjadi kesalahan."}"
                            } finally {
                                isSharingReport = false
                            }
                        }
                    },
                    enabled = summary != null && !isSharingReport,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("dashboard.share-pdf-report")
                ) {
                    if (isSharingReport) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(18.dp),
                            strokeWidth = 2.dp
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                    }
                    Text(if (isSharingReport) "Menyiapkan Ringkasan…" else "Bagikan Ringkasan")
                }
                reportStatusMessage?.let { message ->
                    Text(
                        text = message,
                        style = MaterialTheme.typography.bodySmall,
                        color = if (message.startsWith("Gagal")) {
                            MaterialTheme.colorScheme.error
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        },
                        modifier = Modifier.testTag("dashboard.pdf-report-status")
                    )
                }
            }

            item {
                if (summary == null) {
                    CircularProgressIndicator()
                } else {
                    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            SummaryCard(
                                modifier = Modifier.weight(1f),
                                label = "Total nilai transaksi terkonfirmasi hari ini (termasuk pajak)",
                                value = Rupiah.from(summary!!.totalSalesTodayRupiah).formatIdr()
                            )
                            SummaryCard(
                                modifier = Modifier.weight(1f),
                                label = "Transaksi terkonfirmasi hari ini",
                                value = summary!!.transactionCountToday.toString()
                            )
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            SummaryCard(
                                modifier = Modifier.weight(1f),
                                label = "Total produk",
                                value = summary!!.productCount.toString()
                            )
                            SummaryCard(
                                modifier = Modifier.weight(1f),
                                label = "Stok rendah",
                                value = summary!!.lowStockCount.toString()
                            )
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            SummaryCard(
                                modifier = Modifier.weight(1f).testTag("dashboard.pending-qris-count"),
                                label = "QRIS menunggu verifikasi",
                                value = "${summary!!.pendingQrisTransactionCount} transaksi"
                            )
                            SummaryCard(
                                modifier = Modifier.weight(1f).testTag("dashboard.pending-qris-total"),
                                label = "Total tagihan QRIS menunggu verifikasi",
                                value = Rupiah.from(summary!!.pendingQrisTotalRupiah).formatIdr()
                            )
                        }
                        Text(
                            text = "Mencakup seluruh transaksi QRIS yang masih pending, termasuk hari sebelumnya. Nilainya tidak termasuk penjualan atau laba sampai pembayaran dikonfirmasi.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.testTag("dashboard.pending-qris-note")
                        )
                    }
                }
            }

            item {
                val currentSummary = summary
                if (currentSummary != null && currentSummary.productCount == 0L) {
                    SectionCard(title = "Mulai gunakan BERKAH POS") {
                        Text(
                            "Tambahkan produk pertama agar katalog dan kasir siap digunakan.",
                            style = MaterialTheme.typography.bodyMedium
                        )
                        Button(
                            onClick = onAddFirstProduct,
                            modifier = Modifier.fillMaxWidth().testTag("dashboard.add-first-product")
                        ) {
                            Text("Tambah produk pertama")
                        }
                    }
                } else if (currentSummary != null && currentSummary.recentTransactions.isEmpty()) {
                    SectionCard(title = "Siap melayani transaksi") {
                        Text(
                            "Produk sudah tersedia. Buka kasir untuk mencatat penjualan pertama.",
                            style = MaterialTheme.typography.bodyMedium
                        )
                        Button(
                            onClick = onOpenCashier,
                            modifier = Modifier.fillMaxWidth().testTag("dashboard.open-cashier")
                        ) {
                            Text("Buka kasir")
                        }
                    }
                }
            }

            item {
                SectionCard(title = "Keuangan usaha") {
                    Text(
                        "Pantau penjualan bersih, HPP, laba kotor, biaya operasional, dan laba usaha.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Button(
                        onClick = onOpenProfitIntelligence,
                        modifier = Modifier.fillMaxWidth().testTag("dashboard.open-profit-intelligence")
                    ) {
                        Text("Buka Profit Intelligence")
                    }
                    Button(
                        onClick = onOpenFinance,
                        modifier = Modifier.fillMaxWidth().testTag("dashboard.open-finance")
                    ) {
                        Text("Kelola keuangan dan biaya")
                    }
                }
            }

            item {
                SalesGrowthSection(
                    periodType = selectedSalesPeriod,
                    state = growthState,
                    onPeriodSelected = viewModel::selectSalesPeriod,
                    onCandleSelected = viewModel::selectSalesCandle,
                    onOpenCashier = onOpenCashier
                )
            }

            item {
                PredictiveIntelligenceSection(
                    state = predictiveState,
                    onRetry = viewModel::retryPredictiveIntelligence
                )
            }

            item {
                SectionCard(title = "Produk dengan stok rendah") {
                    val products = summary?.lowStockProducts.orEmpty()
                    if (products.isEmpty()) {
                        Text(
                            text = "Belum ada produk dengan stok ${summary?.lowStockThreshold ?: 5L} unit atau kurang.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    } else {
                        products.forEach { product ->
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Text(product.name, modifier = Modifier.weight(1f))
                                Text(
                                    text = "${product.stockQuantity} unit",
                                    style = MaterialTheme.typography.labelLarge
                                )
                            }
                        }
                    }
                }
            }

            item {
                SectionCard(title = "Transaksi terbaru") {
                    val transactions = summary?.recentTransactions.orEmpty()
                    if (transactions.isEmpty()) {
                        Text(
                            text = "Belum ada transaksi. Transaksi yang disimpan akan muncul di sini.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    } else {
                        transactions.forEach { transaction ->
                            Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                                Text(
                                    text = transaction.transactionNumber,
                                    style = MaterialTheme.typography.titleSmall
                                )
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    Text(
                                        text = formatDashboardTimestamp(transaction.createdAtEpochMillis),
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                    Text(
                                        text = "Nilai tagihan: ${Rupiah.from(transaction.totalRupiah).formatIdr()}",
                                        style = MaterialTheme.typography.bodyMedium
                                    )
                                }
                                Text(
                                    text = "Status pembayaran: ${dashboardPaymentStatusLabel(transaction.paymentStatus)}",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = if (transaction.paymentStatus == PaymentStatus.PENDING_VERIFICATION) {
                                        MaterialTheme.colorScheme.tertiary
                                    } else {
                                        MaterialTheme.colorScheme.onSurfaceVariant
                                    },
                                    modifier = Modifier.testTag(
                                        "dashboard.transaction-payment-status.${transaction.id}"
                                    )
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SummaryCard(
    modifier: Modifier = Modifier,
    label: String,
    value: String
) {
    val icon: ImageVector = when {
        label.startsWith("Total nilai") -> Icons.Filled.AccountBalanceWallet
        label.startsWith("Transaksi") -> Icons.Filled.ReceiptLong
        label == "Total produk" -> Icons.Filled.Inventory2
        label == "Stok rendah" -> Icons.Filled.WarningAmber
        label.contains("QRIS") -> Icons.Filled.QrCode2
        else -> Icons.Filled.PointOfSale
    }
    val iconContainer = if (label.contains("QRIS")) {
        MaterialTheme.colorScheme.secondaryContainer
    } else {
        MaterialTheme.colorScheme.primaryContainer
    }
    val iconTint = if (label.contains("QRIS")) {
        MaterialTheme.colorScheme.onSecondaryContainer
    } else {
        MaterialTheme.colorScheme.onPrimaryContainer
    }
    Card(
        modifier = modifier,
        shape = MaterialTheme.shapes.large,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
    ) {
        Column(
            modifier = Modifier.padding(BerkahDimens.cardPadding),
            verticalArrangement = Arrangement.spacedBy(BerkahDimens.compactGap)
        ) {
            Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                Surface(
                    shape = CircleShape,
                    color = iconContainer
                ) {
                    Icon(
                        imageVector = icon,
                        contentDescription = null,
                        modifier = Modifier.padding(7.dp).size(20.dp),
                        tint = iconTint
                    )
                }
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = label,
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 3
                )
            }
            Text(
                text = value,
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 2
            )
        }
    }
}

@Composable
private fun SectionCard(
    title: String,
    content: @Composable () -> Unit
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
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
