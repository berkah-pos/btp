package id.berkahtigaputeri.basicpos.data.local.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import id.berkahtigaputeri.basicpos.data.local.entity.InventoryAuthorityEventEntity
import id.berkahtigaputeri.basicpos.data.local.entity.InventoryAuthoritySequenceEntity
import id.berkahtigaputeri.basicpos.data.local.entity.InventoryReplicaSyncStateEntity
import id.berkahtigaputeri.basicpos.data.local.entity.InventoryReplicaStockProjectionEntity
import id.berkahtigaputeri.basicpos.data.local.entity.InventoryCatalogChangeRequestEntity
import kotlinx.coroutines.flow.Flow

data class InventoryStockSnapshotProduct(
    val productSyncId: String,
    val productNameSnapshot: String,
    val skuSnapshot: String?,
    val barcodeSnapshot: String?,
    val stockQuantity: Long
)


data class InventoryCatalogSnapshotTombstone(
    val productSyncId: String,
    val productNameSnapshot: String,
    val skuSnapshot: String?,
    val stockQuantity: Long
)

@Dao
interface InventoryAuthoritySyncDao {
    @Query("""
        SELECT syncId AS productSyncId,
               name AS productNameSnapshot,
               sku AS skuSnapshot,
               barcode AS barcodeSnapshot,
               stockQuantity
        FROM products
        ORDER BY syncId ASC
        LIMIT :limit
    """)
    suspend fun stockSnapshotProducts(limit: Int): List<InventoryStockSnapshotProduct>

    @Query("""
        SELECT e.productSyncId AS productSyncId,
               e.productNameSnapshot AS productNameSnapshot,
               e.skuSnapshot AS skuSnapshot,
               MAX(e.resultingStockQuantity) AS stockQuantity
        FROM inventory_ledger_events AS e
        WHERE e.merchantId = :merchantId AND e.storeId = :storeId
          AND e.authorityDeviceId = :authorityDeviceId AND e.authorityEpoch = :authorityEpoch
          AND e.movementType = 'PRODUCT_TOMBSTONE'
        GROUP BY e.productSyncId
        ORDER BY e.productSyncId ASC
        LIMIT :limit
    """)
    suspend fun catalogSnapshotTombstones(
        merchantId: String,
        storeId: String,
        authorityDeviceId: String,
        authorityEpoch: Long,
        limit: Int
    ): List<InventoryCatalogSnapshotTombstone>

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun ensureAuthoritySequence(row: InventoryAuthoritySequenceEntity): Long

    @Query("""
        UPDATE inventory_authority_sequences
        SET lastSequence = lastSequence + 1, updatedAtEpochMillis = :updatedAtEpochMillis
        WHERE merchantId = :merchantId AND storeId = :storeId
          AND authorityEpoch = :authorityEpoch AND authorityDeviceId = :authorityDeviceId
          AND lastSequence < 9223372036854775807
    """)
    suspend fun incrementAuthoritySequence(
        merchantId: String,
        storeId: String,
        authorityDeviceId: String,
        authorityEpoch: Long,
        updatedAtEpochMillis: Long
    ): Int

    @Query("""
        SELECT lastSequence FROM inventory_authority_sequences
        WHERE merchantId = :merchantId AND storeId = :storeId
          AND authorityDeviceId = :authorityDeviceId AND authorityEpoch = :authorityEpoch
        LIMIT 1
    """)
    suspend fun getAuthoritySequence(
        merchantId: String,
        storeId: String,
        authorityDeviceId: String,
        authorityEpoch: Long
    ): Long?


    @Query("""
        SELECT authorityDeviceId FROM inventory_authority_sequences
        WHERE merchantId = :merchantId AND storeId = :storeId AND authorityEpoch = :authorityEpoch
        LIMIT 1
    """)
    suspend fun authoritySequenceOwner(
        merchantId: String,
        storeId: String,
        authorityEpoch: Long
    ): String?

