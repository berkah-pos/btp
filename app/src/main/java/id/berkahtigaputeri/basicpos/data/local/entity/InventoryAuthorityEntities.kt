package id.berkahtigaputeri.basicpos.data.local.entity

import androidx.room.Entity
import androidx.room.Index

/** Durable authority sequence checkpoint; a new epoch gets a distinct row and never reuses an old sequence. */
@Entity(
    tableName = "inventory_authority_sequences",
    primaryKeys = ["merchantId", "storeId", "authorityDeviceId", "authorityEpoch"]
)
data class InventoryAuthoritySequenceEntity(
    val merchantId: String,
    val storeId: String,
    val authorityDeviceId: String,
    val authorityEpoch: Long,
    val lastSequence: Long,
    val updatedAtEpochMillis: Long
)

/** Canonical authority events retained by replicas for ordered catch-up and later stock projection. */
@Entity(
    tableName = "inventory_authority_events",
    indices = [
        Index(
            value = ["merchantId", "storeId", "authorityDeviceId", "authorityEpoch", "authoritySequence"],
            unique = true
        ),
        Index(
            value = ["merchantId", "storeId", "originatingDeviceId", "idempotencyKey"],
            unique = true
        ),
        Index(value = ["productSyncId", "authorityEpoch", "authoritySequence"])
    ]
)
data class InventoryAuthorityEventEntity(
    @androidx.room.PrimaryKey val eventId: String,
    val merchantId: String,
    val storeId: String,
    val productSyncId: String,
    val productNameSnapshot: String,
    val skuSnapshot: String?,
    val movementType: String,
    val quantityDelta: Long,
    val resultingStockQuantity: Long,
    val originatingDeviceId: String,
    val authorityDeviceId: String,
    val authorityEpoch: Long,
    val authoritySequence: Long,
    val idempotencyKey: String,
    val occurredAtEpochMillis: Long,
    val recordedAtEpochMillis: Long,
    val requestSha256: String,
    val resultCode: String,
    val resultPayload: String
)

/** Replica catch-up cursor is scoped to one explicit authority epoch; epoch changes create a new cursor. */
@Entity(
    tableName = "inventory_replica_sync_states",
    primaryKeys = ["merchantId", "storeId", "authorityDeviceId", "authorityEpoch"]
)
data class InventoryReplicaSyncStateEntity(
    val merchantId: String,
    val storeId: String,
    val authorityDeviceId: String,
    val authorityEpoch: Long,
    val lastAppliedAuthoritySequence: Long,
    val lastSnapshotSha256: String,
    val updatedAtEpochMillis: Long
)
