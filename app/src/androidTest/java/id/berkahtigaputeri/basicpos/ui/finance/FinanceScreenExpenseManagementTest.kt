package id.berkahtigaputeri.basicpos.ui.finance

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.unit.dp
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import id.berkahtigaputeri.basicpos.data.local.BerkahPosDatabase
import id.berkahtigaputeri.basicpos.data.repository.PosRepositoryImpl
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class FinanceScreenExpenseManagementTest {
    @get:Rule
    val composeRule = createComposeRule()

    private lateinit var database: BerkahPosDatabase
    private lateinit var viewModel: FinanceViewModel

    @Before
    fun setUp() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        database = Room.inMemoryDatabaseBuilder(context, BerkahPosDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        viewModel = FinanceViewModel(PosRepositoryImpl(database))
        composeRule.setContent {
            MaterialTheme {
                Box(Modifier.width(320.dp).fillMaxHeight()) {
                    FinanceScreen(viewModel)
                }
            }
        }
    }

    @After
    fun tearDown() {
        database.close()
    }

    private fun assertMessageVisible(expectedMessage: String) {
        composeRule.waitUntil(timeoutMillis = 10_000) {
            viewModel.message.value == expectedMessage
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithText(expectedMessage).assertIsDisplayed()
        viewModel.dismissMessage()
        composeRule.waitForIdle()
    }

    /**
     * The first Profit/Loss summary emission replaces the loading item in the LazyColumn.
     * Wait for that initial layout to settle before calculating the scroll position; otherwise
     * the expense action can move after performScrollToNode and remain outside the viewport.
     */
    private fun scrollToExpenseAddAction() {
        composeRule.waitUntil(timeoutMillis = 10_000) {
            viewModel.summary.value != null
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("finance.screen.list")
            .performScrollToNode(hasTestTag("finance.expense.add"))
        composeRule.waitForIdle()
    }

    @Test
    fun expenseCanBeCreatedEditedAndSoftDeletedFromTheComposeFlow() {
        // Keep this CRUD flow independent of the emulator's current date/time zone.
        viewModel.selectCustomPeriod("2000-01-01", "2100-01-01")
        scrollToExpenseAddAction()
        composeRule.onNodeWithTag("finance.expense.add")
            .assertIsDisplayed()
            .performClick()
        composeRule.onNodeWithTag("finance.expense.category").performClick()
        composeRule.onNodeWithTag("finance.expense.category.SEWA").performClick()
        composeRule.onNodeWithTag("finance.expense.date").performClick()
        composeRule.onNodeWithTag("finance.expense.datePicker").assertIsDisplayed()
        composeRule.onNodeWithText("Pilih").performClick()
        composeRule.onNodeWithTag("finance.expense.amount").performTextInput("50000")
        composeRule.onNodeWithTag("finance.expense.description").performTextInput("Sewa awal")
        composeRule.onNodeWithTag("finance.expense.save").performClick()
        assertMessageVisible("Biaya operasional berhasil dicatat.")

        // Read the persisted Room row to use its generated key; the UI flow below
        // still verifies that the newly-created record becomes observable.
        val persistedExpense = runBlocking {
            database.posDao().getAllOperatingExpensesForBackup().single {
                it.description == "Sewa awal" && it.amountRupiah == 50_000L
            }
        }
        val createdExpenseId = persistedExpense.id
        check(createdExpenseId > 0L)
        composeRule.waitUntil(timeoutMillis = 10_000) {
            viewModel.expenses.value.any { it.id == createdExpenseId }
        }

        composeRule.onNodeWithTag("finance.screen.list")
            .performScrollToNode(hasTestTag("finance.expense.edit.$createdExpenseId"))
        composeRule.onNodeWithTag("finance.expense.edit.$createdExpenseId").performClick()
        composeRule.onNodeWithTag("finance.expense.category").performClick()
        composeRule.onNodeWithTag("finance.expense.category.GAJI").performClick()
        composeRule.onNodeWithTag("finance.expense.amount").performTextReplacement("60000")
        composeRule.onNodeWithTag("finance.expense.description").performTextReplacement("Biaya gaji")
        composeRule.onNodeWithTag("finance.expense.save").performClick()
        assertMessageVisible("Biaya operasional berhasil diperbarui.")

        composeRule.waitUntil(timeoutMillis = 10_000) {
            viewModel.expenses.value.any { it.id == createdExpenseId && it.amountRupiah == 60_000L }
        }
        composeRule.onNodeWithTag("finance.screen.list")
            .performScrollToNode(hasTestTag("finance.expense.delete.$createdExpenseId"))
        composeRule.onNodeWithTag("finance.expense.delete.$createdExpenseId").performClick()
        composeRule.onNodeWithTag("finance.expense.confirmDelete").performClick()
        composeRule.waitUntil(timeoutMillis = 10_000) {
            viewModel.expenses.value.any { it.id == createdExpenseId && it.isVoided }
        }
        assertMessageVisible("Biaya dihapus dari perhitungan; jejak audit tetap disimpan.")
        composeRule.onNodeWithTag("finance.screen.list")
            .performScrollToNode(hasTestTag("finance.expense.row.$createdExpenseId"))
        composeRule.onNodeWithText("DIHAPUS • jejak audit tetap disimpan").assertIsDisplayed()
    }

    @Test
    fun expenseFormRejectsZeroAmountAndKeepsEditorOpen() {
        scrollToExpenseAddAction()
        composeRule.onNodeWithTag("finance.expense.add")
            .assertIsDisplayed()
            .performClick()
        composeRule.onNodeWithTag("finance.expense.category").performClick()
        composeRule.onNodeWithTag("finance.expense.category.LISTRIK_AIR").performClick()
        composeRule.onNodeWithTag("finance.expense.amount").performTextInput("0")
        composeRule.onNodeWithTag("finance.expense.save").performClick()
        composeRule.onNodeWithText("Jumlah biaya harus lebih dari nol.").assertIsDisplayed()
        composeRule.onNodeWithTag("finance.expense.save").assertIsDisplayed()
    }
    @Test
    fun profitLossReportUsesDedicatedStatementPanel() {
        composeRule.waitUntil(timeoutMillis = 10_000) {
            viewModel.summary.value != null
        }
        composeRule.onNodeWithTag("finance.screen.list")
            .performScrollToNode(hasTestTag("finance.profit-loss.statement"))
        composeRule.onNodeWithTag("finance.profit-loss.statement").assertIsDisplayed()
    }

    @Test
    fun periodPresetButtonsRemainReachableOnCompactWidth() {
        composeRule.waitUntil(timeoutMillis = 10_000) {
            viewModel.summary.value != null
        }
        composeRule.onNodeWithTag("finance.screen.list")
            .performScrollToNode(hasTestTag("finance.period.presets"))
        composeRule.onNodeWithTag("finance.period.monthly")
            .performScrollTo()
            .assertIsDisplayed()
    }

}
