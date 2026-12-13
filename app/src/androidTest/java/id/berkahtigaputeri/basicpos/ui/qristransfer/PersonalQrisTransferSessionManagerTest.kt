package id.berkahtigaputeri.basicpos.ui.qristransfer

import android.graphics.Bitmap
import androidx.test.ext.junit.runners.AndroidJUnit4
import id.berkahtigaputeri.basicpos.data.qristransfer.EmvQrisTransferParser
import id.berkahtigaputeri.basicpos.domain.model.PersonalQrisTransferSessionState
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class PersonalQrisTransferSessionManagerTest {
    private var nowElapsedRealtime = 10_000L
    private var generatedBitmapCount = 0
    private lateinit var manager: PersonalQrisTransferSessionManager

    @Before
    fun setUp() {
        generatedBitmapCount = 0
        manager = newManager()
    }

    @After
    fun tearDown() {
        manager.invalidate()
    }

    @Test
    fun initialStateIsIdleWithoutQrOrPendingAssociation() {
        assertEquals(PersonalQrisTransferSessionState.IDLE, manager.state.value.state)
        assertNull(manager.state.value.pendingTransactionId)
        assertNull(manager.activeQrBitmap())
    }

    @Test
    fun invalidQrNeverProducesCapturedOrActiveSession() {
        assertTrue(manager.prepareForNewCapture(PENDING_TRANSACTION_ID))

        assertFalse(manager.captureValidatedPayload("not-a-qris-payload", EXPECTED_AMOUNT_RUPIAH))

        assertEquals(PersonalQrisTransferSessionState.IDLE, manager.state.value.state)
        assertEquals(0L, manager.state.value.remainingTimeMillis)
        assertNull(manager.activeQrBitmap())
        assertFalse(manager.retainsPayloadForTesting)
        assertEquals(0, generatedBitmapCount)
    }

    @Test
    fun validQrIsRevalidatedThenRegeneratedAndActivatedInMemory() {
        assertTrue(manager.prepareForNewCapture(PENDING_TRANSACTION_ID))

        assertTrue(manager.captureValidatedPayload(VALID_PAYLOAD, EXPECTED_AMOUNT_RUPIAH))

        assertEquals(PersonalQrisTransferSessionState.ACTIVE, manager.state.value.state)
        assertEquals(PENDING_TRANSACTION_ID, manager.currentSession?.pendingTransactionId)
        assertEquals(
            EXPECTED_AMOUNT_RUPIAH,
            manager.currentSession?.validationResult?.transferAmount?.rupiah
        )
        assertNotNull(manager.activeQrBitmap())
        assertTrue(manager.retainsPayloadForTesting)
        assertTrue(manager.retainsQrBitmapForTesting)
        assertEquals(1, generatedBitmapCount)
    }

    @Test
    fun defaultZxingEncoderRegeneratesReceivingQrBitmapInMemory() {
        val defaultManager = PersonalQrisTransferSessionManager(
            elapsedRealtime = { nowElapsedRealtime }
        )
        try {
            assertTrue(defaultManager.prepareForNewCapture(PENDING_TRANSACTION_ID))
            assertTrue(
                defaultManager.captureValidatedPayload(
                    VALID_PAYLOAD,
                    EXPECTED_AMOUNT_RUPIAH
                )
            )
            val bitmap = defaultManager.activeQrBitmap()
            assertNotNull(bitmap)
            assertEquals(640, bitmap?.width)
            assertEquals(640, bitmap?.height)
        } finally {
            defaultManager.invalidate()
        }
    }

    @Test
    fun countdownStartsOnlyAfterSuccessfulValidationAndImageGeneration() {
        assertTrue(manager.prepareForNewCapture(PENDING_TRANSACTION_ID))
        assertEquals(0L, manager.state.value.remainingTimeMillis)

        assertFalse(manager.captureValidatedPayload("malformed", EXPECTED_AMOUNT_RUPIAH))
        assertEquals(0L, manager.state.value.remainingTimeMillis)

        assertTrue(manager.captureValidatedPayload(VALID_PAYLOAD, EXPECTED_AMOUNT_RUPIAH))
        assertEquals(FOUR_MINUTES_MILLIS, manager.state.value.remainingTimeMillis)
    }

    @Test
    fun countdownDecreasesAccordingToInjectedElapsedRealtimeClock() {
        activate()
        nowElapsedRealtime += 1_250L

        manager.refreshCountdown()

        assertEquals(FOUR_MINUTES_MILLIS - 1_250L, manager.state.value.remainingTimeMillis)
    }

    @Test
    fun sessionExpiresAtTheExactFourMinuteDeadline() {
        activate()
        nowElapsedRealtime += FOUR_MINUTES_MILLIS - 1L
        manager.refreshCountdown()
        assertEquals(PersonalQrisTransferSessionState.ACTIVE, manager.state.value.state)

        nowElapsedRealtime += 1L
        manager.refreshCountdown()

        assertEquals(PersonalQrisTransferSessionState.EXPIRED, manager.state.value.state)
        assertEquals(0L, manager.state.value.remainingTimeMillis)
    }

    @Test
    fun qrImageIsUnavailableImmediatelyAtExpiry() {
        activate()
        assertNotNull(manager.activeQrBitmap())

        nowElapsedRealtime += FOUR_MINUTES_MILLIS

        assertNull(manager.activeQrBitmap())
        assertEquals(PersonalQrisTransferSessionState.EXPIRED, manager.state.value.state)
    }

    @Test
    fun expiryClearsRawPayloadAndBitmapReferences() {
        activate()
        assertTrue(manager.retainsPayloadForTesting)
        assertTrue(manager.retainsQrBitmapForTesting)

        nowElapsedRealtime += FOUR_MINUTES_MILLIS
        manager.refreshCountdown()

        assertFalse(manager.retainsPayloadForTesting)
        assertFalse(manager.retainsQrBitmapForTesting)
    }

    @Test
    fun explicitInvalidationClearsSessionAndStopsCountdown() {
        activate()

        manager.invalidate()

        assertEquals(PersonalQrisTransferSessionState.INVALIDATED, manager.state.value.state)
        assertEquals(0L, manager.state.value.remainingTimeMillis)
        assertNull(manager.activeQrBitmap())
        assertFalse(manager.retainsPayloadForTesting)
        assertFalse(manager.retainsQrBitmapForTesting)
        assertFalse(manager.captureValidatedPayload(VALID_PAYLOAD, EXPECTED_AMOUNT_RUPIAH))
    }

    @Test
    fun onStopDuringIdlePreparedCapturePreventsLaterParserActivation() {
        assertTrue(manager.prepareForNewCapture(PENDING_TRANSACTION_ID))
        assertEquals(PersonalQrisTransferSessionState.IDLE, manager.state.value.state)

        manager.onApplicationStopped()

        assertEquals(PersonalQrisTransferSessionState.INVALIDATED, manager.state.value.state)
        assertFalse(manager.captureValidatedPayload(VALID_PAYLOAD, EXPECTED_AMOUNT_RUPIAH))
        assertNull(manager.activeQrBitmap())
        assertFalse(manager.retainsPayloadForTesting)
    }

    @Test
    fun applicationOnStopInvalidatesAndResumeCannotRestoreSession() {
        activate()

        manager.onApplicationStopped()

        assertEquals(PersonalQrisTransferSessionState.INVALIDATED, manager.state.value.state)
        assertNull(manager.activeQrBitmap())
        assertFalse(manager.retainsPayloadForTesting)
        assertFalse(manager.retainsQrBitmapForTesting)
        // The manager deliberately has no resume or restore method.
        assertEquals(PersonalQrisTransferSessionState.INVALIDATED, manager.state.value.state)
    }

    @Test
    fun repeatedRefreshAndRepeatedCaptureCannotExtendAnActiveDeadline() {
        activate()
        nowElapsedRealtime += 60_000L
        manager.refreshCountdown()
        val remainingAfterMinute = manager.state.value.remainingTimeMillis

        manager.refreshCountdown()
        manager.refreshCountdown()

        assertEquals(FOUR_MINUTES_MILLIS - 60_000L, remainingAfterMinute)
        assertTrue(manager.state.value.remainingTimeMillis <= remainingAfterMinute)
        assertFalse(manager.captureValidatedPayload(SECOND_VALID_PAYLOAD, EXPECTED_AMOUNT_RUPIAH))
        assertEquals(FOUR_MINUTES_MILLIS - 60_000L, manager.state.value.remainingTimeMillis)
    }

    @Test
    fun newlyCapturedQrCanStartAnotherSessionForTheSamePendingTransaction() {
        activate()
        manager.invalidate()

        assertTrue(manager.prepareForNewCapture(PENDING_TRANSACTION_ID))
        assertTrue(manager.captureValidatedPayload(SECOND_VALID_PAYLOAD, EXPECTED_AMOUNT_RUPIAH))

        assertEquals(PersonalQrisTransferSessionState.ACTIVE, manager.state.value.state)
        assertEquals(PENDING_TRANSACTION_ID, manager.currentSession?.pendingTransactionId)
        assertNotNull(manager.activeQrBitmap())
        assertEquals(2, generatedBitmapCount)
    }

    @Test
    fun aNewManagerAfterProcessRestartHasNoRestoredSessionOrQr() {
        activate()
        val restartedManager = newManager()

        assertEquals(PersonalQrisTransferSessionState.IDLE, restartedManager.state.value.state)
        assertNull(restartedManager.state.value.pendingTransactionId)
        assertNull(restartedManager.activeQrBitmap())
        assertFalse(restartedManager.retainsPayloadForTesting)
        assertFalse(restartedManager.retainsQrBitmapForTesting)

        restartedManager.invalidate()
    }

    @Test
    fun invalidRefreshPreservesExistingPendingTransactionAssociation() {
        assertTrue(manager.prepareForNewCapture(PENDING_TRANSACTION_ID))

        assertFalse(manager.captureValidatedPayload("not-valid", EXPECTED_AMOUNT_RUPIAH))

        assertEquals(PENDING_TRANSACTION_ID, manager.state.value.pendingTransactionId)
        assertEquals(PersonalQrisTransferSessionState.IDLE, manager.state.value.state)
    }

    @Test
    fun refreshingQrOnlyChangesInMemorySessionAndKeepsSameSaleAssociation() {
        activate()
        val originalSession = manager.currentSession
        val originalTransactionId = manager.state.value.pendingTransactionId

        nowElapsedRealtime += 1_000L
        manager.refreshCountdown()

        assertEquals(originalTransactionId, manager.state.value.pendingTransactionId)
        assertEquals(originalSession, manager.currentSession)
        assertEquals(PersonalQrisTransferSessionState.ACTIVE, manager.state.value.state)
        // No repository/checkout API is present on the manager; it cannot create a sale
        // or run another stock deduction as part of QR regeneration.
    }

    @Test
    fun draftQrCanBeCapturedBeforeSaleAndBoundWithoutRestartingItsExpiry() {
        assertTrue(manager.prepareForNewCapture())
        assertTrue(manager.captureValidatedPayload(VALID_PAYLOAD, EXPECTED_AMOUNT_RUPIAH))
        val originalRemaining = manager.state.value.remainingTimeMillis

        assertEquals(null, manager.currentSession?.pendingTransactionId)
        nowElapsedRealtime += 1_000L
        manager.refreshCountdown()
        val remainingBeforeBinding = manager.state.value.remainingTimeMillis

        assertTrue(manager.bindPendingTransaction(PENDING_TRANSACTION_ID, EXPECTED_AMOUNT_RUPIAH))

        assertEquals(PENDING_TRANSACTION_ID, manager.currentSession?.pendingTransactionId)
        assertEquals(PENDING_TRANSACTION_ID, manager.state.value.pendingTransactionId)
        assertTrue(manager.state.value.remainingTimeMillis < originalRemaining)
        assertEquals(remainingBeforeBinding, manager.state.value.remainingTimeMillis)
    }

    @Test
    fun draftQrBindingRejectsDifferentSaleAmount() {
        assertTrue(manager.prepareForNewCapture())
        assertTrue(manager.captureValidatedPayload(VALID_PAYLOAD, EXPECTED_AMOUNT_RUPIAH))

        assertFalse(manager.bindPendingTransaction(PENDING_TRANSACTION_ID, EXPECTED_AMOUNT_RUPIAH + 1L))
        assertEquals(null, manager.state.value.pendingTransactionId)
        assertEquals(PersonalQrisTransferSessionState.ACTIVE, manager.state.value.state)
    }

    @Test
    fun preparedUnboundCaptureIsInvalidatedWhenApplicationStops() {
        assertTrue(manager.prepareForNewCapture())

        manager.onApplicationStopped()

        assertEquals(PersonalQrisTransferSessionState.INVALIDATED, manager.state.value.state)
        assertFalse(manager.captureValidatedPayload(VALID_PAYLOAD, EXPECTED_AMOUNT_RUPIAH))
    }

    private fun activate() {
        assertTrue(manager.prepareForNewCapture(PENDING_TRANSACTION_ID))
        assertTrue(manager.captureValidatedPayload(VALID_PAYLOAD, EXPECTED_AMOUNT_RUPIAH))
    }

    private fun newManager() = PersonalQrisTransferSessionManager(
        elapsedRealtime = { nowElapsedRealtime },
        qrBitmapFactory = {
            generatedBitmapCount += 1
            Bitmap.createBitmap(16, 16, Bitmap.Config.ARGB_8888)
        }
    )

    private companion object {
        const val PENDING_TRANSACTION_ID = 73L
        const val EXPECTED_AMOUNT_RUPIAH = 25_000L
        const val FOUR_MINUTES_MILLIS = 4 * 60 * 1000L
        val VALID_PAYLOAD = createValidPayload("SYNTHETIC MERCHANT")
        val SECOND_VALID_PAYLOAD = createValidPayload("SECOND TEST MERCHANT")

        fun createValidPayload(merchantName: String): String {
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
                tlv("59", merchantName)
            val crcInput = raw + "6304"
            return crcInput + EmvQrisTransferParser.crc16CcittFalse(crcInput)
        }
    }
}
