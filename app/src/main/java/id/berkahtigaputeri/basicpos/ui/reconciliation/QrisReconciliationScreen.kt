package id.berkahtigaputeri.basicpos.ui.reconciliation

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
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
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import id.berkahtigaputeri.basicpos.core.money.Rupiah
import id.berkahtigaputeri.basicpos.core.money.formatIdr
import id.berkahtigaputeri.basicpos.data.reconciliation.BriQrisStatementCsvAdapter
import id.berkahtigaputeri.basicpos.data.reconciliation.QrisStatementCsvInvalidRecord
import id.berkahtigaputeri.basicpos.data.reconciliation.QrisStatementCsvParser
import id.berkahtigaputeri.basicpos.data.reconciliation.QrisStatementCsvReportType
import id.berkahtigaputeri.basicpos.domain.model.ProviderTransactionStatus
import id.berkahtigaputeri.basicpos.domain.model.QrisReconciliationCandidate
import id.berkahtigaputeri.basicpos.domain.model.QrisStatementEntry
import id.berkahtigaputeri.basicpos.domain.model.QrisStatementEntryValidationStatus
import id.berkahtigaputeri.basicpos.domain.model.ReconciliationStatus
import id.berkahtigaputeri.basicpos.domain.model.StatementSourceType
import id.berkahtigaputeri.basicpos.domain.model.VerificationMethod
import id.berkahtigaputeri.basicpos.ui.components.BerkahPosTopAppBar
import java.nio.charset.StandardCharsets
import java.text.ParsePosition
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private val qrisCsvMimeTypes = arrayOf(
    "text/csv",
    "application/csv",
    "text/comma-separated-values",
    "application/vnd.ms-excel",
    "application/octet-stream"
)

