package id.berkahtigaputeri.basicpos.ui.transactions

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import id.berkahtigaputeri.basicpos.domain.model.PaymentMethod
import id.berkahtigaputeri.basicpos.domain.model.PaymentStatus
import id.berkahtigaputeri.basicpos.domain.model.SaleReceipt
import id.berkahtigaputeri.basicpos.domain.model.SaleSummary
import id.berkahtigaputeri.basicpos.domain.model.SalesReturnRequest
import id.berkahtigaputeri.basicpos.domain.repository.PosRepository
import id.berkahtigaputeri.basicpos.domain.repository.TransactionHistoryCounts
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

private const val DEFAULT_HISTORY_PAGE_SIZE = 50

/** One-shot navigation requests emitted by the transaction-history ViewModel. */
sealed interface TransactionsNavigationEvent {
    data object OpenQrisReconciliation : TransactionsNavigationEvent
}

@OptIn(ExperimentalCoroutinesApi::class)
class TransactionsViewModel(
    private val repository: PosRepository
) : ViewModel() {
    private val query = MutableStateFlow("")
    val searchQuery: StateFlow<String> = query.asStateFlow()
    private val visibleTransactionLimit = MutableStateFlow(DEFAULT_HISTORY_PAGE_SIZE)

    /**
     * History is fetched as a bounded, deterministically ordered prefix. Loading another page
     * extends the limit from the beginning, so inserts at the newest edge cannot shift OFFSET
     * boundaries and create duplicates or skipped rows while the screen is open.
     */
    private val observationRetryToken = MutableStateFlow(0)
    private val mutableObservationError = MutableStateFlow<String?>(null)
    val observationError: StateFlow<String?> = mutableObservationError.asStateFlow()

    val transactions: StateFlow<List<SaleSummary>> = combine(
        query,
        visibleTransactionLimit,
        observationRetryToken
    ) { currentQuery, limit, _ -> currentQuery to limit }
        .flatMapLatest { (currentQuery, limit) ->
            repository.observeTransactions(currentQuery, limit)
                .onEach { mutableObservationError.value = null }
                .catch { error ->
                    mutableObservationError.value =
                        error.message ?: "Riwayat transaksi tidak dapat dimuat. Periksa penyimpanan lokal."
                }
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val historyCounts: StateFlow<TransactionHistoryCounts> = combine(
        query,
        observationRetryToken
    ) { currentQuery, _ -> currentQuery }
        .flatMapLatest { currentQuery ->
            repository.observeTransactionHistoryCounts(currentQuery)
                .catch { error ->
                    mutableObservationError.value =
                        error.message ?: "Ringkasan riwayat transaksi tidak dapat dimuat."
                    emit(TransactionHistoryCounts())
                }
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), TransactionHistoryCounts())

    val hasMoreTransactions: StateFlow<Boolean> = combine(
        transactions,
        historyCounts
    ) { loaded, counts -> loaded.size.toLong() < counts.totalCount }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), false)

    fun loadMoreTransactions() {
        if (!hasMoreTransactions.value) return
        val current = visibleTransactionLimit.value
        visibleTransactionLimit.value =
            (current.toLong() + DEFAULT_HISTORY_PAGE_SIZE).coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
    }

    fun retryTransactions() {
        mutableObservationError.value = null
        observationRetryToken.value += 1
    }

    private val navigationEventsChannel =
        Channel<TransactionsNavigationEvent>(Channel.BUFFERED)
    val navigationEvents: Flow<TransactionsNavigationEvent> =
        navigationEventsChannel.receiveAsFlow()

    /** Requests navigation to the secondary Offline QRIS Reconciliation destination. */
    fun openQrisReconciliation() {
        navigationEventsChannel.trySend(
            TransactionsNavigationEvent.OpenQrisReconciliation
        )
    }

    private val mutableReceipt = MutableStateFlow<SaleReceipt?>(null)
    val receipt: StateFlow<SaleReceipt?> = mutableReceipt.asStateFlow()

    private val mutableConfirmingPersonalQrisTransfer = MutableStateFlow(false)
    val isConfirmingPersonalQrisTransfer: StateFlow<Boolean> =
        mutableConfirmingPersonalQrisTransfer.asStateFlow()

    private val mutableMessage = MutableStateFlow<String?>(null)
    val message: StateFlow<String?> = mutableMessage.asStateFlow()

    fun updateQuery(value: String) {
        query.value = value
        visibleTransactionLimit.value = DEFAULT_HISTORY_PAGE_SIZE
    }

    fun dismissMessage() {
        mutableMessage.value = null
    }

    fun closeReceipt() {
        mutableReceipt.value = null
    }

    fun openReceipt(transactionId: Long) {
        viewModelScope.launch {
            try {
                mutableReceipt.value = repository.getTransactionReceipt(transactionId)
                if (mutableReceipt.value == null) {
                    mutableMessage.value = "Rincian transaksi tidak ditemukan."
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                mutableMessage.value = error.message ?: "Rincian transaksi tidak dapat dibuka."
            }
        }
    }

    /**
     * Confirms receipt only after the cashier completes the four explicit account-holder
     * attestations in the screen. The repository and DAO independently revalidate the
     * selected transaction, method, amount, and pending state.
     */
    fun confirmPersonalQrisTransferReceived(
        transactionId: Long,
        expectedTotalRupiah: Long,
        onConfirmed: () -> Unit
    ) {
        if (mutableConfirmingPersonalQrisTransfer.value) return
        mutableConfirmingPersonalQrisTransfer.value = true
        viewModelScope.launch {
            try {
                repository.confirmPersonalQrisTransferReceived(
                    transactionId = transactionId,
                    expectedTotalRupiah = expectedTotalRupiah,
                    confirmedAtEpochMillis = System.currentTimeMillis()
                )
                val updatedReceipt = repository.getTransactionReceipt(transactionId)
                    ?: throw IllegalStateException("Struk transaksi tidak ditemukan setelah konfirmasi.")
                check(
                    updatedReceipt.sale.paymentMethod == PaymentMethod.PERSONAL_QRIS_TRANSFER &&
                        updatedReceipt.sale.paymentStatus == PaymentStatus.PAID
                ) {
                    "Status pembayaran personal QRIS tidak berhasil diperbarui."
                }
                mutableReceipt.value = updatedReceipt
                mutableMessage.value = "Konfirmasi dana diterima berhasil dicatat."
                onConfirmed()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                mutableMessage.value =
                    error.message ?: "Konfirmasi dana diterima tidak dapat disimpan."
            } finally {
                mutableConfirmingPersonalQrisTransfer.value = false
            }
        }
    }

    fun returnItems(request: SalesReturnRequest) {
        viewModelScope.launch {
            try {
                repository.returnSaleItems(request)
                mutableReceipt.value = null
                mutableMessage.value = "Retur berhasil dicatat. Stok dan laporan laba-rugi sudah diperbarui."
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                mutableMessage.value = error.message ?: "Retur tidak dapat dicatat."
            }
        }
    }

    class Factory(
        private val repository: PosRepository
    ) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T {
            if (modelClass.isAssignableFrom(TransactionsViewModel::class.java)) {
                return TransactionsViewModel(repository) as T
            }
            throw IllegalArgumentException("Unknown ViewModel class: ${modelClass.name}")
        }
    }
}
