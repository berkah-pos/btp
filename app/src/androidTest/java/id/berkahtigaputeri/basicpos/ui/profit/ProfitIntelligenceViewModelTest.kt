package id.berkahtigaputeri.basicpos.ui.profit

import androidx.lifecycle.ViewModelStore
import id.berkahtigaputeri.basicpos.domain.model.SalesPeriodCalculator
import id.berkahtigaputeri.basicpos.domain.model.SalesPeriodType
import id.berkahtigaputeri.basicpos.domain.profit.model.HppCoverage
import id.berkahtigaputeri.basicpos.domain.profit.model.HppCoverageStatus
import id.berkahtigaputeri.basicpos.domain.profit.model.ProfitCalculationStatus
import id.berkahtigaputeri.basicpos.domain.profit.model.ProfitExpenseSummary
import id.berkahtigaputeri.basicpos.domain.profit.model.ProfitIntelligenceSnapshot
import id.berkahtigaputeri.basicpos.domain.profit.model.ProfitPeriod
import id.berkahtigaputeri.basicpos.domain.profit.model.ProfitSummary
import id.berkahtigaputeri.basicpos.domain.profit.usecase.ProfitIntelligenceUseCases
import id.berkahtigaputeri.basicpos.domain.repository.ProfitIntelligenceRepository
import java.util.TimeZone
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import androidx.test.ext.junit.runners.AndroidJUnit4

@RunWith(AndroidJUnit4::class)
class ProfitIntelligenceViewModelTest {
    @Test
    fun selectedPeriodRequeriesRepositoryUsingTheExistingLocalPeriodBoundaries() = runBlocking {
        val now = 1_801_234_567_000L
        val zone = TimeZone.getTimeZone("Asia/Jakarta")
        val repository = RecordingProfitIntelligenceRepository()
        val viewModel = ProfitIntelligenceViewModel(
            useCases = ProfitIntelligenceUseCases(repository),
            nowProvider = { now },
            timeZoneProvider = { zone }
        )
        val viewModelStore = ViewModelStore().apply { put("profit", viewModel) }
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
        val collection = scope.launch { viewModel.state.collect() }

        try {
            assertEquals(
                ProfitIntelligenceUiState.Loading,
                viewModel.state.value
            )

            val initialPeriods = withTimeout(5_000L) {
                repository.observedPeriods.first { it.isNotEmpty() }
            }
            val expectedMonthly = SalesPeriodCalculator.buildWindows(
                periodType = SalesPeriodType.MONTHLY,
                nowEpochMillis = now,
                historyCount = 1,
                timeZone = zone
            ).single()
            assertEquals(
                ProfitPeriod(
                    expectedMonthly.periodStartEpochMillis,
                    expectedMonthly.selectedEndExclusiveEpochMillis
                ),
                initialPeriods.last()
            )

            viewModel.selectPeriod(SalesPeriodType.DAILY)
            val updatedPeriods = withTimeout(5_000L) {
                repository.observedPeriods.first { periods ->
                    periods.any { it.startInclusiveEpochMillis == SalesPeriodCalculator.startOfPeriod(
                        SalesPeriodType.DAILY,
                        now,
                        zone
                    ) }
                }
            }
            assertEquals(SalesPeriodType.DAILY, viewModel.selectedPeriod.value)
            assertEquals(
                SalesPeriodCalculator.startOfPeriod(SalesPeriodType.DAILY, now, zone),
                updatedPeriods.last().startInclusiveEpochMillis
            )
        } finally {
            collection.cancelAndJoin()
            scope.cancel()
            viewModelStore.clear()
        }
    }

    @Test
    fun repositoryFailureBecomesAnExplicitErrorState() = runBlocking {
        val viewModel = ProfitIntelligenceViewModel(
            useCases = ProfitIntelligenceUseCases(RecordingProfitIntelligenceRepository(fail = true)),
            nowProvider = { 1_801_234_567_000L },
            timeZoneProvider = { TimeZone.getTimeZone("UTC") }
        )
        val viewModelStore = ViewModelStore().apply { put("profit", viewModel) }

        try {
            val result = withTimeout(5_000L) {
                viewModel.state.first { it is ProfitIntelligenceUiState.Error }
            }
            assertTrue(result is ProfitIntelligenceUiState.Error)
        } finally {
            viewModelStore.clear()
        }
    }
}

private class RecordingProfitIntelligenceRepository(
    private val fail: Boolean = false
) : ProfitIntelligenceRepository {
    val observedPeriods = MutableStateFlow<List<ProfitPeriod>>(emptyList())

    override fun observeProfitIntelligence(period: ProfitPeriod): Flow<ProfitIntelligenceSnapshot> =
        flow {
            if (fail) error("Local database unavailable")
            observedPeriods.value = observedPeriods.value + period
            val coverage = HppCoverage(
                status = HppCoverageStatus.NOT_APPLICABLE,
                coveragePercent = null,
                eligibleNetSalesRupiah = 0L,
                knownHppNetSalesRupiah = 0L,
                knownLineCount = 0,
                unknownLineCount = 0
            )
            emit(
                ProfitIntelligenceSnapshot(
                    period = period,
                    summary = ProfitSummary(
                        status = ProfitCalculationStatus.NO_SALES,
                        netSalesRupiah = 0L,
                        knownCogsRupiah = 0L,
                        costOfGoodsSoldRupiah = null,
                        partialGrossProfitRupiah = null,
                        grossProfitRupiah = null,
                        grossMarginPercent = null,
                        operatingExpenseRupiah = 0L,
                        estimatedOperatingProfitRupiah = null,
                        operatingMarginPercent = null,
                        hppCoverage = coverage,
                        resolvedLines = emptyList()
                    ),
                    products = emptyList(),
                    expenses = ProfitExpenseSummary(
                        totalRupiah = 0L,
                        expenseCount = 0,
                        categories = emptyList()
                    ),
                    trend = emptyList(),
                    unattributedNetSalesRupiah = 0L,
                    unattributedKnownCogsRupiah = 0L
                )
            )
        }
}
