package id.berkahtigaputeri.basicpos.ui.products

import androidx.compose.material3.MaterialTheme
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import id.berkahtigaputeri.basicpos.data.local.BerkahPosDatabase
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
        composeRule.setContent {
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
        composeRule.onNodeWithTag("product.averageCost").assertIsDisplayed()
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
}
