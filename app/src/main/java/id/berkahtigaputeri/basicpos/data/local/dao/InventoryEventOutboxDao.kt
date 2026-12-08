package id.berkahtigaputeri.basicpos.data.local.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import id.berkahtigaputeri.basicpos.data.local.entity.InventoryEventOutboxEntity

@Dao
interface InventoryEventOutboxDao {
    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun enqueue(event: InventoryEventOutboxEntity): Long

    @Query(
        """
        SELECT candidate.* FROM inventory_event_outbox AS candidate
        WHERE candidate.state != 'ACKNOWLEDGED'
          AND candidate.nextAttemptAtEpochMillis <= :nowEpochMillis
          AND (candidate.leaseExpiresAtEpochMillis IS NULL
               OR candidate.leaseExpiresAtEpochMillis <= :nowEpochMillis)
          AND NOT EXISTS (
              SELECT 1 FROM inventory_event_outbox AS earlier
              WHERE earlier.merchantId = candidate.merchantId
                AND earlier.storeId = candidate.storeId
                AND earlier.recipientDeviceId = candidate.recipientDeviceId
                AND earlier.authorityEpoch = candidate.authorityEpoch
                AND earlier.sequenceNumber < candidate.sequenceNumber
                AND earlier.state != 'ACKNOWLEDGED'
          )
        ORDER BY candidate.sequenceNumber ASC, candidate.createdAtEpochMillis ASC
        LIMIT :limit
        """
    )
    suspend fun due(nowEpochMillis: Long, limit: Int): List<InventoryEventOutboxEntity>

    @Query(
        """
        UPDATE inventory_event_outbox
        SET state = 'IN_FLIGHT',
            attemptCount = attemptCount + 1,
            lastAttemptAtEpochMillis = :nowEpochMillis,
            leaseExpiresAtEpochMillis = :leaseExpiresAtEpochMillis,
            lastFailureCode = NULL
        WHERE outboxId = :outboxId
          AND state != 'ACKNOWLEDGED'
          AND nextAttemptAtEpochMillis <= :nowEpochMillis
          AND (leaseExpiresAtEpochMillis IS NULL
               OR leaseExpiresAtEpochMillis <= :nowEpochMillis)
        """
    )
    suspend fun claim(outboxId: String, nowEpochMillis: Long, leaseExpiresAtEpochMillis: Long): Int

    @Query("SELECT * FROM inventory_event_outbox WHERE outboxId = :outboxId LIMIT 1")
    suspend fun get(outboxId: String): InventoryEventOutboxEntity?

    @Query("UPDATE inventory_event_outbox SET expiresAtEpochSeconds = :expiresAtEpochSeconds WHERE outboxId = :outboxId AND state = 'IN_FLIGHT'")
    suspend fun renewExpiry(outboxId: String, expiresAtEpochSeconds: Long): Int

    @Query(
        """
        UPDATE inventory_event_outbox
        SET state = 'PENDING',
            nextAttemptAtEpochMillis = :nextAttemptAtEpochMillis,
            leaseExpiresAtEpochMillis = NULL,
            lastFailureCode = :failureCode
        WHERE outboxId = :outboxId
          AND state = 'IN_FLIGHT'
          AND attemptCount = :attemptCount
        """
    )
    suspend fun scheduleRetry(outboxId: String, attemptCount: Int, nextAttemptAtEpochMillis: Long, failureCode: String): Int

    @Query(
        """
        UPDATE inventory_event_outbox
        SET state = 'ACKNOWLEDGED',
            acknowledgedAtEpochMillis = :acknowledgedAtEpochMillis,
            leaseExpiresAtEpochMillis = NULL,
            resultCode = :resultCode,
            resultPayload = :resultPayload,
            lastFailureCode = NULL
        WHERE outboxId = :outboxId
          AND state = 'IN_FLIGHT'
          AND attemptCount = :attemptCount
        """
    )
    suspend fun acknowledge(outboxId: String, attemptCount: Int, acknowledgedAtEpochMillis: Long, resultCode: String, resultPayload: String): Int

    @Query("SELECT COUNT(*) FROM inventory_event_outbox WHERE state != 'ACKNOWLEDGED'")
    suspend fun pendingCount(): Long

    @Query("SELECT COUNT(*) FROM inventory_event_outbox")
    suspend fun totalCount(): Long
}
