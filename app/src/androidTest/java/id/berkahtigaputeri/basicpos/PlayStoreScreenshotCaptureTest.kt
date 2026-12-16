package id.berkahtigaputeri.basicpos

import android.graphics.Bitmap
import android.content.ContentValues
import android.provider.MediaStore
import android.os.ParcelFileDescriptor
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.performTextInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import id.berkahtigaputeri.basicpos.data.local.entity.SalesTransactionEntity
import id.berkahtigaputeri.basicpos.data.local.entity.TransactionItemEntity
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import kotlinx.coroutines.runBlocking
import java.util.Calendar

/**
 * Captures genuine BERKAH POS UI screens from the API 36 Android emulator.
 *
 * The instrumentation runner uses an isolated Room database and DataStore. Demo products,
 * the visible checkout, and synthetic historical comparison sales are test-only; cleanup
 * removes their transaction rows and products before the workflow job finishes.
 */
@RunWith(AndroidJUnit4::class)
class PlayStoreScreenshotCaptureTest {
    @get:Rule
    val composeRule = androidx.compose.ui.test.junit4.createAndroidComposeRule<MainActivity>()

    private val instrumentation
        get() = InstrumentationRegistry.getInstrumentation()

    private val testApplication: BerkahPosTestApplication
        get() = instrumentation.targetContext.applicationContext as BerkahPosTestApplication

    private val sampleSkus = setOf("CONTOH-001", "CONTOH-002", "CONTOH-003")

