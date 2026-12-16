package id.berkahtigaputeri.basicpos.ui.reconciliation

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import id.berkahtigaputeri.basicpos.core.money.Rupiah
import id.berkahtigaputeri.basicpos.core.money.formatIdr
import id.berkahtigaputeri.basicpos.domain.model.QrisManualStatementEntryRequest
import id.berkahtigaputeri.basicpos.domain.model.QrisMerchantInformation
import id.berkahtigaputeri.basicpos.domain.model.QrisProviderTransaction
import id.berkahtigaputeri.basicpos.domain.model.QrisProviderTransactionStatus
import id.berkahtigaputeri.basicpos.domain.model.SaleSummary
import id.berkahtigaputeri.basicpos.ui.components.BerkahPosSectionHeader
import id.berkahtigaputeri.basicpos.ui.components.BerkahPosStatusIndicator
import id.berkahtigaputeri.basicpos.ui.components.BerkahPosStatusTone
import id.berkahtigaputeri.basicpos.ui.theme.BerkahDimens
import id.berkahtigaputeri.basicpos.ui.components.BerkahPosTopAppBar
import id.berkahtigaputeri.basicpos.ui.components.ObservationErrorCard
import java.text.ParsePosition
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

/**
 * Offline reconciliation UI. Manual entry, candidate selection, and local validation never mark a
 * sale paid. Only confirmSelectedReconciliation can request the repository's atomic transition.
 */
