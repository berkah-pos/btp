package id.berkahtigaputeri.basicpos

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToIndex
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** Exercises the cashier-facing reconciliation destination through the production NavHost. */
@RunWith(AndroidJUnit4::class)
class QrisReconciliationNavigationTest {
    @get:Rule
    val composeRule = createAndroidComposeRule<MainActivity>()

    @Test
    fun transactionsActionOpensTheReconciliationScreen() {
        openReconciliationScreen()

        composeRule.onNodeWithTag("qris_reconciliation.screen").assertIsDisplayed()
        composeRule.onNodeWithText("Transaksi QRIS menunggu verifikasi").assertIsDisplayed()
        composeRule.onNodeWithText("Catatan statement manual")
            .performScrollTo()
            .assertIsDisplayed()
    }

    @Test
    fun reconciliationScreenShowsManualAttestationAndHistorySections() {
        openReconciliationScreen()

        composeRule.onNodeWithText("Catatan statement manual")
            .performScrollTo()
            .assertIsDisplayed()
        composeRule.onNodeWithTag("qris_reconciliation.manual.attestation")
            .performScrollTo()
            .assertIsDisplayed()
        composeRule.onNodeWithTag("qris_reconciliation.screen")
            .performScrollToIndex(5)
        composeRule.onNodeWithText("Riwayat rekonsiliasi").assertIsDisplayed()
    }

    private fun openReconciliationScreen() {
        composeRule.onNodeWithTag("nav.transactions").performClick()
        composeRule.onNodeWithTag("transactions.open-qris-reconciliation")
            .assertIsDisplayed()
            .performClick()

        composeRule.waitUntil(timeoutMillis = 10_000L) {
            composeRule.onAllNodesWithTag("qris_reconciliation.screen")
                .fetchSemanticsNodes().isNotEmpty()
        }
    }
}
