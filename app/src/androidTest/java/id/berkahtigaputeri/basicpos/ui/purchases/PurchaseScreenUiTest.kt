package id.berkahtigaputeri.basicpos.ui.purchases

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.unit.dp
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import id.berkahtigaputeri.basicpos.data.local.BerkahPosDatabase
import id.berkahtigaputeri.basicpos.data.repository.PosRepositoryImpl
import id.berkahtigaputeri.basicpos.domain.model.Product
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class PurchaseScreenUiTest {
    @get:Rule
    val composeRule = createComposeRule()

    private lateinit var database: BerkahPosDatabase
    private lateinit var repository: PosRepositoryImpl
    private lateinit var viewModel: PurchaseViewModel
    private val viewModelStore = ViewModelStore()

    @Before
    fun setUp() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        database = Room.inMemoryDatabaseBuilder(context, BerkahPosDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        repository = PosRepositoryImpl(database)
        viewModel = ViewModelProvider(
            viewModelStore,
            PurchaseViewModel.Factory(repository)
        )[PurchaseViewModel::class.java]
        composeRule.setContent {
            MaterialTheme {
                Box(Modifier.width(320.dp).fillMaxHeight()) {
                    PurchaseScreen(viewModel)
                }
            }
        }
    }

    @After
    fun tearDown() {
        composeRule.runOnIdle {
            viewModelStore.clear()
        }
        database.close()
    }

    @Test
    fun purchaseDraftShowsExactAcquisitionTotalAndPersistsStockAndHistory() {
        runBlocking {
            repository.saveProduct(
                Product(
                    name = "Air Mineral",
                    sku = "PURCHASE-UI-01",
                    priceRupiah = 8_000L,
                    stockQuantity = 0L
                )
            )
        }
        composeRule.waitUntil(timeoutMillis = 10_000L) {
            viewModel.products.value.any { it.sku == "PURCHASE-UI-01" }
        }

        composeRule.onNodeWithTag("purchase.supplier")
            .performTextInput("UD Sumber")
        composeRule.onNodeWithTag("purchase.product").performClick()
        composeRule.onNodeWithText("Air Mineral • Stok 0").performClick()
        composeRule.onNodeWithTag("purchase.quantity").performTextReplacement("2")
        composeRule.onNodeWithTag("purchase.unitCost").performTextInput("5000")
        composeRule.onNodeWithTag("purchase.addLine")
            .assertIsEnabled()
            .performClick()

        composeRule.onNodeWithTag("purchase.cost.total")
            .performScrollTo()
            .assertTextEquals("Total biaya perolehan: Rp 10.000")
        composeRule.onNodeWithTag("purchase.save")
            .performScrollTo()
            .assertIsEnabled()
            .performClick()

        composeRule.waitUntil(timeoutMillis = 10_000L) {
            viewModel.purchases.value.size == 1 &&
                viewModel.products.value.singleOrNull()?.stockQuantity == 2L
        }
        val purchaseId = viewModel.purchases.value.single().id
        composeRule.onNodeWithTag("purchase.screen.list")
            .performScrollToNode(hasTestTag("purchase.history.row.$purchaseId"))
        composeRule.onNodeWithTag("purchase.history.row.$purchaseId").assertIsDisplayed()
        composeRule.onNodeWithText("UD Sumber").assertIsDisplayed()
        assertEquals(2L, viewModel.products.value.single().stockQuantity)
        composeRule.onNodeWithTag("purchase.screen.list")
            .performScrollToNode(hasTestTag("purchase.summary.records"))
        composeRule.onNodeWithTag("purchase.summary.records")
            .assertTextEquals("1")
    }

    @Test
    fun productWithUnknownExistingStockCostCannotBeAddedToPurchaseDraft() {
        runBlocking {
            repository.saveProduct(
                Product(
                    name = "Produk HPP belum diketahui",
                    sku = "PURCHASE-UI-UNKNOWN-HPP",
                    priceRupiah = 12_000L,
                    stockQuantity = 3L
                )
            )
        }
        composeRule.waitUntil(timeoutMillis = 10_000L) {
            viewModel.products.value.any { it.sku == "PURCHASE-UI-UNKNOWN-HPP" }
        }

        composeRule.onNodeWithTag("purchase.product").performClick()
        composeRule.onNodeWithText("Produk HPP belum diketahui • Stok 3").performClick()
        composeRule.onNodeWithTag("purchase.product.baselineWarning").assertIsDisplayed()
        composeRule.onNodeWithTag("purchase.addLine").assertIsNotEnabled()
    }

    @Test
    fun stockLossRequiresReasonAndExplicitConfirmationBeforeStockChanges() {
        runBlocking {
            repository.saveProduct(
                Product(
                    name = "Kopi Stok",
                    sku = "PURCHASE-UI-LOSS-01",
                    priceRupiah = 9_000L,
                    stockQuantity = 5L,
                    inputAverageCostRupiah = 4_000L
                )
            )
        }
        composeRule.waitUntil(timeoutMillis = 10_000L) {
            viewModel.products.value.any { it.sku == "PURCHASE-UI-LOSS-01" }
        }

        composeRule.onNodeWithTag("purchase.screen.list")
            .performScrollToNode(hasTestTag("inventory.loss.product"))
        composeRule.onNodeWithTag("inventory.loss.product").performClick()
        composeRule.onNodeWithText("Kopi Stok • Stok 5").performClick()
        composeRule.onNodeWithTag("inventory.loss.quantity")
            .performTextReplacement("2")
        composeRule.onNodeWithTag("inventory.loss.confirm").assertIsNotEnabled()

        composeRule.onNodeWithTag("inventory.loss.reason")
            .performTextInput("Barang rusak")
        composeRule.onNodeWithTag("purchase.screen.list")
            .performScrollToNode(hasTestTag("inventory.loss.confirm"))
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("inventory.loss.confirm")
            .assertIsDisplayed()
            .assertIsEnabled()
            .performClick()
        composeRule.waitUntil(timeoutMillis = 10_000L) {
            composeRule.onAllNodesWithTag("inventory.loss.confirmation.dialog.title")
                .fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithTag("inventory.loss.confirmation.dialog.title")
            .assertIsDisplayed()
        composeRule.onNodeWithText("Konfirmasi").performClick()

        composeRule.waitUntil(timeoutMillis = 10_000L) {
            viewModel.message.value == "Kehilangan stok berhasil dicatat." &&
                viewModel.products.value.singleOrNull()?.stockQuantity == 3L
        }
        assertEquals(3L, viewModel.products.value.single().stockQuantity)
    }
    @Test
    fun purchaseQuantityAndUnitCostFieldsStackOnCompactWidth() {
        composeRule.onNodeWithTag("purchase.screen.list")
            .performScrollToNode(hasTestTag("purchase.number.fields"))
        composeRule.onNodeWithTag("purchase.number.fields.compact").assertIsDisplayed()
        composeRule.onNodeWithTag("purchase.quantity").assertIsDisplayed()
        composeRule.onNodeWithTag("purchase.unitCost").assertIsDisplayed()
    }

}
