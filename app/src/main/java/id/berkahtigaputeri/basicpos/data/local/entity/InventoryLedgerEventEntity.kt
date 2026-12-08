package id.berkahtigaputeri.basicpos.data.local.entity

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

/**
 * Append-only inventory event. It carries stock facts only; sale headers, payments,
 * customers, receipt contents and financial data remain in the source terminal database.
 *
 * A local-only event has no merchant/device/authority metadata. Enrollment establishes
 * a new opening snapshot rather than retroactively inventing authority history.
 */
@Entity(
    tableName = "inventory_ledger_events",
    indices = [
        Index(value = ["productSyncId", "recordedAtEpochMillis"]),
        Index(value = ["idempotencyKey"], unique = true),
        Index(
            value = ["merchantId", "storeId", "authorityDeviceId", "authorityEpoch", "authoritySequence"],
            unique = true
        ),
        Index(
            value = ["merchantId", "storeId", "authorityEpoch", "authoritySequence"],
            unique = true
        )
    ]
)
data class InventoryLedgerEventEntity(
    @PrimaryKey val eventId: String,
    val merchantId: String?,
    val storeId: String?,
    val productSyncId: String,
    val productNameSnapshot: String,
    val skuSnapshot: String?,
    val movementType: String,
    val quantityDelta: Long,
    val resultingStockQuantity: Long,
    val originatingDeviceId: String?,
    val authorityDeviceId: String?,
    val authorityEpoch: Long?,
    val authoritySequence: Long?,
    val idempotencyKey: String,
    val occurredAtEpochMillis: Long,
    val recordedAtEpochMillis: Long,
    @ColumnInfo(defaultValue = "''") val requestSha256: String = "",
    @ColumnInfo(defaultValue = "'LEGACY_EVENT_COMMITTED'") val resultCode: String = "LEGACY_EVENT_COMMITTED",
    @ColumnInfo(defaultValue = "''") val resultPayload: String = ""
)
