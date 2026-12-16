package id.berkahtigaputeri.basicpos.ui.dashboard

import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import id.berkahtigaputeri.basicpos.core.money.Rupiah
import id.berkahtigaputeri.basicpos.core.money.formatIdr
import id.berkahtigaputeri.basicpos.domain.model.PredictiveCalendar
import id.berkahtigaputeri.basicpos.domain.model.PredictiveIntelligenceSummary
import id.berkahtigaputeri.basicpos.domain.model.ProductCoverageStatus
import id.berkahtigaputeri.basicpos.domain.model.ProductSalesVelocityEstimate
import id.berkahtigaputeri.basicpos.domain.model.SalesAnomalyAnalysis
import id.berkahtigaputeri.basicpos.domain.model.SalesAnomalyCandidate
import id.berkahtigaputeri.basicpos.domain.model.SalesAnomalyMetric
import id.berkahtigaputeri.basicpos.domain.model.SalesForecastDay
import id.berkahtigaputeri.basicpos.domain.model.SalesForecastMethod
import id.berkahtigaputeri.basicpos.domain.model.SalesForecastResult
import id.berkahtigaputeri.basicpos.domain.model.SalesForecastStatus
import java.math.BigDecimal
import java.util.Calendar
import java.util.TimeZone
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

class PredictiveIntelligenceSectionTest {
    @get:Rule
    val composeRule = createComposeRule()

    private val utc = TimeZone.getTimeZone("UTC")
    private val day = PredictiveCalendar.dayAt(
        Calendar.getInstance(utc).apply {
            clear()
            set(2026, Calendar.JANUARY, 1, 0, 0, 0)
        }.timeInMillis,
        utc
    )

    @Test
    fun loadingStateRenders() {
        composeRule.setContent {
            MaterialTheme {
                PredictiveIntelligenceSection(PredictiveIntelligenceUiState.Loading)
            }
        }
        composeRule.onNodeWithTag("predictive.section").assertIsDisplayed()
        composeRule.onNodeWithText("Analisis berdasarkan transaksi yang tersimpan di perangkat.").assertIsDisplayed()
    }

    @Test
    fun errorStateRenders() {
        composeRule.setContent {
            MaterialTheme {
                PredictiveIntelligenceSection(
                    PredictiveIntelligenceUiState.Error("Analisis gagal dimuat.")
                )
            }
        }
        composeRule.onNodeWithTag("predictive.error").assertIsDisplayed()
        composeRule.onNodeWithText("Analisis gagal dimuat.").assertIsDisplayed()
    }

    @Test
    fun errorStateExposesWorkingRetryAction() {
        var retryCount = 0
        composeRule.setContent {
            MaterialTheme {
                PredictiveIntelligenceSection(
                    state = PredictiveIntelligenceUiState.Error("Analisis gagal dimuat."),
                    onRetry = { retryCount += 1 }
                )
            }
        }

        composeRule.onNodeWithTag("predictive.retry").performClick()
        composeRule.runOnIdle { assertEquals(1, retryCount) }
    }

    @Test
    fun insufficientForecastAndEmptyStockAndAnomalyStatesRender() {
        composeRule.setContent {
            MaterialTheme {
                PredictiveIntelligenceSection(
                    PredictiveIntelligenceUiState.Available(
                        summary(
                            forecast(SalesForecastStatus.INSUFFICIENT_HISTORY, 21),
                            products = emptyList(),
                            anomalies = SalesAnomalyAnalysis(0, 0, 0, 0, emptyList())
                        )
                    )
                )
            }
        }

        composeRule.onNodeWithTag("predictive.forecast.insufficient").assertIsDisplayed()
        composeRule.onNodeWithTag("predictive.stock.empty").assertIsDisplayed()
        composeRule.onNodeWithTag("predictive.anomalies.empty").assertIsDisplayed()
    }

    @Test
    fun noRecordedTransactionsHasDedicatedEmptyState() {
        composeRule.setContent {
            MaterialTheme {
                PredictiveIntelligenceSection(
                    PredictiveIntelligenceUiState.Available(
                        summary(
                            forecast(SalesForecastStatus.INSUFFICIENT_HISTORY, 0),
                            products = emptyList(),
                            anomalies = SalesAnomalyAnalysis(0, 0, 0, 0, emptyList())
                        )
                    )
                )
            }
        }

        composeRule.onNodeWithTag("predictive.forecast.no-sales").assertIsDisplayed()
    }

    @Test
    fun incompleteProductHistoryIsNotPresentedAsNoRecordedSales() {
        val product = ProductSalesVelocityEstimate(
            productId = 9L,
            productName = "Produk baru",
            sku = null,
            unitsSoldInWindow = 0L,
            distinctSalesDates = 0L,
            averageUnitsPerCalendarDay = null,
            currentStockQuantity = 10L,
            estimatedCoverageDays = null,
            status = ProductCoverageStatus.INSUFFICIENT_HISTORY,
            explanation = "Riwayat transaksi belum mencakup seluruh 28 hari kalender yang diperlukan."
        )
        composeRule.setContent {
            MaterialTheme {
                PredictiveIntelligenceSection(
                    PredictiveIntelligenceUiState.Available(
                        PredictiveIntelligenceSummary(
                            forecast = forecast(SalesForecastStatus.INSUFFICIENT_HISTORY, 10),
                            productVelocity = listOf(product),
                            anomalies = SalesAnomalyAnalysis(0, 0, 0, 0, emptyList())
                        )
                    )
                )
            }
        }

        composeRule.onNodeWithText(
            "Riwayat penjualan belum mencakup seluruh 28 hari kalender; status penjualan belum dapat dipastikan."
        ).assertIsDisplayed()
    }

