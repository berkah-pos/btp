package id.berkahtigaputeri.basicpos.data.local.entity

import androidx.room.Entity
import androidx.room.Index

/**
 * Read-only authority stock projection for one enrolled replica scope.
 * It intentionally does not replace local product stock/cost fields.
 */
@Entity(
    tableName = "inventory_replica_stock_projections",
    primaryKeys = ["merchantId", "storeId", "authorityDeviceId", "authorityEpoch", "productSyncId"],
    indices = [
        Index(value = ["productSyncId"]),
        Index(value = ["merchantId", "storeId", "authorityDeviceId", "authorityEpoch", "lastAuthoritySequence"])
    ]
)
data class InventoryReplicaStockProjectionEntity(
    val merchantId: String,
    val storeId: String,
    val authorityDeviceId: String,
    val authorityEpoch: Long,
    val productSyncId: String,
    val productNameSnapshot: String,
    val skuSnapshot: String?,
    val barcodeSnapshot: String?,
    val stockQuantity: Long,
    val isTombstoned: Boolean = false,
    val lastAuthoritySequence: Long,
    val authorityRecordedAtEpochMillis: Long,
    val appliedAtEpochMillis: Long
)
