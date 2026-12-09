package id.berkahtigaputeri.basicpos.ui.reconciliation

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import id.berkahtigaputeri.basicpos.domain.model.ProviderTransactionStatus
import id.berkahtigaputeri.basicpos.domain.model.QrisReconciliation
import id.berkahtigaputeri.basicpos.domain.model.QrisReconciliationCandidate
import id.berkahtigaputeri.basicpos.domain.model.QrisReconciliationResult
import id.berkahtigaputeri.basicpos.domain.model.QrisStatementBatch
import id.berkahtigaputeri.basicpos.domain.model.QrisStatementEntry
import id.berkahtigaputeri.basicpos.domain.model.QrisStatementImportResult
import id.berkahtigaputeri.basicpos.domain.model.QrisStatementInvalidEntry
import id.berkahtigaputeri.basicpos.domain.model.ReconciliationStatus
import id.berkahtigaputeri.basicpos.domain.model.StatementSourceType
import id.berkahtigaputeri.basicpos.domain.model.VerificationMethod
import id.berkahtigaputeri.basicpos.domain.model.SaleSummary
import id.berkahtigaputeri.basicpos.domain.repository.PosRepository
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.util.Locale
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.yield

enum class QrisStatementImportStage {
    IDLE,
    FILE_READY,
    VALIDATING,
    VALIDATED,
    SAVING,
    COMPLETED,
    FAILED
}

data class QrisStatementImportProgress(
    val stage: QrisStatementImportStage = QrisStatementImportStage.IDLE,
    val processedEntries: Int = 0,
    val totalEntries: Int = 0
) {
    val isInProgress: Boolean
        get() = stage == QrisStatementImportStage.VALIDATING ||
            stage == QrisStatementImportStage.SAVING
}

data class QrisReconciliationUiState(
    val pendingQrisTransactions: List<SaleSummary> = emptyList(),
    val importedStatementBatches: List<QrisStatementBatch> = emptyList(),
    val statementEntries: List<QrisStatementEntry> = emptyList(),
    val draftStatementBatch: QrisStatementBatch? = null,
    val draftStatementEntries: List<QrisStatementEntry> = emptyList(),
    val matchingCandidates: List<QrisReconciliationCandidate> = emptyList(),
    val validationResults: QrisStatementImportResult? = null,
    val lastReconciliationResult: QrisReconciliationResult? = null,
    val importProgress: QrisStatementImportProgress = QrisStatementImportProgress(),
    val reconciliationHistory: List<QrisReconciliation> = emptyList(),
    val selectedStatementEntry: QrisStatementEntry? = null,
    val selectedVerificationMethod: VerificationMethod? = null,
    val selectedCandidate: QrisReconciliationCandidate? = null,
    val isBusy: Boolean = false,
    val errorMessage: String? = null,
    val operationSuccess: String? = null
)