    @Query("""
        SELECT * FROM inventory_ledger_events
        WHERE merchantId = :merchantId AND storeId = :storeId
          AND authorityDeviceId = :authorityDeviceId AND authorityEpoch = :authorityEpoch
          AND authoritySequence > :afterSequence
        ORDER BY authoritySequence ASC LIMIT :limit
    """)
    suspend fun authorityEventsAfter(
        merchantId: String,
        storeId: String,
        authorityDeviceId: String,
        authorityEpoch: Long,
        afterSequence: Long,
        limit: Int
    ): List<id.berkahtigaputeri.basicpos.data.local.entity.InventoryLedgerEventEntity>

    @Query("""
        SELECT * FROM inventory_replica_sync_states
        WHERE merchantId = :merchantId AND storeId = :storeId
          AND authorityDeviceId = :authorityDeviceId AND authorityEpoch = :authorityEpoch
        LIMIT 1
    """)
    suspend fun getReplicaSyncState(
        merchantId: String,
        storeId: String,
        authorityDeviceId: String,
        authorityEpoch: Long
    ): InventoryReplicaSyncStateEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun putReplicaSyncState(row: InventoryReplicaSyncStateEntity)

    @Query("""
        SELECT * FROM inventory_authority_events
        WHERE merchantId = :merchantId AND storeId = :storeId
          AND authorityEpoch = :authorityEpoch AND authoritySequence = :authoritySequence LIMIT 1
    """)
    suspend fun findReplicaEventBySequence(
        merchantId: String,
        storeId: String,
        authorityEpoch: Long,
        authoritySequence: Long
    ): InventoryAuthorityEventEntity?

    @Query("SELECT * FROM inventory_authority_events WHERE eventId = :eventId LIMIT 1")
    suspend fun findReplicaEventById(eventId: String): InventoryAuthorityEventEntity?

    @Query("""
        SELECT * FROM inventory_authority_events
        WHERE merchantId = :merchantId AND storeId = :storeId
          AND originatingDeviceId = :originatingDeviceId AND idempotencyKey = :idempotencyKey
        LIMIT 1
    """)
    suspend fun findReplicaEventByIdempotencyKey(
        merchantId: String,
        storeId: String,
        originatingDeviceId: String,
        idempotencyKey: String
    ): InventoryAuthorityEventEntity?

    @Query("SELECT COUNT(*) FROM inventory_authority_events")
    suspend fun countReplicaEvents(): Long

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertReplicaEvent(row: InventoryAuthorityEventEntity): Long

    @Query("""
        DELETE FROM inventory_replica_stock_projections
        WHERE merchantId = :merchantId AND storeId = :storeId
          AND authorityDeviceId = :authorityDeviceId AND authorityEpoch = :authorityEpoch
    """)
    suspend fun clearReplicaStockProjections(
        merchantId: String,
        storeId: String,
        authorityDeviceId: String,
        authorityEpoch: Long
    )

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun putReplicaStockProjections(rows: List<InventoryReplicaStockProjectionEntity>)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun putReplicaStockProjection(row: InventoryReplicaStockProjectionEntity)

    @Query("""
        SELECT * FROM inventory_replica_stock_projections
        WHERE merchantId = :merchantId AND storeId = :storeId
          AND authorityDeviceId = :authorityDeviceId AND authorityEpoch = :authorityEpoch
          AND productSyncId = :productSyncId LIMIT 1
    """)
    suspend fun findReplicaStockProjection(
        merchantId: String,
        storeId: String,
        authorityDeviceId: String,
        authorityEpoch: Long,
        productSyncId: String
    ): InventoryReplicaStockProjectionEntity?

    @Query("""
        SELECT * FROM inventory_replica_stock_projections
        WHERE merchantId = :merchantId AND storeId = :storeId
          AND authorityDeviceId = :authorityDeviceId AND authorityEpoch = :authorityEpoch
          AND productSyncId IN (:productSyncIds)
    """)
    suspend fun replicaStockProjections(
        merchantId: String,
        storeId: String,
        authorityDeviceId: String,
        authorityEpoch: Long,
        productSyncIds: List<String>
    ): List<InventoryReplicaStockProjectionEntity>

    @Query("""
        SELECT * FROM inventory_replica_stock_projections
        WHERE merchantId = :merchantId AND storeId = :storeId
          AND authorityDeviceId = :authorityDeviceId AND authorityEpoch = :authorityEpoch
        ORDER BY productSyncId ASC
    """)
    fun observeReplicaStockProjections(
        merchantId: String,
        storeId: String,
        authorityDeviceId: String,
        authorityEpoch: Long
    ): Flow<List<InventoryReplicaStockProjectionEntity>>

