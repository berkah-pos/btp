package id.berkahtigaputeri.basicpos

import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import android.content.ContentValues
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.net.Uri
import android.os.Environment
import android.provider.MediaStore
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.util.UUID

@RunWith(AndroidJUnit4::class)
class PosCashierHappyPathTest {
    @get:Rule
    val composeRule = createAndroidComposeRule<MainActivity>()

    private var testSku: String? = null
    private var qrisTestImageUri: Uri? = null

    private val testApplication: BerkahPosTestApplication
        get() = InstrumentationRegistry.getInstrumentation()
            .targetContext.applicationContext as BerkahPosTestApplication

    @Test
    fun sharedAppBarContentIsPositionedBelowTheStatusBar() {
        composeRule.waitUntil(timeoutMillis = 5_000) {
            composeRule.onAllNodesWithText("BERKAH POS").fetchSemanticsNodes().isNotEmpty()
        }
        val windowInsets = ViewCompat.getRootWindowInsets(composeRule.activity.window.decorView)
            ?: error("Root window insets must be available after the first screen is rendered")
        val statusBarTopInset = windowInsets.getInsets(WindowInsetsCompat.Type.statusBars()).top
        val titleTopInWindow = composeRule.onNodeWithText("BERKAH POS")
            .fetchSemanticsNode().boundsInWindow.top
        assertTrue(
            "App-bar title must begin below the actual status-bar inset " +
                "($statusBarTopInset px), was $titleTopInWindow px in window coordinates",
            titleTopInWindow >= statusBarTopInset
        )
    }

    @Test
    fun bottomNavigationRespectsSystemNavigationInsetAndContentViewport() {
        composeRule.waitUntil(timeoutMillis = 5_000) {
            composeRule.onAllNodesWithTag("navigation.bottom-bar").fetchSemanticsNodes().isNotEmpty()
        }
        val rootInsets = ViewCompat.getRootWindowInsets(composeRule.activity.window.decorView)
            ?: error("Root window insets must be available after the first screen is rendered")
        val navigationInsetBottom =
            rootInsets.getInsets(WindowInsetsCompat.Type.navigationBars()).bottom
        val windowHeight = composeRule.activity.window.decorView.height
        val navigationItemBottom = composeRule.onNodeWithTag("nav.settings")
            .fetchSemanticsNode().boundsInWindow.bottom
        assertTrue(
            "Bottom navigation item content must remain above the Android navigation area " +
                "($navigationInsetBottom px inset)",
            navigationItemBottom <= windowHeight - navigationInsetBottom
        )

        val contentBounds = composeRule.onNodeWithTag("navigation.content")
            .fetchSemanticsNode().boundsInWindow
        val navigationBarBounds = composeRule.onNodeWithTag("navigation.bottom-bar")
            .fetchSemanticsNode().boundsInWindow
        assertTrue(
            "Main destination viewport must end before the bottom navigation bar",
            contentBounds.bottom <= navigationBarBounds.top
        )
    }