@Composable
fun QrisReconciliationScreen(
    viewModel: QrisReconciliationViewModel
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    var inputError by rememberSaveable { mutableStateOf<String?>(null) }
    var showConfirmationDialog by rememberSaveable { mutableStateOf(false) }

    var provider by rememberSaveable { mutableStateOf("") }
    var transactionReference by rememberSaveable { mutableStateOf("") }
    var retrievalReference by rememberSaveable { mutableStateOf("") }
    var merchantId by rememberSaveable { mutableStateOf("") }
    var amountText by rememberSaveable { mutableStateOf("") }
    var transactionDateText by rememberSaveable { mutableStateOf("") }
    var cashierLabel by rememberSaveable { mutableStateOf("") }
    var timeToleranceMinutes by rememberSaveable { mutableStateOf("60") }
    var providerStatus by rememberSaveable {
        mutableStateOf(QrisProviderTransactionStatus.SUCCESS)
    }
    var statusMenuExpanded by rememberSaveable { mutableStateOf(false) }
    var manualAttestation by rememberSaveable { mutableStateOf(false) }
    var manualValidationError by rememberSaveable { mutableStateOf<String?>(null) }

    val candidateRows = state.matchingCandidates?.candidates.orEmpty()
    val selectedEntry = state.selectedStatementEntry
    val selectedCandidate = state.selectedCandidate
    val validation = state.validationResult

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        topBar = { BerkahPosTopAppBar(pageTitle = "Rekonsiliasi QRIS") }
    ) { innerPadding ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .padding(horizontal = BerkahDimens.screenHorizontal)
                .testTag("qris_reconciliation.screen"),
            contentPadding = androidx.compose.foundation.layout.PaddingValues(
                top = BerkahDimens.screenVertical,
                bottom = 28.dp
            ),
            verticalArrangement = Arrangement.spacedBy(BerkahDimens.sectionGap)
        ) {
            item {
                ObservationErrorCard(
                    message = state.observationError,
                    onRetry = viewModel::retryObservations
                )
            }
            item {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        "Cocokkan transaksi QRIS yang masih menunggu verifikasi dengan baris transaksi pada laporan penyedia.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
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
                                title = "Ringkasan rekonsiliasi",
                                supportingText = "Status PAID hanya berubah setelah konfirmasi rekonsiliasi berhasil."
                            )
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                ReconciliationMetric(
                                    modifier = Modifier.weight(1f),
                                    value = state.pendingQrisTransactions.size.toString(),
                                    label = "Menunggu"
                                )
                                ReconciliationMetric(
                                    modifier = Modifier.weight(1f),
                                    value = state.unmatchedStatementEntries.size.toString(),
                                    label = "Belum cocok"
                                )
                                ReconciliationMetric(
                                    modifier = Modifier.weight(1f),
                                    value = state.reconciliationHistory.size.toString(),
                                    label = "Tersimpan"
                                )
                            }
                        }
                    }
                }
            }

            if (state.isBusy) {
                item {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        CircularProgressIndicator()
                        Text(
                            "Memproses rekonsiliasi...",
                            style = MaterialTheme.typography.bodyMedium
                        )
                    }
                }
            }

            state.errorMessage?.let { message ->
                item {
                    MessageCard(message = message, isError = true) {
                        viewModel.dismissMessages()
                    }
                }
            }
            state.operationSuccessMessage?.let { message ->
                item {
                    MessageCard(message = message, isError = false) {
                        viewModel.dismissMessages()
                    }
                }
            }
            inputError?.let { message ->
                item {
                    MessageCard(message = message, isError = true) { inputError = null }
                }
            }
            state.warnings.forEach { warning ->
                item { MessageCard(message = warning, isError = false) }
            }

            item {
                SectionTitle(
                    title = "Transaksi QRIS menunggu verifikasi",
                    description = "Transaksi pending belum dihitung sebagai penjualan lunas."
                )
            }
            if (state.pendingQrisTransactions.isEmpty()) {
                item { EmptyState("Tidak ada transaksi QRIS yang menunggu verifikasi.") }
            } else {
                items(
                    items = state.pendingQrisTransactions,
                    key = { sale -> "pending-${sale.id}" }
                ) { sale ->
                    PendingSaleCard(sale)
                }
            }

            item {
                SectionTitle(
                    title = "Catatan statement manual",
                    description = "Gunakan hanya setelah memeriksa transaksi pada laporan/kanal resmi penyedia. Catatan manual bukan verifikasi bank otomatis."
                )
                OutlinedTextField(
                    value = provider,
                    onValueChange = { provider = it.take(100) },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true,
                    label = { Text("Nama penyedia QRIS") }
                )
                OutlinedTextField(
                    value = transactionReference,
                    onValueChange = { transactionReference = it.take(100) },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true,
                    label = { Text("Referensi transaksi") }
                )
                OutlinedTextField(
                    value = retrievalReference,
                    onValueChange = { retrievalReference = it.take(100) },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true,
                    label = { Text("RRN (opsional)") }
                )
                OutlinedTextField(
                    value = merchantId,
                    onValueChange = { merchantId = it.take(64) },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true,
                    label = { Text("Merchant ID (opsional)") }
                )
                OutlinedTextField(
                    value = amountText,
                    onValueChange = { amountText = it.filter(Char::isDigit).take(18) },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    label = { Text("Nominal (Rupiah)") }
                )
                OutlinedTextField(
                    value = transactionDateText,
                    onValueChange = { transactionDateText = it.take(16) },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true,
                    label = { Text("Tanggal dan waktu (YYYY-MM-DD HH:MM)") }
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        "Status penyedia: ${providerStatus.name}",
                        modifier = Modifier.weight(1f),
                        style = MaterialTheme.typography.bodyMedium
                    )
                    TextButton(onClick = { statusMenuExpanded = true }) {
                        Text("Ubah")
                    }
                    DropdownMenu(
                        expanded = statusMenuExpanded,
                        onDismissRequest = { statusMenuExpanded = false }
                    ) {
                        QrisProviderTransactionStatus.entries.forEach { status ->
                            DropdownMenuItem(
                                text = { Text(status.name) },
                                onClick = {
                                    providerStatus = status
                                    statusMenuExpanded = false
                                }
                            )
                        }
                    }
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(
                        checked = manualAttestation,
                        onCheckedChange = { manualAttestation = it },
                        modifier = Modifier.testTag("qris_reconciliation.manual.attestation")
                    )
                    Text(
                        "Saya telah mencocokkan catatan ini dengan laporan transaksi resmi penyedia.",
                        style = MaterialTheme.typography.bodySmall
                    )
                }
                manualValidationError?.let { error ->
                    Text(error, color = MaterialTheme.colorScheme.error)
                }
                Button(
                    onClick = {
                        val normalizedProvider = provider.trim().uppercase(Locale.ROOT)
                        val normalizedReference = transactionReference.trim()
                            .ifEmpty { retrievalReference.trim() }
                        val parsedAmount = amountText.toLongOrNull()
                        val parsedDate = parseQrisDateTime(transactionDateText)
                        manualValidationError = when {
                            normalizedProvider.isEmpty() ->
                                "Nama penyedia QRIS wajib diisi."
                            normalizedReference.isEmpty() ->
                                "Referensi transaksi atau RRN wajib diisi."
                            parsedAmount == null || parsedAmount <= 0L ->
                                "Nominal harus lebih besar dari nol."
                            parsedDate == null ->
                                "Tanggal/waktu tidak valid. Gunakan YYYY-MM-DD HH:MM."
                            !manualAttestation ->
                                "Konfirmasi pemeriksaan laporan resmi terlebih dahulu."
                            else -> null
                        }
                        if (manualValidationError == null) {
                            viewModel.createManualStatementEntry(
                                QrisManualStatementEntryRequest(
                                    provider = normalizedProvider,
                                    transaction = QrisProviderTransaction(
                                        providerTransactionReference = normalizedReference,
                                        status = providerStatus,
                                        amountRupiah = parsedAmount!!,
                                        currency = "IDR",
                                        transactionAtEpochMillis = parsedDate!!,
                                        merchantInformation = merchantId.trim()
                                            .takeIf(String::isNotEmpty)
                                            ?.let { QrisMerchantInformation(merchantId = it) }
                                    ),
                                    rrn = retrievalReference.trim()
                                        .takeIf(String::isNotEmpty),
                                    attestedAgainstActualStatement = manualAttestation,
                                    enteredAtEpochMillis = System.currentTimeMillis()
                                )
                            )
                        }
                    },
                    enabled = !state.isBusy,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("qris_reconciliation.manual.save")
                ) {
                    Text("Simpan catatan manual")
                }
            }

            item {
                SectionTitle(
                    title = "Catatan statement tersimpan",
                    description = "Setiap catatan disimpan terpisah; catatan baru tidak menimpa riwayat lama."
                )
            }
            if (state.statementBatches.isEmpty()) {
                item { EmptyState("Belum ada catatan statement QRIS.") }
            } else {
                items(
                    items = state.statementBatches,
                    key = { batch -> "batch-${batch.id}" }
                ) { batch ->
                    Card(
                        modifier = Modifier.fillMaxWidth(),
                        shape = MaterialTheme.shapes.large,
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
                    ) {
                        Column(
                            modifier = Modifier.padding(BerkahDimens.cardPadding),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            BerkahPosSectionHeader(
                                title = "Laporan QRIS",
                                supportingText = "Sumber: ${batch.sourceType.name}"
                            )
                            batch.fileName?.let { Text("File lama: $it", style = MaterialTheme.typography.bodySmall) }
                            Text("Dicatat: ${formatQrisDate(batch.importedAtEpochMillis)}")
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                BerkahPosStatusIndicator(
                                    label = "Valid ${batch.validEntries}",
                                    tone = BerkahPosStatusTone.Success
                                )
                                BerkahPosStatusIndicator(
                                    label = "Tidak valid ${batch.invalidEntries}",
                                    tone = if (batch.invalidEntries > 0) BerkahPosStatusTone.Warning
                                    else BerkahPosStatusTone.Information
                                )
                            }
                            Text(
                                "Total entri: ${batch.totalEntries}",
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            }

            item {
                SectionTitle(
                    title = "Entri statement yang belum cocok",
                    description = "Pilih satu entri untuk mencari transaksi POS. Saran kandidat tidak mengubah status pembayaran."
                )
            }
            if (state.unmatchedStatementEntries.isEmpty()) {
                item { EmptyState("Tidak ada entri laporan yang belum direkonsiliasi.") }
            } else {
                items(
                    items = state.unmatchedStatementEntries,
                    key = { entry -> "entry-${entry.id}" }
                ) { entry ->
                    StatementEntryCard(
                        entry = entry,
                        selected = selectedEntry?.id == entry.id,
                        onSelect = {
                            viewModel.selectStatementEntry(entry)
                        }
                    )
                }
            }

            if (selectedEntry != null) {
                item {
                    SectionTitle(
                        title = "Cari kandidat transaksi POS",
                        description = "Pencarian memakai referensi persis, atau nominal dan rentang waktu sebagai saran."
                    )
                    Text(
                        "Referensi terpilih: ${selectedEntry.providerTransactionReference}",
                        style = MaterialTheme.typography.bodyMedium
                    )
                    OutlinedTextField(
                        value = timeToleranceMinutes,
                        onValueChange = { timeToleranceMinutes = it.filter(Char::isDigit).take(6) },
                        modifier = Modifier.fillMaxWidth(),
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        label = { Text("Toleransi waktu (menit)") }
                    )
                    Button(
                        onClick = {
                            val minutes = timeToleranceMinutes.toLongOrNull()
                            if (minutes == null || minutes < 0L) {
                                inputError = "Masukkan toleransi waktu dalam menit."
                            } else {
                                try {
                                    val toleranceMillis = Math.multiplyExact(minutes, 60_000L)
                                    inputError = null
                                    viewModel.findMatchingCandidates(toleranceMillis)
                                } catch (_: ArithmeticException) {
                                    inputError = "Toleransi waktu terlalu besar."
                                }
                            }
                        },
                        enabled = !state.isBusy,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text("Cari kandidat")
                    }
                    OutlinedButton(
                        onClick = viewModel::clearSelection,
                        enabled = !state.isBusy,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text("Hapus pilihan")
                    }
                    state.matchingCandidates?.let { result ->
                        Text("Jenis pencocokan: ${result.matchType.name}")
                        if (result.candidates.isEmpty()) {
                            EmptyState("Tidak ditemukan kandidat transaksi yang sesuai.")
                        }
                    }
                }

                items(
                    items = candidateRows,
                    key = { candidate -> "candidate-${selectedEntry.id}-${candidate.id}" }
                ) { candidate ->
                    CandidateCard(
                        candidate = candidate,
                        statementAmountRupiah = selectedEntry.amountRupiah,
                        selected = selectedCandidate?.id == candidate.id,
                        onSelect = { viewModel.selectCandidate(candidate) }
                    )
                }
            }

            if (selectedCandidate != null && selectedEntry != null) {
                item {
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
                                title = "Pemeriksaan kandidat",
                                supportingText = "Tinjau kembali data POS dan statement sebelum meminta konfirmasi."
                            )
                            Text("POS: ${selectedCandidate.transactionNumber}")
                            Text("Mutasi: ${selectedEntry.providerTransactionReference}")
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text("Nominal POS", style = MaterialTheme.typography.labelSmall)
                                    Text(formatQrisAmount(selectedCandidate.totalRupiah), style = MaterialTheme.typography.titleMedium)
                                }
                                Column(modifier = Modifier.weight(1f)) {
                                    Text("Nominal penyedia", style = MaterialTheme.typography.labelSmall)
                                    Text(formatQrisAmount(selectedEntry.amountRupiah), style = MaterialTheme.typography.titleMedium)
                                }
                            }
                            validation?.let { result ->
                                BerkahPosStatusIndicator(
                                    label = if (result.isValid) "Validasi lokal memenuhi aturan"
                                    else "Validasi lokal belum memenuhi aturan",
                                    tone = if (result.isValid) BerkahPosStatusTone.Success
                                    else BerkahPosStatusTone.Error
                                )
                                result.violations.forEach { violation ->
                                    Text(
                                        violation.name,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.error
                                    )
                                }
                            } ?: Text("Pilih kandidat untuk menjalankan validasi.")
                            state.validationWarnings.forEach { warning ->
                                Text(
                                    warning.displayMessage,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            OutlinedTextField(
                                value = cashierLabel,
                                onValueChange = { cashierLabel = it.take(100) },
                                modifier = Modifier.fillMaxWidth(),
                                singleLine = true,
                                label = { Text("Nama/label kasir (opsional)") }
                            )
                            Button(
                                onClick = { showConfirmationDialog = true },
                                enabled = !state.isBusy && validation?.isValid == true &&
                                    state.candidateSearchToleranceMillis != null,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("qris_reconciliation.confirm")
                            ) {
                                Text("Tinjau konfirmasi rekonsiliasi")
                            }
                        }
                    }
                }
            }

            item {
                SectionTitle(
                    title = "Riwayat rekonsiliasi",
                    description = "Hanya catatan yang berhasil disimpan repository yang tampil di sini."
                )
                TextButton(
                    onClick = viewModel::refreshHistory,
                    enabled = !state.isBusy
                ) {
                    Text("Perbarui riwayat")
                }
            }
            if (state.reconciliationHistory.isEmpty()) {
                item { EmptyState("Belum ada rekonsiliasi QRIS yang berhasil.") }
            } else {
                items(
                    items = state.reconciliationHistory,
                    key = { record -> "history-${record.id}" }
                ) { record ->
                    Card(modifier = Modifier.fillMaxWidth()) {
                        Column(
                            modifier = Modifier.padding(14.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Text("Transaksi POS ID: ${record.posTransactionId}")
                            Text("Statement entry ID: ${record.statementEntryId}")
                            Text("Metode verifikasi: ${record.verificationMethod}")
                            Text("Dikonfirmasi: ${formatQrisDate(record.reconciledAtEpochMillis)}")
                            record.reconciledByLabel?.let { Text("Kasir: $it") }
                        }
                    }
                }
            }
            item { Spacer(modifier = Modifier.height(12.dp)) }
        }
    }

    if (showConfirmationDialog && selectedCandidate != null && selectedEntry != null) {
        AlertDialog(
            onDismissRequest = { showConfirmationDialog = false },
            shape = MaterialTheme.shapes.extraLarge,
            containerColor = MaterialTheme.colorScheme.surface,
            title = { Text("Konfirmasi rekonsiliasi QRIS", style = MaterialTheme.typography.titleLarge) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
                    Text("Transaksi POS: ${selectedCandidate.transactionNumber}")
                    Text("Referensi penyedia: ${selectedEntry.providerTransactionReference}")
                    Text("Nominal POS: ${formatQrisAmount(selectedCandidate.totalRupiah)}")
                    Text("Nominal laporan: ${formatQrisAmount(selectedEntry.amountRupiah)}")
                    Surface(
                        modifier = Modifier.fillMaxWidth(),
                        shape = MaterialTheme.shapes.large,
                        color = MaterialTheme.colorScheme.primaryContainer
                    ) {
                        Text(
                            "Konfirmasi ini meminta repository memeriksa ulang data dan menyimpan perubahan PAID bersama catatan rekonsiliasi dalam satu transaksi database.",
                            modifier = Modifier.padding(12.dp),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onPrimaryContainer
                        )
                    }
                    Surface(
                        modifier = Modifier.fillMaxWidth(),
                        shape = MaterialTheme.shapes.large,
                        color = MaterialTheme.colorScheme.errorContainer
                    ) {
                        Text(
                            "Lanjutkan hanya setelah laporan penyedia yang dipilih benar-benar menunjukkan transaksi SUCCESS dengan nominal yang sama. Periksa juga identitas merchant pada laporan asli, terutama bila ada peringatan bahwa MID/nama merchant tidak dapat dibandingkan.",
                            modifier = Modifier.padding(12.dp),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onErrorContainer
                        )
                    }
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        viewModel.confirmSelectedReconciliation(
                            reconciledByLabel = cashierLabel.trim()
                                .takeIf(String::isNotEmpty)
                        )
                        showConfirmationDialog = false
                    },
                    enabled = !state.isBusy && validation?.isValid == true
                ) {
                    Text("Konfirmasi dan simpan")
                }
            },
            dismissButton = {
                TextButton(onClick = { showConfirmationDialog = false }) {
                    Text("Batal")
                }
            }
        )
    }
}

