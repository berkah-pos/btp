package id.berkahtigaputeri.basicpos.domain.profit.calculator

import id.berkahtigaputeri.basicpos.domain.profit.model.ProductProfitability
import id.berkahtigaputeri.basicpos.domain.profit.model.ProductProfitabilityInsights
import id.berkahtigaputeri.basicpos.domain.profit.model.ProductProfitabilityStatus

/** Builds factual product insights; partial HPP never participates in final-profit rankings. */
class ProductProfitabilityInsightsCalculator {
    fun calculate(products: List<ProductProfitability>): ProductProfitabilityInsights {
        val complete = products.filter {
            it.status == ProductProfitabilityStatus.COMPLETE && it.grossProfitRupiah != null
        }
        val stableId = compareBy<ProductProfitability> { it.productId }
            .thenBy { it.productName.lowercase() }
        val highestGrossProfit = complete.sortedWith(
            compareByDescending<ProductProfitability> { it.grossProfitRupiah }
                .then(stableId)
        ).firstOrNull()
        val lowestGrossMargin = complete
            .filter { it.grossMarginPercent != null }
            .sortedWith(
                compareBy<ProductProfitability> { it.grossMarginPercent }
                    .then(stableId)
            )
            .firstOrNull()
        val incomplete = products
            .filter { it.status == ProductProfitabilityStatus.PARTIAL || it.grossProfitRupiah == null }
            .sortedWith(stableId)
        val negative = complete
            .filter { it.grossProfitRupiah!! < 0L }
            .sortedWith(
                compareBy<ProductProfitability> { it.grossProfitRupiah }
                    .then(stableId)
            )
        return ProductProfitabilityInsights(
            highestGrossProfit = highestGrossProfit,
            lowestGrossMargin = lowestGrossMargin,
            incompleteHppProducts = incomplete,
            negativeGrossProfitProducts = negative
        )
    }
}
