package id.berkahtigaputeri.basicpos.ui.profit

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import id.berkahtigaputeri.basicpos.domain.model.SalesPeriodCalculator
import id.berkahtigaputeri.basicpos.domain.model.SalesPeriodType
import id.berkahtigaputeri.basicpos.domain.profit.model.ProfitCalculationStatus
import id.berkahtigaputeri.basicpos.domain.profit.model.ProfitIntelligenceSnapshot
import id.berkahtigaputeri.basicpos.domain.profit.model.ProfitGrowthComparison
import id.berkahtigaputeri.basicpos.domain.profit.model.ProductProfitabilityInsights
import id.berkahtigaputeri.basicpos.domain.profit.model.ProfitPeriod
import id.berkahtigaputeri.basicpos.domain.profit.usecase.ProfitIntelligenceUseCases
import java.util.Calendar
import java.util.TimeZone
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.stateIn

sealed interface ProfitIntelligenceUiState {
    data object Loading : ProfitIntelligenceUiState

    data class Available(
        val snapshot: ProfitIntelligenceSnapshot,
        val comparison: ProfitGrowthComparison? = null,
        val productInsights: ProductProfitabilityInsights = ProductProfitabilityInsights()
    ) : ProfitIntelligenceUiState

    data class Empty(
        val snapshot: ProfitIntelligenceSnapshot,
        val comparison: ProfitGrowthComparison? = null,
        val productInsights: ProductProfitabilityInsights = ProductProfitabilityInsights()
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
    private val timeZoneProvider: () -> TimeZone = TimeZone::getDefault,
    private val periodRefreshSignals: Flow<Long> =
        localMidnightRefreshSignals(nowProvider, timeZoneProvider)
) : ViewModel() {
    private val mutableSelectedPeriod = MutableStateFlow(SalesPeriodType.MONTHLY)
    val selectedPeriod: StateFlow<SalesPeriodType> = mutableSelectedPeriod.asStateFlow()

    val state: StateFlow<ProfitIntelligenceUiState> = combine(
        mutableSelectedPeriod,
        useCases.observeDataChanges(),
        periodRefreshSignals
    ) { periodType, _, _ ->
        // Read the clock at the moment of either a Room invalidation or a midnight tick.
        periodType to nowProvider()
    }.flatMapLatest { (periodType, nowEpochMillis) ->
        // This is the selected current-period summary, not a current-vs-previous comparison.
        // Always include the full current month/week/day through now; comparison cutoffs remain
        // isolated in BuildComparableProfitPeriods.
        val period = ProfitPeriod(
            startInclusiveEpochMillis = SalesPeriodCalculator.startOfPeriod(
                periodType = periodType,
                epochMillis = nowEpochMillis,
                timeZone = timeZoneProvider()
            ),
            endExclusiveEpochMillis = Math.addExact(nowEpochMillis, 1L)
        )

        val timeZone = timeZoneProvider()
        combine(
            useCases.observe(period),
            useCases.getComparableProfitIntelligence(periodType, nowEpochMillis, timeZone)
        ) { snapshot, comparableSnapshot ->
            val profitGrowth = useCases.calculateProfitGrowthComparison(comparableSnapshot)
            val productInsights = useCases.calculateProductProfitabilityInsights(snapshot.products)
            if (snapshot.summary.status == ProfitCalculationStatus.NO_SALES) {
                ProfitIntelligenceUiState.Empty(snapshot, profitGrowth, productInsights)
            } else {
                ProfitIntelligenceUiState.Available(snapshot, profitGrowth, productInsights)
            }
        }
            .catch {
                emit(
                    ProfitIntelligenceUiState.Error(
                        "Profit Intelligence tidak dapat dimuat. Periksa penyimpanan lokal dan coba lagi."
                    )
                )
            }
    }
        .onStart { emit(ProfitIntelligenceUiState.Loading) }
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

/**
 * Rebuilds the active period at each local midnight. Room table invalidations independently
 * trigger immediate re-windowing when sales, returns, or operating expenses are written.
 */
private fun localMidnightRefreshSignals(
    nowProvider: () -> Long,
    timeZoneProvider: () -> TimeZone
): Flow<Long> = flow {
    emit(nowProvider())
    while (currentCoroutineContext().isActive) {
        val now = nowProvider()
        val nextMidnight = Calendar.getInstance(timeZoneProvider()).apply {
            timeInMillis = now
            add(Calendar.DAY_OF_MONTH, 1)
            set(Calendar.HOUR_OF_DAY, 0)
            set(Calendar.MINUTE, 0)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
        }.timeInMillis
        delay((nextMidnight - now).coerceAtLeast(1L))
        emit(nowProvider())
    }
}
