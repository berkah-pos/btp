package id.berkahtigaputeri.basicpos.ui.products

import androidx.compose.material3.MaterialTheme
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import id.berkahtigaputeri.basicpos.data.local.BerkahPosDatabase
import id.berkahtigaputeri.basicpos.domain.model.Category
import id.berkahtigaputeri.basicpos.domain.model.Product
import id.berkahtigaputeri.basicpos.data.repository.PosRepositoryImpl
import kotlinx.coroutines.flow.first
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class ProductsScreenHppTest {
    @get:Rule
    val composeRule = createComposeRule()

    private lateinit var restorationTester: StateRestorationTester
    private lateinit var database: BerkahPosDatabase
    private lateinit var repository: PosRepositoryImpl
    private lateinit var viewModel: ProductsViewModel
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
            ProductsViewModel.Factory(repository)
        ).get(ProductsViewModel::class.java)
        restorationTester = StateRestorationTester(composeRule)
        restorationTester.setContent {
            MaterialTheme {
                ProductsScreen(
                    viewModel = viewModel,
                    onOpenPurchases = {}
                )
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
    fun existingProductFormAcceptsUnknownHppAndExplicitZeroSeparately() {
        composeRule.onNodeWithTag("products.add").performClick()
        composeRule.onNodeWithTag("product.name").performTextInput("Produk HPP kosong")
        composeRule.onNodeWithTag("product.price").performTextInput("5000")
        composeRule.onNodeWithTag("product.stock").performTextReplacement("2")
        composeRule.onNodeWithTag("product.averageCost").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("product.save").performClick()
        composeRule.onNodeWithText("Produk berhasil disimpan.").assertIsDisplayed()

        val unknown = kotlinx.coroutines.runBlocking {
            repository.observeProducts().first().single()
        }
        assertNull(unknown.inventoryValueRupiah)
        assertNull(unknown.currentUnitCostRupiah)

        composeRule.onNodeWithTag("products.add").performClick()
        composeRule.onNodeWithTag("product.name").performTextInput("Produk HPP nol")
        composeRule.onNodeWithTag("product.price").performTextInput("5000")
        composeRule.onNodeWithTag("product.stock").performTextReplacement("2")
        composeRule.onNodeWithTag("product.averageCost").performTextInput("0")
        composeRule.onNodeWithTag("product.save").performClick()
        composeRule.onNodeWithText("Produk berhasil disimpan.").assertIsDisplayed()

        val zero = kotlinx.coroutines.runBlocking {
            repository.observeProducts().first().single { it.name == "Produk HPP nol" }
        }
        assertEquals(0L, zero.inventoryValueRupiah)
        assertEquals(0L, zero.currentUnitCostRupiah)
    }

    @Test
    fun blankNameValidationFocusesRequiredFieldAndDoesNotPersist() {
        composeRule.onNodeWithTag("products.add").performClick()
        composeRule.onNodeWithTag("product.price").performTextInput("3500")
        composeRule.onNodeWithTag("product.save").performClick()
        composeRule.waitUntil(timeoutMillis = 5_000) {
            composeRule.onAllNodesWithTag("product.validation.message")
                .fetchSemanticsNodes().isNotEmpty()
        }

        composeRule.waitForIdle()
        composeRule.waitUntil(timeoutMillis = 5_000) {
            runCatching {
                composeRule.onNodeWithTag("product.validation.message").assertIsDisplayed()
            }.isSuccess
        }
        composeRule.onNodeWithTag("product.validation.message").assertIsDisplayed()
        composeRule.onNodeWithTag("product.name").assertIsFocused()
        assertEquals(
            0,
            kotlinx.coroutines.runBlocking { repository.observeProducts().first().size }
        )
    }

    @Test
    fun blankPriceValidationFocusesPriceFieldAndDoesNotPersist() {
        composeRule.onNodeWithTag("products.add").performClick()
        composeRule.onNodeWithTag("product.name").performTextInput("Produk tanpa harga")
        composeRule.onNodeWithTag("product.save").performClick()
        // Validation triggers a focus request and IME/insets layout update. Wait for the
        // actual visible error state rather than treating Compose idleness as proof that the
        // dialog has finished its asynchronous focus/visibility transition.
        composeRule.waitUntil(timeoutMillis = 5_000) {
            runCatching {
                composeRule.onNodeWithTag("product.validation.message").assertIsDisplayed()
            }.isSuccess
        }
        composeRule.onNodeWithTag("product.validation.message").assertIsDisplayed()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("product.price").assertIsFocused()
        assertEquals(
            0,
            kotlinx.coroutines.runBlocking { repository.observeProducts().first().size }
        )
    }

    @Test
    fun initialStockStepperAdjustsQuantityAndStillAllowsSaving() {
        composeRule.onNodeWithTag("products.add").performClick()
        composeRule.onNodeWithTag("product.name").performTextInput("Produk stok awal")
        composeRule.onNodeWithTag("product.price").performTextInput("3500")
        // Move focus to Stock, then dismiss the numeric IME before tapping the stepper.
        // This prevents the hosted emulator's IME resize animation from moving the dialog
        // between consecutive pointer coordinates.
        composeRule.onNodeWithTag("product.price").performImeAction()
        composeRule.onNodeWithTag("product.stock").assertIsFocused().performImeAction()
        // performImeAction() submits the stock field's Done action and requests IME dismissal.
        // waitForIdle() lets Compose finish the resulting focus/layout update before scrolling.
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("product.stock.increase").performScrollTo().assertIsDisplayed()

        fun awaitStockValue(expected: String) {
            composeRule.waitUntil(timeoutMillis = 5_000) {
                runCatching {
                    composeRule.onNodeWithTag("product.stock").assert(
                        SemanticsMatcher.expectValue(
                            SemanticsProperties.EditableText,
                            AnnotatedString(expected)
                        )
                    )
                }.isSuccess
            }
            composeRule.onNodeWithTag("product.stock").assert(
                SemanticsMatcher.expectValue(
                    SemanticsProperties.EditableText,
                    AnnotatedString(expected)
                )
            )
        }

        composeRule.onNodeWithTag("product.stock.increase").performClick()
        awaitStockValue("1")

        composeRule.onNodeWithTag("product.stock.increase").performClick()
        awaitStockValue("2")

        composeRule.onNodeWithTag("product.stock.increase").performClick()
        awaitStockValue("3")

        composeRule.onNodeWithTag("product.stock.decrease").performClick()
        awaitStockValue("2")

        composeRule.onNodeWithTag("product.save").performClick()

        composeRule.onNodeWithText("Produk berhasil disimpan.").assertIsDisplayed()
        val savedProduct = kotlinx.coroutines.runBlocking {
            repository.observeProducts().first().single()
        }
        assertEquals(2L, savedProduct.stockQuantity)
    }

    @Test
    fun categoryFilterShowsOnlySelectedCategoryAndAllRestoresTheFullCatalog() {
        val drinkCategoryId = kotlinx.coroutines.runBlocking {
            repository.saveCategory(Category(name = "Minuman"))
            repository.saveCategory(Category(name = "Makanan"))
            val categories = repository.observeCategories().first()
            val drinks = categories.first { it.name == "Minuman" }
            val food = categories.first { it.name == "Makanan" }
            repository.saveProduct(
                Product(
                    name = "Air Mineral",
                    sku = "CATEGORY-DRINK",
                    priceRupiah = 3_000L,
                    stockQuantity = 12L,
                    categoryId = drinks.id
                )
            )
            repository.saveProduct(
                Product(
                    name = "Roti",
                    sku = "CATEGORY-FOOD",
                    priceRupiah = 5_000L,
                    stockQuantity = 8L,
                    categoryId = food.id
                )
            )
            drinks.id
        }

        composeRule.waitForIdle()
        composeRule.onNodeWithTag("products.category.$drinkCategoryId").performClick()
        composeRule.onNodeWithTag("product.card.CATEGORY-DRINK").assertIsDisplayed()
        composeRule.onAllNodesWithTag("product.card.CATEGORY-FOOD").assertCountEquals(0)

        composeRule.onNodeWithTag("products.category.all").performClick()
        composeRule.onNodeWithTag("products.list").performScrollToNode(
            hasTestTag("product.card.CATEGORY-DRINK")
        )
        composeRule.onNodeWithTag("product.card.CATEGORY-DRINK").assertIsDisplayed()

        composeRule.onNodeWithTag("products.list").performScrollToNode(
            hasTestTag("product.card.CATEGORY-FOOD")
        )
        composeRule.onNodeWithTag("product.card.CATEGORY-FOOD").assertIsDisplayed()
    }

    @Test
    fun newProductDraftFieldsRestoreAcrossSavedInstanceStateRecreation() {
        composeRule.onNodeWithTag("products.add").performClick()
        composeRule.onNodeWithTag("product.name").performTextInput("Draft produk baru")
        composeRule.onNodeWithTag("product.price").performTextInput("4500")
        composeRule.onNodeWithTag("product.stock").performTextReplacement("4")
        composeRule.onNodeWithTag("product.averageCost").performScrollTo().performTextInput("2200")

        restorationTester.emulateSavedInstanceStateRestore()
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("product.name").assert(
            SemanticsMatcher.expectValue(
                SemanticsProperties.EditableText,
                AnnotatedString("Draft produk baru")
            )
        )
        composeRule.onNodeWithTag("product.price").assert(
            SemanticsMatcher.expectValue(
                SemanticsProperties.EditableText,
                AnnotatedString("4500")
            )
        )
        composeRule.onNodeWithTag("product.stock").assert(
            SemanticsMatcher.expectValue(
                SemanticsProperties.EditableText,
                AnnotatedString("4")
            )
        )
        composeRule.onNodeWithTag("product.averageCost").performScrollTo().assert(
            SemanticsMatcher.expectValue(
                SemanticsProperties.EditableText,
                AnnotatedString("2200")
            )
        )
        composeRule.onNodeWithTag("product.save").performClick()

        composeRule.onNodeWithText("Produk berhasil disimpan.").assertIsDisplayed()
        val saved = kotlinx.coroutines.runBlocking {
            repository.observeProducts().first().single()
        }
        assertEquals("Draft produk baru", saved.name)
        assertEquals(4L, saved.stockQuantity)
        assertEquals(2_200L, saved.currentUnitCostRupiah)
    }

    @Test
    fun selectedProductEditDraftRestoresByIdWithoutSavingProductEntityInUiState() {
        kotlinx.coroutines.runBlocking {
            repository.saveProduct(
                Product(
                    name = "Produk sebelum edit",
                    sku = "RESTORE-EDIT-001",
                    priceRupiah = 6_000L,
                    stockQuantity = 5L
                )
            )
        }
        awaitProductCard("RESTORE-EDIT-001")
        composeRule.onNodeWithTag("product.card.RESTORE-EDIT-001", useUnmergedTree = true)
            .performScrollTo()
        composeRule.onNodeWithText("Edit", substring = false).performClick()
        composeRule.onNodeWithTag("product.name").performTextReplacement("Draft hasil edit")

        restorationTester.emulateSavedInstanceStateRestore()
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("product.name").assert(
            SemanticsMatcher.expectValue(
                SemanticsProperties.EditableText,
                AnnotatedString("Draft hasil edit")
            )
        )
        composeRule.onNodeWithTag("product.save").performClick()
        composeRule.onNodeWithText("Produk berhasil disimpan.").assertIsDisplayed()

        val saved = kotlinx.coroutines.runBlocking {
            repository.observeProducts().first().single { it.sku == "RESTORE-EDIT-001" }
        }
        assertEquals("Draft hasil edit", saved.name)
    }

    @Test
    fun productEditorGroupsIdentityPricingAndCategorySections() {
        composeRule.onNodeWithTag("products.add").performClick()
        composeRule.onNodeWithTag("product.editor.section.identity").assertIsDisplayed()

        composeRule.onNodeWithTag("product.editor.section.pricing")
            .performScrollTo()
            .assertIsDisplayed()

        composeRule.onNodeWithTag("product.editor.section.category")
            .performScrollTo()
            .assertIsDisplayed()
    }

    private fun awaitProductCard(sku: String) {
        composeRule.waitUntil(timeoutMillis = 5_000L) {
            composeRule.onAllNodesWithTag(
                "product.card.$sku",
                useUnmergedTree = true
            ).fetchSemanticsNodes().isNotEmpty()
        }
    }

    @Test
    fun editingProductWithoutStockKeepsStockAndHppFieldsLocked() {
        kotlinx.coroutines.runBlocking {
            repository.saveProduct(
                Product(
                    name = "Produk tanpa stok",
                    sku = "EDITOR-NO-STOCK",
                    priceRupiah = 3_500L,
                    stockQuantity = 0L
                )
            )
        }
        awaitProductCard("EDITOR-NO-STOCK")

        composeRule.onNodeWithTag(
            "product.card.EDITOR-NO-STOCK",
            useUnmergedTree = true
        ).performScrollTo()
        composeRule.onNodeWithText("Edit", substring = false).performClick()

        composeRule.onNodeWithTag("product.stock").assertIsNotEnabled()
        composeRule.onNodeWithTag("product.averageCost").assertIsNotEnabled()
        composeRule.onNodeWithTag("product.stock.increase").assertIsNotEnabled()
        composeRule.onNodeWithTag("product.stock.decrease").assertIsNotEnabled()
    }

}
