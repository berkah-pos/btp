package id.berkahtigaputeri.basicpos.data.local.entity

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

/**
 * Durable per-recipient delivery state for an inventory-only stock movement.
 * Message identity stays stable across retries so ACK-loss retransmission is idempotent.
 */
@Entity(
    tableName = "inventory_event_outbox",
    indices = [
        Index(value = ["eventId", "recipientDeviceId"], unique = true),
        Index(value = ["state", "nextAttemptAtEpochMillis", "leaseExpiresAtEpochMillis"]),
        Index(value = ["merchantId", "storeId", "recipientDeviceId", "authorityEpoch"])
    ]
)
data class InventoryEventOutboxEntity(
    @PrimaryKey val outboxId: String,
    val eventId: String,
    val merchantId: String,
    val storeId: String,
    val senderDeviceId: String,
    val senderInstallationId: String,
    val senderKeyFingerprint: String,
    val senderCredentialSerial: String,
    val recipientDeviceId: String,
    val authorityEpoch: Long,
    val idempotencyKey: String,
    val messageId: String,
    val sequenceNumber: Long,
    val nonce: String,
    val expiresAtEpochSeconds: Long,
    val payloadVersion: Int,
    val payloadJson: String,
    val state: String,
    val attemptCount: Int,
    val nextAttemptAtEpochMillis: Long,
    val lastAttemptAtEpochMillis: Long?,
    val leaseExpiresAtEpochMillis: Long?,
    val acknowledgedAtEpochMillis: Long?,
    val resultCode: String?,
    val resultPayload: String?,
    val lastFailureCode: String?,
    val createdAtEpochMillis: Long
) {
    init {
        require(outboxId.isNotBlank() && eventId.isNotBlank())
        require(merchantId.isNotBlank() && storeId.isNotBlank())
        require(senderDeviceId.isNotBlank() && recipientDeviceId.isNotBlank())
        require(senderDeviceId != recipientDeviceId)
        require(authorityEpoch >= 1L && sequenceNumber >= 1L)
        require(idempotencyKey.length in 8..128 && messageId.length in 8..128)
        require(nonce.matches(Regex("[A-Za-z0-9_-]{22,64}")))
        require(expiresAtEpochSeconds > 0L && payloadVersion == 1)
        require(payloadJson.toByteArray(Charsets.UTF_8).size in 1..MAX_PAYLOAD_BYTES)
        require(state in setOf(STATE_PENDING, STATE_IN_FLIGHT, STATE_ACKNOWLEDGED))
        require(attemptCount >= 0)
        require(nextAttemptAtEpochMillis >= 0L && createdAtEpochMillis >= 0L)
        require((state == STATE_ACKNOWLEDGED) == (acknowledgedAtEpochMillis != null))
    }

    companion object {
        const val MAX_PAYLOAD_BYTES = 8 * 1024
        const val STATE_PENDING = "PENDING"
        const val STATE_IN_FLIGHT = "IN_FLIGHT"
        const val STATE_ACKNOWLEDGED = "ACKNOWLEDGED"
        const val MESSAGE_TYPE = "APPLY_STOCK_MOVEMENT"
        const val BASE_BACKOFF_MILLIS = 5_000L
        const val MAX_BACKOFF_MILLIS = 15L * 60L * 1000L
        const val DELIVERY_LEASE_MILLIS = 30_000L
    }
}
