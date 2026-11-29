package id.berkahtigaputeri.basicpos.domain.model

import java.math.BigDecimal

data class DailyTurnoverObservation(
    val day: PredictiveCalendarDay,
    val turnoverRupiah: Long,
    val transactionCount: Long
)

data class SalesForecastDay(
    val day: PredictiveCalendarDay,
    val turnoverRupiah: Long
)

enum class SalesForecastStatus {
    AVAILABLE,
    INSUFFICIENT_HISTORY,
    NO_RECORDED_SALES
}

enum class SalesForecastMethod(val label: String) {
    SEASONAL_NAIVE("Musiman-naif — observasi lengkap terakhir pada hari yang sama"),
    RECENT_WEEKDAY_MEDIAN("Median terbaru untuk hari yang sama"),
    TRAILING_7_DAY_AVERAGE("Rata-rata bergerak tujuh hari")
}

data class ForecastCandidateScore(
    val method: SalesForecastMethod,
    val maeRupiah: BigDecimal,
    val totalAbsoluteErrorRupiah: BigDecimal,
    val evaluatedDays: Int,
    val validationWindows: Int,
    val validationStartDates: List<String>
)

data class SalesForecastResult(
    val status: SalesForecastStatus,
    val dailyForecasts: List<SalesForecastDay>,
    val totalForecastRupiah: Long?,
    val method: SalesForecastMethod?,
    val historyCoverageDays: Int,
    val coverageStartDate: String?,
    val coverageEndDate: String?,
    val historicalMaeRupiah: BigDecimal?,
    val validationWindowCount: Int,
    val validationDayCount: Int,
    val candidateScores: List<ForecastCandidateScore>,
    val explanation: String
)

data class ProductVelocityInput(
    val productId: Long,
    val productName: String,
    val sku: String?,
    val currentStockQuantity: Long,
    val unitsSold: Long,
    val distinctSalesDates: Long,
    val historyCoverageSufficient: Boolean = true
)

enum class ProductCoverageStatus {
    ELIGIBLE,
    OUT_OF_STOCK,
    NO_RECORDED_SALES,
    INSUFFICIENT_HISTORY,
    INSUFFICIENT_EVIDENCE,
    INVALID_DATA
}

data class ProductSalesVelocityEstimate(
    val productId: Long,
    val productName: String,
    val sku: String?,
    val unitsSoldInWindow: Long,
    val distinctSalesDates: Long,
    val averageUnitsPerCalendarDay: BigDecimal?,
    val currentStockQuantity: Long,
    val estimatedCoverageDays: BigDecimal?,
    val status: ProductCoverageStatus,
    val explanation: String
)

enum class SalesAnomalyMetric(val label: String) {
    TURNOVER("Omzet setelah diskon sebelum pajak"),
    TRANSACTION_COUNT("Jumlah transaksi")
}

data class SalesAnomalyCandidate(
    val day: PredictiveCalendarDay,
    val metric: SalesAnomalyMetric,
    val observedValue: Long,
    val historicalMedian: BigDecimal,
    val modifiedZScore: BigDecimal,
    val baselineObservationCount: Int
)

data class SalesAnomalyAnalysis(
    val evaluatedCandidateDays: Int,
    val eligibleMetricEvaluations: Int,
    val insufficientBaselineEvaluations: Int,
    val zeroMadEvaluations: Int,
    val candidates: List<SalesAnomalyCandidate>
)

data class PredictiveIntelligenceSummary(
    val forecast: SalesForecastResult,
    val productVelocity: List<ProductSalesVelocityEstimate>,
    val anomalies: SalesAnomalyAnalysis
)
