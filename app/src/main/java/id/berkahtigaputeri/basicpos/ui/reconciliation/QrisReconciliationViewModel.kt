package id.berkahtigaputeri.basicpos.ui.reconciliation

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewmodel.CreationExtras
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.createSavedStateHandle
import androidx.lifecycle.viewModelScope
import id.berkahtigaputeri.basicpos.domain.model.QrisCandidateMatchResult
import id.berkahtigaputeri.basicpos.domain.model.QrisManualStatementEntryRequest
import id.berkahtigaputeri.basicpos.domain.model.QrisMerchantInformation
import id.berkahtigaputeri.basicpos.domain.model.QrisProviderTransaction
import id.berkahtigaputeri.basicpos.domain.model.QrisProviderTransactionStatus
import id.berkahtigaputeri.basicpos.domain.model.QrisReconciliationResult
import id.berkahtigaputeri.basicpos.domain.model.QrisReconciliationRules
import id.berkahtigaputeri.basicpos.domain.model.QrisReconciliationValidationResult
import id.berkahtigaputeri.basicpos.domain.model.QrisReconciliationWarning
import id.berkahtigaputeri.basicpos.domain.model.QrisStatementBatch
import id.berkahtigaputeri.basicpos.domain.model.QrisStatementEntry
import id.berkahtigaputeri.basicpos.domain.model.QrisStatementReconciliationState
import id.berkahtigaputeri.basicpos.domain.model.QrisStatementSourceType
import id.berkahtigaputeri.basicpos.domain.model.QrisVerificationMethods
import id.berkahtigaputeri.basicpos.domain.model.SaleSummary
import id.berkahtigaputeri.basicpos.domain.repository.PosRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex

enum class QrisReconciliationOperation {
    IDLE,
    SAVING_MANUAL_ENTRY,
    FINDING_CANDIDATES,
    CONFIRMING_RECONCILIATION,
    REFRESHING_HISTORY
}

data class QrisReconciliationUiState(
    val pendingQrisTransactions: List<SaleSummary> = emptyList(),
    val statementBatches: List<QrisStatementBatch> = emptyList(),
    /**
     * Current repository observation exposes unmatched entries. Reconciled statement facts
     * are available through reconciliationHistory; this list is therefore the set of
     * statement entries currently available for matching.
     */
    val statementEntries: List<QrisStatementEntry> = emptyList(),
    val unmatchedStatementEntries: List<QrisStatementEntry> = emptyList(),
    val matchingCandidates: QrisCandidateMatchResult? = null,
    val candidateSearchToleranceMillis: Long? = null,
    val selectedStatementEntry: QrisStatementEntry? = null,
    val selectedCandidate: SaleSummary? = null,
    val validationResult: QrisReconciliationValidationResult? = null,
    val validationWarnings: List<QrisReconciliationWarning> = emptyList(),
    val warnings: List<String> = emptyList(),
    val reconciliationHistory: List<id.berkahtigaputeri.basicpos.domain.model.QrisReconciliation> =
        emptyList(),
    val reconciliationResult: QrisReconciliationResult? = null,
    val operation: QrisReconciliationOperation = QrisReconciliationOperation.IDLE,
    val observationError: String? = null,
    val errorMessage: String? = null,
    val operationSuccessMessage: String? = null
) {
    val isBusy: Boolean
        get() = operation != QrisReconciliationOperation.IDLE
}

/**
 * Orchestrates offline QRIS reconciliation state and user actions.
 *
 * Repository operations own persistence and transactional payment-state changes. Suggestions
 * and local validation in this class never mark a sale paid; only the repository's explicit
 * reconciliation confirmation can do that.
 */
