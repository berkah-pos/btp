package id.berkahtigaputeri.basicpos

import android.graphics.Bitmap
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.test.espresso.Espresso.pressBack
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.io.FileOutputStream

/**
 * Captures genuine BERKAH POS UI screens from the API 36 Android emulator.
 *
 * The instrumentation runner uses an isolated Room database and DataStore. All demo
 * products and the single checkout created here are test-only and are discarded with
 * the emulator after this workflow job.
 */
@RunWith(AndroidJUnit4::class)
class PlayStoreScreenshotCaptureTest {
    @get:Rule
    val composeRule = androidx.compose.ui.test.junit4.createAndroidComposeRule<MainActivity>()

    private val instrumentation
        get() = InstrumentationRegistry.getInstrumentation()

    @Test
    fun capturePlayStorePhoneScreenshotsFromRunningApp() {
        // Add only the app's explicit sample catalogue. This operation does not seed sales.
        composeRule.onNodeWithTag("nav.products").performClick()
        composeRule.onNodeWithText("Coba dengan data contoh").performClick()
        composeRule.onNodeWithText("Tambahkan contoh").performClick()

        composeRule.waitUntil(timeoutMillis = 10_000) {
            composeRule.onAllNodesWithTag("product.card.CONTOH-001")
                .fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onAllNodesWithTag("product.card.CONTOH-002").assertCountEquals(1)
        composeRule.onAllNodesWithTag("product.card.CONTOH-003").assertCountEquals(1)
        capture("02-katalog-produk.png")

        // Add one sample product to the cart and capture the real cashier workflow.
        composeRule.onNodeWithTag("nav.cashier").performClick()
        composeRule.waitUntil(timeoutMillis = 10_000) {
            composeRule.onAllNodesWithTag("cashier.add.CONTOH-001")
                .fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithTag("cashier.add.CONTOH-001").performClick()
        composeRule.onNodeWithText("Keranjang").performScrollTo()
        capture("03-kasir-keranjang.png")

        // Enter payment through the real UI. Hide the keyboard before capturing.
        composeRule.onNodeWithTag("cashier.paid").performScrollTo().performTextInput("20000")
        pressBack()
        composeRule.waitForIdle()
        capture("04-pembayaran.png")

        // Complete one genuine checkout in the isolated instrumentation database.
        composeRule.onNodeWithTag("cashier.checkout").performScrollTo().assertIsEnabled().performClick()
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

        // Finish with the business dashboard populated by that same checkout.
        composeRule.onNodeWithTag("nav.dashboard").performClick()
        composeRule.waitUntil(timeoutMillis = 10_000) {
            composeRule.onAllNodesWithText("Penjualan hari ini")
                .fetchSemanticsNodes().isNotEmpty()
        }
        capture("01-ringkasan-usaha.png")
    }

    private fun capture(fileName: String) {
        composeRule.waitForIdle()
        // Allow the UI and system bars to finish drawing on the emulator before capture.
        Thread.sleep(350)
        val bitmap: Bitmap = instrumentation.uiAutomation.takeScreenshot()
            ?: error("Android UI screenshot capture returned null for $fileName")
        val targetDirectory = File(
            instrumentation.targetContext.getExternalFilesDir(null)
                ?: error("App external files directory is unavailable"),
            "play-store-screenshots"
        )
        check(targetDirectory.mkdirs() || targetDirectory.isDirectory) {
            "Cannot create screenshot output directory: ${targetDirectory.absolutePath}"
        }
        val output = File(targetDirectory, fileName)
        FileOutputStream(output).use { stream ->
            check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, stream)) {
                "Android could not encode screenshot: $fileName"
            }
            stream.flush()
        }
        bitmap.recycle()
        check(output.length() > 20_000L) {
            "Screenshot file looks incomplete: $fileName (${output.length()} bytes)"
        }
    }
}
