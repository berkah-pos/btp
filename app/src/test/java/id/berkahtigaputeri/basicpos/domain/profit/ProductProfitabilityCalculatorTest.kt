package id.berkahtigaputeri.basicpos.domain.profit

import id.berkahtigaputeri.basicpos.domain.profit.calculator.ProductProfitabilityCalculator
import id.berkahtigaputeri.basicpos.domain.profit.model.ProductProfitabilityStatus
import id.berkahtigaputeri.basicpos.domain.profit.model.ResolvedProfitLine
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ProductProfitabilityCalculatorTest {
    private val calculator = ProductProfitabilityCalculator()

    @Test
    fun completeProductsRankByGrossProfitWithStableIdTieBreak() {
        val results = calculator.calculate(listOf(
            line(item = 1, product = 20, name = "Produk B", sales = 1_000, cost = 500),
            line(item = 2, product = 10, name = "Produk A", sales = 1_000, cost = 500),
            line(item = 3, product = 30, name = "Produk C", sales = 1_000, cost = 600)
        ))
        assertEquals(listOf(10L, 20L, 30L), results.map { it.productId })
        assertEquals(listOf(1, 2, 3), results.map { it.rank })
    }

    @Test
    fun productWithAnyUnknownHppIsExplicitlyPartialAndNotRankedAsComplete() {
        val results = calculator.calculate(listOf(
            line(item = 1, product = 1, name = "Parsial", sales = 2_000, cost = 500),
            line(item = 2, product = 1, name = "Parsial", sales = 1_000, cost = null),
            line(item = 3, product = 2, name = "Lengkap", sales = 1_000, cost = 100)
        ))
        assertEquals(ProductProfitabilityStatus.COMPLETE, results.first().status)
        val partial = results.last()
        assertEquals(ProductProfitabilityStatus.PARTIAL, partial.status)
        assertNull(partial.grossProfitRupiah)
        assertEquals(2_500L, partial.partialGrossProfitRupiah)
    }

    @Test
    fun deletedProductReferenceDoesNotCreatePhantomProduct() {
        val results = calculator.calculate(listOf(
            line(item = 1, product = null, name = "Snapshot lama", sales = 1_000, cost = 500)
        ))
        assertTrue(results.isEmpty())
    }

    private fun line(
        item: Long,
        product: Long?,
        name: String,
        sales: Long,
        cost: Long?
    ) = ResolvedProfitLine(
        transactionId = 1,
        transactionItemId = item,
        productId = product,
        productNameSnapshot = name,
        quantity = 1,
        netSalesRupiah = sales,
        knownCogsRupiah = cost
    )
}
