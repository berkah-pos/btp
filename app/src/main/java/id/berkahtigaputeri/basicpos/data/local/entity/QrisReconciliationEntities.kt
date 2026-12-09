package id.berkahtigaputeri.basicpos.data.local.entity

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(
    tableName = "qris_statement_batches",
    indices = [
        Index(value = ["id", "provider"], unique = true),
        Index(value = ["contentHash"]),
        Index(value = ["importedAtEpochMillis"]),
        Index(value = ["provider", "importedAtEpochMillis"])
    ]
)
data class QrisStatementBatchEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    /** Provider identifier, stored as a stable string value. */
    val provider: String,
    /** Import source identifier, for example CSV or another supported statement format. */
    val sourceType: String,
    val fileName: String,
    val contentHash: String,
    val importedAtEpochMillis: Long,
    /** Optional cashier-entered import attribution. */
    val importedByLabel: String? = null,
    val totalEntries: Int,
    val validEntries: Int,
    val invalidEntries: Int,
    val statementStartAtEpochMillis: Long? = null,
    val statementEndAtEpochMillis: Long? = null,
    @ColumnInfo(defaultValue = "'VALID'")
    val validationStatus: String = "VALID",
    @ColumnInfo(defaultValue = "'IMPORTED'")
    val importStatus: String = "IMPORTED"
)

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
     * Non-null normalized merchant scope for the unique index.
     * Empty string represents a statement entry without a merchant ID.
     */
    val merchantScopeKey: String = merchantId.orEmpty(),
    /** Integer Rupiah amount, consistent with the POS money-storage convention. */
    val amountRupiah: Long,
    val providerTransactionDateEpochMillis: Long,
    /** Provider status as reported by the statement, stored without lossy enum coercion. */
    val providerTransactionStatus: String,
    @ColumnInfo(defaultValue = "'IDR'")
    val currencyCode: String = "IDR",
    @ColumnInfo(defaultValue = "'VALID'")
    val validationStatus: String = "VALID",
    val validationMessage: String? = null
) {
    init {
        require(merchantScopeKey == merchantId.orEmpty()) {
            "merchantScopeKey must match the optional merchantId."
        }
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
