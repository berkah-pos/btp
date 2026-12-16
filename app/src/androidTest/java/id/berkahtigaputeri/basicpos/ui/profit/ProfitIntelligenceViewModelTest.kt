package id.berkahtigaputeri.basicpos.ui.profit

import androidx.lifecycle.ViewModelStore
import androidx.room.Room
import androidx.room.withTransaction
import androidx.test.platform.app.InstrumentationRegistry
import id.berkahtigaputeri.basicpos.data.local.BerkahPosDatabase
import id.berkahtigaputeri.basicpos.data.local.entity.InventoryAdjustmentEntity
import id.berkahtigaputeri.basicpos.data.local.entity.OperatingExpenseEntity
import id.berkahtigaputeri.basicpos.data.local.entity.SalesTransactionEntity
import id.berkahtigaputeri.basicpos.data.local.entity.TransactionItemEntity
import id.berkahtigaputeri.basicpos.data.repository.ProfitIntelligenceRepositoryImpl
import id.berkahtigaputeri.basicpos.domain.model.SalesPeriodCalculator
import id.berkahtigaputeri.basicpos.domain.model.SalesPeriodType
import id.berkahtigaputeri.basicpos.domain.profit.model.HppCoverage
import id.berkahtigaputeri.basicpos.domain.profit.model.HppCoverageStatus
import id.berkahtigaputeri.basicpos.domain.profit.model.InventoryLossFacts
import id.berkahtigaputeri.basicpos.domain.profit.model.ProfitMetricIncompleteReason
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
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import androidx.test.ext.junit.runners.AndroidJUnit4

@RunWith(AndroidJUnit4::class)
class ProfitIntelligenceViewModelTest {
    @Test
    fun databaseObservationFailureCanRecoverAfterExplicitRetry() = runBlocking {
        val repository = RecordingProfitIntelligenceRepository(fail = true)
        val viewModel = ProfitIntelligenceViewModel(
            useCases = ProfitIntelligenceUseCases(repository),
            nowProvider = { 1_801_234_567_000L },
            timeZoneProvider = { TimeZone.getTimeZone("Asia/Jakarta") }
        )
        val viewModelStore = ViewModelStore().apply { put("profit-retry", viewModel) }
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
        val collection = scope.launch { viewModel.state.collect() }

        try {
            val failed = withTimeout(5_000L) {
                viewModel.state.first { it is ProfitIntelligenceUiState.Error }
            }
            assertTrue(failed is ProfitIntelligenceUiState.Error)
            val attemptsBeforeRetry = repository.observationAttempts
            assertTrue(attemptsBeforeRetry > 0)

            repository.fail = false
            viewModel.retryObservation()

            val recovered = withTimeout(5_000L) {
                viewModel.state.first { it is ProfitIntelligenceUiState.Empty }
            }
            assertTrue(recovered is ProfitIntelligenceUiState.Empty)
            assertTrue(
                "An explicit retry must create a fresh repository observation.",
                repository.observationAttempts > attemptsBeforeRetry
            )
        } finally {
            collection.cancelAndJoin()
            scope.cancel()
            viewModelStore.clear()
        }
    }

    @Test
    fun upstreamDatabaseInvalidationFailureCanRecoverAfterRetry() = runBlocking {
        val repository = RecordingProfitIntelligenceRepository(failChanges = true)
        val viewModel = ProfitIntelligenceViewModel(
            useCases = ProfitIntelligenceUseCases(repository),
            nowProvider = { 1_801_234_567_000L },
            timeZoneProvider = { TimeZone.getTimeZone("Asia/Jakarta") }
        )
        val viewModelStore = ViewModelStore().apply { put("profit-invalidation-retry", viewModel) }
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
        val collection = scope.launch { viewModel.state.collect() }

        try {
            val failed = withTimeout(5_000L) {
                viewModel.state.first { it is ProfitIntelligenceUiState.Error }
            }
            assertTrue(failed is ProfitIntelligenceUiState.Error)
            assertEquals(1, repository.changeObservationAttempts)

            repository.failChanges = false
            viewModel.retryObservation()

            val recovered = withTimeout(5_000L) {
                viewModel.state.first { it is ProfitIntelligenceUiState.Empty }
            }
            assertTrue(recovered is ProfitIntelligenceUiState.Empty)
            assertEquals(2, repository.changeObservationAttempts)
        } finally {
            collection.cancelAndJoin()
            scope.cancel()
            viewModelStore.clear()
        }
    }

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