class QrisReconciliationViewModel(
    private val repository: PosRepository,
    private val nowProvider: () -> Long = System::currentTimeMillis
) : ViewModel() {

    private val mutableUiState = MutableStateFlow(QrisReconciliationUiState())
    val uiState: StateFlow<QrisReconciliationUiState> = mutableUiState.asStateFlow()

    // The entry model does not contain its source type. Track manual entries created in this
    // session; callers can supply the method explicitly for entries loaded from older sessions.
    private val manualStatementEntryIds = mutableSetOf<Long>()

    init {
        viewModelScope.launch {
            repository.observePendingQrisTransactions()
                .catch { error -> recordObservationError(error) }
                .collect { transactions ->
                    mutableUiState.update { it.copy(pendingQrisTransactions = transactions) }
                }
        }
        viewModelScope.launch {
            repository.observeImportedQrisStatementBatches()
                .catch { error -> recordObservationError(error) }
                .collect { batches ->
                    mutableUiState.update { it.copy(importedStatementBatches = batches) }
                }
        }
        viewModelScope.launch {
            repository.observeImportedQrisStatementEntries()
                .catch { error -> recordObservationError(error) }
                .collect { entries ->
                    mutableUiState.update { it.copy(statementEntries = entries) }
                }
        }
        viewModelScope.launch {
            repository.observeQrisReconciliationHistory()
                .catch { error -> recordObservationError(error) }
                .collect { history ->
                    mutableUiState.update { it.copy(reconciliationHistory = history) }
                }
        }
    }

    /**
     * Stages a CSV after the UI/file layer has read and parsed it locally.
     * [fileContent] is hashed for duplicate-import protection; Android document access and
     * provider-specific CSV parsing stay outside this ViewModel.
     */
    fun importStatementFile(
        fileName: String,
        provider: String,
        fileContent: String,
        parsedEntries: List<QrisStatementEntry>,
        importedByLabel: String? = null,
        parserRejectedEntryCount: Int = 0
    ) {
        if (!beginOperation()) return

        viewModelScope.launch {
            try {
                val normalizedFileName = fileName.trim()
                val normalizedProvider = provider.trim().uppercase(Locale.ROOT)
                require(normalizedFileName.isNotEmpty() && normalizedFileName.length <= 255) {
                    "Nama file mutasi wajib diisi dan maksimal 255 karakter."
                }
                require(normalizedProvider.isNotEmpty()) {
                    "Provider mutasi QRIS wajib diisi."
                }
                require(fileContent.isNotEmpty()) { "File mutasi QRIS kosong." }
                require(parserRejectedEntryCount >= 0) {
                    "Jumlah baris CSV yang ditolak parser tidak valid."
                }
                require(parsedEntries.isNotEmpty() || parserRejectedEntryCount > 0) {
                    "File mutasi tidak berisi baris transaksi atau baris yang dapat diaudit."
                }

                val batch = QrisStatementBatch(
                    id = 0L,
                    provider = normalizedProvider,
                    sourceType = StatementSourceType.CSV,
                    fileName = normalizedFileName,
                    contentHash = sha256Hex(fileContent),
                    importedAtEpochMillis = nowProvider(),
                    importedByLabel = importedByLabel?.trim()?.takeIf(String::isNotEmpty),
                    totalEntries = Math.addExact(parsedEntries.size, parserRejectedEntryCount),
                    validEntries = 0,
                    invalidEntries = 0
                )
                val normalizedEntries = parsedEntries.map { entry ->
                    entry.copy(
                        id = 0L,
                        batchId = 0L,
                        providerTransactionId = entry.providerTransactionId.trim(),
                        retrievalReferenceNumber = entry.retrievalReferenceNumber
                            ?.trim()
                            ?.takeIf(String::isNotEmpty),
                        merchantId = entry.merchantId?.trim()?.takeIf(String::isNotEmpty),
                        matchingStatus = ReconciliationStatus.UNMATCHED
                    )
                }

                mutableUiState.update {
                    it.copy(
                        draftStatementBatch = batch,
                        draftStatementEntries = normalizedEntries,
                        matchingCandidates = emptyList(),
                        selectedStatementEntry = null,
                        selectedVerificationMethod = null,
                        selectedCandidate = null,
                        validationResults = null,
                        lastReconciliationResult = null,
                        importProgress = QrisStatementImportProgress(
                            stage = QrisStatementImportStage.FILE_READY,
                            totalEntries = batch.totalEntries
                        ),
                        operationSuccess = "File mutasi siap divalidasi.",
                        errorMessage = null
                    )
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                failOperation(
                    error,
                    "File mutasi QRIS tidak dapat diproses.",
                    QrisStatementImportStage.FAILED
                )
            } finally {
                finishOperation()
            }
        }
    }

    /** Validates statement row structure and duplicate references before persistence. */
    fun validateStatement() {
        if (!beginOperation()) return

        viewModelScope.launch {
            try {
                val state = mutableUiState.value
                val batch = state.draftStatementBatch
                    ?: throw IllegalStateException("Pilih file mutasi QRIS terlebih dahulu.")
                val entries = state.draftStatementEntries
                val result = validateEntries(batch, entries)

                mutableUiState.update {
                    it.copy(
                        validationResults = result,
                        draftStatementBatch = batch.copy(
                            validEntries = result.validEntries.size,
                            invalidEntries = result.invalidEntries.size +
                                result.duplicateEntries.size +
                                (batch.totalEntries - entries.size).coerceAtLeast(0)
                        ),
                        importProgress = QrisStatementImportProgress(
                            stage = QrisStatementImportStage.VALIDATED,
                            processedEntries = batch.totalEntries,
                            totalEntries = batch.totalEntries
                        ),
                        operationSuccess = buildValidationMessage(result),
                        errorMessage = null
                    )
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                failOperation(error, "Validasi mutasi QRIS gagal.", QrisStatementImportStage.FAILED)
            } finally {
                finishOperation()
            }
        }
    }

    /** Saves the staged batch through PosRepository; database operations remain in the repository. */
    fun saveStatementBatch() {
        if (!beginOperation()) return

        viewModelScope.launch {
            try {
                val state = mutableUiState.value
                val batch = state.draftStatementBatch
                    ?: throw IllegalStateException("Tidak ada batch mutasi yang siap disimpan.")
                val entries = state.draftStatementEntries

                // Local validation provides UI feedback. Repository validation remains
                // authoritative for duplicates already stored in the local database.
                val localValidation = validateEntries(batch, entries)
                mutableUiState.update {
                    it.copy(
                        validationResults = localValidation,
                        importProgress = QrisStatementImportProgress(
                            stage = QrisStatementImportStage.SAVING,
                            processedEntries = (batch.totalEntries - entries.size).coerceAtLeast(0),
                            totalEntries = batch.totalEntries
                        )
                    )
                }

                val importResult = repository.importQrisStatementBatch(batch, entries)
                val nonSuccessfulCount = importResult.validEntries.count {
                    it.providerStatus != ProviderTransactionStatus.SUCCESS
                }
                val result = if (nonSuccessfulCount > 0) {
                    importResult.copy(
                        warnings = importResult.warnings + (
                            "$nonSuccessfulCount baris bukan berstatus SUCCESS dan tidak dapat " +
                                "digunakan untuk mengonfirmasi pembayaran."
                            )
                    )
                } else {
                    importResult
                }
                mutableUiState.update { current ->
                    current.copy(
                        statementEntries = mergeEntries(current.statementEntries, result.validEntries),
                        draftStatementBatch = null,
                        draftStatementEntries = emptyList(),
                        validationResults = result,
                        importProgress = QrisStatementImportProgress(
                            stage = QrisStatementImportStage.COMPLETED,
                            processedEntries = batch.totalEntries,
                            totalEntries = batch.totalEntries
                        ),
                        operationSuccess = buildImportMessage(result),
                        errorMessage = null
                    )
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                failOperation(error, "Batch mutasi QRIS tidak dapat disimpan.", QrisStatementImportStage.FAILED)
            } finally {
                finishOperation()
            }
        }
    }

    /** Creates a manual provider-statement entry in local storage. */
    fun createManualStatementTransaction(
        entry: QrisStatementEntry,
        cashierAttested: Boolean = false
    ) {
        if (!cashierAttested) {
            setError("Pernyataan pemeriksaan laporan resmi wajib disetujui sebelum menyimpan catatan manual.")
            return
        }
        if (!beginOperation()) return

        viewModelScope.launch {
            try {
                val manualEntry = entry.copy(
                    id = 0L,
                    batchId = 0L,
                    providerTransactionId = entry.providerTransactionId.trim(),
                    retrievalReferenceNumber = entry.retrievalReferenceNumber
                        ?.trim()
                        ?.takeIf(String::isNotEmpty),
                    merchantId = entry.merchantId?.trim()?.takeIf(String::isNotEmpty),
                    matchingStatus = ReconciliationStatus.UNMATCHED
                )
                val savedEntry = repository.createManualQrisStatementEntry(manualEntry)
                manualStatementEntryIds += savedEntry.id

                mutableUiState.update { current ->
                    current.copy(
                        statementEntries = mergeEntries(current.statementEntries, listOf(savedEntry)),
                        selectedStatementEntry = savedEntry,
                        selectedVerificationMethod = VerificationMethod.MANUAL_STATEMENT_ENTRY,
                        matchingCandidates = emptyList(),
                        selectedCandidate = null,
                        lastReconciliationResult = null,
                        operationSuccess = "Catatan mutasi manual berhasil disimpan.",
                        errorMessage = null
                    )
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                failOperation(error, "Catatan mutasi manual tidak dapat disimpan.")
            } finally {
                finishOperation()
            }
        }
    }

    /**
     * Searches pending POS candidates for a saved statement entry. Supply [verificationMethod]
     * for manual entries restored from an earlier ViewModel session because the entry model
     * does not expose its batch source type.
     */
    fun searchMatchingPosTransactions(
        statementEntry: QrisStatementEntry,
        verificationMethod: VerificationMethod? = null
    ) {
        if (!beginOperation()) return

        viewModelScope.launch {
            val method = verificationMethod ?: if (statementEntry.id in manualStatementEntryIds) {
                VerificationMethod.MANUAL_STATEMENT_ENTRY
            } else {
                VerificationMethod.STATEMENT_IMPORT
            }
            mutableUiState.update {
                it.copy(
                    selectedStatementEntry = statementEntry,
                    selectedVerificationMethod = method,
                    matchingCandidates = emptyList(),
                    selectedCandidate = null,
                    lastReconciliationResult = null
                )
            }

            try {
                val candidates = repository.findMatchingPosTransactionCandidates(statementEntry)
                mutableUiState.update {
                    it.copy(
                        matchingCandidates = candidates,
                        operationSuccess = if (candidates.isEmpty()) {
                            "Tidak ditemukan transaksi POS yang cocok."
                        } else {
                            "${candidates.size} kandidat transaksi POS ditemukan."
                        },
                        errorMessage = null
                    )
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                failOperation(error, "Pencarian transaksi POS gagal.")
            } finally {
                finishOperation()
            }
        }
    }

    /** Selects a candidate from the latest repository search result. */
    fun selectCandidate(candidate: QrisReconciliationCandidate) {
        val current = mutableUiState.value
        if (current.isBusy) return
        val selected = current.matchingCandidates.firstOrNull { it.saleId == candidate.saleId }
        if (selected == null) {
            setError("Kandidat transaksi tidak termasuk dalam hasil pencarian aktif.")
            return
        }
        mutableUiState.update {
            it.copy(
                selectedCandidate = selected,
                lastReconciliationResult = null,
                errorMessage = null,
                operationSuccess = "Kandidat ${selected.transactionNumber} dipilih."
            )
        }
    }

    /** Confirms the selected pair through the repository's atomic reconciliation operation. */
    fun confirmReconciliation(cashierLabel: String? = null) {
        val current = mutableUiState.value
        val statementEntry = current.selectedStatementEntry
        val candidate = current.selectedCandidate
        if (statementEntry == null || candidate == null) {
            setError("Pilih catatan mutasi dan kandidat transaksi POS terlebih dahulu.")
            return
        }
        if (!beginOperation()) return

        viewModelScope.launch {
            try {
                val request = QrisReconciliation(
                    id = 0L,
                    saleId = candidate.saleId,
                    statementEntryId = statementEntry.id,
                    verificationMethod = current.selectedVerificationMethod
                        ?: VerificationMethod.STATEMENT_IMPORT,
                    reconciledAtEpochMillis = nowProvider(),
                    cashierLabel = cashierLabel?.trim()?.takeIf(String::isNotEmpty)
                )
                val result = repository.confirmQrisReconciliation(request)

                if (result.success) {
                    mutableUiState.update {
                        val updatedHistory = result.verificationMetadata?.let { metadata ->
                            (listOf(metadata) + it.reconciliationHistory)
                                .distinctBy(QrisReconciliation::id)
                        } ?: it.reconciliationHistory
                        it.copy(
                            reconciliationHistory = updatedHistory,
                            lastReconciliationResult = result,
                            matchingCandidates = emptyList(),
                            selectedCandidate = null,
                            operationSuccess = "Rekonsiliasi QRIS berhasil dikonfirmasi.",
                            errorMessage = null
                        )
                    }
                } else {
                    mutableUiState.update {
                        it.copy(
                            lastReconciliationResult = result,
                            operationSuccess = null,
                            errorMessage = result.error ?: "Rekonsiliasi QRIS gagal."
                        )
                    }
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                failOperation(error, "Rekonsiliasi QRIS gagal.")
            } finally {
                finishOperation()
            }
        }
    }

    /** Re-reads reconciliation history from the repository. */
    fun refreshReconciliationHistory() {
        if (!beginOperation()) return

        viewModelScope.launch {
            try {
                val latestHistory = repository.observeQrisReconciliationHistory().first()
                mutableUiState.update {
                    it.copy(
                        reconciliationHistory = latestHistory,
                        operationSuccess = "Riwayat rekonsiliasi berhasil diperbarui.",
                        errorMessage = null
                    )
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                failOperation(error, "Riwayat rekonsiliasi tidak dapat diperbarui.")
            } finally {
                finishOperation()
            }
        }
    }

    fun clearMessages() {
        mutableUiState.update { it.copy(errorMessage = null, operationSuccess = null) }
    }

    private suspend fun validateEntries(
        batch: QrisStatementBatch,
        entries: List<QrisStatementEntry>
    ): QrisStatementImportResult {
        val validEntries = mutableListOf<QrisStatementEntry>()
        val invalidEntries = mutableListOf<QrisStatementInvalidEntry>()
        val duplicateEntries = mutableListOf<QrisStatementEntry>()
        val seenReferences = mutableSetOf<String>()
        val provider = batch.provider.trim().uppercase(Locale.ROOT)
        val parserRejectedCount = (batch.totalEntries - entries.size).coerceAtLeast(0)

        entries.forEachIndexed { index, input ->
            val reference = input.providerTransactionId.trim()
            val merchantId = input.merchantId?.trim()?.takeIf(String::isNotEmpty)
            val rrn = input.retrievalReferenceNumber?.trim()?.takeIf(String::isNotEmpty)
            val invalidReason = when {
                reference.isEmpty() -> "Referensi transaksi provider wajib diisi."
                reference.length > 100 -> "Referensi transaksi provider melebihi 100 karakter."
                merchantId != null && merchantId.length > 100 -> "ID merchant melebihi 100 karakter."
                rrn?.length?.let { it > 100 } == true -> "RRN melebihi 100 karakter."
                input.amountRupiah <= 0L -> "Nominal mutasi harus lebih besar dari nol."
                input.transactionAtEpochMillis <= 0L -> "Tanggal transaksi provider tidak valid."
                else -> null
            }
            val normalizedEntry = input.copy(
                id = 0L,
                batchId = 0L,
                providerTransactionId = reference,
                retrievalReferenceNumber = rrn,
                merchantId = merchantId,
                matchingStatus = ReconciliationStatus.UNMATCHED
            )

            if (invalidReason != null) {
                invalidEntries += QrisStatementInvalidEntry(
                    rowNumber = index + 1,
                    reason = invalidReason
                )
            } else {
                val referenceKey = "$provider\u0000${merchantId.orEmpty()}\u0000$reference"
                if (!seenReferences.add(referenceKey)) {
                    duplicateEntries += normalizedEntry
                } else {
                    validEntries += normalizedEntry
                }
            }

            if ((index + 1) % 20 == 0 || index == entries.lastIndex) {
                mutableUiState.update {
                    it.copy(
                        importProgress = QrisStatementImportProgress(
                            stage = QrisStatementImportStage.VALIDATING,
                            processedEntries = parserRejectedCount + index + 1,
                            totalEntries = batch.totalEntries
                        )
                    )
                }
                yield()
            }
        }

        return QrisStatementImportResult(
            validEntries = validEntries,
            invalidEntries = invalidEntries,
            duplicateEntries = duplicateEntries,
            warnings = buildList {
                if (duplicateEntries.isNotEmpty()) {
                    add("${duplicateEntries.size} baris duplikat dalam file akan dilewati.")
                }
                if (invalidEntries.isNotEmpty()) {
                    add("${invalidEntries.size} baris tidak valid akan dilewati.")
                }
                val nonSuccessfulCount = validEntries.count {
                    it.providerStatus != ProviderTransactionStatus.SUCCESS
                }
                if (nonSuccessfulCount > 0) {
                    add(
                        "$nonSuccessfulCount baris bukan berstatus SUCCESS dan tidak dapat " +
                            "digunakan untuk mengonfirmasi pembayaran."
                    )
                }
            }
        )
    }

    private fun buildValidationMessage(result: QrisStatementImportResult): String =
        "Validasi selesai: ${result.validEntries.size} valid, " +
            "${result.invalidEntries.size} tidak valid, " +
            "${result.duplicateEntries.size} duplikat."

    private fun buildImportMessage(result: QrisStatementImportResult): String =
        "Impor selesai: ${result.validEntries.size} baris disimpan, " +
            "${result.invalidEntries.size} tidak valid, " +
            "${result.duplicateEntries.size} duplikat dilewati."

    private fun mergeEntries(
        current: List<QrisStatementEntry>,
        additions: List<QrisStatementEntry>
    ): List<QrisStatementEntry> =
        (additions + current).distinctBy(QrisStatementEntry::id)

    private fun sha256Hex(value: String): String {
        val digest = MessageDigest.getInstance("SHA-256")
            .digest(value.toByteArray(StandardCharsets.UTF_8))
        val hex = "0123456789abcdef"
        return buildString(digest.size * 2) {
            digest.forEach { byte ->
                val unsigned = byte.toInt() and 0xff
                append(hex[unsigned ushr 4])
                append(hex[unsigned and 0x0f])
            }
        }
    }

    private fun beginOperation(): Boolean {
        if (mutableUiState.value.isBusy) return false
        mutableUiState.update {
            it.copy(isBusy = true, errorMessage = null, operationSuccess = null)
        }
        return true
    }

    private fun finishOperation() {
        mutableUiState.update { it.copy(isBusy = false) }
    }

    private fun setError(message: String) {
        mutableUiState.update {
            it.copy(errorMessage = message, operationSuccess = null)
        }
    }

    private fun failOperation(
        error: Exception,
        fallbackMessage: String,
        importStage: QrisStatementImportStage? = null
    ) {
        mutableUiState.update {
            it.copy(
                errorMessage = error.message ?: fallbackMessage,
                operationSuccess = null,
                importProgress = if (importStage == null) {
                    it.importProgress
                } else {
                    it.importProgress.copy(stage = importStage)
                }
            )
        }
    }

    private fun recordObservationError(error: Throwable) {
        mutableUiState.update {
            it.copy(errorMessage = error.message ?: "Data rekonsiliasi tidak dapat dimuat.")
        }
    }

    class Factory(
        private val repository: PosRepository
    ) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T {
            if (modelClass.isAssignableFrom(QrisReconciliationViewModel::class.java)) {
                return QrisReconciliationViewModel(repository) as T
            }
            throw IllegalArgumentException("Unknown ViewModel class: ${modelClass.name}")
        }
    }
}
