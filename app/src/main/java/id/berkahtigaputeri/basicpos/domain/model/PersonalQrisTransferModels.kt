package id.berkahtigaputeri.basicpos.domain.model

/**
 * A positive Rupiah amount extracted and accepted by the personal QRIS validator.
 *
 * This value is held only in the temporary in-memory QR session; it is not a
 * persistent transaction or backup model.
 */
@JvmInline
value class ValidatedPersonalQrisTransferAmount(val rupiah: Long) {
    init {
        require(rupiah > 0L) { "Nominal transfer QRIS harus lebih dari nol." }
    }
}

/** Fatal validation errors that prevent a QR payload from opening a usable session. */
enum class PersonalQrisValidationError {
    EMPTY_QR_PAYLOAD,
    INVALID_QR_FORMAT,
    TRANSFER_AMOUNT_MISSING,
    INVALID_TRANSFER_AMOUNT,
    UNSUPPORTED_CURRENCY
}

/** Validation output only. The source QR payload is deliberately not retained here. */
data class PersonalQrisQrValidationResult(
    val isValid: Boolean,
    val transferAmount: ValidatedPersonalQrisTransferAmount? = null,
    val errors: List<PersonalQrisValidationError> = emptyList()
) {
    init {
        require(
            if (isValid) {
                transferAmount != null && errors.isEmpty()
            } else {
                transferAmount == null && errors.isNotEmpty()
            }
        ) {
            "Hasil validasi QR harus memiliki nominal valid atau daftar kesalahan."
        }
    }
}

/** The complete lifecycle state set for a temporary Personal QRIS Transfer QR. */
enum class PersonalQrisTransferSessionState {
    IDLE,
    CAPTURED,
    ACTIVE,
    EXPIRED,
    INVALIDATED
}

/**
 * Non-persistent metadata for one validated temporary QR. A null transaction ID means
 * the QR has been validated for a checkout draft but the sale has not yet been saved.
 * The QR payload, image, and expiry timestamp are never part of this model.
 */
data class PersonalQrisTransferSession(
    val pendingTransactionId: Long?,
    val validationResult: PersonalQrisQrValidationResult
) {
    init {
        require(pendingTransactionId == null || pendingTransactionId > 0L) {
            "ID transaksi tertunda tidak valid."
        }
        require(validationResult.isValid && validationResult.transferAmount != null) {
            "Sesi hanya dapat dibuat dari QR yang berhasil divalidasi."
        }
    }
}
