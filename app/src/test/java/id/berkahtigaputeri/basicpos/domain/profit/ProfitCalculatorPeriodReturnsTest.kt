package id.berkahtigaputeri.basicpos.domain.profit

import id.berkahtigaputeri.basicpos.domain.profit.calculator.ProfitCalculator
import id.berkahtigaputeri.basicpos.domain.profit.model.HppCoverageStatus
import id.berkahtigaputeri.basicpos.domain.profit.model.InventoryLossFacts
import id.berkahtigaputeri.basicpos.domain.profit.model.ProfitCalculationInput
import id.berkahtigaputeri.basicpos.domain.profit.model.ProfitCalculationStatus
import id.berkahtigaputeri.basicpos.domain.profit.model.ProfitReturnInput
import id.berkahtigaputeri.basicpos.domain.profit.model.ProfitSaleInput
import id.berkahtigaputeri.basicpos.domain.profit.model.ProfitSaleLineInput
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ProfitCalculatorPeriodReturnsTest {
    private val calculator = ProfitCalculator()

    @Test
    fun restockedReturnReducesRevenueAndReversesOnlyHistoricalLineCost() {
        val result = calculator.calculate(
            ProfitCalculationInput(
                sales = listOf(sale()),
                operatingExpenses = emptyList(),
                returns = listOf(returnItem(sales = 250L, cost = 100L, restocked = true)),
                inventoryLossFacts = InventoryLossFacts(
                                    inventoryLossRupiah = 0L,
                                    knownInventoryLossRecordCount = 0L,
                                    unknownInventoryLossQuantity = 0L
                                )
            )
        )

        assertEquals(750L, result.netSalesRupiah)
        assertEquals(1_000L, result.salesGrowthOmzetRupiah)
        assertEquals(300L, result.knownCogsRupiah)
        assertEquals(100L, result.returnCostReversalRupiah)
        assertEquals(250L, result.salesReturnRupiah)
        assertEquals(450L, result.grossProfitRupiah)
        assertEquals("100.00", result.hppCoverage.coveragePercent?.toPlainString())
        assertEquals(ProfitCalculationStatus.COMPLETE, result.status)
    }

    @Test
    fun nonRestockedReturnReversesRevenueButDoesNotReverseCogs() {
        val result = calculator.calculate(
            ProfitCalculationInput(
                sales = listOf(sale()),
                operatingExpenses = emptyList(),
                returns = listOf(returnItem(sales = 250L, cost = 0L, restocked = false)),
                inventoryLossFacts = InventoryLossFacts(
                                    inventoryLossRupiah = 0L,
                                    knownInventoryLossRecordCount = 0L,
                                    unknownInventoryLossQuantity = 0L
                                )
            )
        )

        assertEquals(750L, result.netSalesRupiah)
        assertEquals(1_000L, result.salesGrowthOmzetRupiah)
        assertEquals(400L, result.knownCogsRupiah)
        assertEquals(0L, result.returnCostReversalRupiah)
        assertEquals(350L, result.grossProfitRupiah)
    }

    @Test
    fun returnFromAnEarlierSaleIsIncludedWithoutImportingThatSaleIntoPeriod() {
        val result = calculator.calculate(
            ProfitCalculationInput(
                sales = emptyList(),
                operatingExpenses = emptyList(),
                returns = listOf(returnItem(sales = 500L, cost = 200L, restocked = true)),
                inventoryLossFacts = InventoryLossFacts(
                                    inventoryLossRupiah = 0L,
                                    knownInventoryLossRecordCount = 0L,
                                    unknownInventoryLossQuantity = 0L
                                )
            )
        )

        assertEquals(ProfitCalculationStatus.RETURNS_ONLY, result.status)
        assertEquals(0L, result.salesGrowthOmzetRupiah)
        assertEquals(-500L, result.netSalesRupiah)
        assertEquals(-200L, result.knownCogsRupiah)
        assertEquals(-300L, result.grossProfitRupiah)
        assertEquals(HppCoverageStatus.NOT_APPLICABLE, result.hppCoverage.status)
        assertNull(result.grossMarginPercent)
    }

    @Test
    fun unknownCostOnRestockedReturnKeepsProfitUnqualified() {
        val result = calculator.calculate(
            ProfitCalculationInput(
                sales = emptyList(),
                operatingExpenses = emptyList(),
                returns = listOf(returnItem(sales = 500L, cost = null, restocked = true)),
                inventoryLossFacts = InventoryLossFacts(
                                    inventoryLossRupiah = 0L,
                                    knownInventoryLossRecordCount = 0L,
                                    unknownInventoryLossQuantity = 0L
                                )
            )
        )

        assertEquals(ProfitCalculationStatus.PARTIAL, result.status)
        assertEquals(1L, result.unknownReturnCostQuantity)
        assertNull(result.costOfGoodsSoldRupiah)
        assertNull(result.grossProfitRupiah)
        assertNull(result.estimatedOperatingProfitRupiah)
    }

    private fun sale() = ProfitSaleInput(
        transactionId = 11L,
        subtotalRupiah = 1_000L,
        discountRupiah = 0L,
        lines = listOf(
            ProfitSaleLineInput(
                transactionItemId = 12L,
                productId = 3L,
                productNameSnapshot = "Kopi",
                quantity = 1L,
                lineTotalRupiah = 1_000L,
                lineDiscountRupiah = 0L,
                lineCostRupiah = 400L
            )
        )
    )

    @Test
    fun nonRestockedReturnStillExposesUnknownSourceHpp() {
        val result = calculator.calculate(
            ProfitCalculationInput(
                sales = emptyList(),
                operatingExpenses = emptyList(),
                returns = listOf(
                    returnItem(
                        sales = 500L,
                        cost = 0L,
                        restocked = false,
                        sourceHppKnown = false
                    )
                ),
                inventoryLossFacts = InventoryLossFacts(
                                    inventoryLossRupiah = 0L,
                                    knownInventoryLossRecordCount = 0L,
                                    unknownInventoryLossQuantity = 0L
                                )
            )
        )

        assertEquals(ProfitCalculationStatus.PARTIAL, result.status)
        assertEquals(1L, result.unknownReturnSourceHppQuantity)
        assertNull(result.grossProfitRupiah)
    }

    private fun returnItem(
        sales: Long,
        cost: Long?,
        restocked: Boolean,
        sourceHppKnown: Boolean = true
    ) = ProfitReturnInput(
        returnItemId = 21L,
        sourceTransactionId = 11L,
        sourceTransactionItemId = 12L,
        productId = 3L,
        productNameSnapshot = "Kopi",
        quantity = 1L,
        salesReversalRupiah = sales,
        costReversalRupiah = cost,
        restocked = restocked,
        sourceHppKnown = sourceHppKnown
    )
}
