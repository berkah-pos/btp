package id.berkahtigaputeri.basicpos.data.repository

import id.berkahtigaputeri.basicpos.data.local.BerkahPosDatabase
import id.berkahtigaputeri.basicpos.data.local.dao.ProfitExpenseProjection
import id.berkahtigaputeri.basicpos.data.local.dao.ProfitInventoryLossEventProjection
import id.berkahtigaputeri.basicpos.data.local.dao.ProfitLossProjection
import id.berkahtigaputeri.basicpos.data.local.dao.ProfitReturnProjection
import id.berkahtigaputeri.basicpos.data.local.dao.ProfitSaleLineProjection
import id.berkahtigaputeri.basicpos.domain.model.SalesPeriodCalculator
import id.berkahtigaputeri.basicpos.domain.model.SalesPeriodType
import id.berkahtigaputeri.basicpos.domain.profit.calculator.OperatingExpenseValidator
import id.berkahtigaputeri.basicpos.domain.profit.calculator.ProductProfitabilityCalculator
import id.berkahtigaputeri.basicpos.domain.profit.calculator.ProfitCalculator
import id.berkahtigaputeri.basicpos.domain.profit.model.ProfitCalculationInput
import id.berkahtigaputeri.basicpos.domain.profit.model.ProfitExpenseCategorySummary
import id.berkahtigaputeri.basicpos.domain.profit.model.ProfitExpenseSummary
import id.berkahtigaputeri.basicpos.domain.profit.model.InventoryLossFacts
import id.berkahtigaputeri.basicpos.domain.profit.model.ProfitIntelligenceSnapshot
import id.berkahtigaputeri.basicpos.domain.profit.model.ProfitOperatingExpenseInput
import id.berkahtigaputeri.basicpos.domain.profit.model.ProfitPeriod
import id.berkahtigaputeri.basicpos.domain.profit.model.ProfitReturnInput
import id.berkahtigaputeri.basicpos.domain.profit.model.ProfitSaleInput
import id.berkahtigaputeri.basicpos.domain.profit.model.ProfitSaleLineInput
import id.berkahtigaputeri.basicpos.domain.profit.model.ProfitTrendPoint
import id.berkahtigaputeri.basicpos.domain.repository.ProfitIntelligenceRepository
import java.util.Calendar
import java.util.TimeZone
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map

/**
 * Room adapter for Profit Intelligence.
 *
 * Each source is queried only inside the requested [startInclusive, endExclusive) window.
 * Sales use the sale timestamp; returns use the return timestamp; expenses use the incurred
 * timestamp and exclude voided rows. No current product HPP or unbounded transaction scan is used.
 */
