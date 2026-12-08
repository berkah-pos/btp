package id.berkahtigaputeri.basicpos.data.local.entity

import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index

/**
 * Short-lived authority-side reservation. Tokens are scoped to one approved replica,
 * store and authority epoch; records are retained after completion for deterministic replay.
 */
@Entity(
    tableName = "stock_reservations",
    indices = [
        Index(
            value = ["merchantId", "storeId", "senderDeviceId", "idempotencyKey"],
            unique = true
        ),
        Index(value = ["merchantId", "storeId", "authorityEpoch", "state", "expiresAtEpochSeconds"])
    ]
)
data class StockReservationEntity(
    @androidx.room.PrimaryKey val reservationId: String,
    val merchantId: String,
    val storeId: String,
    val authorityDeviceId: String,
    val authorityEpoch: Long,
    val senderDeviceId: String,
    val senderInstallationId: String,
    val idempotencyKey: String,
    val cartFingerprint: String,
    /** Opaque short-lived bearer token; protected by the app-private Room database. */
    val reservationToken: String,
    val reservationTokenSha256: String,
    val state: String,
    val expiresAtEpochSeconds: Long,
    val createdAtEpochMillis: Long,
    val updatedAtEpochMillis: Long
)

@Entity(
    tableName = "stock_reservation_items",
    primaryKeys = ["reservationId", "productSyncId"],
    foreignKeys = [
        ForeignKey(
            entity = StockReservationEntity::class,
            parentColumns = ["reservationId"],
            childColumns = ["reservationId"],
            onDelete = ForeignKey.CASCADE
        )
    ],
    indices = [
        Index(value = ["reservationId"]),
        Index(value = ["productSyncId", "reservationId"])
    ]
)
data class StockReservationItemEntity(
    val reservationId: String,
    val productSyncId: String,
    val quantity: Long
)

/**
 * Replica-side durable COMMIT/CANCEL queue. The reservation token is a short-lived LAN
 * credential and is never placed in website/control-plane data or an exported POS backup.
 */
@Entity(
    tableName = "stock_reservation_commands",
    indices = [
        Index(value = ["state", "nextAttemptAtEpochMillis"]),
        Index(value = ["merchantId", "storeId", "authorityDeviceId", "authorityEpoch"])
    ]
)
data class StockReservationCommandEntity(
    @androidx.room.PrimaryKey val reservationId: String,
    val merchantId: String,
    val storeId: String,
    val authorityDeviceId: String,
    val authorityEpoch: Long,
    val senderDeviceId: String,
    val senderInstallationId: String,
    val cartFingerprint: String,
    val reservationToken: String,
    val expiresAtEpochSeconds: Long,
    val state: String,
    val attemptCount: Int,
    val nextAttemptAtEpochMillis: Long,
    val lastFailureCode: String?,
    val createdAtEpochMillis: Long
)
