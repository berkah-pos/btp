package id.berkahtigaputeri.basicpos.ui.reconciliation

import androidx.compose.foundation.layout.WindowInsets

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
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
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
import id.berkahtigaputeri.basicpos.data.reconciliation.QrisStatementCsvParser
import id.berkahtigaputeri.basicpos.core.money.Rupiah
import id.berkahtigaputeri.basicpos.core.money.formatIdr
import id.berkahtigaputeri.basicpos.domain.model.QrisManualStatementEntryRequest
import id.berkahtigaputeri.basicpos.domain.model.QrisMerchantInformation
import id.berkahtigaputeri.basicpos.domain.model.QrisProviderTransaction
import id.berkahtigaputeri.basicpos.domain.model.QrisProviderTransactionStatus
import id.berkahtigaputeri.basicpos.domain.model.SaleSummary
import id.berkahtigaputeri.basicpos.ui.components.BerkahPosTopAppBar
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.text.ParsePosition
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private val qrisCsvMimeTypes = arrayOf(
    "text/csv",
    "application/csv",
    "text/comma-separated-values",
    "application/vnd.ms-excel",
    "application/octet-stream",
    "*/*"
)

/**
 * Offline reconciliation UI. Parsing, candidate selection, and local validation never mark a
 * sale paid. Only confirmSelectedReconciliation can request the repository's atomic transition.
 */
