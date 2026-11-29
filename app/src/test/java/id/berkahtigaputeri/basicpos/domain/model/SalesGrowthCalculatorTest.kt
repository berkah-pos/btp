package id.berkahtigaputeri.basicpos.domain.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.assertThrows
import org.junit.Test
import java.math.BigDecimal
import java.util.TimeZone

class SalesGrowthCalculatorTest {
    private val zone = TimeZone.getTimeZone("UTC")
    private val window = SalesPeriodWindow(
        periodStartEpochMillis = 1_800_000_000_000L,
        periodEndExclusiveEpochMillis = 1_800_086_400_000L,
        comparisonStartEpochMillis = 1_799_913_600_000L,
        comparisonEndExclusiveEpochMillis = 1_800_000_000_000L,
        selectedEndExclusiveEpochMillis = 1_800_086_400_000L,
        isCurrentPeriodIncomplete = false,
        isComparisonPartial = false,
        hasCommonElapsedCutoff = false
    )

    private fun candle(open: Long, close: Long): SalesGrowthCandle =
        SalesGrowthCalculator.createCandle(
            window = window,
            open = SalesPeriodAggregate(window.comparisonStartEpochMillis, window.comparisonEndExclusiveEpochMillis, open, if (open == 0L) 0 else 10),
            close = SalesPeriodAggregate(window.periodStartEpochMillis, window.selectedEndExclusiveEpochMillis, close, if (close == 0L) 0 else 12)
        )

    @Test
    fun calculatesPositiveGrowthFromPostDiscountSales() {
        val result = candle(10_000_000L, 12_000_000L)
        assertEquals(2_000_000L, result.differenceRupiah)
        assertEquals(BigDecimal("20.0"), result.growthPercentage)
        assertEquals(SalesGrowthComparisonState.POSITIVE, result.comparisonState)
    }

    @Test
    fun calculatesNegativeGrowthWithOneDecimalRounding() {
        val result = candle(12_000_000L, 10_000_000L)
        assertEquals(-2_000_000L, result.differenceRupiah)
        assertEquals(BigDecimal("-16.7"), result.growthPercentage)
        assertEquals(SalesGrowthComparisonState.NEGATIVE, result.comparisonState)
    }

    @Test
    fun calculatesUnchangedPeriodAsZeroPercent() {
        val result = candle(5_000_000L, 5_000_000L)
        assertEquals(BigDecimal("0.0"), result.growthPercentage)
        assertEquals(SalesGrowthComparisonState.UNCHANGED, result.comparisonState)
    }

    @Test
    fun zeroBaselineAndZeroCloseHasNoPercentage() {
        val result = candle(0L, 0L)
        assertNull(result.growthPercentage)
        assertEquals(SalesGrowthComparisonState.ZERO_BASELINE_NO_SALES, result.comparisonState)
    }

    @Test
    fun positiveCloseWithZeroBaselineDoesNotInventOneHundredPercent() {
        val result = candle(0L, 250_000L)
        assertNull(result.growthPercentage)
        assertEquals(SalesGrowthComparisonState.ZERO_BASELINE_WITH_SALES, result.comparisonState)
    }

    @Test
    fun zeroCloseAgainstPositiveBaselineIsMinusOneHundredPercent() {
        val result = candle(250_000L, 0L)
        assertEquals(BigDecimal("-100.0"), result.growthPercentage)
        assertEquals(SalesGrowthComparisonState.NEGATIVE, result.comparisonState)
    }

    @Test
    fun handlesLargeWholeRupiahValuesWithoutFloatingPointArithmetic() {
        val result = candle(Long.MAX_VALUE / 2L, Long.MAX_VALUE)
        assertEquals(BigDecimal("100.0"), result.growthPercentage)
        assertEquals(Long.MAX_VALUE - (Long.MAX_VALUE / 2L), result.differenceRupiah)
    }

    @Test
    fun averageSalesValueExistsOnlyWhenTransactionCountIsPositive() {
        val result = SalesGrowthCalculator.createCandle(
            window = window,
            open = SalesPeriodAggregate(window.comparisonStartEpochMillis, window.comparisonEndExclusiveEpochMillis, 100L, 0L),
            close = SalesPeriodAggregate(window.periodStartEpochMillis, window.selectedEndExclusiveEpochMillis, 101L, 2L)
        )
        assertNull(result.openAverageSalesPerTransactionRupiah)
        assertEquals(BigDecimal("50.50"), result.closeAverageSalesPerTransactionRupiah)
    }

    @Test
    fun aggregateRangeFailsClosedOnLongOverflow() {
        val start = 1_799_971_200_000L
        val end = start + 86_400_000L
        val rows = listOf(
            SalesDailyAggregate("2027-01-15", 0, Long.MAX_VALUE, 1L),
            SalesDailyAggregate("2027-01-15", 1, 1L, 1L)
        )
        assertThrows(ArithmeticException::class.java) {
            SalesGrowthCalculator.aggregateRange(
                dailyAggregates = rows,
                startInclusive = start,
                endExclusive = end,
                onlyBeforeComparisonCutoff = false,
                timeZone = zone
            )
        }
    }

    @Test
    fun salesOnlyInOpenComparisonRemainVisibleAndMakeHistoryAvailable() {
        // UTC midnight: Open and Close must occupy adjacent local calendar dates.
        val start = 1_799_971_200_000L
        val end = start + 86_400_000L
        val window = SalesPeriodWindow(
            periodStartEpochMillis = start,
            periodEndExclusiveEpochMillis = end,
            comparisonStartEpochMillis = start - 86_400_000L,
            comparisonEndExclusiveEpochMillis = start,
            selectedEndExclusiveEpochMillis = end,
            isCurrentPeriodIncomplete = false,
            isComparisonPartial = false,
            hasCommonElapsedCutoff = false
        )
        val priorDate = SalesPeriodCalculator.localDateKey(start - 1L, zone)
        val summary = SalesGrowthCalculator.buildSummary(
            periodType = SalesPeriodType.DAILY,
            windows = listOf(window),
            dailyAggregates = listOf(SalesDailyAggregate(priorDate, 0, 5_000L, 1L)),
            generatedAtEpochMillis = end,
            timeZone = zone
        )
        assertEquals(5_000L, summary.candles.single().openSalesAmountRupiah)
        assertEquals(0L, summary.candles.single().closeSalesAmountRupiah)
        assertTrue(summary.hasRecordedSales)
    }

    @Test
    fun emptyPeriodWindowListRejectsInsufficientComparisonHistory() {
        assertThrows(IllegalArgumentException::class.java) {
            SalesGrowthCalculator.buildSummary(
                periodType = SalesPeriodType.DAILY,
                windows = emptyList(),
                dailyAggregates = emptyList(),
                generatedAtEpochMillis = window.periodStartEpochMillis,
                timeZone = zone
            )
        }
    }

    @Test
    fun emptyAggregatesProduceHonestNoDataSummary() {
        val summary = SalesGrowthCalculator.buildSummary(
            periodType = SalesPeriodType.DAILY,
            windows = listOf(window),
            dailyAggregates = emptyList(),
            generatedAtEpochMillis = window.selectedEndExclusiveEpochMillis,
            timeZone = zone
        )
        assertFalse(summary.hasRecordedSales)
        assertEquals(1, summary.candles.size)
        assertFalse(summary.insight.isSufficient)
        assertTrue(summary.insight.interpretation.contains("Data belum cukup"))
    }
}
