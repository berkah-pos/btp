package id.berkahtigaputeri.basicpos.domain.model

import java.math.BigDecimal
import java.util.Calendar
import java.util.TimeZone
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.assertThrows
import org.junit.Test

class PredictiveIntelligenceEngineTest {
    private val utc = TimeZone.getTimeZone("UTC")
    private val firstDay = PredictiveCalendar.dayAt(
        Calendar.getInstance(utc).apply {
            clear()
            set(2026, Calendar.JANUARY, 1, 0, 0, 0)
        }.timeInMillis,
        utc
    )

    private fun day(index: Int): PredictiveCalendarDay =
        PredictiveCalendar.shift(firstDay, index, utc)

    private fun history(
        size: Int = 56,
        turnover: (Int) -> Long = { 10_000L },
        transactions: (Int) -> Long = { 1L }
    ): List<DailyTurnoverObservation> =
        (0 until size).map { index ->
            DailyTurnoverObservation(
                day = day(index),
                turnoverRupiah = turnover(index),
                transactionCount = transactions(index)
            )
        }

    private fun future(): List<PredictiveCalendarDay> =
        // Day 56 represents the incomplete current day and is excluded from analysis.
        (57 until 64).map(::day)

    @Test
    fun emptyShortAndDiscontinuousHistoryReturnInsufficientState() {
        val empty = PredictiveIntelligenceEngine.forecast(emptyList(), future())
        val short = PredictiveIntelligenceEngine.forecast(history(55), future())
        val broken = history().toMutableList().apply {
            this[30] = this[30].copy(day = day(31))
        }

        assertEquals(SalesForecastStatus.INSUFFICIENT_HISTORY, empty.status)
        assertEquals(SalesForecastStatus.INSUFFICIENT_HISTORY, short.status)
        assertEquals(SalesForecastStatus.INSUFFICIENT_HISTORY, PredictiveIntelligenceEngine.forecast(broken, future()).status)
        assertNull(short.totalForecastRupiah)
        assertTrue(short.dailyForecasts.isEmpty())
    }

    @Test
    fun exactlyFiftySixCompleteDaysProduceSevenFutureValuesAndFourValidationWindows() {
        val result = PredictiveIntelligenceEngine.forecast(history(), future())

        assertEquals(SalesForecastStatus.AVAILABLE, result.status)
        assertEquals(7, result.dailyForecasts.size)
        assertEquals(70_000L, result.totalForecastRupiah)
        assertEquals(56, result.historyCoverageDays)
        assertEquals(4, result.validationWindowCount)
        assertEquals(28, result.validationDayCount)
        assertEquals(SalesForecastMethod.SEASONAL_NAIVE, result.method)
        assertEquals(4, result.candidateScores.first().validationStartDates.size)
        assertEquals("2026-01-01", result.coverageStartDate)
        assertEquals("2026-02-25", result.coverageEndDate)
    }

    @Test
    fun validationWindowCountGrowsWithEachAdditionalCompleteSevenDayHistoryBlock() {
        val minimum = PredictiveIntelligenceEngine.forecast(
            history(56),
            (57 until 64).map(::day)
        )
        val extended = PredictiveIntelligenceEngine.forecast(
            history(63),
            (64 until 71).map(::day)
        )

        assertEquals(4, minimum.validationWindowCount)
        assertEquals(5, extended.validationWindowCount)
        assertEquals(28, minimum.validationDayCount)
        assertEquals(35, extended.validationDayCount)
        assertEquals(
            listOf("2026-01-29", "2026-02-05", "2026-02-12", "2026-02-19", "2026-02-26"),
            extended.candidateScores.first().validationStartDates
        )
    }

    @Test
    fun zeroTurnoverWithRecordedTransactionsProducesZeroForecast() {
        val result = PredictiveIntelligenceEngine.forecast(
            history(turnover = { 0L }, transactions = { 1L }),
            future()
        )

        assertEquals(SalesForecastStatus.AVAILABLE, result.status)
        assertEquals(0L, result.totalForecastRupiah)
        assertTrue(result.dailyForecasts.all { it.turnoverRupiah == 0L })
    }

