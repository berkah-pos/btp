package id.berkahtigaputeri.basicpos.domain.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class CheckoutCalculatorTest {
    @Test
    fun calculatesSubtotalDiscountTaxAndChangeWithIntegerRupiah() {
        val totals = CheckoutCalculator.calculate(
            lines = listOf(
                CheckoutLineAmount(unitPriceRupiah = 12_500, quantity = 2),
                CheckoutLineAmount(unitPriceRupiah = 7_000, quantity = 1)
            ),
            discountRupiah = 2_000,
            taxRupiah = 1_500,
            paidRupiah = 40_000
        )

        assertEquals(listOf(25_000L, 7_000L), totals.lineTotalsRupiah)
        assertEquals(32_000L, totals.subtotalRupiah)
        assertEquals(2_000L, totals.discountRupiah)
        assertEquals(1_500L, totals.taxRupiah)
        assertEquals(31_500L, totals.totalRupiah)
        assertEquals(40_000L, totals.paidRupiah)
        assertEquals(8_500L, totals.changeRupiah)
    }

    @Test
    fun calculatesImmediatelyPaidQrisAtTheExactBillAmount() {
        val totals = CheckoutCalculator.calculate(
            lines = listOf(
                CheckoutLineAmount(unitPriceRupiah = 12_000, quantity = 1),
                CheckoutLineAmount(unitPriceRupiah = 3_000, quantity = 2)
            ),
            discountRupiah = 1_000,
            taxRupiah = 500,
            paidRupiah = 17_500
        )

        assertEquals(listOf(12_000L, 6_000L), totals.lineTotalsRupiah)
        assertEquals(18_000L, totals.subtotalRupiah)
        assertEquals(17_500L, totals.totalRupiah)
        assertEquals(17_500L, totals.paidRupiah)
        assertEquals(0L, totals.changeRupiah)
    }

    @Test
    fun calculatesPendingQrisWithZeroPaidAmountAndZeroChange() {
        val totals = CheckoutCalculator.calculatePending(
            lines = listOf(CheckoutLineAmount(unitPriceRupiah = 10_000, quantity = 2)),
            discountRupiah = 1_000,
            taxRupiah = 500
        )

        assertEquals(listOf(20_000L), totals.lineTotalsRupiah)
        assertEquals(20_000L, totals.subtotalRupiah)
        assertEquals(1_000L, totals.discountRupiah)
        assertEquals(500L, totals.taxRupiah)
        assertEquals(19_500L, totals.totalRupiah)
        assertEquals(0L, totals.paidRupiah)
        assertEquals(0L, totals.changeRupiah)
    }

    @Test
    fun pendingQrisUsesTheExplicitPendingCalculationPath() {
        val lines = listOf(CheckoutLineAmount(unitPriceRupiah = 5_000, quantity = 1))
        val pendingTotals = CheckoutCalculator.calculatePending(
            lines = lines,
            discountRupiah = 0,
            taxRupiah = 0
        )

        assertEquals(5_000L, pendingTotals.totalRupiah)
        assertEquals(0L, pendingTotals.paidRupiah)
        assertEquals(0L, pendingTotals.changeRupiah)

        assertThrows(IllegalArgumentException::class.java) {
            CheckoutCalculator.calculate(
                lines = lines,
                discountRupiah = 0,
                taxRupiah = 0,
                paidRupiah = 0
            )
        }
    }

    @Test
    fun rejectsEmptyCart() {
        assertThrows(IllegalArgumentException::class.java) {
            CheckoutCalculator.calculate(emptyList(), 0, 0, 0)
        }
        assertThrows(IllegalArgumentException::class.java) {
            CheckoutCalculator.calculatePending(emptyList(), 0, 0)
        }
    }

    @Test
    fun rejectsNegativeDiscountTaxAndPayment() {
        val lines = listOf(CheckoutLineAmount(unitPriceRupiah = 1_000, quantity = 1))

        assertThrows(IllegalArgumentException::class.java) {
            CheckoutCalculator.calculate(lines, discountRupiah = -1, taxRupiah = 0, paidRupiah = 1_000)
        }
        assertThrows(IllegalArgumentException::class.java) {
            CheckoutCalculator.calculate(lines, discountRupiah = 0, taxRupiah = -1, paidRupiah = 1_000)
        }
        assertThrows(IllegalArgumentException::class.java) {
            CheckoutCalculator.calculate(lines, discountRupiah = 0, taxRupiah = 0, paidRupiah = -1)
        }
        assertThrows(IllegalArgumentException::class.java) {
            CheckoutCalculator.calculatePending(lines, discountRupiah = -1, taxRupiah = 0)
        }
        assertThrows(IllegalArgumentException::class.java) {
            CheckoutCalculator.calculatePending(lines, discountRupiah = 0, taxRupiah = -1)
        }
    }

    @Test
    fun rejectsQuantityZeroAndNegativePrices() {
        assertThrows(IllegalArgumentException::class.java) {
            CheckoutCalculator.calculate(
                listOf(CheckoutLineAmount(unitPriceRupiah = 1_000, quantity = 0)),
                0, 0, 1_000
            )
        }
        assertThrows(IllegalArgumentException::class.java) {
            CheckoutCalculator.calculate(
                listOf(CheckoutLineAmount(unitPriceRupiah = -1, quantity = 1)),
                0, 0, 0
            )
        }
    }

    @Test
    fun rejectsNegativeQuantity() {
        assertThrows(IllegalArgumentException::class.java) {
            CheckoutCalculator.calculate(
                listOf(CheckoutLineAmount(unitPriceRupiah = 1_000, quantity = -1)),
                0, 0, 0
            )
        }
        assertThrows(IllegalArgumentException::class.java) {
            CheckoutCalculator.calculatePending(
                listOf(CheckoutLineAmount(unitPriceRupiah = 1_000, quantity = -1)),
                0, 0
            )
        }
    }

    @Test
    fun rejectsDiscountGreaterThanSubtotal() {
        assertThrows(IllegalArgumentException::class.java) {
            CheckoutCalculator.calculate(
                listOf(CheckoutLineAmount(10_000, 1)),
                10_001, 0, 0
            )
        }
        assertThrows(IllegalArgumentException::class.java) {
            CheckoutCalculator.calculatePending(
                listOf(CheckoutLineAmount(10_000, 1)),
                10_001, 0
            )
        }
    }

    @Test
    fun rejectsInsufficientPayment() {
        assertThrows(IllegalArgumentException::class.java) {
            CheckoutCalculator.calculate(
                listOf(CheckoutLineAmount(10_000, 1)),
                0, 0, 9_999
            )
        }
    }

    @Test
    fun pendingCalculationDoesNotRelaxCashUnderpaymentValidation() {
        val lines = listOf(CheckoutLineAmount(unitPriceRupiah = 10_000, quantity = 1))
        val pendingTotals = CheckoutCalculator.calculatePending(
            lines = lines,
            discountRupiah = 0,
            taxRupiah = 0
        )

        assertEquals(10_000L, pendingTotals.totalRupiah)
        assertEquals(0L, pendingTotals.paidRupiah)
        assertEquals(0L, pendingTotals.changeRupiah)

        // The ordinary paid checkout path remains subject to cash underpayment validation.
        assertThrows(IllegalArgumentException::class.java) {
            CheckoutCalculator.calculate(
                lines = lines,
                discountRupiah = 0,
                taxRupiah = 0,
                paidRupiah = 9_999
            )
        }
    }

    @Test
    fun rejectsMultiplicationSubtotalAndTotalOverflow() {
        assertThrows(ArithmeticException::class.java) {
            CheckoutCalculator.calculate(
                listOf(CheckoutLineAmount(Long.MAX_VALUE, 2)),
                0, 0, Long.MAX_VALUE
            )
        }
        assertThrows(ArithmeticException::class.java) {
            CheckoutCalculator.calculate(
                listOf(
                    CheckoutLineAmount(Long.MAX_VALUE, 1),
                    CheckoutLineAmount(1, 1)
                ),
                0, 0, Long.MAX_VALUE
            )
        }
        assertThrows(ArithmeticException::class.java) {
            CheckoutCalculator.calculate(
                listOf(CheckoutLineAmount(Long.MAX_VALUE, 1)),
                0, 1, Long.MAX_VALUE
            )
        }
    }
}
