package id.berkahtigaputeri.basicpos.domain.model

/**
 * Normalized provider status used by reconciliation rules.
 *
 * Importers must map every unrecognized provider status to [UNKNOWN]. Only [SUCCESS]
 * can pass validation; failed, reversed, and unknown statuses are never confirmable.
 */
enum class QrisProviderTransactionStatus {
    SUCCESS,
    FAILED,
    REVERSED,
    UNKNOWN
}

/** Merchant identifiers supplied by the provider and/or configured for the POS merchant. */
data class QrisMerchantInformation(
    val merchantId: String? = null,
    val merchantName: String? = null
)

/**
 * Provider statement facts required for offline QRIS reconciliation.
 *
 * [amountRupiah] is an integer Rupiah amount. [transactionAtEpochMillis] is optional because
 * some statement formats do not provide a usable transaction timestamp.
 */
data class QrisProviderTransaction(
    val providerTransactionReference: String?,
    val status: QrisProviderTransactionStatus,
    val amountRupiah: Long,
    val currency: String?,
    val transactionAtEpochMillis: Long? = null,
    val merchantInformation: QrisMerchantInformation? = null,
    /** Separate reversal indicator for providers that report reversal outside the status field. */
    val isReversed: Boolean = false
)

/** Stable, machine-readable reasons why a provider transaction cannot be reconciled. */
enum class QrisReconciliationViolation {
    MISSING_PROVIDER_TRANSACTION_REFERENCE,
    PROVIDER_TRANSACTION_NOT_SUCCESSFUL,
    PROVIDER_TRANSACTION_REVERSED,
    PROVIDER_AMOUNT_NOT_POSITIVE,
    PROVIDER_AMOUNT_DOES_NOT_MATCH_POS,
    UNSUPPORTED_CURRENCY,
    MERCHANT_INFORMATION_MISMATCH,
    PROVIDER_TRANSACTION_REFERENCE_ALREADY_USED,
    POS_TRANSACTION_NOT_QRIS_STATIC,
    POS_PAYMENT_NOT_PENDING_VERIFICATION
}

/** Non-blocking validation warnings that must be presented to the cashier. */
enum class QrisReconciliationWarning(val displayMessage: String) {
    MERCHANT_INFORMATION_NOT_COMPARABLE(
        "Identitas merchant belum dapat diverifikasi karena statement dan konfigurasi POS tidak menyediakan informasi yang sebanding. Periksa nama merchant atau MID pada statement asli secara manual sebelum konfirmasi."
    )
}

/** Result of validating one selected provider transaction against one POS transaction. */
data class QrisReconciliationValidationResult(
    val violations: List<QrisReconciliationViolation>,
    val warnings: List<QrisReconciliationWarning> = emptyList()
) {
    val isValid: Boolean
        get() = violations.isEmpty()

    /**
     * True when no blocking rule is violated. Callers must still present [warnings] and
     * require explicit cashier confirmation; this value is never a payment confirmation.
     */
    val canConfirmPayment: Boolean
        get() = isValid
}

/** How a POS transaction was identified as a possible reconciliation candidate. */
enum class QrisCandidateMatchType {
    NONE,
    EXACT_REFERENCE,
    AMOUNT_AND_TIME_SUGGESTION
}

/**
 * Candidate lookup result. An amount-and-time suggestion always requires cashier selection;
 * multiple candidates are ambiguous and also require manual selection.
 *
 * A unique exact-reference match identifies a candidate, but does not itself validate or
 * confirm payment. The selected pair must still pass [QrisReconciliationRules.validate].
 */
data class QrisCandidateMatchResult(
    val matchType: QrisCandidateMatchType,
    val candidates: List<SaleSummary>
) {
    val isAmbiguous: Boolean
        get() = candidates.size > 1

    val requiresManualSelection: Boolean
        get() = isAmbiguous ||
            matchType == QrisCandidateMatchType.AMOUNT_AND_TIME_SUGGESTION

    /**
     * Every candidate requires an explicit cashier confirmation before payment state changes,
     * including a unique exact-reference candidate.
     */
    val requiresExplicitConfirmation: Boolean
        get() = candidates.isNotEmpty()

    /** Non-null only for one exact-reference candidate; it never authorizes payment confirmation. */
    val uniquelyIdentifiedCandidate: SaleSummary?
        get() = if (
            matchType == QrisCandidateMatchType.EXACT_REFERENCE &&
            candidates.size == 1
        ) {
            candidates.single()
        } else {
            null
        }
}

