package id.berkahtigaputeri.basicpos.ui.dashboard

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import id.berkahtigaputeri.basicpos.data.preferences.UserPreferencesRepository
import id.berkahtigaputeri.basicpos.domain.model.DashboardSummary
import id.berkahtigaputeri.basicpos.domain.model.SalesGrowthCandle
import id.berkahtigaputeri.basicpos.domain.model.SalesGrowthSummary
import id.berkahtigaputeri.basicpos.domain.model.SalesInsightEngine
import id.berkahtigaputeri.basicpos.domain.model.SalesInsightResult
import id.berkahtigaputeri.basicpos.domain.model.PredictiveIntelligenceSummary
import id.berkahtigaputeri.basicpos.domain.model.SalesPeriodType
import id.berkahtigaputeri.basicpos.domain.repository.PosRepository
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.stateIn

sealed interface SalesGrowthUiState {
    data object Loading : SalesGrowthUiState

    data class Available(
        val summary: SalesGrowthSummary,
        val selectedCandle: SalesGrowthCandle,
        val selectedInsight: SalesInsightResult
    ) : SalesGrowthUiState

    data class Empty(
        val summary: SalesGrowthSummary,
        val selectedCandle: SalesGrowthCandle,
        val selectedInsight: SalesInsightResult
    ) : SalesGrowthUiState

    data class Error(val message: String) : SalesGrowthUiState
}

sealed interface PredictiveIntelligenceUiState {
    data object Loading : PredictiveIntelligenceUiState
    data class Available(val summary: PredictiveIntelligenceSummary) : PredictiveIntelligenceUiState
    data class Error(val message: String) : PredictiveIntelligenceUiState
}

@OptIn(ExperimentalCoroutinesApi::class)
class DashboardViewModel(
    repository: PosRepository,
    preferencesRepository: UserPreferencesRepository
) : ViewModel() {
    private val summaryRetryToken = MutableStateFlow(0)
    private val mutableSummaryError = MutableStateFlow<String?>(null)
    val observationError: StateFlow<String?> = mutableSummaryError.asStateFlow()
    private val predictiveRetryToken = MutableStateFlow(0)

    val summary: StateFlow<DashboardSummary?> = combine(
        preferencesRepository.lowStockThreshold,
        summaryRetryToken
    ) { threshold, _ -> threshold }
        .flatMapLatest { threshold ->
            repository.observeDashboardSummary(threshold)
                .onEach { mutableSummaryError.value = null }
                .catch { error ->
                    mutableSummaryError.value =
                        error.message ?: "Ringkasan usaha tidak dapat dimuat. Periksa penyimpanan lokal."
                }
        }
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5_000),
            initialValue = null
        )

    fun retrySummary() {
        mutableSummaryError.value = null
        summaryRetryToken.value += 1
    }

    val predictiveIntelligence: StateFlow<PredictiveIntelligenceUiState> =
        predictiveRetryToken.flatMapLatest {
            repository.observePredictiveIntelligence()
                .map<PredictiveIntelligenceSummary, PredictiveIntelligenceUiState> {
                    PredictiveIntelligenceUiState.Available(it)
                }
                .onStart { emit(PredictiveIntelligenceUiState.Loading) }
                .catch {
                    emit(
                        PredictiveIntelligenceUiState.Error(
                            "Analisis prediktif tidak dapat dimuat. Periksa penyimpanan lokal dan coba lagi."
                        )
                    )
                }
        }
            .stateIn(
                scope = viewModelScope,
                started = SharingStarted.WhileSubscribed(5_000),
                initialValue = PredictiveIntelligenceUiState.Loading
            )

    fun retryPredictiveIntelligence() {
        predictiveRetryToken.value += 1
    }

    private val selectedPeriod = MutableStateFlow(SalesPeriodType.DAILY)
    val selectedSalesPeriod: StateFlow<SalesPeriodType> = selectedPeriod

    private val selectedCandleStart = MutableStateFlow<Long?>(null)

    private val salesGrowthSource = selectedPeriod.flatMapLatest { period ->
        repository.observeSalesGrowth(period)
            .map { data ->
                val selected = data.candles.lastOrNull()
                    ?: return@map SalesGrowthUiState.Error("Data perbandingan belum tersedia.")
                if (data.hasRecordedSales) {
                    SalesGrowthUiState.Available(
                        data,
                        selected,
                        SalesInsightEngine.analyzeForCandle(selected, data.candles)
                    )
                } else {
                    SalesGrowthUiState.Empty(
                        data,
                        selected,
                        SalesInsightEngine.analyzeForCandle(selected, data.candles)
                    )
                }
            }
            .onStart { emit(SalesGrowthUiState.Loading) }
            .catch { emit(SalesGrowthUiState.Error("Analisis penjualan tidak dapat dimuat. Silakan coba lagi.")) }
    }

    val salesGrowth: StateFlow<SalesGrowthUiState> = combine(
        salesGrowthSource,
        selectedCandleStart
    ) { state, selectedStart ->
        when (state) {
            is SalesGrowthUiState.Available -> {
                val selected = state.summary.candles.firstOrNull {
                    it.periodStartEpochMillis == selectedStart
                } ?: state.summary.candles.last()
                state.copy(
                    selectedCandle = selected,
                    selectedInsight = SalesInsightEngine.analyzeForCandle(selected, state.summary.candles)
                )
            }
            is SalesGrowthUiState.Empty -> {
                val selected = state.summary.candles.firstOrNull {
                    it.periodStartEpochMillis == selectedStart
                } ?: state.summary.candles.last()
                state.copy(
                    selectedCandle = selected,
                    selectedInsight = SalesInsightEngine.analyzeForCandle(selected, state.summary.candles)
                )
            }
            else -> state
        }
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = SalesGrowthUiState.Loading
    )

    fun selectSalesPeriod(periodType: SalesPeriodType) {
        if (selectedPeriod.value != periodType) {
            selectedCandleStart.value = null
            selectedPeriod.value = periodType
        }
    }

    fun selectSalesCandle(periodStartEpochMillis: Long) {
        selectedCandleStart.value = periodStartEpochMillis
    }

    class Factory(
        private val repository: PosRepository,
        private val preferencesRepository: UserPreferencesRepository
    ) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T {
            if (modelClass.isAssignableFrom(DashboardViewModel::class.java)) {
                return DashboardViewModel(repository, preferencesRepository) as T
            }
            throw IllegalArgumentException("Unknown ViewModel class: ${modelClass.name}")
        }
    }
}
