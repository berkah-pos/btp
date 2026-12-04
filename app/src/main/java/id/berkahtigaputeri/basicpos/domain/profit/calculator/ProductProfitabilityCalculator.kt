package id.berkahtigaputeri.basicpos.domain.profit.calculator

import id.berkahtigaputeri.basicpos.domain.profit.model.ProductProfitability
import id.berkahtigaputeri.basicpos.domain.profit.model.ProductProfitabilityStatus
import id.berkahtigaputeri.basicpos.domain.profit.model.ProfitReturnInput
import id.berkahtigaputeri.basicpos.domain.profit.model.ResolvedProfitLine
import java.math.BigDecimal
import java.math.RoundingMode

/** Product attribution from the same resolved sale facts and period return events as the summary. */
class ProductProfitabilityCalculator {
    fun calculate(
        lines: List<ResolvedProfitLine>,
        returns: List<ProfitReturnInput> = emptyList()
    ): List<ProductProfitability> {
        val productIds = (
            lines.mapNotNull { it.productId } + returns.mapNotNull { it.productId }
        ).distinct()
        val ranked = productIds.map { productId ->
            val productLines = lines.filter { it.productId == productId }
            val productReturns = returns.filter { it.productId == productId }
            val saleNetSales = productLines.fold(0L) { sum, line ->
                Math.addExact(sum, line.netSalesRupiah)
            }
            val salesReturn = productReturns.fold(0L) { sum, row ->
                Math.addExact(sum, row.salesReversalRupiah)
            }
            val netSales = Math.subtractExact(saleNetSales, salesReturn)
            val grossKnownCogs = productLines.fold(0L) { sum, line ->
                line.knownCogsRupiah?.let { Math.addExact(sum, it) } ?: sum
            }
            val returnCost = productReturns.fold(0L) { sum, row ->
                if (row.restocked && row.costReversalRupiah != null) {
                    Math.addExact(sum, row.costReversalRupiah)
                } else {
                    sum
                }
            }
            val knownCogs = Math.subtractExact(grossKnownCogs, returnCost)
            val complete = productLines.all { it.knownCogsRupiah != null } &&
                productReturns.none {
                    !it.sourceHppKnown || (it.restocked && it.costReversalRupiah == null)
                }
            val partialGrossProfit = Math.subtractExact(netSales, knownCogs)
            val grossProfit = partialGrossProfit.takeIf { complete }
            val margin = grossProfit?.takeIf { netSales > 0L }?.let {
                BigDecimal.valueOf(it)
                    .multiply(BigDecimal("100"))
                    .divide(BigDecimal.valueOf(netSales), 2, RoundingMode.HALF_UP)
            }
            val stableName = productLines.minByOrNull { it.transactionItemId }?.productNameSnapshot
                ?: productReturns.minByOrNull { it.returnItemId }!!.productNameSnapshot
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
                    else ProductProfitabilityStatus.PARTIAL,
                salesReturnRupiah = salesReturn,
                returnCostReversalRupiah = returnCost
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