/**
 * Pure Kotlin rules for matching and validating offline QRIS statement transactions.
 *
 * No persistence, Android, or UI APIs are used here. Callers supply the already-known
 * reference-use state and the candidate POS transactions.
 */
object QrisReconciliationRules {
    const val IDR_CURRENCY = "IDR"
    val supportedCurrencies: Set<String> = setOf(IDR_CURRENCY)

    /**
     * Validates the complete provider/POS pair before a reconciliation may be committed.
     *
     * For a pending POS sale, [SaleSummary.totalRupiah] is the expected payment amount.
     * Its [SaleSummary.paidRupiah] is intentionally zero until reconciliation succeeds.
     *
     * Merchant fields are compared only when the same field is available on both sides.
     * Missing optional merchant data does not fail validation.
     */
    fun validate(
        providerTransaction: QrisProviderTransaction,
        posTransaction: SaleSummary,
        expectedMerchantInformation: QrisMerchantInformation? = null,
        providerTransactionReferenceAlreadyUsed: Boolean = false
    ): QrisReconciliationValidationResult {
        val violations = mutableListOf<QrisReconciliationViolation>()
        val warnings = mutableListOf<QrisReconciliationWarning>()

        if (providerTransaction.providerTransactionReference.isNullOrBlank()) {
            violations += QrisReconciliationViolation.MISSING_PROVIDER_TRANSACTION_REFERENCE
        }

        val reversed = providerTransaction.isReversed ||
            providerTransaction.status == QrisProviderTransactionStatus.REVERSED

        if (providerTransaction.status != QrisProviderTransactionStatus.SUCCESS || reversed) {
            violations += QrisReconciliationViolation.PROVIDER_TRANSACTION_NOT_SUCCESSFUL
        }
        if (reversed) {
            violations += QrisReconciliationViolation.PROVIDER_TRANSACTION_REVERSED
        }

        if (providerTransaction.amountRupiah <= 0L) {
            violations += QrisReconciliationViolation.PROVIDER_AMOUNT_NOT_POSITIVE
        }
        if (providerTransaction.amountRupiah != posTransaction.totalRupiah) {
            violations += QrisReconciliationViolation.PROVIDER_AMOUNT_DOES_NOT_MATCH_POS
        }

        val normalizedCurrency = providerTransaction.currency
            ?.trim()
            ?.uppercase()
        if (normalizedCurrency == null || normalizedCurrency !in supportedCurrencies) {
            violations += QrisReconciliationViolation.UNSUPPORTED_CURRENCY
        }

        val merchantAssessment = assessMerchantInformation(
            provider = providerTransaction.merchantInformation,
            expected = expectedMerchantInformation
        )
        if (merchantAssessment.hasMismatch) {
            violations += QrisReconciliationViolation.MERCHANT_INFORMATION_MISMATCH
        }
        if (
            (merchantAssessment.providerHasInformation || merchantAssessment.expectedHasInformation) &&
            !merchantAssessment.hasComparableInformation
        ) {
            warnings += QrisReconciliationWarning.MERCHANT_INFORMATION_NOT_COMPARABLE
        }

        if (providerTransactionReferenceAlreadyUsed) {
            violations += QrisReconciliationViolation.PROVIDER_TRANSACTION_REFERENCE_ALREADY_USED
        }

        if (posTransaction.paymentMethod != PaymentMethod.QRIS_STATIC) {
            violations += QrisReconciliationViolation.POS_TRANSACTION_NOT_QRIS_STATIC
        }
        if (posTransaction.paymentStatus != PaymentStatus.PENDING_VERIFICATION) {
            violations += QrisReconciliationViolation.POS_PAYMENT_NOT_PENDING_VERIFICATION
        }

        return QrisReconciliationValidationResult(
            violations = violations,
            warnings = warnings
        )
    }

