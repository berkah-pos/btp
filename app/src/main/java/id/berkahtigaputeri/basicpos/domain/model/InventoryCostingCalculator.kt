package id.berkahtigaputeri.basicpos.domain.model

import java.math.BigInteger

/**
 * Exact integer-Rupiah costing helpers. Stock is stored as quantity plus total carrying value.
 * Per-unit average is derived for display only; COGS always uses an exact line-cost snapshot.
 */
object InventoryCostingCalculator {
    private val ZERO = BigInteger.ZERO

    fun averageCost(inventoryValueRupiah: Long, stockQuantity: Long): Long? {
        require(inventoryValueRupiah >= 0 && stockQuantity >= 0)
        if (stockQuantity == 0L) return null
        return divideHalfUp(
            BigInteger.valueOf(inventoryValueRupiah),
            BigInteger.valueOf(stockQuantity)
        ).longValueExact()
    }

    /**
     * Releases a proportional share of carrying value. Selling the final units releases the
     * exact remaining balance, so the sum of COGS never drifts from the inventory value.
     */
    fun costOfIssue(
        inventoryValueRupiah: Long?,
        stockQuantity: Long,
        issueQuantity: Long
    ): Long? {
        require(stockQuantity >= 0 && issueQuantity > 0 && issueQuantity <= stockQuantity)
        if (inventoryValueRupiah == null) return null
        require(inventoryValueRupiah >= 0)
        if (issueQuantity == stockQuantity) return inventoryValueRupiah
        return divideHalfUp(
            BigInteger.valueOf(inventoryValueRupiah).multiply(BigInteger.valueOf(issueQuantity)),
            BigInteger.valueOf(stockQuantity)
        ).longValueExact()
    }

    /**
     * Allocates invoice-level landed costs by line subtotal using largest remainder.
     * Every Rupiah is assigned and allocations sum exactly to totalToAllocate.
     */
    fun allocateProportionally(totalToAllocate: Long, bases: List<Long>): List<Long> {
        require(totalToAllocate >= 0)
        require(bases.isNotEmpty() && bases.all { it >= 0 })
        val totalBase = bases.fold(0L) { sum, value -> Math.addExact(sum, value) }
        require(totalBase > 0 || totalToAllocate == 0L) {
            "Biaya tambahan tidak dapat dialokasikan karena subtotal pembelian nol."
        }
        if (totalToAllocate == 0L) return List(bases.size) { 0L }

        val denominator = BigInteger.valueOf(totalBase)
        val shares = bases.mapIndexed { index, base ->
            val numerator = BigInteger.valueOf(totalToAllocate).multiply(BigInteger.valueOf(base))
            val qr = numerator.divideAndRemainder(denominator)
            Share(index, qr[0], qr[1])
        }
        val result = shares.map { it.floor }.toMutableList()
        val floorSum = result.fold(ZERO, BigInteger::add)
        val remainderCount = BigInteger.valueOf(totalToAllocate).subtract(floorSum).intValueExact()
        shares.sortedWith(compareByDescending<Share> { it.remainder }.thenBy { it.index })
            .take(remainderCount)
            .forEach { share -> result[share.index] = result[share.index].add(BigInteger.ONE) }
        return result.map { it.longValueExact() }
    }

    /** Cumulative allocation makes repeated partial returns sum to the exact original amount. */
    fun cumulativeProportion(total: Long, cumulativeQuantity: Long, originalQuantity: Long): Long {
        require(total >= 0 && originalQuantity > 0)
        require(cumulativeQuantity in 0..originalQuantity)
        if (cumulativeQuantity == originalQuantity) return total
        return BigInteger.valueOf(total)
            .multiply(BigInteger.valueOf(cumulativeQuantity))
            .divide(BigInteger.valueOf(originalQuantity))
            .longValueExact()
    }

    private fun divideHalfUp(numerator: BigInteger, denominator: BigInteger): BigInteger {
        require(denominator > ZERO)
        val qr = numerator.divideAndRemainder(denominator)
        return if (qr[1].multiply(BigInteger.valueOf(2L)) >= denominator) {
            qr[0].add(BigInteger.ONE)
        } else {
            qr[0]
        }
    }

    private data class Share(val index: Int, val floor: BigInteger, val remainder: BigInteger)
}