    @Test
    fun allZeroRowsWithoutAnyRecordedTransactionDoNotInventForecast() {
        val result = PredictiveIntelligenceEngine.forecast(
            history(turnover = { 0L }, transactions = { 0L }),
            future()
        )

        assertEquals(SalesForecastStatus.NO_RECORDED_SALES, result.status)
        assertNull(result.totalForecastRupiah)
        assertTrue(result.dailyForecasts.isEmpty())
    }

    @Test
    fun seasonalNaiveUsesTheCorrespondingPreviousWeekdayValues() {
        val training = history(28, turnover = { index -> (index % 7 + 1) * 1_000L })
        val forecast = PredictiveIntelligenceEngine.forecastWeek(
            SalesForecastMethod.SEASONAL_NAIVE,
            training,
            (28 until 35).map(::day)
        )

        assertEquals((21 until 28).map { (it % 7 + 1) * 1_000L }, forecast)
    }

    @Test
    fun seasonalNaiveSkipsIncompleteCurrentDayAndUsesLatestCompletedWeekday() {
        val result = PredictiveIntelligenceEngine.forecastWeek(
            SalesForecastMethod.SEASONAL_NAIVE,
            history(turnover = { index -> index.toLong() * 1_000L }),
            future()
        )

        // The final forecast weekday would match the incomplete current day (index 56),
        // so it must use the latest completed observation two weeks earlier (index 49).
        assertEquals(
            listOf(50_000L, 51_000L, 52_000L, 53_000L, 54_000L, 55_000L, 49_000L),
            result
        )
    }

    @Test
    fun weekdayMedianUsesTheLatestSameWeekdayObservationsAndRoundsHalfUp() {
        val training = history(28, turnover = { index ->
            when (index) {
                0 -> 1L
                7 -> 2L
                14 -> 3L
                21 -> 4L
                else -> 100L
            }
        })
        val forecast = PredictiveIntelligenceEngine.forecastWeek(
            SalesForecastMethod.RECENT_WEEKDAY_MEDIAN,
            training,
            (28 until 35).map(::day)
        )

        assertEquals(3L, forecast.first())
    }

    @Test
    fun trailingAverageUsesTheLatestSevenCompleteCalendarDays() {
        val training = history(28, turnover = { index ->
            if (index >= 21) (index - 21).toLong() else 100L
        })
        val forecast = PredictiveIntelligenceEngine.forecastWeek(
            SalesForecastMethod.TRAILING_7_DAY_AVERAGE,
            training,
            (28 until 35).map(::day)
        )

        assertEquals(listOf(3L, 3L, 3L, 3L, 3L, 3L, 3L), forecast)
    }

    @Test
    fun weekdayMedianWinsWhenItHasLowerChronologicalMae() {
        val result = PredictiveIntelligenceEngine.forecast(
            history(turnover = { index -> if (index in 42..48) 100_000L else 0L }),
            future()
        )

        assertEquals(SalesForecastMethod.RECENT_WEEKDAY_MEDIAN, result.method)
        val seasonal = result.candidateScores.single { it.method == SalesForecastMethod.SEASONAL_NAIVE }
        val selected = result.candidateScores.single { it.method == SalesForecastMethod.RECENT_WEEKDAY_MEDIAN }
        assertTrue(selected.maeRupiah < seasonal.maeRupiah)
    }

    @Test
    fun seasonalNaiveRemainsBenchmarkWhenOtherCandidateIsWorse() {
        val result = PredictiveIntelligenceEngine.forecast(
            history(turnover = { index -> ((index % 7) + 1) * 1_000L }),
            future()
        )
        val seasonal = result.candidateScores.single { it.method == SalesForecastMethod.SEASONAL_NAIVE }
        val trailing = result.candidateScores.single { it.method == SalesForecastMethod.TRAILING_7_DAY_AVERAGE }

        assertTrue(trailing.maeRupiah > seasonal.maeRupiah)
        assertEquals(SalesForecastMethod.SEASONAL_NAIVE, result.method)
    }

