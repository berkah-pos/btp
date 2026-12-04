package id.berkahtigaputeri.basicpos.ui.profit

import androidx.lifecycle.ViewModelStore
import androidx.room.Room
import androidx.room.withTransaction
import androidx.test.platform.app.InstrumentationRegistry
import id.berkahtigaputeri.basicpos.data.local.BerkahPosDatabase
import id.berkahtigaputeri.basicpos.data.local.entity.SalesTransactionEntity
import id.berkahtigaputeri.basicpos.data.local.entity.TransactionItemEntity
import id.berkahtigaputeri.basicpos.data.repository.ProfitIntelligenceRepositoryImpl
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
import java.util.Calendar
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
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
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
            // Loading is transient; it may already have been replaced before this test thread
            // observes StateFlow. Assert the durable state instead.
            withTimeout(5_000L) {
                viewModel.state.first { it is ProfitIntelligenceUiState.Empty }
            }

            val initialPeriods = withTimeout(5_000L) {
                repository.observedPeriods.first { it.isNotEmpty() }
            }
            assertTrue(initialPeriods.contains(
                ProfitPeriod(
                    SalesPeriodCalculator.startOfPeriod(SalesPeriodType.MONTHLY, now, zone),
                    Math.addExact(now, 1L)
                )
            ))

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
            assertTrue(updatedPeriods.contains(
                ProfitPeriod(
                    SalesPeriodCalculator.startOfPeriod(SalesPeriodType.DAILY, now, zone),
                    Math.addExact(now, 1L)
                )
            ))
        } finally {
            collection.cancelAndJoin()
            scope.cancel()
            viewModelStore.clear()
        }
    }

    @Test
    fun databaseSaleAfterInitialCutoffRefreshesWithoutChangingSelectedPeriod() = runBlocking {
        val zone = TimeZone.getTimeZone("Asia/Jakarta")
        val initialNow = Calendar.getInstance(zone).apply {
            clear()
            set(2026, Calendar.DECEMBER, 4, 10, 0, 0)
        }.timeInMillis
        val clock = MutableStateFlow(initialNow)
        val database = Room.inMemoryDatabaseBuilder(
            InstrumentationRegistry.getInstrumentation().targetContext,
            BerkahPosDatabase::class.java
        ).allowMainThreadQueries().build()
        val repository = ProfitIntelligenceRepositoryImpl(
            database = database,
            timeZoneProvider = { zone }
        )
        val viewModel = ProfitIntelligenceViewModel(
            useCases = ProfitIntelligenceUseCases(repository),
            nowProvider = { clock.value },
            timeZoneProvider = { zone },
            periodRefreshSignals = flowOf(initialNow)
        )
        val viewModelStore = ViewModelStore().apply { put("profit", viewModel) }
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
        val collection = scope.launch { viewModel.state.collect() }

        try {
            withTimeout(5_000L) {
                viewModel.state.first { it is ProfitIntelligenceUiState.Empty }
            }

            val saleTimestamp = initialNow + 30_000L
            // Advance the wall clock without emitting a clock refresh. The Room invalidation
            // caused by the committed sale must itself rebuild the query cutoff.
            clock.value = saleTimestamp
            database.withTransaction {
                val transactionId = database.posDao().insertTransaction(
                    SalesTransactionEntity(
                        transactionNumber = "PROFIT-LIVE-REFRESH",
                        createdAtEpochMillis = saleTimestamp,
                        subtotalRupiah = 2_500L,
                        discountRupiah = 0L,
                        taxRupiah = 0L,
                        totalRupiah = 2_500L,
                        paidRupiah = 2_500L,
                        changeRupiah = 0L
                    )
                )
                database.posDao().insertTransactionItems(
                    listOf(
                        TransactionItemEntity(
                            transactionId = transactionId,
                            productNameSnapshot = "Produk uji refresh",
                            unitPriceRupiah = 2_500L,
                            quantity = 1L,
                            lineTotalRupiah = 2_500L,
                            lineDiscountRupiah = 0L,
                            lineCostRupiah = 1_000L
                        )
                    )
                )
            }

            val refreshed = withTimeout(5_000L) {
                viewModel.state.first {
                    it is ProfitIntelligenceUiState.Available &&
                        it.snapshot.summary.netSalesRupiah == 2_500L
                }
            } as ProfitIntelligenceUiState.Available

            assertEquals(SalesPeriodType.MONTHLY, viewModel.selectedPeriod.value)
            assertEquals(
                Math.addExact(saleTimestamp, 1L),
                refreshed.snapshot.period.endExclusiveEpochMillis
            )
            assertEquals(1_000L, refreshed.snapshot.summary.costOfGoodsSoldRupiah)
        } finally {
            collection.cancelAndJoin()
            scope.cancel()
            viewModelStore.clear()
            database.close()
        }
    }

    @Test
    fun localMidnightRefreshMovesDailyPeriodToNewBusinessDate() = runBlocking {
        val zone = TimeZone.getTimeZone("Asia/Jakarta")
        val initialNow = Calendar.getInstance(zone).apply {
            clear()
            set(2026, Calendar.DECEMBER, 4, 23, 59, 59)
        }.timeInMillis
        val nextMidnight = Calendar.getInstance(zone).apply {
            timeInMillis = initialNow
            add(Calendar.DAY_OF_MONTH, 1)
            set(Calendar.HOUR_OF_DAY, 0)
            set(Calendar.MINUTE, 0)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
        }.timeInMillis
        val clock = MutableStateFlow(initialNow)
        val repository = RecordingProfitIntelligenceRepository()
        val viewModel = ProfitIntelligenceViewModel(
            useCases = ProfitIntelligenceUseCases(repository),
            nowProvider = { clock.value },
            timeZoneProvider = { zone },
            periodRefreshSignals = clock
        )
        viewModel.selectPeriod(SalesPeriodType.DAILY)
        val viewModelStore = ViewModelStore().apply { put("profit", viewModel) }
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
        val collection = scope.launch { viewModel.state.collect() }

        try {
            withTimeout(5_000L) {
                repository.observedPeriods.first { periods ->
                    periods.any {
                        it.startInclusiveEpochMillis ==
                            SalesPeriodCalculator.startOfPeriod(
                                SalesPeriodType.DAILY,
                                initialNow,
                                zone
                            )
                    }
                }
            }

            clock.value = nextMidnight
            val refreshedPeriods = withTimeout(5_000L) {
                repository.observedPeriods.first { periods ->
                    periods.any { it.startInclusiveEpochMillis == nextMidnight }
                }
            }
            assertEquals(SalesPeriodType.DAILY, viewModel.selectedPeriod.value)
            assertTrue(refreshedPeriods.any {
                it.startInclusiveEpochMillis == nextMidnight &&
                    it.endExclusiveEpochMillis == Math.addExact(nextMidnight, 1L)
            })
        } finally {
            collection.cancelAndJoin()
            scope.cancel()
            viewModelStore.clear()
        }
    }

    @Test
    fun monthlySummaryUsesFullMonthToDateAfterShortPreviousMonth() = runBlocking {
        val zone = TimeZone.getTimeZone("Asia/Jakarta")
        val now = Calendar.getInstance(zone).apply {
            clear()
            set(2026, Calendar.MARCH, 31, 10, 0, 0)
        }.timeInMillis
        val repository = RecordingProfitIntelligenceRepository()
        val viewModel = ProfitIntelligenceViewModel(
            useCases = ProfitIntelligenceUseCases(repository),
            nowProvider = { now },
            timeZoneProvider = { zone },
            periodRefreshSignals = flowOf(now)
        )
        val viewModelStore = ViewModelStore().apply { put("profit", viewModel) }
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
        val collection = scope.launch { viewModel.state.collect() }

        try {
            val periods = withTimeout(5_000L) {
                repository.observedPeriods.first { it.isNotEmpty() }
            }
            val marchStart = SalesPeriodCalculator.startOfPeriod(
                SalesPeriodType.MONTHLY,
                now,
                zone
            )
            assertTrue(periods.any {
                it.startInclusiveEpochMillis == marchStart &&
                    it.endExclusiveEpochMillis == Math.addExact(now, 1L)
            })
            assertTrue(periods.filter { it.startInclusiveEpochMillis == marchStart }
                .all { it.endExclusiveEpochMillis > Calendar.getInstance(zone).apply {
                clear()
                set(2026, Calendar.MARCH, 29, 0, 0, 0)
            }.timeInMillis })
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
    private val changes = MutableStateFlow(0)

    override fun observeProfitIntelligenceDataChanges(): Flow<Unit> =
        changes.map { Unit }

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
