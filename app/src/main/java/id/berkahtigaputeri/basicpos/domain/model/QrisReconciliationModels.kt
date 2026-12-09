package id.berkahtigaputeri.basicpos.domain.model

enum class StatementSourceType {
    CSV,
    MANUAL
}

enum class QrisStatementBatchValidationStatus {
    PENDING,
    VALID,
    PARTIALLY_VALID,
    INVALID
}

enum class QrisStatementImportStatus {
    PENDING,
    IMPORTED
}

enum class QrisStatementEntryValidationStatus {
    VALID,
    INVALID
}

enum class ProviderTransactionStatus {
    SUCCESS,
    FAILED,
    PENDING,
    REVERSED,
    UNKNOWN
}

enum class ReconciliationStatus {
    UNMATCHED,
    MATCHED
}

enum class VerificationMethod {
    STATEMENT_IMPORT,
    MANUAL_STATEMENT_ENTRY
}

data class QrisStatementBatch(
    val id: Long,
    val provider: String,
    val sourceType: StatementSourceType,
    val fileName: String? = null,
    val contentHash: String? = null,
    val importedAtEpochMillis: Long,
    val importedByLabel: String? = null,
    val totalEntries: Int,
    val validEntries: Int,
    val invalidEntries: Int,
    val statementStartAtEpochMillis: Long? = null,
    val statementEndAtEpochMillis: Long? = null,
    val validationStatus: QrisStatementBatchValidationStatus =
        QrisStatementBatchValidationStatus.PENDING,
    val importStatus: QrisStatementImportStatus = QrisStatementImportStatus.PENDING
)

data class QrisStatementEntry(
    val id: Long,
    val batchId: Long,
    val providerTransactionId: String,
    val retrievalReferenceNumber: String? = null,
    val merchantId: String? = null,
    val amountRupiah: Long,
    val transactionAtEpochMillis: Long,
    val providerStatus: ProviderTransactionStatus,
    val matchingStatus: ReconciliationStatus,
    /** Required provider identifier for imported and manually entered statement rows. */
    val provider: String? = null,
    /** BERKAH POS stores QRIS amounts as whole Rupiah; other currencies fail validation. */
    val currencyCode: String = "IDR",
    val validationStatus: QrisStatementEntryValidationStatus =
        QrisStatementEntryValidationStatus.VALID,
    val validationMessage: String? = null,
    /** Original provider text is retained only when useful for human review. */
    val originalProviderStatusText: String? = null
) {
    // Canonical domain terminology aliases; existing repository callers remain source-compatible.
    val providerTransactionReference: String
        get() = providerTransactionId
    val rrn: String?
        get() = retrievalReferenceNumber
    val currency: String
        get() = currencyCode
    val providerTransactionDateTimeEpochMillis: Long
        get() = transactionAtEpochMillis
    val normalizedProviderStatus: ProviderTransactionStatus
        get() = providerStatus
    val reconciliationState: ReconciliationStatus
        get() = matchingStatus
}

data class QrisReconciliation(
    val id: Long,
    val saleId: Long,
    val statementEntryId: Long,
    val verificationMethod: VerificationMethod,
    val reconciledAtEpochMillis: Long,
    val cashierLabel: String? = null
) {
    val posTransactionId: Long
        get() = saleId
    val reconciledByLabel: String?
        get() = cashierLabel
}

data class QrisReconciliationCandidate(
    val saleId: Long,
    val transactionNumber: String,
    val saleAmountRupiah: Long,
    /** Display-ready sale date, formatted by the caller. */
    val saleDate: String,
    val matchWarnings: List<String> = emptyList(),
    val saleAtEpochMillis: Long? = null,
    /** Uses the existing pure-domain match type declared in QrisReconciliationRules.kt. */
    val matchType: QrisCandidateMatchType = QrisCandidateMatchType.AMOUNT_AND_TIME_SUGGESTION,
    val matchSuggestionWarning: String =
        "Kandidat ini hanya saran pencocokan, bukan konfirmasi pembayaran."
) {
    val posTransactionId: Long
        get() = saleId
    val saleTotalRupiah: Long
        get() = saleAmountRupiah

    /** Explicitly communicates that this candidate is not a payment confirmation. */
    val isPaymentConfirmed: Boolean
        get() = false
}

/** A statement row that could not be accepted during import. */
data class QrisStatementInvalidEntry(
    val rowNumber: Int? = null,
    val reason: String
)

/** A duplicate statement row and the reason it was excluded from persistence. */
data class QrisStatementDuplicateEntry(
    val entry: QrisStatementEntry,
    val reason: String
)

data class QrisStatementImportResult(
    val validEntries: List<QrisStatementEntry> = emptyList(),
    val invalidEntries: List<QrisStatementInvalidEntry> = emptyList(),
    val duplicateEntries: List<QrisStatementEntry> = emptyList(),
    val warnings: List<String> = emptyList(),
    val batch: QrisStatementBatch? = null,
    val duplicateReasons: List<String> = emptyList()
)

data class QrisReconciliationResult(
    val success: Boolean,
    val error: String? = null,
    val reconciledTransaction: SaleSummary? = null,
    val verificationMetadata: QrisReconciliation? = null,
    val reconciliationId: Long? = verificationMetadata?.id,
    val validationViolations: List<String> = emptyList(),
    val explanatoryMessage: String? = error
)