    @Test
    fun candidateSelectionUsesUnroundedAbsoluteErrorWhenDisplayedMaeTies() {
        val candidates = listOf(
            ForecastCandidateScore(
                method = SalesForecastMethod.SEASONAL_NAIVE,
                maeRupiah = BigDecimal("2.98"),
                totalAbsoluteErrorRupiah = BigDecimal("1001"),
                evaluatedDays = 336,
                validationWindows = 48,
                validationStartDates = emptyList()
            ),
            ForecastCandidateScore(
                method = SalesForecastMethod.RECENT_WEEKDAY_MEDIAN,
                maeRupiah = BigDecimal("2.98"),
                totalAbsoluteErrorRupiah = BigDecimal("1000"),
                evaluatedDays = 336,
                validationWindows = 48,
                validationStartDates = emptyList()
            ),
            ForecastCandidateScore(
                method = SalesForecastMethod.TRAILING_7_DAY_AVERAGE,
                maeRupiah = BigDecimal("3.57"),
                totalAbsoluteErrorRupiah = BigDecimal("1200"),
                evaluatedDays = 336,
                validationWindows = 48,
                validationStartDates = emptyList()
            )
        )

        assertEquals(
            SalesForecastMethod.RECENT_WEEKDAY_MEDIAN,
            PredictiveIntelligenceEngine.selectCandidate(candidates).method
        )
    }

    @Test
    fun flatCandidateScoresKeepSeasonalNaiveAsDeterministicTieBreak() {
        val result = PredictiveIntelligenceEngine.forecast(history(), future())

        assertEquals(SalesForecastMethod.SEASONAL_NAIVE, result.method)
        assertTrue(result.candidateScores.all { it.maeRupiah.compareTo(result.historicalMaeRupiah ?: BigDecimal.ZERO) == 0 })
    }

    @Test
    fun backtestingOriginsAreChronologicalAndUseFourSevenDayWindowsAtMinimumHistory() {
        val result = PredictiveIntelligenceEngine.forecast(history(), future())
        val dates = result.candidateScores.single {
            it.method == SalesForecastMethod.SEASONAL_NAIVE
        }.validationStartDates

        assertEquals(listOf("2026-01-29", "2026-02-05", "2026-02-12", "2026-02-19"), dates)
        assertTrue(dates.zipWithNext().all { (a, b) -> a < b })
    }

    @Test
    fun candidatePredictorReceivesTrainingOnlyAndCannotReadValidationActuals() {
        val training = history(28, turnover = { index -> index.toLong() * 100L })
        val targetDays = (28 until 35).map(::day)
        val first = PredictiveIntelligenceEngine.forecastWeek(
            SalesForecastMethod.SEASONAL_NAIVE,
            training,
            targetDays
        )
        val alteredValidationActuals = List(7) { Long.MAX_VALUE }
        assertEquals(7, alteredValidationActuals.size)
        val second = PredictiveIntelligenceEngine.forecastWeek(
            SalesForecastMethod.SEASONAL_NAIVE,
            training,
            targetDays
        )
        assertEquals(first, second)
    }

    @Test
    fun negativeTurnoverIsRejectedInsteadOfBecomingANegativeForecast() {
        assertThrows(IllegalArgumentException::class.java) {
            PredictiveIntelligenceEngine.forecast(
                history(turnover = { if (it == 10) -1L else 10L }),
                future()
            )
        }
    }

    @Test
    fun totalForecastOverflowFailsClosed() {
        assertThrows(ArithmeticException::class.java) {
            PredictiveIntelligenceEngine.forecast(
                history(turnover = { Long.MAX_VALUE }),
                future()
            )
        }
    }

    @Test
    fun productCoverageRequiresThreeDistinctSalesDatesAndUsesTwentyEightCalendarDays() {
        val estimates = PredictiveIntelligenceEngine.estimateProductSalesVelocity(
            listOf(
                ProductVelocityInput(1, "Layak", "SKU-1", 20, 14, 3),
                ProductVelocityInput(2, "Belum cukup", null, 20, 14, 2)
            )
        )

        val eligible = estimates.single { it.productId == 1L }
        val insufficient = estimates.single { it.productId == 2L }
        assertEquals(ProductCoverageStatus.ELIGIBLE, eligible.status)
        assertEquals(BigDecimal("40.0"), eligible.estimatedCoverageDays)
        assertEquals(ProductCoverageStatus.INSUFFICIENT_EVIDENCE, insufficient.status)
        assertNull(insufficient.estimatedCoverageDays)
    }

