package id.berkahtigaputeri.basicpos.ui.cashier

import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class CashierLockedScreenTest {
    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun activationIsPrimaryAndTransactionHistoryRemainsSecondary() {
        var licensingOpened = false
        var historyOpened = false

        composeRule.setContent {
            MaterialTheme {
                CashierLockedScreen(
                    message = "BERKAH POS belum diaktivasi.",
                    onOpenLicensing = { licensingOpened = true },
                    onOpenHistory = { historyOpened = true }
                )
            }
        }

        composeRule.onNodeWithText("Kasir terkunci").assertIsDisplayed()
        composeRule.onNodeWithTag("cashier.lock.activate")
            .assertIsDisplayed()
            .assertIsEnabled()
        composeRule.onNodeWithText("Buka aktivasi lisensi").assertIsDisplayed()
        composeRule.onNodeWithTag("cashier.lock.history").assertIsDisplayed()

        composeRule.onNodeWithTag("cashier.lock.activate").performClick()
        assertTrue("Primary action must open license activation", licensingOpened)

        composeRule.onNodeWithTag("cashier.lock.history").performClick()
        assertTrue("Secondary action must open transaction history", historyOpened)
    }
}