            val expectedInitialPeriod = ProfitPeriod(
                SalesPeriodCalculator.startOfPeriod(SalesPeriodType.MONTHLY, now, zone),
                Math.addExact(now, 1L)
            )
            withTimeout(5_000L) {
                repository.observedPeriods.first { expectedInitialPeriod in it }
            }

            listOf(
                SalesPeriodType.DAILY,
                SalesPeriodType.WEEKLY,
                SalesPeriodType.MONTHLY
            ).forEach { periodType ->
                viewModel.selectPeriod(periodType)
                val expectedUpdatedPeriod = ProfitPeriod(
                    SalesPeriodCalculator.startOfPeriod(periodType, now, zone),
                    Math.addExact(now, 1L)
                )
                withTimeout(5_000L) {
                    repository.observedPeriods.first { expectedUpdatedPeriod in it }
                }
                assertEquals(periodType, viewModel.selectedPeriod.value)
            }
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
    fun persistedLossAndSecondRepositoryEmissionRefreshActivePeriodAndKnownAmount() = runBlocking {
        val zone = TimeZone.getTimeZone("Asia/Jakarta")
        val initialNow = Calendar.getInstance(zone).apply {
            clear()
            set(2026, Calendar.DECEMBER, 4, 10, 0, 0)
        }.timeInMillis
        val fixture = RoomBackedProfitIntelligenceFixture(initialNow, zone)

        try {
            val initial = fixture.awaitState { it is ProfitIntelligenceUiState.Empty }
                as ProfitIntelligenceSnapshotState
            assertTrue(initial.isNoSales)
            assertFalse(initial.hasRecordedDeductions)

            val firstLossTimestamp = initialNow + 30_000L
            fixture.advanceClock(firstLossTimestamp)
            fixture.insertLoss(
                timestamp = firstLossTimestamp,
                financialLossRupiah = 1_250L,
                quantity = 1L
            )

            val firstEmission = fixture.awaitSnapshotState {
                it.inventoryLossFacts?.inventoryLossRupiah == 1_250L
            }
            assertTrue(firstEmission is ProfitIntelligenceUiState.Available)
            assertTrue(firstEmission.isNoSales)
            assertTrue(firstEmission.isInventoryLossComplete)
            assertEquals(1L, firstEmission.inventoryLossFacts?.knownInventoryLossRecordCount)
            assertEquals(
                Math.addExact(firstLossTimestamp, 1L),
                firstEmission.snapshot.period.endExclusiveEpochMillis
            )

            // A second persisted LOSS row must produce a new repository emission on the
            // already-active screen, not require navigation or period reselection.
            val secondLossTimestamp = firstLossTimestamp + 30_000L
            fixture.advanceClock(secondLossTimestamp)
            fixture.insertLoss(
                timestamp = secondLossTimestamp,
                financialLossRupiah = 750L,
                quantity = 2L
            )

            val secondEmission = fixture.awaitSnapshotState {
                it.inventoryLossFacts?.inventoryLossRupiah == 2_000L
            }
            assertEquals(2_000L, secondEmission.inventoryLossFacts?.inventoryLossRupiah)
            assertEquals(2L, secondEmission.inventoryLossFacts?.knownInventoryLossRecordCount)
            assertEquals(
                Math.addExact(secondLossTimestamp, 1L),
                secondEmission.snapshot.period.endExclusiveEpochMillis
            )
            assertTrue(secondEmission.hasRecordedDeductions)
            assertEquals(SalesPeriodType.MONTHLY, fixture.viewModel.selectedPeriod.value)
        } finally {
            fixture.close()
        }
    }

