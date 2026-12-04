package id.berkahtigaputeri.basicpos.domain.profit.calculator

import id.berkahtigaputeri.basicpos.domain.profit.model.ProfitCalculationStatus
import id.berkahtigaputeri.basicpos.domain.profit.model.ProfitGrowthComparison
import id.berkahtigaputeri.basicpos.domain.profit.model.ProfitIntelligenceComparisonSnapshot
import id.berkahtigaputeri.basicpos.domain.profit.model.ProfitMetricComparison
import id.berkahtigaputeri.basicpos.domain.profit.model.ProfitMetricComparisonStatus
import id.berkahtigaputeri.basicpos.domain.profit.model.ProfitSummary
import java.math.BigDecimal
import java.math.RoundingMode

/**
 * Compares only equivalent snapshots supplied by the existing period-comparison use case.
 * It never derives profit from omzet or from a forecast.
 */
class ProfitGrowthComparisonCalculator {
    fun calculate(input: ProfitIntelligenceComparisonSnapshot): ProfitGrowthComparison {
        val current = input.current.summary
        val previous = input.previous.summary
        return ProfitGrowthComparison(
            currentPeriod = input.current.period,
            previousPeriod = input.previous.period,
            omzet = compareKnown(current.salesGrowthOmzetRupiah, previous.salesGrowthOmzetRupiah),
            grossProfit = compareProfit(
                current = current,
                previous = previous,
                value = ProfitSummary::grossProfitRupiah
            ),
            estimatedOperatingProfit = compareProfit(
                current = current,
                previous = previous,
                value = ProfitSummary::estimatedOperatingProfitRupiah
            )
        )
    }

    private fun compareProfit(
        current: ProfitSummary,
        previous: ProfitSummary,
        value: (ProfitSummary) -> Long?
    ): ProfitMetricComparison {
        val currentNotApplicable = current.status == ProfitCalculationStatus.NO_SALES
        val previousNotApplicable = previous.status == ProfitCalculationStatus.NO_SALES
        if (currentNotApplicable || previousNotApplicable) {
            val status = when {
                currentNotApplicable && previousNotApplicable ->
                    ProfitMetricComparisonStatus.BOTH_NOT_APPLICABLE
                currentNotApplicable -> ProfitMetricComparisonStatus.CURRENT_NOT_APPLICABLE
                else -> ProfitMetricComparisonStatus.PREVIOUS_NOT_APPLICABLE
            }
            return ProfitMetricComparison(
                currentAmountRupiah = value(current).takeUnless { currentNotApplicable },
                previousAmountRupiah = value(previous).takeUnless { previousNotApplicable },
                differenceRupiah = null,
                growthPercent = null,
                status = status
            )
        }

        val currentValue = value(current)
        val previousValue = value(previous)
        if (currentValue == null || previousValue == null) {
            val status = when {
                currentValue == null && previousValue == null ->
                    ProfitMetricComparisonStatus.BOTH_INCOMPLETE
                currentValue == null -> ProfitMetricComparisonStatus.CURRENT_INCOMPLETE
                else -> ProfitMetricComparisonStatus.PREVIOUS_INCOMPLETE
            }
            return ProfitMetricComparison(
                currentAmountRupiah = currentValue,
                previousAmountRupiah = previousValue,
                differenceRupiah = null,
                growthPercent = null,
                status = status
            )
        }
        return compareKnown(currentValue, previousValue)
    }

    private fun compareKnown(current: Long, previous: Long): ProfitMetricComparison {
        val difference = Math.subtractExact(current, previous)
        val status = when {
            previous > 0L -> ProfitMetricComparisonStatus.COMPARABLE
            previous == 0L && current == 0L ->
                ProfitMetricComparisonStatus.ZERO_BASELINE_UNCHANGED
            previous == 0L ->
                ProfitMetricComparisonStatus.ZERO_BASELINE_WITH_ACTIVITY
            else -> ProfitMetricComparisonStatus.NON_POSITIVE_BASELINE
        }
        val percentage = if (previous > 0L) {
            BigDecimal.valueOf(difference)
                .multiply(BigDecimal("100"))
                .divide(BigDecimal.valueOf(previous), 2, RoundingMode.HALF_UP)
        } else {
            null
        }
        return ProfitMetricComparison(
            currentAmountRupiah = current,
            previousAmountRupiah = previous,
            differenceRupiah = difference,
            growthPercent = percentage,
            status = status
        )
    }
}
