package id.berkahtigaputeri.basicpos.ui.qristransfer

import android.graphics.Bitmap
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.test.ext.junit.runners.AndroidJUnit4
import id.berkahtigaputeri.basicpos.data.qristransfer.EmvQrisTransferParser
import id.berkahtigaputeri.basicpos.domain.model.PersonalQrisTransferSessionState
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class PersonalQrisTransferSessionPresentationTest {
    @get:Rule
    val composeRule = createComposeRule()

    private var nowElapsedRealtime = 50_000L
    private lateinit var manager: PersonalQrisTransferSessionManager

    @org.junit.Before
    fun setUp() {
        manager = PersonalQrisTransferSessionManager(
            elapsedRealtime = { nowElapsedRealtime },
            qrBitmapFactory = {
                Bitmap.createBitmap(16, 16, Bitmap.Config.ARGB_8888)
            }
        )
    }

    @After
    fun tearDown() {
        manager.invalidate()
    }

    @Test
    fun scannerRequiresFreshnessAttestationBeforePreviewCanAppear() {
        composeRule.setContent {
            MaterialTheme {
                PersonalQrisTransferScannerDialog(
                    expectedAmountRupiah = EXPECTED_AMOUNT_RUPIAH,
                    pendingTransactionId = PENDING_TRANSACTION_ID,
                    sessionManager = manager,
                    onSessionActivated = {},
                    onDismiss = {}
                )
            }
        }

        composeRule.onNodeWithTag("personal-qris-transfer-freshness-attestation")
            .assertIsOff()
            .assertIsDisplayed()
        composeRule.onNodeWithText(ATTESTATION_TEXT).assertIsDisplayed()
        composeRule.onAllNodesWithTag("personal-qris-transfer-camera-preview").assertCountEquals(0)
    }

    @Test
    fun parentDrivenScannerDisposalInvalidatesPreparedSessionWithoutSuccessfulHandoff() {
        val showScanner = mutableStateOf(true)

        composeRule.setContent {
            if (showScanner.value) {
                MaterialTheme {
                    PersonalQrisTransferScannerDialog(
                        expectedAmountRupiah = EXPECTED_AMOUNT_RUPIAH,
                        pendingTransactionId = PENDING_TRANSACTION_ID,
                        sessionManager = manager,
                        onSessionActivated = {},
                        onDismiss = {}
                    )
                }
            }
        }

        composeRule.waitUntil(timeoutMillis = 5_000L) {
            manager.state.value.pendingTransactionId == PENDING_TRANSACTION_ID
        }

        composeRule.runOnIdle {
            showScanner.value = false
        }

        composeRule.waitUntil(timeoutMillis = 5_000L) {
            manager.state.value.state == PersonalQrisTransferSessionState.INVALIDATED
        }
        assertEquals(null, manager.activeQrBitmap())
        assertEquals(false, manager.retainsPayloadForTesting)
    }

    @Test
    fun scannerOnStopInvalidatesCapturedSessionBeforeSessionDialogIsShown() {
        assertTrue(manager.prepareForNewCapture(PENDING_TRANSACTION_ID))
        assertTrue(manager.captureValidatedPayload(VALID_PAYLOAD, EXPECTED_AMOUNT_RUPIAH))
        val lifecycleOwner = TestLifecycleOwner()

        composeRule.setContent {
            CompositionLocalProvider(LocalLifecycleOwner provides lifecycleOwner) {
                MaterialTheme {
                    PersonalQrisTransferScannerDialog(
                        expectedAmountRupiah = EXPECTED_AMOUNT_RUPIAH,
                        pendingTransactionId = PENDING_TRANSACTION_ID,
                        sessionManager = manager,
                        onSessionActivated = {},
                        onDismiss = {}
                    )
                }
            }
        }

        composeRule.runOnIdle {
            lifecycleOwner.moveToResumedThenStop()
        }
        composeRule.waitUntil(timeoutMillis = 5_000L) {
            manager.state.value.state == PersonalQrisTransferSessionState.INVALIDATED
        }

        assertEquals(null, manager.activeQrBitmap())
    }

    @Test
    fun activeSessionShowsQrAndCountdownThenRemovesQrAtExpiry() {
        assertTrue(manager.prepareForNewCapture(PENDING_TRANSACTION_ID))
        assertTrue(manager.captureValidatedPayload(VALID_PAYLOAD, EXPECTED_AMOUNT_RUPIAH))

        composeRule.setContent {
            MaterialTheme {
                PersonalQrisTransferSessionDialog(
                    sessionManager = manager,
                    onRequestNewQr = {},
                    onDismiss = {}
                )
            }
        }

        composeRule.onNodeWithTag("personal-qris-transfer-session-qr").assertIsDisplayed()
        composeRule.onNodeWithTag("personal-qris-transfer-session-countdown")
            .assertIsDisplayed()
        composeRule.onNodeWithText("Berlaku selama 04:00").assertIsDisplayed()

        nowElapsedRealtime += FOUR_MINUTES_MILLIS
        manager.refreshCountdown()
        composeRule.waitUntil(timeoutMillis = 5_000L) {
            manager.state.value.state == PersonalQrisTransferSessionState.EXPIRED
        }

        composeRule.onAllNodesWithTag("personal-qris-transfer-session-qr").assertCountEquals(0)
        composeRule.onNodeWithTag("personal-qris-transfer-session-expired").assertIsDisplayed()
    }

    @Test
    fun activityOnStopLifecycleEventInvalidatesActiveSession() {
        assertTrue(manager.prepareForNewCapture(PENDING_TRANSACTION_ID))
        assertTrue(manager.captureValidatedPayload(VALID_PAYLOAD, EXPECTED_AMOUNT_RUPIAH))
        val lifecycleOwner = TestLifecycleOwner()

        composeRule.setContent {
            CompositionLocalProvider(LocalLifecycleOwner provides lifecycleOwner) {
                MaterialTheme {
                    PersonalQrisTransferSessionDialog(
                        sessionManager = manager,
                        onRequestNewQr = {},
                        onDismiss = {}
                    )
                }
            }
        }

        composeRule.runOnIdle {
            // ON_STOP is delivered only after the owner has entered RESUMED.
            lifecycleOwner.moveToResumedThenStop()
        }
        composeRule.waitUntil(timeoutMillis = 5_000L) {
            manager.state.value.state == PersonalQrisTransferSessionState.INVALIDATED
        }

        composeRule.onAllNodesWithTag("personal-qris-transfer-session-qr").assertCountEquals(0)
    }

    private class TestLifecycleOwner : LifecycleOwner {
        // LifecycleRegistry transitions are driven on the main thread by each test.
        val registry = LifecycleRegistry(this)
        override val lifecycle: Lifecycle
            get() = registry

        fun moveToResumedThenStop() {
            registry.handleLifecycleEvent(Lifecycle.Event.ON_CREATE)
            registry.handleLifecycleEvent(Lifecycle.Event.ON_START)
            registry.handleLifecycleEvent(Lifecycle.Event.ON_RESUME)
            registry.handleLifecycleEvent(Lifecycle.Event.ON_PAUSE)
            registry.handleLifecycleEvent(Lifecycle.Event.ON_STOP)
        }
    }

    private companion object {
        const val PENDING_TRANSACTION_ID = 73L
        const val EXPECTED_AMOUNT_RUPIAH = 25_000L
        const val FOUR_MINUTES_MILLIS = 4 * 60 * 1000L
        const val ATTESTATION_TEXT =
            "I confirm that this receiving QR was newly generated in the recipient's official payment app within the last 30 seconds."
        val VALID_PAYLOAD = createValidPayload()

        fun createValidPayload(): String {
            fun tlv(tag: String, value: String) =
                tag + value.length.toString().padStart(2, '0') + value

            val merchantTemplate = tlv("00", "ID.CO.QRIS.WWW") +
                tlv("02", "TEST-NMID-01") +
                tlv("03", "UMI")
            val raw = tlv("00", "01") +
                tlv("01", "12") +
                tlv("51", merchantTemplate) +
                tlv("52", "5411") +
                tlv("53", "360") +
                tlv("54", EXPECTED_AMOUNT_RUPIAH.toString()) +
                tlv("58", "ID") +
                tlv("59", "SYNTHETIC MERCHANT")
            val crcInput = raw + "6304"
            return crcInput + EmvQrisTransferParser.crc16CcittFalse(crcInput)
        }
    }
}
