package id.berkahtigaputeri.basicpos.ui.profit

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import id.berkahtigaputeri.basicpos.domain.model.SalesPeriodCalculator
import id.berkahtigaputeri.basicpos.domain.model.SalesPeriodType
import id.berkahtigaputeri.basicpos.domain.profit.model.ProfitCalculationStatus
import id.berkahtigaputeri.basicpos.domain.profit.model.InventoryLossFacts
import id.berkahtigaputeri.basicpos.domain.profit.model.ProfitMetricIncompleteReason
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

/**
 * Read-only data exposed to the Profit Intelligence presentation.
 *
 * Financial values and completeness remain domain-owned. This interface only forwards the
 * persisted loss facts and derives presentation flags from the immutable snapshot; it does not
 * calculate or substitute financial amounts.
 */
interface ProfitIntelligenceSnapshotState {
    val snapshot: ProfitIntelligenceSnapshot
    val comparison: ProfitGrowthComparison?
    val productInsights: ProductProfitabilityInsights

    /** Null means the data source did not supply loss facts; it is not a known zero. */
    val inventoryLossFacts: InventoryLossFacts?
        get() = snapshot.summary.inventoryLossFacts

    /** Explicit zero loss is complete; absent facts are not considered complete. */
    val isInventoryLossComplete: Boolean
        get() = inventoryLossFacts?.isComplete == true

    /** The loss-specific reason is kept independent from HPP completeness. */
    val inventoryLossIncompleteReason: ProfitMetricIncompleteReason?
        get() = if (isInventoryLossComplete) {
            null
        } else {
            ProfitMetricIncompleteReason.INVENTORY_LOSS_DATA_INCOMPLETE
        }

    /** Null means loss facts were not supplied; zero means no unknown loss quantity. */
    val unknownInventoryLossQuantity: Long?
        get() = inventoryLossFacts?.unknownInventoryLossQuantity

    val isNoSales: Boolean
        get() = snapshot.summary.status == ProfitCalculationStatus.NO_SALES

    /** Recorded expenses and every persisted LOSS row (including explicit zero) count as activity. */
    val hasRecordedDeductions: Boolean
        get() = snapshot.hasRecordedDeductions()
}

sealed interface ProfitIntelligenceUiState {
    data object Loading : ProfitIntelligenceUiState

    data class Available(
        override val snapshot: ProfitIntelligenceSnapshot,
        override val comparison: ProfitGrowthComparison? = null,
        override val productInsights: ProductProfitabilityInsights = ProductProfitabilityInsights()
    ) : ProfitIntelligenceUiState, ProfitIntelligenceSnapshotState

    data class Empty(
        override val snapshot: ProfitIntelligenceSnapshot,
        override val comparison: ProfitGrowthComparison? = null,
        override val productInsights: ProductProfitabilityInsights = ProductProfitabilityInsights()
    ) : ProfitIntelligenceUiState, ProfitIntelligenceSnapshotState

    data class Error(
        val message: String
    ) : ProfitIntelligenceUiState
}

/**
 * Identifies whether the persisted period has recorded deductions without recomputing any
 * financial value. Explicit zero LOSS rows still count as activity through their record count.
 */
private fun ProfitIntelligenceSnapshot.hasRecordedDeductions(): Boolean {
    val lossFacts = summary.inventoryLossFacts
    return summary.operatingExpenseRupiah > 0L ||
        expenses.expenseCount > 0 ||
        lossFacts?.let {
            it.inventoryLossRupiah > 0L ||
                it.knownInventoryLossRecordCount > 0L ||
                it.unknownInventoryLossQuantity > 0L
        } == true
}

/**
 * Empty is safe only when expenses and all loss facts are present and explicitly zero.
 * Missing loss facts are unknown, so they must remain in a data-bearing state.
 */
private fun ProfitIntelligenceSnapshot.hasNoRecordedDeductions(): Boolean {
    val lossFacts = summary.inventoryLossFacts ?: return false
    return lossFacts.isComplete && !hasRecordedDeductions()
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
    private val observationRetryToken = MutableStateFlow(0)

    val state: StateFlow<ProfitIntelligenceUiState> = observationRetryToken
        .flatMapLatest {
            combine(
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
                val timeZone = timeZoneProvider()
                val period = ProfitPeriod(
                    startInclusiveEpochMillis = SalesPeriodCalculator.startOfPeriod(
                        periodType = periodType,
                        epochMillis = nowEpochMillis,
                        timeZone = timeZone
                    ),
                    endExclusiveEpochMillis = Math.addExact(nowEpochMillis, 1L)
                )
                combine(
                    useCases.observe(period),
                    useCases.getComparableProfitIntelligence(periodType, nowEpochMillis, timeZone)
                ) { snapshot, comparableSnapshot ->
                    val profitGrowth =
                        useCases.calculateProfitGrowthComparison(comparableSnapshot)
                    val productInsights =
                        useCases.calculateProductProfitabilityInsights(snapshot.products)
                    // Widen the branch result to the sealed UI-state contract. Without this explicit
                    // declaration Kotlin infers the intersection shared only by Available and Empty,
                    // preventing catch/onStart from emitting Error and Loading.
                    val uiState: ProfitIntelligenceUiState =
                        if (
                            snapshot.summary.status == ProfitCalculationStatus.NO_SALES &&
                            snapshot.hasNoRecordedDeductions()
                        ) {
                            ProfitIntelligenceUiState.Empty(snapshot, profitGrowth, productInsights)
                        } else {
                            // A no-sales period can still contain real operating deductions. Keep that
                            // period data-bearing and expose isNoSales through the immutable state contract.
                            ProfitIntelligenceUiState.Available(snapshot, profitGrowth, productInsights)
                        }
                    uiState
                }
            }.catch {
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

    /** Re-subscribes to the Room-backed observation after an explicit user retry. */
    fun retryObservation() {
        observationRetryToken.value += 1
    }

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
 * trigger immediate re-windowing when sales, returns, operating expenses, or inventory
 * adjustments (including LOSS records) are written.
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
