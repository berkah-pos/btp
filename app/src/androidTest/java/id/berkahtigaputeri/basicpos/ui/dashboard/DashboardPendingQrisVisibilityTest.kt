package id.berkahtigaputeri.basicpos.ui.dashboard

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.performScrollToNode
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import id.berkahtigaputeri.basicpos.data.local.BerkahPosDatabase
import id.berkahtigaputeri.basicpos.data.preferences.UserPreferencesRepository
import id.berkahtigaputeri.basicpos.data.repository.PosRepositoryImpl
import id.berkahtigaputeri.basicpos.domain.model.CheckoutLine
import id.berkahtigaputeri.basicpos.domain.model.CheckoutRequest
import id.berkahtigaputeri.basicpos.domain.model.PaymentMethod
import id.berkahtigaputeri.basicpos.domain.model.PaymentStatus
import id.berkahtigaputeri.basicpos.domain.model.Product
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.util.UUID
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking

@RunWith(AndroidJUnit4::class)
class DashboardPendingQrisVisibilityTest {
    @get:Rule
    val composeRule = createComposeRule()

    private lateinit var database: BerkahPosDatabase
    private lateinit var viewModelStore: ViewModelStore

    @Before
    fun setUp() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        database = Room.inMemoryDatabaseBuilder(context, BerkahPosDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        viewModelStore = ViewModelStore()
    }

    @After
    fun tearDown() {
        viewModelStore.clear()
        database.close()
    }

    @Test
    fun dashboardFitsCompactPhoneViewportAtLargeFontScale() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val repository = PosRepositoryImpl(database)
        val preferences = UserPreferencesRepository(
            context = context,
            dataStoreName = "dashboard-responsive-${UUID.randomUUID()}"
        )
        val viewModel = ViewModelProvider(
            viewModelStore,
            DashboardViewModel.Factory(repository, preferences)
        )[DashboardViewModel::class.java]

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
                        DashboardScreen(
                            viewModel = viewModel,
                            onAddFirstProduct = {},
                            onOpenCashier = {},
                            onOpenFinance = {},
                            onOpenProfitIntelligence = {}
                        )
                    }
                }
            }
        }

        composeRule.waitUntil(timeoutMillis = 10_000L) {
            viewModel.summary.value != null
        }
        composeRule.onNodeWithTag("dashboard.share-pdf-report").assertIsDisplayed()

        val dashboardList = composeRule.onNodeWithTag("dashboard.list")
        dashboardList.performScrollToNode(hasTestTag("dashboard.pending-qris-count"))
        composeRule.onNodeWithTag("dashboard.pending-qris-count").assertIsDisplayed()
        composeRule.onNodeWithTag("dashboard.pending-qris-total").assertIsDisplayed()

        val viewport = composeRule.onNodeWithTag("responsive.viewport")
            .fetchSemanticsNode().boundsInRoot
        listOf("dashboard.pending-qris-count", "dashboard.pending-qris-total").forEach { tag ->
            val card = composeRule.onNodeWithTag(tag).fetchSemanticsNode().boundsInRoot
            assertTrue("$tag must remain inside the 320dp viewport", card.left >= viewport.left && card.right <= viewport.right)
        }

        // The explanatory note follows the two metric cards and needs its own scroll position.
        dashboardList.performScrollToNode(hasTestTag("dashboard.pending-qris-note"))
        composeRule.onNodeWithTag("dashboard.pending-qris-note").assertIsDisplayed()

        Unit
    }

    @Test
    fun recentTransactionsShowDistinctPaidAndPendingLabelsAndOutstandingBill() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val repository = PosRepositoryImpl(database)
        repository.saveProduct(
            Product(
                name = "Produk dashboard",
                sku = "DASHBOARD-UI-01",
                priceRupiah = 7_000L,
                stockQuantity = 6L,
                inputAverageCostRupiah = 2_000L
            )
        )
        val product = repository.observeProducts().first()
            .single { it.sku == "DASHBOARD-UI-01" }

        val paid = repository.checkout(
            CheckoutRequest(
                lines = listOf(CheckoutLine(product.id, 1L)),
                paidRupiah = 7_000L
            )
        )
        val pending = repository.createPendingQrisTransaction(
            CheckoutRequest(
                lines = listOf(CheckoutLine(product.id, 2L)),
                paidRupiah = 0L,
                paymentMethod = PaymentMethod.QRIS_STATIC,
                paymentStatus = PaymentStatus.PENDING_VERIFICATION
            )
        )
        val preferences = UserPreferencesRepository(
            context = context,
            dataStoreName = "dashboard-pending-qris-ui-${UUID.randomUUID()}"
        )
        val viewModel = ViewModelProvider(
            viewModelStore,
            DashboardViewModel.Factory(repository, preferences)
        )[DashboardViewModel::class.java]

        composeRule.setContent {
            MaterialTheme {
                DashboardScreen(
                    viewModel = viewModel,
                    onAddFirstProduct = {},
                    onOpenCashier = {},
                    onOpenFinance = {},
                    onOpenProfitIntelligence = {}
                )
            }
        }
        composeRule.waitUntil(timeoutMillis = 10_000L) {
            viewModel.summary.value != null
        }

        assertEquals(PaymentStatus.PAID, paid.sale.paymentStatus)
        assertEquals(PaymentStatus.PENDING_VERIFICATION, pending.sale.paymentStatus)

        composeRule.onNodeWithTag("dashboard.list")
            .performScrollToNode(hasTestTag("dashboard.pending-qris-count"))
        composeRule.onNodeWithTag("dashboard.pending-qris-count").assertIsDisplayed()
        composeRule.onNodeWithTag("dashboard.pending-qris-total").assertIsDisplayed()

        composeRule.onNodeWithTag("dashboard.list")
            .performScrollToNode(hasText("Status pembayaran: PAID"))
        composeRule.onNodeWithTag("dashboard.transaction-payment-status.${paid.sale.id}")
            .assert(hasText("Status pembayaran: PAID"))
            .assertIsDisplayed()
        composeRule.onNodeWithText("Nilai tagihan: Rp 7.000").assertIsDisplayed()

        composeRule.onNodeWithTag("dashboard.list")
            .performScrollToNode(hasText("Status pembayaran: Menunggu verifikasi"))
        composeRule.onNodeWithTag("dashboard.transaction-payment-status.${pending.sale.id}")
            .assert(hasText("Status pembayaran: Menunggu verifikasi"))
            .assertIsDisplayed()
        composeRule.onNodeWithText("Nilai tagihan: Rp 14.000").assertIsDisplayed()
        Unit
    }
}