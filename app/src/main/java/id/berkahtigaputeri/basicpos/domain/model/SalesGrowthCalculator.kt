package id.berkahtigaputeri.basicpos.domain.model

import java.math.BigDecimal
import java.math.RoundingMode
import java.util.TimeZone

object SalesGrowthCalculator {
    private val HUNDRED = BigDecimal("100")

    fun createCandle(
        window: SalesPeriodWindow,
        open: SalesPeriodAggregate,
        close: SalesPeriodAggregate
    ): SalesGrowthCandle {
        require(open.salesAmountRupiah >= 0L) { "Nilai pembanding tidak boleh negatif." }
        require(close.salesAmountRupiah >= 0L) { "Nilai periode terpilih tidak boleh negatif." }
        require(open.transactionCount >= 0L && close.transactionCount >= 0L) {
            "Jumlah transaksi tidak boleh negatif."
        }

        val difference = Math.subtractExact(close.salesAmountRupiah, open.salesAmountRupiah)
        val percentage = if (open.salesAmountRupiah > 0L) {
            BigDecimal.valueOf(difference)
                .multiply(HUNDRED)
                .divide(BigDecimal.valueOf(open.salesAmountRupiah), 1, RoundingMode.HALF_UP)
        } else {
            null
        }
        val state = when {
            open.salesAmountRupiah == 0L && close.salesAmountRupiah == 0L ->
                SalesGrowthComparisonState.ZERO_BASELINE_NO_SALES
            open.salesAmountRupiah == 0L ->
                SalesGrowthComparisonState.ZERO_BASELINE_WITH_SALES
            difference > 0L -> SalesGrowthComparisonState.POSITIVE
            difference < 0L -> SalesGrowthComparisonState.NEGATIVE
            else -> SalesGrowthComparisonState.UNCHANGED
        }

        return SalesGrowthCandle(
            periodStartEpochMillis = window.periodStartEpochMillis,
            periodEndExclusiveEpochMillis = window.periodEndExclusiveEpochMillis,
            comparisonStartEpochMillis = window.comparisonStartEpochMillis,
            comparisonEndExclusiveEpochMillis = window.comparisonEndExclusiveEpochMillis,
            selectedEndExclusiveEpochMillis = window.selectedEndExclusiveEpochMillis,
            openSalesAmountRupiah = open.salesAmountRupiah,
            closeSalesAmountRupiah = close.salesAmountRupiah,
            differenceRupiah = difference,
            growthPercentage = percentage,
            comparisonState = state,
            openTransactionCount = open.transactionCount,
            closeTransactionCount = close.transactionCount,
            openAverageSalesPerTransactionRupiah = average(open.salesAmountRupiah, open.transactionCount),
            closeAverageSalesPerTransactionRupiah = average(close.salesAmountRupiah, close.transactionCount),
            isCurrentPeriodIncomplete = window.isCurrentPeriodIncomplete,
            isComparisonPartial = window.isComparisonPartial,
            hasCommonElapsedCutoff = window.hasCommonElapsedCutoff
        )
    }

    fun buildSummary(
        periodType: SalesPeriodType,
        windows: List<SalesPeriodWindow>,
        dailyAggregates: List<SalesDailyAggregate>,
        generatedAtEpochMillis: Long,
        timeZone: TimeZone = TimeZone.getDefault()
    ): SalesGrowthSummary {
        require(windows.isNotEmpty()) { "Minimal satu periode diperlukan." }
        val candles = windows.map { window ->
            val open = aggregateRange(
                dailyAggregates = dailyAggregates,
                startInclusive = window.comparisonStartEpochMillis,
                endExclusive = window.comparisonEndExclusiveEpochMillis,
                onlyBeforeComparisonCutoff = window.isComparisonPartial,
                timeZone = timeZone
            )
            val close = aggregateRange(
                dailyAggregates = dailyAggregates,
                startInclusive = window.periodStartEpochMillis,
                endExclusive = window.selectedEndExclusiveEpochMillis,
                onlyBeforeComparisonCutoff = false,
                timeZone = timeZone
            )
            createCandle(
                window = window,
                open = SalesPeriodAggregate(
                    window.comparisonStartEpochMillis,
                    window.comparisonEndExclusiveEpochMillis,
                    open.first,
                    open.second
                ),
                close = SalesPeriodAggregate(
                    window.periodStartEpochMillis,
                    window.selectedEndExclusiveEpochMillis,
                    close.first,
                    close.second
                )
            )
        }

        // Open is a real comparison period. A sale recorded only in Open still makes the
        // candle meaningful (for example, a valid -100% comparison when Close is zero).
        val hasRecordedSales = candles.any { candle ->
            candle.openTransactionCount > 0L ||
                candle.closeTransactionCount > 0L ||
                candle.openSalesAmountRupiah > 0L ||
                candle.closeSalesAmountRupiah > 0L
        }
        val latest = candles.last()
        val insight = SalesInsightEngine.analyze(
            SalesInsightInput(
                currentCandle = latest,
                historicalCandles = candles.dropLast(1).takeLast(3)
            )
        )
        return SalesGrowthSummary(
            periodType = periodType,
            generatedAtEpochMillis = generatedAtEpochMillis,
            candles = candles,
            hasRecordedSales = hasRecordedSales,
            insight = insight
        )
    }

    internal fun aggregateRange(
        dailyAggregates: List<SalesDailyAggregate>,
        startInclusive: Long,
        endExclusive: Long,
        onlyBeforeComparisonCutoff: Boolean,
        timeZone: TimeZone = TimeZone.getDefault()
    ): Pair<Long, Long> {
        if (endExclusive <= startInclusive) return 0L to 0L
        val firstDate = SalesPeriodCalculator.localDateKey(startInclusive, timeZone)
        val lastDate = SalesPeriodCalculator.localDateKey(endExclusive - 1L, timeZone)

        return dailyAggregates.asSequence()
            .filter { row ->
                row.localDate >= firstDate &&
                    row.localDate <= lastDate &&
                    (!onlyBeforeComparisonCutoff || row.cutoffSegment == 0)
            }
            .fold(0L to 0L) { total, row ->
                Math.addExact(total.first, row.salesAmountRupiah) to
                    Math.addExact(total.second, row.transactionCount)
            }
    }

    private fun average(amountRupiah: Long, transactionCount: Long): BigDecimal? =
        if (transactionCount <= 0L) {
            null
        } else {
            BigDecimal.valueOf(amountRupiah)
                .divide(BigDecimal.valueOf(transactionCount), 2, RoundingMode.HALF_UP)
        }
}