    @Test
    fun capturePlayStorePhoneScreenshotsFromRunningApp() {
        // The headless Google APIs emulator can leave its idle Pixel Launcher process
        // unresponsive while the POS activity is foregrounded. Stop that background-only
        // launcher process so its system ANR dialog cannot cover the captured app screens.
        stopHeadlessEmulatorLauncher()
        composeRule.waitForIdle()

        // Add only the app's explicit sample catalogue. This operation does not seed sales.
        composeRule.onNodeWithTag("nav.products").performClick()
        composeRule.onNodeWithText("Coba dengan data contoh").performClick()
        composeRule.onNodeWithText("Tambahkan contoh").performClick()

        composeRule.waitUntil(timeoutMillis = 10_000) {
            composeRule.onAllNodesWithTag("product.card.CONTOH-001")
                .fetchSemanticsNodes().isNotEmpty()
        }
        // LazyColumn composes only visible rows. Verify all three rows in the isolated database,
        // while the capture shows the first real catalogue card on screen.
        val seededProducts = runBlocking {
            testApplication.instrumentationDatabase.posDao().getAllProductsForBackup()
                .count { it.sku in sampleSkus }
        }
        assertEquals(3, seededProducts)
        capture("02-katalog-produk.png")

        // Add one sample product to the cart and capture the real cashier workflow.
        composeRule.onNodeWithTag("nav.cashier").performClick()
        composeRule.waitUntil(timeoutMillis = 10_000) {
            composeRule.onAllNodesWithTag("cashier.add.CONTOH-001")
                .fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithTag("cashier.add.CONTOH-001").performClick()
        composeRule.onNodeWithTag("cashier.list").performScrollToNode(hasText("Keranjang"))
        capture("03-kasir-keranjang.png")

        // Enter payment through the real UI. Hide the keyboard before capturing.
        composeRule.onNodeWithTag("cashier.list")
            .performScrollToNode(hasTestTag("cashier.paid"))
        composeRule.onNodeWithTag("cashier.paid").performTextInput("20000")
        composeRule.onNodeWithTag("cashier.paid").performImeAction()
        composeRule.waitForIdle()
        capture("04-pembayaran.png")

        // Complete one genuine checkout in the isolated instrumentation database.
        composeRule.onNodeWithTag("cashier.list")
            .performScrollToNode(hasTestTag("cashier.checkout"))
        composeRule.onNodeWithTag("cashier.checkout").assertIsEnabled().performClick()
        composeRule.waitUntil(timeoutMillis = 10_000) {
            composeRule.onAllNodesWithTag("cashier.receipt.title")
                .fetchSemanticsNodes().isNotEmpty()
        }
        capture("05-transaksi-tersimpan.png")

        // Capture the saved transaction list and its receipt detail.
        composeRule.onNodeWithTag("cashier.receipt.done").performClick()
        composeRule.onNodeWithTag("nav.transactions").performClick()
        composeRule.waitUntil(timeoutMillis = 10_000) {
            composeRule.onAllNodesWithTag("transactions.row")
                .fetchSemanticsNodes().isNotEmpty()
        }
        capture("06-riwayat-transaksi.png")

        composeRule.onNodeWithTag("transactions.row").performClick()
        composeRule.waitUntil(timeoutMillis = 10_000) {
            composeRule.onAllNodesWithTag("transactions.receipt.title")
                .fetchSemanticsNodes().isNotEmpty()
        }
        capture("07-detail-struk.png")

        // Finish with the business dashboard populated by the checkout and test-only history.
        composeRule.onNodeWithTag("nav.dashboard").performClick()
        composeRule.waitUntil(timeoutMillis = 10_000) {
            composeRule.onAllNodesWithText("Total nilai transaksi terkonfirmasi hari ini (termasuk pajak)")
                .fetchSemanticsNodes().isNotEmpty()
        }

        // Populate historical comparisons only in this isolated screenshot-test database.
        // The dates are relative to the device's current local calendar, never hard-coded.
        runBlocking { seedHistoricalSalesForGrowth() }

        // First preserve the dashboard's top-of-page business overview. Sales Growth is below
        // the new finance card in a LazyColumn, so it is intentionally brought into composition
        // only after the overview screenshot has been captured.
        capture("01-ringkasan-usaha.png")

        // Scroll to the lazy item before looking for its percentage text/semantics.
        composeRule.onNodeWithTag("dashboard.list")
            .performScrollToNode(hasTestTag("sales-growth.section"))
        composeRule.waitUntil(timeoutMillis = 10_000) {
            composeRule.onAllNodesWithText("+25,0%")
                .fetchSemanticsNodes().isNotEmpty()
        }

        // Capture the full Sales Growth Intelligence card as a dedicated feature image.
        composeRule.waitUntil(timeoutMillis = 10_000) {
            composeRule.onAllNodesWithTag("sales-growth.chart")
                .fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithTag("sales-growth.section").performScrollTo()
        composeRule.waitForIdle()
        capture("08-analisis-pertumbuhan.png")

        // Capture Level 2 from the production dashboard composable using a synthetic,
        // isolated 120-day history. No real customer or production database is involved.
        runBlocking { seedHistoricalSalesForPredictiveIntelligence() }
        val productIdForCapture = runBlocking {
            testApplication.instrumentationDatabase.posDao().getAllProductsForBackup()
                .single { it.sku == "CONTOH-001" }.id
        }
        composeRule.onNodeWithTag("dashboard.list")
            .performScrollToNode(hasTestTag("predictive.section"))
        composeRule.waitUntil(timeoutMillis = 20_000) {
            composeRule.onAllNodesWithTag("predictive.forecast.total")
                .fetchSemanticsNodes().isNotEmpty() &&
                composeRule.onAllNodesWithTag("predictive.stock.product-$productIdForCapture")
                    .fetchSemanticsNodes().isNotEmpty()
        }

        composeRule.onNodeWithTag("predictive.forecast.total").performScrollTo()
        capture("09-prediksi-omzet-7-hari.png")

        composeRule.onNodeWithTag("predictive.stock.product-$productIdForCapture").performScrollTo()
        capture("10-sales-velocity-cakupan-stok.png")

        composeRule.onNodeWithTag("predictive.anomalies").performScrollTo()
        composeRule.waitUntil(timeoutMillis = 10_000) {
            composeRule.onAllNodesWithTag("predictive.anomaly.candidate")
                .fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithTag("predictive.anomaly.candidate").performScrollTo()
        capture("11-kandidat-anomali-statistik.png")
    }

    @After
    fun removeOnlyThisCaptureTestData() = runBlocking {
        // The instrumentation runner provides a dedicated test database, never a user database.
        val database = testApplication.instrumentationDatabase
        val dao = database.posDao()
        val sampleSaleIds = dao.getAllTransactionItemsForBackup()
            .filter { it.skuSnapshot in sampleSkus }
            .map { it.transactionId }
            .distinct()

        sampleSaleIds.forEach { saleId ->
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
            .filter { it.sku in sampleSkus }
            .forEach { product ->
                database.openHelper.writableDatabase.execSQL(
                    "DELETE FROM products WHERE id = ?",
                    arrayOf(product.id)
                )
            }
    }

    private suspend fun seedHistoricalSalesForPredictiveIntelligence() {
        val dao = testApplication.instrumentationDatabase.posDao()
        val sampleProduct = dao.getAllProductsForBackup().single { it.sku == "CONTOH-001" }
        val weeklyTurnoverPattern = listOf(
            90_000L, 95_000L, 97_000L, 99_000L,
            101_000L, 103_000L, 105_000L, 110_000L
        )
        val growthSalesByDaysAgo = mapOf(
            7 to 8_000L,
            6 to 9_000L,
            5 to 10_000L,
            4 to 12_000L,
            3 to 13_000L,
            2 to 14_000L,
            1 to 12_000L
        )
        val now = System.currentTimeMillis()

        // Seed 120 consecutive local calendar dates. The data is deliberately synthetic and
        // exists only in the isolated instrumentation database to exercise real app UI states.
        // One recent date is a controlled outlier; its same-weekday baseline has median Rp100k,
        // MAD Rp4k, sixteen same-weekday observations in the 120-day baseline window, and a displayed modified Z-score rounded to 4,2.
        for (daysAgo in 1..120) {
            val createdAt = Calendar.getInstance().apply {
                timeInMillis = now
                add(Calendar.DAY_OF_YEAR, -daysAgo)
                set(Calendar.HOUR_OF_DAY, 10)
                set(Calendar.MINUTE, 0)
                set(Calendar.SECOND, 0)
                set(Calendar.MILLISECOND, 0)
            }.timeInMillis
            val weeklyIndex = ((daysAgo - 1) / 7) % weeklyTurnoverPattern.size
            val baseAmount = if (daysAgo == 4) {
                112_920L
            } else {
                weeklyTurnoverPattern[weeklyIndex]
            }
            val turnover = Math.addExact(baseAmount, growthSalesByDaysAgo[daysAgo] ?: 0L)
            val transactionId = dao.insertTransaction(
                SalesTransactionEntity(
                    transactionNumber = "CAPTURE-PREDICTIVE-$daysAgo",
                    createdAtEpochMillis = createdAt,
                    subtotalRupiah = turnover,
                    discountRupiah = 0L,
                    taxRupiah = 0L,
                    totalRupiah = turnover,
                    paidRupiah = turnover,
                    changeRupiah = 0L
                )
            )
            dao.insertTransactionItems(
                listOf(
                    TransactionItemEntity(
                        transactionId = transactionId,
                        productId = sampleProduct.id,
                        productNameSnapshot = sampleProduct.name,
                        skuSnapshot = sampleProduct.sku,
                        unitPriceRupiah = turnover,
                        quantity = 1L,
                        lineTotalRupiah = turnover
                    )
                )
            )
        }
    }

    private suspend fun seedHistoricalSalesForGrowth() {
        val dao = testApplication.instrumentationDatabase.posDao()
        val sampleProduct = dao.getAllProductsForBackup().single { it.sku == "CONTOH-001" }
        val amountsByDaysAgo = listOf(
            7 to 8_000L,
            6 to 9_000L,
            5 to 10_000L,
            4 to 12_000L,
            3 to 13_000L,
            2 to 14_000L,
            1 to 12_000L
        )
        val now = System.currentTimeMillis()

        amountsByDaysAgo.forEach { (daysAgo, amountRupiah) ->
            val createdAt = Calendar.getInstance().apply {
                timeInMillis = now
                add(Calendar.DAY_OF_YEAR, -daysAgo)
                // Keep all comparison rows safely before today's partial-period cutoff,
                // independent of the emulator's wall-clock hour at test execution.
                set(Calendar.HOUR_OF_DAY, 0)
                set(Calendar.MINUTE, 0)
                set(Calendar.SECOND, 0)
                set(Calendar.MILLISECOND, 0)
            }.timeInMillis
            val transactionId = dao.insertTransaction(
                SalesTransactionEntity(
                    transactionNumber = "CAPTURE-HISTORY-$daysAgo",
                    createdAtEpochMillis = createdAt,
                    subtotalRupiah = amountRupiah,
                    discountRupiah = 0L,
                    taxRupiah = 0L,
                    totalRupiah = amountRupiah,
                    paidRupiah = amountRupiah,
                    changeRupiah = 0L
                )
            )
            dao.insertTransactionItems(
                listOf(
                    TransactionItemEntity(
                        transactionId = transactionId,
                        productId = sampleProduct.id,
                        productNameSnapshot = sampleProduct.name,
                        skuSnapshot = sampleProduct.sku,
                        unitPriceRupiah = amountRupiah,
                        quantity = 1L,
                        lineTotalRupiah = amountRupiah
                    )
                )
            )
        }
    }

    private fun stopHeadlessEmulatorLauncher() {
        val shellOutput = instrumentation.uiAutomation.executeShellCommand(
            "am force-stop com.google.android.apps.nexuslauncher"
        )
        ParcelFileDescriptor.AutoCloseInputStream(shellOutput).use { it.readBytes() }
    }

    private fun capture(fileName: String) {
        composeRule.waitForIdle()
        // Allow the UI and system bars to finish drawing on the emulator before capture.
        Thread.sleep(350)
        val bitmap: Bitmap = instrumentation.uiAutomation.takeScreenshot()
            ?: error("Android UI screenshot capture returned null for $fileName")
        // Publish the PNG to the emulator's shared Pictures collection. MediaStore
        // keeps the files available to adb after Gradle uninstalls the instrumentation APK.
        val resolver = instrumentation.targetContext.contentResolver
        val values = ContentValues().apply {
            put(MediaStore.Images.Media.DISPLAY_NAME, fileName)
            put(MediaStore.Images.Media.MIME_TYPE, "image/png")
            put(MediaStore.Images.Media.RELATIVE_PATH, "Pictures/BERKAH_POS_Play_Store")
            put(MediaStore.Images.Media.IS_PENDING, 1)
        }
        val uri = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
            ?: error("Android could not create a MediaStore item for $fileName")
        try {
            val output = resolver.openOutputStream(uri)
                ?: error("Android could not open the screenshot output stream for $fileName")
            output.use { stream ->
                check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, stream)) {
                    "Android could not encode screenshot: $fileName"
                }
                stream.flush()
            }
            values.clear()
            values.put(MediaStore.Images.Media.IS_PENDING, 0)
            check(resolver.update(uri, values, null, null) == 1) {
                "Android could not finalize screenshot in MediaStore: $fileName"
            }
        } catch (error: Throwable) {
            resolver.delete(uri, null, null)
            throw error
        } finally {
            bitmap.recycle()
        }
    }
}
