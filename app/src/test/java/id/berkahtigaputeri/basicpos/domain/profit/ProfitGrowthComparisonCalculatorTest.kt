package id.berkahtigaputeri.basicpos.domain.profit

import id.berkahtigaputeri.basicpos.domain.profit.calculator.ProfitGrowthComparisonCalculator
import id.berkahtigaputeri.basicpos.domain.profit.model.HppCoverage
import id.berkahtigaputeri.basicpos.domain.profit.model.HppCoverageStatus
import id.berkahtigaputeri.basicpos.domain.profit.model.ProfitCalculationStatus
import id.berkahtigaputeri.basicpos.domain.profit.model.ProfitExpenseCategorySummary
import id.berkahtigaputeri.basicpos.domain.profit.model.ProfitExpenseSummary
import id.berkahtigaputeri.basicpos.domain.profit.model.ProfitIntelligenceComparisonSnapshot
import id.berkahtigaputeri.basicpos.domain.profit.model.ProfitIntelligenceSnapshot
import id.berkahtigaputeri.basicpos.domain.profit.model.ProfitMetricComparisonStatus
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
    fun comparesOmzetGrossProfitAndOperatingProfitAsSeparateMetrics() {
        val result = calculator.calculate(
            comparison(
                current = completeSummary(netSales = 12_000L, grossProfit = 4_500L, operatingProfit = 2_500L),
                previous = completeSummary(netSales = 10_000L, grossProfit = 4_000L, operatingProfit = 2_000L)
            )
        )
        assertEquals(2_000L, result.omzet.differenceRupiah)
        assertEquals(BigDecimal("20.00"), result.omzet.growthPercent)
        assertEquals(500L, result.grossProfit.differenceRupiah)
        assertEquals(BigDecimal("12.50"), result.grossProfit.growthPercent)
        assertEquals(500L, result.estimatedOperatingProfit.differenceRupiah)
        assertEquals(BigDecimal("25.00"), result.estimatedOperatingProfit.growthPercent)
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
    fun incompleteHppOnEitherSideBlocksProfitGrowthButNotOmzetGrowth() {
        val result = calculator.calculate(
            comparison(
                current = partialSummary(),
                previous = completeSummary(netSales = 10_000L, grossProfit = 4_000L, operatingProfit = 3_000L)
            )
        )
        assertEquals(ProfitMetricComparisonStatus.COMPARABLE, result.omzet.status)
        assertEquals(ProfitMetricComparisonStatus.CURRENT_INCOMPLETE, result.grossProfit.status)
        assertEquals(ProfitMetricComparisonStatus.CURRENT_INCOMPLETE, result.estimatedOperatingProfit.status)
        assertNull(result.grossProfit.differenceRupiah)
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
        operatingProfit: Long
    ): ProfitSummary {
        val knownCogs = netSales - grossProfit
        val expenses = grossProfit - operatingProfit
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
            resolvedLines = emptyList()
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
        resolvedLines = emptyList()
    )

    private fun noSalesSummary() = ProfitSummary(
        status = ProfitCalculationStatus.NO_SALES,
        netSalesRupiah = 0L,
        knownCogsRupiah = 0L,
        costOfGoodsSoldRupiah = null,
        partialGrossProfitRupiah = null,
        grossProfitRupiah = null,
        grossMarginPercent = null,
        operatingExpenseRupiah = 0L,
        estimatedOperatingProfitRupiah = null,
        operatingMarginPercent = null,
        hppCoverage = HppCoverageStatus.NOT_APPLICABLE.toCoverage(),
        resolvedLines = emptyList()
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