class ProfitIntelligenceRepositoryImpl(
    database: BerkahPosDatabase,
    private val timeZoneProvider: () -> TimeZone = { TimeZone.getDefault() }
) : ProfitIntelligenceRepository {
    private val dao = database.posDao()
    private val invalidationTracker = database.invalidationTracker
    private val profitCalculator = ProfitCalculator()
    private val productProfitabilityCalculator = ProductProfitabilityCalculator()

    override fun observeProfitIntelligenceDataChanges(): Flow<Unit> =
        invalidationTracker.createFlow(
            "sales_transactions",
            "transaction_items",
            "sales_returns",
            "sales_return_items",
            "operating_expenses",
            "inventory_adjustments"
        ).map { Unit }

    override fun observeProfitIntelligence(period: ProfitPeriod): Flow<ProfitIntelligenceSnapshot> =
        combine(
            dao.observeProfitSaleLinesBetween(
                period.startInclusiveEpochMillis,
                period.endExclusiveEpochMillis
            ),
            dao.observeProfitReturnsBetween(
                period.startInclusiveEpochMillis,
                period.endExclusiveEpochMillis
            ),
            dao.observeProfitExpensesBetween(
                period.startInclusiveEpochMillis,
                period.endExclusiveEpochMillis
            ),
            dao.observeProfitLossBetween(
                period.startInclusiveEpochMillis,
                period.endExclusiveEpochMillis
            ),
            dao.observeProfitInventoryLossEventsBetween(
                period.startInclusiveEpochMillis,
                period.endExclusiveEpochMillis
            )
        ) { saleRows, returnRows, expenseRows, lossProjection, lossEventRows ->
            buildSnapshot(
                period = period,
                saleRows = saleRows,
                returnRows = returnRows,
                expenseRows = expenseRows,
                lossProjection = lossProjection,
                lossEventRows = lossEventRows,
                timeZone = timeZoneProvider()
            )
        }.flowOn(Dispatchers.Default)

    private fun buildSnapshot(
        period: ProfitPeriod,
        saleRows: List<ProfitSaleLineProjection>,
        returnRows: List<ProfitReturnProjection>,
        expenseRows: List<ProfitExpenseProjection>,
        lossProjection: ProfitLossProjection,
        lossEventRows: List<ProfitInventoryLossEventProjection>,
        timeZone: TimeZone
    ): ProfitIntelligenceSnapshot {
        val sales = saleRows.toDomainSales()
        val returns = returnRows.map { it.toDomain() }
        val expenses = expenseRows.map { it.toDomain() }
        val inventoryLossFacts = lossProjection.toInventoryLossFacts()
        val calculationInput = ProfitCalculationInput(
            sales = sales,
            operatingExpenses = expenses,
            returns = returns,
            inventoryLossFacts = inventoryLossFacts
        )
        val summary = profitCalculator.calculate(calculationInput)
        val products = productProfitabilityCalculator.calculate(
            lines = summary.resolvedLines,
            returns = returns
        )
        val expenseSummary = expenseRows.toExpenseSummary()
        val trend = buildDailyTrend(
            period = period,
            saleRows = saleRows,
            returnRows = returnRows,
            expenseRows = expenseRows,
            lossEventRows = lossEventRows,
            timeZone = timeZone
        )

        val unattributedSaleRevenue = summary.resolvedLines
            .filter { it.productId == null }
            .fold(0L) { total, row -> Math.addExact(total, row.netSalesRupiah) }
        val unattributedReturnRevenue = returns
            .filter { it.productId == null }
            .fold(0L) { total, row -> Math.addExact(total, row.salesReversalRupiah) }
        val unattributedNetSales = Math.subtractExact(
            unattributedSaleRevenue,
            unattributedReturnRevenue
        )
        val unattributedSaleCogs = summary.resolvedLines
            .filter { it.productId == null }
            .fold(0L) { total, row ->
                row.knownCogsRupiah?.let { Math.addExact(total, it) } ?: total
            }
        val unattributedReturnCogs = returns
            .filter { it.productId == null && it.restocked && it.costReversalRupiah != null }
            .fold(0L) { total, row ->
                Math.addExact(total, row.costReversalRupiah!!)
            }
        val unattributedKnownCogs = Math.subtractExact(
            unattributedSaleCogs,
            unattributedReturnCogs
        )

        return ProfitIntelligenceSnapshot(
            period = period,
            summary = summary,
            products = products,
            expenses = expenseSummary,
            trend = trend,
            unattributedNetSalesRupiah = unattributedNetSales,
            unattributedKnownCogsRupiah = unattributedKnownCogs
        )
    }

    private fun List<ProfitSaleLineProjection>.toDomainSales(): List<ProfitSaleInput> =
        groupBy { it.transactionId }
            .values
            .map { rows ->
                val header = rows.first()
                require(rows.all {
                    it.transactionCreatedAtEpochMillis == header.transactionCreatedAtEpochMillis &&
                        it.transactionSubtotalRupiah == header.transactionSubtotalRupiah &&
                        it.transactionDiscountRupiah == header.transactionDiscountRupiah
                }) {
                    "Snapshot header transaksi tidak konsisten pada rincian penjualan."
                }
                ProfitSaleInput(
                    transactionId = header.transactionId,
                    subtotalRupiah = header.transactionSubtotalRupiah,
                    discountRupiah = header.transactionDiscountRupiah,
                    lines = rows.sortedBy { it.transactionItemId }.map { row ->
                        ProfitSaleLineInput(
                            transactionItemId = row.transactionItemId,
                            productId = row.productId,
                            productNameSnapshot = row.productNameSnapshot,
                            quantity = row.quantity,
                            lineTotalRupiah = row.lineTotalRupiah,
                            lineDiscountRupiah = row.lineDiscountRupiah,
                            lineCostRupiah = row.lineCostRupiah,
                            unitCostRupiah = row.unitCostRupiah,
                            costingUnitBasisSnapshot = row.costingUnitBasisSnapshot
                        )
                    }
                )
            }
            .sortedBy { it.transactionId }

    private fun ProfitLossProjection.toInventoryLossFacts() = InventoryLossFacts(
        inventoryLossRupiah = inventoryLossRupiah,
        knownInventoryLossRecordCount = knownInventoryLossRecordCount,
        unknownInventoryLossQuantity = unknownInventoryLossQuantity
    )

    /**
     * Maps only persisted LOSS events. A NULL financial amount remains unknown and contributes
     * quantity only; an explicit zero remains a known record.
     */
    private fun List<ProfitInventoryLossEventProjection>.toInventoryLossFacts() =
        InventoryLossFacts(
            inventoryLossRupiah = fold(0L) { total, row ->
                row.financialLossRupiah?.let { Math.addExact(total, it) } ?: total
            },
            knownInventoryLossRecordCount = count { it.financialLossRupiah != null }.toLong(),
            unknownInventoryLossQuantity = fold(0L) { total, row ->
                if (row.financialLossRupiah == null) {
                    Math.addExact(total, row.quantity)
                } else {
                    total
                }
            }
        )

    private fun ProfitReturnProjection.toDomain() = ProfitReturnInput(
        returnItemId = returnItemId,
        sourceTransactionId = sourceTransactionId,
        sourceTransactionItemId = sourceTransactionItemId,
        productId = productId,
        productNameSnapshot = productNameSnapshot,
        quantity = quantity,
        salesReversalRupiah = salesReversalRupiah,
        costReversalRupiah = costReversalRupiah,
        restocked = restocked,
        sourceHppKnown = sourceHppKnown
    )

    private fun ProfitExpenseProjection.toDomain() = ProfitOperatingExpenseInput(
        category = category,
        amountRupiah = amountRupiah
    )

    private fun List<ProfitExpenseProjection>.toExpenseSummary(): ProfitExpenseSummary {
        val categories = groupBy { OperatingExpenseValidator.toDisplayCategory(it.category) }
            .map { (category, rows) ->
                ProfitExpenseCategorySummary(
                    category = category,
                    amountRupiah = rows.fold(0L) { total, row ->
                        Math.addExact(total, row.amountRupiah)
                    },
                    expenseCount = rows.size
                )
            }
            .sortedWith(
                compareByDescending<ProfitExpenseCategorySummary> { it.amountRupiah }
                    .thenBy { it.category.lowercase() }
            )
        val total = fold(0L) { sum, row -> Math.addExact(sum, row.amountRupiah) }
        return ProfitExpenseSummary(
            totalRupiah = total,
            expenseCount = size,
            categories = categories
        )
    }

    private fun buildDailyTrend(
        period: ProfitPeriod,
        saleRows: List<ProfitSaleLineProjection>,
        returnRows: List<ProfitReturnProjection>,
        expenseRows: List<ProfitExpenseProjection>,
        lossEventRows: List<ProfitInventoryLossEventProjection>,
        timeZone: TimeZone
    ): List<ProfitTrendPoint> {
        val salesByDate = saleRows.groupBy {
            SalesPeriodCalculator.localDateKey(it.transactionCreatedAtEpochMillis, timeZone)
        }
        // Return events are grouped by their recorded event timestamp, independently from the
        // source sale date. This preserves the same accounting-period rule in summary and trend.
        val returnsByDate = returnRows.groupBy {
            SalesPeriodCalculator.localDateKey(it.returnCreatedAtEpochMillis, timeZone)
        }
        val expensesByDate = expenseRows.groupBy {
            SalesPeriodCalculator.localDateKey(it.incurredAtEpochMillis, timeZone)
        }
        // LOSS is attributed to when the adjustment was recorded, using the same injected
        // merchant timezone as the other trend event sources.
        val inventoryLossesByDate = lossEventRows.groupBy {
            SalesPeriodCalculator.localDateKey(it.createdAtEpochMillis, timeZone)
        }

        val points = mutableListOf<ProfitTrendPoint>()
        var dayStart = SalesPeriodCalculator.startOfPeriod(
            SalesPeriodType.DAILY,
            period.startInclusiveEpochMillis,
            timeZone
        )
        while (dayStart < period.endExclusiveEpochMillis) {
            val nextDay = Calendar.getInstance(timeZone).apply {
                timeInMillis = dayStart
                add(Calendar.DAY_OF_MONTH, 1)
            }.timeInMillis
            val bucketStart = maxOf(dayStart, period.startInclusiveEpochMillis)
            val bucketEnd = minOf(nextDay, period.endExclusiveEpochMillis)
            val dateKey = SalesPeriodCalculator.localDateKey(dayStart, timeZone)
            if (bucketStart < bucketEnd) {
                val dailySales = salesByDate[dateKey].orEmpty().filter {
                    it.transactionCreatedAtEpochMillis >= bucketStart &&
                        it.transactionCreatedAtEpochMillis < bucketEnd
                }
                val dailyReturns = returnsByDate[dateKey].orEmpty().filter {
                    it.returnCreatedAtEpochMillis >= bucketStart &&
                        it.returnCreatedAtEpochMillis < bucketEnd
                }.map { it.toDomain() }
                val dailyExpenses = expensesByDate[dateKey].orEmpty().filter {
                    it.incurredAtEpochMillis >= bucketStart &&
                        it.incurredAtEpochMillis < bucketEnd
                }.map { it.toDomain() }
                val dailyInventoryLossFacts = inventoryLossesByDate[dateKey].orEmpty()
                    .filter {
                        it.createdAtEpochMillis >= bucketStart &&
                            it.createdAtEpochMillis < bucketEnd
                    }
                    .toInventoryLossFacts()
                val dailySummary = profitCalculator.calculate(
                    ProfitCalculationInput(
                        sales = dailySales.toDomainSales(),
                        operatingExpenses = dailyExpenses,
                        returns = dailyReturns,
                        inventoryLossFacts = dailyInventoryLossFacts
                    )
                )
                points += ProfitTrendPoint(
                    localDate = dateKey,
                    startInclusiveEpochMillis = bucketStart,
                    endExclusiveEpochMillis = bucketEnd,
                    transactionCount = dailySales.map { it.transactionId }.distinct().size,
                    netSalesRupiah = dailySummary.netSalesRupiah,
                    knownCogsRupiah = dailySummary.knownCogsRupiah,
                    costOfGoodsSoldRupiah = dailySummary.costOfGoodsSoldRupiah,
                    partialGrossProfitRupiah = dailySummary.partialGrossProfitRupiah,
                    grossProfitRupiah = dailySummary.grossProfitRupiah,
                    operatingExpenseRupiah = dailySummary.operatingExpenseRupiah,
                    estimatedOperatingProfitRupiah = dailySummary.estimatedOperatingProfitRupiah,
                    hppCoverage = dailySummary.hppCoverage,
                    status = dailySummary.status
                )
            }
            dayStart = nextDay
        }
        return points
    }
}
