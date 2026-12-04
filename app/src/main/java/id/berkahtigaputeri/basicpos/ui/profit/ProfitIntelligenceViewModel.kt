package id.berkahtigaputeri.basicpos.ui.profit

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import id.berkahtigaputeri.basicpos.domain.model.SalesPeriodCalculator
import id.berkahtigaputeri.basicpos.domain.model.SalesPeriodType
import id.berkahtigaputeri.basicpos.domain.profit.model.ProfitCalculationStatus
import id.berkahtigaputeri.basicpos.domain.profit.model.ProfitIntelligenceSnapshot
import id.berkahtigaputeri.basicpos.domain.profit.model.ProfitPeriod
import id.berkahtigaputeri.basicpos.domain.profit.usecase.ProfitIntelligenceUseCases
import java.util.TimeZone
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.stateIn

sealed interface ProfitIntelligenceUiState {
    data object Loading : ProfitIntelligenceUiState

    data class Available(
        val snapshot: ProfitIntelligenceSnapshot
    ) : ProfitIntelligenceUiState

    data class Empty(
        val snapshot: ProfitIntelligenceSnapshot
    ) : ProfitIntelligenceUiState

    data class Error(
        val message: String
    ) : ProfitIntelligenceUiState
}

/**
 * Coordinates the selected local business period and observes its Room-backed snapshot.
 * All financial calculations remain in the domain use cases.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class ProfitIntelligenceViewModel(
    private val useCases: ProfitIntelligenceUseCases,
    private val nowProvider: () -> Long = System::currentTimeMillis,
    private val timeZoneProvider: () -> TimeZone = TimeZone::getDefault
) : ViewModel() {
    private val mutableSelectedPeriod = MutableStateFlow(SalesPeriodType.MONTHLY)
    val selectedPeriod: StateFlow<SalesPeriodType> = mutableSelectedPeriod.asStateFlow()

    val state: StateFlow<ProfitIntelligenceUiState> = mutableSelectedPeriod
        .flatMapLatest { periodType ->
            val window = SalesPeriodCalculator.buildWindows(
                periodType = periodType,
                nowEpochMillis = nowProvider(),
                historyCount = 1,
                timeZone = timeZoneProvider()
            ).single()
            val period = ProfitPeriod(
                startInclusiveEpochMillis = window.periodStartEpochMillis,
                endExclusiveEpochMillis = window.selectedEndExclusiveEpochMillis
            )

            useCases.observe(period)
                .map<ProfitIntelligenceSnapshot, ProfitIntelligenceUiState> { snapshot ->
                    if (snapshot.summary.status == ProfitCalculationStatus.NO_SALES) {
                        ProfitIntelligenceUiState.Empty(snapshot)
                    } else {
                        ProfitIntelligenceUiState.Available(snapshot)
                    }
                }
                .onStart { emit(ProfitIntelligenceUiState.Loading) }
                .catch {
                    emit(
                        ProfitIntelligenceUiState.Error(
                            "Profit Intelligence tidak dapat dimuat. Periksa penyimpanan lokal dan coba lagi."
                        )
                    )
                }
        }
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5_000),
            initialValue = ProfitIntelligenceUiState.Loading
        )

    fun selectPeriod(periodType: SalesPeriodType) {
        if (mutableSelectedPeriod.value != periodType) {
            mutableSelectedPeriod.value = periodType
        }
    }

    class Factory(
        private val useCases: ProfitIntelligenceUseCases
    ) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T {
            if (modelClass.isAssignableFrom(ProfitIntelligenceViewModel::class.java)) {
                return ProfitIntelligenceViewModel(useCases) as T
            }
            throw IllegalArgumentException("Unknown ViewModel class: ${modelClass.name}")
        }
    }
}