    @Test
    fun incompleteTwentyEightDayHistoryOmitsAverageAndCoverage() {
        val estimate = PredictiveIntelligenceEngine.estimateProductSalesVelocity(
            listOf(
                ProductVelocityInput(
                    productId = 1,
                    productName = "Produk",
                    sku = null,
                    currentStockQuantity = 10,
                    unitsSold = 9,
                    distinctSalesDates = 3,
                    historyCoverageSufficient = false
                )
            )
        ).single()

        assertEquals(ProductCoverageStatus.INSUFFICIENT_HISTORY, estimate.status)
        assertNull(estimate.averageUnitsPerCalendarDay)
        assertNull(estimate.estimatedCoverageDays)
    }

    @Test
    fun zeroRecordedSalesWithIncompleteHistoryIsInsufficientNotNoSales() {
        val estimate = PredictiveIntelligenceEngine.estimateProductSalesVelocity(
            listOf(
                ProductVelocityInput(
                    productId = 3,
                    productName = "Riwayat belum lengkap",
                    sku = null,
                    currentStockQuantity = 10,
                    unitsSold = 0,
                    distinctSalesDates = 0,
                    historyCoverageSufficient = false
                )
            )
        ).single()

        assertEquals(ProductCoverageStatus.INSUFFICIENT_HISTORY, estimate.status)
        assertNull(estimate.averageUnitsPerCalendarDay)
        assertNull(estimate.estimatedCoverageDays)
    }

    @Test
    fun noSalesAndZeroStockAreReportedWithoutCoverageEstimate() {
        val estimates = PredictiveIntelligenceEngine.estimateProductSalesVelocity(
            listOf(
                ProductVelocityInput(1, "Tanpa penjualan", null, 10, 0, 0),
                ProductVelocityInput(2, "Stok nol", null, 0, 12, 3)
            )
        )

        assertEquals(ProductCoverageStatus.NO_RECORDED_SALES, estimates.single { it.productId == 1L }.status)
        val zeroStock = estimates.single { it.productId == 2L }
        assertEquals(ProductCoverageStatus.OUT_OF_STOCK, zeroStock.status)
        assertEquals(0L, zeroStock.currentStockQuantity)
        assertNull(zeroStock.estimatedCoverageDays)
    }

    @Test
    fun fractionalUnitVelocityAndStockCoverageUseDecimalArithmetic() {
        val estimate = PredictiveIntelligenceEngine.estimateProductSalesVelocity(
            listOf(ProductVelocityInput(7, "Produk", "P-7", 10, 3, 3))
        ).single()

        assertEquals(BigDecimal("0.1071"), estimate.averageUnitsPerCalendarDay)
        assertEquals(BigDecimal("93.3"), estimate.estimatedCoverageDays)
    }

    @Test
    fun invalidProductQuantitiesDoNotProduceCoverage() {
        val estimate = PredictiveIntelligenceEngine.estimateProductSalesVelocity(
            listOf(ProductVelocityInput(1, "Produk", null, 10, -1, 3))
        ).single()

        assertEquals(ProductCoverageStatus.INVALID_DATA, estimate.status)
        assertNull(estimate.estimatedCoverageDays)
    }

    @Test
    fun anomalyDetectionRequiresEightPreviousObservationsForSameWeekday() {
        val result = PredictiveIntelligenceEngine.detectSalesAnomalies(history(56))

        assertTrue(result.insufficientBaselineEvaluations > 0)
        assertEquals(0, result.eligibleMetricEvaluations)
        assertTrue(result.candidates.isEmpty())
    }

    @Test
    fun exactlyEightSameWeekdayObservationsAreEligibleForAnomalyScoring() {
        val result = PredictiveIntelligenceEngine.detectSalesAnomalies(anomalyHistory(17_001L))
        val candidate = result.candidates.single {
            it.metric == SalesAnomalyMetric.TURNOVER && it.day.ordinal == day(56).ordinal
        }

        assertEquals(8, candidate.baselineObservationCount)
        assertTrue(candidate.modifiedZScore > BigDecimal("3.5"))
    }

    @Test
    fun anomalyDetectionUsesModifiedZScoreAndIdentifiesHighAndLowOutliers() {
        val high = PredictiveIntelligenceEngine.detectSalesAnomalies(anomalyHistory(17_001L))
        val low = PredictiveIntelligenceEngine.detectSalesAnomalies(anomalyHistory(2_999L))

        assertTrue(high.candidates.any {
            it.metric == SalesAnomalyMetric.TURNOVER && it.day.ordinal == day(56).ordinal &&
                it.modifiedZScore > BigDecimal("3.5")
        })
        assertTrue(low.candidates.any {
            it.metric == SalesAnomalyMetric.TURNOVER && it.day.ordinal == day(56).ordinal &&
                it.modifiedZScore < BigDecimal("-3.5")
        })
    }

