package id.berkahtigaputeri.basicpos.data.local.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import id.berkahtigaputeri.basicpos.data.local.entity.InventoryOutboxEntity

@Dao
interface InventoryOutboxDao {
    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun enqueue(message: InventoryOutboxEntity): Long

    @Query(
        """SELECT * FROM inventory_outbox
           WHERE targetDeviceId = :targetDeviceId
             AND status IN ('PENDING', 'RETRY', 'IN_FLIGHT')
             AND nextAttemptAtEpochMillis <= :nowEpochMillis
           ORDER BY createdAtEpochMillis ASC, outboxId ASC
           LIMIT :limit"""
    )
    suspend fun pendingForTarget(
        targetDeviceId: String,
        nowEpochMillis: Long,
        limit: Int = 25
    ): List<InventoryOutboxEntity>

    @Query("SELECT * FROM inventory_outbox WHERE outboxId = :outboxId LIMIT 1")
    suspend fun getById(outboxId: String): InventoryOutboxEntity?

    @Query(
        """UPDATE inventory_outbox
           SET status = 'IN_FLIGHT',
               attemptCount = attemptCount + 1,
               activeMessageId = :messageId,
               activeSequenceNumber = :sequenceNumber,
               activeNonce = :nonce,
               activeExpiresAtEpochSeconds = :expiresAtEpochSeconds,
               lastError = NULL,
               updatedAtEpochMillis = :updatedAtEpochMillis
           WHERE outboxId = :outboxId
             AND status IN ('PENDING', 'RETRY', 'IN_FLIGHT')"""
    )
    suspend fun beginAttempt(
        outboxId: String,
        messageId: String,
        sequenceNumber: Long,
        nonce: String,
        expiresAtEpochSeconds: Long,
        updatedAtEpochMillis: Long
    ): Int

    @Query(
        """UPDATE inventory_outbox
           SET status = 'ACKNOWLEDGED',
               lastResultCode = :resultCode,
               lastResultPayload = :resultPayload,
               lastError = NULL,
               updatedAtEpochMillis = :updatedAtEpochMillis
           WHERE outboxId = :outboxId"""
    )
    suspend fun markAcknowledged(
        outboxId: String,
        resultCode: String,
        resultPayload: String,
        updatedAtEpochMillis: Long
    ): Int

    @Query(
        """UPDATE inventory_outbox
           SET status = 'CONFLICT',
               lastResultCode = :resultCode,
               lastResultPayload = :resultPayload,
               lastError = :reason,
               updatedAtEpochMillis = :updatedAtEpochMillis
           WHERE outboxId = :outboxId"""
    )
    suspend fun markConflict(
        outboxId: String,
        resultCode: String,
        resultPayload: String,
        reason: String,
        updatedAtEpochMillis: Long
    ): Int

    @Query(
        """UPDATE inventory_outbox
           SET status = 'RETRY',
               nextAttemptAtEpochMillis = :nextAttemptAtEpochMillis,
               lastError = :reason,
               updatedAtEpochMillis = :updatedAtEpochMillis
           WHERE outboxId = :outboxId
             AND status != 'ACKNOWLEDGED'
             AND status != 'CONFLICT'"""
    )
    suspend fun scheduleRetry(
        outboxId: String,
        nextAttemptAtEpochMillis: Long,
        reason: String,
        updatedAtEpochMillis: Long
    ): Int

    @Query("SELECT COUNT(*) FROM inventory_outbox WHERE status IN ('PENDING', 'RETRY', 'IN_FLIGHT')")
    suspend fun countPending(): Long

    @Query("SELECT COUNT(*) FROM inventory_outbox WHERE status = 'CONFLICT'")
    suspend fun countConflicts(): Long
}
