package id.berkahtigaputeri.basicpos.domain.profit.calculator

import id.berkahtigaputeri.basicpos.domain.profit.model.HppCoverage
import id.berkahtigaputeri.basicpos.domain.profit.model.HppCoverageStatus
import id.berkahtigaputeri.basicpos.domain.profit.model.ResolvedProfitLine
import java.math.BigDecimal
import java.math.RoundingMode

/** Measures selected-period net sales represented by lines with known historical HPP. */
class HppCoverageCalculator {
    fun calculate(lines: List<ResolvedProfitLine>): HppCoverage {
        if (lines.isEmpty()) {
            return HppCoverage(
                status = HppCoverageStatus.NOT_APPLICABLE,
                coveragePercent = null,
                eligibleNetSalesRupiah = 0L,
                knownHppNetSalesRupiah = 0L,
                knownLineCount = 0,
                unknownLineCount = 0
            )
        }

        val eligibleSales = lines.fold(0L) { sum, line ->
            require(line.netSalesRupiah >= 0L)
            Math.addExact(sum, line.netSalesRupiah)
        }
        val knownSales = lines.filter { it.knownCogsRupiah != null }.fold(0L) { sum, line ->
            Math.addExact(sum, line.netSalesRupiah)
        }
        val knownCount = lines.count { it.knownCogsRupiah != null }
        val unknownCount = lines.size - knownCount
        val status = when {
            unknownCount == 0 -> HppCoverageStatus.COMPLETE
            knownCount == 0 -> HppCoverageStatus.NONE
            else -> HppCoverageStatus.PARTIAL
        }
        val percentage = eligibleSales.takeIf { it > 0L }?.let {
            BigDecimal.valueOf(knownSales)
                .multiply(BigDecimal("100"))
                .divide(BigDecimal.valueOf(it), 2, RoundingMode.HALF_UP)
        }

        return HppCoverage(
            status = status,
            coveragePercent = percentage,
            eligibleNetSalesRupiah = eligibleSales,
            knownHppNetSalesRupiah = knownSales,
            knownLineCount = knownCount,
            unknownLineCount = unknownCount
        )
    }
}
