package id.berkahtigaputeri.basicpos.domain.profit

import id.berkahtigaputeri.basicpos.domain.profit.calculator.ProfitGrowthComparisonCalculator
import id.berkahtigaputeri.basicpos.domain.profit.model.HppCoverage
import id.berkahtigaputeri.basicpos.domain.profit.model.HppCoverageStatus
import id.berkahtigaputeri.basicpos.domain.profit.model.InventoryLossFacts
import id.berkahtigaputeri.basicpos.domain.profit.model.ProfitCalculationStatus
import id.berkahtigaputeri.basicpos.domain.profit.model.ProfitExpenseCategorySummary
import id.berkahtigaputeri.basicpos.domain.profit.model.ProfitExpenseSummary
import id.berkahtigaputeri.basicpos.domain.profit.model.ProfitIntelligenceComparisonSnapshot
import id.berkahtigaputeri.basicpos.domain.profit.model.ProfitIntelligenceSnapshot
import id.berkahtigaputeri.basicpos.domain.profit.model.ProfitMetricComparisonStatus
import id.berkahtigaputeri.basicpos.domain.profit.model.ProfitMetricIncompleteReason
import id.berkahtigaputeri.basicpos.domain.profit.model.ProfitPeriod
import id.berkahtigaputeri.basicpos.domain.profit.model.ProfitSummary
import id.berkahtigaputeri.basicpos.domain.profit.model.ProfitTrendPoint
import java.math.BigDecimal
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ProfitGrowthComparisonCalculatorTest {
    private val calculator = ProfitGrowthComparisonCalculator()
    private val currentPeriod = ProfitPeriod(1_800_000_000_000L, 1_800_086_400_000L)
    private val previousPeriod = ProfitPeriod(1_799_913_600_000L, 1_800_000_000_000L)

    @Test
    fun comparesOmzetGrossProfitAndOperatingProfitAsSeparateMetricsWhenBothPeriodsAreComplete() {
        val result = calculator.calculate(
            comparison(
                current = completeSummary(
                    netSales = 12_000L,
                    grossProfit = 4_500L,
                    operatingProfit = 2_500L,
                    inventoryLossRupiah = 700L
                ),
                previous = completeSummary(
                    netSales = 10_000L,
                    grossProfit = 4_000L,
                    operatingProfit = 2_000L,
                    inventoryLossRupiah = 400L
                )
            )
        )
        assertEquals(2_000L, result.omzet.differenceRupiah)
        assertEquals(BigDecimal("20.00"), result.omzet.growthPercent)
        assertEquals(500L, result.grossProfit.differenceRupiah)
        assertEquals(BigDecimal("12.50"), result.grossProfit.growthPercent)
        assertEquals(500L, result.estimatedOperatingProfit.differenceRupiah)
        assertEquals(BigDecimal("25.00"), result.estimatedOperatingProfit.growthPercent)
        assertNull(result.estimatedOperatingProfit.currentIncompleteReason)
        assertNull(result.estimatedOperatingProfit.previousIncompleteReason)
    }

    @Test
    fun currentInventoryLossIncompleteSuppressesOperatingProfitEvenIfSummaryContainsAnEstimate() {
        val current = completeSummary(
            netSales = 12_000L,
            grossProfit = 4_500L,
            operatingProfit = 2_500L
        ).copy(
            status = ProfitCalculationStatus.PARTIAL,
            inventoryLossFacts = incompleteInventoryLossFacts(knownLossRupiah = 250L),
            // Defensive fixture: the calculator must not trust an amount when its required
            // inventory-loss facts say unknown loss quantity remains.
            estimatedOperatingProfitRupiah = 2_500L
        )
        val previous = completeSummary(
            netSales = 10_000L,
            grossProfit = 4_000L,
            operatingProfit = 2_000L
        )

        val result = calculator.calculate(comparison(current, previous))

        assertEquals(ProfitMetricComparisonStatus.CURRENT_INCOMPLETE, result.estimatedOperatingProfit.status)
        assertNull(result.estimatedOperatingProfit.currentAmountRupiah)
        assertEquals(2_000L, result.estimatedOperatingProfit.previousAmountRupiah)
        assertNull(result.estimatedOperatingProfit.differenceRupiah)
        assertNull(result.estimatedOperatingProfit.growthPercent)
        assertEquals(
            ProfitMetricIncompleteReason.INVENTORY_LOSS_DATA_INCOMPLETE,
            result.estimatedOperatingProfit.currentIncompleteReason
        )
        assertEquals(ProfitMetricComparisonStatus.COMPARABLE, result.omzet.status)
        assertEquals(ProfitMetricComparisonStatus.COMPARABLE, result.grossProfit.status)
        assertEquals(500L, result.grossProfit.differenceRupiah)
    }

    @Test
    fun previousInventoryLossIncompleteSuppressesOperatingProfitComparison() {
        val current = completeSummary(
            netSales = 12_000L,
            grossProfit = 4_500L,
            operatingProfit = 2_500L
        )
        val previous = completeSummary(
            netSales = 10_000L,
            grossProfit = 4_000L,
            operatingProfit = 2_000L
        ).copy(
            status = ProfitCalculationStatus.PARTIAL,
            inventoryLossFacts = incompleteInventoryLossFacts(knownLossRupiah = 150L),
            estimatedOperatingProfitRupiah = 2_000L
        )

        val result = calculator.calculate(comparison(current, previous))

        assertEquals(ProfitMetricComparisonStatus.PREVIOUS_INCOMPLETE, result.estimatedOperatingProfit.status)
        assertEquals(2_500L, result.estimatedOperatingProfit.currentAmountRupiah)
        assertNull(result.estimatedOperatingProfit.previousAmountRupiah)
        assertNull(result.estimatedOperatingProfit.differenceRupiah)
        assertNull(result.estimatedOperatingProfit.growthPercent)
        assertEquals(
            ProfitMetricIncompleteReason.INVENTORY_LOSS_DATA_INCOMPLETE,
            result.estimatedOperatingProfit.previousIncompleteReason
        )
        assertEquals(ProfitMetricComparisonStatus.COMPARABLE, result.omzet.status)
        assertEquals(ProfitMetricComparisonStatus.COMPARABLE, result.grossProfit.status)
    }

    @Test
    fun missingInventoryLossFactsAreNotTreatedAsKnownZero() {
        val current = completeSummary(
            netSales = 12_000L,
            grossProfit = 4_500L,
            operatingProfit = 2_500L
        ).copy(
            status = ProfitCalculationStatus.PARTIAL,
            inventoryLossFacts = null,
            estimatedOperatingProfitRupiah = 2_500L
        )
        val previous = completeSummary(
            netSales = 10_000L,
            grossProfit = 4_000L,
            operatingProfit = 2_000L
        )

        val result = calculator.calculate(comparison(current, previous))

        assertEquals(ProfitMetricComparisonStatus.CURRENT_INCOMPLETE, result.estimatedOperatingProfit.status)
        assertEquals(
            ProfitMetricIncompleteReason.INVENTORY_LOSS_DATA_INCOMPLETE,
            result.estimatedOperatingProfit.currentIncompleteReason
        )
        assertNull(result.estimatedOperatingProfit.differenceRupiah)
        assertEquals(ProfitMetricComparisonStatus.COMPARABLE, result.grossProfit.status)
        assertEquals(ProfitMetricComparisonStatus.COMPARABLE, result.omzet.status)
    }

    @Test
    fun explicitZeroLossInBothPeriodsIsCompleteAndComparable() {
        val current = completeSummary(
            netSales = 12_000L,
            grossProfit = 4_500L,
            operatingProfit = 2_500L,
            inventoryLossRupiah = 0L,
            knownInventoryLossRecordCount = 1L
        )
        val previous = completeSummary(
            netSales = 10_000L,
            grossProfit = 4_000L,
            operatingProfit = 2_000L,
            inventoryLossRupiah = 0L,
            knownInventoryLossRecordCount = 1L
        )

        val result = calculator.calculate(comparison(current, previous))

        assertEquals(true, current.inventoryLossFacts?.isComplete)
        assertEquals(true, previous.inventoryLossFacts?.isComplete)
        assertEquals(ProfitMetricComparisonStatus.COMPARABLE, result.estimatedOperatingProfit.status)
        assertEquals(500L, result.estimatedOperatingProfit.differenceRupiah)
    }

    @Test
    fun noSalesWithExpensesAndKnownInventoryLossComparesTheExistingSignedOperatingResult() {
        val noSales = noSalesSummary(
            operatingExpenses = 300L,
            inventoryLossRupiah = 200L
        )
        val result = calculator.calculate(
            comparison(
                current = noSales,
                previous = completeSummary(
                    netSales = 10_000L,
                    grossProfit = 4_000L,
                    operatingProfit = 2_000L
                )
            )
        )

        assertEquals(ProfitCalculationStatus.NO_SALES, noSales.status)
        assertEquals(300L, noSales.operatingExpenseRupiah)
        assertEquals(200L, noSales.inventoryLossFacts?.inventoryLossRupiah)
        assertEquals(1L, noSales.inventoryLossFacts?.knownInventoryLossRecordCount)
        assertEquals(-500L, noSales.estimatedOperatingProfitRupiah)
        assertEquals(ProfitMetricComparisonStatus.COMPARABLE, result.estimatedOperatingProfit.status)
        assertEquals(-500L, result.estimatedOperatingProfit.currentAmountRupiah)
        assertEquals(2_000L, result.estimatedOperatingProfit.previousAmountRupiah)
        assertEquals(-2_500L, result.estimatedOperatingProfit.differenceRupiah)
        assertEquals(BigDecimal("-125.00"), result.estimatedOperatingProfit.growthPercent)
    }

    @Test
    fun noSalesWithOperatingExpensesOnlyComparesTheNegativeOperatingResult() {
        val noSales = noSalesSummary(operatingExpenses = 300L)
        val result = calculator.calculate(
            comparison(
                current = noSales,
                previous = completeSummary(
                    netSales = 10_000L,
                    grossProfit = 4_000L,
                    operatingProfit = 2_000L
                )
            )
        )

        assertEquals(-300L, noSales.estimatedOperatingProfitRupiah)
        assertEquals(ProfitMetricComparisonStatus.COMPARABLE, result.estimatedOperatingProfit.status)
        assertEquals(-300L, result.estimatedOperatingProfit.currentAmountRupiah)
        assertEquals(2_000L, result.estimatedOperatingProfit.previousAmountRupiah)
        assertEquals(-2_300L, result.estimatedOperatingProfit.differenceRupiah)
        assertEquals(BigDecimal("-115.00"), result.estimatedOperatingProfit.growthPercent)
    }

    @Test
    fun noSalesWithKnownPositiveInventoryLossOnlyComparesTheNegativeOperatingResult() {
        val noSales = noSalesSummary(inventoryLossRupiah = 200L)
        val result = calculator.calculate(
            comparison(
                current = noSales,
                previous = completeSummary(
                    netSales = 10_000L,
                    grossProfit = 4_000L,
                    operatingProfit = 2_000L
                )
            )
        )

        assertEquals(0L, noSales.operatingExpenseRupiah)
        assertEquals(200L, noSales.inventoryLossFacts?.inventoryLossRupiah)
        assertEquals(1L, noSales.inventoryLossFacts?.knownInventoryLossRecordCount)
        assertEquals(-200L, noSales.estimatedOperatingProfitRupiah)
        assertEquals(ProfitMetricComparisonStatus.COMPARABLE, result.estimatedOperatingProfit.status)
        assertEquals(-200L, result.estimatedOperatingProfit.currentAmountRupiah)
        assertEquals(-2_200L, result.estimatedOperatingProfit.differenceRupiah)
        assertEquals(BigDecimal("-110.00"), result.estimatedOperatingProfit.growthPercent)
    }

    @Test
    fun noSalesWithExplicitZeroLossRecordIsDeductionBearingAndComparable() {
        val noSales = noSalesSummary(knownInventoryLossRecordCount = 1L)
        val result = calculator.calculate(
            comparison(
                current = noSales,
                previous = completeSummary(
                    netSales = 10_000L,
                    grossProfit = 4_000L,
                    operatingProfit = 2_000L
                )
            )
        )

        assertEquals(0L, noSales.inventoryLossFacts?.inventoryLossRupiah)
        assertEquals(1L, noSales.inventoryLossFacts?.knownInventoryLossRecordCount)
        assertEquals(0L, noSales.estimatedOperatingProfitRupiah)
        assertEquals(ProfitMetricComparisonStatus.COMPARABLE, result.estimatedOperatingProfit.status)
        assertEquals(0L, result.estimatedOperatingProfit.currentAmountRupiah)
        assertEquals(-2_000L, result.estimatedOperatingProfit.differenceRupiah)
        assertEquals(BigDecimal("-100.00"), result.estimatedOperatingProfit.growthPercent)
    }

    @Test
    fun twoNoSalesPeriodsWithRecordedDeductionsCompareSignedValuesWithoutNegativeBaselineGrowth() {
        val current = noSalesSummary(operatingExpenses = 300L, inventoryLossRupiah = 200L)
        val previous = noSalesSummary(operatingExpenses = 100L, inventoryLossRupiah = 200L)

        val result = calculator.calculate(comparison(current, previous))

        assertEquals(-500L, current.estimatedOperatingProfitRupiah)
        assertEquals(-300L, previous.estimatedOperatingProfitRupiah)
        assertEquals(ProfitMetricComparisonStatus.NON_POSITIVE_BASELINE, result.estimatedOperatingProfit.status)
        assertEquals(-500L, result.estimatedOperatingProfit.currentAmountRupiah)
        assertEquals(-300L, result.estimatedOperatingProfit.previousAmountRupiah)
        assertEquals(-200L, result.estimatedOperatingProfit.differenceRupiah)
        assertNull(result.estimatedOperatingProfit.growthPercent)
    }

    @Test
    fun noSalesWithExpensesAndIncompleteInventoryLossWithholdsOnlyAffectedAmount() {
        val noSales = noSalesSummary(
            operatingExpenses = 300L,
            inventoryLossRupiah = 200L
        ).copy(
            inventoryLossFacts = incompleteInventoryLossFacts(knownLossRupiah = 200L)
        )
        val result = calculator.calculate(
            comparison(
                current = noSales,
                previous = completeSummary(
                    netSales = 10_000L,
                    grossProfit = 4_000L,
                    operatingProfit = 2_000L
                )
            )
        )

        assertEquals(ProfitMetricComparisonStatus.CURRENT_INCOMPLETE, result.estimatedOperatingProfit.status)
        assertNull(result.estimatedOperatingProfit.currentAmountRupiah)
        assertEquals(2_000L, result.estimatedOperatingProfit.previousAmountRupiah)
        assertNull(result.estimatedOperatingProfit.differenceRupiah)
        assertNull(result.estimatedOperatingProfit.growthPercent)
        assertEquals(
            ProfitMetricIncompleteReason.INVENTORY_LOSS_DATA_INCOMPLETE,
            result.estimatedOperatingProfit.currentIncompleteReason
        )
    }

    @Test
    fun noSalesWithExpensesAndMissingInventoryLossFactsIsIncompleteNotNotApplicable() {
        val noSales = noSalesSummary(operatingExpenses = 300L).copy(
            inventoryLossFacts = null
        )
        val result = calculator.calculate(
            comparison(
                current = noSales,
                previous = completeSummary(
                    netSales = 10_000L,
                    grossProfit = 4_000L,
                    operatingProfit = 2_000L
                )
            )
        )

        assertEquals(ProfitMetricComparisonStatus.CURRENT_INCOMPLETE, result.estimatedOperatingProfit.status)
        assertNull(result.estimatedOperatingProfit.currentAmountRupiah)
        assertEquals(2_000L, result.estimatedOperatingProfit.previousAmountRupiah)
        assertNull(result.estimatedOperatingProfit.differenceRupiah)
        assertNull(result.estimatedOperatingProfit.growthPercent)
        assertEquals(
            ProfitMetricIncompleteReason.INVENTORY_LOSS_DATA_INCOMPLETE,
            result.estimatedOperatingProfit.currentIncompleteReason
        )
    }

    @Test
    fun noSalesDeductionsAffectOnlyOperatingProfitNotGrossProfitOrOmzetSemantics() {
        val noSales = noSalesSummary(
            operatingExpenses = 300L,
            inventoryLossRupiah = 200L
        )
        val result = calculator.calculate(
            comparison(
                current = noSales,
                previous = completeSummary(
                    netSales = 10_000L,
                    grossProfit = 4_000L,
                    operatingProfit = 2_000L
                )
            )
        )

        assertEquals(ProfitMetricComparisonStatus.COMPARABLE, result.omzet.status)
        assertEquals(0L, result.omzet.currentAmountRupiah)
        assertEquals(10_000L, result.omzet.previousAmountRupiah)
        assertEquals(-10_000L, result.omzet.differenceRupiah)
        assertEquals(BigDecimal("-100.00"), result.omzet.growthPercent)

        assertEquals(ProfitMetricComparisonStatus.CURRENT_NOT_APPLICABLE, result.grossProfit.status)
        assertNull(result.grossProfit.currentAmountRupiah)
        assertEquals(4_000L, result.grossProfit.previousAmountRupiah)
        assertNull(result.grossProfit.differenceRupiah)
        assertNull(result.grossProfit.growthPercent)

        assertEquals(ProfitMetricComparisonStatus.COMPARABLE, result.estimatedOperatingProfit.status)
        assertEquals(-500L, result.estimatedOperatingProfit.currentAmountRupiah)
        assertEquals(-2_500L, result.estimatedOperatingProfit.differenceRupiah)
        assertEquals(BigDecimal("-125.00"), result.estimatedOperatingProfit.growthPercent)
    }

    @Test
    fun incompleteOperatingProfitIsStillWithheldWhenOtherPeriodIsNotApplicable() {
        val current = completeSummary(
            netSales = 12_000L,
            grossProfit = 4_500L,
            operatingProfit = 2_500L
        ).copy(
            status = ProfitCalculationStatus.PARTIAL,
            inventoryLossFacts = incompleteInventoryLossFacts(knownLossRupiah = 250L),
            estimatedOperatingProfitRupiah = 2_500L
        )
        val result = calculator.calculate(
            comparison(
                current = current,
                previous = noSalesSummary()
            )
        )

        assertEquals(ProfitMetricComparisonStatus.PREVIOUS_NOT_APPLICABLE, result.estimatedOperatingProfit.status)
        assertNull(result.estimatedOperatingProfit.currentAmountRupiah)
        assertEquals(
            ProfitMetricIncompleteReason.INVENTORY_LOSS_DATA_INCOMPLETE,
            result.estimatedOperatingProfit.currentIncompleteReason
        )
    }

    @Test
    fun hppIncompleteIsReportedSeparatelyWhenInventoryLossIsComplete() {
        val result = calculator.calculate(
            comparison(
                current = partialSummary(),
                previous = completeSummary(
                    netSales = 10_000L,
                    grossProfit = 4_000L,
                    operatingProfit = 3_000L
                )
            )
        )

        assertEquals(ProfitMetricComparisonStatus.COMPARABLE, result.omzet.status)
        assertEquals(ProfitMetricComparisonStatus.CURRENT_INCOMPLETE, result.grossProfit.status)
        assertEquals(
            ProfitMetricIncompleteReason.HPP_DATA_INCOMPLETE,
            result.grossProfit.currentIncompleteReason
        )
        assertEquals(ProfitMetricComparisonStatus.CURRENT_INCOMPLETE, result.estimatedOperatingProfit.status)
        assertEquals(
            ProfitMetricIncompleteReason.HPP_DATA_INCOMPLETE,
            result.estimatedOperatingProfit.currentIncompleteReason
        )
        assertNull(result.grossProfit.differenceRupiah)
        assertNull(result.estimatedOperatingProfit.growthPercent)
    }

    @Test
    fun simultaneousHppAndInventoryLossIncompletenessRemainsDistinguishable() {
        val current = partialSummary().copy(
            inventoryLossFacts = incompleteInventoryLossFacts(knownLossRupiah = 100L)
        )
        val result = calculator.calculate(
            comparison(
                current = current,
                previous = completeSummary(
                    netSales = 10_000L,
                    grossProfit = 4_000L,
                    operatingProfit = 3_000L
                )
            )
        )

        assertEquals(
            ProfitMetricIncompleteReason.HPP_AND_INVENTORY_LOSS_DATA_INCOMPLETE,
            result.estimatedOperatingProfit.currentIncompleteReason
        )
        assertEquals(
            ProfitMetricIncompleteReason.HPP_DATA_INCOMPLETE,
            result.grossProfit.currentIncompleteReason
        )
    }

    @Test
    fun zeroOperatingProfitPreviousBaselineKeepsDifferenceWithoutPercentage() {
        val result = calculator.calculate(
            comparison(
                current = completeSummary(
                    netSales = 10_000L,
                    grossProfit = 4_000L,
                    operatingProfit = 500L
                ),
                previous = completeSummary(
                    netSales = 10_000L,
                    grossProfit = 4_000L,
                    operatingProfit = 0L
                )
            )
        )

        assertEquals(ProfitMetricComparisonStatus.ZERO_BASELINE_WITH_ACTIVITY, result.estimatedOperatingProfit.status)
        assertEquals(500L, result.estimatedOperatingProfit.differenceRupiah)
        assertNull(result.estimatedOperatingProfit.growthPercent)
    }

    @Test
    fun zeroBaselineShowsAbsoluteDifferenceButNeverDividesByZero() {
        val result = calculator.calculate(
            comparison(
                current = completeSummary(netSales = 2_500L, grossProfit = 1_000L, operatingProfit = 500L),
                previous = noSalesSummary()
            )
        )
        assertEquals(2_500L, result.omzet.differenceRupiah)
        assertEquals(ProfitMetricComparisonStatus.ZERO_BASELINE_WITH_ACTIVITY, result.omzet.status)
        assertNull(result.omzet.growthPercent)
        assertEquals(ProfitMetricComparisonStatus.PREVIOUS_NOT_APPLICABLE, result.grossProfit.status)
        assertEquals(ProfitMetricComparisonStatus.PREVIOUS_NOT_APPLICABLE, result.estimatedOperatingProfit.status)
        assertNull(result.grossProfit.growthPercent)
    }

    @Test
    fun negativeProfitBaselineDoesNotProduceMisleadingPercentage() {
        val result = calculator.calculate(
            comparison(
                current = completeSummary(netSales = 5_000L, grossProfit = -500L, operatingProfit = -800L),
                previous = completeSummary(netSales = 5_000L, grossProfit = -1_000L, operatingProfit = -1_200L)
            )
        )
        assertEquals(500L, result.grossProfit.differenceRupiah)
        assertEquals(ProfitMetricComparisonStatus.NON_POSITIVE_BASELINE, result.grossProfit.status)
        assertNull(result.grossProfit.growthPercent)
        assertEquals(400L, result.estimatedOperatingProfit.differenceRupiah)
        assertNull(result.estimatedOperatingProfit.growthPercent)
    }

    @Test
    fun omzetMatchesSalesGrowthBeforeReturnsWhileProfitRemainsAfterReturns() {
        val current = completeSummary(netSales = 9_000L, grossProfit = 3_000L, operatingProfit = 2_000L)
            .copy(salesReturnRupiah = 1_000L, salesGrowthOmzetRupiah = 10_000L)
        val previous = completeSummary(netSales = 8_000L, grossProfit = 2_500L, operatingProfit = 1_500L)
            .copy(salesReturnRupiah = 2_000L, salesGrowthOmzetRupiah = 10_000L)

        val result = calculator.calculate(comparison(current, previous))
        assertEquals(10_000L, result.omzet.currentAmountRupiah)
        assertEquals(10_000L, result.omzet.previousAmountRupiah)
        assertEquals(0L, result.omzet.differenceRupiah)
        assertEquals(BigDecimal("0.00"), result.omzet.growthPercent)
        assertEquals(500L, result.grossProfit.differenceRupiah)
        assertEquals(BigDecimal("20.00"), result.grossProfit.growthPercent)
    }

    @Test
    fun noActivityIsNotMisrepresentedAsZeroProfit() {
        val result = calculator.calculate(
            comparison(
                current = noSalesSummary(),
                previous = completeSummary(netSales = 8_000L, grossProfit = 3_000L, operatingProfit = 2_000L)
            )
        )
        assertEquals(0L, result.omzet.currentAmountRupiah)
        assertEquals(ProfitMetricComparisonStatus.COMPARABLE, result.omzet.status)
        assertEquals(ProfitMetricComparisonStatus.CURRENT_NOT_APPLICABLE, result.grossProfit.status)
        assertEquals(ProfitMetricComparisonStatus.CURRENT_NOT_APPLICABLE, result.estimatedOperatingProfit.status)
        assertNull(result.estimatedOperatingProfit.currentAmountRupiah)
        assertEquals(2_000L, result.estimatedOperatingProfit.previousAmountRupiah)
        assertNull(result.estimatedOperatingProfit.differenceRupiah)
        assertNull(result.estimatedOperatingProfit.growthPercent)
    }

    private fun comparison(
        current: ProfitSummary,
        previous: ProfitSummary
    ) = ProfitIntelligenceComparisonSnapshot(
        current = snapshot(currentPeriod, current),
        previous = snapshot(previousPeriod, previous)
    )

    private fun completeSummary(
        netSales: Long,
        grossProfit: Long,
        operatingProfit: Long,
        inventoryLossRupiah: Long = 0L,
        knownInventoryLossRecordCount: Long = 0L
    ): ProfitSummary {
        val knownCogs = netSales - grossProfit
        val expenses = grossProfit - operatingProfit - inventoryLossRupiah
        return ProfitSummary(
            status = ProfitCalculationStatus.COMPLETE,
            netSalesRupiah = netSales,
            knownCogsRupiah = knownCogs,
            costOfGoodsSoldRupiah = knownCogs,
            partialGrossProfitRupiah = grossProfit,
            grossProfitRupiah = grossProfit,
            grossMarginPercent = BigDecimal("40.00"),
            operatingExpenseRupiah = expenses,
            estimatedOperatingProfitRupiah = operatingProfit,
            operatingMarginPercent = BigDecimal("20.00"),
            hppCoverage = completeCoverage(),
            resolvedLines = emptyList(),
            inventoryLossFacts = completeInventoryLossFacts(
                lossRupiah = inventoryLossRupiah,
                knownRecordCount = knownInventoryLossRecordCount
            )
        )
    }

    private fun partialSummary() = ProfitSummary(
        status = ProfitCalculationStatus.PARTIAL,
        netSalesRupiah = 10_000L,
        knownCogsRupiah = 4_000L,
        costOfGoodsSoldRupiah = null,
        partialGrossProfitRupiah = 6_000L,
        grossProfitRupiah = null,
        grossMarginPercent = null,
        operatingExpenseRupiah = 1_000L,
        estimatedOperatingProfitRupiah = null,
        operatingMarginPercent = null,
        hppCoverage = HppCoverage(
            status = HppCoverageStatus.PARTIAL,
            coveragePercent = BigDecimal("60.00"),
            eligibleNetSalesRupiah = 10_000L,
            knownHppNetSalesRupiah = 6_000L,
            knownLineCount = 1,
            unknownLineCount = 1
        ),
        resolvedLines = emptyList(),
        inventoryLossFacts = completeInventoryLossFacts()
    )

    private fun noSalesSummary(
        operatingExpenses: Long = 0L,
        inventoryLossRupiah: Long = 0L,
        knownInventoryLossRecordCount: Long = if (inventoryLossRupiah > 0L) 1L else 0L
    ): ProfitSummary = ProfitSummary(
        status = ProfitCalculationStatus.NO_SALES,
        netSalesRupiah = 0L,
        knownCogsRupiah = 0L,
        costOfGoodsSoldRupiah = null,
        partialGrossProfitRupiah = null,
        grossProfitRupiah = null,
        grossMarginPercent = null,
        operatingExpenseRupiah = operatingExpenses,
        estimatedOperatingProfitRupiah = -operatingExpenses - inventoryLossRupiah,
        operatingMarginPercent = null,
        hppCoverage = HppCoverageStatus.NOT_APPLICABLE.toCoverage(),
        resolvedLines = emptyList(),
        inventoryLossFacts = completeInventoryLossFacts(
            lossRupiah = inventoryLossRupiah,
            knownRecordCount = knownInventoryLossRecordCount
        )
    )

    private fun completeInventoryLossFacts(
        lossRupiah: Long = 0L,
        knownRecordCount: Long = 0L
    ) = InventoryLossFacts(
        inventoryLossRupiah = lossRupiah,
        knownInventoryLossRecordCount = knownRecordCount,
        unknownInventoryLossQuantity = 0L
    )

    private fun incompleteInventoryLossFacts(knownLossRupiah: Long) = InventoryLossFacts(
        inventoryLossRupiah = knownLossRupiah,
        knownInventoryLossRecordCount = 1L,
        unknownInventoryLossQuantity = 2L
    )

    private fun completeCoverage() = HppCoverage(
        status = HppCoverageStatus.COMPLETE,
        coveragePercent = BigDecimal("100.00"),
        eligibleNetSalesRupiah = 10_000L,
        knownHppNetSalesRupiah = 10_000L,
        knownLineCount = 1,
        unknownLineCount = 0
    )

    private fun HppCoverageStatus.toCoverage() = HppCoverage(
        status = this,
        coveragePercent = null,
        eligibleNetSalesRupiah = 0L,
        knownHppNetSalesRupiah = 0L,
        knownLineCount = 0,
        unknownLineCount = 0
    )

    private fun snapshot(period: ProfitPeriod, summary: ProfitSummary): ProfitIntelligenceSnapshot {
        val expenseCount = if (summary.operatingExpenseRupiah == 0L) 0 else 1
        val expenses = ProfitExpenseSummary(
            totalRupiah = summary.operatingExpenseRupiah,
            expenseCount = expenseCount,
            categories = if (expenseCount == 0) emptyList() else listOf(
                ProfitExpenseCategorySummary("LAINNYA", summary.operatingExpenseRupiah, 1)
            )
        )
        val trend = listOf(
            ProfitTrendPoint(
                localDate = "2026-12-01",
                startInclusiveEpochMillis = period.startInclusiveEpochMillis,
                endExclusiveEpochMillis = period.endExclusiveEpochMillis,
                transactionCount = if (summary.status == ProfitCalculationStatus.NO_SALES) 0 else 1,
                netSalesRupiah = summary.netSalesRupiah,
                knownCogsRupiah = summary.knownCogsRupiah,
                costOfGoodsSoldRupiah = summary.costOfGoodsSoldRupiah,
                partialGrossProfitRupiah = summary.partialGrossProfitRupiah,
                grossProfitRupiah = summary.grossProfitRupiah,
                operatingExpenseRupiah = summary.operatingExpenseRupiah,
                estimatedOperatingProfitRupiah = summary.estimatedOperatingProfitRupiah,
                hppCoverage = summary.hppCoverage,
                status = summary.status
            )
        )
        return ProfitIntelligenceSnapshot(
            period = period,
            summary = summary,
            products = emptyList(),
            expenses = expenses,
            trend = trend,
            unattributedNetSalesRupiah = summary.netSalesRupiah,
            unattributedKnownCogsRupiah = summary.knownCogsRupiah
        )
    }
}
