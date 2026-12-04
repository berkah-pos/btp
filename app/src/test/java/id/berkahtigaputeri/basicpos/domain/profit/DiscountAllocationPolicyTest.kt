package id.berkahtigaputeri.basicpos.domain.profit

import id.berkahtigaputeri.basicpos.domain.profit.calculator.DiscountAllocationBase
import id.berkahtigaputeri.basicpos.domain.profit.calculator.DiscountAllocationPolicy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class DiscountAllocationPolicyTest {
    @Test
    fun largestRemainderUsesStableItemIdTieBreakAndReconciles() {
        val allocation = DiscountAllocationPolicy.allocate(
            2L,
            listOf(
                DiscountAllocationBase(30L, 1L),
                DiscountAllocationBase(10L, 1L),
                DiscountAllocationBase(20L, 1L)
            )
        )
        assertEquals(2L, allocation.values.sum())
        assertEquals(1L, allocation.getValue(10L))
        assertEquals(1L, allocation.getValue(20L))
        assertEquals(0L, allocation.getValue(30L))
    }

    @Test
    fun proportionalAllocationHandlesUnequalBasesExactly() {
        val allocation = DiscountAllocationPolicy.allocate(
            7_000L,
            listOf(DiscountAllocationBase(1L, 7_000L), DiscountAllocationBase(2L, 3_000L))
        )
        assertEquals(4_900L, allocation.getValue(1L))
        assertEquals(2_100L, allocation.getValue(2L))
    }

    @Test
    fun allocationSupportsLargestLongRupiahDiscount() {
        val allocation = DiscountAllocationPolicy.allocate(
            Long.MAX_VALUE,
            listOf(DiscountAllocationBase(1L, Long.MAX_VALUE))
        )
        assertEquals(Long.MAX_VALUE, allocation.getValue(1L))
    }

    @Test
    fun discountAboveEligibleLineValueIsRejected() {
        assertThrows(IllegalArgumentException::class.java) {
            DiscountAllocationPolicy.allocate(11L, listOf(DiscountAllocationBase(1L, 10L)))
        }
    }

    @Test
    fun duplicateLineIdsAreRejected() {
        assertThrows(IllegalArgumentException::class.java) {
            DiscountAllocationPolicy.allocate(
                1L,
                listOf(DiscountAllocationBase(1L, 5L), DiscountAllocationBase(1L, 5L))
            )
        }
    }
}
