package id.berkahtigaputeri.basicpos.domain.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.text.SimpleDateFormat
import java.util.Locale
import java.util.TimeZone

class SalesPeriodCalculatorTest {
    private val zone = TimeZone.getTimeZone("Asia/Jakarta")

    private fun at(value: String): Long =
        SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.ROOT).apply {
            timeZone = zone
            isLenient = false
        }.parse(value)!!.time


    private fun atInZone(value: String, timeZone: TimeZone): Long =
        SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.ROOT).apply {
            this.timeZone = timeZone
            isLenient = false
        }.parse(value)!!.time

    private fun atMillis(value: String): Long =
        SimpleDateFormat("yyyy-MM-dd HH:mm:ss.SSS", Locale.ROOT).apply {
            timeZone = zone
            isLenient = false
        }.parse(value)!!.time

    @Test
    fun dailyWindowUsesLocalMidnightAndYesterdayAtTheSameClockTime() {
        val now = at("2026-11-29 17:09")
        val window = SalesPeriodCalculator.buildWindows(
            SalesPeriodType.DAILY, now, historyCount = 1, timeZone = zone
        ).single()
        assertEquals(at("2026-11-29 00:00"), window.periodStartEpochMillis)
        assertEquals(at("2026-11-28 00:00"), window.comparisonStartEpochMillis)
        assertEquals(at("2026-11-28 17:09") + 1L, window.comparisonEndExclusiveEpochMillis)
        assertEquals(now + 1L, window.selectedEndExclusiveEpochMillis)
        assertTrue(window.isComparisonPartial)
        assertTrue(window.isCurrentPeriodIncomplete)
    }

    @Test
    fun dailyMidnightBoundaryKeepsEquivalentExclusiveCutoffs() {
        val now = atMillis("2026-11-29 23:59:59.999")
        val window = SalesPeriodCalculator.buildWindows(
            SalesPeriodType.DAILY, now, historyCount = 1, timeZone = zone
        ).single()
        assertEquals(at("2026-11-30 00:00"), window.selectedEndExclusiveEpochMillis)
        assertEquals(at("2026-11-29 00:00"), window.comparisonEndExclusiveEpochMillis)
    }

    @Test
    fun weeklyPeriodStartsOnMondayAcrossSundayToMondayTransition() {
        val sunday = at("2026-11-29 22:00")
        val monday = at("2026-11-30 09:00")
        assertEquals(at("2026-11-23 00:00"), SalesPeriodCalculator.startOfPeriod(SalesPeriodType.WEEKLY, sunday, zone))
        assertEquals(at("2026-11-30 00:00"), SalesPeriodCalculator.startOfPeriod(SalesPeriodType.WEEKLY, monday, zone))
    }

    @Test
    fun currentWeekComparesTheSameWeekdayAndLocalTime() {
        val now = at("2026-11-25 14:30")
        val window = SalesPeriodCalculator.buildWindows(
            SalesPeriodType.WEEKLY, now, historyCount = 1, timeZone = zone
        ).single()
        assertEquals(at("2026-11-23 00:00"), window.periodStartEpochMillis)
        assertEquals(at("2026-11-16 00:00"), window.comparisonStartEpochMillis)
        assertEquals(at("2026-11-18 14:30") + 1L, window.comparisonEndExclusiveEpochMillis)
        assertTrue(window.isComparisonPartial)
    }

    @Test
    fun monthWithShorterPreviousMonthUsesLastCommonElapsedDay() {
        val now = at("2026-03-31 17:00")
        val window = SalesPeriodCalculator.buildWindows(
            SalesPeriodType.MONTHLY, now, historyCount = 1, timeZone = zone
        ).single()
        assertEquals(at("2026-03-01 00:00"), window.periodStartEpochMillis)
        assertEquals(at("2026-02-01 00:00"), window.comparisonStartEpochMillis)
        assertEquals(at("2026-03-01 00:00"), window.comparisonEndExclusiveEpochMillis)
        assertEquals(at("2026-03-29 00:00"), window.selectedEndExclusiveEpochMillis)
        assertTrue(window.hasCommonElapsedCutoff)
        assertFalse(window.isComparisonPartial)
    }

    @Test
    fun leapYearFebruaryTwentyNineIsComparedAtTheSameDayAndTime() {
        val now = at("2024-03-29 12:15")
        val window = SalesPeriodCalculator.buildWindows(
            SalesPeriodType.MONTHLY, now, historyCount = 1, timeZone = zone
        ).single()
        assertEquals(at("2024-02-29 12:15") + 1L, window.comparisonEndExclusiveEpochMillis)
        assertEquals(now + 1L, window.selectedEndExclusiveEpochMillis)
        assertFalse(window.hasCommonElapsedCutoff)
    }

    @Test
    fun shorterNonLeapFebruaryCapsMarchAtFebruaryTwentyEight() {
        val now = at("2023-03-31 08:00")
        val window = SalesPeriodCalculator.buildWindows(
            SalesPeriodType.MONTHLY, now, historyCount = 1, timeZone = zone
        ).single()
        assertEquals(at("2023-03-01 00:00"), window.comparisonEndExclusiveEpochMillis)
        assertEquals(at("2023-03-29 00:00"), window.selectedEndExclusiveEpochMillis)
        assertTrue(window.hasCommonElapsedCutoff)
    }

    @Test
    fun monthCutoffAtEndOfLastCommonDayDoesNotLoseAWholeCalendarDay() {
        val now = atMillis("2023-03-28 23:59:59.999")
        val window = SalesPeriodCalculator.buildWindows(
            SalesPeriodType.MONTHLY, now, historyCount = 1, timeZone = zone
        ).single()
        assertEquals(at("2023-03-29 00:00"), window.selectedEndExclusiveEpochMillis)
        assertEquals(at("2023-03-01 00:00"), window.comparisonEndExclusiveEpochMillis)
        assertFalse(window.hasCommonElapsedCutoff)
    }

    @Test
    fun twelveMonthlyWindowsIncludeThePrecedingComparisonMonth() {
        val windows = SalesPeriodCalculator.buildWindows(
            SalesPeriodType.MONTHLY, at("2026-11-29 17:00"), timeZone = zone
        )
        assertEquals(12, windows.size)
        assertEquals(at("2025-12-01 00:00"), windows.first().periodStartEpochMillis)
        assertEquals(at("2025-11-01 00:00"), windows.first().comparisonStartEpochMillis)
        assertEquals(at("2026-11-01 00:00"), windows.last().periodStartEpochMillis)
    }

    @Test
    fun localTimezoneIsAppliedToPeriodBoundaryEpochs() {
        val localMidnight = at("2026-11-29 00:00")
        val utcEquivalent = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.ROOT).apply {
            timeZone = TimeZone.getTimeZone("UTC")
        }.parse("2026-11-28 17:00")!!.time
        assertEquals(utcEquivalent, localMidnight)
        assertEquals(localMidnight, SalesPeriodCalculator.startOfPeriod(
            SalesPeriodType.DAILY, at("2026-11-29 10:00"), zone
        ))
    }


    @Test
    fun dailyComparisonUsesEquivalentLocalTimeAcrossSpringForward() {
        val dstZone = TimeZone.getTimeZone("America/New_York")
        val now = atInZone("2024-03-10 12:00", dstZone)
        val window = SalesPeriodCalculator.buildWindows(
            SalesPeriodType.DAILY, now, historyCount = 1, timeZone = dstZone
        ).single()

        assertEquals(atInZone("2024-03-10 00:00", dstZone), window.periodStartEpochMillis)
        assertEquals(atInZone("2024-03-09 12:00", dstZone) + 1L, window.comparisonEndExclusiveEpochMillis)
        assertEquals(now + 1L, window.selectedEndExclusiveEpochMillis)
        assertEquals(23L * 60L * 60L * 1_000L,
            window.selectedEndExclusiveEpochMillis - window.comparisonEndExclusiveEpochMillis)
    }

    @Test
    fun dailyComparisonUsesEquivalentLocalTimeAcrossFallBack() {
        val dstZone = TimeZone.getTimeZone("America/New_York")
        val now = atInZone("2024-11-03 12:00", dstZone)
        val window = SalesPeriodCalculator.buildWindows(
            SalesPeriodType.DAILY, now, historyCount = 1, timeZone = dstZone
        ).single()

        assertEquals(atInZone("2024-11-02 12:00", dstZone) + 1L, window.comparisonEndExclusiveEpochMillis)
        assertEquals(now + 1L, window.selectedEndExclusiveEpochMillis)
        assertEquals(25L * 60L * 60L * 1_000L,
            window.selectedEndExclusiveEpochMillis - window.comparisonEndExclusiveEpochMillis)
    }

    
    @Test
    fun weeklyComparisonPreservesLocalCutoffAcrossSpringForward() {
        val dstZone = TimeZone.getTimeZone("America/New_York")
        val now = atInZone("2024-03-10 12:00", dstZone)
        val window = SalesPeriodCalculator.buildWindows(
            SalesPeriodType.WEEKLY, now, historyCount = 1, timeZone = dstZone
        ).single()

        assertEquals(atInZone("2024-03-04 00:00", dstZone), window.periodStartEpochMillis)
        assertEquals(atInZone("2024-02-26 00:00", dstZone), window.comparisonStartEpochMillis)
        assertEquals(atInZone("2024-03-03 12:00", dstZone) + 1L, window.comparisonEndExclusiveEpochMillis)
        assertEquals(now + 1L, window.selectedEndExclusiveEpochMillis)
        assertEquals(167L * 60L * 60L * 1_000L,
            window.selectedEndExclusiveEpochMillis - window.comparisonEndExclusiveEpochMillis)
        assertTrue(window.isComparisonPartial)
    }

    @Test
    fun weeklyComparisonPreservesLocalCutoffAcrossFallBack() {
        val dstZone = TimeZone.getTimeZone("America/New_York")
        val now = atInZone("2024-11-03 12:00", dstZone)
        val window = SalesPeriodCalculator.buildWindows(
            SalesPeriodType.WEEKLY, now, historyCount = 1, timeZone = dstZone
        ).single()

        assertEquals(atInZone("2024-10-28 00:00", dstZone), window.periodStartEpochMillis)
        assertEquals(atInZone("2024-10-21 00:00", dstZone), window.comparisonStartEpochMillis)
        assertEquals(atInZone("2024-10-27 12:00", dstZone) + 1L, window.comparisonEndExclusiveEpochMillis)
        assertEquals(now + 1L, window.selectedEndExclusiveEpochMillis)
        assertEquals(169L * 60L * 60L * 1_000L,
            window.selectedEndExclusiveEpochMillis - window.comparisonEndExclusiveEpochMillis)
        assertTrue(window.isComparisonPartial)
    }

    @Test
    fun monthlyComparisonPreservesLocalCutoffAcrossSpringForward() {
        val dstZone = TimeZone.getTimeZone("America/New_York")
        val now = atInZone("2024-03-10 12:00", dstZone)
        val window = SalesPeriodCalculator.buildWindows(
            SalesPeriodType.MONTHLY, now, historyCount = 1, timeZone = dstZone
        ).single()

        assertEquals(atInZone("2024-03-01 00:00", dstZone), window.periodStartEpochMillis)
        assertEquals(atInZone("2024-02-01 00:00", dstZone), window.comparisonStartEpochMillis)
        assertEquals(atInZone("2024-02-10 12:00", dstZone) + 1L, window.comparisonEndExclusiveEpochMillis)
        assertEquals(now + 1L, window.selectedEndExclusiveEpochMillis)
        assertEquals(695L * 60L * 60L * 1_000L,
            window.selectedEndExclusiveEpochMillis - window.comparisonEndExclusiveEpochMillis)
        assertTrue(window.isComparisonPartial)
    }
}
