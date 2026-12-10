package id.berkahtigaputeri.basicpos.data.local.entity

import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(
    tableName = "qris_statement_batches",
    indices = [
        Index(value = ["id", "provider"], unique = true),
        // A nullable hash lets MANUAL batches coexist while enforcing provider-scoped CSV deduplication.
        Index(value = ["provider", "contentHash"], unique = true),
        Index(value = ["importedAtEpochMillis"]),
        Index(value = ["provider", "importedAtEpochMillis"])
    ]
)
data class QrisStatementBatchEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    /** Provider identifier, stored as a stable string value. */
    val provider: String,
    /** Stable source identifier; the initial release supports CSV and MANUAL. */
    val sourceType: String,
    /** Null when the source did not originate from a file, such as a manual entry. */
    val fileName: String? = null,
    /** SHA-256 of the original CSV bytes; null for MANUAL batches. */
    val contentHash: String? = null,
    val importedAtEpochMillis: Long,
    /** Optional cashier-entered import attribution. */
    val importedByLabel: String? = null,
    val totalEntries: Int,
    val validEntries: Int,
    val invalidEntries: Int
) {
    init {
        if (sourceType == "CSV") {
            require(contentHash?.matches(SHA256_HEX_PATTERN) == true) {
                "CSV statement batches must store a 64-character SHA-256 content hash."
            }
        }
        if (sourceType == "MANUAL") {
            require(contentHash == null) {
                "Manual statement batches must not store a file content hash."
            }
        }
    }

    private companion object {
        val SHA256_HEX_PATTERN = Regex("[0-9a-fA-F]{64}")
    }
}

@Entity(
    tableName = "qris_statement_entries",
    foreignKeys = [
        ForeignKey(
            entity = QrisStatementBatchEntity::class,
            parentColumns = ["id", "provider"],
            childColumns = ["batchId", "provider"],
            onDelete = ForeignKey.RESTRICT
        )
    ],
    indices = [
        Index(value = ["batchId", "provider"]),
        Index(
            value = ["provider", "merchantScopeKey", "providerTransactionReference"],
            unique = true
        ),
        Index(value = ["rrn"]),
        Index(value = ["provider", "providerTransactionDateEpochMillis"]),
        Index(value = ["providerTransactionStatus"])
    ]
)
data class QrisStatementEntryEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val batchId: Long,
    /**
     * Copied from the parent batch so SQLite can enforce provider-scoped reference uniqueness.
     * Import code must persist the same provider value as the referenced batch.
     */
    val provider: String,
    val providerTransactionReference: String,
    val rrn: String? = null,
    val merchantId: String? = null,
    /**
     * Deterministic, non-null merchant scope used by the unique provider-reference index.
     * Trimming prevents whitespace variants from creating separate uniqueness scopes;
     * an absent merchant ID is represented by the empty string.
     */
    val merchantScopeKey: String = merchantId?.trim().orEmpty(),
    /** Integer Rupiah amount, consistent with the POS money-storage convention. */
    val amountRupiah: Long,
    val currencyCode: String?,
    val providerTransactionDateEpochMillis: Long,
    /**
     * Normalized provider status. Only SUCCESS, FAILED, REVERSED, and UNKNOWN are stored.
     * Unknown or unsupported source values must be mapped to UNKNOWN by the import adapter.
     */
    val providerTransactionStatus: String,
    /** Original provider status text, retained separately only for human review. */
    val originalProviderStatusText: String? = null
) {
    init {
        require(merchantScopeKey == merchantId?.trim().orEmpty()) {
            "merchantScopeKey must match the trimmed optional merchantId."
        }
        require(providerTransactionStatus in NORMALIZED_PROVIDER_STATUSES) {
            "Provider transaction status must be a normalized supported value."
        }
    }

    private companion object {
        val NORMALIZED_PROVIDER_STATUSES = setOf("SUCCESS", "FAILED", "REVERSED", "UNKNOWN")
    }
}

@Entity(
    tableName = "qris_reconciliations",
    foreignKeys = [
        ForeignKey(
            entity = SalesTransactionEntity::class,
            parentColumns = ["id"],
            childColumns = ["posTransactionId"],
            onDelete = ForeignKey.RESTRICT
        ),
        ForeignKey(
            entity = QrisStatementEntryEntity::class,
            parentColumns = ["id"],
            childColumns = ["statementEntryId"],
            onDelete = ForeignKey.RESTRICT
        )
    ],
    indices = [
        Index(value = ["posTransactionId"], unique = true),
        Index(value = ["statementEntryId"], unique = true),
        Index(value = ["reconciledAtEpochMillis"]),
        Index(value = ["verificationMethod"])
    ]
)
data class QrisReconciliationEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val posTransactionId: Long,
    val statementEntryId: Long,
    /** Verification method identifier, stored as a stable string value. */
    val verificationMethod: String,
    val reconciledAtEpochMillis: Long,
    /** Optional cashier-entered reconciliation attribution. */
    val reconciledByLabel: String? = null
)
