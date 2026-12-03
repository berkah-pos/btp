package id.berkahtigaputeri.basicpos.domain.profit.calculator

import id.berkahtigaputeri.basicpos.domain.profit.model.ProductProfitability
import id.berkahtigaputeri.basicpos.domain.profit.model.ProductProfitabilityStatus
import id.berkahtigaputeri.basicpos.domain.profit.model.ResolvedProfitLine
import java.math.BigDecimal
import java.math.RoundingMode

/** Product attribution from the same resolved line facts as the period summary. */
class ProductProfitabilityCalculator {
    fun calculate(lines: List<ResolvedProfitLine>): List<ProductProfitability> {
        val grouped = lines.filter { it.productId != null }.groupBy { it.productId!! }
        val ranked = grouped.map { (productId, productLines) ->
            val netSales = productLines.fold(0L) { sum, line ->
                Math.addExact(sum, line.netSalesRupiah)
            }
            val knownCogs = productLines.fold(0L) { sum, line ->
                line.knownCogsRupiah?.let { Math.addExact(sum, it) } ?: sum
            }
            val complete = productLines.all { it.knownCogsRupiah != null }
            val partialGrossProfit = Math.subtractExact(netSales, knownCogs)
            val grossProfit = partialGrossProfit.takeIf { complete }
            val margin = grossProfit?.takeIf { netSales > 0L }?.let {
                BigDecimal.valueOf(it)
                    .multiply(BigDecimal("100"))
                    .divide(BigDecimal.valueOf(netSales), 2, RoundingMode.HALF_UP)
            }
            val stableName = productLines.minBy { it.transactionItemId }.productNameSnapshot
            ProductProfitability(
                rank = 0,
                productId = productId,
                productName = stableName,
                netSalesRupiah = netSales,
                knownCogsRupiah = knownCogs,
                partialGrossProfitRupiah = partialGrossProfit,
                grossProfitRupiah = grossProfit,
                grossMarginPercent = margin,
                status = if (complete) ProductProfitabilityStatus.COMPLETE
                    else ProductProfitabilityStatus.PARTIAL
            )
        }.sortedWith(
            compareBy<ProductProfitability> { it.grossProfitRupiah == null }
                .thenByDescending { it.grossProfitRupiah ?: Long.MIN_VALUE }
                .thenByDescending { it.netSalesRupiah }
                .thenBy { it.productId }
                .thenBy { it.productName.lowercase() }
        )
        return ranked.mapIndexed { index, row -> row.copy(rank = index + 1) }
    }
}
