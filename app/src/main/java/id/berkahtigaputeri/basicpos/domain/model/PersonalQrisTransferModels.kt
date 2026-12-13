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

/**
 * Validation output only. The source QR payload is deliberately not retained here.
 */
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

/** A QR session is transient and has no Room or backup representation. */
enum class PersonalQrisTransferSessionState {
    INVALID,
    VALIDATED,
    EXPIRED
}

/**
 * In-memory session metadata for one validated QR capture.
 *
 * No raw QR text, QR image, or decoded payload is retained in this model.
 */
data class PersonalQrisTransferSession(
    val validationResult: PersonalQrisQrValidationResult,
    val capturedAtEpochMillis: Long,
    val expiresAtEpochMillis: Long
) {
    init {
        require(capturedAtEpochMillis >= 0L) { "Waktu capture tidak valid." }
        require(expiresAtEpochMillis > capturedAtEpochMillis) {
            "Waktu kedaluwarsa harus setelah waktu capture."
        }
    }

    fun stateAt(epochMillis: Long): PersonalQrisTransferSessionState =
        when {
            epochMillis >= expiresAtEpochMillis -> PersonalQrisTransferSessionState.EXPIRED
            !validationResult.isValid -> PersonalQrisTransferSessionState.INVALID
            else -> PersonalQrisTransferSessionState.VALIDATED
        }
}