    @Test
    fun settingsCanScrollItsFinalSectionInsideTheDestinationViewport() {
        composeRule.onNodeWithTag("nav.settings").performClick()
        composeRule.waitUntil(timeoutMillis = 5_000) {
            composeRule.onAllNodesWithTag("settings.list").fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithTag("settings.list")
            .performScrollToNode(hasTestTag("settings.section.legal"))
        composeRule.onNodeWithTag("settings.section.legal").assertIsDisplayed()

        val finalSectionBottom = composeRule.onNodeWithTag("settings.section.legal")
            .fetchSemanticsNode().boundsInWindow.bottom
        val destinationViewportBottom = composeRule.onNodeWithTag("navigation.content")
            .fetchSemanticsNode().boundsInWindow.bottom
        assertTrue(
            "The final Settings section must be scrollable fully inside the area above bottom navigation",
            finalSectionBottom <= destinationViewportBottom
        )
    }

    @Test
    fun productAddActionHasOneAccessibleName() {
        composeRule.onNodeWithTag("nav.products").performClick()
        composeRule.waitUntil(timeoutMillis = 5_000) {
            composeRule.onAllNodesWithTag("products.add").fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithContentDescription("Tambah produk").assertIsDisplayed()
    }

    @Test
    fun experimentalPersonalTransferPaymentOptionFollowsTheBuildFlag() {
        composeRule.onNodeWithTag("nav.cashier").performClick()
        composeRule.onAllNodesWithTag("cashier.payment.personal-qris")
            .assertCountEquals(if (BuildConfig.PERSONAL_QRIS_TRANSFER_TEST_ENABLED) 1 else 0)
    }

    @Test
    fun createProductCheckoutShowsReceiptAndTransactionHistory() {
        val suffix = UUID.randomUUID().toString().take(8).uppercase()
        val productName = "E2E POS $suffix"
        val sku = "E2E-$suffix"
        val barcode = "89912345${suffix.filter(Char::isDigit).padEnd(5, '0').take(5)}"
        testSku = sku

        composeRule.onNodeWithTag("nav.products").performClick()
        composeRule.waitUntil(timeoutMillis = 10_000) {
            composeRule.onAllNodesWithTag("products.add").fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithTag("products.add").performClick()
        composeRule.onNodeWithTag("product.name").performTextInput(productName)
        composeRule.onNodeWithTag("product.sku").performTextInput(sku)
        composeRule.onNodeWithTag("product.barcode").performScrollTo().performTextInput(barcode)
        composeRule.onNodeWithTag("product.averageCost").performScrollTo().performTextInput("7500")
        composeRule.onNodeWithTag("product.price").performTextInput("12500")
        composeRule.onNodeWithTag("product.stock").performTextReplacement("3")
        composeRule.onNodeWithTag("product.save").performClick()

        composeRule.waitUntil(timeoutMillis = 10_000) {
            composeRule.onAllNodesWithTag("product.card.$sku").fetchSemanticsNodes().isNotEmpty()
        }

        composeRule.onNodeWithTag("nav.cashier").performClick()
        composeRule.onNodeWithTag("cashier.search").performTextInput(barcode)
        composeRule.waitUntil(timeoutMillis = 10_000) {
            composeRule.onAllNodesWithTag("cashier.add.$sku").fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithTag("cashier.add.$sku").performClick()
        composeRule.onNodeWithContentDescription("Hapus $productName dari keranjang")
            .assertIsDisplayed()
        composeRule.onNodeWithTag("cashier.list").performScrollToNode(hasTestTag("cashier.paid"))
        composeRule.onNodeWithTag("cashier.paid").performTextInput("15000")
        composeRule.onNodeWithTag("cashier.checkout").performScrollTo().assertIsEnabled().performClick()

        composeRule.waitUntil(timeoutMillis = 10_000) {
            composeRule.onAllNodesWithTag("cashier.receipt.title").fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithTag("cashier.receipt.item.$sku").assertTextContains(productName, substring = true)
        composeRule.onNodeWithTag("cashier.receipt.total").assertTextContains("12.500", substring = true)

        val dao = testApplication.instrumentationDatabase.posDao()
        val sale = runBlocking { dao.getAllTransactionsForBackup().single() }
        assertEquals(1, runBlocking { dao.observeTransactionCount().first() }.toInt())
        val savedProduct = runBlocking {
            dao.getAllProductsForBackup().single { it.sku == sku }
        }
        assertEquals(2L, savedProduct.stockQuantity)
        assertEquals(barcode, savedProduct.barcode)
        assertEquals(1, runBlocking {
            dao.getAllTransactionItemsForBackup().count {
                it.transactionId == sale.id && it.skuSnapshot == sku
            }
        })

        composeRule.onNodeWithTag("cashier.receipt.done").performClick()
        composeRule.onNodeWithTag("nav.transactions").performClick()
        composeRule.waitUntil(timeoutMillis = 10_000) {
            composeRule.onAllNodesWithTag("transactions.row").fetchSemanticsNodes().isNotEmpty()
        }
        val transactionRows = composeRule.onAllNodesWithTag("transactions.row")
        transactionRows.assertCountEquals(1)
        composeRule.onNodeWithTag("transactions.row").performClick()

        composeRule.waitUntil(timeoutMillis = 10_000) {
            composeRule.onAllNodesWithTag("transactions.receipt.title").fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithTag("transactions.receipt.item.$sku").assertTextContains(productName, substring = true)
        composeRule.onNodeWithTag("transactions.receipt.total").assertTextContains("12.500", substring = true)
    }


    @Test
    fun qrisStaticCashierSimulationRendersLocalImageAndRequiresManualConfirmation() = runBlocking {
        val suffix = UUID.randomUUID().toString().take(8).uppercase()
        val productName = "E2E QRIS $suffix"
        val sku = "E2E-QRIS-$suffix"
        val barcode = "89954321" + suffix.filter(Char::isDigit).padEnd(5, '0').take(5)
        val paymentReference = "SIM-QRIS-$suffix"
        testSku = sku

        prepareNonPaymentTestImageAndEnableQris()

        composeRule.onNodeWithTag("nav.products").performClick()
        composeRule.onNodeWithTag("products.add").performClick()
        composeRule.onNodeWithTag("product.name").performTextInput(productName)
        composeRule.onNodeWithTag("product.sku").performTextInput(sku)
        composeRule.onNodeWithTag("product.barcode").performScrollTo().performTextInput(barcode)
        composeRule.onNodeWithTag("product.averageCost").performScrollTo().performTextInput("7500")
        composeRule.onNodeWithTag("product.price").performTextInput("12500")
        composeRule.onNodeWithTag("product.stock").performTextReplacement("3")
        composeRule.onNodeWithTag("product.save").performClick()

        composeRule.waitUntil(timeoutMillis = 10_000) {
            composeRule.onAllNodesWithTag("product.card.$sku").fetchSemanticsNodes().isNotEmpty()
        }

        composeRule.onNodeWithTag("nav.cashier").performClick()
        composeRule.onNodeWithTag("cashier.search").performTextInput(barcode)
        composeRule.waitUntil(timeoutMillis = 10_000) {
            composeRule.onAllNodesWithTag("cashier.add.$sku").fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithTag("cashier.add.$sku").performClick()

        composeRule.onNodeWithTag("cashier.list").performScrollToNode(hasText("QRIS Statis"))
        composeRule.onNodeWithText("QRIS Statis", substring = false).performClick()
        composeRule.waitUntil(timeoutMillis = 10_000) {
            composeRule.onAllNodesWithContentDescription(
                "QRIS Statis SIMULASI MERCHANT UJI"
            ).fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onAllNodesWithContentDescription(
            "QRIS Statis SIMULASI MERCHANT UJI"
        ).assertCountEquals(1)
        composeRule.onNodeWithText("Nominal pembayaran: Rp 12.500", substring = true)
            .assertTextContains("Rp 12.500", substring = true)
        composeRule.onNodeWithTag("cashier.list")
            .performScrollToNode(hasTestTag("cashier.qris.reference"))
        composeRule.onNodeWithTag("cashier.qris.reference").performTextInput(paymentReference)

        composeRule.onNodeWithTag("cashier.list")
            .performScrollToNode(hasTestTag("cashier.checkout"))
        composeRule.onNodeWithTag("cashier.checkout").assertIsNotEnabled()

        composeRule.onNodeWithTag("cashier.list")
            .performScrollToNode(hasTestTag("cashier.qris.confirmation"))
        composeRule.onNodeWithTag("cashier.qris.confirmation")
            .assertTextContains(
                "Saya sudah memeriksa kanal resmi merchant dan memastikan dana",
                substring = true
            )
            .performClick()
        composeRule.onNodeWithTag("cashier.list")
            .performScrollToNode(hasTestTag("cashier.checkout"))
        composeRule.onNodeWithTag("cashier.checkout").assertIsEnabled().performClick()

        composeRule.waitUntil(timeoutMillis = 10_000) {
            composeRule.onAllNodesWithTag("cashier.receipt.title").fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithText("Metode pembayaran: QRIS Statis", substring = true)
            .assertTextContains("QRIS Statis", substring = true)

        val dao = testApplication.instrumentationDatabase.posDao()
        val sale = dao.getAllTransactionsForBackup().single()
        assertEquals("QRIS_STATIC", sale.paymentMethod)
        assertEquals(paymentReference, sale.paymentReference)
        assertEquals(sale.totalRupiah, sale.paidRupiah)
        assertEquals(0L, sale.changeRupiah)
        assertEquals(sale.createdAtEpochMillis, sale.paymentConfirmedAtEpochMillis)
        assertEquals(2L, dao.getAllProductsForBackup().single { it.sku == sku }.stockQuantity)
    }

    @Test
    fun pendingQrisCheckoutDoesNotRequireImmediateConfirmationAndPersistsZeroPaidReceipt() = runBlocking {
        val suffix = UUID.randomUUID().toString().take(8).uppercase()
        val productName = "E2E QRIS PENDING $suffix"
        val sku = "E2E-QRIS-PENDING-$suffix"
        val barcode = "89965432" + suffix.filter(Char::isDigit).padEnd(5, '0').take(5)
        testSku = sku

        prepareNonPaymentTestImageAndEnableQris()

        composeRule.onNodeWithTag("nav.products").performClick()
        composeRule.onNodeWithTag("products.add").performClick()
        composeRule.onNodeWithTag("product.name").performTextInput(productName)
        composeRule.onNodeWithTag("product.sku").performTextInput(sku)
        composeRule.onNodeWithTag("product.barcode").performScrollTo().performTextInput(barcode)
        composeRule.onNodeWithTag("product.averageCost").performScrollTo().performTextInput("7500")
        composeRule.onNodeWithTag("product.price").performTextInput("12500")
        composeRule.onNodeWithTag("product.stock").performTextReplacement("3")
        composeRule.onNodeWithTag("product.save").performClick()

        composeRule.waitUntil(timeoutMillis = 10_000) {
            composeRule.onAllNodesWithTag("product.card.$sku").fetchSemanticsNodes().isNotEmpty()
        }

        composeRule.onNodeWithTag("nav.cashier").performClick()
        composeRule.onNodeWithTag("cashier.search").performTextInput(barcode)
        composeRule.waitUntil(timeoutMillis = 10_000) {
            composeRule.onAllNodesWithTag("cashier.add.$sku").fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithTag("cashier.add.$sku").performClick()
        composeRule.onNodeWithTag("cashier.list").performScrollToNode(hasText("QRIS Statis"))
        composeRule.onNodeWithText("QRIS Statis", substring = false).performClick()

        composeRule.onAllNodesWithTag("cashier.qris.image").assertCountEquals(1)
        composeRule.onAllNodesWithTag("cashier.qris.confirmation").assertCountEquals(1)
        composeRule.onNodeWithTag("cashier.list").performScrollToNode(hasTestTag("cashier.qris.pending"))
        composeRule.onNodeWithTag("cashier.qris.pending").assertIsEnabled()
        composeRule.onNodeWithTag("cashier.list").performScrollToNode(hasTestTag("cashier.checkout"))
        composeRule.onNodeWithTag("cashier.checkout").assertIsNotEnabled()

        val dao = testApplication.instrumentationDatabase.posDao()
        assertEquals(0, dao.getAllTransactionsForBackup().size)

        composeRule.onNodeWithTag("cashier.list").performScrollToNode(hasTestTag("cashier.qris.pending"))
        composeRule.onNodeWithTag("cashier.qris.pending").performClick()
        composeRule.waitUntil(timeoutMillis = 10_000) {
            composeRule.onAllNodesWithTag("cashier.receipt.title").fetchSemanticsNodes().isNotEmpty()
        }

        composeRule.onAllNodesWithText("Status pembayaran: Menunggu verifikasi (belum dikonfirmasi)")
            .assertCountEquals(1)
        composeRule.onAllNodesWithText("Dibayar: Rp 0").assertCountEquals(1)
        composeRule.onAllNodesWithText("Kembalian: Rp 0").assertCountEquals(1)

        val sale = dao.getAllTransactionsForBackup().single()
        assertEquals("QRIS_STATIC", sale.paymentMethod)
        assertEquals("PENDING_VERIFICATION", sale.paymentStatus)
        assertEquals(0L, sale.paidRupiah)
        assertEquals(0L, sale.changeRupiah)
        assertEquals(null, sale.paymentConfirmedAtEpochMillis)
        assertEquals(null, sale.paymentReference)
        assertEquals(2L, dao.getAllProductsForBackup().single { it.sku == sku }.stockQuantity)
    }

    @Test
    fun failedPendingQrisPersistenceKeepsCartAndStockUnchanged() = runBlocking {
        val suffix = UUID.randomUUID().toString().take(8).uppercase()
        val productName = "E2E QRIS FAILURE $suffix"
        val sku = "E2E-QRIS-FAIL-$suffix"
        val barcode = "89976543" + suffix.filter(Char::isDigit).padEnd(5, '0').take(5)
        testSku = sku

        prepareNonPaymentTestImageAndEnableQris()

        composeRule.onNodeWithTag("nav.products").performClick()
        composeRule.onNodeWithTag("products.add").performClick()
        composeRule.onNodeWithTag("product.name").performTextInput(productName)
        composeRule.onNodeWithTag("product.sku").performTextInput(sku)
        composeRule.onNodeWithTag("product.barcode").performScrollTo().performTextInput(barcode)
        composeRule.onNodeWithTag("product.averageCost").performScrollTo().performTextInput("7500")
        composeRule.onNodeWithTag("product.price").performTextInput("12500")
        composeRule.onNodeWithTag("product.stock").performTextReplacement("3")
        composeRule.onNodeWithTag("product.save").performClick()

        composeRule.waitUntil(timeoutMillis = 10_000) {
            composeRule.onAllNodesWithTag("product.card.$sku").fetchSemanticsNodes().isNotEmpty()
        }

        composeRule.onNodeWithTag("nav.cashier").performClick()
        composeRule.onNodeWithTag("cashier.search").performTextInput(barcode)
        composeRule.waitUntil(timeoutMillis = 10_000) {
            composeRule.onAllNodesWithTag("cashier.add.$sku").fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithTag("cashier.add.$sku").performClick()
        composeRule.onNodeWithTag("cashier.list").performScrollToNode(hasText("QRIS Statis"))
        composeRule.onNodeWithText("QRIS Statis", substring = false).performClick()

        val database = testApplication.instrumentationDatabase
        database.openHelper.writableDatabase.execSQL(
            """
            CREATE TRIGGER fail_prompt31_cashier_checkout
            BEFORE INSERT ON sales_transactions
            BEGIN
                SELECT RAISE(ABORT, 'simulated cashier persistence failure');
            END
            """.trimIndent()
        )

        try {
            composeRule.onNodeWithTag("cashier.list").performScrollToNode(hasTestTag("cashier.qris.pending"))
        composeRule.onNodeWithTag("cashier.qris.pending").performClick()
            composeRule.onNodeWithTag("cashier.list").performScrollToNode(hasText("Tutup"))
            composeRule.onAllNodesWithText("Tutup", substring = false).assertCountEquals(1)

            val cartRemoveDescription = "Hapus $productName dari keranjang"
            composeRule.onNodeWithTag("cashier.list")
                .performScrollToNode(hasContentDescription(cartRemoveDescription))
            composeRule.onNodeWithContentDescription(cartRemoveDescription).assertIsEnabled()
            assertEquals(0, database.posDao().getAllTransactionsForBackup().size)
            assertEquals(
                3L,
                database.posDao().getAllProductsForBackup().single { it.sku == sku }.stockQuantity
            )
        } finally {
            database.openHelper.writableDatabase.execSQL(
                "DROP TRIGGER IF EXISTS fail_prompt31_cashier_checkout"
            )
        }
    }

    private suspend fun prepareNonPaymentTestImageAndEnableQris() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val values = ContentValues().apply {
            put(MediaStore.Images.Media.DISPLAY_NAME, "berkah-pos-qris-test.png")
            put(MediaStore.Images.Media.MIME_TYPE, "image/png")
            put(
                MediaStore.Images.Media.RELATIVE_PATH,
                Environment.DIRECTORY_PICTURES + "/BERKAH_POS_TEST"
            )
        }
        val uri = context.contentResolver.insert(
            MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
            values
        ) ?: error("Could not create the local-only QRIS test image.")
        qrisTestImageUri = uri

        val bitmap = Bitmap.createBitmap(256, 256, Bitmap.Config.ARGB_8888)
        try {
            val canvas = Canvas(bitmap)
            canvas.drawColor(Color.WHITE)
            val paint = Paint().apply {
                color = Color.BLACK
                style = Paint.Style.FILL
                isAntiAlias = false
            }
            // Deliberately non-scannable visual fixture: not a QRIS payload or merchant QR.
            val module = 8f
            for (row in 0 until 32) {
                for (column in 0 until 32) {
                    if (((row * 17 + column * 11 + row * column) % 9) < 4) {
                        canvas.drawRect(
                            column * module,
                            row * module,
                            (column + 1) * module,
                            (row + 1) * module,
                            paint
                        )
                    }
                }
            }
            context.contentResolver.openOutputStream(uri, "w")?.use { output ->
                check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, output)) {
                    "Could not write the local-only QRIS test image."
                }
            } ?: error("Could not open the local-only QRIS test image.")
        } finally {
            bitmap.recycle()
        }

        val preferences = testApplication.container.production.preferencesRepository
        preferences.saveStaticQris("SIMULASI MERCHANT UJI", uri)
        val legacyConfiguration = preferences.staticQrisConfiguration.first()
        assertEquals(true, legacyConfiguration.isConfigured)
        assertEquals(null, legacyConfiguration.merchantId)

        preferences.saveStaticQris(
            merchantName = "SIMULASI MERCHANT UJI",
            sourceUri = uri,
            merchantId = "  MID-TEST_001  "
        )
        assertEquals("MID-TEST_001", preferences.staticQrisConfiguration.first().merchantId)
        preferences.setStaticQrisEnabled(true)
    }

    @After
    fun removeOnlyThisTestSaleAndProduct() = runBlocking {
        val database = testApplication.instrumentationDatabase
        val dao = database.posDao()
        val sku = testSku
        if (sku != null) {
            val saleIds = dao.getAllTransactionItemsForBackup()
                .filter { it.skuSnapshot == sku }
                .map { it.transactionId }
                .distinct()

            saleIds.forEach { saleId ->
                database.openHelper.writableDatabase.execSQL(
                    "DELETE FROM transaction_items WHERE transactionId = ?",
                    arrayOf(saleId)
                )
                database.openHelper.writableDatabase.execSQL(
                    "DELETE FROM sales_transactions WHERE id = ?",
                    arrayOf(saleId)
                )
            }

            dao.getAllProductsForBackup()
                .filter { it.sku == sku }
                .forEach { product ->
                    database.openHelper.writableDatabase.execSQL(
                        "DELETE FROM products WHERE id = ?",
                        arrayOf(product.id)
                    )
                }
        }
        val qrisPreferences = testApplication.container.production.preferencesRepository
        qrisPreferences.removeStaticQris()
        assertEquals(null, qrisPreferences.staticQrisConfiguration.first().merchantId)
        qrisTestImageUri?.let { uri ->
            testApplication.contentResolver.delete(uri, null, null)
        }
        qrisTestImageUri = null
    }
}
