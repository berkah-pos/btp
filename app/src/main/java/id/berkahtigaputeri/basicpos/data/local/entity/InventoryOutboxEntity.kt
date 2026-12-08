package id.berkahtigaputeri.basicpos.data.local.entity

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

/**
 * Durable same-store LAN delivery queue. Payloads contain inventory protocol fields only;
 * receipt, payment, customer and financial transaction details are never serialized here.
 */
@Entity(
    tableName = "inventory_outbox",
    indices = [
        Index(value = ["targetDeviceId", "status", "nextAttemptAtEpochMillis"]),
        Index(value = ["status", "nextAttemptAtEpochMillis"]),
        Index(value = ["eventId", "targetDeviceId"], unique = true)
    ]
)
data class InventoryOutboxEntity(
    @PrimaryKey val outboxId: String,
    val eventId: String,
    val merchantId: String,
    val storeId: String,
    val sourceDeviceId: String,
    val targetDeviceId: String,
    val authorityDeviceId: String,
    val authorityEpoch: Long,
    val messageType: String,
    val payloadJson: String,
    val requestSha256: String,
    val idempotencyKey: String,
    val status: String,
    val attemptCount: Int,
    val nextAttemptAtEpochMillis: Long,
    val activeMessageId: String?,
    val activeSequenceNumber: Long?,
    val activeNonce: String?,
    val activeExpiresAtEpochSeconds: Long?,
    val lastError: String?,
    val lastResultCode: String?,
    val lastResultPayload: String?,
    val createdAtEpochMillis: Long,
    val updatedAtEpochMillis: Long
)
