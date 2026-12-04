package id.berkahtigaputeri.basicpos.domain.profit.usecase

import id.berkahtigaputeri.basicpos.domain.model.SalesPeriodCalculator
import id.berkahtigaputeri.basicpos.domain.model.SalesPeriodType
import id.berkahtigaputeri.basicpos.domain.profit.model.ProfitPeriod
import id.berkahtigaputeri.basicpos.domain.profit.model.ProfitPeriodComparison
import java.util.TimeZone

/**
 * Builds current and prior comparison windows with the same elapsed local-calendar cutoff.
 * Weekly boundaries are inherited from SalesPeriodCalculator (Monday 00:00 through Sunday).
 */
class BuildComparableProfitPeriods {
    operator fun invoke(
        periodType: SalesPeriodType,
        nowEpochMillis: Long,
        timeZone: TimeZone = TimeZone.getDefault()
    ): ProfitPeriodComparison {
        val window = SalesPeriodCalculator.buildWindows(
            periodType = periodType,
            nowEpochMillis = nowEpochMillis,
            historyCount = 1,
            timeZone = timeZone
        ).single()
        return ProfitPeriodComparison(
            current = ProfitPeriod(
                startInclusiveEpochMillis = window.periodStartEpochMillis,
                endExclusiveEpochMillis = window.selectedEndExclusiveEpochMillis
            ),
            previous = ProfitPeriod(
                startInclusiveEpochMillis = window.comparisonStartEpochMillis,
                endExclusiveEpochMillis = window.comparisonEndExclusiveEpochMillis
            )
        )
    }
}
