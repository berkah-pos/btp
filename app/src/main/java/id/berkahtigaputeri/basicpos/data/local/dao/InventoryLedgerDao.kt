package id.berkahtigaputeri.basicpos.data.local.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import id.berkahtigaputeri.basicpos.data.local.entity.InventoryLedgerEventEntity

@Dao
interface InventoryLedgerDao {
    /** Append only. Duplicate event IDs or idempotency keys are rejected. */
    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun append(event: InventoryLedgerEventEntity)

    @Query(
        """
        SELECT * FROM inventory_ledger_events
        WHERE productSyncId = :productSyncId
        ORDER BY recordedAtEpochMillis ASC, eventId ASC
        """
    )
    suspend fun eventsForProduct(productSyncId: String): List<InventoryLedgerEventEntity>

    @Query("SELECT * FROM inventory_ledger_events ORDER BY recordedAtEpochMillis ASC, eventId ASC")
    suspend fun allEvents(): List<InventoryLedgerEventEntity>
}
