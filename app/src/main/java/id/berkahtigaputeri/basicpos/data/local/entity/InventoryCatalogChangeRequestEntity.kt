package id.berkahtigaputeri.basicpos.data.local.entity

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

/** Durable, scoped replica-to-authority product catalog approval request. */
@Entity(
    tableName = "inventory_catalog_change_requests",
    indices = [
        Index(
            value = ["merchantId", "storeId", "requestingDeviceId", "idempotencyKey"],
            unique = true
        ),
        Index(
            value = ["merchantId", "storeId", "authorityDeviceId", "authorityEpoch", "state", "createdAtEpochMillis"]
        )
    ]
)
data class InventoryCatalogChangeRequestEntity(
    @PrimaryKey val requestId: String,
    val merchantId: String,
    val storeId: String,
    val authorityDeviceId: String,
    val authorityEpoch: Long,
    val requestingDeviceId: String,
    val requestingInstallationId: String,
    val productSyncId: String,
    val operation: String,
    val productName: String,
    val sku: String?,
    val barcode: String?,
    val idempotencyKey: String,
    val requestSha256: String,
    val state: String,
    val lastFailureCode: String?,
    val createdAtEpochMillis: Long,
    val reviewedAtEpochMillis: Long?
)
