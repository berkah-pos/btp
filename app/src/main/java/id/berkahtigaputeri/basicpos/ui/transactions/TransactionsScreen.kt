package id.berkahtigaputeri.basicpos.ui.transactions

import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.layout.PaddingValues

import android.content.Intent
import androidx.compose.foundation.clickable
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Checkbox
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import id.berkahtigaputeri.basicpos.ui.components.BerkahPosSectionHeader
import id.berkahtigaputeri.basicpos.ui.components.BerkahPosStatusIndicator
import id.berkahtigaputeri.basicpos.ui.components.BerkahPosStatusTone
import id.berkahtigaputeri.basicpos.ui.theme.BerkahDimens
import id.berkahtigaputeri.basicpos.ui.components.BerkahPosTopAppBar
import id.berkahtigaputeri.basicpos.ui.components.ObservationErrorCard
import androidx.compose.runtime.Composable
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import id.berkahtigaputeri.basicpos.core.money.Rupiah
import id.berkahtigaputeri.basicpos.core.money.formatIdr
import id.berkahtigaputeri.basicpos.domain.model.PaymentMethod
import id.berkahtigaputeri.basicpos.domain.model.PaymentStatus
import id.berkahtigaputeri.basicpos.domain.model.SaleReceipt
import id.berkahtigaputeri.basicpos.domain.model.SalesReturnLineInput
import id.berkahtigaputeri.basicpos.domain.model.SalesReturnRequest
import id.berkahtigaputeri.basicpos.domain.model.newSalesReturnNumber
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
fun TransactionsScreen(
    viewModel: TransactionsViewModel
) {
    val context = LocalContext.current
    val transactions by viewModel.transactions.collectAsStateWithLifecycle()
    val historyCounts by viewModel.historyCounts.collectAsStateWithLifecycle()
    val hasMoreTransactions by viewModel.hasMoreTransactions.collectAsStateWithLifecycle()
    val observationError by viewModel.observationError.collectAsStateWithLifecycle()
    val query by viewModel.searchQuery.collectAsStateWithLifecycle()
    val receipt by viewModel.receipt.collectAsStateWithLifecycle()
    val message by viewModel.message.collectAsStateWithLifecycle()
    val isConfirmingPersonalQrisTransfer by viewModel.isConfirmingPersonalQrisTransfer.collectAsStateWithLifecycle()
    var confirmingPersonalQrisReceipt by androidx.compose.runtime.remember {
        androidx.compose.runtime.mutableStateOf<SaleReceipt?>(null)
    }
    var personalQrisAttestations by androidx.compose.runtime.remember(confirmingPersonalQrisReceipt?.sale?.id) {
        androidx.compose.runtime.mutableStateOf<Set<Int>>(emptySet())
    }
    var returningReceipt by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf<SaleReceipt?>(null) }
    var returnRequestNumber by androidx.compose.runtime.remember(returningReceipt?.sale?.id) {
        androidx.compose.runtime.mutableStateOf(newSalesReturnNumber())
    }
    var returnQuantities by androidx.compose.runtime.remember(returningReceipt?.sale?.id) {
        androidx.compose.runtime.mutableStateOf<Map<Long, String>>(emptyMap())
    }
    var restockSelections by androidx.compose.runtime.remember(returningReceipt?.sale?.id) {
        androidx.compose.runtime.mutableStateOf<Map<Long, Boolean>>(emptyMap())
    }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        topBar = { BerkahPosTopAppBar(pageTitle = "Riwayat transaksi") }
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .padding(horizontal = BerkahDimens.screenHorizontal)
                .padding(vertical = BerkahDimens.screenVertical),
            verticalArrangement = Arrangement.spacedBy(BerkahDimens.sectionGap)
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
                    BerkahPosSectionHeader(
                        title = "Pembayaran & riwayat",
                        supportingText = "Tinjau status pembayaran, referensi, dan rekonsiliasi QRIS."
                    )
                    Button(
                        onClick = viewModel::openQrisReconciliation,
                        modifier = Modifier.fillMaxWidth()
                            .heightIn(min = BerkahDimens.minimumTouchTarget)
                            .testTag("transactions.open-qris-reconciliation"),
                        shape = MaterialTheme.shapes.medium
                    ) {
                        Text("Rekonsiliasi QRIS")
                    }
                    OutlinedTextField(
                        value = query,
                        onValueChange = viewModel::updateQuery,
                        modifier = Modifier.fillMaxWidth().testTag("transactions.search"),
                        singleLine = true,
                        shape = MaterialTheme.shapes.medium,
                        keyboardOptions = KeyboardOptions.Default,
                        label = { Text("Cari nomor transaksi") }
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        TransactionSummaryMetric(
                            modifier = Modifier.weight(1f),
                            label = "Total transaksi",
                            value = historyCounts.totalCount.toString(),
                            tag = "transactions.metric.total",
                            tone = MaterialTheme.colorScheme.primaryContainer,
                            contentTone = MaterialTheme.colorScheme.onPrimaryContainer
                        )
                        TransactionSummaryMetric(
                            modifier = Modifier.weight(1f),
                            label = "Lunas",
                            value = historyCounts.paidCount.toString(),
                            tag = "transactions.metric.paid",
                            tone = MaterialTheme.colorScheme.surfaceVariant,
                            contentTone = MaterialTheme.colorScheme.onSurface
                        )
                        TransactionSummaryMetric(
                            modifier = Modifier.weight(1f),
                            label = "Menunggu verifikasi",
                            value = historyCounts.pendingCount.toString(),
                            tag = "transactions.metric.pending",
                            tone = MaterialTheme.colorScheme.secondaryContainer,
                            contentTone = MaterialTheme.colorScheme.onSecondaryContainer
                        )
                    }
                }
            }

            ObservationErrorCard(message = observationError, onRetry = viewModel::retryTransactions)

            if (message != null) {
                Card(
                    modifier = Modifier.fillMaxWidth()
                        .semantics { liveRegion = LiveRegionMode.Polite },
                    shape = MaterialTheme.shapes.large,
                    colors = CardDefaults.cardColors(
                        containerColor = MaterialTheme.colorScheme.secondaryContainer
                    )
                ) {
                    Row(
                        modifier = Modifier.padding(BerkahDimens.cardPadding),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text(
                            message.orEmpty(),
                            modifier = Modifier.weight(1f),
                            color = MaterialTheme.colorScheme.onSecondaryContainer
                        )
                        TextButton(onClick = viewModel::dismissMessage) { Text("Tutup") }
                    }
                }
            }

            if (transactions.isEmpty()) {
                Surface(
                    modifier = Modifier.fillMaxWidth().weight(1f),
                    shape = MaterialTheme.shapes.extraLarge,
                    color = MaterialTheme.colorScheme.surfaceVariant
                ) {
                    Column(
                        modifier = Modifier.padding(24.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                        horizontalAlignment = androidx.compose.ui.Alignment.CenterHorizontally
                    ) {
                        Text(
                            text = if (query.isBlank()) {
                                "Belum ada transaksi yang tersimpan."
                            } else {
                                "Nomor transaksi tidak ditemukan."
                            },
                            style = MaterialTheme.typography.titleMedium,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Text(
                            text = if (query.isBlank()) {
                                "Transaksi yang tersimpan akan muncul di sini."
                            } else {
                                "Periksa nomor transaksi dan coba pencarian lain."
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            } else {
                Column(modifier = Modifier.weight(1f).fillMaxWidth()) {
                    BerkahPosSectionHeader(
                        title = "Daftar transaksi",
                        supportingText = "${transactions.size} dari ${historyCounts.totalCount} hasil pada pencarian saat ini."
                    )
                    Spacer(Modifier.height(8.dp))
                    LazyColumn(
                        modifier = Modifier.fillMaxSize().testTag("transactions.list"),
                        verticalArrangement = Arrangement.spacedBy(BerkahDimens.componentGap),
                        contentPadding = PaddingValues(bottom = 24.dp)
                    ) {
                    items(transactions, key = { it.id }) { sale ->
                        Card(
                            modifier = Modifier.fillMaxWidth()
                                .testTag("transactions.row")
                                .clickable(role = Role.Button) { viewModel.openReceipt(sale.id) }
                                .semantics {
                                    contentDescription = "Buka struk transaksi ${sale.transactionNumber}, total ${Rupiah.from(sale.totalRupiah).formatIdr()}"
                                },
                            shape = MaterialTheme.shapes.large,
                            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
                        ) {
                            Column(
                                modifier = Modifier.padding(BerkahDimens.cardPadding),
                                verticalArrangement = Arrangement.spacedBy(BerkahDimens.componentGap)
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = androidx.compose.ui.Alignment.CenterVertically
                                ) {
                                    Text(
                                        sale.transactionNumber,
                                        modifier = Modifier.weight(1f),
                                        style = MaterialTheme.typography.titleSmall
                                    )
                                    BerkahPosStatusIndicator(
                                        label = sale.paymentStatus.displayLabel(),
                                        tone = sale.paymentStatus.statusTone()
                                    )
                                }
                                Text(
                                    text = "Metode pembayaran: ${sale.paymentMethod.label}",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                                Text(
                                    text = "Status pembayaran: ${sale.paymentStatus.displayLabel()}",
                                    modifier = Modifier.testTag("transactions.payment-status.${sale.id}"),
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                                if (sale.paymentStatus == PaymentStatus.PAID) {
                                    sale.paymentReference?.takeIf(String::isNotBlank)?.let {
                                        Text("Referensi QRIS: $it", style = MaterialTheme.typography.bodySmall)
                                    }
                                    sale.paymentConfirmedAtEpochMillis?.let {
                                        Text(
                                            "Waktu konfirmasi: ${formatTransactionDate(it)}",
                                            style = MaterialTheme.typography.bodySmall
                                        )
                                    }
                                }
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = androidx.compose.ui.Alignment.Bottom
                                ) {
                                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                        Text(
                                            formatTransactionDate(sale.createdAtEpochMillis),
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                        Text(
                                            "Dibayar ${Rupiah.from(sale.paidRupiah).formatIdr()}  •  Kembalian ${Rupiah.from(sale.changeRupiah).formatIdr()}",
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                    Text(
                                        Rupiah.from(sale.totalRupiah).formatIdr(),
                                        style = MaterialTheme.typography.titleLarge,
                                        color = MaterialTheme.colorScheme.primary
                                    )
                                }
                            }
                        }
                    }
                    if (hasMoreTransactions) {
                        item(key = "transactions.load-more") {
                            Button(
                                onClick = viewModel::loadMoreTransactions,
                                modifier = Modifier.fillMaxWidth()
                                    .heightIn(min = BerkahDimens.minimumTouchTarget)
                                    .testTag("transactions.load-more"),
                                shape = MaterialTheme.shapes.medium
                            ) {
                                Text("Muat lebih banyak transaksi")
                            }
                        }
                    }
                }
            }
        }
    }
    }

    receipt?.let { saved ->
        AlertDialog(
            onDismissRequest = viewModel::closeReceipt,
            shape = MaterialTheme.shapes.extraLarge,
            containerColor = MaterialTheme.colorScheme.surface,
            title = {
                Text(
                    "Struk transaksi",
                    style = MaterialTheme.typography.titleLarge,
                    modifier = Modifier.testTag("transactions.receipt.title")
                )
            },
            text = { ReceiptDetails(saved) },
            confirmButton = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (
                        saved.sale.paymentMethod == PaymentMethod.PERSONAL_QRIS_TRANSFER &&
                        saved.sale.paymentStatus == PaymentStatus.PENDING_VERIFICATION
                    ) {
                        Button(
                            onClick = {
                                confirmingPersonalQrisReceipt = saved
                                personalQrisAttestations = emptySet()
                            },
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = BerkahDimens.minimumTouchTarget)
                                .testTag("transactions.personal-qris.confirm-open"),
                            shape = MaterialTheme.shapes.medium
                        ) {
                            Text("Konfirmasi dana diterima")
                        }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        if (saved.sale.paymentStatus == PaymentStatus.PAID) {
                            TextButton(onClick = { returningReceipt = saved }) {
                                Text("Retur barang")
                            }
                        }
                        Button(
                            onClick = {
                                val intent = Intent(Intent.ACTION_SEND).apply {
                                    type = "text/plain"
                                    putExtra(Intent.EXTRA_TEXT, buildReceiptText(saved))
                                }
                                context.startActivity(Intent.createChooser(intent, "Bagikan struk"))
                            },
                            modifier = Modifier.heightIn(min = BerkahDimens.minimumTouchTarget),
                            shape = MaterialTheme.shapes.medium
                        ) {
                            Text("Bagikan")
                        }
                    }
                }
            },
            dismissButton = {
                TextButton(onClick = viewModel::closeReceipt) { Text("Tutup") }
            }
        )
    }
    confirmingPersonalQrisReceipt?.takeIf {
        it.sale.paymentMethod == PaymentMethod.PERSONAL_QRIS_TRANSFER &&
            it.sale.paymentStatus == PaymentStatus.PENDING_VERIFICATION
    }?.let { selectedReceipt ->
        AlertDialog(
            onDismissRequest = {
                if (!isConfirmingPersonalQrisTransfer) {
                    confirmingPersonalQrisReceipt = null
                }
            },
            shape = MaterialTheme.shapes.extraLarge,
            containerColor = MaterialTheme.colorScheme.surface,
            title = { Text("Konfirmasi dana diterima", style = MaterialTheme.typography.titleLarge) },
            text = {
                Column(
                    modifier = Modifier
                        .heightIn(max = 480.dp)
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Card(
                        modifier = Modifier.fillMaxWidth(),
                        shape = MaterialTheme.shapes.large,
                        colors = CardDefaults.cardColors(
                            containerColor = MaterialTheme.colorScheme.secondaryContainer
                        )
                    ) {
                        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text(
                                "Periksa dana pada rekening penerima yang sebenarnya.",
                                style = MaterialTheme.typography.titleSmall,
                                color = MaterialTheme.colorScheme.onSecondaryContainer
                            )
                            Text(
                                "Lanjutkan hanya setelah pemilik rekening penerima memeriksa penerimaan dana melalui kanal resmi yang digunakannya.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSecondaryContainer
                            )
                        }
                    }
                    Card(
                        modifier = Modifier.fillMaxWidth(),
                        shape = MaterialTheme.shapes.large,
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)
                    ) {
                        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                            Text("Transaksi", style = MaterialTheme.typography.labelMedium)
                            Text(selectedReceipt.sale.transactionNumber, style = MaterialTheme.typography.titleSmall)
                            Text(
                                Rupiah.from(selectedReceipt.sale.totalRupiah).formatIdr(),
                                style = MaterialTheme.typography.headlineSmall,
                                color = MaterialTheme.colorScheme.primary
                            )
                        }
                    }
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .toggleable(
                                value = 1 in personalQrisAttestations,
                                enabled = !isConfirmingPersonalQrisTransfer,
                                role = Role.Checkbox,
                                onValueChange = { checked ->
                                    personalQrisAttestations =
                                        if (checked) personalQrisAttestations + 1
                                        else personalQrisAttestations - 1
                                }
                            )
                            .testTag("transactions.personal-qris.attestation.row.1"),
                        verticalAlignment = androidx.compose.ui.Alignment.CenterVertically
                    ) {
                        Checkbox(
                            checked = 1 in personalQrisAttestations,
                            onCheckedChange = null,
                            enabled = !isConfirmingPersonalQrisTransfer,
                            modifier = Modifier.testTag("transactions.personal-qris.attestation.1")
                        )
                        Text(
                            "Pemilik rekening penerima telah memeriksa penerimaan dana melalui kanal resmi yang digunakannya.",
                            modifier = Modifier.weight(1f)
                        )
                    }
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .toggleable(
                                value = 2 in personalQrisAttestations,
                                enabled = !isConfirmingPersonalQrisTransfer,
                                role = Role.Checkbox,
                                onValueChange = { checked ->
                                    personalQrisAttestations =
                                        if (checked) personalQrisAttestations + 2
                                        else personalQrisAttestations - 2
                                }
                            )
                            .testTag("transactions.personal-qris.attestation.row.2"),
                        verticalAlignment = androidx.compose.ui.Alignment.CenterVertically
                    ) {
                        Checkbox(
                            checked = 2 in personalQrisAttestations,
                            onCheckedChange = null,
                            enabled = !isConfirmingPersonalQrisTransfer,
                            modifier = Modifier.testTag("transactions.personal-qris.attestation.2")
                        )
                        Text(
                            "Transfer masuk terlihat pada riwayat transaksi rekening penerima atau notifikasi resmi.",
                            modifier = Modifier.weight(1f)
                        )
                    }
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .toggleable(
                                value = 3 in personalQrisAttestations,
                                enabled = !isConfirmingPersonalQrisTransfer,
                                role = Role.Checkbox,
                                onValueChange = { checked ->
                                    personalQrisAttestations =
                                        if (checked) personalQrisAttestations + 3
                                        else personalQrisAttestations - 3
                                }
                            )
                            .testTag("transactions.personal-qris.attestation.row.3"),
                        verticalAlignment = androidx.compose.ui.Alignment.CenterVertically
                    ) {
                        Checkbox(
                            checked = 3 in personalQrisAttestations,
                            onCheckedChange = null,
                            enabled = !isConfirmingPersonalQrisTransfer,
                            modifier = Modifier.testTag("transactions.personal-qris.attestation.3")
                        )
                        Text(
                            "Jumlah yang diterima sama persis dengan total transaksi POS.",
                            modifier = Modifier.weight(1f)
                        )
                    }
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .toggleable(
                                value = 4 in personalQrisAttestations,
                                enabled = !isConfirmingPersonalQrisTransfer,
                                role = Role.Checkbox,
                                onValueChange = { checked ->
                                    personalQrisAttestations =
                                        if (checked) personalQrisAttestations + 4
                                        else personalQrisAttestations - 4
                                }
                            )
                            .testTag("transactions.personal-qris.attestation.row.4"),
                        verticalAlignment = androidx.compose.ui.Alignment.CenterVertically
                    ) {
                        Checkbox(
                            checked = 4 in personalQrisAttestations,
                            onCheckedChange = null,
                            enabled = !isConfirmingPersonalQrisTransfer,
                            modifier = Modifier.testTag("transactions.personal-qris.attestation.4")
                        )
                        Text(
                            "Dana diterima oleh rekening tujuan yang dimaksud.",
                            modifier = Modifier.weight(1f)
                        )
                    }
                    Surface(
                        modifier = Modifier.fillMaxWidth(),
                        shape = MaterialTheme.shapes.medium,
                        color = MaterialTheme.colorScheme.errorContainer
                    ) {
                        Text(
                            "Pemindaian QR oleh pembayar, tangkapan layar, layar sukses di ponsel pembayar, atau kedaluwarsa QR bukan bukti dana diterima.",
                            modifier = Modifier.padding(12.dp),
                            color = MaterialTheme.colorScheme.onErrorContainer,
                            style = MaterialTheme.typography.bodySmall
                        )
                    }
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        viewModel.confirmPersonalQrisTransferReceived(
                            transactionId = selectedReceipt.sale.id,
                            expectedTotalRupiah = selectedReceipt.sale.totalRupiah,
                            onConfirmed = { confirmingPersonalQrisReceipt = null }
                        )
                    },
                    enabled = personalQrisAttestations.size == 4 &&
                        !isConfirmingPersonalQrisTransfer,
                    modifier = Modifier.testTag("transactions.personal-qris.confirm")
                ) {
                    Text(
                        if (isConfirmingPersonalQrisTransfer) "Menyimpan..."
                        else "Konfirmasi dana diterima"
                    )
                }
            },
            dismissButton = {
                TextButton(
                    onClick = { confirmingPersonalQrisReceipt = null },
                    enabled = !isConfirmingPersonalQrisTransfer
                ) {
                    Text("Batal")
                }
            }
        )
    }

    returningReceipt?.takeIf { it.sale.paymentStatus == PaymentStatus.PAID }?.let { returnReceipt ->
        AlertDialog(
            onDismissRequest = { returningReceipt = null },
            title = { Text("Retur barang") },
            text = {
                Column(
                    modifier = Modifier.heightIn(max = 480.dp).verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(
                        "Transaksi ${returnReceipt.sale.transactionNumber}. Masukkan jumlah yang dikembalikan. " +
                            "Retur direkam pada tanggal sekarang; pajak dicatat sebagai pengembalian pajak, bukan pendapatan. " +
                            "Nominal pengembalian adalah hasil perhitungan, bukan bukti dana telah dibayarkan. " +
                            "Metode dan konfirmasi pembayaran pengembalian tidak dicatat aplikasi.",
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.testTag("transactions.return.explanation")
                    )
                    returnReceipt.items.forEach { item ->
                        val remaining = item.quantity - item.returnedQuantity
                        Card(Modifier.fillMaxWidth()) {
                            Column(Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                Text(item.productName, style = MaterialTheme.typography.titleSmall)
                                Text(
                                    "Terjual: ${item.quantity} • Sudah diretur: ${item.returnedQuantity} • Sisa: $remaining",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                                OutlinedTextField(
                                    value = returnQuantities[item.id] ?: "0",
                                    onValueChange = {
                                        returnQuantities = returnQuantities + (item.id to it.filter(Char::isDigit))
                                    },
                                    modifier = Modifier.fillMaxWidth().testTag("return.quantity.${item.id}"),
                                    singleLine = true,
                                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                                    label = { Text("Jumlah retur (maks. $remaining)") },
                                    enabled = remaining > 0
                                )
                                val restockAllowed = item.unitCostRupiah != null && item.productId != null
                                Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                                    Checkbox(
                                        checked = restockSelections[item.id] ?: false,
                                        onCheckedChange = { checked ->
                                            restockSelections = restockSelections + (item.id to checked)
                                        },
                                        enabled = restockAllowed && remaining > 0
                                    )
                                    Text("Barang layak jual dan masuk kembali ke stok")
                                }
                                if (!restockAllowed) {
                                    Text(
                                        "HPP transaksi ini tidak tercatat atau produk telah dihapus; restock otomatis tidak tersedia.",
                                        color = MaterialTheme.colorScheme.error,
                                        style = MaterialTheme.typography.bodySmall
                                    )
                                }
                            }
                        }
                    }
                }
            },
            confirmButton = {
                Button(onClick = {
                    val lines = returnReceipt.items.mapNotNull { item ->
                        val qty = returnQuantities[item.id]?.toLongOrNull() ?: 0L
                        if (qty <= 0) null else SalesReturnLineInput(
                            sourceTransactionItemId = item.id,
                            quantity = qty,
                            restock = restockSelections[item.id] ?: false
                        )
                    }
                    if (lines.isEmpty()) {
                        returningReceipt = null
                    } else {
                        viewModel.returnItems(
                            SalesReturnRequest(
                                sourceTransactionId = returnReceipt.sale.id,
                                lines = lines,
                                note = "Retur melalui riwayat transaksi",
                                returnNumber = returnRequestNumber
                            )
                        )
                        returningReceipt = null
                        viewModel.closeReceipt()
                    }
                }) { Text("Simpan retur") }
            },
            dismissButton = {
                TextButton(onClick = { returningReceipt = null }) { Text("Kembali") }
            }
        )
    }
}

