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
    val fileName: String,
    val contentHash: String,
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
    /** Required provider identifier for both imported and manually entered statement rows. */
    val provider: String? = null,
    /** BERKAH POS stores QRIS amounts as whole Rupiah; other currencies fail validation. */
    val currencyCode: String = "IDR",
    val validationStatus: QrisStatementEntryValidationStatus =
        QrisStatementEntryValidationStatus.VALID,
    val validationMessage: String? = null
)

data class QrisReconciliation(
    val id: Long,
    val saleId: Long,
    val statementEntryId: Long,
    val verificationMethod: VerificationMethod,
    val reconciledAtEpochMillis: Long,
    val cashierLabel: String? = null
)

data class QrisReconciliationCandidate(
    val saleId: Long,
    val transactionNumber: String,
    val saleAmountRupiah: Long,
    /** Display-ready sale date, formatted by the caller. */
    val saleDate: String,
    val matchWarnings: List<String> = emptyList()
)

/** A statement row that could not be accepted during import. */
data class QrisStatementInvalidEntry(
    val rowNumber: Int? = null,
    val reason: String
)

data class QrisStatementImportResult(
    val validEntries: List<QrisStatementEntry> = emptyList(),
    val invalidEntries: List<QrisStatementInvalidEntry> = emptyList(),
    val duplicateEntries: List<QrisStatementEntry> = emptyList(),
    val warnings: List<String> = emptyList()
)

data class QrisReconciliationResult(
    val success: Boolean,
    val error: String? = null,
    val reconciledTransaction: SaleSummary? = null,
    val verificationMetadata: QrisReconciliation? = null
)
