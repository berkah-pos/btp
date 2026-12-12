package id.berkahtigaputeri.basicpos.domain.model

/**
 * Origin of a locally stored QRIS statement batch.
 *
 * CSV is retained only to read existing database and backup records from earlier versions.
 * New batches are created manually. [storageValue] remains stable for persistence.
 */
enum class QrisStatementSourceType(val storageValue: String) {
    CSV("CSV"), // Legacy persisted source type; no active file importer.
    MANUAL("MANUAL")
}

/** Whether a statement entry has already been consumed by a reconciliation. */
enum class QrisStatementReconciliationState(val storageValue: String) {
    UNMATCHED("UNMATCHED"),
    RECONCILED("RECONCILED")
}

/** Domain representation of one manually recorded or legacy imported statement batch. */
data class QrisStatementBatch(
    val id: Long = 0L,
    val provider: String,
    val sourceType: QrisStatementSourceType,
    val fileName: String? = null,
    val contentHash: String? = null,
    val importedAtEpochMillis: Long,
    val importedByLabel: String? = null,
    val totalEntries: Int,
    val validEntries: Int,
    val invalidEntries: Int
)

/** Normalized statement transaction, without any Room or Android types. */
data class QrisStatementEntry(
    val id: Long = 0L,
    val batchId: Long,
    val provider: String,
    val providerTransactionReference: String,
    val rrn: String? = null,
    val merchantId: String? = null,
    val amountRupiah: Long,
    val currency: String?,
    val providerTransactionDateEpochMillis: Long,
    val providerTransactionStatus: QrisProviderTransactionStatus,
    val originalProviderStatusText: String? = null,
    val reconciliationState: QrisStatementReconciliationState =
        QrisStatementReconciliationState.UNMATCHED
)

/** Reconciliation audit information exposed to the domain and presentation layers. */
data class QrisReconciliation(
    val id: Long = 0L,
    val posTransactionId: Long,
    val statementEntryId: Long,
    /** Stable verification-method identifier; mapped to persistence at the repository boundary. */
    val verificationMethod: String,
    val reconciledAtEpochMillis: Long,
    val reconciledByLabel: String? = null
)

/** Explicitly attested manual statement entry; it is not a bank API verification. */
data class QrisManualStatementEntryRequest(
    val provider: String,
    val transaction: QrisProviderTransaction,
    val rrn: String? = null,
    val attestedAgainstActualStatement: Boolean,
    val enteredAtEpochMillis: Long,
    val enteredByLabel: String? = null
)

/** Stable verification method stored for an audit record created from a manual statement. */
object QrisVerificationMethods {
    const val MANUAL_STATEMENT_ENTRY = "MANUAL_STATEMENT_ENTRY"
}

/** Result of attempting to reconcile a selected POS sale and statement entry. */
data class QrisReconciliationResult(
    val success: Boolean,
    val reconciliationId: Long? = null,
    val violations: List<QrisReconciliationViolation> = emptyList(),
    val warnings: List<QrisReconciliationWarning> = emptyList(),
    val message: String
)
