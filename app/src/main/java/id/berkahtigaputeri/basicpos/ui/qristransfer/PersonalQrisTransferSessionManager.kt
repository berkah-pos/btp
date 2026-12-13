package id.berkahtigaputeri.basicpos.ui.qristransfer

import android.graphics.Bitmap
import android.graphics.Color
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import com.google.zxing.BarcodeFormat
import com.google.zxing.qrcode.QRCodeWriter
import id.berkahtigaputeri.basicpos.data.qristransfer.EmvQrisTransferParser
import id.berkahtigaputeri.basicpos.domain.model.PersonalQrisTransferSession
import id.berkahtigaputeri.basicpos.domain.model.PersonalQrisTransferSessionState
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Owns one temporary receiving QR entirely in process memory.
 *
 * This class intentionally has no repository, Room, DataStore, backup, or checkout
 * dependency. The pending transaction ID is association metadata only; this manager
 * never creates or modifies a sale and never deducts stock.
 */
class PersonalQrisTransferSessionManager(
    private val elapsedRealtime: () -> Long = SystemClock::elapsedRealtime,
    private val qrBitmapFactory: (String) -> Bitmap = ::createPersonalQrisTransferQrBitmap,
    private val mainHandler: Handler = Handler(Looper.getMainLooper())
) {
    private val lock = Any()
    private val mutableState = MutableStateFlow(PersonalQrisTransferSessionSnapshot())
    val state: StateFlow<PersonalQrisTransferSessionSnapshot> = mutableState.asStateFlow()

    private var pendingTransactionId: Long? = null
    private var capturePrepared = false
    private var retainedRawPayload: String? = null
    private var retainedQrBitmap: Bitmap? = null
    private var deadlineElapsedRealtime: Long? = null

    private val countdownRunnable = Runnable { refreshCountdown() }

    val currentSession: PersonalQrisTransferSession?
        get() = mutableState.value.session

    /**
     * Opens a fresh scanner attempt for the supplied existing pending sale.
     *
     * Terminal sessions may be reset only when the scanner is explicitly reopened.
     * An active session cannot be replaced or have its expiry extended.
     */
    fun prepareForNewCapture(transactionId: Long? = null): Boolean {
        if (transactionId != null && transactionId <= 0L) return false

        synchronized(lock) {
            when (mutableState.value.state) {
                PersonalQrisTransferSessionState.ACTIVE,
                PersonalQrisTransferSessionState.CAPTURED -> return false

                PersonalQrisTransferSessionState.EXPIRED,
                PersonalQrisTransferSessionState.INVALIDATED -> {
                    cancelCountdownLocked()
                    clearRetainedValuesLocked()
                    pendingTransactionId = null
                    mutableState.value = PersonalQrisTransferSessionSnapshot()
                }

                PersonalQrisTransferSessionState.IDLE -> Unit
            }

            pendingTransactionId = transactionId
            capturePrepared = true
            mutableState.value = mutableState.value.copy(
                pendingTransactionId = transactionId
            )
            return true
        }
    }

    /**
     * Accepts a raw payload only after the unchanged EMV parser accepts the exact payload.
     * The QR bitmap is regenerated locally and the four-minute window starts only after
     * validation and QR generation have both succeeded.
     */
    fun captureValidatedPayload(
        payload: String,
        expectedAmountRupiah: Long
    ): Boolean {
        if (payload.isBlank() || expectedAmountRupiah <= 0L) return false

        // Re-validate the exact payload here so a caller cannot pair an unrelated valid
        // result with a different raw payload.
        val validationResult = EmvQrisTransferParser.parse(
            payload = payload,
            expectedAmountRupiah = expectedAmountRupiah
        )
        if (!validationResult.isValid || validationResult.transferAmount == null) return false

        val (transactionId, session) = synchronized(lock) {
            if (mutableState.value.state != PersonalQrisTransferSessionState.IDLE) {
                return false
            }
            if (!capturePrepared) return false
            val existingTransactionId = pendingTransactionId
            retainedRawPayload = payload
            val capturedSession = PersonalQrisTransferSession(
                pendingTransactionId = existingTransactionId,
                validationResult = validationResult
            )
            mutableState.value = PersonalQrisTransferSessionSnapshot(
                state = PersonalQrisTransferSessionState.CAPTURED,
                pendingTransactionId = existingTransactionId,
                session = capturedSession
            )
            existingTransactionId to capturedSession
        }

        val bitmap = try {
            qrBitmapFactory(payload)
        } catch (_: Exception) {
            null
        }

        if (bitmap == null) {
            synchronized(lock) {
                if (mutableState.value.state == PersonalQrisTransferSessionState.CAPTURED) {
                    finishSessionLocked(PersonalQrisTransferSessionState.INVALIDATED)
                }
            }
            return false
        }

        val deadline = try {
            Math.addExact(elapsedRealtime(), SESSION_VALIDITY_DURATION_MILLIS)
        } catch (_: ArithmeticException) {
            synchronized(lock) {
                if (mutableState.value.state == PersonalQrisTransferSessionState.CAPTURED) {
                    finishSessionLocked(PersonalQrisTransferSessionState.INVALIDATED)
                }
            }
            return false
        }

        synchronized(lock) {
            if (mutableState.value.state != PersonalQrisTransferSessionState.CAPTURED ||
                !capturePrepared ||
                pendingTransactionId != transactionId
            ) {
                return false
            }

            retainedQrBitmap = bitmap
            deadlineElapsedRealtime = deadline
            capturePrepared = false
            mutableState.value = PersonalQrisTransferSessionSnapshot(
                state = PersonalQrisTransferSessionState.ACTIVE,
                pendingTransactionId = transactionId,
                session = session,
                remainingTimeMillis = SESSION_VALIDITY_DURATION_MILLIS
            )
            scheduleNextTickLocked(SESSION_VALIDITY_DURATION_MILLIS)
        }
        return true
    }

    /**
     * Binds a validated draft QR to the sale returned by atomic checkout. This changes
     * association metadata only and never changes the original monotonic expiry.
     * It also works after expiry/invalidation so the pending sale can be refreshed.
     */
    fun bindPendingTransaction(transactionId: Long, expectedAmountRupiah: Long): Boolean {
        if (transactionId <= 0L || expectedAmountRupiah <= 0L) return false
        synchronized(lock) {
            val currentSession = mutableState.value.session ?: return false
            val validatedAmount = currentSession.validationResult.transferAmount?.rupiah
                ?: return false
            if (validatedAmount != expectedAmountRupiah) return false
            if (pendingTransactionId != null && pendingTransactionId != transactionId) return false
            if (
                currentSession.pendingTransactionId != null &&
                currentSession.pendingTransactionId != transactionId
            ) return false

            pendingTransactionId = transactionId
            mutableState.value = mutableState.value.copy(
                pendingTransactionId = transactionId,
                session = currentSession.copy(pendingTransactionId = transactionId)
            )
            return true
        }
    }

    /**
     * Returns a QR image only while its monotonic deadline has not been reached.
     * This method synchronously applies an overdue expiry before returning the image.
     */
    fun activeQrBitmap(): Bitmap? = synchronized(lock) {
        if (mutableState.value.state != PersonalQrisTransferSessionState.ACTIVE) {
            return@synchronized null
        }

        val deadline = deadlineElapsedRealtime ?: run {
            finishSessionLocked(PersonalQrisTransferSessionState.INVALIDATED)
            return@synchronized null
        }
        if (elapsedRealtime() >= deadline) {
            finishSessionLocked(PersonalQrisTransferSessionState.EXPIRED)
            return@synchronized null
        }
        retainedQrBitmap
    }

    /** Re-evaluates the fixed monotonic deadline; it never changes or extends it. */
    fun refreshCountdown() {
        synchronized(lock) {
            if (mutableState.value.state != PersonalQrisTransferSessionState.ACTIVE) return

            val deadline = deadlineElapsedRealtime ?: run {
                finishSessionLocked(PersonalQrisTransferSessionState.INVALIDATED)
                return
            }
            val now = elapsedRealtime()
            if (now >= deadline) {
                finishSessionLocked(PersonalQrisTransferSessionState.EXPIRED)
                return
            }

            val remaining = deadline - now
            if (mutableState.value.remainingTimeMillis != remaining) {
                mutableState.value = mutableState.value.copy(
                    remainingTimeMillis = remaining
                )
            }
            scheduleNextTickLocked(remaining)
        }
    }

    /** Explicit closure invalidates an active or partially captured session. */
    fun invalidate() {
        synchronized(lock) {
            when (mutableState.value.state) {
                PersonalQrisTransferSessionState.ACTIVE,
                PersonalQrisTransferSessionState.CAPTURED ->
                    finishSessionLocked(PersonalQrisTransferSessionState.INVALIDATED)

                PersonalQrisTransferSessionState.IDLE -> {
                    if (capturePrepared) {
                        // Invalidate prepared draft captures even before a sale ID exists.
                        finishSessionLocked(PersonalQrisTransferSessionState.INVALIDATED)
                    } else {
                        cancelCountdownLocked()
                    }
                }

                PersonalQrisTransferSessionState.EXPIRED,
                PersonalQrisTransferSessionState.INVALIDATED -> cancelCountdownLocked()
            }
        }
    }

    /** Called from the Activity lifecycle observer for Lifecycle.Event.ON_STOP. */
    fun onApplicationStopped() {
        invalidate()
    }

    internal val retainsPayloadForTesting: Boolean
        get() = synchronized(lock) { retainedRawPayload != null }

    internal val retainsQrBitmapForTesting: Boolean
        get() = synchronized(lock) { retainedQrBitmap != null }

    private fun scheduleNextTickLocked(remainingMillis: Long) {
        mainHandler.removeCallbacks(countdownRunnable)
        mainHandler.postDelayed(
            countdownRunnable,
            minOf(COUNTDOWN_UPDATE_INTERVAL_MILLIS, remainingMillis)
        )
    }

    private fun cancelCountdownLocked() {
        mainHandler.removeCallbacks(countdownRunnable)
    }

    private fun finishSessionLocked(finalState: PersonalQrisTransferSessionState) {
        cancelCountdownLocked()
        capturePrepared = false
        clearRetainedValuesLocked()
        mutableState.value = mutableState.value.copy(
            state = finalState,
            remainingTimeMillis = 0L
        )
    }

    private fun clearRetainedValuesLocked() {
        retainedRawPayload = null
        retainedQrBitmap = null
        deadlineElapsedRealtime = null
    }

    private companion object {
        private const val SESSION_VALIDITY_DURATION_MILLIS = 4 * 60 * 1000L
        private const val COUNTDOWN_UPDATE_INTERVAL_MILLIS = 250L
    }
}

private const val QR_BITMAP_SIZE = 640

private fun createPersonalQrisTransferQrBitmap(payload: String): Bitmap {
    val matrix = QRCodeWriter().encode(
        payload,
        BarcodeFormat.QR_CODE,
        QR_BITMAP_SIZE,
        QR_BITMAP_SIZE
    )
    val pixels = IntArray(QR_BITMAP_SIZE * QR_BITMAP_SIZE)
    for (y in 0 until QR_BITMAP_SIZE) {
        for (x in 0 until QR_BITMAP_SIZE) {
            pixels[y * QR_BITMAP_SIZE + x] =
                if (matrix.get(x, y)) Color.BLACK else Color.WHITE
        }
    }
    return Bitmap.createBitmap(
        pixels,
        QR_BITMAP_SIZE,
        QR_BITMAP_SIZE,
        Bitmap.Config.ARGB_8888
    )
}

/** Observable presentation state; the raw decoded payload is never included. */
data class PersonalQrisTransferSessionSnapshot(
    val state: PersonalQrisTransferSessionState = PersonalQrisTransferSessionState.IDLE,
    val pendingTransactionId: Long? = null,
    val session: PersonalQrisTransferSession? = null,
    val remainingTimeMillis: Long = 0L
)