@Composable
private fun PendingSaleCard(sale: SaleSummary) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.large,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
    ) {
        Column(
            modifier = Modifier.padding(BerkahDimens.cardPadding),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(sale.transactionNumber, style = MaterialTheme.typography.titleSmall)
                BerkahPosStatusIndicator(
                    label = "Menunggu verifikasi",
                    tone = BerkahPosStatusTone.Warning
                )
            }
            Text("Tanggal POS: ${formatQrisDate(sale.createdAtEpochMillis)}")
            Text("Metode: ${sale.paymentMethod.label}", style = MaterialTheme.typography.bodySmall)
            Text(
                formatQrisAmount(sale.totalRupiah),
                style = MaterialTheme.typography.headlineSmall,
                color = MaterialTheme.colorScheme.primary
            )
        }
    }
}

@Composable
private fun StatementEntryCard(
    entry: id.berkahtigaputeri.basicpos.domain.model.QrisStatementEntry,
    selected: Boolean,
    onSelect: () -> Unit
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.large,
        colors = CardDefaults.cardColors(
            containerColor = if (selected) MaterialTheme.colorScheme.primaryContainer
            else MaterialTheme.colorScheme.surface
        ),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
    ) {
        Column(
            modifier = Modifier.padding(BerkahDimens.cardPadding),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            BerkahPosSectionHeader(
                title = "Entri QRIS",
                supportingText = "Referensi: ${entry.providerTransactionReference}"
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                BerkahPosStatusIndicator(
                    label = entry.providerTransactionStatus.name,
                    tone = entry.providerTransactionStatus.toStatusTone()
                )
                BerkahPosStatusIndicator(
                    label = entry.reconciliationState.name,
                    tone = if (entry.reconciliationState.name == "UNMATCHED") BerkahPosStatusTone.Warning
                    else BerkahPosStatusTone.Information
                )
            }
            entry.rrn?.let { Text("RRN: $it", style = MaterialTheme.typography.bodySmall) }
            entry.merchantId?.let { Text("Merchant ID: $it", style = MaterialTheme.typography.bodySmall) }
            Text(formatQrisAmount(entry.amountRupiah), style = MaterialTheme.typography.headlineSmall,
                color = MaterialTheme.colorScheme.primary)
            Text(
                "Tanggal penyedia: ${formatQrisDate(entry.providerTransactionDateEpochMillis)}",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Button(
                onClick = onSelect,
                enabled = !selected,
                modifier = Modifier.fillMaxWidth().heightIn(min = BerkahDimens.minimumTouchTarget),
                shape = MaterialTheme.shapes.medium
            ) {
                Text(if (selected) "Entri dipilih" else "Pilih entri")
            }
        }
    }
}

