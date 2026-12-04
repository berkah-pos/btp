package id.berkahtigaputeri.basicpos.domain.profit.calculator

import id.berkahtigaputeri.basicpos.domain.profit.model.ProfitSaleLineInput
import java.math.BigInteger

data class DiscountAllocationBase(
    val transactionItemId: Long,
    val lineTotalRupiah: Long
)

/**
 * Analytics-only discount resolver. Persisted allocations are authoritative. Legacy transactions
 * with no line allocation use largest-remainder allocation and immutable item-ID tie-breaking.
 */
object DiscountAllocationPolicy {
    private val ZERO = BigInteger.ZERO

    fun allocate(totalDiscountRupiah: Long, lines: List<DiscountAllocationBase>): Map<Long, Long> {
        require(totalDiscountRupiah >= 0L)
        require(lines.isNotEmpty())
        require(lines.all { it.transactionItemId > 0L && it.lineTotalRupiah >= 0L })
        require(lines.map { it.transactionItemId }.toSet().size == lines.size)

        val totalBase = lines.fold(ZERO) { sum, line ->
            sum.add(BigInteger.valueOf(line.lineTotalRupiah))
        }
        val totalDiscount = BigInteger.valueOf(totalDiscountRupiah)
        require(totalDiscount <= totalBase) { "Diskon melebihi nilai penjualan sebelum diskon." }

        if (totalDiscountRupiah == 0L) return lines.associate { it.transactionItemId to 0L }
        require(totalBase > ZERO) { "Diskon tidak dapat dialokasikan ke nilai penjualan nol." }

        data class Share(val id: Long, val floor: BigInteger, val remainder: BigInteger)
        val shares = lines.map { line ->
            val numerator = totalDiscount.multiply(BigInteger.valueOf(line.lineTotalRupiah))
            val qr = numerator.divideAndRemainder(totalBase)
            Share(line.transactionItemId, qr[0], qr[1])
        }
        val result = shares.associate { it.id to it.floor }.toMutableMap()
        val floorTotal = shares.fold(ZERO) { sum, share -> sum.add(share.floor) }
        val remainingValue = totalDiscount.subtract(floorTotal)
        // The largest-remainder residual is strictly less than the number of lines.
        // Check the bound before converting through the API-24-compatible Number method.
        check(
            remainingValue.signum() >= 0 &&
                remainingValue < BigInteger.valueOf(lines.size.toLong())
        ) { "Sisa alokasi diskon berada di luar rentang yang diharapkan." }
        val remaining = remainingValue.toInt()
        shares.sortedWith(compareByDescending<Share> { it.remainder }.thenBy { it.id })
            .take(remaining)
            .forEach { share -> result[share.id] = result.getValue(share.id).add(BigInteger.ONE) }

        val reconciled = result.values.fold(ZERO) { sum, amount -> sum.add(amount) }
        check(reconciled == totalDiscount) { "Alokasi diskon tidak merekonsiliasi nilai header." }
        return result.mapValues { (_, value) ->
            // Each allocation is non-negative and bounded by the Long input discount.
            check(value.signum() >= 0 && value <= totalDiscount) {
                "Nilai alokasi diskon berada di luar rentang Rupiah."
            }
            value.toLong()
        }
    }

    fun resolve(
        transactionDiscountRupiah: Long,
        lines: List<ProfitSaleLineInput>
    ): Map<Long, Long> {
        require(lines.isNotEmpty())
        val provided = lines.count { it.lineDiscountRupiah != null }
        return when (provided) {
            lines.size -> {
                val total = lines.fold(0L) { sum, line ->
                    Math.addExact(sum, line.lineDiscountRupiah!!)
                }
                require(total == transactionDiscountRupiah) {
                    "Alokasi diskon item tidak sama dengan diskon transaksi."
                }
                lines.associate { it.transactionItemId to it.lineDiscountRupiah!! }
            }
            0 -> allocate(
                transactionDiscountRupiah,
                lines.map { DiscountAllocationBase(it.transactionItemId, it.lineTotalRupiah) }
            )
            else -> throw IllegalArgumentException(
                "Alokasi diskon historis bercampur antara tersedia dan tidak tersedia."
            )
        }
    }
}
