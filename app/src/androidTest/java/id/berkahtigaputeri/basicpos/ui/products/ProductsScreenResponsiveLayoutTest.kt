package id.berkahtigaputeri.basicpos.ui.products

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import id.berkahtigaputeri.basicpos.data.local.BerkahPosDatabase
import id.berkahtigaputeri.basicpos.data.repository.PosRepositoryImpl
import org.junit.After
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class ProductsScreenResponsiveLayoutTest {
    @get:Rule
    val composeRule = createComposeRule()

    private lateinit var database: BerkahPosDatabase
    private lateinit var viewModelStore: ViewModelStore
    private lateinit var viewModel: ProductsViewModel

    @Before
    fun setUp() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        database = Room.inMemoryDatabaseBuilder(context, BerkahPosDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        viewModelStore = ViewModelStore()
        viewModel = ViewModelProvider(
            viewModelStore,
            ProductsViewModel.Factory(PosRepositoryImpl(database))
        )[ProductsViewModel::class.java]
    }

    @After
    fun tearDown() {
        viewModelStore.clear()
        database.close()
    }

    @Test
    fun emptyCatalogActionsStayInsideCompactPhoneAtLargeFontScale() {
        composeRule.setContent {
            val systemDensity = LocalDensity.current
            Box(
                Modifier
                    .width(320.dp)
                    .height(720.dp)
                    .testTag("responsive.viewport")
            ) {
                CompositionLocalProvider(
                    LocalDensity provides Density(
                        density = systemDensity.density,
                        fontScale = 1.4f
                    )
                ) {
                    MaterialTheme {
                        ProductsScreen(
                            viewModel = viewModel,
                            onOpenPurchases = {}
                        )
                    }
                }
            }
        }

        composeRule.onNodeWithTag("products.search").assertIsDisplayed()
        composeRule.onNodeWithTag("products.open-purchases").assertIsDisplayed()
        composeRule.onNodeWithTag("products.add").assertIsDisplayed()
        composeRule.onNodeWithText(
            "Belum ada produk. Tekan + untuk menambahkan produk pertama."
        ).assertIsDisplayed()

        val viewport = composeRule.onNodeWithTag("responsive.viewport")
            .fetchSemanticsNode().boundsInRoot
        listOf("products.search", "products.open-purchases", "products.add").forEach { tag ->
            val bounds = composeRule.onNodeWithTag(tag).fetchSemanticsNode().boundsInRoot
            assertTrue(
                "$tag must remain inside the compact 320dp viewport at 1.4x font scale",
                bounds.left >= viewport.left && bounds.right <= viewport.right
            )
        }
    }
}