    @Test
    fun zeroStockConditionIsShownWithoutCoverageEstimate() {
        val zeroStock = ProductSalesVelocityEstimate(
            productId = 5L,
            productName = "Susu",
            sku = null,
            unitsSoldInWindow = 12L,
            distinctSalesDates = 4L,
            averageUnitsPerCalendarDay = BigDecimal("0.4286"),
            currentStockQuantity = 0L,
            estimatedCoverageDays = null,
            status = ProductCoverageStatus.OUT_OF_STOCK,
            explanation = "Stok 0."
        )
        composeRule.setContent {
            MaterialTheme {
                PredictiveIntelligenceSection(
                    PredictiveIntelligenceUiState.Available(
                        summary(
                            forecast(SalesForecastStatus.INSUFFICIENT_HISTORY, 21),
                            products = listOf(zeroStock),
                            anomalies = SalesAnomalyAnalysis(0, 0, 0, 0, emptyList())
                        )
                    )
                )
            }
        }

        composeRule.onNodeWithText("Susu: stok 0 unit — tidak dihitung cakupan hari.").assertIsDisplayed()
    }

    @Test
    fun availableForecastFormatsRupiahAndOnlyEligibleCoverageIsCalculated() {
        val future = (1..7).map { offset ->
            SalesForecastDay(PredictiveCalendar.shift(day, offset, utc), 100_000L)
        }
        val eligible = ProductSalesVelocityEstimate(
            productId = 11L,
            productName = "Kopi",
            sku = "KOPI-01",
            unitsSoldInWindow = 14L,
            distinctSalesDates = 5L,
            averageUnitsPerCalendarDay = BigDecimal("0.5000"),
            currentStockQuantity = 7L,
            estimatedCoverageDays = BigDecimal("14.0"),
            status = ProductCoverageStatus.ELIGIBLE,
            explanation = "Estimasi bersyarat."
        )
        val notEligible = eligible.copy(
            productId = 12L,
            productName = "Teh",
            estimatedCoverageDays = null,
            status = ProductCoverageStatus.INSUFFICIENT_EVIDENCE
        )
        val forecast = SalesForecastResult(
            status = SalesForecastStatus.AVAILABLE,
            dailyForecasts = future,
            totalForecastRupiah = 700_000L,
            method = SalesForecastMethod.SEASONAL_NAIVE,
            historyCoverageDays = 56,
            coverageStartDate = "2025-11-06",
            coverageEndDate = "2025-12-31",
            historicalMaeRupiah = BigDecimal("12500.00"),
            validationWindowCount = 4,
            validationDayCount = 28,
            candidateScores = emptyList(),
            explanation = "Pengujian historis kronologis."
        )
        composeRule.setContent {
            MaterialTheme {
                PredictiveIntelligenceSection(
                    PredictiveIntelligenceUiState.Available(
                        summary(forecast, listOf(eligible, notEligible), SalesAnomalyAnalysis(0, 1, 0, 0, emptyList()))
                    )
                )
            }
        }

        composeRule.onNodeWithTag("predictive.forecast.total").assertIsDisplayed()
        composeRule.onNodeWithText(Rupiah.from(700_000L).formatIdr()).assertIsDisplayed()
        composeRule.onNodeWithTag("predictive.stock.product-11").assertIsDisplayed()
        composeRule.onNodeWithText("Estimasi berdasarkan penjualan tercatat").assertIsDisplayed()
        composeRule.onNodeWithTag("predictive.stock.product-12").assertIsDisplayed()
        composeRule.onNodeWithText("Estimasi cakupan: 14,0 hari").assertIsDisplayed()
    }

    @Test
    fun anomalyCandidateShowsObservedMetricAndBaseline() {
        val candidate = SalesAnomalyCandidate(
            day = PredictiveCalendar.shift(day, -1, utc),
            metric = SalesAnomalyMetric.TURNOVER,
            observedValue = 100_000L,
            historicalMedian = BigDecimal("50000"),
            modifiedZScore = BigDecimal("4.2"),
            baselineObservationCount = 8
        )
        composeRule.setContent {
            MaterialTheme {
                PredictiveIntelligenceSection(
                    PredictiveIntelligenceUiState.Available(
                        summary(
                            forecast(SalesForecastStatus.INSUFFICIENT_HISTORY, 0),
                            products = emptyList(),
                            anomalies = SalesAnomalyAnalysis(1, 1, 0, 0, listOf(candidate))
                        )
                    )
                )
            }
        }

        composeRule.onNodeWithText("Teramati: " + Rupiah.from(100_000L).formatIdr()).assertIsDisplayed()
        composeRule.onNodeWithText("Median pembanding: " + Rupiah.from(50_000L).formatIdr()).assertIsDisplayed()
        composeRule.onNodeWithText("Skor deviasi: 4,2 (n=8)").assertIsDisplayed()
    }

    private fun summary(
        forecast: SalesForecastResult,
        products: List<ProductSalesVelocityEstimate>,
        anomalies: SalesAnomalyAnalysis
    ) = PredictiveIntelligenceSummary(forecast, products, anomalies)

    private fun forecast(
        status: SalesForecastStatus,
        historyDays: Int
    ) = SalesForecastResult(
        status = status,
        dailyForecasts = emptyList(),
        totalForecastRupiah = null,
        method = null,
        historyCoverageDays = historyDays,
        coverageStartDate = null,
        coverageEndDate = null,
        historicalMaeRupiah = null,
        validationWindowCount = 0,
        validationDayCount = 0,
        candidateScores = emptyList(),
        explanation = "Belum cukup data."
    )
}
