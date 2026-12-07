package id.berkahtigaputeri.basicpos.data.local.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import id.berkahtigaputeri.basicpos.data.local.entity.DeviceCommandInboxEntity
import id.berkahtigaputeri.basicpos.data.local.entity.DeviceCommandSequenceEntity
import id.berkahtigaputeri.basicpos.data.local.entity.DeviceTrustSnapshotEntity

@Dao
interface DeviceCommandDao {
    @Query("SELECT * FROM device_command_inbox WHERE messageId = :messageId LIMIT 1")
    suspend fun findByMessageId(messageId: String): DeviceCommandInboxEntity?

    @Query(
        "SELECT * FROM device_trust_snapshots WHERE merchantId = :merchantId AND storeId = :storeId LIMIT 1"
    )
    suspend fun getTrustSnapshot(
        merchantId: String,
        storeId: String
    ): DeviceTrustSnapshotEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun putTrustSnapshot(snapshot: DeviceTrustSnapshotEntity)

    @Query(
        """SELECT * FROM device_command_sequences
           WHERE merchantId = :merchantId AND storeId = :storeId
             AND localDeviceId = :localDeviceId AND peerDeviceId = :peerDeviceId
             AND authorityEpoch = :authorityEpoch LIMIT 1"""
    )
    suspend fun getSequence(
        merchantId: String,
        storeId: String,
        localDeviceId: String,
        peerDeviceId: String,
        authorityEpoch: Long
    ): DeviceCommandSequenceEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun putSequence(sequence: DeviceCommandSequenceEntity)

    @Query(
        """SELECT * FROM device_command_inbox
           WHERE merchantId = :merchantId AND storeId = :storeId
             AND senderDeviceId = :senderDeviceId AND idempotencyKey = :idempotencyKey
           LIMIT 1"""
    )
    suspend fun findByIdempotencyKey(
        merchantId: String,
        storeId: String,
        senderDeviceId: String,
        idempotencyKey: String
    ): DeviceCommandInboxEntity?

    @Query(
        """SELECT * FROM device_command_inbox
           WHERE merchantId = :merchantId AND storeId = :storeId
             AND senderDeviceId = :senderDeviceId AND nonce = :nonce
           LIMIT 1"""
    )
    suspend fun findByNonce(
        merchantId: String,
        storeId: String,
        senderDeviceId: String,
        nonce: String
    ): DeviceCommandInboxEntity?

    @Query(
        """SELECT * FROM device_command_inbox
           WHERE merchantId = :merchantId AND storeId = :storeId
             AND senderDeviceId = :senderDeviceId AND recipientDeviceId = :recipientDeviceId
             AND authorityEpoch = :authorityEpoch AND sequenceNumber = :sequenceNumber
           LIMIT 1"""
    )
    suspend fun findBySequence(
        merchantId: String,
        storeId: String,
        senderDeviceId: String,
        recipientDeviceId: String,
        authorityEpoch: Long,
        sequenceNumber: Long
    ): DeviceCommandInboxEntity?

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertInbox(message: DeviceCommandInboxEntity): Long

    @Query(
        """DELETE FROM device_command_inbox
           WHERE expiresAtEpochSeconds < :cutoffEpochSeconds"""
    )
    suspend fun deleteRetainedInboxBefore(cutoffEpochSeconds: Long): Int

    @Query("SELECT COUNT(*) FROM device_command_inbox")
    suspend fun countInboxRows(): Long
}
