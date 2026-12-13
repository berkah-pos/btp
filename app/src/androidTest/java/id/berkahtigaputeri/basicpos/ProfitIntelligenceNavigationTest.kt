package id.berkahtigaputeri.basicpos

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Verifies the real Dashboard action, NavHost route, and on-device data disclosure.
 * The instrumentation runner supplies an isolated Room database for this application test.
 */
@RunWith(AndroidJUnit4::class)
class ProfitIntelligenceNavigationTest {
    @get:Rule
    val composeRule = createAndroidComposeRule<MainActivity>()

    @Test
    fun dashboardActionOpensProfitIntelligenceRoute() {
        // The summary and following LazyColumn items are composed asynchronously after MainActivity starts.
        // Wait for the loaded summary item before scrolling to the later navigation action.
        composeRule.waitUntil(timeoutMillis = 10_000L) {
            composeRule.onAllNodesWithTag(
                "dashboard.pending-qris-count",
                useUnmergedTree = true
            ).fetchSemanticsNodes().isNotEmpty()
        }

        composeRule.onNodeWithTag("dashboard.list")
            .performScrollToNode(hasTestTag("dashboard.open-profit-intelligence"))

        composeRule.waitUntil(timeoutMillis = 10_000L) {
            composeRule.onAllNodesWithTag(
                "dashboard.open-profit-intelligence",
                useUnmergedTree = true
            ).fetchSemanticsNodes().isNotEmpty()
        }

        composeRule.onNodeWithTag("dashboard.open-profit-intelligence", useUnmergedTree = true)
            .performScrollTo()
            .assertIsDisplayed()
            .performClick()

        composeRule.waitUntil(timeoutMillis = 10_000L) {
            composeRule.onAllNodesWithTag("profit.screen")
                .fetchSemanticsNodes().isNotEmpty()
        }

        composeRule.onNodeWithTag("profit.screen").assertIsDisplayed()
        composeRule.onNodeWithTag("profit.data-source")
            .assertTextEquals("Berdasarkan transaksi yang tersimpan di perangkat.")
    }
}
