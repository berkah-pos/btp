package id.berkahtigaputeri.basicpos.domain.profit.calculator

import id.berkahtigaputeri.basicpos.domain.profit.model.HppCoverage
import id.berkahtigaputeri.basicpos.domain.profit.model.ProfitCalculationInput
import id.berkahtigaputeri.basicpos.domain.profit.model.ProfitCalculationStatus
import id.berkahtigaputeri.basicpos.domain.profit.model.ProfitSummary
import id.berkahtigaputeri.basicpos.domain.profit.model.ResolvedProfitLine
import java.math.BigDecimal
import java.math.RoundingMode

/** Pure Kotlin calculation from eligible completed sales, immutable HPP snapshots and period returns. */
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

        val returnSales = input.returns.fold(0L) { sum, row ->
            Math.addExact(sum, row.salesReversalRupiah)
        }
        val returnCostReversal = input.returns.fold(0L) { sum, row ->
            if (row.restocked && row.costReversalRupiah != null) {
                Math.addExact(sum, row.costReversalRupiah)
            } else {
                sum
            }
        }
        val unknownReturnCostQuantity = input.returns.fold(0L) { sum, row ->
            if (row.restocked && row.costReversalRupiah == null) {
                Math.addExact(sum, row.quantity)
            } else {
                sum
            }
        }
        val unknownReturnSourceHppQuantity = input.returns.fold(0L) { sum, row ->
            if (!row.sourceHppKnown) Math.addExact(sum, row.quantity) else sum
        }

        val salesGrowthOmzet = input.sales.fold(0L) { sum, sale ->
            Math.addExact(sum, Math.subtractExact(sale.subtotalRupiah, sale.discountRupiah))
        }
        val saleNetSales = resolvedLines.fold(0L) { sum, line ->
            Math.addExact(sum, line.netSalesRupiah)
        }
        val netSales = Math.subtractExact(saleNetSales, returnSales)
        val grossKnownCogs = resolvedLines.fold(0L) { sum, line ->
            line.knownCogsRupiah?.let { Math.addExact(sum, it) } ?: sum
        }
        // A restocked return reverses the original line-cost snapshot; a non-restocked return
        // reverses revenue only. Return events are attributed to their recorded period.
        val knownCogs = Math.subtractExact(grossKnownCogs, returnCostReversal)
        val expenseTotal = input.operatingExpenses.fold(0L) { sum, expense ->
            Math.addExact(sum, expense.amountRupiah)
        }

        // HPP coverage is measured against sales lines in the selected period. For returns whose
        // source sale is also in that period, subtract the return from that line's coverage base.
        // Returns from earlier periods affect P&L, but do not import those earlier sales into this
        // period's coverage denominator.
        val returnedSalesByItem = input.returns.groupBy { it.sourceTransactionItemId }
        val coverageLines = resolvedLines.map { line ->
            val returnedInPeriod = returnedSalesByItem[line.transactionItemId].orEmpty()
                .fold(0L) { sum, row -> Math.addExact(sum, row.salesReversalRupiah) }
            val adjustedNetSales = Math.subtractExact(line.netSalesRupiah, returnedInPeriod)
            require(adjustedNetSales >= 0L) {
                "Pembalikan penjualan item melebihi penjualan bersih item pada periode yang sama."
            }
            line.copy(netSalesRupiah = adjustedNetSales)
        }
        val coverage: HppCoverage = coverageCalculator.calculate(coverageLines)
        val hasSales = resolvedLines.isNotEmpty()
        val hasReturns = input.returns.isNotEmpty()
        val hasFinancialActivity = hasSales || hasReturns
        val hppComplete = coverage.unknownLineCount == 0 &&
            unknownReturnCostQuantity == 0L &&
            unknownReturnSourceHppQuantity == 0L
        val inventoryLossFacts = input.inventoryLossFacts
        val inventoryLossComplete = inventoryLossFacts?.isComplete == true
        val complete = hasFinancialActivity && hppComplete && inventoryLossComplete
        val partialGrossProfit = if (hasFinancialActivity) {
            Math.subtractExact(netSales, knownCogs)
        } else {
            null
        }
        // Gross profit and its margin depend on historical HPP/return HPP only.
        // Inventory-loss completeness is a separate gate for the operating result.
        val grossProfit = partialGrossProfit.takeIf { hppComplete }
        val grossMargin = grossProfit?.let { percentage(it, netSales) }
        // Finance/P&L treats a no-sales period as zero gross profit. Keep the public
        // gross-profit and margin fields absent for NO_SALES, but do not hide recorded
        // operating expenses or known inventory losses from its qualified result.
        val operatingProfit = if (hppComplete && inventoryLossComplete) {
            val knownInventoryLoss = checkNotNull(inventoryLossFacts).inventoryLossRupiah
            Math.subtractExact(
                Math.subtractExact(grossProfit ?: 0L, expenseTotal),
                knownInventoryLoss
            )
        } else {
            null
        }
        val operatingMargin = operatingProfit?.let { percentage(it, netSales) }

        return ProfitSummary(
            status = when {
                !hasFinancialActivity -> ProfitCalculationStatus.NO_SALES
                !hasSales && hasReturns && complete -> ProfitCalculationStatus.RETURNS_ONLY
                complete -> ProfitCalculationStatus.COMPLETE
                else -> ProfitCalculationStatus.PARTIAL
            },
            netSalesRupiah = netSales,
            knownCogsRupiah = knownCogs,
            costOfGoodsSoldRupiah = knownCogs.takeIf { hasFinancialActivity && hppComplete },
            partialGrossProfitRupiah = partialGrossProfit,
            grossProfitRupiah = grossProfit,
            grossMarginPercent = grossMargin,
            operatingExpenseRupiah = expenseTotal,
            estimatedOperatingProfitRupiah = operatingProfit,
            operatingMarginPercent = operatingMargin,
            hppCoverage = coverage,
            resolvedLines = resolvedLines,
            salesReturnRupiah = returnSales,
            salesGrowthOmzetRupiah = salesGrowthOmzet,
            returnCostReversalRupiah = returnCostReversal,
            unknownReturnCostQuantity = unknownReturnCostQuantity,
            unknownReturnSourceHppQuantity = unknownReturnSourceHppQuantity,
            inventoryLossFacts = input.inventoryLossFacts
        )
    }

    private fun percentage(numerator: Long, denominator: Long): BigDecimal? {
        if (denominator <= 0L) return null
        return BigDecimal.valueOf(numerator)
            .multiply(BigDecimal("100"))
            .divide(BigDecimal.valueOf(denominator), 2, RoundingMode.HALF_UP)
    }
}