@Composable
fun QrisReconciliationScreen(
    viewModel: QrisReconciliationViewModel
) {
    val state by viewModel.uiState.collectAsState()
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var isParsingFile by remember { mutableStateOf(false) }
    var fileError by remember { mutableStateOf<String?>(null) }
    var parserSummary by remember { mutableStateOf<String?>(null) }
    var parserInvalidRows by remember { mutableStateOf<List<QrisStatementCsvInvalidRecord>>(emptyList()) }
    var parsedReportType by remember { mutableStateOf<QrisStatementCsvReportType?>(null) }

    var provider by remember { mutableStateOf("BRI") }
    var transactionReference by remember { mutableStateOf("") }
    var retrievalReferenceNumber by remember { mutableStateOf("") }
    var amountText by remember { mutableStateOf("") }
    var transactionDateText by remember { mutableStateOf("") }
    var merchantId by remember { mutableStateOf("") }
    var providerStatus by remember { mutableStateOf(ProviderTransactionStatus.SUCCESS) }
    var isStatusMenuExpanded by remember { mutableStateOf(false) }
    var cashierAttested by remember { mutableStateOf(false) }
    var manualValidationError by remember { mutableStateOf<String?>(null) }

    var showConfirmationDialog by remember { mutableStateOf(false) }

    LaunchedEffect(state.operationSuccess) {
        if (state.operationSuccess == "Catatan mutasi manual berhasil disimpan.") {
            transactionReference = ""
            retrievalReferenceNumber = ""
            amountText = ""
            transactionDateText = ""
            merchantId = ""
            cashierAttested = false
            manualValidationError = null
        }
    }

    val filePicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri == null) {
            fileError = null
            return@rememberLauncherForActivityResult
        }

        scope.launch {
            isParsingFile = true
            fileError = null
            parserSummary = null
            parserInvalidRows = emptyList()
            try {
                val parsedFile = withContext(Dispatchers.IO) {
                    val fileName = context.displayName(uri)
                        ?: throw IllegalArgumentException("Nama file tidak dapat dibaca.")
                    val mimeType = context.contentResolver.getType(uri)?.lowercase(Locale.ROOT)
                    val supportedMimeTypes = setOf(
                        "text/csv",
                        "application/csv",
                        "text/comma-separated-values",
                        "application/vnd.ms-excel",
                        "application/octet-stream",
                        "text/plain"
                    )
                    require(fileName.endsWith(".csv", ignoreCase = true)) {
                        "Pilih file laporan dengan ekstensi .csv."
                    }
                    require(mimeType == null || mimeType in supportedMimeTypes) {
                        "Jenis dokumen tidak didukung. Pilih file CSV laporan QRIS."
                    }

                    val bytes = context.contentResolver.openInputStream(uri)?.use { it.readBytes() }
                        ?: throw IllegalArgumentException("File laporan tidak dapat dibuka.")
                    val parsed = QrisStatementCsvParser.parse(bytes, BriQrisStatementCsvAdapter)
                    Triple(fileName, bytes, parsed)
                }

                val (fileName, bytes, parsed) = parsedFile
                parserInvalidRows = parsed.invalidRecords
                parsedReportType = parsed.reportType
                parserSummary = buildString {
                    append("Format BRI Merchant ")
                    append(
                        when (parsed.reportType) {
                            QrisStatementCsvReportType.TRANSACTION -> "Transaction"
                            QrisStatementCsvReportType.SETTLEMENT -> "Settlement"
                            null -> "CSV"
                        }
                    )
                    append(": ")
                    append(parsed.validRecords.size)
                    append(" baris valid, ")
                    append(parsed.invalidRecords.size)
                    append(" baris ditolak parser.")
                }

                val statementEntries = parsed.validRecords.map { record ->
                    QrisStatementEntry(
                        id = 0L,
                        batchId = 0L,
                        providerTransactionId = record.providerTransactionId,
                        retrievalReferenceNumber = record.retrievalReferenceNumber,
                        merchantId = record.merchantId,
                        amountRupiah = record.amountRupiah,
                        transactionAtEpochMillis = record.transactionAtEpochMillis,
                        providerStatus = record.providerStatus,
                        matchingStatus = ReconciliationStatus.UNMATCHED,
                        provider = parsed.provider,
                        validationStatus = QrisStatementEntryValidationStatus.VALID
                    )
                }
                viewModel.importStatementFile(
                    fileName = fileName,
                    provider = parsed.provider,
                    fileContent = String(bytes, StandardCharsets.UTF_8),
                    parsedEntries = statementEntries,
                    parserRejectedEntryCount = parsed.invalidRecords.size
                )
                if (statementEntries.isEmpty()) {
                    parserSummary = "Tidak ada baris valid. Batch tetap dapat disimpan sebagai catatan laporan tidak valid."
                }
            } catch (error: Exception) {
                fileError = error.message ?: "Laporan QRIS tidak dapat dibaca."
            } finally {
                isParsingFile = false
            }
        }
    }

    val unmatchedEntries = state.statementEntries.filter {
        it.matchingStatus == ReconciliationStatus.UNMATCHED
    }
    val matchedEntries = state.statementEntries.filter {
        it.matchingStatus == ReconciliationStatus.MATCHED
    }

    Scaffold(
        topBar = { BerkahPosTopAppBar(pageTitle = "Rekonsiliasi QRIS") }
    ) { innerPadding ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            item {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        "Pemeriksaan pembayaran QRIS berdasarkan laporan penyedia.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Card(modifier = Modifier.fillMaxWidth()) {
                        Column(
                            modifier = Modifier.padding(14.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Text("Status rekonsiliasi", style = MaterialTheme.typography.titleSmall)
                            Text(
                                "${state.pendingQrisTransactions.size} menunggu verifikasi • " +
                                    "${unmatchedEntries.size} mutasi belum cocok • " +
                                    "${matchedEntries.size} selesai",
                                style = MaterialTheme.typography.bodyMedium
                            )
                        }
                    }
                }
            }

            if (state.isBusy || isParsingFile) {
                item {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        CircularProgressIndicator()
                        Text(
                            if (isParsingFile) "Membaca dan memvalidasi file CSV..." else
                                "Memproses rekonsiliasi...",
                            style = MaterialTheme.typography.bodyMedium
                        )
                    }
                }
            }

            state.errorMessage?.let { message ->
                item {
                    MessageCard(message = message, isError = true) {
                        viewModel.clearMessages()
                    }
                }
            }
            state.operationSuccess?.let { message ->
                item {
                    MessageCard(message = message, isError = false) {
                        viewModel.clearMessages()
                    }
                }
            }
            fileError?.let { message ->
                item { MessageCard(message = message, isError = true) { fileError = null } }
            }
            parserSummary?.let { message ->
                item {
                    MessageCard(message = message, isError = false)
                    if (parsedReportType == QrisStatementCsvReportType.SETTLEMENT) {
                        Text(
                            "Laporan Settlement tetap berisi baris transaksi; nominal pencairan batch tidak digunakan sebagai transaksi POS.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
            if (parserInvalidRows.isNotEmpty()) {
                item {
                    Card(modifier = Modifier.fillMaxWidth()) {
                        Column(
                            modifier = Modifier.padding(14.dp),
                            verticalArrangement = Arrangement.spacedBy(5.dp)
                        ) {
                            Text(
                                "Baris CSV yang ditolak (${parserInvalidRows.size})",
                                style = MaterialTheme.typography.titleSmall
                            )
                            parserInvalidRows.take(20).forEach { row ->
                                Text(
                                    "Baris ${row.rowNumber}: ${row.reason}",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.error
                                )
                            }
                            if (parserInvalidRows.size > 20) {
                                Text(
                                    "Dan ${parserInvalidRows.size - 20} baris lainnya.",
                                    style = MaterialTheme.typography.bodySmall
                                )
                            }
                        }
                    }
                }
            }

            item {
                SectionTitle(
                    title = "Transaksi QRIS menunggu verifikasi",
                    description = "Daftar transaksi lokal yang belum dinyatakan lunas."
                )
            }
            if (state.pendingQrisTransactions.isEmpty()) {
                item { EmptyState("Tidak ada transaksi QRIS yang menunggu verifikasi.") }
            } else {
                items(state.pendingQrisTransactions, key = { it.id }) { sale ->
                    Card(modifier = Modifier.fillMaxWidth()) {
                        Column(
                            modifier = Modifier.padding(14.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Text(sale.transactionNumber, style = MaterialTheme.typography.titleSmall)
                            Text("Tanggal POS: ${formatQrisDate(sale.createdAtEpochMillis)}")
                            Text("Nominal: ${formatQrisAmount(sale.totalRupiah)}")
                            Text("Metode: ${sale.paymentMethod.label}")
                            Text("Referensi POS: ${sale.paymentReference ?: "—"}")
                            Text(
                                "Status: ${sale.paymentStatus.name}",
                                color = MaterialTheme.colorScheme.secondary,
                                style = MaterialTheme.typography.labelMedium
                            )
                        }
                    }
                }
            }

            item {
                SectionTitle(
                    title = "Import laporan QRIS",
                    description = "Pilih laporan CSV BRI Merchant dari penyimpanan dokumen perangkat."
                )
                OutlinedButton(
                    onClick = {
                        filePicker.launch(qrisCsvMimeTypes)
                    },
                    enabled = !state.isBusy && !isParsingFile,
                    modifier = Modifier.fillMaxWidth().testTag("qris_reconciliation.import")
                ) {
                    Text("Import Laporan QRIS")
                }
                Text(
                    "Format yang tersedia saat ini: BRI Merchant CSV. File dibaca secara lokal dan tidak diunggah.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            state.draftStatementBatch?.let { batch ->
                item {
                    Card(modifier = Modifier.fillMaxWidth()) {
                        Column(
                            modifier = Modifier.padding(14.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Text("Validasi batch terpilih", style = MaterialTheme.typography.titleSmall)
                            Text("Provider: ${batch.provider}")
                            Text("File: ${batch.fileName}")
                            Text("Baris tersiapkan: ${batch.totalEntries}")
                            state.validationResults?.let { result ->
                                Text(
                                    "Valid: ${result.validEntries.size} • Tidak valid saat validasi: " +
                                        "${result.invalidEntries.size} • Duplikat: " +
                                        result.duplicateEntries.size
                                )
                                Text(
                                    "Ditolak parser CSV: " +
                                        (batch.totalEntries - state.draftStatementEntries.size).coerceAtLeast(0) +
                                        " • Total tidak valid pada batch: ${batch.invalidEntries}"
                                )
                                result.warnings.forEach { warning ->
                                    Text(
                                        warning,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                OutlinedButton(
                                    onClick = viewModel::validateStatement,
                                    enabled = !state.isBusy,
                                    modifier = Modifier.weight(1f)
                                ) {
                                    Text("Validasi")
                                }
                                Button(
                                    onClick = viewModel::saveStatementBatch,
                                    enabled = !state.isBusy &&
                                        state.importProgress.stage == QrisStatementImportStage.VALIDATED &&
                                        (state.draftStatementBatch?.totalEntries?.let { it > 0 } == true),
                                    modifier = Modifier.weight(1f)
                                ) {
                                    Text("Simpan batch")
                                }
                            }
                            Text(
                                "Tahap: ${state.importProgress.stage.name} • " +
                                    "${state.importProgress.processedEntries}/${state.importProgress.totalEntries}",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            }

            item {
                SectionTitle(
                    title = "Input transaksi manual",
                    description = "Catatan manual hanya menjadi data mutasi; pembayaran POS tidak berubah menjadi PAID saat disimpan."
                )
                OutlinedTextField(
                    value = provider,
                    onValueChange = { provider = it.take(100) },
                    modifier = Modifier.fillMaxWidth().testTag("qris_reconciliation.manual.provider"),
                    singleLine = true,
                    label = { Text("Provider") }
                )
                OutlinedTextField(
                    value = transactionReference,
                    onValueChange = { transactionReference = it.take(100) },
                    modifier = Modifier.fillMaxWidth().testTag("qris_reconciliation.manual.reference"),
                    singleLine = true,
                    label = { Text("Referensi transaksi provider (opsional jika RRN diisi)") }
                )
                OutlinedTextField(
                    value = retrievalReferenceNumber,
                    onValueChange = { retrievalReferenceNumber = it.take(100) },
                    modifier = Modifier.fillMaxWidth().testTag("qris_reconciliation.manual.rrn"),
                    singleLine = true,
                    label = { Text("RRN (opsional jika referensi diisi)") }
                )
                OutlinedTextField(
                    value = amountText,
                    onValueChange = { amountText = it.filter(Char::isDigit).take(18) },
                    modifier = Modifier.fillMaxWidth().testTag("qris_reconciliation.manual.amount"),
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    label = { Text("Nominal transaksi (Rupiah)") }
                )
                OutlinedTextField(
                    value = transactionDateText,
                    onValueChange = { transactionDateText = it.take(10) },
                    modifier = Modifier.fillMaxWidth().testTag("qris_reconciliation.manual.date"),
                    singleLine = true,
                    label = { Text("Tanggal transaksi provider (YYYY-MM-DD)") },
                    supportingText = { Text("Gunakan tanggal pada laporan resmi penyedia.") }
                )
                OutlinedTextField(
                    value = merchantId,
                    onValueChange = { merchantId = it.take(100) },
                    modifier = Modifier.fillMaxWidth().testTag("qris_reconciliation.manual.merchant"),
                    singleLine = true,
                    label = { Text("Merchant ID (opsional)") }
                )
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        "Status penyedia: ${providerStatus.name}",
                        modifier = Modifier.weight(1f),
                        style = MaterialTheme.typography.bodyMedium
                    )
                    TextButton(onClick = { isStatusMenuExpanded = true }) {
                        Text("Ubah status")
                    }
                    DropdownMenu(
                        expanded = isStatusMenuExpanded,
                        onDismissRequest = { isStatusMenuExpanded = false }
                    ) {
                        ProviderTransactionStatus.entries.forEach { status ->
                            DropdownMenuItem(
                                text = { Text(status.name) },
                                onClick = {
                                    providerStatus = status
                                    isStatusMenuExpanded = false
                                }
                            )
                        }
                    }
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Checkbox(
                        checked = cashierAttested,
                        onCheckedChange = { cashierAttested = it },
                        modifier = Modifier.testTag("qris_reconciliation.manual.attestation")
                    )
                    Text(
                        "Saya telah memeriksa informasi transaksi ini berdasarkan laporan resmi penyedia QRIS.",
                        style = MaterialTheme.typography.bodySmall
                    )
                }
                manualValidationError?.let {
                    Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                }
                Button(
                    onClick = {
                        val normalizedProvider = provider.trim().uppercase(Locale.ROOT)
                        val normalizedReference = transactionReference.trim()
                            .ifEmpty { retrievalReferenceNumber.trim() }
                        val parsedAmount = amountText.toLongOrNull()
                        val parsedDate = parseQrisDate(transactionDateText)
                        manualValidationError = when {
                            normalizedProvider.isEmpty() -> "Provider wajib diisi."
                            normalizedProvider.length > 100 -> "Nama provider terlalu panjang."
                            normalizedReference.isEmpty() -> "Referensi transaksi atau RRN wajib diisi."
                            normalizedReference.length > 100 -> "Referensi transaksi maksimal 100 karakter."
                            retrievalReferenceNumber.trim().length > 100 -> "RRN maksimal 100 karakter."
                            parsedAmount == null || parsedAmount <= 0L -> "Nominal transaksi harus lebih besar dari nol."
                            parsedDate == null -> "Tanggal transaksi harus valid dengan format YYYY-MM-DD."
                            merchantId.trim().length > 100 -> "Merchant ID maksimal 100 karakter."
                            !cashierAttested -> "Centang pernyataan pemeriksaan laporan resmi terlebih dahulu."
                            else -> null
                        }
                        if (manualValidationError == null) {
                            viewModel.createManualStatementTransaction(
                                QrisStatementEntry(
                                    id = 0L,
                                    batchId = 0L,
                                    providerTransactionId = normalizedReference,
                                    retrievalReferenceNumber = retrievalReferenceNumber.trim()
                                        .takeIf(String::isNotEmpty),
                                    merchantId = merchantId.trim().takeIf(String::isNotEmpty),
                                    amountRupiah = parsedAmount!!,
                                    transactionAtEpochMillis = parsedDate!!,
                                    providerStatus = providerStatus,
                                    matchingStatus = ReconciliationStatus.UNMATCHED,
                                    provider = normalizedProvider
                                ),
                                cashierAttested = cashierAttested
                            )
                        }
                    },
                    enabled = !state.isBusy,
                    modifier = Modifier.fillMaxWidth().testTag("qris_reconciliation.manual.save")
                ) {
                    Text("Simpan catatan transaksi manual")
                }
            }

            item {
                SectionTitle(
                    title = "Riwayat batch laporan",
                    description = "Batch tersimpan tetap tersedia dan tidak ditimpa oleh import berikutnya."
                )
            }
            if (state.importedStatementBatches.isEmpty()) {
                item { EmptyState("Belum ada batch laporan QRIS yang diimpor.") }
            } else {
                items(state.importedStatementBatches, key = { "batch-${it.id}" }) { batch ->
                    val batchEntries = state.statementEntries.filter { it.batchId == batch.id }
                    val batchMatched = batchEntries.count {
                        it.matchingStatus == ReconciliationStatus.MATCHED
                    }
                    Card(modifier = Modifier.fillMaxWidth()) {
                        Column(
                            modifier = Modifier.padding(14.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Text(batch.provider, style = MaterialTheme.typography.titleSmall)
                            Text(batch.fileName)
                            Text("Diimpor: ${formatQrisDate(batch.importedAtEpochMillis)}")
                            Text(
                                "Entri: ${batch.totalEntries} • Valid: ${batch.validEntries} • " +
                                    "Tidak valid: ${batch.invalidEntries}"
                            )
                            Text("Validasi: ${batch.validationStatus.name}")
                            Text("Import: ${batch.importStatus.name}")
                            Text("Rekonsiliasi: $batchMatched / ${batchEntries.size} entri")
                        }
                    }
                }
            }

            item {
                SectionTitle(
                    title = "Mutasi yang belum cocok",
                    description = "Pilih satu baris untuk melihat kandidat POS. Pemilihan tidak mengubah status pembayaran."
                )
            }
            if (unmatchedEntries.isEmpty()) {
                item { EmptyState("Tidak ada mutasi QRIS yang belum direkonsiliasi.") }
            } else {
                items(unmatchedEntries, key = { "entry-${it.id}" }) { entry ->
                    Card(modifier = Modifier.fillMaxWidth()) {
                        Column(
                            modifier = Modifier.padding(14.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Text(entry.provider ?: "Provider tidak diketahui", style = MaterialTheme.typography.titleSmall)
                            Text("Referensi: ${entry.providerTransactionId}")
                            entry.retrievalReferenceNumber?.let { Text("RRN: $it") }
                            Text("Nominal: ${formatQrisAmount(entry.amountRupiah)}")
                            Text("Tanggal penyedia: ${formatQrisDate(entry.transactionAtEpochMillis)}")
                            entry.merchantId?.let { Text("Merchant ID: $it") }
                            Text("Status penyedia: ${entry.providerStatus.name}")
                            Text("Validasi: ${entry.validationStatus.name}")
                            Text("Pencocokan: ${entry.matchingStatus.name}")
                            OutlinedButton(
                                onClick = {
                                    val sourceType = state.importedStatementBatches
                                        .firstOrNull { it.id == entry.batchId }
                                        ?.sourceType
                                    val verificationMethod = when (sourceType) {
                                        StatementSourceType.MANUAL ->
                                            VerificationMethod.MANUAL_STATEMENT_ENTRY
                                        StatementSourceType.CSV ->
                                            VerificationMethod.STATEMENT_IMPORT
                                        null -> null
                                    }
                                    viewModel.searchMatchingPosTransactions(entry, verificationMethod)
                                },
                                enabled = !state.isBusy,
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Text("Lihat kandidat transaksi POS")
                            }
                        }
                    }
                }
            }

            state.selectedStatementEntry?.let { selectedEntry ->
                item {
                    SectionTitle(
                        title = "Kandidat transaksi POS",
                        description = "Pilih kandidat yang memenuhi validasi. Rekonsiliasi tetap memerlukan konfirmasi akhir."
                    )
                    Text(
                        "Mutasi: ${selectedEntry.provider} • ${selectedEntry.providerTransactionId} • " +
                            formatQrisAmount(selectedEntry.amountRupiah),
                        style = MaterialTheme.typography.bodyMedium
                    )
                    if (state.matchingCandidates.isEmpty()) {
                        EmptyState("Belum ada kandidat yang memenuhi rentang pencarian.")
                    }
                }
                items(
                    state.matchingCandidates,
                    key = { candidate -> "candidate-${selectedEntry.id}-${candidate.saleId}" }
                ) { candidate ->
                    CandidateCard(
                        candidate = candidate,
                        statementEntry = selectedEntry,
                        enabled = !state.isBusy &&
                            candidate.matchWarnings.isEmpty() &&
                            state.selectedCandidate?.saleId != candidate.saleId,
                        onSelect = {
                            viewModel.selectCandidate(candidate)
                            showConfirmationDialog = true
                        }
                    )
                }
            }

            item {
                SectionTitle(
                    title = "Riwayat rekonsiliasi",
                    description = "Catatan konfirmasi yang berhasil disimpan oleh repository."
                )
                TextButton(
                    onClick = viewModel::refreshReconciliationHistory,
                    enabled = !state.isBusy
                ) {
                    Text("Perbarui riwayat")
                }
            }
            if (state.reconciliationHistory.isEmpty()) {
                item { EmptyState("Belum ada rekonsiliasi QRIS yang berhasil.") }
            } else {
                items(state.reconciliationHistory, key = { "history-${it.id}" }) { history ->
                    Card(modifier = Modifier.fillMaxWidth()) {
                        Column(
                            modifier = Modifier.padding(14.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Text("Transaksi POS ID: ${history.saleId}", style = MaterialTheme.typography.titleSmall)
                            Text("Statement entry ID: ${history.statementEntryId}")
                            Text("Metode verifikasi: ${history.verificationMethod.name}")
                            Text("Dikonfirmasi: ${formatQrisDate(history.reconciledAtEpochMillis)}")
                            history.cashierLabel?.let { Text("Kasir: $it") }
                        }
                    }
                }
            }
            item { Spacer(modifier = Modifier.height(12.dp)) }
        }
    }

    val selectedCandidate = state.selectedCandidate
    val selectedEntry = state.selectedStatementEntry
    if (showConfirmationDialog && selectedCandidate != null && selectedEntry != null) {
        AlertDialog(
            onDismissRequest = { showConfirmationDialog = false },
            title = { Text("Konfirmasi rekonsiliasi QRIS") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
                    Text("Transaksi POS: ${selectedCandidate.transactionNumber}")
                    Text("Provider: ${selectedEntry.provider}")
                    Text("Referensi provider: ${selectedEntry.providerTransactionId}")
                    Text("Nominal POS: ${formatQrisAmount(selectedCandidate.saleAmountRupiah)}")
                    Text("Nominal provider: ${formatQrisAmount(selectedEntry.amountRupiah)}")
                    Text("Tanggal POS: ${selectedCandidate.saleDate}")
                    Text("Tanggal provider: ${formatQrisDate(selectedEntry.transactionAtEpochMillis)}")
                    Text(
                        "Hasil: ${if (selectedCandidate.matchWarnings.isEmpty()) "Kandidat memenuhi validasi. Konfirmasi akan memeriksa ulang kelayakan di repository." else "Tidak memenuhi validasi."}",
                        color = if (selectedCandidate.matchWarnings.isEmpty()) {
                            MaterialTheme.colorScheme.primary
                        } else {
                            MaterialTheme.colorScheme.error
                        }
                    )
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        viewModel.confirmReconciliation()
                        showConfirmationDialog = false
                    },
                    enabled = !state.isBusy && selectedCandidate.matchWarnings.isEmpty()
                ) {
                    Text("Konfirmasi rekonsiliasi")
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
private fun CandidateCard(
    candidate: QrisReconciliationCandidate,
    statementEntry: QrisStatementEntry,
    enabled: Boolean,
    onSelect: () -> Unit
) {
    val amountDifference = candidate.saleAmountRupiah - statementEntry.amountRupiah
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(5.dp)
        ) {
            Text(candidate.transactionNumber, style = MaterialTheme.typography.titleSmall)
            Text("ID POS: ${candidate.saleId}")
            Text("Nominal POS: ${formatQrisAmount(candidate.saleAmountRupiah)}")
            Text("Nominal provider: ${formatQrisAmount(statementEntry.amountRupiah)}")
            Text(
                "Selisih nominal: ${formatQrisAmount(amountDifference)}",
                color = if (amountDifference == 0L) MaterialTheme.colorScheme.primary
                else MaterialTheme.colorScheme.error
            )
            Text("Tanggal POS: ${candidate.saleDate}")
            Text("Tanggal provider: ${formatQrisDate(statementEntry.transactionAtEpochMillis)}")
            Text("Referensi POS: tidak tersedia pada data kandidat")
            Text("Referensi provider: ${statementEntry.providerTransactionId}")
            if (candidate.matchWarnings.isNotEmpty()) {
                candidate.matchWarnings.forEach { warning ->
                    Text(
                        warning,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error
                    )
                }
            }
            Button(
                onClick = onSelect,
                enabled = enabled,
                modifier = Modifier.fillMaxWidth()
            ) {
                Text("Pilih kandidat ini")
            }
        }
    }
}

@Composable
private fun SectionTitle(
    title: String,
    description: String
) {
    Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
        Text(title, style = MaterialTheme.typography.titleMedium)
        Text(
            description,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

@Composable
private fun EmptyState(message: String) {
    Card(modifier = Modifier.fillMaxWidth()) {
        Text(
            message,
            modifier = Modifier.padding(14.dp),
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
    Card(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier.padding(12.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                message,
                modifier = Modifier.weight(1f),
                color = if (isError) MaterialTheme.colorScheme.error
                else MaterialTheme.colorScheme.primary
            )
            onDismiss?.let { dismiss ->
                TextButton(onClick = dismiss) { Text("Tutup") }
            }
        }
    }
}

private fun Context.displayName(uri: Uri): String? =
    contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
        ?.use { cursor ->
            if (cursor.moveToFirst()) {
                val index = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                if (index >= 0) cursor.getString(index) else null
            } else {
                null
            }
        }

private fun parseQrisDate(value: String): Long? {
    val formatter = SimpleDateFormat("yyyy-MM-dd", Locale.ROOT).apply {
        isLenient = false
        timeZone = TimeZone.getTimeZone("Asia/Jakarta")
    }
    val position = ParsePosition(0)
    val parsed = formatter.parse(value.trim(), position) ?: return null
    return parsed.time.takeIf { position.index == value.trim().length && it > 0L }
}

private fun formatQrisDate(epochMillis: Long): String =
    SimpleDateFormat("dd MMM yyyy HH:mm", Locale("id", "ID"))
        .format(Date(epochMillis))

private fun formatQrisAmount(amount: Long): String =
    Rupiah.from(amount).formatIdr()