@Composable
private fun CandidateCard(
    candidate: SaleSummary,
    statementAmountRupiah: Long,
    selected: Boolean,
    onSelect: () -> Unit
) {
    val amountMatches = candidate.totalRupiah == statementAmountRupiah
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.large,
        colors = CardDefaults.cardColors(
            containerColor = if (selected) MaterialTheme.colorScheme.primaryContainer
            else MaterialTheme.colorScheme.surface
        ),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
    ) {
        Column(
            modifier = Modifier.padding(BerkahDimens.cardPadding),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Text(candidate.transactionNumber, style = MaterialTheme.typography.titleSmall)
            Text("ID POS: ${candidate.id}", style = MaterialTheme.typography.bodySmall)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("Nominal POS", style = MaterialTheme.typography.labelSmall)
                    Text(formatQrisAmount(candidate.totalRupiah), style = MaterialTheme.typography.titleMedium)
                }
                Column(modifier = Modifier.weight(1f)) {
                    Text("Nominal laporan", style = MaterialTheme.typography.labelSmall)
                    Text(formatQrisAmount(statementAmountRupiah), style = MaterialTheme.typography.titleMedium)
                }
            }
            BerkahPosStatusIndicator(
                label = if (amountMatches) "Nominal cocok" else "Nominal berbeda",
                tone = if (amountMatches) BerkahPosStatusTone.Success else BerkahPosStatusTone.Error
            )
            Text("Tanggal POS: ${formatQrisDate(candidate.createdAtEpochMillis)}",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
            Button(
                onClick = onSelect,
                enabled = !selected,
                modifier = Modifier.fillMaxWidth().heightIn(min = BerkahDimens.minimumTouchTarget),
                shape = MaterialTheme.shapes.medium
            ) {
                Text(if (selected) "Kandidat dipilih" else "Pilih kandidat ini")
            }
        }
    }
}