@Composable
private fun ReceiptDetails(receipt: SaleReceipt) {
    val storeProfile = receipt.storeProfileSnapshot
    val isPendingVerification =
        receipt.sale.paymentStatus == PaymentStatus.PENDING_VERIFICATION
    val paidRupiah = if (isPendingVerification) 0L else receipt.sale.paidRupiah
    val changeRupiah = if (isPendingVerification) 0L else receipt.sale.changeRupiah
    Column(
        modifier = Modifier
            .heightIn(max = 480.dp)
            .verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(BerkahDimens.componentGap)
    ) {
        Surface(
            modifier = Modifier.fillMaxWidth(),
            shape = MaterialTheme.shapes.large,
            color = MaterialTheme.colorScheme.surfaceVariant
        ) {
            Column(
                modifier = Modifier.padding(BerkahDimens.cardPadding),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Text(
                    storeProfile?.storeName ?: "BERKAH POS",
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = androidx.compose.ui.text.font.FontWeight.Bold
                )
                storeProfile?.ownerName?.takeIf(String::isNotBlank)?.let {
                    Text("Pemilik: $it", style = MaterialTheme.typography.bodySmall)
                }
                storeProfile?.address?.takeIf(String::isNotBlank)?.let {
                    Text(it, style = MaterialTheme.typography.bodySmall)
                }
                storeProfile?.phoneNumber?.takeIf(String::isNotBlank)?.let {
                    Text(it, style = MaterialTheme.typography.bodySmall)
                }
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                Text(receipt.sale.transactionNumber, style = MaterialTheme.typography.titleSmall)
                Text(
                    formatTransactionDate(receipt.sale.createdAtEpochMillis),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
        Surface(
            modifier = Modifier.fillMaxWidth(),
            shape = MaterialTheme.shapes.large,
            color = if (isPendingVerification) MaterialTheme.colorScheme.secondaryContainer
            else MaterialTheme.colorScheme.primaryContainer
        ) {
            Column(Modifier.padding(BerkahDimens.cardPadding), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = androidx.compose.ui.Alignment.CenterVertically
                ) {
                    Text("Status pembayaran", style = MaterialTheme.typography.labelMedium)
                    BerkahPosStatusIndicator(
                        label = receipt.sale.paymentStatus.displayLabel(),
                        tone = receipt.sale.paymentStatus.statusTone()
                    )
                }
                Text(receipt.sale.paymentMethod.label, style = MaterialTheme.typography.titleSmall)
                if (isPendingVerification) {
                    Text(
                        "Pembayaran belum dikonfirmasi. Nominal dibayar dan kembalian tetap Rp 0 sampai verifikasi berhasil.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSecondaryContainer
                    )
                } else {
                    receipt.sale.paymentReference?.takeIf(String::isNotBlank)?.let {
                        Text("Referensi QRIS: $it", style = MaterialTheme.typography.bodySmall)
                    }
                    receipt.sale.paymentConfirmedAtEpochMillis?.let {
                        Text(
                            "Waktu konfirmasi: ${formatTransactionDate(it)}",
                            style = MaterialTheme.typography.bodySmall
                        )
                    }
                }
            }
        }
        Surface(
            modifier = Modifier.fillMaxWidth(),
            shape = MaterialTheme.shapes.large,
            color = MaterialTheme.colorScheme.surface,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
        ) {
            Column(
                modifier = Modifier.padding(BerkahDimens.cardPadding),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                BerkahPosSectionHeader(
                    title = "Rincian item",
                    supportingText = "${receipt.items.size} baris produk dalam transaksi."
                )
                receipt.items.forEach { item ->
                    val itemTag = item.sku ?: item.productId?.toString() ?: "unknown"
                    Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                        Text(
                            "${item.productName} × ${item.quantity}",
                            modifier = Modifier.testTag("transactions.receipt.item.$itemTag"),
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = androidx.compose.ui.text.font.FontWeight.Medium
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text(
                                Rupiah.from(item.unitPriceRupiah).formatIdr(),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Text(
                                Rupiah.from(item.lineTotalRupiah).formatIdr(),
                                style = MaterialTheme.typography.bodyMedium
                            )
                        }
                    }
                }
            }
        }
        Surface(
            modifier = Modifier.fillMaxWidth(),
            shape = MaterialTheme.shapes.large,
            color = MaterialTheme.colorScheme.primaryContainer
        ) {
            Column(
                modifier = Modifier.padding(BerkahDimens.cardPadding),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                BerkahPosSectionHeader(title = "Ringkasan pembayaran")
                ReceiptAmountRow("Subtotal", receipt.subtotalRupiah)
                ReceiptAmountRow("Diskon", receipt.discountRupiah)
                ReceiptAmountRow("Pajak", receipt.taxRupiah)
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                ReceiptAmountRow(
                    "Total",
                    receipt.sale.totalRupiah,
                    modifier = Modifier.testTag("transactions.receipt.total"),
                    emphasized = true
                )
                ReceiptAmountRow("Dibayar", paidRupiah)
                ReceiptAmountRow("Kembalian", changeRupiah)
            }
        }
        storeProfile?.receiptFooter?.takeIf(String::isNotBlank)?.let {
            Text(
                it,
                modifier = Modifier.fillMaxWidth(),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

@Composable
private fun TransactionSummaryMetric(
    modifier: Modifier,
    label: String,
    value: String,
    tag: String,
    tone: androidx.compose.ui.graphics.Color,
    contentTone: androidx.compose.ui.graphics.Color
) {
    Surface(modifier = modifier, shape = MaterialTheme.shapes.medium, color = tone) {
        Column(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp)
        ) {
            Text(
                value,
                modifier = Modifier.testTag(tag),
                style = MaterialTheme.typography.titleLarge,
                fontWeight = androidx.compose.ui.text.font.FontWeight.SemiBold,
                color = contentTone
            )
            Text(label, style = MaterialTheme.typography.labelSmall, color = contentTone)
        }
    }
}

@Composable
private fun ReceiptAmountRow(
    label: String,
    amount: Long,
    modifier: Modifier = Modifier,
    emphasized: Boolean = false
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = androidx.compose.ui.Alignment.CenterVertically
    ) {
        Text(
            label,
            style = if (emphasized) MaterialTheme.typography.titleMedium else MaterialTheme.typography.bodyMedium,
            fontWeight = if (emphasized) androidx.compose.ui.text.font.FontWeight.SemiBold
            else androidx.compose.ui.text.font.FontWeight.Normal
        )
        Text(
            Rupiah.from(amount).formatIdr(),
            modifier = modifier,
            style = if (emphasized) MaterialTheme.typography.titleLarge else MaterialTheme.typography.bodyMedium,
            fontWeight = if (emphasized) androidx.compose.ui.text.font.FontWeight.Bold
            else androidx.compose.ui.text.font.FontWeight.Medium,
            color = if (emphasized) MaterialTheme.colorScheme.onPrimaryContainer
            else MaterialTheme.colorScheme.onSurface
        )
    }
}

private fun formatTransactionDate(epochMillis: Long): String =
    SimpleDateFormat("dd MMM yyyy, HH:mm", Locale.forLanguageTag("id-ID"))
        .format(Date(epochMillis))

private fun PaymentStatus.displayLabel(): String = when (this) {
    PaymentStatus.PAID -> "Lunas"
    PaymentStatus.PENDING_VERIFICATION -> "Menunggu verifikasi"
}

private fun PaymentStatus.statusTone(): BerkahPosStatusTone = when (this) {
    PaymentStatus.PAID -> BerkahPosStatusTone.Success
    PaymentStatus.PENDING_VERIFICATION -> BerkahPosStatusTone.Warning
}

private fun buildReceiptText(receipt: SaleReceipt): String = buildString {
    val storeProfile = receipt.storeProfileSnapshot
    val isPendingVerification =
        receipt.sale.paymentStatus == PaymentStatus.PENDING_VERIFICATION
    val paidRupiah = if (isPendingVerification) 0L else receipt.sale.paidRupiah
    val changeRupiah = if (isPendingVerification) 0L else receipt.sale.changeRupiah
    appendLine(storeProfile?.storeName ?: "BERKAH POS")
    storeProfile?.ownerName?.takeIf(String::isNotBlank)?.let { appendLine("Pemilik: $it") }
    storeProfile?.address?.takeIf(String::isNotBlank)?.let { appendLine(it) }
    storeProfile?.phoneNumber?.takeIf(String::isNotBlank)?.let { appendLine(it) }
    appendLine(receipt.sale.transactionNumber)
    appendLine(formatTransactionDate(receipt.sale.createdAtEpochMillis))
    appendLine("Metode pembayaran: ${receipt.sale.paymentMethod.label}")
    appendLine("Status pembayaran: ${receipt.sale.paymentStatus.displayLabel()}")
    if (!isPendingVerification) {
        receipt.sale.paymentReference?.takeIf(String::isNotBlank)?.let {
            appendLine("Referensi QRIS: $it")
        }
        receipt.sale.paymentConfirmedAtEpochMillis?.let {
            appendLine("Waktu konfirmasi: ${formatTransactionDate(it)}")
        }
    }
    appendLine("------------------------------")
    receipt.items.forEach { item ->
        appendLine(item.productName)
        appendLine("  ${item.quantity} x ${Rupiah.from(item.unitPriceRupiah).formatIdr()} = ${Rupiah.from(item.lineTotalRupiah).formatIdr()}")
    }
    appendLine("------------------------------")
    appendLine("Subtotal: ${Rupiah.from(receipt.subtotalRupiah).formatIdr()}")
    appendLine("Diskon: ${Rupiah.from(receipt.discountRupiah).formatIdr()}")
    appendLine("Pajak: ${Rupiah.from(receipt.taxRupiah).formatIdr()}")
    appendLine("Total: ${Rupiah.from(receipt.sale.totalRupiah).formatIdr()}")
    appendLine("Dibayar: ${Rupiah.from(paidRupiah).formatIdr()}")
    appendLine("Kembalian: ${Rupiah.from(changeRupiah).formatIdr()}")
    storeProfile?.receiptFooter?.takeIf(String::isNotBlank)?.let { appendLine(it) }
}
