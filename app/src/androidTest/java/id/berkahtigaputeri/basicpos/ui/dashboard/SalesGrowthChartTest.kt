package id.berkahtigaputeri.basicpos.ui.dashboard

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import id.berkahtigaputeri.basicpos.domain.model.SalesGrowthCalculator
import id.berkahtigaputeri.basicpos.domain.model.SalesGrowthCandle
import id.berkahtigaputeri.basicpos.domain.model.SalesGrowthSummary
import id.berkahtigaputeri.basicpos.domain.model.SalesInsightResult
import id.berkahtigaputeri.basicpos.domain.model.SalesPeriodAggregate
import id.berkahtigaputeri.basicpos.domain.model.SalesPeriodType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class SalesGrowthChartTest {
    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun chartRendersAccessibleSelectableCandlesAndReportsSelection() {
        val candles = listOf(
            candle(start = 1_800_000_000_000L, open = 100_000L, close = 120_000L),
            candle(start = 1_800_086_400_000L, open = 120_000L, close = 90_000L),
            candle(start = 1_800_172_800_000L, open = 90_000L, close = 90_000L)
        )
        var selected by mutableStateOf(candles.first().periodStartEpochMillis)

        composeRule.setContent {
            MaterialTheme {
                SalesGrowthChart(
                    candles = candles,
                    periodType = SalesPeriodType.DAILY,
                    selectedPeriodStart = selected,
                    onCandleSelected = { selected = it }
                )
            }
        }

        val target = candles[1].periodStartEpochMillis
        composeRule.onNodeWithTag("sales-growth-candle-$target").fetchSemanticsNode()
        composeRule.onNodeWithTag("sales-growth-candle-$target").performClick()
        composeRule.runOnIdle {
            assertEquals(target, selected)
        }
    }

    @Test
    fun chartRemainsScrollableAndComposedInsideNarrowViewport() {
        val candles = (0..6).map { index ->
            candle(
                start = 1_800_000_000_000L + index * 86_400_000L,
                open = 100_000L + index * 10_000L,
                close = 110_000L + index * 10_000L
            )
        }

        composeRule.setContent {
            MaterialTheme {
                Box(modifier = Modifier.width(220.dp)) {
                    SalesGrowthChart(
                        candles = candles,
                        periodType = SalesPeriodType.DAILY,
                        selectedPeriodStart = candles.last().periodStartEpochMillis,
                        onCandleSelected = {}
                    )
                }
            }
        }

        composeRule.onNodeWithTag("sales-growth.chart").fetchSemanticsNode()
        candles.forEach { candle ->
            composeRule.onNodeWithTag("sales-growth-candle-${candle.periodStartEpochMillis}").fetchSemanticsNode()
        }
        // The selected latest candle must be brought into the visible scroll viewport.
        composeRule.onNodeWithTag("sales-growth-candle-${candles.last().periodStartEpochMillis}")
            .assertIsDisplayed()
    }

    @Test
    fun periodSelectorAndNoDataCashierActionRemainInteractive() {
        val candle = candle(1_800_000_000_000L, 0L, 0L)
        val summary = SalesGrowthSummary(
            periodType = SalesPeriodType.DAILY,
            generatedAtEpochMillis = candle.selectedEndExclusiveEpochMillis,
            candles = listOf(candle),
            hasRecordedSales = false,
            insight = SalesInsightResult(
                isSufficient = false,
                interpretation = "Data belum cukup untuk menghasilkan analisis yang dapat diandalkan.",
                recommendation = "Catat transaksi aktual.",
                historicalDirection = null
            )
        )
        var selectedPeriod = SalesPeriodType.DAILY
        var openedCashier = false

        composeRule.setContent {
            MaterialTheme {
                SalesGrowthSection(
                    periodType = selectedPeriod,
                    state = SalesGrowthUiState.Empty(
                        summary = summary,
                        selectedCandle = candle,
                        selectedInsight = id.berkahtigaputeri.basicpos.domain.model.SalesInsightEngine
                            .analyzeForCandle(candle, listOf(candle))
                    ),
                    onPeriodSelected = { selectedPeriod = it },
                    onCandleSelected = {},
                    onOpenCashier = { openedCashier = true }
                )
            }
        }

        composeRule.onNodeWithTag("sales-growth-period-WEEKLY").performClick()
        composeRule.runOnIdle { assertEquals(SalesPeriodType.WEEKLY, selectedPeriod) }
        composeRule.onNodeWithTag("sales-growth.open-cashier").performClick()
        composeRule.runOnIdle { assertTrue(openedCashier) }
    }

    private fun candle(start: Long, open: Long, close: Long): SalesGrowthCandle {
        val end = start + 86_400_000L
        val comparisonStart = start - 86_400_000L
        val window = id.berkahtigaputeri.basicpos.domain.model.SalesPeriodWindow(
            periodStartEpochMillis = start,
            periodEndExclusiveEpochMillis = end,
            comparisonStartEpochMillis = comparisonStart,
            comparisonEndExclusiveEpochMillis = start,
            selectedEndExclusiveEpochMillis = end,
            isCurrentPeriodIncomplete = false,
            isComparisonPartial = false,
            hasCommonElapsedCutoff = false
        )
        return SalesGrowthCalculator.createCandle(
            window = window,
            open = SalesPeriodAggregate(
                comparisonStart, start, open, if (open == 0L) 0 else 2
            ),
            close = SalesPeriodAggregate(
                start, end, close, if (close == 0L) 0 else 3
            )
        )
    }
}