    @Test
    fun unknownLossQuantityChangesCompletenessAndWithholdsEstimatedOperatingProfit() = runBlocking {
        val zone = TimeZone.getTimeZone("Asia/Jakarta")
        val initialNow = Calendar.getInstance(zone).apply {
            clear()
            set(2026, Calendar.DECEMBER, 4, 10, 0, 0)
        }.timeInMillis
        val fixture = RoomBackedProfitIntelligenceFixture(initialNow, zone)

        try {
            fixture.awaitState { it is ProfitIntelligenceUiState.Empty }
            val knownTimestamp = initialNow + 10_000L
            fixture.advanceClock(knownTimestamp)
            fixture.insertLoss(knownTimestamp, financialLossRupiah = 500L, quantity = 1L)
            val completeState = fixture.awaitSnapshotState {
                it.inventoryLossFacts?.inventoryLossRupiah == 500L
            }
            assertTrue(completeState.isInventoryLossComplete)

            val unknownTimestamp = knownTimestamp + 20_000L
            fixture.advanceClock(unknownTimestamp)
            fixture.insertLoss(unknownTimestamp, financialLossRupiah = null, quantity = 3L)

            val incompleteState = fixture.awaitSnapshotState {
                it.unknownInventoryLossQuantity == 3L
            }
            assertTrue(incompleteState is ProfitIntelligenceUiState.Available)
            assertTrue(incompleteState.isNoSales)
            assertFalse(incompleteState.isInventoryLossComplete)
            assertEquals(
                ProfitMetricIncompleteReason.INVENTORY_LOSS_DATA_INCOMPLETE,
                incompleteState.inventoryLossIncompleteReason
            )
            assertEquals(500L, incompleteState.inventoryLossFacts?.inventoryLossRupiah)
            assertEquals(3L, incompleteState.unknownInventoryLossQuantity)
            assertNull(incompleteState.snapshot.summary.estimatedOperatingProfitRupiah)
            assertNull(incompleteState.snapshot.summary.operatingMarginPercent)
            assertTrue(incompleteState.hasRecordedDeductions)
        } finally {
            fixture.close()
        }
    }

    @Test
    fun explicitZeroLossRemainsCompleteAndIsNotMistakenForNoLossRecord() = runBlocking {
        val zone = TimeZone.getTimeZone("Asia/Jakarta")
        val initialNow = Calendar.getInstance(zone).apply {
            clear()
            set(2026, Calendar.DECEMBER, 4, 10, 0, 0)
        }.timeInMillis
        val fixture = RoomBackedProfitIntelligenceFixture(initialNow, zone)

        try {
            fixture.awaitState { it is ProfitIntelligenceUiState.Empty }
            val lossTimestamp = initialNow + 15_000L
            fixture.advanceClock(lossTimestamp)
            fixture.insertLoss(lossTimestamp, financialLossRupiah = 0L, quantity = 1L)

            val state = fixture.awaitSnapshotState {
                it.inventoryLossFacts?.knownInventoryLossRecordCount == 1L
            }
            assertTrue(state is ProfitIntelligenceUiState.Available)
            assertTrue(state.isNoSales)
            assertTrue(state.hasRecordedDeductions)
            assertTrue(state.isInventoryLossComplete)
            assertNull(state.inventoryLossIncompleteReason)
            assertEquals(0L, state.inventoryLossFacts?.inventoryLossRupiah)
            assertEquals(1L, state.inventoryLossFacts?.knownInventoryLossRecordCount)
            assertEquals(0L, state.snapshot.summary.estimatedOperatingProfitRupiah)
            assertNull(state.snapshot.summary.grossMarginPercent)
            assertNull(state.snapshot.summary.operatingMarginPercent)
        } finally {
            fixture.close()
        }
    }

