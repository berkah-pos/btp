package id.berkahtigaputeri.basicpos.domain.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class InventoryCostingCalculatorTest {
    @Test
    fun finalIssueReleasesExactRemainingInventoryValue() {
        val initialValue = 1_000_001L
        val firstIssue = InventoryCostingCalculator.costOfIssue(initialValue, 3L, 1L)!!
        val remainingValue = initialValue - firstIssue
        val finalIssue = InventoryCostingCalculator.costOfIssue(remainingValue, 2L, 2L)!!

        assertEquals(333_334L, firstIssue)
        assertEquals(666_667L, finalIssue)
        assertEquals(initialValue, Math.addExact(firstIssue, finalIssue))
    }

    @Test
    fun anUnvaluedLegacyStockRemainsUnknownRatherThanInventingCost() {
        assertNull(InventoryCostingCalculator.costOfIssue(null, 5L, 1L))
    }

    @Test
    fun weightedAverageDisplayUsesIntegerRupiahAndHalfUpRounding() {
        assertEquals(11_000L, InventoryCostingCalculator.averageCost(2_200_000L, 200L))
        assertEquals(1L, InventoryCostingCalculator.averageCost(2L, 3L))
        assertNull(InventoryCostingCalculator.averageCost(0L, 0L))
    }

    @Test
    fun additionalAcquisitionCostAllocationIsExactAndDeterministic() {
        val allocations = InventoryCostingCalculator.allocateProportionally(2L, listOf(1L, 1L, 1L))
        assertEquals(listOf(1L, 1L, 0L), allocations)
        assertEquals(2L, allocations.sum())
    }

    @Test
    fun cumulativePartialReturnsReverseTheExactOriginalLineValue() {
        val totalCost = 101L
        val shares = (1L..3L).mapIndexed { index, quantity ->
            val before = InventoryCostingCalculator.cumulativeProportion(totalCost, index.toLong(), 3L)
            val after = InventoryCostingCalculator.cumulativeProportion(totalCost, quantity, 3L)
            after - before
        }
        assertEquals(101L, shares.sum())
    }
}
