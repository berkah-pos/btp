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
import id.berkahtigaputeri.basicpos.domain.profit.model.InventoryLossFacts
import id.berkahtigaputeri.basicpos.domain.profit.model.ProfitCalculationStatus
import id.berkahtigaputeri.basicpos.domain.profit.model.ProfitExpenseCategorySummary
import id.berkahtigaputeri.basicpos.domain.profit.model.ProfitExpenseSummary
import id.berkahtigaputeri.basicpos.domain.profit.model.ProfitIntelligenceSnapshot
import id.berkahtigaputeri.basicpos.domain.profit.model.ProfitPeriod
import id.berkahtigaputeri.basicpos.domain.profit.model.ProfitSummary
import id.berkahtigaputeri.basicpos.domain.profit.model.ProductProfitability
import id.berkahtigaputeri.basicpos.domain.profit.model.ProfitTrendPoint
import id.berkahtigaputeri.basicpos.domain.profit.model.ProductProfitabilityInsights
import id.berkahtigaputeri.basicpos.domain.profit.model.ProductProfitabilityStatus
import id.berkahtigaputeri.basicpos.domain.profit.model.ProfitGrowthComparison
import id.berkahtigaputeri.basicpos.domain.profit.model.ProfitMetricComparison
import id.berkahtigaputeri.basicpos.domain.profit.model.ProfitMetricComparisonStatus
import id.berkahtigaputeri.basicpos.domain.profit.model.ProfitMetricIncompleteReason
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
            summary = source.summary.copy(
                hppCoverage = notApplicableCoverage,
                unknownReturnSourceHppQuantity = 1L
            ),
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
            summary = source.summary.copy(
                hppCoverage = completeSaleCoverage,
                unknownReturnCostQuantity = 1L
            ),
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
    fun observationErrorOffersRetryAction() {
        var retried = false
        composeRule.setContent {
            MaterialTheme {
                ProfitIntelligenceScreen(
                    state = ProfitIntelligenceUiState.Error("Penyimpanan lokal tidak tersedia."),
                    selectedPeriod = SalesPeriodType.MONTHLY,
                    onPeriodSelected = {},
                    onOpenFinance = {},
                    onRetryObservation = { retried = true }
                )
            }
        }

        composeRule.onNodeWithTag("profit.retry").performClick()
        composeRule.runOnIdle { assertTrue(retried) }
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
        composeRule.onNodeWithTag("profit.screen")
            .performScrollToNode(hasTestTag("profit.metric.inventory-loss"))
        composeRule.onNodeWithTag("profit.metric.inventory-loss").assertIsDisplayed()
        composeRule.onNodeWithTag("profit.metric.expenses").assertIsDisplayed()
    }

    @Test
    fun equivalentPeriodComparisonKeepsSalesAndProfitMetricsDistinct() {
        val comparison = ProfitGrowthComparison(
            currentPeriod = ProfitPeriod(1_801_209_600_000L, 1_801_296_000_000L),
            previousPeriod = ProfitPeriod(1_801_123_200_000L, 1_801_209_600_000L),
            omzet = ProfitMetricComparison(
                12_000L, 10_000L, 2_000L, BigDecimal("20.00"),
                ProfitMetricComparisonStatus.COMPARABLE
            ),
            grossProfit = ProfitMetricComparison(
                3_000L, 2_500L, 500L, BigDecimal("20.00"),
                ProfitMetricComparisonStatus.COMPARABLE
            ),
            estimatedOperatingProfit = ProfitMetricComparison(
                2_000L, 1_500L, 500L, BigDecimal("33.33"),
                ProfitMetricComparisonStatus.COMPARABLE
            )
        )
        composeRule.setContent {
            MaterialTheme {
                ProfitIntelligenceScreen(
                    state = ProfitIntelligenceUiState.Available(
                        snapshot = partialSnapshot(),
                        comparison = comparison
                    ),
                    selectedPeriod = SalesPeriodType.MONTHLY,
                    onPeriodSelected = {},
                    onOpenFinance = {}
                )
            }
        }
        composeRule.onNodeWithTag("profit.screen")
            .performScrollToNode(hasTestTag("profit.comparison"))
        composeRule.onNodeWithTag("profit.comparison").assertIsDisplayed()
        composeRule.onNodeWithTag("profit.comparison.metric.omzet").assertIsDisplayed()
        composeRule.onNodeWithTag("profit.comparison.metric.gross-profit").assertIsDisplayed()
        composeRule.onNodeWithTag("profit.comparison.metric.operating-profit").assertIsDisplayed()
        composeRule.onAllNodesWithText("Perubahan: +20,00%").assertCountEquals(2)
        composeRule.onAllNodesWithText("Perubahan: +33,33%").assertCountEquals(1)
    }

    @Test
    fun incompleteProfitComparisonNeverDisplaysAFalseGrowthRate() {
        val comparison = ProfitGrowthComparison(
            currentPeriod = ProfitPeriod(1_801_209_600_000L, 1_801_296_000_000L),
            previousPeriod = ProfitPeriod(1_801_123_200_000L, 1_801_209_600_000L),
            omzet = ProfitMetricComparison(
                12_000L, 10_000L, 2_000L, BigDecimal("20.00"),
                ProfitMetricComparisonStatus.COMPARABLE
            ),
            grossProfit = ProfitMetricComparison(
                null, 2_500L, null, null,
                ProfitMetricComparisonStatus.CURRENT_INCOMPLETE,
                currentIncompleteReason = ProfitMetricIncompleteReason.HPP_DATA_INCOMPLETE
            ),
            estimatedOperatingProfit = ProfitMetricComparison(
                null, 1_500L, null, null,
                ProfitMetricComparisonStatus.CURRENT_INCOMPLETE,
                currentIncompleteReason = ProfitMetricIncompleteReason.HPP_DATA_INCOMPLETE
            )
        )
        composeRule.setContent {
            MaterialTheme {
                ProfitIntelligenceScreen(
                    state = ProfitIntelligenceUiState.Available(
                        snapshot = partialSnapshot(),
                        comparison = comparison
                    ),
                    selectedPeriod = SalesPeriodType.MONTHLY,
                    onPeriodSelected = {},
                    onOpenFinance = {}
                )
            }
        }
        composeRule.onNodeWithTag("profit.screen")
            .performScrollToNode(hasTestTag("profit.comparison.metric.gross-profit"))
        composeRule.onAllNodesWithText("Tidak dapat dibandingkan: HPP periode terpilih belum lengkap.")
            .assertCountEquals(2)
        composeRule.onAllNodesWithText("Perubahan: +20,00%").assertCountEquals(1)
        composeRule.onNodeWithTag("profit.comparison.metric.gross-profit.difference")
            .assertTextEquals("Belum dapat dihitung")
    }

    @Test
    fun productInsightsUseCompleteHppForProfitAndMarginRankingsOnly() {
        val products = listOf(
            ProductProfitability(
                rank = 1, productId = 1L, productName = "Produk Alpha",
                netSalesRupiah = 4_000L, knownCogsRupiah = 1_000L,
                partialGrossProfitRupiah = 3_000L, grossProfitRupiah = 3_000L,
                grossMarginPercent = BigDecimal("75.00"), status = ProductProfitabilityStatus.COMPLETE
            ),
            ProductProfitability(
                rank = 2, productId = 2L, productName = "Produk Beta",
                netSalesRupiah = 3_000L, knownCogsRupiah = 2_700L,
                partialGrossProfitRupiah = 300L, grossProfitRupiah = 300L,
                grossMarginPercent = BigDecimal("10.00"), status = ProductProfitabilityStatus.COMPLETE
            ),
            ProductProfitability(
                rank = 3, productId = 3L, productName = "Produk Gamma",
                netSalesRupiah = 2_000L, knownCogsRupiah = 2_500L,
                partialGrossProfitRupiah = -500L, grossProfitRupiah = -500L,
                grossMarginPercent = BigDecimal("-25.00"), status = ProductProfitabilityStatus.COMPLETE
            ),
            ProductProfitability(
                rank = 0, productId = 4L, productName = "Produk Delta",
                netSalesRupiah = 1_000L, knownCogsRupiah = 800L,
                partialGrossProfitRupiah = 200L, grossProfitRupiah = null,
                grossMarginPercent = null, status = ProductProfitabilityStatus.PARTIAL
            )
        )
        val base = partialSnapshot()
        val coverage = base.summary.hppCoverage.copy(
            eligibleNetSalesRupiah = 10_000L,
            knownHppNetSalesRupiah = 7_000L,
            knownLineCount = 3,
            unknownLineCount = 1
        )
        val snapshot = base.copy(
            summary = base.summary.copy(
                knownCogsRupiah = 7_000L,
                partialGrossProfitRupiah = 3_000L,
                hppCoverage = coverage
            ),
            products = products,
            trend = base.trend.map {
                it.copy(knownCogsRupiah = 7_000L, partialGrossProfitRupiah = 3_000L, hppCoverage = coverage)
            },
            unattributedNetSalesRupiah = 0L,
            unattributedKnownCogsRupiah = 0L
        )
        val insights = ProductProfitabilityInsights(
            highestGrossProfit = products[0],
            lowestGrossMargin = products[2],
            incompleteHppProducts = listOf(products[3]),
            negativeGrossProfitProducts = listOf(products[2])
        )
        composeRule.setContent {
            MaterialTheme {
                ProfitIntelligenceScreen(
                    state = ProfitIntelligenceUiState.Available(
                        snapshot = snapshot,
                        productInsights = insights
                    ),
                    selectedPeriod = SalesPeriodType.MONTHLY,
                    onPeriodSelected = {},
                    onOpenFinance = {}
                )
            }
        }
        composeRule.onNodeWithTag("profit.screen")
            .performScrollToNode(hasTestTag("profit.products.insights"))
        composeRule.onNodeWithTag("profit.insight.highest-gross-profit").assertIsDisplayed()
        composeRule.onNodeWithText("Produk Alpha: Rp 3.000").assertIsDisplayed()
        composeRule.onNodeWithTag("profit.insight.lowest-margin").assertIsDisplayed()
        composeRule.onNodeWithText("Produk Gamma: -25,00%").assertIsDisplayed()
        composeRule.onNodeWithText("Produk Delta — HPP sebagian").assertIsDisplayed()
        composeRule.onNodeWithText("Produk Gamma: −Rp 500").assertIsDisplayed()
        composeRule.onAllNodesWithTag("profit.forecast").assertCountEquals(0)
    }

    @Test
    fun completeZeroInventoryLossIsDisplayedAsRupiahWithoutAnIncompleteWarning() {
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
            .performScrollToNode(hasTestTag("profit.metric.inventory-loss"))
        composeRule.onNodeWithText("Kerugian persediaan").assertIsDisplayed()
        composeRule.onNodeWithTag("profit.metric.inventory-loss").assertTextEquals("Rp 0")
        composeRule.onAllNodesWithTag("profit.inventory-loss.warning").assertCountEquals(0)
    }

    @Test
    fun positiveKnownInventoryLossIsSeparateFromOperatingExpenses() {
        val snapshot = withInventoryLossFacts(partialSnapshot(), InventoryLossFacts(2_500L, 1L, 0L))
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
            .performScrollToNode(hasTestTag("profit.metric.inventory-loss"))
        composeRule.onNodeWithTag("profit.metric.inventory-loss").assertTextEquals("Rp 2.500")
        composeRule.onNodeWithTag("profit.metric.expenses").assertTextEquals("Rp 1.000")
        composeRule.onNodeWithText("Kerugian persediaan").assertIsDisplayed()
        composeRule.onNodeWithText("Biaya operasional").assertIsDisplayed()
        composeRule.onAllNodesWithTag("profit.inventory-loss.warning").assertCountEquals(0)
    }

    @Test
    fun unknownInventoryLossQuantityShowsAnIndependentWarningAndMeaningfulQuantity() {
        val snapshot = withInventoryLossFacts(partialSnapshot(), InventoryLossFacts(1_000L, 1L, 3L))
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
            .performScrollToNode(hasTestTag("profit.inventory-loss.warning"))
        composeRule.onNodeWithTag("profit.inventory-loss.warning").assertIsDisplayed()
        composeRule.onNodeWithText("Jumlah yang belum dinilai: 3.", substring = true).assertIsDisplayed()
        composeRule.onNodeWithTag("profit.metric.inventory-loss")
            .assertTextEquals("Diketahui Rp 1.000")
    }

    @Test
    fun knownPartialInventoryLossIsNeverPresentedAsComplete() {
        val snapshot = withInventoryLossFacts(partialSnapshot(), InventoryLossFacts(1_000L, 1L, 2L))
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
            .performScrollToNode(hasTestTag("profit.metric.inventory-loss"))
        composeRule.onNodeWithTag("profit.metric.inventory-loss")
            .assertTextEquals("Diketahui Rp 1.000")
        composeRule.onNodeWithTag("profit.inventory-loss.warning").assertIsDisplayed()
        composeRule.onAllNodesWithText("Kerugian persediaan lengkap").assertCountEquals(0)
    }

    @Test
    fun missingLossFactsAreUnavailableAndDoNotInventZeroOrUnknownQuantity() {
        val source = partialSnapshot()
        val snapshot = source.copy(
            summary = source.summary.copy(inventoryLossFacts = null)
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
            .performScrollToNode(hasTestTag("profit.metric.inventory-loss"))
        composeRule.onNodeWithTag("profit.metric.inventory-loss").assertTextEquals("Belum tersedia")
        composeRule.onNodeWithTag("profit.inventory-loss.warning").assertIsDisplayed()
        composeRule.onAllNodesWithText("Jumlah yang belum dinilai:", substring = true)
            .assertCountEquals(0)
    }

    @Test
    fun incompleteInventoryLossWithholdsOperatingProfitAndMarginEvenIfSnapshotContainsValues() {
        val source = partialSnapshot()
        val snapshot = withInventoryLossFacts(
            source.copy(
                summary = source.summary.copy(
                    estimatedOperatingProfitRupiah = 7_000L,
                    operatingMarginPercent = BigDecimal("70.00")
                )
            ),
            InventoryLossFacts(1_000L, 1L, 2L)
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
            .performScrollToNode(hasTestTag("profit.metric.operating-profit"))
        composeRule.onNodeWithTag("profit.metric.operating-profit")
            .assertTextEquals("Belum dapat dihitung")
        composeRule.onNodeWithTag("profit.metric.operating-margin")
            .assertTextEquals("Belum dapat dihitung")
        composeRule.onNodeWithTag("profit.inventory-loss.warning").assertIsDisplayed()
    }

    @Test
    fun grossProfitAndCompleteHppRemainVisibleWhenOnlyInventoryLossIsIncomplete() {
        val source = partialSnapshot()
        val completeHpp = source.summary.hppCoverage.copy(
            status = HppCoverageStatus.COMPLETE,
            coveragePercent = BigDecimal("100.00"),
            eligibleNetSalesRupiah = 10_000L,
            knownHppNetSalesRupiah = 6_000L,
            knownLineCount = 2,
            unknownLineCount = 0
        )
        val snapshot = withInventoryLossFacts(
            source.copy(
                summary = source.summary.copy(
                    status = ProfitCalculationStatus.PARTIAL,
                    costOfGoodsSoldRupiah = 6_000L,
                    grossProfitRupiah = 4_000L,
                    grossMarginPercent = BigDecimal("40.00"),
                    hppCoverage = completeHpp
                )
            ),
            InventoryLossFacts(500L, 1L, 2L)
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
            .performScrollToNode(hasTestTag("profit.metric.gross-profit"))
        composeRule.onNodeWithTag("profit.metric.gross-profit").assertTextEquals("Rp 4.000")

        composeRule.onNodeWithTag("profit.screen")
            .performScrollToNode(hasTestTag("profit.hpp.complete"))
        composeRule.onNodeWithTag("profit.hpp.complete").assertIsDisplayed()

        composeRule.onNodeWithTag("profit.screen")
            .performScrollToNode(hasTestTag("profit.inventory-loss.warning"))
        composeRule.onNodeWithTag("profit.inventory-loss.warning").assertIsDisplayed()

        composeRule.onNodeWithTag("profit.screen")
            .performScrollToNode(hasTestTag("profit.metric.operating-profit"))
        composeRule.onNodeWithTag("profit.metric.operating-profit")
            .assertTextEquals("Belum dapat dihitung")
    }

    @Test
    fun hppAndInventoryLossWarningsRemainIndependent() {
        val snapshot = withInventoryLossFacts(partialSnapshot(), InventoryLossFacts(1_000L, 1L, 2L))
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
            .performScrollToNode(hasTestTag("profit.inventory-loss.warning"))
        composeRule.onNodeWithTag("profit.inventory-loss.warning").assertIsDisplayed()
        composeRule.onNodeWithText("Kerugian persediaan belum lengkap").assertIsDisplayed()

        composeRule.onNodeWithTag("profit.screen")
            .performScrollToNode(hasTestTag("profit.hpp.warning"))
        composeRule.onNodeWithTag("profit.hpp.warning").assertIsDisplayed()
        composeRule.onNodeWithText("HPP sebagian").assertIsDisplayed()
    }

    @Test
    fun noSalesPeriodWithRecordedExpensesAndLossShowsDeductionsAndQualifiedResult() {
        val base = emptySnapshot()
        val summary = base.summary.copy(
            operatingExpenseRupiah = 1_000L,
            estimatedOperatingProfitRupiah = -3_000L,
            inventoryLossFacts = InventoryLossFacts(2_000L, 1L, 0L)
        )
        val trend = ProfitTrendPoint(
            localDate = "2026-12-04",
            startInclusiveEpochMillis = base.period.startInclusiveEpochMillis,
            endExclusiveEpochMillis = base.period.endExclusiveEpochMillis,
            transactionCount = 0,
            netSalesRupiah = 0L,
            knownCogsRupiah = 0L,
            costOfGoodsSoldRupiah = null,
            partialGrossProfitRupiah = null,
            grossProfitRupiah = null,
            operatingExpenseRupiah = 1_000L,
            estimatedOperatingProfitRupiah = -3_000L,
            hppCoverage = base.summary.hppCoverage,
            status = ProfitCalculationStatus.NO_SALES
        )
        val snapshot = base.copy(
            summary = summary,
            expenses = ProfitExpenseSummary(
                totalRupiah = 1_000L,
                expenseCount = 1,
                categories = listOf(ProfitExpenseCategorySummary("SEWA", 1_000L, 1))
            ),
            trend = listOf(trend)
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

        composeRule.onNodeWithTag("profit.no-sales.with-deductions").assertIsDisplayed()
        composeRule.onNodeWithText("Tidak ada penjualan pada periode ini.").assertIsDisplayed()
        composeRule.onNodeWithTag("profit.screen")
            .performScrollToNode(hasTestTag("profit.metric.inventory-loss"))
        composeRule.onNodeWithTag("profit.metric.expenses").assertTextEquals("Rp 1.000")
        composeRule.onNodeWithTag("profit.metric.inventory-loss").assertTextEquals("Rp 2.000")
        composeRule.onNodeWithTag("profit.metric.operating-profit").assertTextEquals("−Rp 3.000")
        composeRule.onAllNodesWithTag("profit.inventory-loss.warning").assertCountEquals(0)
    }

    @Test
    fun noSalesPeriodWithoutActivityRetainsExplicitEmptyStateAndKnownZeroLoss() {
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
            .performScrollToNode(hasTestTag("profit.metric.inventory-loss"))
        composeRule.onNodeWithTag("profit.metric.inventory-loss").assertTextEquals("Rp 0")

        composeRule.onNodeWithTag("profit.screen")
            .performScrollToNode(hasTestTag("profit.expenses.empty"))
        composeRule.onNodeWithTag("profit.expenses.empty").assertIsDisplayed()
        composeRule.onAllNodesWithTag("profit.inventory-loss.warning").assertCountEquals(0)
    }

    @Test
    fun inventoryLossIncompleteComparisonExplainsTheActualMissingInput() {
        val comparison = ProfitGrowthComparison(
            currentPeriod = ProfitPeriod(1_801_209_600_000L, 1_801_296_000_000L),
            previousPeriod = ProfitPeriod(1_801_123_200_000L, 1_801_209_600_000L),
            omzet = ProfitMetricComparison(
                12_000L, 10_000L, 2_000L, BigDecimal("20.00"),
                ProfitMetricComparisonStatus.COMPARABLE
            ),
            grossProfit = ProfitMetricComparison(
                3_000L, 2_500L, 500L, BigDecimal("20.00"),
                ProfitMetricComparisonStatus.COMPARABLE
            ),
            estimatedOperatingProfit = ProfitMetricComparison(
                null, 1_500L, null, null,
                ProfitMetricComparisonStatus.CURRENT_INCOMPLETE,
                currentIncompleteReason = ProfitMetricIncompleteReason.INVENTORY_LOSS_DATA_INCOMPLETE
            )
        )
        val snapshot = withInventoryLossFacts(partialSnapshot(), InventoryLossFacts(500L, 1L, 1L))
        composeRule.setContent {
            MaterialTheme {
                ProfitIntelligenceScreen(
                    state = ProfitIntelligenceUiState.Available(snapshot, comparison),
                    selectedPeriod = SalesPeriodType.MONTHLY,
                    onPeriodSelected = {},
                    onOpenFinance = {}
                )
            }
        }

        composeRule.onNodeWithTag("profit.screen")
            .performScrollToNode(hasTestTag("profit.comparison.metric.operating-profit"))
        composeRule.onNodeWithTag("profit.comparison.metric.operating-profit.status")
            .assertTextEquals("Tidak dapat dibandingkan: data kerugian persediaan periode terpilih belum lengkap.")
    }

    @Test
    fun sourceDisclosureRemainsVisibleWithExactIndonesianWording() {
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

        composeRule.onNodeWithTag("profit.data-source")
            .assertTextEquals("Berdasarkan transaksi yang tersimpan di perangkat.")
    }

    private fun withInventoryLossFacts(
        snapshot: ProfitIntelligenceSnapshot,
        facts: InventoryLossFacts
    ): ProfitIntelligenceSnapshot = snapshot.copy(
        summary = snapshot.summary.copy(inventoryLossFacts = facts)
    )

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
            resolvedLines = emptyList(),
            inventoryLossFacts = InventoryLossFacts(0L, 0L, 0L)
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
                resolvedLines = emptyList(),
                inventoryLossFacts = InventoryLossFacts(0L, 0L, 0L)
            ),
            products = emptyList(),
            expenses = ProfitExpenseSummary(0L, 0, emptyList()),
            trend = emptyList(),
            unattributedNetSalesRupiah = 0L,
            unattributedKnownCogsRupiah = 0L
        )
    }
}
