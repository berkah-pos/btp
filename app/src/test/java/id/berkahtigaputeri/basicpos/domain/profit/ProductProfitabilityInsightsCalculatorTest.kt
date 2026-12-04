package id.berkahtigaputeri.basicpos.domain.profit

import id.berkahtigaputeri.basicpos.domain.profit.calculator.ProductProfitabilityInsightsCalculator
import id.berkahtigaputeri.basicpos.domain.profit.model.ProductProfitability
import id.berkahtigaputeri.basicpos.domain.profit.model.ProductProfitabilityStatus
import java.math.BigDecimal
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ProductProfitabilityInsightsCalculatorTest {
    private val calculator = ProductProfitabilityInsightsCalculator()

    @Test
    fun selectsHighestGrossProfitAndLowestMarginUsingOnlyCompleteHpp() {
        val products = listOf(
            product(1, "Margin rendah", sales = 2_000L, cost = 1_800L, gross = 200L, margin = "10.00"),
            product(2, "Laba tertinggi", sales = 5_000L, cost = 2_000L, gross = 3_000L, margin = "60.00"),
            product(3, "Parsial", sales = 1_000L, cost = 100L, gross = null, margin = null, partial = 900L, complete = false)
        )
        val result = calculator.calculate(products)
        assertEquals(2L, result.highestGrossProfit?.productId)
        assertEquals(1L, result.lowestGrossMargin?.productId)
        assertEquals(listOf(3L), result.incompleteHppProducts.map { it.productId })
        assertNull(result.negativeGrossProfitProducts.firstOrNull())
    }

    @Test
    fun partialNegativeGrossProfitIsNotAssertedAsARealNegativeProfit() {
        val products = listOf(
            product(1, "Parsial rugi semu", sales = 1_000L, cost = 9_000L, gross = null, margin = null, partial = -8_000L, complete = false),
            product(2, "Laba lengkap", sales = 2_000L, cost = 1_000L, gross = 1_000L, margin = "50.00")
        )
        val result = calculator.calculate(products)
        assertEquals(2L, result.highestGrossProfit?.productId)
        assertEquals(1, result.incompleteHppProducts.size)
        assertEquals(0, result.negativeGrossProfitProducts.size)
    }

    @Test
    fun completeNegativeProfitProductsAreListedMostNegativeFirst() {
        val products = listOf(
            product(1, "Rugi kecil", sales = 1_000L, cost = 1_100L, gross = -100L, margin = "-10.00"),
            product(2, "Rugi besar", sales = 1_000L, cost = 1_500L, gross = -500L, margin = "-50.00"),
            product(3, "Rugi parsial", sales = 1_000L, cost = 2_000L, gross = null, margin = null, partial = -1_000L, complete = false)
        )
        val result = calculator.calculate(products)
        assertEquals(1L, result.highestGrossProfit?.productId)
        assertEquals(2L, result.negativeGrossProfitProducts.first().productId)
        assertEquals(listOf(2L, 1L), result.negativeGrossProfitProducts.map { it.productId })
    }

    private fun product(
        id: Long,
        name: String,
        sales: Long,
        cost: Long,
        gross: Long?,
        margin: String?,
        partial: Long = gross ?: (sales - cost),
        complete: Boolean = true
    ) = ProductProfitability(
        rank = 0,
        productId = id,
        productName = name,
        netSalesRupiah = sales,
        knownCogsRupiah = cost,
        partialGrossProfitRupiah = partial,
        grossProfitRupiah = gross,
        grossMarginPercent = margin?.let(::BigDecimal),
        status = if (complete) ProductProfitabilityStatus.COMPLETE else ProductProfitabilityStatus.PARTIAL
    )
}
