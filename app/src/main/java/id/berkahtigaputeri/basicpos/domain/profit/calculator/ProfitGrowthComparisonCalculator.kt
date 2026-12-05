package id.berkahtigaputeri.basicpos.domain.profit.calculator

import id.berkahtigaputeri.basicpos.domain.profit.model.ProfitCalculationStatus
import id.berkahtigaputeri.basicpos.domain.profit.model.ProfitGrowthComparison
import id.berkahtigaputeri.basicpos.domain.profit.model.ProfitIntelligenceComparisonSnapshot
import id.berkahtigaputeri.basicpos.domain.profit.model.ProfitMetricComparison
import id.berkahtigaputeri.basicpos.domain.profit.model.ProfitMetricComparisonStatus
import id.berkahtigaputeri.basicpos.domain.profit.model.ProfitMetricIncompleteReason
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
                value = ProfitSummary::grossProfitRupiah,
                incompleteReason = ::hppIncompleteReason
            ),
            estimatedOperatingProfit = compareOperatingProfit(current, previous)
        )
    }

    /**
     * Gross profit is gated by HPP only. Inventory-loss completeness must not hide it.
     */
    private fun compareProfit(
        current: ProfitSummary,
        previous: ProfitSummary,
        value: (ProfitSummary) -> Long?,
        incompleteReason: (ProfitSummary) -> ProfitMetricIncompleteReason
    ): ProfitMetricComparison {
        val currentNotApplicable = current.status == ProfitCalculationStatus.NO_SALES
        val previousNotApplicable = previous.status == ProfitCalculationStatus.NO_SALES
        if (currentNotApplicable || previousNotApplicable) {
            val status = notApplicableStatus(currentNotApplicable, previousNotApplicable)
            return ProfitMetricComparison(
                currentAmountRupiah = value(current).takeUnless { currentNotApplicable },
                previousAmountRupiah = value(previous).takeUnless { previousNotApplicable },
                differenceRupiah = null,
                growthPercent = null,
                status = status,
                currentIncompleteReason = if (!currentNotApplicable && value(current) == null) {
                    incompleteReason(current)
                } else {
                    null
                },
                previousIncompleteReason = if (!previousNotApplicable && value(previous) == null) {
                    incompleteReason(previous)
                } else {
                    null
                }
            )
        }

        val currentValue = value(current)
        val previousValue = value(previous)
        if (currentValue == null || previousValue == null) {
            val status = incompleteStatus(currentValue == null, previousValue == null)
            return ProfitMetricComparison(
                currentAmountRupiah = currentValue,
                previousAmountRupiah = previousValue,
                differenceRupiah = null,
                growthPercent = null,
                status = status,
                currentIncompleteReason = if (currentValue == null) incompleteReason(current) else null,
                previousIncompleteReason = if (previousValue == null) incompleteReason(previous) else null
            )
        }
        return compareKnown(currentValue, previousValue)
    }

    /**
     * Estimated operating profit is usable only when both independent completeness dimensions
     * are satisfied for both periods. The summary value is consumed as-is; no partial estimate
     * is reconstructed from known inventory-loss subtotals.
     */
    private fun compareOperatingProfit(
        current: ProfitSummary,
        previous: ProfitSummary
    ): ProfitMetricComparison {
        val currentNotApplicable = current.isOperatingProfitNotApplicable()
        val previousNotApplicable = previous.isOperatingProfitNotApplicable()
        if (currentNotApplicable || previousNotApplicable) {
            val status = notApplicableStatus(currentNotApplicable, previousNotApplicable)
            val currentReason = current.operatingProfitIncompleteReason()
            val previousReason = previous.operatingProfitIncompleteReason()
            return ProfitMetricComparison(
                currentAmountRupiah = current.estimatedOperatingProfitRupiah.takeIf {
                    !currentNotApplicable && currentReason == null
                },
                previousAmountRupiah = previous.estimatedOperatingProfitRupiah.takeIf {
                    !previousNotApplicable && previousReason == null
                },
                differenceRupiah = null,
                growthPercent = null,
                status = status,
                currentIncompleteReason = currentReason,
                previousIncompleteReason = previousReason
            )
        }

        val currentReason = current.operatingProfitIncompleteReason()
        val previousReason = previous.operatingProfitIncompleteReason()
        if (currentReason != null || previousReason != null) {
            return ProfitMetricComparison(
                // Do not expose an amount from a period whose required inputs are incomplete,
                // even if a malformed/stale summary happens to contain a non-null estimate.
                currentAmountRupiah = current.estimatedOperatingProfitRupiah
                    .takeIf { currentReason == null },
                previousAmountRupiah = previous.estimatedOperatingProfitRupiah
                    .takeIf { previousReason == null },
                differenceRupiah = null,
                growthPercent = null,
                status = incompleteStatus(currentReason != null, previousReason != null),
                currentIncompleteReason = currentReason,
                previousIncompleteReason = previousReason
            )
        }

        return compareKnown(
            current = checkNotNull(current.estimatedOperatingProfitRupiah),
            previous = checkNotNull(previous.estimatedOperatingProfitRupiah)
        )
    }

    /**
     * No-sales operating profit is not applicable only for a fully known empty period.
     * Missing or incomplete LOSS facts remain potentially deduction-bearing, never zero.
     */
    private fun ProfitSummary.isOperatingProfitNotApplicable(): Boolean =
        status == ProfitCalculationStatus.NO_SALES &&
            operatingExpenseRupiah == 0L &&
            inventoryLossFacts?.let { facts ->
                facts.inventoryLossRupiah == 0L &&
                    facts.knownInventoryLossRecordCount == 0L &&
                    facts.unknownInventoryLossQuantity == 0L
            } == true

    private fun ProfitSummary.operatingProfitIncompleteReason(): ProfitMetricIncompleteReason? {
        val hppIncomplete = isHppIncomplete()
        val inventoryLossIncomplete = inventoryLossFacts?.isComplete != true
        return when {
            hppIncomplete && inventoryLossIncomplete ->
                ProfitMetricIncompleteReason.HPP_AND_INVENTORY_LOSS_DATA_INCOMPLETE
            hppIncomplete -> ProfitMetricIncompleteReason.HPP_DATA_INCOMPLETE
            inventoryLossIncomplete ->
                ProfitMetricIncompleteReason.INVENTORY_LOSS_DATA_INCOMPLETE
            estimatedOperatingProfitRupiah == null ->
                ProfitMetricIncompleteReason.METRIC_UNAVAILABLE
            else -> null
        }
    }

    private fun hppIncompleteReason(summary: ProfitSummary): ProfitMetricIncompleteReason =
        if (summary.isHppIncomplete()) {
            ProfitMetricIncompleteReason.HPP_DATA_INCOMPLETE
        } else {
            ProfitMetricIncompleteReason.METRIC_UNAVAILABLE
        }

    /**
     * Historical HPP is incomplete when a sale line or either type of return HPP is unknown.
     * This intentionally does not inspect inventory-loss facts.
     */
    private fun ProfitSummary.isHppIncomplete(): Boolean =
        (status != ProfitCalculationStatus.NO_SALES && costOfGoodsSoldRupiah == null) ||
            hppCoverage.unknownLineCount > 0 ||
            unknownReturnCostQuantity > 0L ||
            unknownReturnSourceHppQuantity > 0L

    private fun notApplicableStatus(
        currentNotApplicable: Boolean,
        previousNotApplicable: Boolean
    ): ProfitMetricComparisonStatus = when {
        currentNotApplicable && previousNotApplicable ->
            ProfitMetricComparisonStatus.BOTH_NOT_APPLICABLE
        currentNotApplicable -> ProfitMetricComparisonStatus.CURRENT_NOT_APPLICABLE
        else -> ProfitMetricComparisonStatus.PREVIOUS_NOT_APPLICABLE
    }

    private fun incompleteStatus(
        currentIncomplete: Boolean,
        previousIncomplete: Boolean
    ): ProfitMetricComparisonStatus = when {
        currentIncomplete && previousIncomplete -> ProfitMetricComparisonStatus.BOTH_INCOMPLETE
        currentIncomplete -> ProfitMetricComparisonStatus.CURRENT_INCOMPLETE
        else -> ProfitMetricComparisonStatus.PREVIOUS_INCOMPLETE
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