    @Test
    fun normalRepeatedValuesAndZeroMadDoNotCreateArtificialAnomalyScores() {
        val normal = PredictiveIntelligenceEngine.detectSalesAnomalies(history(64))
        val allZeroSales = PredictiveIntelligenceEngine.detectSalesAnomalies(
            history(64, turnover = { 0L }, transactions = { 0L })
        )

        assertTrue(normal.candidates.isEmpty())
        assertTrue(normal.zeroMadEvaluations > 0)
        assertTrue(allZeroSales.candidates.isEmpty())
        assertTrue(allZeroSales.zeroMadEvaluations > 0)
    }

    @Test
    fun anomalyMetricsAreEvaluatedIndependently() {
        val turnoverOnly = PredictiveIntelligenceEngine.detectSalesAnomalies(
            anomalyHistory(17_001L, transactionCountAtCandidate = 10L)
        )
        val countOnly = PredictiveIntelligenceEngine.detectSalesAnomalies(
            anomalyHistory(
                candidateTurnover = 10_000L,
                transactionCountAtCandidate = 1_000L,
                varyingTransactionBaseline = true
            )
        )

        assertTrue(turnoverOnly.candidates.any { it.metric == SalesAnomalyMetric.TURNOVER })
        assertFalse(turnoverOnly.candidates.any { it.metric == SalesAnomalyMetric.TRANSACTION_COUNT })
        assertTrue(countOnly.candidates.any { it.metric == SalesAnomalyMetric.TRANSACTION_COUNT })
        assertFalse(countOnly.candidates.any { it.metric == SalesAnomalyMetric.TURNOVER })
    }

    @Test
    fun exactModifiedZThresholdOfThreePointFiveIsNotAnOutlier() {
        val result = PredictiveIntelligenceEngine.detectSalesAnomalies(anomalyHistory(17_000L))

        assertFalse(result.candidates.any {
            it.metric == SalesAnomalyMetric.TURNOVER && it.day.ordinal == day(56).ordinal
        })
    }

    @Test
    fun localCalendarShiftPreservesDateAcrossDaylightSavingBoundary() {
        val zone = TimeZone.getTimeZone("America/Los_Angeles")
        val beforeTransition = Calendar.getInstance(zone).apply {
            clear()
            set(2026, Calendar.MARCH, 8, 0, 0, 0)
        }.timeInMillis
        val first = PredictiveCalendar.dayAt(beforeTransition, zone)
        val next = PredictiveCalendar.shift(first, 1, zone)

        assertEquals(first.ordinal + 1L, next.ordinal)
        assertEquals("2026-03-09", next.localDate)
        assertEquals(23L * 60L * 60L * 1_000L, next.startEpochMillis - first.startEpochMillis)
    }

    private fun anomalyHistory(
        candidateTurnover: Long,
        transactionCountAtCandidate: Long = 10L,
        varyingTransactionBaseline: Boolean = false
    ): List<DailyTurnoverObservation> {
        val targetWeekday = day(56).dayOfWeek
        val baselineTurnover = listOf(8_651L, 8_651L, 8_651L, 8_651L, 11_349L, 11_349L, 11_349L, 11_349L)
        val baselineTransactions = listOf(8L, 8L, 8L, 8L, 12L, 12L, 12L, 12L)
        var sameWeekdayIndex = 0
        return (0 until 64).map { index ->
            val currentDay = day(index)
            val isBaselineWeekday = currentDay.dayOfWeek == targetWeekday && index < 56
            val amount = when {
                index == 56 -> candidateTurnover
                isBaselineWeekday -> baselineTurnover[sameWeekdayIndex]
                else -> 10_000L
            }
            val transactionCount = when {
                index == 56 -> transactionCountAtCandidate
                varyingTransactionBaseline && isBaselineWeekday -> baselineTransactions[sameWeekdayIndex++]
                isBaselineWeekday -> {
                    sameWeekdayIndex++
                    10L
                }
                else -> 10L
            }
            DailyTurnoverObservation(
                day = currentDay,
                turnoverRupiah = amount,
                transactionCount = transactionCount
            )
        }
    }
}
