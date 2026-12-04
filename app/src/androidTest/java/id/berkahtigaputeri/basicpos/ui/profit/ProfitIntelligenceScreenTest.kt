package id.berkahtigaputeri.basicpos.ui.profit

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.unit.dp
import id.berkahtigaputeri.basicpos.domain.model.SalesPeriodType
import id.berkahtigaputeri.basicpos.domain.profit.model.HppCoverage
import id.berkahtigaputeri.basicpos.domain.profit.model.HppCoverageStatus
import id.berkahtigaputeri.basicpos.domain.profit.model.ProfitCalculationStatus
import id.berkahtigaputeri.basicpos.domain.profit.model.ProfitExpenseCategorySummary
import id.berkahtigaputeri.basicpos.domain.profit.model.ProfitExpenseSummary
import id.berkahtigaputeri.basicpos.domain.profit.model.ProfitIntelligenceSnapshot
import id.berkahtigaputeri.basicpos.domain.profit.model.ProfitPeriod
import id.berkahtigaputeri.basicpos.domain.profit.model.ProfitSummary
import id.berkahtigaputeri.basicpos.domain.profit.model.ProfitTrendPoint
import java.math.BigDecimal
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class ProfitIntelligenceScreenTest {
    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun partialHistoricalHppShowsWarningAndNeverPresentsOperatingProfitAsFinal() {
        composeRule.setContent {
            MaterialTheme {
                ProfitIntelligenceScreen(
                    state = ProfitIntelligenceUiState.Available(partialSnapshot()),
                    selectedPeriod = SalesPeriodType.MONTHLY,
                    onPeriodSelected = {},
                    onOpenFinance = {}
                )
            }
        }

        composeRule.onNodeWithTag("profit.screen")
            .performScrollToNode(hasTestTag("profit.hpp.warning"))
        composeRule.onNodeWithTag("profit.hpp.warning").assertIsDisplayed()
        composeRule.onNodeWithText("HPP sebagian").assertIsDisplayed()

        composeRule.onNodeWithTag("profit.screen")
            .performScrollToNode(hasTestTag("profit.metric.gross-profit"))
        composeRule.onNodeWithTag("profit.metric.gross-profit")
            .assertTextEquals("Sementara Rp 4.000")
        composeRule.onNodeWithTag("profit.metric.operating-profit")
            .assertTextEquals("Belum dapat dihitung")
        composeRule.onAllNodesWithText("Rp 3.000").assertCountEquals(0)
    }


    @Test
    fun unknownHistoricalHppOnReturnsIsNotMislabelledAsNotApplicable() {
        val source = partialSnapshot()
        val notApplicableCoverage = HppCoverage(
            status = HppCoverageStatus.NOT_APPLICABLE,
            coveragePercent = null,
            eligibleNetSalesRupiah = 0L,
            knownHppNetSalesRupiah = 0L,
            knownLineCount = 0,
            unknownLineCount = 0
        )
        val returnsWithUnknownHpp = source.copy(
            summary = source.summary.copy(hppCoverage = notApplicableCoverage),
            trend = source.trend.map { it.copy(hppCoverage = notApplicableCoverage) }
        )

        composeRule.setContent {
            MaterialTheme {
                ProfitIntelligenceScreen(
                    state = ProfitIntelligenceUiState.Available(returnsWithUnknownHpp),
                    selectedPeriod = SalesPeriodType.MONTHLY,
                    onPeriodSelected = {},
                    onOpenFinance = {}
                )
            }
        }

        composeRule.onNodeWithTag("profit.screen")
            .performScrollToNode(hasTestTag("profit.hpp.warning"))
        composeRule.onNodeWithTag("profit.hpp.warning").assertIsDisplayed()
        composeRule.onNodeWithText("HPP sebagian").assertIsDisplayed()
        composeRule.onAllNodesWithTag("profit.hpp.not-applicable").assertCountEquals(0)
    }


    @Test
    fun partialReturnHppOverridesCompleteSaleLineCoverage() {
        val source = partialSnapshot()
        val completeSaleCoverage = HppCoverage(
            status = HppCoverageStatus.COMPLETE,
            coveragePercent = BigDecimal("100.00"),
            eligibleNetSalesRupiah = 10_000L,
            knownHppNetSalesRupiah = 10_000L,
            knownLineCount = 2,
            unknownLineCount = 0
        )
        val snapshot = source.copy(
            summary = source.summary.copy(hppCoverage = completeSaleCoverage),
            trend = source.trend.map { it.copy(hppCoverage = completeSaleCoverage) }
        )

        composeRule.setContent {
            MaterialTheme {
                ProfitIntelligenceScreen(
                    state = ProfitIntelligenceUiState.Available(snapshot),
                    selectedPeriod = SalesPeriodType.MONTHLY,
                    onPeriodSelected = {},
                    onOpenFinance = {}
                )
            }
        }

        composeRule.onNodeWithTag("profit.screen")
            .performScrollToNode(hasTestTag("profit.hpp.warning"))
        composeRule.onNodeWithTag("profit.hpp.warning").assertIsDisplayed()
        composeRule.onNodeWithText("HPP sebagian").assertIsDisplayed()
        composeRule.onAllNodesWithTag("profit.hpp.complete").assertCountEquals(0)
    }


    @Test
    fun noKnownHistoricalHppShowsUnavailableRatherThanPartialCoverage() {
        val source = partialSnapshot()
        val noKnownHpp = HppCoverage(
            status = HppCoverageStatus.NONE,
            coveragePercent = null,
            eligibleNetSalesRupiah = 10_000L,
            knownHppNetSalesRupiah = 0L,
            knownLineCount = 0,
            unknownLineCount = 2
        )
        val snapshot = source.copy(
            summary = source.summary.copy(
                knownCogsRupiah = 0L,
                partialGrossProfitRupiah = 10_000L,
                hppCoverage = noKnownHpp
            ),
            trend = source.trend.map {
                it.copy(
                    knownCogsRupiah = 0L,
                    partialGrossProfitRupiah = 10_000L,
                    hppCoverage = noKnownHpp
                )
            },
            unattributedKnownCogsRupiah = 0L
        )

        composeRule.setContent {
            MaterialTheme {
                ProfitIntelligenceScreen(
                    state = ProfitIntelligenceUiState.Available(snapshot),
                    selectedPeriod = SalesPeriodType.MONTHLY,
                    onPeriodSelected = {},
                    onOpenFinance = {}
                )
            }
        }

        composeRule.onNodeWithTag("profit.screen")
            .performScrollToNode(hasTestTag("profit.hpp.missing"))
        composeRule.onNodeWithTag("profit.hpp.missing").assertIsDisplayed()
        composeRule.onNodeWithText("HPP belum tersedia").assertIsDisplayed()
        composeRule.onAllNodesWithTag("profit.hpp.warning").assertCountEquals(0)
    }


    @Test
    fun noTransactionsHasAnExplicitEmptyStateWithoutSampleStatistics() {
        composeRule.setContent {
            MaterialTheme {
                ProfitIntelligenceScreen(
                    state = ProfitIntelligenceUiState.Empty(emptySnapshot()),
                    selectedPeriod = SalesPeriodType.MONTHLY,
                    onPeriodSelected = {},
                    onOpenFinance = {}
                )
            }
        }

        composeRule.onNodeWithTag("profit.no-transactions").assertIsDisplayed()
        composeRule.onNodeWithText("Belum ada transaksi pada periode ini.").assertIsDisplayed()
        composeRule.onNodeWithTag("profit.screen")
            .performScrollToNode(hasTestTag("profit.expenses.empty"))
        composeRule.onNodeWithTag("profit.expenses.empty").assertIsDisplayed()
    }

    @Test
    fun errorStateIsVisible() {
        composeRule.setContent {
            MaterialTheme {
                ProfitIntelligenceScreen(
                    state = ProfitIntelligenceUiState.Error("Penyimpanan lokal tidak tersedia."),
                    selectedPeriod = SalesPeriodType.MONTHLY,
                    onPeriodSelected = {},
                    onOpenFinance = {}
                )
            }
        }
        composeRule.onNodeWithTag("profit.error").assertIsDisplayed()
        composeRule.onNodeWithText("Penyimpanan lokal tidak tersedia.").assertIsDisplayed()
    }

    @Test
    fun loadingStateIsVisible() {
        composeRule.setContent {
            MaterialTheme {
                ProfitIntelligenceScreen(
                    state = ProfitIntelligenceUiState.Loading,
                    selectedPeriod = SalesPeriodType.MONTHLY,
                    onPeriodSelected = {},
                    onOpenFinance = {}
                )
            }
        }
        composeRule.onNodeWithTag("profit.loading").assertIsDisplayed()
    }

    @Test
    fun periodSelectorAndExpenseNavigationHaveRealCallbacks() {
        var selectedPeriod = SalesPeriodType.MONTHLY
        var openedFinance = false
        composeRule.setContent {
            MaterialTheme {
                ProfitIntelligenceScreen(
                    state = ProfitIntelligenceUiState.Available(partialSnapshot()),
                    selectedPeriod = selectedPeriod,
                    onPeriodSelected = { selectedPeriod = it },
                    onOpenFinance = { openedFinance = true }
                )
            }
        }

        composeRule.onNodeWithTag("profit.period.DAILY").performClick()
        composeRule.runOnIdle { assertEquals(SalesPeriodType.DAILY, selectedPeriod) }

        composeRule.onNodeWithTag("profit.screen")
            .performScrollToNode(hasTestTag("profit.expenses.manage"))
        composeRule.onNodeWithTag("profit.expenses.manage").performClick()
        composeRule.runOnIdle { assertTrue(openedFinance) }
    }

    @Test
    fun screenRemainsComposedInANarrowPhoneViewport() {
        composeRule.setContent {
            MaterialTheme {
                Box(modifier = androidx.compose.ui.Modifier.width(320.dp)) {
                    ProfitIntelligenceScreen(
                        state = ProfitIntelligenceUiState.Available(partialSnapshot()),
                        selectedPeriod = SalesPeriodType.MONTHLY,
                        onPeriodSelected = {},
                        onOpenFinance = {}
                    )
                }
            }
        }

        composeRule.onNodeWithTag("profit.data-source").assertIsDisplayed()
        composeRule.onNodeWithTag("profit.period.selector").assertIsDisplayed()
    }

    private fun partialSnapshot(): ProfitIntelligenceSnapshot {
        val period = ProfitPeriod(1_801_209_600_000L, 1_801_296_000_000L)
        val coverage = HppCoverage(
            status = HppCoverageStatus.PARTIAL,
            coveragePercent = BigDecimal("60.00"),
            eligibleNetSalesRupiah = 10_000L,
            knownHppNetSalesRupiah = 6_000L,
            knownLineCount = 1,
            unknownLineCount = 1
        )
        val summary = ProfitSummary(
            status = ProfitCalculationStatus.PARTIAL,
            netSalesRupiah = 10_000L,
            knownCogsRupiah = 6_000L,
            costOfGoodsSoldRupiah = null,
            partialGrossProfitRupiah = 4_000L,
            grossProfitRupiah = null,
            grossMarginPercent = null,
            operatingExpenseRupiah = 1_000L,
            estimatedOperatingProfitRupiah = null,
            operatingMarginPercent = null,
            hppCoverage = coverage,
            resolvedLines = emptyList()
        )
        val trend = ProfitTrendPoint(
            localDate = "2026-12-04",
            startInclusiveEpochMillis = period.startInclusiveEpochMillis,
            endExclusiveEpochMillis = period.endExclusiveEpochMillis,
            transactionCount = 1,
            netSalesRupiah = 10_000L,
            knownCogsRupiah = 6_000L,
            costOfGoodsSoldRupiah = null,
            partialGrossProfitRupiah = 4_000L,
            grossProfitRupiah = null,
            operatingExpenseRupiah = 1_000L,
            estimatedOperatingProfitRupiah = null,
            hppCoverage = coverage,
            status = ProfitCalculationStatus.PARTIAL
        )
        return ProfitIntelligenceSnapshot(
            period = period,
            summary = summary,
            products = emptyList(),
            expenses = ProfitExpenseSummary(
                totalRupiah = 1_000L,
                expenseCount = 1,
                categories = listOf(ProfitExpenseCategorySummary("SEWA", 1_000L, 1))
            ),
            trend = listOf(trend),
            unattributedNetSalesRupiah = 10_000L,
            unattributedKnownCogsRupiah = 6_000L
        )
    }

    private fun emptySnapshot(): ProfitIntelligenceSnapshot {
        val period = ProfitPeriod(1_801_209_600_000L, 1_801_296_000_000L)
        val coverage = HppCoverage(
            status = HppCoverageStatus.NOT_APPLICABLE,
            coveragePercent = null,
            eligibleNetSalesRupiah = 0L,
            knownHppNetSalesRupiah = 0L,
            knownLineCount = 0,
            unknownLineCount = 0
        )
        return ProfitIntelligenceSnapshot(
            period = period,
            summary = ProfitSummary(
                status = ProfitCalculationStatus.NO_SALES,
                netSalesRupiah = 0L,
                knownCogsRupiah = 0L,
                costOfGoodsSoldRupiah = null,
                partialGrossProfitRupiah = null,
                grossProfitRupiah = null,
                grossMarginPercent = null,
                operatingExpenseRupiah = 0L,
                estimatedOperatingProfitRupiah = null,
                operatingMarginPercent = null,
                hppCoverage = coverage,
                resolvedLines = emptyList()
            ),
            products = emptyList(),
            expenses = ProfitExpenseSummary(0L, 0, emptyList()),
            trend = emptyList(),
            unattributedNetSalesRupiah = 0L,
            unattributedKnownCogsRupiah = 0L
        )
    }
}
