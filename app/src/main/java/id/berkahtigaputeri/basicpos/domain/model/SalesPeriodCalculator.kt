package id.berkahtigaputeri.basicpos.domain.model

import java.util.Calendar
import java.util.TimeZone

object SalesPeriodCalculator {
    fun buildWindows(
        periodType: SalesPeriodType,
        nowEpochMillis: Long,
        historyCount: Int = periodType.historyCount,
        timeZone: TimeZone = TimeZone.getDefault()
    ): List<SalesPeriodWindow> {
        require(historyCount > 0) { "Jumlah periode riwayat harus lebih dari nol." }

        val currentStart = startOfPeriod(periodType, nowEpochMillis, timeZone)
        val currentEnd = shiftPeriod(currentStart, periodType, 1, timeZone)
        val currentCalendar = calendar(nowEpochMillis, timeZone)
        val previousCurrentStart = shiftPeriod(currentStart, periodType, -1, timeZone)
        val previousMonthDays = if (periodType == SalesPeriodType.MONTHLY) {
            calendar(previousCurrentStart, timeZone).getActualMaximum(Calendar.DAY_OF_MONTH)
        } else {
            0
        }

        return (historyCount - 1 downTo 0).map { periodsAgo ->
            val periodStart = shiftPeriod(currentStart, periodType, -periodsAgo, timeZone)
            val periodEnd = shiftPeriod(periodStart, periodType, 1, timeZone)
            val comparisonStart = shiftPeriod(periodStart, periodType, -1, timeZone)
            val isCurrentPeriod = periodsAgo == 0
            var comparisonEnd = periodStart
            var selectedEnd = periodEnd
            var isComparisonPartial = false
            var hasCommonElapsedCutoff = false

            if (isCurrentPeriod && nowEpochMillis < currentEnd) {
                // The observed transaction at now is included by using an exclusive end of now+1ms.
                // Apply the equivalent +1ms to the shifted comparison cutoff as well.
                selectedEnd = Math.addExact(nowEpochMillis, 1L)
                when (periodType) {
                    SalesPeriodType.DAILY -> {
                        comparisonEnd = Math.addExact(
                            shiftedCalendarDate(nowEpochMillis, Calendar.DAY_OF_MONTH, -1, timeZone),
                            1L
                        )
                        isComparisonPartial = true
                    }
                    SalesPeriodType.WEEKLY -> {
                        comparisonEnd = Math.addExact(
                            shiftedCalendarDate(nowEpochMillis, Calendar.DAY_OF_MONTH, -7, timeZone),
                            1L
                        )
                        isComparisonPartial = true
                    }
                    SalesPeriodType.MONTHLY -> {
                        val currentDayOfMonth = currentCalendar.get(Calendar.DAY_OF_MONTH)
                        if (currentDayOfMonth > previousMonthDays) {
                            // Compare the same number of complete local calendar days in both months.
                            // Calendar.add(MONTH, -1) would roll a missing date and shorten one side.
                            comparisonEnd = shiftedCalendarDate(
                                comparisonStart,
                                Calendar.DAY_OF_MONTH,
                                previousMonthDays,
                                timeZone
                            )
                            selectedEnd = shiftedCalendarDate(
                                periodStart,
                                Calendar.DAY_OF_MONTH,
                                previousMonthDays,
                                timeZone
                            )
                            hasCommonElapsedCutoff = true
                        } else {
                            comparisonEnd = Math.addExact(
                                shiftedCalendarDate(nowEpochMillis, Calendar.MONTH, -1, timeZone),
                                1L
                            )
                            isComparisonPartial = true
                        }
                    }
                }
            }

            SalesPeriodWindow(
                periodStartEpochMillis = periodStart,
                periodEndExclusiveEpochMillis = periodEnd,
                comparisonStartEpochMillis = comparisonStart,
                comparisonEndExclusiveEpochMillis = comparisonEnd,
                selectedEndExclusiveEpochMillis = selectedEnd,
                isCurrentPeriodIncomplete = isCurrentPeriod && nowEpochMillis < currentEnd,
                isComparisonPartial = isComparisonPartial,
                hasCommonElapsedCutoff = hasCommonElapsedCutoff
            )
        }
    }

    fun startOfPeriod(
        periodType: SalesPeriodType,
        epochMillis: Long,
        timeZone: TimeZone = TimeZone.getDefault()
    ): Long {
        val result = calendar(epochMillis, timeZone)
        result.set(Calendar.HOUR_OF_DAY, 0)
        result.set(Calendar.MINUTE, 0)
        result.set(Calendar.SECOND, 0)
        result.set(Calendar.MILLISECOND, 0)
        when (periodType) {
            SalesPeriodType.DAILY -> Unit
            SalesPeriodType.WEEKLY -> {
                val offsetFromMonday = (result.get(Calendar.DAY_OF_WEEK) + 5) % 7
                result.add(Calendar.DAY_OF_MONTH, -offsetFromMonday)
            }
            SalesPeriodType.MONTHLY -> result.set(Calendar.DAY_OF_MONTH, 1)
        }
        return result.timeInMillis
    }

    fun localDateKey(
        epochMillis: Long,
        timeZone: TimeZone = TimeZone.getDefault()
    ): String {
        val result = calendar(epochMillis, timeZone)
        return buildString(10) {
            append(result.get(Calendar.YEAR).toString().padStart(4, '0'))
            append('-')
            append((result.get(Calendar.MONTH) + 1).toString().padStart(2, '0'))
            append('-')
            append(result.get(Calendar.DAY_OF_MONTH).toString().padStart(2, '0'))
        }
    }

    private fun shiftPeriod(
        periodStartEpochMillis: Long,
        periodType: SalesPeriodType,
        amount: Int,
        timeZone: TimeZone
    ): Long {
        val result = calendar(periodStartEpochMillis, timeZone)
        when (periodType) {
            SalesPeriodType.DAILY -> result.add(Calendar.DAY_OF_MONTH, amount)
            SalesPeriodType.WEEKLY -> result.add(Calendar.DAY_OF_MONTH, Math.multiplyExact(amount, 7))
            SalesPeriodType.MONTHLY -> result.add(Calendar.MONTH, amount)
        }
        return result.timeInMillis
    }

    private fun shiftedCalendarDate(
        epochMillis: Long,
        calendarField: Int,
        amount: Int,
        timeZone: TimeZone
    ): Long {
        val result = calendar(epochMillis, timeZone)
        result.add(calendarField, amount)
        return result.timeInMillis
    }

    private fun calendar(epochMillis: Long, timeZone: TimeZone): Calendar =
        Calendar.getInstance(timeZone).apply { timeInMillis = epochMillis }
}