    /**
     * Finds pending QRIS POS candidates for a provider statement transaction.
     *
     * Matching precedence:
     * 1. An exact, non-blank provider reference matching POS [SaleSummary.paymentReference]
     *    identifies the candidate(s).
     * 2. If there is no exact-reference match, equal amount AND a timestamp within the
     *    caller-supplied [maxTimeDifferenceMillis] may produce suggestions. No provider-specific
     *    settlement tolerance is assumed.
     * 3. Amount alone, without a provider timestamp, never produces a candidate.
     *
     * Amount/time suggestions never identify a payment conclusively and always require
     * manual selection. Every returned candidate, including an exact-reference candidate,
     * still requires explicit cashier confirmation. This function never confirms payment.
     */
    fun findCandidates(
        providerTransaction: QrisProviderTransaction,
        posTransactions: List<SaleSummary>,
        maxTimeDifferenceMillis: Long
    ): QrisCandidateMatchResult {
        require(maxTimeDifferenceMillis >= 0L) {
            "Maximum time difference cannot be negative."
        }

        val pendingQrisTransactions = posTransactions
            .asSequence()
            .filter { transaction ->
                transaction.paymentMethod == PaymentMethod.QRIS_STATIC &&
                    transaction.paymentStatus == PaymentStatus.PENDING_VERIFICATION
            }
            .distinctBy(SaleSummary::id)
            .toList()

        val providerReference = providerTransaction.providerTransactionReference
            ?.trim()
            ?.takeIf(String::isNotEmpty)

        if (providerReference != null) {
            val exactReferenceMatches = pendingQrisTransactions.filter { transaction ->
                transaction.paymentReference
                    ?.trim()
                    ?.takeIf(String::isNotEmpty) == providerReference
            }
            if (exactReferenceMatches.isNotEmpty()) {
                return QrisCandidateMatchResult(
                    matchType = QrisCandidateMatchType.EXACT_REFERENCE,
                    candidates = exactReferenceMatches
                )
            }
        }

        val providerTimestamp = providerTransaction.transactionAtEpochMillis
        if (providerTransaction.amountRupiah <= 0L || providerTimestamp == null) {
            return QrisCandidateMatchResult(
                matchType = QrisCandidateMatchType.NONE,
                candidates = emptyList()
            )
        }

        val suggestedCandidates = pendingQrisTransactions.filter { transaction ->
            transaction.totalRupiah == providerTransaction.amountRupiah &&
                timestampsWithinTolerance(
                    firstEpochMillis = transaction.createdAtEpochMillis,
                    secondEpochMillis = providerTimestamp,
                    toleranceMillis = maxTimeDifferenceMillis
                )
        }

        return if (suggestedCandidates.isEmpty()) {
            QrisCandidateMatchResult(
                matchType = QrisCandidateMatchType.NONE,
                candidates = emptyList()
            )
        } else {
            QrisCandidateMatchResult(
                matchType = QrisCandidateMatchType.AMOUNT_AND_TIME_SUGGESTION,
                candidates = suggestedCandidates
            )
        }
    }

    private data class MerchantInformationAssessment(
        val providerHasInformation: Boolean,
        val expectedHasInformation: Boolean,
        val hasComparableInformation: Boolean,
        val hasMismatch: Boolean
    )

    private fun assessMerchantInformation(
        provider: QrisMerchantInformation?,
        expected: QrisMerchantInformation?
    ): MerchantInformationAssessment {
        val providerMerchantId = provider?.merchantId.normalizedOptional()
        val expectedMerchantId = expected?.merchantId.normalizedOptional()
        val providerMerchantName = provider?.merchantName.normalizedOptional()
        val expectedMerchantName = expected?.merchantName.normalizedOptional()

        val hasComparableMerchantId =
            providerMerchantId != null && expectedMerchantId != null
        val hasComparableMerchantName =
            providerMerchantName != null && expectedMerchantName != null

        val merchantIdMismatch = providerMerchantId != null &&
            expectedMerchantId != null &&
            !providerMerchantId.equals(expectedMerchantId, ignoreCase = true)
        val merchantNameMismatch = providerMerchantName != null &&
            expectedMerchantName != null &&
            !providerMerchantName.equals(expectedMerchantName, ignoreCase = true)

        return MerchantInformationAssessment(
            providerHasInformation = providerMerchantId != null || providerMerchantName != null,
            expectedHasInformation = expectedMerchantId != null || expectedMerchantName != null,
            hasComparableInformation = hasComparableMerchantId || hasComparableMerchantName,
            hasMismatch = merchantIdMismatch || merchantNameMismatch
        )
    }

    private fun String?.normalizedOptional(): String? =
        this?.trim()?.takeIf(String::isNotEmpty)

    /** Overflow-safe inclusive timestamp comparison. */
    private fun timestampsWithinTolerance(
        firstEpochMillis: Long,
        secondEpochMillis: Long,
        toleranceMillis: Long
    ): Boolean {
        val lowerBound = if (secondEpochMillis < Long.MIN_VALUE + toleranceMillis) {
            Long.MIN_VALUE
        } else {
            secondEpochMillis - toleranceMillis
        }
        val upperBound = if (secondEpochMillis > Long.MAX_VALUE - toleranceMillis) {
            Long.MAX_VALUE
        } else {
            secondEpochMillis + toleranceMillis
        }
        return firstEpochMillis in lowerBound..upperBound
    }
}