    @Test
    fun noSalesWithExpensesAndInventoryLossKeepsDeductionsAndQualifiedResultVisibleInState() = runBlocking {
        val zone = TimeZone.getTimeZone("Asia/Jakarta")
        val initialNow = Calendar.getInstance(zone).apply {
            clear()
            set(2026, Calendar.DECEMBER, 4, 10, 0, 0)
        }.timeInMillis
        val fixture = RoomBackedProfitIntelligenceFixture(initialNow, zone)

        try {
            fixture.awaitState { it is ProfitIntelligenceUiState.Empty }
            val activityTimestamp = initialNow + 20_000L
            fixture.advanceClock(activityTimestamp)
            fixture.insertExpense(activityTimestamp, amountRupiah = 2_500L)
            fixture.insertLoss(
                activityTimestamp,
                financialLossRupiah = 1_250L,
                quantity = 1L
            )

            val state = fixture.awaitSnapshotState {
                it.snapshot.expenses.totalRupiah == 2_500L &&
                    it.inventoryLossFacts?.inventoryLossRupiah == 1_250L
            }
            // The ViewModel keeps recorded no-sales deductions in a data-bearing Available
            // state while preserving isNoSales on that immutable state.
            assertTrue(state is ProfitIntelligenceUiState.Available)
            assertTrue(state.isNoSales)
            assertTrue(state.hasRecordedDeductions)
            assertEquals(ProfitCalculationStatus.NO_SALES, state.snapshot.summary.status)
            assertEquals(2_500L, state.snapshot.summary.operatingExpenseRupiah)
            assertEquals(2_500L, state.snapshot.expenses.totalRupiah)
            assertEquals(1_250L, state.inventoryLossFacts?.inventoryLossRupiah)
            assertTrue(state.isInventoryLossComplete)
            assertEquals(-3_750L, state.snapshot.summary.estimatedOperatingProfitRupiah)
            assertNull(state.snapshot.summary.grossProfitRupiah)
            assertNull(state.snapshot.summary.grossMarginPercent)
            assertNull(state.snapshot.summary.operatingMarginPercent)
        } finally {
            fixture.close()
        }
    }

    @Test
    fun noSalesWithoutRecordedDeductionsRetainsTheExistingEmptyPresentation() = runBlocking {
        val zone = TimeZone.getTimeZone("Asia/Jakarta")
        val initialNow = Calendar.getInstance(zone).apply {
            clear()
            set(2026, Calendar.DECEMBER, 4, 10, 0, 0)
        }.timeInMillis
        val fixture = RoomBackedProfitIntelligenceFixture(initialNow, zone)

        try {
            val state = fixture.awaitState { it is ProfitIntelligenceUiState.Empty }
                as ProfitIntelligenceSnapshotState
            assertTrue(state is ProfitIntelligenceUiState.Empty)
            assertTrue(state.isNoSales)
            assertFalse(state.hasRecordedDeductions)
            assertTrue(state.isInventoryLossComplete)
            assertNull(state.inventoryLossIncompleteReason)
            assertEquals(InventoryLossFacts(0L, 0L, 0L), state.inventoryLossFacts)
            assertEquals(0L, state.snapshot.summary.estimatedOperatingProfitRupiah)
            assertNull(state.snapshot.summary.grossMarginPercent)
            assertNull(state.snapshot.summary.operatingMarginPercent)
        } finally {
            fixture.close()
        }
    }

