package id.berkahtigaputeri.basicpos.domain.profit

import id.berkahtigaputeri.basicpos.domain.model.SalesPeriodCalculator
import id.berkahtigaputeri.basicpos.domain.model.SalesPeriodType
import id.berkahtigaputeri.basicpos.domain.profit.usecase.BuildComparableProfitPeriods
import java.util.Calendar
import java.util.TimeZone
import org.junit.Assert.assertEquals
import org.junit.Test

class ProfitPeriodComparisonTest {
    private val selector = BuildComparableProfitPeriods()
    private val timeZone = TimeZone.getTimeZone("Asia/Jakarta")

    @Test
    fun dailyWeeklyAndMonthlyWindowsUseEquivalentLocalCalendarCutoffs() {
        val now = Calendar.getInstance(timeZone).apply {
            clear()
            set(2026, Calendar.DECEMBER, 4, 12, 30, 0)
            set(Calendar.MILLISECOND, 0)
        }.timeInMillis

        val expectations = listOf(
            Triple(SalesPeriodType.DAILY, "2026-12-04", "2026-12-03"),
            Triple(SalesPeriodType.WEEKLY, "2026-11-30", "2026-11-23"),
            Triple(SalesPeriodType.MONTHLY, "2026-12-01", "2026-11-01")
        )

        expectations.forEach { (type, currentStart, previousStart) ->
            val periods = selector(type, now, timeZone)
            assertEquals(
                currentStart,
                SalesPeriodCalculator.localDateKey(
                    periods.current.startInclusiveEpochMillis,
                    timeZone
                )
            )
            assertEquals(
                previousStart,
                SalesPeriodCalculator.localDateKey(
                    periods.previous.startInclusiveEpochMillis,
                    timeZone
                )
            )
            assertEquals(
                periods.current.endExclusiveEpochMillis - periods.current.startInclusiveEpochMillis,
                periods.previous.endExclusiveEpochMillis - periods.previous.startInclusiveEpochMillis
            )
        }
    }
}
