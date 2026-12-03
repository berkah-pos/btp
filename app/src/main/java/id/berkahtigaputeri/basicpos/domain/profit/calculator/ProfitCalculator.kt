package id.berkahtigaputeri.basicpos.domain.profit.calculator

import id.berkahtigaputeri.basicpos.domain.profit.model.HppCoverage
import id.berkahtigaputeri.basicpos.domain.profit.model.ProfitCalculationInput
import id.berkahtigaputeri.basicpos.domain.profit.model.ProfitCalculationStatus
import id.berkahtigaputeri.basicpos.domain.profit.model.ProfitSummary
import id.berkahtigaputeri.basicpos.domain.profit.model.ResolvedProfitLine
import java.math.BigDecimal
import java.math.RoundingMode

/** Pure Kotlin calculation from eligible completed sales and their immutable HPP snapshots. */
class ProfitCalculator(
    private val coverageCalculator: HppCoverageCalculator = HppCoverageCalculator()
) {
    fun calculate(input: ProfitCalculationInput): ProfitSummary {
        input.operatingExpenses.forEach { OperatingExpenseValidator.requireValid(it) }

        val resolvedLines = input.sales.flatMap { sale ->
            val lineTotal = sale.lines.fold(0L) { sum, line ->
                Math.addExact(sum, line.lineTotalRupiah)
            }
            require(lineTotal == sale.subtotalRupiah) {
                "Subtotal transaksi ${sale.transactionId} tidak sama dengan jumlah rincian."
            }
            val discountByLine = DiscountAllocationPolicy.resolve(sale.discountRupiah, sale.lines)
            sale.lines.map { line ->
                val discount = discountByLine.getValue(line.transactionItemId)
                require(discount in 0L..line.lineTotalRupiah)
                val netBeforeReturn = Math.subtractExact(line.lineTotalRupiah, discount)
                require(line.returnedSalesRupiah <= netBeforeReturn) {
                    "Pembalikan penjualan item melebihi nilai bersih setelah diskon."
                }
                val netSales = Math.subtractExact(netBeforeReturn, line.returnedSalesRupiah)
                val knownCost = line.lineCostRupiah?.let { historicalCost ->
                    require(line.returnedCostRupiah <= historicalCost) {
                        "Pembalikan HPP melebihi snapshot HPP historis."
                    }
                    Math.subtractExact(historicalCost, line.returnedCostRupiah)
                }
                ResolvedProfitLine(
                    transactionId = sale.transactionId,
                    transactionItemId = line.transactionItemId,
                    productId = line.productId,
                    productNameSnapshot = line.productNameSnapshot,
                    quantity = line.quantity,
                    netSalesRupiah = netSales,
                    knownCogsRupiah = knownCost
                )
            }
        }

        val netSales = resolvedLines.fold(0L) { sum, line ->
            Math.addExact(sum, line.netSalesRupiah)
        }
        val knownCogs = resolvedLines.fold(0L) { sum, line ->
            line.knownCogsRupiah?.let { Math.addExact(sum, it) } ?: sum
        }
        val expenseTotal = input.operatingExpenses.fold(0L) { sum, expense ->
            Math.addExact(sum, expense.amountRupiah)
        }
        val coverage: HppCoverage = coverageCalculator.calculate(resolvedLines)
        val hasSales = resolvedLines.isNotEmpty()
        val complete = hasSales && coverage.unknownLineCount == 0
        val partialGrossProfit = if (hasSales) Math.subtractExact(netSales, knownCogs) else null
        val grossProfit = partialGrossProfit.takeIf { complete }
        val grossMargin = grossProfit?.let { percentage(it, netSales) }
        val operatingProfit = grossProfit?.let { Math.subtractExact(it, expenseTotal) }
        val operatingMargin = operatingProfit?.let { percentage(it, netSales) }

        return ProfitSummary(
            status = when {
                !hasSales -> ProfitCalculationStatus.NO_SALES
                complete -> ProfitCalculationStatus.COMPLETE
                else -> ProfitCalculationStatus.PARTIAL
            },
            netSalesRupiah = netSales,
            knownCogsRupiah = knownCogs,
            costOfGoodsSoldRupiah = knownCogs.takeIf { complete },
            partialGrossProfitRupiah = partialGrossProfit,
            grossProfitRupiah = grossProfit,
            grossMarginPercent = grossMargin,
            operatingExpenseRupiah = expenseTotal,
            estimatedOperatingProfitRupiah = operatingProfit,
            operatingMarginPercent = operatingMargin,
            hppCoverage = coverage,
            resolvedLines = resolvedLines
        )
    }

    private fun percentage(numerator: Long, denominator: Long): BigDecimal? {
        if (denominator <= 0L) return null
        return BigDecimal.valueOf(numerator)
            .multiply(BigDecimal("100"))
            .divide(BigDecimal.valueOf(denominator), 2, RoundingMode.HALF_UP)
    }
}
