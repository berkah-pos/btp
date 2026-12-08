package id.berkahtigaputeri.basicpos.data.local.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import id.berkahtigaputeri.basicpos.data.local.entity.StockReservationCommandEntity
import id.berkahtigaputeri.basicpos.data.local.entity.StockReservationEntity
import id.berkahtigaputeri.basicpos.data.local.entity.StockReservationItemEntity

@Dao
interface StockReservationDao {
    @Query("SELECT * FROM stock_reservations WHERE reservationId = :reservationId LIMIT 1")
    suspend fun getReservation(reservationId: String): StockReservationEntity?

    @Query("""
        SELECT * FROM stock_reservations
        WHERE merchantId = :merchantId AND storeId = :storeId
          AND senderDeviceId = :senderDeviceId AND idempotencyKey = :idempotencyKey
        LIMIT 1
    """)
    suspend fun findByIdempotencyKey(
        merchantId: String,
        storeId: String,
        senderDeviceId: String,
        idempotencyKey: String
    ): StockReservationEntity?

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertReservation(row: StockReservationEntity)

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertReservationItems(rows: List<StockReservationItemEntity>)

    @Query("SELECT * FROM stock_reservation_items WHERE reservationId = :reservationId ORDER BY productSyncId ASC")
    suspend fun reservationItems(reservationId: String): List<StockReservationItemEntity>

    @Query("""
        SELECT COALESCE(SUM(i.quantity), 0)
        FROM stock_reservation_items AS i
        INNER JOIN stock_reservations AS r ON r.reservationId = i.reservationId
        WHERE r.merchantId = :merchantId AND r.storeId = :storeId
          AND r.authorityEpoch = :authorityEpoch
          AND r.state = 'PREPARED' AND r.expiresAtEpochSeconds > :nowEpochSeconds
          AND i.productSyncId = :productSyncId
          AND (:excludedReservationId IS NULL OR r.reservationId != :excludedReservationId)
    """)
    suspend fun activeReservedQuantity(
        merchantId: String,
        storeId: String,
        authorityEpoch: Long,
        productSyncId: String,
        nowEpochSeconds: Long,
        excludedReservationId: String? = null
    ): Long

    @Query("""
        UPDATE stock_reservations
        SET state = 'EXPIRED', updatedAtEpochMillis = :nowEpochMillis
        WHERE state = 'PREPARED' AND expiresAtEpochSeconds <= :nowEpochSeconds
    """)
    suspend fun expirePreparedReservations(
        nowEpochSeconds: Long,
        nowEpochMillis: Long
    ): Int

    @Query("""
        UPDATE stock_reservations
        SET state = :nextState, updatedAtEpochMillis = :nowEpochMillis
        WHERE reservationId = :reservationId AND state = 'PREPARED'
    """)
    suspend fun transitionPreparedReservation(
        reservationId: String,
        nextState: String,
        nowEpochMillis: Long
    ): Int

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun putClientCommand(row: StockReservationCommandEntity)

    @Query("""
        UPDATE stock_reservation_commands
        SET state = :nextState, attemptCount = 0, nextAttemptAtEpochMillis = :nowEpochMillis,
            lastFailureCode = NULL
        WHERE reservationId = :reservationId AND state = 'PREPARED'
    """)
    suspend fun markClientCommand(
        reservationId: String,
        nextState: String,
        nowEpochMillis: Long
    ): Int

    @Query("""
        UPDATE stock_reservation_commands SET state = 'CANCEL_PENDING',
            nextAttemptAtEpochMillis = :nowEpochMillis
        WHERE state = 'PREPARED'
    """)
    suspend fun cancelAbandonedClientCommands(nowEpochMillis: Long): Int

    @Query("SELECT * FROM stock_reservation_commands WHERE reservationId = :reservationId LIMIT 1")
    suspend fun getClientCommand(reservationId: String): StockReservationCommandEntity?

    @Query("""
        SELECT * FROM stock_reservation_commands
        WHERE state IN ('COMMIT_PENDING', 'CANCEL_PENDING')
          AND nextAttemptAtEpochMillis <= :nowEpochMillis
        ORDER BY nextAttemptAtEpochMillis ASC, createdAtEpochMillis ASC
        LIMIT :limit
    """)
    suspend fun dueClientCommands(
        nowEpochMillis: Long,
        limit: Int
    ): List<StockReservationCommandEntity>

    @Query("""
        UPDATE stock_reservation_commands
        SET attemptCount = attemptCount + 1, nextAttemptAtEpochMillis = :nextAttemptAtEpochMillis,
            lastFailureCode = :failureCode
        WHERE reservationId = :reservationId AND state = :expectedState
          AND attemptCount = :expectedAttemptCount
    """)
    suspend fun scheduleClientRetry(
        reservationId: String,
        expectedState: String,
        expectedAttemptCount: Int,
        nextAttemptAtEpochMillis: Long,
        failureCode: String
    ): Int

    @Query("""
        UPDATE stock_reservation_commands SET state = 'EXPIRED_UNRESOLVED',
            lastFailureCode = :failureCode
        WHERE reservationId = :reservationId AND state = 'COMMIT_PENDING'
    """)
    suspend fun markClientCommandExpired(
        reservationId: String,
        failureCode: String
    ): Int

    @Query("DELETE FROM stock_reservation_commands WHERE reservationId = :reservationId")
    suspend fun deleteClientCommand(reservationId: String): Int

    @Query("SELECT COUNT(*) FROM stock_reservation_commands WHERE state IN ('COMMIT_PENDING', 'CANCEL_PENDING', 'EXPIRED_UNRESOLVED')")
    suspend fun pendingClientCommandCount(): Long
}