@Composable
fun QrisReconciliationScreen(
    viewModel: QrisReconciliationViewModel
) {
    val state by viewModel.state.collectAsState()
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var isReadingFile by remember { mutableStateOf(false) }
    var fileError by remember { mutableStateOf<String?>(null) }
    var showConfirmationDialog by remember { mutableStateOf(false) }

    var provider by remember { mutableStateOf("BRI") }
    var transactionReference by remember { mutableStateOf("") }
    var retrievalReference by remember { mutableStateOf("") }
    var merchantId by remember { mutableStateOf("") }
    var amountText by remember { mutableStateOf("") }
    var transactionDateText by remember { mutableStateOf("") }
    var cashierLabel by remember { mutableStateOf("") }
    var timeToleranceMinutes by remember { mutableStateOf("60") }
    var providerStatus by remember {
        mutableStateOf(QrisProviderTransactionStatus.SUCCESS)
    }
    var statusMenuExpanded by remember { mutableStateOf(false) }
    var manualAttestation by remember { mutableStateOf(false) }
    var manualValidationError by remember { mutableStateOf<String?>(null) }

    val filePicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri: Uri? ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            isReadingFile = true
            fileError = null
            try {
                val document = withContext(Dispatchers.IO) {
                    val fileName = context.displayName(uri)
                        ?: throw IllegalArgumentException("Nama file laporan tidak dapat dibaca.")
                    require(fileName.endsWith(".csv", ignoreCase = true)) {
                        "Pilih file laporan QRIS dengan ekstensi .csv."
                    }
                    val bytes = context.contentResolver.openInputStream(uri)
                        ?.use { input -> input.readBytesAtMost(QrisStatementCsvParser.MAX_FILE_BYTES.toLong()) }
                        ?: throw IllegalArgumentException("File laporan QRIS tidak dapat dibuka.")
                    QrisStatementDocument(fileName = fileName, bytes = bytes)
                }
                viewModel.parseStatementDocument(document)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                fileError = error.message ?: "File laporan QRIS tidak dapat dibaca."
            } finally {
                isReadingFile = false
            }
        }
    }

    val pendingImport = state.pendingImportResult
    val candidateRows = state.matchingCandidates?.candidates.orEmpty()
    val selectedEntry = state.selectedStatementEntry
    val selectedCandidate = state.selectedCandidate
    val validation = state.validationResult

    Scaffold(
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        topBar = { BerkahPosTopAppBar(pageTitle = "Rekonsiliasi QRIS") }
    ) { innerPadding ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .padding(horizontal = 16.dp)
                .testTag("qris_reconciliation.screen"),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            item {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        "Cocokkan transaksi QRIS yang masih menunggu verifikasi dengan baris transaksi pada laporan penyedia.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Card(modifier = Modifier.fillMaxWidth()) {
                        Column(
                            modifier = Modifier.padding(14.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Text("Status rekonsiliasi", style = MaterialTheme.typography.titleSmall)
                            Text("${state.pendingQrisTransactions.size} transaksi menunggu verifikasi")
                            Text("${state.unmatchedStatementEntries.size} entri laporan belum cocok")
                            Text("${state.reconciliationHistory.size} rekonsiliasi tersimpan")
                        }
                    }
                }
            }

            if (state.isBusy || isReadingFile) {
                item {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        CircularProgressIndicator()
                        Text(
                            if (isReadingFile) "Membaca file CSV secara lokal..." else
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
            fileError?.let { message ->
                item {
                    MessageCard(message = message, isError = true) { fileError = null }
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
                    title = "Import laporan QRIS",
                    description = "Adapter BRI belum diuji dengan ekspor merchant asli. File CSV dibaca lokal; tinjau hasil impor sebelum menyimpan."
                )
                OutlinedButton(
                    onClick = { filePicker.launch(qrisCsvMimeTypes) },
                    enabled = !state.isBusy && !isReadingFile,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("qris_reconciliation.import")
                ) {
                    Text("Pilih file laporan CSV")
                }
            }

            if (pendingImport != null) {
                item {
                    Card(modifier = Modifier.fillMaxWidth()) {
                        Column(
                            modifier = Modifier.padding(14.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Text("Tinjau hasil impor sebelum disimpan", style = MaterialTheme.typography.titleSmall)
                            Text("Provider: ${pendingImport.batch.provider}")
                            Text("File: ${pendingImport.batch.fileName.orEmpty()}")
                            Text("Baris valid: ${pendingImport.validEntries.size}")
                            Text("Baris tidak valid: ${pendingImport.invalidEntries.size}")
                            Text("Baris duplikat: ${pendingImport.duplicateEntries.size}")
                            pendingImport.warnings.forEach { warning ->
                                Text(
                                    warning,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            pendingImport.invalidEntries.take(10).forEach { issue ->
                                Text(
                                    "Baris ${issue.rowNumber ?: "?"}: ${issue.reason}",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.error
                                )
                            }
                            pendingImport.duplicateEntries.take(10).forEach { issue ->
                                Text(
                                    "Duplikat ${issue.providerTransactionReference.orEmpty()}: ${issue.reason}",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.error
                                )
                            }
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                Button(
                                    onClick = viewModel::saveValidatedStatementBatch,
                                    enabled = !state.isBusy
                                ) {
                                    Text("Simpan batch lokal")
                                }
                                OutlinedButton(
                                    onClick = viewModel::clearImportReview,
                                    enabled = !state.isBusy
                                ) {
                                    Text("Batalkan")
                                }
                            }
                            Text(
                                "Menyimpan hasil impor hanya menyimpan data laporan. Impor CSV tidak mengonfirmasi pembayaran atau mengubah transaksi menjadi PAID.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            }

            state.lastImportResult?.let { result ->
                item {
                    MessageCard(
                        message = "Batch ${result.batch.id} tersimpan: ${result.validEntries.size} entri valid, ${result.invalidEntries.size} tidak valid, ${result.duplicateEntries.size} duplikat. Pembayaran tetap menunggu konfirmasi rekonsiliasi.",
                        isError = false
                    )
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
                    label = { Text("Provider") }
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
                                "Provider wajib diisi."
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
                    title = "Batch laporan tersimpan",
                    description = "Setiap batch disimpan terpisah; impor baru tidak menimpa riwayat lama."
                )
            }
            if (state.statementBatches.isEmpty()) {
                item { EmptyState("Belum ada batch laporan QRIS.") }
            } else {
                items(
                    items = state.statementBatches,
                    key = { batch -> "batch-${batch.id}" }
                ) { batch ->
                    Card(modifier = Modifier.fillMaxWidth()) {
                        Column(
                            modifier = Modifier.padding(14.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Text(batch.provider, style = MaterialTheme.typography.titleSmall)
                            Text("Sumber: ${batch.sourceType.name}")
                            Text("File: ${batch.fileName ?: "Catatan manual"}")
                            Text("Diimpor: ${formatQrisDate(batch.importedAtEpochMillis)}")
                            Text(
                                "Entri: ${batch.totalEntries} • Valid: ${batch.validEntries} • Tidak valid: ${batch.invalidEntries}"
                            )
                        }
                    }
                }
            }

            item {
                SectionTitle(
                    title = "Entri laporan yang belum cocok",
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
                        "Terpilih: ${selectedEntry.provider} • ${selectedEntry.providerTransactionReference}",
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
                                fileError = "Masukkan toleransi waktu dalam menit."
                            } else {
                                try {
                                    val toleranceMillis = Math.multiplyExact(minutes, 60_000L)
                                    fileError = null
                                    viewModel.findMatchingCandidates(toleranceMillis)
                                } catch (_: ArithmeticException) {
                                    fileError = "Toleransi waktu terlalu besar."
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
                    Card(modifier = Modifier.fillMaxWidth()) {
                        Column(
                            modifier = Modifier.padding(14.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Text("Pemeriksaan kandidat", style = MaterialTheme.typography.titleSmall)
                            Text("POS: ${selectedCandidate.transactionNumber}")
                            Text("Mutasi: ${selectedEntry.providerTransactionReference}")
                            Text("Nominal POS: ${formatQrisAmount(selectedCandidate.totalRupiah)}")
                            Text("Nominal penyedia: ${formatQrisAmount(selectedEntry.amountRupiah)}")
                            validation?.let { result ->
                                Text(
                                    if (result.isValid) "Validasi lokal: memenuhi aturan." else
                                        "Validasi lokal: tidak memenuhi aturan.",
                                    color = if (result.isValid) MaterialTheme.colorScheme.primary
                                    else MaterialTheme.colorScheme.error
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
            title = { Text("Konfirmasi rekonsiliasi QRIS") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
                    Text("Transaksi POS: ${selectedCandidate.transactionNumber}")
                    Text("Referensi penyedia: ${selectedEntry.providerTransactionReference}")
                    Text("Nominal POS: ${formatQrisAmount(selectedCandidate.totalRupiah)}")
                    Text("Nominal laporan: ${formatQrisAmount(selectedEntry.amountRupiah)}")
                    Text(
                        "Konfirmasi ini meminta repository memeriksa ulang data dan menyimpan perubahan PAID bersama catatan rekonsiliasi dalam satu transaksi database.",
                        style = MaterialTheme.typography.bodySmall
                    )
                    Text(
                        "Lanjutkan hanya setelah laporan penyedia yang dipilih benar-benar menunjukkan transaksi SUCCESS dengan nominal yang sama. Periksa juga identitas merchant pada laporan asli, terutama bila ada peringatan bahwa MID/nama merchant tidak dapat dibandingkan.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error
                    )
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
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Text(sale.transactionNumber, style = MaterialTheme.typography.titleSmall)
            Text("Tanggal POS: ${formatQrisDate(sale.createdAtEpochMillis)}")
            Text("Nominal: ${formatQrisAmount(sale.totalRupiah)}")
            Text("Metode: ${sale.paymentMethod.label}")
            Text("Status: ${sale.paymentStatus.name}", color = MaterialTheme.colorScheme.secondary)
        }
    }
}

@Composable
private fun StatementEntryCard(
    entry: id.berkahtigaputeri.basicpos.domain.model.QrisStatementEntry,
    selected: Boolean,
    onSelect: () -> Unit
) {
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Text(entry.provider, style = MaterialTheme.typography.titleSmall)
            Text("Referensi: ${entry.providerTransactionReference}")
            entry.rrn?.let { Text("RRN: $it") }
            entry.merchantId?.let { Text("Merchant ID: $it") }
            Text("Nominal: ${formatQrisAmount(entry.amountRupiah)}")
            Text("Tanggal penyedia: ${formatQrisDate(entry.providerTransactionDateEpochMillis)}")
            Text("Status penyedia: ${entry.providerTransactionStatus.name}")
            Text("Pencocokan: ${entry.reconciliationState.name}")
            Button(
                onClick = onSelect,
                enabled = !selected,
                modifier = Modifier.fillMaxWidth()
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
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Text(candidate.transactionNumber, style = MaterialTheme.typography.titleSmall)
            Text("ID POS: ${candidate.id}")
            Text("Nominal POS: ${formatQrisAmount(candidate.totalRupiah)}")
            Text("Nominal laporan: ${formatQrisAmount(statementAmountRupiah)}")
            Text(
                if (amountMatches) "Nominal cocok" else "Nominal berbeda",
                color = if (amountMatches) MaterialTheme.colorScheme.primary
                else MaterialTheme.colorScheme.error
            )
            Text("Tanggal POS: ${formatQrisDate(candidate.createdAtEpochMillis)}")
            Button(
                onClick = onSelect,
                enabled = !selected,
                modifier = Modifier.fillMaxWidth()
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

private fun InputStream.readBytesAtMost(maxBytes: Long): ByteArray {
    require(maxBytes >= 0L)
    val output = ByteArrayOutputStream()
    val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
    var totalBytes = 0L
    while (true) {
        val count = read(buffer)
        if (count < 0) break
        if (count == 0) continue
        require(count.toLong() <= maxBytes - totalBytes) {
            "Ukuran file laporan QRIS maksimal 10 MB."
        }
        totalBytes += count
        output.write(buffer, 0, count)
    }
    return output.toByteArray()
}

private fun Context.displayName(uri: Uri): String? =
    contentResolver.query(
        uri,
        arrayOf(OpenableColumns.DISPLAY_NAME),
        null,
        null,
        null
    )?.use { cursor ->
        if (cursor.moveToFirst()) {
            val index = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
            if (index >= 0) cursor.getString(index) else null
        } else {
            null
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
