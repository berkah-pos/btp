package id.berkahtigaputeri.basicpos.ui.transactions

import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.assertTextEquals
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
import id.berkahtigaputeri.basicpos.domain.model.PaymentStatus
import id.berkahtigaputeri.basicpos.domain.model.Product
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class TransactionsPersonalQrisHistoryTest {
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
    fun historyShowsPersonalTransferMethodPendingPaidStatusAndConfirmationTimestamp() {
        runBlocking {
            val repository = PosRepositoryImpl(database)
            repository.saveProduct(
                Product(
                    name = "Produk riwayat personal QRIS",
                    sku = "PERSONAL-QRIS-HISTORY-01",
                    priceRupiah = 12_000L,
                    stockQuantity = 5L,
                    inputAverageCostRupiah = 7_000L
                )
            )
            val product = repository.observeProducts().first()
                .single { it.sku == "PERSONAL-QRIS-HISTORY-01" }
            val request = CheckoutRequest(
                lines = listOf(CheckoutLine(product.id, 1L)),
                paidRupiah = 0L,
                paymentMethod = PaymentMethod.PERSONAL_QRIS_TRANSFER,
                paymentStatus = PaymentStatus.PENDING_VERIFICATION,
                expectedTotalRupiah = 12_000L
            )
            val pending = repository.createPendingPersonalQrisTransferTransaction(request)
    
            val viewModel = ViewModelProvider(
                viewModelStore,
                TransactionsViewModel.Factory(repository)
            )[TransactionsViewModel::class.java]
            composeRule.setContent {
                MaterialTheme {
                    TransactionsScreen(viewModel)
                }
        }
        composeRule.waitUntil(timeoutMillis = 10_000L) {
            viewModel.transactions.value.any { it.id == pending.sale.id }
        }

        val methodLabel = "Metode pembayaran: QRIS Transfer Pribadi (Eksperimental)"
        composeRule.onAllNodesWithText(methodLabel).assertCountEquals(1)
        composeRule.onNodeWithText("Status pembayaran: Menunggu verifikasi").assertIsDisplayed()
        composeRule.onNodeWithTag("transactions.metric.total").assertTextEquals("1")
        composeRule.onNodeWithTag("transactions.metric.paid").assertTextEquals("0")
        composeRule.onNodeWithTag("transactions.metric.pending").assertTextEquals("1")
        assertEquals(
            PaymentStatus.PENDING_VERIFICATION,
            viewModel.transactions.value.single().paymentStatus
        )

        composeRule.onNodeWithTag("transactions.row").performScrollTo().performClick()
        composeRule.waitUntil(timeoutMillis = 5_000L) {
            composeRule.onAllNodesWithTag("transactions.receipt.title").fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithTag("transactions.personal-qris.confirm-open").performClick()
        composeRule.onNodeWithTag("transactions.personal-qris.attestation.row.1")
            .assertIsDisplayed()
            .assertTextContains(
                "Pemilik rekening penerima telah memeriksa penerimaan dana",
                substring = true
            )
            .performClick()
        composeRule.onNodeWithText("Batal").performClick()
        composeRule.onNodeWithText("Tutup").performClick()

        val confirmedAt = System.currentTimeMillis() + 1_000L
        repository.confirmPersonalQrisTransferReceived(
            transactionId = pending.sale.id,
            expectedTotalRupiah = pending.sale.totalRupiah,
            confirmedAtEpochMillis = confirmedAt
        )
        composeRule.waitUntil(timeoutMillis = 10_000L) {
            viewModel.transactions.value.singleOrNull()?.paymentStatus == PaymentStatus.PAID
        }

        composeRule.onNodeWithText("Status pembayaran: Lunas").assertIsDisplayed()
        composeRule.onAllNodesWithText("PAID").assertCountEquals(0)
        composeRule.onNodeWithTag("transactions.metric.total").assertTextEquals("1")
        composeRule.onNodeWithTag("transactions.metric.paid").assertTextEquals("1")
        composeRule.onNodeWithTag("transactions.metric.pending").assertTextEquals("0")
        val expectedTimestamp = SimpleDateFormat(
            "dd MMM yyyy, HH:mm",
            Locale.forLanguageTag("id-ID")
        ).format(Date(confirmedAt))
        composeRule.onNodeWithText("Waktu konfirmasi: $expectedTimestamp").assertIsDisplayed()
        }
    }
}
