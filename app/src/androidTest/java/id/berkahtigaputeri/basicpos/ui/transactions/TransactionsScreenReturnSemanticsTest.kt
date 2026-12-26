package id.berkahtigaputeri.basicpos.ui.transactions

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.Modifier
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import id.berkahtigaputeri.basicpos.data.local.BerkahPosDatabase
import id.berkahtigaputeri.basicpos.data.repository.PosRepositoryImpl
import id.berkahtigaputeri.basicpos.domain.model.CheckoutLine
import id.berkahtigaputeri.basicpos.domain.model.CheckoutRequest
import id.berkahtigaputeri.basicpos.domain.model.PaymentMethod
import id.berkahtigaputeri.basicpos.domain.model.Product
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class TransactionsScreenReturnSemanticsTest {
    @get:Rule val composeRule = createComposeRule()
    private lateinit var database: BerkahPosDatabase
    private lateinit var repository: PosRepositoryImpl
    private lateinit var viewModel: TransactionsViewModel
    private val viewModelStore = ViewModelStore()

    @Before fun setUp() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        database = Room.inMemoryDatabaseBuilder(context, BerkahPosDatabase::class.java)
            .allowMainThreadQueries().build()
        repository = PosRepositoryImpl(database)
        viewModel = ViewModelProvider(viewModelStore, TransactionsViewModel.Factory(repository))
            .get(TransactionsViewModel::class.java)
    }

    @After fun tearDown() {
        composeRule.runOnIdle { viewModelStore.clear() }
        database.close()
    }

    @Test fun historyMetricLabelsRemainReadableAtLargeFontScale() {
        composeRule.setContent {
            val currentDensity = LocalDensity.current
            Box(
                Modifier
                    .width(320.dp)
                    .height(720.dp)
                    .testTag("responsive.viewport")
            ) {
                CompositionLocalProvider(
                    LocalDensity provides Density(
                        density = currentDensity.density,
                        fontScale = 1.4f
                    )
                ) {
                    MaterialTheme { TransactionsScreen(viewModel = viewModel) }
                }
            }
        }
        val labels = listOf("Total transaksi", "Lunas", "Menunggu verifikasi")
        labels.forEach { composeRule.onNodeWithText(it).assertIsDisplayed() }
        val viewport = composeRule.onNodeWithTag("responsive.viewport")
            .fetchSemanticsNode().boundsInRoot
        labels.forEach { label ->
            val bounds = composeRule.onNodeWithText(label).fetchSemanticsNode().boundsInRoot
            assertTrue(
                "$label must fit inside the compact 320dp viewport",
                bounds.left >= viewport.left && bounds.right <= viewport.right
            )
        }
    }

    @Test fun qrisReturnDialogExplainsCalculationWithoutClaimingCashPayout() {
        runBlocking<Unit> {
        repository.saveProduct(Product(name = "Produk QRIS retur UI", sku = "UI-QRIS-RETURN",
            priceRupiah = 10_000L, stockQuantity = 1L, inputAverageCostRupiah = 5_000L))
        val product = repository.observeProducts().first().single()
        val receipt = repository.checkout(CheckoutRequest(
            lines = listOf(CheckoutLine(product.id, 1L)), taxRupiah = 1_000L,
            paidRupiah = 11_000L, paymentMethod = PaymentMethod.QRIS_STATIC,
            paymentReference = "UI-QRIS-RETURN-001", paymentConfirmedByCashier = true))
        composeRule.setContent { MaterialTheme { TransactionsScreen(viewModel = viewModel) } }
        composeRule.runOnIdle { viewModel.openReceipt(receipt.sale.id) }
        composeRule.waitUntil(timeoutMillis = 5_000) { viewModel.receipt.value != null }
        composeRule.onNodeWithText("Retur barang").performClick()
        composeRule.onNodeWithTag("transactions.return.explanation").assertIsDisplayed()
        composeRule.onNodeWithText("bukan bukti dana telah dibayarkan", substring = true).assertIsDisplayed()
        composeRule.onNodeWithText(
            "Metode dan konfirmasi pembayaran pengembalian tidak dicatat aplikasi.",
            substring = true).assertIsDisplayed()
        }
    }
}
