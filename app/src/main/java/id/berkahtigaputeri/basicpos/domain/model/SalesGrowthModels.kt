package id.berkahtigaputeri.basicpos.domain.model

import java.math.BigDecimal

enum class SalesPeriodType(val historyCount: Int, val label: String) {
    DAILY(7, "Harian"),
    WEEKLY(8, "Mingguan"),
    MONTHLY(12, "Bulanan")
}

enum class SalesGrowthComparisonState {
    POSITIVE,
    NEGATIVE,
    UNCHANGED,
    ZERO_BASELINE_NO_SALES,
    ZERO_BASELINE_WITH_SALES
}

data class SalesDailyAggregate(
    val localDate: String,
    val cutoffSegment: Int,
    val salesAmountRupiah: Long,
    val transactionCount: Long
)

data class SalesPeriodWindow(
    val periodStartEpochMillis: Long,
    val periodEndExclusiveEpochMillis: Long,
    val comparisonStartEpochMillis: Long,
    val comparisonEndExclusiveEpochMillis: Long,
    val selectedEndExclusiveEpochMillis: Long,
    val isCurrentPeriodIncomplete: Boolean,
    val isComparisonPartial: Boolean,
    val hasCommonElapsedCutoff: Boolean
)

data class SalesPeriodAggregate(
    val periodStartEpochMillis: Long,
    val periodEndExclusiveEpochMillis: Long,
    val salesAmountRupiah: Long,
    val transactionCount: Long
)

data class SalesGrowthCandle(
    val periodStartEpochMillis: Long,
    val periodEndExclusiveEpochMillis: Long,
    val comparisonStartEpochMillis: Long,
    val comparisonEndExclusiveEpochMillis: Long,
    val selectedEndExclusiveEpochMillis: Long,
    val openSalesAmountRupiah: Long,
    val closeSalesAmountRupiah: Long,
    val differenceRupiah: Long,
    val growthPercentage: BigDecimal?,
    val comparisonState: SalesGrowthComparisonState,
    val openTransactionCount: Long,
    val closeTransactionCount: Long,
    val openAverageSalesPerTransactionRupiah: BigDecimal?,
    val closeAverageSalesPerTransactionRupiah: BigDecimal?,
    val isCurrentPeriodIncomplete: Boolean,
    val isComparisonPartial: Boolean,
    val hasCommonElapsedCutoff: Boolean
)

data class SalesGrowthSummary(
    val periodType: SalesPeriodType,
    val generatedAtEpochMillis: Long,
    val candles: List<SalesGrowthCandle>,
    val hasRecordedSales: Boolean,
    val insight: SalesInsightResult
)
