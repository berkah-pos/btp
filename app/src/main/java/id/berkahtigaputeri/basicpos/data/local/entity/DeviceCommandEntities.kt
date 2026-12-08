package id.berkahtigaputeri.basicpos.data.local.entity

import androidx.room.Entity
import androidx.room.Index

/**
 * Last-known issuer-signed authorization snapshot for one local merchant/store.
 * The JWS is public authorization metadata; no operational inventory data is stored here.
 */
@Entity(
    tableName = "device_trust_snapshots",
    primaryKeys = ["merchantId", "storeId"]
)
data class DeviceTrustSnapshotEntity(
    val merchantId: String,
    val storeId: String,
    val snapshotId: String,
    val signedJws: String,
    val trustVersion: Long,
    val authorityEpoch: Long,
    val issuedAtEpochSeconds: Long,
    val notBeforeEpochSeconds: Long,
    val expiresAtEpochSeconds: Long,
    val receivedElapsedRealtimeMillis: Long,
    val relaySenderDeviceId: String?
)

/**
 * Monotonic sequence cursor for one local-device/peer pair and authority epoch.
 * Reversing localDeviceId/peerDeviceId represents the opposite traffic direction.
 */
@Entity(
    tableName = "device_command_sequences",
    primaryKeys = ["merchantId", "storeId", "localDeviceId", "peerDeviceId", "authorityEpoch"],
    indices = [Index(value = ["merchantId", "storeId", "peerDeviceId"])]
)
data class DeviceCommandSequenceEntity(
    val merchantId: String,
    val storeId: String,
    val localDeviceId: String,
    val peerDeviceId: String,
    val authorityEpoch: Long,
    val lastSequence: Long,
    val updatedAtEpochMillis: Long
)

/**
 * Durable inbox/deduplication receipt. Result is saved before network ACK.
 * Retained result payloads are small protocol outcomes, never POS receipts or transactions.
 */
@Entity(
    tableName = "device_command_inbox",
    indices = [
        Index(
            value = [
                "merchantId", "storeId", "senderDeviceId", "recipientDeviceId",
                "authorityEpoch", "sequenceNumber"
            ],
            unique = true
        ),
        Index(
            value = ["merchantId", "storeId", "senderDeviceId", "idempotencyKey"],
            unique = true
        ),
        Index(
            value = ["merchantId", "storeId", "senderDeviceId", "nonce"],
            unique = true
        ),
        Index(value = ["expiresAtEpochSeconds"])
    ]
)
data class DeviceCommandInboxEntity(
    @androidx.room.PrimaryKey val messageId: String,
    val merchantId: String,
    val storeId: String,
    val senderDeviceId: String,
    val senderInstallationId: String,
    val senderKeyFingerprint: String,
    val senderCredentialSerial: String,
    val recipientDeviceId: String,
    val authorityEpoch: Long,
    val sequenceNumber: Long,
    val nonce: String,
    val idempotencyKey: String,
    val requestSha256: String,
    val messageType: String,
    val resultCode: String,
    val resultPayload: String,
    val receivedAtEpochMillis: Long,
    val expiresAtEpochSeconds: Long,
    /** Exact, bounded inventory-only request bytes retained for durable processing. */
    val requestPayload: String = ""
)