    @Test
    fun missingLossFactsDoNotCollapseNoSalesIntoEmptyState() = runBlocking {
        val repository = RecordingProfitIntelligenceRepository(inventoryLossFacts = null)
        val viewModel = ProfitIntelligenceViewModel(
            useCases = ProfitIntelligenceUseCases(repository),
            nowProvider = { 1_801_234_567_000L },
            timeZoneProvider = { TimeZone.getTimeZone("Asia/Jakarta") },
            periodRefreshSignals = flowOf(1_801_234_567_000L)
        )
        val viewModelStore = ViewModelStore().apply { put("profit", viewModel) }

        try {
            val state = withTimeout(5_000L) {
                viewModel.state.first { it is ProfitIntelligenceSnapshotState }
            } as ProfitIntelligenceSnapshotState

            assertTrue(state is ProfitIntelligenceUiState.Available)
            assertTrue(state.isNoSales)
            assertFalse(state.hasRecordedDeductions)
            assertFalse(state.isInventoryLossComplete)
            assertEquals(
                ProfitMetricIncompleteReason.INVENTORY_LOSS_DATA_INCOMPLETE,
                state.inventoryLossIncompleteReason
            )
            assertNull(state.unknownInventoryLossQuantity)
            assertNull(state.snapshot.summary.estimatedOperatingProfitRupiah)
        } finally {
            viewModelStore.clear()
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

private class RoomBackedProfitIntelligenceFixture(
    initialNow: Long,
    private val timeZone: TimeZone
) {
    val clock = MutableStateFlow(initialNow)
    val database = Room.inMemoryDatabaseBuilder(
        InstrumentationRegistry.getInstrumentation().targetContext,
        BerkahPosDatabase::class.java
    ).allowMainThreadQueries().build()
    val viewModel = ProfitIntelligenceViewModel(
        useCases = ProfitIntelligenceUseCases(
            ProfitIntelligenceRepositoryImpl(database) { timeZone }
        ),
        nowProvider = { clock.value },
        timeZoneProvider = { timeZone },
        // Repository invalidation is responsible for moving the end-exclusive cutoff in these tests.
        periodRefreshSignals = flowOf(initialNow)
    )
    private val viewModelStore = ViewModelStore().apply { put("profit", viewModel) }
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val collection = scope.launch { viewModel.state.collect() }

    fun advanceClock(epochMillis: Long) {
        clock.value = epochMillis
    }

    suspend fun insertLoss(
        timestamp: Long,
        financialLossRupiah: Long?,
        quantity: Long
    ) {
        database.posDao().insertInventoryAdjustment(
            InventoryAdjustmentEntity(
                productId = null,
                productNameSnapshot = "Produk uji kerugian",
                adjustmentType = "LOSS",
                quantity = quantity,
                inventoryValueChangeRupiah = financialLossRupiah?.let { -it },
                financialLossRupiah = financialLossRupiah,
                note = "Pengujian Profit Intelligence",
                createdAtEpochMillis = timestamp
            )
        )
    }

    suspend fun insertExpense(timestamp: Long, amountRupiah: Long) {
        database.posDao().insertOperatingExpense(
            OperatingExpenseEntity(
                category = "SEWA",
                description = "Biaya uji tanpa penjualan",
                amountRupiah = amountRupiah,
                incurredAtEpochMillis = timestamp,
                isVoided = false,
                createdAtEpochMillis = timestamp,
                updatedAtEpochMillis = timestamp
            )
        )
    }

    suspend fun awaitState(
        predicate: (ProfitIntelligenceUiState) -> Boolean
    ): ProfitIntelligenceUiState = withTimeout(5_000L) {
        viewModel.state.first(predicate)
    }

    suspend fun awaitSnapshotState(
        predicate: (ProfitIntelligenceSnapshotState) -> Boolean
    ): ProfitIntelligenceSnapshotState = withTimeout(5_000L) {
        viewModel.state.first { state ->
            state is ProfitIntelligenceSnapshotState && predicate(state)
        } as ProfitIntelligenceSnapshotState
    }

    suspend fun close() {
        collection.cancelAndJoin()
        scope.cancel()
        viewModelStore.clear()
        database.close()
    }
}

private class RecordingProfitIntelligenceRepository(
    var fail: Boolean = false,
    var failChanges: Boolean = false,
    private val inventoryLossFacts: InventoryLossFacts? = InventoryLossFacts(0L, 0L, 0L)
) : ProfitIntelligenceRepository {
    val observedPeriods = MutableStateFlow<List<ProfitPeriod>>(emptyList())
    var observationAttempts: Int = 0
    var changeObservationAttempts: Int = 0
    private val changes = MutableStateFlow(0)

    override fun observeProfitIntelligenceDataChanges(): Flow<Unit> = flow {
        changeObservationAttempts += 1
        if (failChanges) error("Room invalidation observer unavailable")
        changes.collect { emit(Unit) }
    }

    override fun observeProfitIntelligence(period: ProfitPeriod): Flow<ProfitIntelligenceSnapshot> =
        flow {
            observationAttempts += 1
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
                        estimatedOperatingProfitRupiah = inventoryLossFacts
                            ?.takeIf { it.isComplete }?.let { 0L },
                        operatingMarginPercent = null,
                        hppCoverage = coverage,
                        resolvedLines = emptyList(),
                        inventoryLossFacts = inventoryLossFacts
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