@Composable
private fun SectionTitle(
    title: String,
    description: String
) {
    BerkahPosSectionHeader(title = title, supportingText = description)
}

@Composable
private fun EmptyState(message: String) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.large,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)
    ) {
        Text(
            message,
            modifier = Modifier.padding(BerkahDimens.cardPadding),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

@Composable
private fun MessageCard(
    message: String,
    isError: Boolean,
    onDismiss: (() -> Unit)? = null
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.large,
        colors = CardDefaults.cardColors(
            containerColor = if (isError) MaterialTheme.colorScheme.errorContainer
            else MaterialTheme.colorScheme.secondaryContainer
        )
    ) {
        Row(
            modifier = Modifier.padding(BerkahDimens.cardPadding),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                message,
                modifier = Modifier.weight(1f),
                color = if (isError) MaterialTheme.colorScheme.onErrorContainer
                else MaterialTheme.colorScheme.onSecondaryContainer
            )
            onDismiss?.let { dismiss ->
                TextButton(onClick = dismiss) { Text("Tutup") }
            }
        }
    }
}

private fun parseQrisDateTime(value: String): Long? {
    val normalized = value.trim()
    val formatter = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.ROOT).apply {
        isLenient = false
        timeZone = TimeZone.getTimeZone("Asia/Jakarta")
    }
    val position = ParsePosition(0)
    val parsed = formatter.parse(normalized, position) ?: return null
    return parsed.time.takeIf { position.index == normalized.length && it > 0L }
}

private fun formatQrisDate(epochMillis: Long): String =
    SimpleDateFormat("dd MMM yyyy HH:mm", Locale("id", "ID"))
        .format(Date(epochMillis))

private fun formatQrisAmount(amount: Long): String =
    Rupiah.from(amount).formatIdr()

@Composable
private fun ReconciliationMetric(
    modifier: Modifier = Modifier,
    value: String,
    label: String
) {
    Surface(
        modifier = modifier,
        shape = MaterialTheme.shapes.medium,
        color = MaterialTheme.colorScheme.surfaceVariant
    ) {
        Column(
            modifier = Modifier.padding(10.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp)
        ) {
            Text(value, style = MaterialTheme.typography.titleLarge)
            Text(
                label,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

private fun QrisProviderTransactionStatus.toStatusTone(): BerkahPosStatusTone = when (this) {
    QrisProviderTransactionStatus.SUCCESS -> BerkahPosStatusTone.Success
    QrisProviderTransactionStatus.FAILED,
    QrisProviderTransactionStatus.REVERSED -> BerkahPosStatusTone.Error
    QrisProviderTransactionStatus.UNKNOWN -> BerkahPosStatusTone.Warning
}