    @Query("""
        SELECT * FROM inventory_replica_stock_projections
        WHERE merchantId = :merchantId AND storeId = :storeId
          AND authorityDeviceId = :authorityDeviceId AND authorityEpoch = :authorityEpoch
        ORDER BY productSyncId ASC
    """)
    suspend fun allReplicaStockProjections(
        merchantId: String,
        storeId: String,
        authorityDeviceId: String,
        authorityEpoch: Long
    ): List<InventoryReplicaStockProjectionEntity>

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertCatalogChangeRequest(row: InventoryCatalogChangeRequestEntity): Long

    @Query("""
        SELECT * FROM inventory_catalog_change_requests
        WHERE requestId = :requestId LIMIT 1
    """)
    suspend fun getCatalogChangeRequest(requestId: String): InventoryCatalogChangeRequestEntity?

    @Query("""
        SELECT * FROM inventory_catalog_change_requests
        WHERE merchantId = :merchantId AND storeId = :storeId
          AND authorityDeviceId = :authorityDeviceId AND authorityEpoch = :authorityEpoch
          AND state = 'PENDING'
        ORDER BY createdAtEpochMillis ASC, requestId ASC
    """)
    fun observePendingCatalogChangeRequests(
        merchantId: String,
        storeId: String,
        authorityDeviceId: String,
        authorityEpoch: Long
    ): Flow<List<InventoryCatalogChangeRequestEntity>>

    @Query("""
        SELECT * FROM inventory_catalog_change_requests
        WHERE merchantId = :merchantId AND storeId = :storeId
          AND requestingDeviceId = :requestingDeviceId
          AND idempotencyKey = :idempotencyKey LIMIT 1
    """)
    suspend fun findCatalogChangeByIdempotency(
        merchantId: String,
        storeId: String,
        requestingDeviceId: String,
        idempotencyKey: String
    ): InventoryCatalogChangeRequestEntity?

    @Query("""
        UPDATE inventory_catalog_change_requests
        SET state = :state, lastFailureCode = :failureCode, reviewedAtEpochMillis = :reviewedAtEpochMillis
        WHERE requestId = :requestId
    """)
    suspend fun updateCatalogChangeState(
        requestId: String,
        state: String,
        failureCode: String?,
        reviewedAtEpochMillis: Long?
    ): Int

    @Query("""
        SELECT COUNT(*) FROM products
        WHERE barcode = :barcode AND syncId != :excludingSyncId
    """)
    suspend fun countProductsWithBarcodeConflict(barcode: String, excludingSyncId: String): Int

    @Query("""
        SELECT COUNT(*) FROM products
        WHERE sku = :sku AND syncId != :excludingSyncId
    """)
    suspend fun countProductsWithSkuConflict(sku: String, excludingSyncId: String): Int


    @Query("""
        SELECT * FROM inventory_catalog_change_requests
        WHERE merchantId = :merchantId AND storeId = :storeId
          AND authorityDeviceId = :authorityDeviceId AND authorityEpoch = :authorityEpoch
          AND requestingDeviceId = :requestingDeviceId AND state = 'QUEUED'
        ORDER BY createdAtEpochMillis ASC, requestId ASC LIMIT :limit
    """)
    suspend fun queuedReplicaCatalogChangeRequests(
        merchantId: String,
        storeId: String,
        authorityDeviceId: String,
        authorityEpoch: Long,
        requestingDeviceId: String,
        limit: Int
    ): List<InventoryCatalogChangeRequestEntity>

    @Query("""
        SELECT * FROM inventory_catalog_change_requests
        WHERE merchantId = :merchantId AND storeId = :storeId
          AND requestingDeviceId = :requestingDeviceId
          AND state IN ('APPROVED', 'REJECTED', 'CONFLICT')
        ORDER BY reviewedAtEpochMillis ASC, requestId ASC
        LIMIT 100
    """)
    suspend fun completedCatalogChangeRequests(
        merchantId: String,
        storeId: String,
        requestingDeviceId: String
    ): List<InventoryCatalogChangeRequestEntity>
}
