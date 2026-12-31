package id.berkahtigaputeri.basicpos.ui.finance

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import id.berkahtigaputeri.basicpos.domain.model.OperatingExpense
import id.berkahtigaputeri.basicpos.domain.model.ProfitLossExpenseRow
import id.berkahtigaputeri.basicpos.domain.model.ProfitLossPeriod
import id.berkahtigaputeri.basicpos.domain.model.ProfitLossSummary
import id.berkahtigaputeri.basicpos.domain.model.SalesPeriodCalculator
import id.berkahtigaputeri.basicpos.domain.model.SalesPeriodType
import id.berkahtigaputeri.basicpos.domain.repository.PosRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.TimeZone

@OptIn(ExperimentalCoroutinesApi::class)
class FinanceViewModel(
    private val repository: PosRepository,
    private val nowProvider: () -> Long = System::currentTimeMillis,
    private val timeZoneProvider: () -> TimeZone = TimeZone::getDefault
) : ViewModel() {
    private val mutablePeriod = MutableStateFlow(presetPeriod(SalesPeriodType.MONTHLY))
    val period: StateFlow<ProfitLossPeriod> = mutablePeriod.asStateFlow()

    private val observationRetryToken = MutableStateFlow(0)
    private val mutableSummaryObservationError = MutableStateFlow<String?>(null)
    private val mutableExpensesObservationError = MutableStateFlow<String?>(null)
    val observationError: StateFlow<String?> = combine(
        mutableSummaryObservationError,
        mutableExpensesObservationError
    ) { summaryError, expensesError ->
        summaryError ?: expensesError
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    val summary: StateFlow<ProfitLossSummary?> = combine(
        mutablePeriod,
        observationRetryToken
    ) { selectedPeriod, _ -> selectedPeriod }
        .flatMapLatest { selectedPeriod ->
            repository.observeProfitLoss(selectedPeriod)
                .onEach { mutableSummaryObservationError.value = null }
                .catch { error ->
                    mutableSummaryObservationError.value =
                        error.message ?: "Laporan laba-rugi tidak dapat dimuat. Periksa penyimpanan lokal."
                }
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    val expenses: StateFlow<List<ProfitLossExpenseRow>> = combine(
        mutablePeriod,
        observationRetryToken
    ) { selectedPeriod, _ -> selectedPeriod }
        .flatMapLatest { selectedPeriod ->
            repository.observeOperatingExpenses(selectedPeriod)
                .onEach { mutableExpensesObservationError.value = null }
                .catch { error ->
                    mutableExpensesObservationError.value =
                        error.message ?: "Biaya operasional tidak dapat dimuat. Periksa penyimpanan lokal."
                }
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    private fun refreshObservationsAfterMutation() {
        mutableSummaryObservationError.value = null
        mutableExpensesObservationError.value = null
        observationRetryToken.value += 1
    }

    fun retryObservations() {
        refreshObservationsAfterMutation()
    }
    private val mutableMessage = MutableStateFlow<String?>(null)
    val message: StateFlow<String?> = mutableMessage.asStateFlow()

    private val mutableExpenseMutationInProgress = MutableStateFlow(false)
    val expenseMutationInProgress: StateFlow<Boolean> = mutableExpenseMutationInProgress.asStateFlow()

    fun selectPeriod(type: SalesPeriodType) {
        mutablePeriod.value = presetPeriod(type)
        mutableMessage.value = null
    }

    fun selectCustomPeriod(startDate: String, endDate: String) {
        try {
            val start = parseLocalDate(startDate)
            val endStart = parseLocalDate(endDate)
            require(endStart >= start) { "Tanggal akhir tidak boleh sebelum tanggal awal." }
            val endExclusive = Calendar.getInstance(timeZoneProvider()).apply {
                timeInMillis = endStart
                add(Calendar.DAY_OF_MONTH, 1)
            }.timeInMillis
            mutablePeriod.value = ProfitLossPeriod(
                startInclusiveEpochMillis = start,
                endExclusiveEpochMillis = endExclusive,
                label = "Kustom: $startDate s.d. $endDate"
            )
            mutableMessage.value = null
        } catch (error: Exception) {
            mutableMessage.value = error.message ?: "Rentang tanggal tidak valid. Gunakan format YYYY-MM-DD."
        }
    }

    private fun presetPeriod(type: SalesPeriodType): ProfitLossPeriod {
        val now = nowProvider()
        val window = SalesPeriodCalculator.buildWindows(
            periodType = type,
            nowEpochMillis = now,
            historyCount = 1,
            timeZone = timeZoneProvider()
        ).last()
        val label = when (type) {
            SalesPeriodType.DAILY -> "Hari ini"
            SalesPeriodType.WEEKLY -> "Minggu ini"
            SalesPeriodType.MONTHLY -> "Bulan ini"
        }
        return ProfitLossPeriod(
            startInclusiveEpochMillis = window.periodStartEpochMillis,
            endExclusiveEpochMillis = window.selectedEndExclusiveEpochMillis,
            label = label
        )
    }

    private fun parseLocalDate(value: String): Long {
        require(value.matches(Regex("\\d{4}-\\d{2}-\\d{2}"))) {
            "Format tanggal harus YYYY-MM-DD."
        }
        val format = SimpleDateFormat("yyyy-MM-dd", Locale.ROOT).apply {
            isLenient = false
            timeZone = timeZoneProvider()
        }
        val parsed = format.parse(value)
            ?: throw IllegalArgumentException("Tanggal tidak valid.")
        return Calendar.getInstance(timeZoneProvider()).apply {
            timeInMillis = parsed.time
            set(Calendar.HOUR_OF_DAY, 0)
            set(Calendar.MINUTE, 0)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
        }.timeInMillis
    }

    fun saveExpense(
        expense: OperatingExpense,
        onSuccess: () -> Unit = {},
        onError: (String) -> Unit = {}
    ) {
        if (mutableExpenseMutationInProgress.value) return
        mutableExpenseMutationInProgress.value = true
        viewModelScope.launch {
            try {
                if (expense.id == 0L) {
                    repository.recordOperatingExpense(expense)
                    refreshObservationsAfterMutation()
                    mutableMessage.value = "Biaya operasional berhasil dicatat."
                } else {
                    repository.updateOperatingExpense(expense)
                    refreshObservationsAfterMutation()
                    mutableMessage.value = "Biaya operasional berhasil diperbarui."
                }
                onSuccess()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                val detail = error.message ?: "Biaya tidak dapat disimpan."
                mutableMessage.value = detail
                onError(detail)
            } finally {
                mutableExpenseMutationInProgress.value = false
            }
        }
    }

    fun voidExpense(expenseId: Long) {
        if (mutableExpenseMutationInProgress.value) return
        mutableExpenseMutationInProgress.value = true
        viewModelScope.launch {
            try {
                repository.voidOperatingExpense(expenseId)
                refreshObservationsAfterMutation()
                mutableMessage.value = "Biaya dihapus dari perhitungan; jejak audit tetap disimpan."
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                mutableMessage.value = error.message ?: "Biaya tidak dapat dihapus."
            } finally {
                mutableExpenseMutationInProgress.value = false
            }
        }
    }

    fun dismissMessage() {
        mutableMessage.value = null
    }

    class Factory(private val repository: PosRepository) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T {
            if (modelClass.isAssignableFrom(FinanceViewModel::class.java)) {
                return FinanceViewModel(repository) as T
            }
            throw IllegalArgumentException("Unknown ViewModel class: ${modelClass.name}")
        }
    }
}