@OptIn(ExperimentalCoroutinesApi::class)
@OptIn(ExperimentalCoroutinesApi::class)
class QrisReconciliationViewModel(
    private val repository: PosRepository,
    private val expectedMerchantInformation: QrisMerchantInformation? = null,
    private val nowProvider: () -> Long = System::currentTimeMillis,
    private val savedStateHandle: SavedStateHandle = SavedStateHandle()
) : ViewModel() {

    private val mutableState = MutableStateFlow(QrisReconciliationUiState())
    val state: StateFlow<QrisReconciliationUiState> = mutableState.asStateFlow()

    private val operationMutex = Mutex()
    private val observationRetryToken = MutableStateFlow(0)
    private var restoredSelectionResolved = false

    init {
        observeReconciliationData()
    }

    private fun observeReconciliationData() {
        viewModelScope.launch {
            observationRetryToken.flatMapLatest {
                combine(
                    repository.observePendingQrisTransactions(),
                    repository.observeQrisStatementBatches(),
                    repository.observeUnmatchedQrisStatementEntries(),
                    repository.observeQrisReconciliationHistory()
                ) { pending, batches, unmatchedEntries, history ->
                    ObservedReconciliationData(
                        pendingTransactions = pending,
                        batches = batches,
                        unmatchedEntries = unmatchedEntries,
                        history = history
                    )
                }.catch { error ->
                    mutableState.update {
                        it.copy(
                            observationError = error.message
                                ?: "Data rekonsiliasi QRIS tidak dapat dimuat. Periksa penyimpanan lokal."
                        )
                    }
                }
            }.collect { observed ->
                val savedEntryId = savedStateHandle.get<Long>(KEY_SELECTED_STATEMENT_ENTRY_ID)
                val restoredEntry = if (!restoredSelectionResolved && savedEntryId != null) {
                    observed.unmatchedEntries.firstOrNull { it.id == savedEntryId }
                } else {
                    null
                }
                mutableState.update { current ->
                    val selectedEntry = when {
                        !restoredSelectionResolved -> restoredEntry
                        current.selectedStatementEntry == null -> null
                        else -> observed.unmatchedEntries.firstOrNull {
                            it.id == current.selectedStatementEntry.id
                        }
                    }
                    current.copy(
                        pendingQrisTransactions = observed.pendingTransactions,
                        statementBatches = observed.batches,
                        statementEntries = observed.unmatchedEntries,
                        unmatchedStatementEntries = observed.unmatchedEntries,
                        reconciliationHistory = observed.history,
                        observationError = null,
                        selectedStatementEntry = selectedEntry,
                        selectedCandidate = if (restoredEntry != null) null else current.selectedCandidate,
                        matchingCandidates = if (restoredEntry != null) null else current.matchingCandidates,
                        validationResult = if (restoredEntry != null) null else current.validationResult,
                        operationSuccessMessage = if (restoredEntry != null) {
                            "Pilihan statement dipulihkan. Cari ulang kandidat transaksi sebelum konfirmasi."
                        } else current.operationSuccessMessage,
                        errorMessage = if (
                            !restoredSelectionResolved && savedEntryId != null && restoredEntry == null
                        ) {
                            "Pilihan statement sebelumnya tidak dipulihkan karena entri tidak lagi tersedia untuk rekonsiliasi."
                        } else current.errorMessage
                    )
                }
                if (!restoredSelectionResolved) {
                    restoredSelectionResolved = true
                    if (savedEntryId != null && restoredEntry == null) {
                        savedStateHandle[KEY_SELECTED_STATEMENT_ENTRY_ID] = null
                    }
                }
            }
        }
    }


    /** Re-subscribes to all persisted reconciliation observations after a database error. */
    fun retryObservations() {
        mutableState.update { it.copy(observationError = null) }
        observationRetryToken.value += 1
    }

    /** Creates a manual statement record only when the request includes explicit attestation. */
    fun createManualStatementEntry(request: QrisManualStatementEntryRequest) {
        executeOperation(QrisReconciliationOperation.SAVING_MANUAL_ENTRY) {
            val entry = repository.createManualQrisStatementEntry(request)
            mutableState.update {
                savedStateHandle[KEY_SELECTED_STATEMENT_ENTRY_ID] = entry.id
                it.copy(
                    selectedStatementEntry = entry,
                    matchingCandidates = null,
                    selectedCandidate = null,
                    validationResult = null,
                    validationWarnings = emptyList(),
                    reconciliationResult = null,
                    operationSuccessMessage =
                        "Catatan statement manual disimpan. Pembayaran POS belum dikonfirmasi."
                )
            }
        }
    }

    /** Gets suggestions for the selected statement entry using the caller-supplied tolerance. */
    fun findMatchingCandidates(maxTimeDifferenceMillis: Long) {
        executeOperation(QrisReconciliationOperation.FINDING_CANDIDATES) {
            require(maxTimeDifferenceMillis >= 0L) {
                "Toleransi waktu pencarian kandidat tidak boleh negatif."
            }
            val entry = mutableState.value.selectedStatementEntry
                ?: throw IllegalStateException("Pilih entri statement QRIS terlebih dahulu.")

            val result = repository.findQrisMatchingCandidates(
                statementEntryId = entry.id,
                maxTimeDifferenceMillis = maxTimeDifferenceMillis
            )
            mutableState.update {
                it.copy(
                    matchingCandidates = result,
                    candidateSearchToleranceMillis = maxTimeDifferenceMillis,
                    selectedCandidate = null,
                    validationResult = null,
                    validationWarnings = emptyList(),
                    warnings = emptyList(),
                    reconciliationResult = null,
                    operationSuccessMessage = if (result.candidates.isEmpty()) {
                        "Tidak ditemukan kandidat transaksi POS yang sesuai."
                    } else {
                        "Kandidat ditemukan. Pilih transaksi POS yang tepat; saran ini bukan konfirmasi pembayaran."
                    }
                )
            }
        }
    }

    /** Selecting a candidate performs local validation but never changes payment status. */
    fun selectCandidate(candidate: SaleSummary) {
        if (mutableState.value.isBusy) return
        val current = mutableState.value
        val entry = current.selectedStatementEntry
        val isCurrentCandidate = current.matchingCandidates
            ?.candidates
            ?.any { it.id == candidate.id } == true

        if (entry == null || !isCurrentCandidate) {
            mutableState.update {
                it.copy(errorMessage = "Kandidat tidak tersedia untuk entri statement yang dipilih.")
            }
            return
        }

        val validation = QrisReconciliationRules.validate(
            providerTransaction = entry.toProviderTransaction(),
            posTransaction = candidate,
            expectedMerchantInformation = expectedMerchantInformation
        )
        mutableState.update {
            it.copy(
                selectedCandidate = candidate,
                validationResult = validation,
                validationWarnings = validation.warnings,
                warnings = validation.warnings.map(QrisReconciliationWarning::displayMessage),
                reconciliationResult = null,
                errorMessage = null,
                operationSuccessMessage =
                    "Kandidat dipilih. Pembayaran tetap menunggu konfirmasi rekonsiliasi."
            )
        }
    }

    /**
     * Re-fetches candidates and revalidates the selected pair immediately before asking the
     * repository to perform its atomic reconciliation transaction.
     */
    fun confirmSelectedReconciliation(reconciledByLabel: String? = null) {
        executeOperation(QrisReconciliationOperation.CONFIRMING_RECONCILIATION) {
            val current = mutableState.value
            val entry = current.selectedStatementEntry
                ?: throw IllegalStateException("Entri statement QRIS belum dipilih.")
            val candidate = current.selectedCandidate
                ?: throw IllegalStateException("Transaksi POS belum dipilih.")
            val tolerance = current.candidateTimeToleranceMillis
                ?: throw IllegalStateException(
                    "Cari kandidat kembali dengan toleransi waktu yang ditentukan."
                )

            val refreshedCandidates = repository.findQrisMatchingCandidates(
                statementEntryId = entry.id,
                maxTimeDifferenceMillis = tolerance
            )
            mutableState.update {
                it.copy(
                    matchingCandidates = refreshedCandidates,
                    selectedCandidate = candidate
                )
            }

            if (refreshedCandidates.candidates.none { it.id == candidate.id }) {
                val failure = QrisReconciliationResult(
                    success = false,
                    message = "Kandidat tidak lagi berstatus menunggu verifikasi. Perbarui pilihan transaksi."
                )
                mutableState.update {
                    it.copy(
                        reconciliationResult = failure,
                        errorMessage = failure.message
                    )
                }
                return@executeOperation
            }

            val validation = QrisReconciliationRules.validate(
                providerTransaction = entry.toProviderTransaction(),
                posTransaction = candidate,
                expectedMerchantInformation = expectedMerchantInformation
            )
            mutableState.update {
                it.copy(
                    validationResult = validation,
                    validationWarnings = validation.warnings,
                    warnings = validation.warnings.map(QrisReconciliationWarning::displayMessage)
                )
            }

            if (!validation.isValid) {
                val failure = QrisReconciliationResult(
                    success = false,
                    violations = validation.violations,
                    warnings = validation.warnings,
                    message = "Validasi QRIS gagal. Periksa kembali data statement dan transaksi POS."
                )
                mutableState.update {
                    it.copy(
                        reconciliationResult = failure,
                        errorMessage = failure.message
                    )
                }
                return@executeOperation
            }

            val batch = mutableState.value.statementBatches
                .firstOrNull { it.id == entry.batchId }
                ?: throw IllegalStateException("Batch statement untuk entri terpilih tidak ditemukan.")

            val verificationMethod = when (batch.sourceType) {
                QrisStatementSourceType.MANUAL ->
                    QrisVerificationMethods.MANUAL_STATEMENT_ENTRY
                QrisStatementSourceType.CSV ->
                    CSV_STATEMENT_REVIEW_METHOD
            }

            val result = repository.confirmQrisReconciliation(
                posTransactionId = candidate.id,
                statementEntryId = entry.id,
                expectedMerchantInformation = expectedMerchantInformation,
                verificationMethod = verificationMethod,
                reconciledAtEpochMillis = nowProvider(),
                reconciledByLabel = reconciledByLabel
            )

            if (result.success) {
                savedStateHandle[KEY_SELECTED_STATEMENT_ENTRY_ID] = null
            }
            mutableState.update {
                it.copy(
                    reconciliationResult = result,
                    errorMessage = if (result.success) null else result.message,
                    operationSuccessMessage = if (result.success) {
                        result.message
                    } else {
                        null
                    },
                    validationWarnings = result.warnings,
                    warnings = result.warnings.map(QrisReconciliationWarning::displayMessage),
                    selectedStatementEntry = if (result.success) null else entry,
                    selectedCandidate = if (result.success) null else candidate,
                    matchingCandidates = if (result.success) null else refreshedCandidates
                )
            }
        }
    }

    /** Refreshes the observable reconciliation history on demand. */
    fun refreshHistory() {
        executeOperation(QrisReconciliationOperation.REFRESHING_HISTORY) {
            val latestHistory = repository.observeQrisReconciliationHistory().first()
            mutableState.update {
                it.copy(
                    reconciliationHistory = latestHistory,
                    operationSuccessMessage = "Riwayat rekonsiliasi berhasil diperbarui."
                )
            }
        }
    }

    fun selectStatementEntry(entry: QrisStatementEntry) {
        if (mutableState.value.isBusy) return
        if (entry.reconciliationState != QrisStatementReconciliationState.UNMATCHED) {
            mutableState.update {
                it.copy(errorMessage = "Hanya entri statement yang belum direkonsiliasi yang dapat dipilih.")
            }
            return
        }
        savedStateHandle[KEY_SELECTED_STATEMENT_ENTRY_ID] = entry.id
        mutableState.update {
            it.copy(
                selectedStatementEntry = entry,
                matchingCandidates = null,
                selectedCandidate = null,
                validationResult = null,
                validationWarnings = emptyList(),
                warnings = emptyList(),
                reconciliationResult = null,
                errorMessage = null,
                operationSuccessMessage = null
            )
        }
    }

    fun clearSelection() {
        if (mutableState.value.isBusy) return
        savedStateHandle[KEY_SELECTED_STATEMENT_ENTRY_ID] = null
        mutableState.update {
            it.copy(
                selectedStatementEntry = null,
                matchingCandidates = null,
                selectedCandidate = null,
                validationResult = null,
                validationWarnings = emptyList(),
                warnings = emptyList(),
                reconciliationResult = null
            )
        }
    }

    fun dismissMessages() {
        mutableState.update {
            it.copy(errorMessage = null, operationSuccessMessage = null)
        }
    }

    private fun executeOperation(
        operation: QrisReconciliationOperation,
        action: suspend () -> Unit
    ) {
        if (!operationMutex.tryLock()) return

        mutableState.update {
            it.copy(
                operation = operation,
                errorMessage = null,
                operationSuccessMessage = null
            )
        }

        viewModelScope.launch {
            try {
                action()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                mutableState.update {
                    it.copy(
                        errorMessage = error.message
                            ?: "Operasi rekonsiliasi QRIS tidak dapat diselesaikan."
                    )
                }
            } finally {
                mutableState.update {
                    it.copy(operation = QrisReconciliationOperation.IDLE)
                }
                operationMutex.unlock()
            }
        }
    }

    private fun QrisStatementEntry.toProviderTransaction() = QrisProviderTransaction(
        providerTransactionReference = providerTransactionReference,
        status = providerTransactionStatus,
        amountRupiah = amountRupiah,
        currency = currency,
        transactionAtEpochMillis = providerTransactionDateEpochMillis,
        merchantInformation = merchantId?.let { merchantId ->
            QrisMerchantInformation(merchantId = merchantId)
        },
        isReversed = providerTransactionStatus == QrisProviderTransactionStatus.REVERSED
    )

    private data class ObservedReconciliationData(
        val pendingTransactions: List<SaleSummary>,
        val batches: List<QrisStatementBatch>,
        val unmatchedEntries: List<QrisStatementEntry>,
        val history: List<id.berkahtigaputeri.basicpos.domain.model.QrisReconciliation>
    )

    class Factory(
        private val repository: PosRepository,
        private val expectedMerchantInformation: QrisMerchantInformation? = null
    ) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T {
            if (modelClass.isAssignableFrom(QrisReconciliationViewModel::class.java)) {
                return QrisReconciliationViewModel(
                    repository = repository,
                    expectedMerchantInformation = expectedMerchantInformation
                ) as T
            }
            throw IllegalArgumentException("Unknown ViewModel class: ${modelClass.name}")
        }

        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(
            modelClass: Class<T>,
            extras: CreationExtras
        ): T {
            if (modelClass.isAssignableFrom(QrisReconciliationViewModel::class.java)) {
                return QrisReconciliationViewModel(
                    repository = repository,
                    expectedMerchantInformation = expectedMerchantInformation,
                    savedStateHandle = extras.createSavedStateHandle()
                ) as T
            }
            throw IllegalArgumentException("Unknown ViewModel class: ${modelClass.name}")
        }
    }

    private companion object {
        const val CSV_STATEMENT_REVIEW_METHOD = "CSV_STATEMENT_REVIEW"
        const val KEY_SELECTED_STATEMENT_ENTRY_ID = "qrisReconciliation.selectedStatementEntryId"
    }
}

/** Candidate search tolerance is retained for the pre-confirmation revalidation. */
private val QrisReconciliationUiState.candidateTimeToleranceMillis: Long?
    get() = candidateSearchToleranceMillis

