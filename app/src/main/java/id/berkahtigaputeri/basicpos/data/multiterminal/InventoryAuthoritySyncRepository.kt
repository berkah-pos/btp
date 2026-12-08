package id.berkahtigaputeri.basicpos.data.multiterminal

import androidx.room.withTransaction
import id.berkahtigaputeri.basicpos.data.local.BerkahPosDatabase
import id.berkahtigaputeri.basicpos.data.local.entity.InventoryAuthorityEventEntity
import id.berkahtigaputeri.basicpos.data.local.entity.InventoryAuthoritySequenceEntity
import id.berkahtigaputeri.basicpos.data.local.entity.InventoryLedgerEventEntity
import id.berkahtigaputeri.basicpos.data.local.entity.InventoryReplicaSyncStateEntity
import id.berkahtigaputeri.basicpos.data.local.entity.ProductEntity
import java.security.MessageDigest
import org.json.JSONArray
import org.json.JSONObject

enum class AuthorityAppendDecision { APPENDED, DUPLICATE, IDEMPOTENCY_CONFLICT }

data class AuthorityAppendResult(
    val decision: AuthorityAppendDecision,
    val event: InventoryLedgerEventEntity
)

enum class InventoryCatchUpDecision { APPLIED, NO_CHANGES, GAP, CONFLICT, UNKNOWN_PRODUCT, WRONG_EPOCH, INVALID }

data class InventoryCatchUpResult(
    val decision: InventoryCatchUpDecision,
    val lastAppliedSequence: Long,
    val highWaterSequence: Long,
    val hasMore: Boolean
)

data class SignedInventoryLedgerPage(
    val payloadJson: String,
    val payloadSha256: String,
    val highWaterSequence: Long,
    val hasMore: Boolean
)

data class SignedInventoryStockSnapshot(
    val payloadJson: String,
    val payloadSha256: String,
    val highWaterSequence: Long
)

/**
 * Authority sequence, canonical event append and immutable idempotency result share the caller's
 * Room transaction. Replica catch-up pages are persisted atomically with their epoch-scoped cursor.
 */
class InventoryAuthoritySyncRepository(private val database: BerkahPosDatabase) {
    private val ledgerDao = database.inventoryLedgerDao()
    private val syncDao = database.inventoryAuthoritySyncDao()

    /**
     * Must be called inside the caller's existing Room transaction, alongside the stock mutation.
     * No sequence is consumed for a duplicate or conflicting idempotency key.
     */
    suspend fun appendAuthorityEventWithinTransaction(
        request: InventoryLedgerEventEntity
    ): AuthorityAppendResult {
        require(!request.merchantId.isNullOrBlank() && !request.storeId.isNullOrBlank())
        require(!request.authorityDeviceId.isNullOrBlank() && request.authorityEpoch != null)
        require(request.authoritySequence == null)
        require(request.idempotencyKey.isNotBlank() && request.idempotencyKey.length <= 128)
        val requestHash = InventoryLedgerFingerprint.sha256(request)
        val existing = ledgerDao.findByIdempotencyKey(request.idempotencyKey)
        if (existing != null) {
            // Legacy immutable rows predate requestSha256; derive the fingerprint without
            // writing back into the protected ledger.
            val existingHash = existing.requestSha256.ifBlank { InventoryLedgerFingerprint.sha256(existing) }
            return if (existingHash.equals(requestHash, ignoreCase = true)) {
                AuthorityAppendResult(AuthorityAppendDecision.DUPLICATE, existing)
            } else {
                AuthorityAppendResult(AuthorityAppendDecision.IDEMPOTENCY_CONFLICT, existing)
            }
        }

        val merchantId = request.merchantId!!
        val storeId = request.storeId!!
        val authorityDeviceId = request.authorityDeviceId!!
        val authorityEpoch = request.authorityEpoch!!
        // If a checkpoint row is missing, resume from the immutable ledger high-water mark.
        // Never initialize a non-empty epoch at zero or infer order from event timestamps.
        val ledgerHighWater = ledgerDao.lastAuthoritySequence(
            merchantId, storeId, authorityEpoch
        ) ?: 0L
        syncDao.ensureAuthoritySequence(
            InventoryAuthoritySequenceEntity(
                merchantId, storeId, authorityDeviceId, authorityEpoch,
                ledgerHighWater, request.recordedAtEpochMillis
            )
        )
        val currentCheckpoint = syncDao.getAuthoritySequence(
            merchantId, storeId, authorityDeviceId, authorityEpoch
        ) ?: throw IllegalStateException("AUTHORITY_SEQUENCE_OWNER_CONFLICT")
        check(currentCheckpoint == ledgerHighWater) {
            "AUTHORITY_SEQUENCE_CHECKPOINT_MISMATCH"
        }
        check(
            syncDao.incrementAuthoritySequence(
                merchantId, storeId, authorityDeviceId, authorityEpoch, request.recordedAtEpochMillis
            ) == 1
        ) { "AUTHORITY_SEQUENCE_EXHAUSTED_OR_MISSING" }
        val sequence = syncDao.getAuthoritySequence(
            merchantId, storeId, authorityDeviceId, authorityEpoch
        ) ?: throw IllegalStateException("AUTHORITY_SEQUENCE_CHECKPOINT_MISSING")
        val resultPayload = "${request.eventId}:${sequence}:${request.resultingStockQuantity}"
        val committed = request.copy(
            authoritySequence = sequence,
            requestSha256 = requestHash,
            resultCode = "INVENTORY_EVENT_COMMITTED",
            resultPayload = resultPayload
        )
        ledgerDao.append(committed)
        return AuthorityAppendResult(AuthorityAppendDecision.APPENDED, committed)
    }

    suspend fun currentReplicaSequence(
        merchantId: String,
        storeId: String,
        authorityDeviceId: String,
        authorityEpoch: Long
    ): Long = syncDao.getReplicaSyncState(
        merchantId, storeId, authorityDeviceId, authorityEpoch
    )?.lastAppliedAuthoritySequence ?: 0L

    suspend fun needsSignedSnapshot(
        merchantId: String,
        storeId: String,
        authorityDeviceId: String,
        authorityEpoch: Long
    ): Boolean = syncDao.getReplicaSyncState(
        merchantId, storeId, authorityDeviceId, authorityEpoch
    )?.let { state ->
        val snapshotAt = runCatching {
            JSONObject(state.lastSnapshotPayload).optLong("snapshotCreatedAtEpochMillis", 0L)
        }.getOrDefault(0L)
        state.lastSnapshotPayload.isBlank() || snapshotAt <= 0L ||
            System.currentTimeMillis() - snapshotAt >= STOCK_SNAPSHOT_REFRESH_INTERVAL_MILLIS
    } ?: true

    /**
     * Captures a signed-projection payload and its high-water sequence from one Room read
     * transaction. Only cross-terminal catalog identity and stock quantities are included.
     */
    suspend fun createSignedStockSnapshot(
        merchantId: String,
        storeId: String,
        authorityDeviceId: String,
        authorityEpoch: Long,
        requestingDeviceId: String? = null
    ): SignedInventoryStockSnapshot = database.withTransaction {
        val owner = syncDao.authoritySequenceOwner(merchantId, storeId, authorityEpoch)
        require(owner == null || owner == authorityDeviceId) {
            "AUTHORITY_IDENTITY_CHANGED_WITHOUT_EPOCH_INCREMENT"
        }
        val highWater = syncDao.getAuthoritySequence(
            merchantId, storeId, authorityDeviceId, authorityEpoch
        ) ?: 0L
        val ledgerHighWater = ledgerDao.lastAuthoritySequence(
            merchantId, storeId, authorityEpoch
        ) ?: 0L
        require(highWater == ledgerHighWater) { "AUTHORITY_SEQUENCE_CHECKPOINT_MISMATCH" }
        // Fetch only one row beyond the cap so the product catalogue is never loaded unbounded.
        val products = syncDao.stockSnapshotProducts(MAX_STOCK_SNAPSHOT_PRODUCTS + 1)
        require(products.size <= MAX_STOCK_SNAPSHOT_PRODUCTS) { "STOCK_SNAPSHOT_TOO_LARGE_USE_CATCH_UP" }
        val tombstones = syncDao.catalogSnapshotTombstones(
            merchantId, storeId, authorityDeviceId, authorityEpoch,
            MAX_STOCK_SNAPSHOT_PRODUCTS + 1
        )
        require(products.size + tombstones.size <= MAX_STOCK_SNAPSHOT_PRODUCTS) {
            "STOCK_SNAPSHOT_TOO_LARGE_USE_CATCH_UP"
        }
        val productRows = JSONArray()
        products.forEach { product ->
            require(product.productSyncId.isNotBlank() && product.productSyncId.length <= 128)
            require(product.productNameSnapshot.isNotBlank() && product.productNameSnapshot.length <= 256)
            require(product.skuSnapshot == null || product.skuSnapshot.length <= 128)
            require(product.barcodeSnapshot == null || product.barcodeSnapshot.length <= 128)
            require(product.stockQuantity >= 0L)
            productRows.put(
                JSONObject()
                    .put("productSyncId", product.productSyncId)
                    .put("productNameSnapshot", product.productNameSnapshot)
                    .put("skuSnapshot", product.skuSnapshot ?: JSONObject.NULL)
                    .put("barcodeSnapshot", product.barcodeSnapshot ?: JSONObject.NULL)
                    .put("stockQuantity", product.stockQuantity)
            )
        }
        val tombstoneRows = JSONArray()
        tombstones.forEach { tombstone ->
            require(tombstone.productSyncId.isNotBlank() && tombstone.productSyncId.length <= 128)
            require(tombstone.productNameSnapshot.isNotBlank() && tombstone.productNameSnapshot.length <= 256)
            require(tombstone.skuSnapshot == null || tombstone.skuSnapshot.length <= 128)
            tombstoneRows.put(
                JSONObject()
                    .put("productSyncId", tombstone.productSyncId)
                    .put("productNameSnapshot", tombstone.productNameSnapshot)
                    .put("skuSnapshot", tombstone.skuSnapshot ?: JSONObject.NULL)
                    .put("stockQuantity", tombstone.stockQuantity)
            )
        }
        val catalogRequestResults = JSONArray()
        if (!requestingDeviceId.isNullOrBlank()) {
            syncDao.completedCatalogChangeRequests(
                merchantId, storeId, requestingDeviceId
            ).forEach { request ->
                if (request.authorityDeviceId == authorityDeviceId && request.authorityEpoch == authorityEpoch) {
                    catalogRequestResults.put(
                        JSONObject()
                            .put("requestId", request.requestId)
                            .put("state", request.state)
                            .put("lastFailureCode", request.lastFailureCode ?: JSONObject.NULL)
                            .put("reviewedAtEpochMillis", request.reviewedAtEpochMillis ?: JSONObject.NULL)
                    )
                }
            }
        }
        val body = JSONObject()
            .put("schemaVersion", 1)
            .put("snapshotType", "INVENTORY_STOCK_PROJECTION")
            .put("merchantId", merchantId)
            .put("storeId", storeId)
            .put("authorityDeviceId", authorityDeviceId)
            .put("authorityEpoch", authorityEpoch)
            .put("highWaterSequence", highWater)
            .put("snapshotCreatedAtEpochMillis", System.currentTimeMillis())
            .put("productCount", products.size)
            .put("products", productRows)
            .put("tombstoneCount", tombstones.size)
            .put("tombstones", tombstoneRows)
            .put("catalogRequestResults", catalogRequestResults)
        val payload = body.toString()
        require(payload.toByteArray(Charsets.UTF_8).size in 1..MAX_STOCK_SNAPSHOT_BYTES) {
            "STOCK_SNAPSHOT_TOO_LARGE_USE_CATCH_UP"
        }
        SignedInventoryStockSnapshot(payload, sha256Hex(payload), highWater)
    }

    /**
     * Applies the signed stock projection to the replica's scoped, read-only projection table.
     * Local product rows, prices and carrying values remain independently owned by the replica.
     */
    suspend fun applySignedStockSnapshot(
        payloadJson: String,
        payloadSha256: String,
        expectedMerchantId: String,
        expectedStoreId: String,
        expectedAuthorityDeviceId: String,
        expectedAuthorityEpoch: Long,
        nowEpochMillis: Long,
        expectedRequestingDeviceId: String? = null
    ): InventoryCatchUpResult = database.withTransaction {
        if (!sha256Hex(payloadJson).equals(payloadSha256, ignoreCase = true) ||
            payloadJson.toByteArray(Charsets.UTF_8).size !in 1..MAX_STOCK_SNAPSHOT_BYTES
        ) return@withTransaction InventoryCatchUpResult(InventoryCatchUpDecision.INVALID, 0L, 0L, false)
        val body = runCatching { JSONObject(payloadJson) }.getOrNull()
            ?: return@withTransaction InventoryCatchUpResult(InventoryCatchUpDecision.INVALID, 0L, 0L, false)
        val merchantId = body.optString("merchantId")
        val storeId = body.optString("storeId")
        val authorityDeviceId = body.optString("authorityDeviceId")
        val epoch = body.optLong("authorityEpoch", -1L)
        val highWater = body.optLong("highWaterSequence", -1L)
        if (epoch != expectedAuthorityEpoch) {
            val current = syncDao.getReplicaSyncState(
                expectedMerchantId, expectedStoreId, expectedAuthorityDeviceId, expectedAuthorityEpoch
            )?.lastAppliedAuthoritySequence ?: 0L
            return@withTransaction InventoryCatchUpResult(
                InventoryCatchUpDecision.WRONG_EPOCH, current, highWater, false
            )
        }
        if (body.optInt("schemaVersion") != 1 ||
            body.optString("snapshotType") != "INVENTORY_STOCK_PROJECTION" ||
            merchantId != expectedMerchantId || storeId != expectedStoreId ||
            authorityDeviceId != expectedAuthorityDeviceId || highWater < 0L
        ) return@withTransaction InventoryCatchUpResult(InventoryCatchUpDecision.INVALID, 0L, highWater, false)
        val products = body.optJSONArray("products")
            ?: return@withTransaction InventoryCatchUpResult(InventoryCatchUpDecision.INVALID, 0L, highWater, false)
        val tombstoneArray = body.optJSONArray("tombstones") ?: JSONArray()
        if (products.length() + tombstoneArray.length() > MAX_STOCK_SNAPSHOT_PRODUCTS ||
            body.optInt("productCount", -1) != products.length() ||
            body.optInt("tombstoneCount", 0) != tombstoneArray.length()
        ) return@withTransaction InventoryCatchUpResult(InventoryCatchUpDecision.INVALID, 0L, highWater, false)
        val projectionRows = mutableListOf<id.berkahtigaputeri.basicpos.data.local.entity.InventoryReplicaStockProjectionEntity>()
        val seenProductSyncIds = mutableSetOf<String>()
        val snapshotAtEpochMillis = body.optLong("snapshotCreatedAtEpochMillis", nowEpochMillis)
        if (snapshotAtEpochMillis <= 0L) {
            return@withTransaction InventoryCatchUpResult(InventoryCatchUpDecision.INVALID, 0L, highWater, false)
        }
        for (index in 0 until products.length()) {
            val product = runCatching { products.getJSONObject(index) }.getOrNull()
                ?: return@withTransaction InventoryCatchUpResult(InventoryCatchUpDecision.INVALID, 0L, highWater, false)
            val syncId = product.optString("productSyncId")
            val name = product.optString("productNameSnapshot")
            val sku = if (product.isNull("skuSnapshot")) null else product.optString("skuSnapshot")
            val quantity = product.optLong("stockQuantity", -1L)
            if (syncId.isBlank() || syncId.length > 128 || name.isBlank() || name.length > 256 ||
                (sku?.length ?: 0) > 128 || quantity < 0L || !seenProductSyncIds.add(syncId)
            ) return@withTransaction InventoryCatchUpResult(InventoryCatchUpDecision.INVALID, 0L, highWater, false)
            val barcode = if (!product.has("barcodeSnapshot") || product.isNull("barcodeSnapshot")) {
                null
            } else {
                product.optString("barcodeSnapshot")
            }
            if ((barcode?.length ?: 0) > 128) {
                return@withTransaction InventoryCatchUpResult(InventoryCatchUpDecision.INVALID, 0L, highWater, false)
            }
            projectionRows += id.berkahtigaputeri.basicpos.data.local.entity.InventoryReplicaStockProjectionEntity(
                merchantId = merchantId,
                storeId = storeId,
                authorityDeviceId = authorityDeviceId,
                authorityEpoch = epoch,
                productSyncId = syncId,
                productNameSnapshot = name,
                skuSnapshot = sku,
                barcodeSnapshot = barcode,
                stockQuantity = quantity,
                isTombstoned = false,
                lastAuthoritySequence = highWater,
                authorityRecordedAtEpochMillis = snapshotAtEpochMillis,
                appliedAtEpochMillis = nowEpochMillis
            )
        }
        val tombstoneSyncIds = mutableSetOf<String>()
        val tombstoneRows = mutableListOf<id.berkahtigaputeri.basicpos.data.local.entity.InventoryReplicaStockProjectionEntity>()
        for (index in 0 until tombstoneArray.length()) {
            val row = runCatching { tombstoneArray.getJSONObject(index) }.getOrNull()
                ?: return@withTransaction InventoryCatchUpResult(InventoryCatchUpDecision.INVALID, 0L, highWater, false)
            val syncId = row.optString("productSyncId")
            val name = row.optString("productNameSnapshot")
            val sku = if (row.isNull("skuSnapshot")) null else row.optString("skuSnapshot")
            val stockQuantity = row.optLong("stockQuantity", -1L)
            if (syncId.isBlank() || syncId.length > 128 || name.isBlank() || name.length > 256 ||
                (sku?.length ?: 0) > 128 || stockQuantity < 0L ||
                syncId in seenProductSyncIds || !tombstoneSyncIds.add(syncId)
            ) return@withTransaction InventoryCatchUpResult(InventoryCatchUpDecision.INVALID, 0L, highWater, false)
            val prior = syncDao.findReplicaStockProjection(merchantId, storeId, authorityDeviceId, epoch, syncId)
            tombstoneRows += (prior ?: id.berkahtigaputeri.basicpos.data.local.entity.InventoryReplicaStockProjectionEntity(
                merchantId = merchantId,
                storeId = storeId,
                authorityDeviceId = authorityDeviceId,
                authorityEpoch = epoch,
                productSyncId = syncId,
                productNameSnapshot = name,
                skuSnapshot = sku,
                barcodeSnapshot = null,
                stockQuantity = stockQuantity,
                isTombstoned = true,
                lastAuthoritySequence = highWater,
                authorityRecordedAtEpochMillis = snapshotAtEpochMillis,
                appliedAtEpochMillis = nowEpochMillis
            )).copy(
                productNameSnapshot = name,
                skuSnapshot = sku,
                stockQuantity = stockQuantity,
                isTombstoned = true,
                lastAuthoritySequence = highWater,
                authorityRecordedAtEpochMillis = snapshotAtEpochMillis,
                appliedAtEpochMillis = nowEpochMillis
            )
        }
        val current = syncDao.getReplicaSyncState(
            merchantId, storeId, authorityDeviceId, epoch
        )
        val currentSequence = current?.lastAppliedAuthoritySequence ?: 0L
        if (highWater < currentSequence) {
            return@withTransaction InventoryCatchUpResult(
                InventoryCatchUpDecision.GAP, currentSequence, highWater, false
            )
        }
        val previousProjections = syncDao.allReplicaStockProjections(
            merchantId, storeId, authorityDeviceId, epoch
        )
        val activeSyncIds = projectionRows.mapTo(mutableSetOf()) { it.productSyncId }
        val explicitTombstoneIds = tombstoneRows.mapTo(mutableSetOf()) { it.productSyncId }
        val inferredTombstones = previousProjections
            .filterNot { it.productSyncId in activeSyncIds || it.productSyncId in explicitTombstoneIds }
            .map { previous ->
                previous.copy(
                    isTombstoned = true,
                    lastAuthoritySequence = highWater,
                    authorityRecordedAtEpochMillis = snapshotAtEpochMillis,
                    appliedAtEpochMillis = nowEpochMillis
                )
            }
        val nextProjections = projectionRows + tombstoneRows + inferredTombstones

        // Validate uniqueness against the replica's local catalogue before any writes.
        // Local-only prices, stock and carrying values are never part of the authority snapshot.
        val duplicateSkus = projectionRows.mapNotNull { it.skuSnapshot?.takeIf(String::isNotBlank) }
            .groupingBy { it }.eachCount().any { it.value > 1 }
        val duplicateBarcodes = projectionRows.mapNotNull { it.barcodeSnapshot?.takeIf(String::isNotBlank) }
            .groupingBy { it }.eachCount().any { it.value > 1 }
        if (duplicateSkus || duplicateBarcodes) {
            return@withTransaction InventoryCatchUpResult(InventoryCatchUpDecision.CONFLICT, currentSequence, highWater, false)
        }
        for (projection in projectionRows) {
            if ((projection.skuSnapshot?.let {
                    syncDao.countProductsWithSkuConflict(it, projection.productSyncId) > 0
                } == true) ||
                (projection.barcodeSnapshot?.let {
                    syncDao.countProductsWithBarcodeConflict(it, projection.productSyncId) > 0
                } == true)
            ) return@withTransaction InventoryCatchUpResult(
                InventoryCatchUpDecision.CONFLICT, currentSequence, highWater, false
            )
        }
        // Project canonical product identity into the replica's local product table; preserve
        // every device-owned field (selling price, local quantity, category and HPP/carrying value).
        projectionRows.forEach { projection ->
            val existingProduct = database.posDao().getProductBySyncId(projection.productSyncId)
            if (existingProduct == null) {
                database.posDao().upsertProductWithUniqueIdentifiers(
                    ProductEntity(
                        syncId = projection.productSyncId,
                        name = projection.productNameSnapshot,
                        sku = projection.skuSnapshot,
                        barcode = projection.barcodeSnapshot,
                        priceRupiah = 0L,
                        stockQuantity = 0L,
                        categoryId = null,
                        updatedAtEpochMillis = nowEpochMillis,
                        inventoryValueRupiah = 0L
                    )
                )
            } else {
                database.posDao().upsertProductWithUniqueIdentifiers(
                    existingProduct.copy(
                        name = projection.productNameSnapshot,
                        sku = projection.skuSnapshot,
                        barcode = projection.barcodeSnapshot,
                        updatedAtEpochMillis = nowEpochMillis
                    )
                )
            }
        }
        if (nextProjections.isNotEmpty()) syncDao.putReplicaStockProjections(nextProjections)

        val catalogResults = body.optJSONArray("catalogRequestResults") ?: JSONArray()
        if (catalogResults.length() > 100) {
            return@withTransaction InventoryCatchUpResult(
                InventoryCatchUpDecision.INVALID, currentSequence, highWater, false
            )
        }
        if (!expectedRequestingDeviceId.isNullOrBlank()) {
            for (index in 0 until catalogResults.length()) {
                val result = runCatching { catalogResults.getJSONObject(index) }.getOrNull()
                    ?: return@withTransaction InventoryCatchUpResult(
                        InventoryCatchUpDecision.INVALID, currentSequence, highWater, false
                    )
                val requestId = result.optString("requestId")
                val state = result.optString("state")
                if (requestId.isBlank() || state !in setOf("APPROVED", "REJECTED", "CONFLICT")) {
                    return@withTransaction InventoryCatchUpResult(
                        InventoryCatchUpDecision.INVALID, currentSequence, highWater, false
                    )
                }
                val localRequest = syncDao.getCatalogChangeRequest(requestId) ?: continue
                if (localRequest.merchantId == merchantId &&
                    localRequest.storeId == storeId &&
                    localRequest.authorityDeviceId == authorityDeviceId &&
                    localRequest.authorityEpoch == epoch &&
                    localRequest.requestingDeviceId == expectedRequestingDeviceId
                ) {
                    val failureCode = if (result.isNull("lastFailureCode")) null
                        else result.optString("lastFailureCode")
                    val reviewedAt = result.optLong("reviewedAtEpochMillis", nowEpochMillis)
                        .takeIf { it > 0L }
                    syncDao.updateCatalogChangeState(requestId, state, failureCode, reviewedAt)
                }
            }
        }
        syncDao.putReplicaSyncState(
            InventoryReplicaSyncStateEntity(
                merchantId = merchantId,
                storeId = storeId,
                authorityDeviceId = authorityDeviceId,
                authorityEpoch = epoch,
                lastAppliedAuthoritySequence = highWater,
                lastSnapshotSha256 = payloadSha256,
                lastSnapshotPayload = payloadJson,
                updatedAtEpochMillis = nowEpochMillis
            )
        )
        InventoryCatchUpResult(
            InventoryCatchUpDecision.APPLIED,
            highWater,
            highWater,
            false
        )
    }

    /** A signed page carries the authority epoch, high-water sequence and SHA-256 checksum. */
    suspend fun createSignedPage(
        merchantId: String,
        storeId: String,
        authorityDeviceId: String,
        authorityEpoch: Long,
        afterSequence: Long,
        requestedPageSize: Int
    ): SignedInventoryLedgerPage = database.withTransaction {
        require(requestedPageSize in 1..InventoryAuthoritySequencePolicy.MAX_CATCH_UP_PAGE_SIZE)
        require(afterSequence >= 0L)
        val checkpointOwner = syncDao.authoritySequenceOwner(merchantId, storeId, authorityEpoch)
        val ledgerHighWater = ledgerDao.lastAuthoritySequence(
            merchantId, storeId, authorityEpoch
        ) ?: 0L
        require(checkpointOwner == null || checkpointOwner == authorityDeviceId) {
            "AUTHORITY_IDENTITY_CHANGED_WITHOUT_EPOCH_INCREMENT"
        }
        val checkpointHighWater = syncDao.getAuthoritySequence(
            merchantId, storeId, authorityDeviceId, authorityEpoch
        )
        if (checkpointOwner == null) {
            require(ledgerHighWater == 0L) { "AUTHORITY_SEQUENCE_CHECKPOINT_MISSING" }
        } else {
            require(checkpointHighWater != null && checkpointHighWater == ledgerHighWater) {
                "AUTHORITY_SEQUENCE_CHECKPOINT_MISMATCH"
            }
        }
        val highWater = checkpointHighWater ?: 0L
        require(afterSequence <= highWater) { "REPLICA_CURSOR_AHEAD_OF_AUTHORITY" }
        val events = syncDao.authorityEventsAfter(
            merchantId, storeId, authorityDeviceId, authorityEpoch, afterSequence, requestedPageSize
        )
        val decision = InventoryAuthoritySequencePolicy.evaluatePage(
            authorityEpoch, afterSequence, authorityEpoch, afterSequence,
            highWater, events.map { it.authoritySequence ?: 0L }, requestedPageSize
        )
        check(decision == InventoryAuthoritySequenceDecision.CONTIGUOUS) {
            "AUTHORITY_LEDGER_SEQUENCE_GAP"
        }
        val body = JSONObject()
            .put("schemaVersion", 1)
            .put("merchantId", merchantId)
            .put("storeId", storeId)
            .put("authorityDeviceId", authorityDeviceId)
            .put("authorityEpoch", authorityEpoch)
            .put("afterSequence", afterSequence)
            .put("highWaterSequence", highWater)
            .put("events", JSONArray().apply { events.forEach { put(eventToJson(it)) } })
        val payload = body.toString()
        require(payload.toByteArray(Charsets.UTF_8).size in 1..MAX_CATCH_UP_PAGE_BYTES) {
            "INVENTORY_CATCH_UP_PAGE_TOO_LARGE"
        }
        val hash = sha256Hex(payload)
        SignedInventoryLedgerPage(payload, hash, highWater, events.lastOrNull()?.authoritySequence?.let { it < highWater } ?: false)
    }

    /**
     * The transport verifies the authority's Android-Keystore signature before calling this method.
     * The page checksum and complete sequence interval are checked again before any row is stored.
     */
    suspend fun applySignedPage(
        payloadJson: String,
        payloadSha256: String,
        expectedMerchantId: String,
        expectedStoreId: String,
        expectedAuthorityDeviceId: String,
        expectedAuthorityEpoch: Long,
        nowEpochMillis: Long
    ): InventoryCatchUpResult = database.withTransaction {
        if (payloadJson.toByteArray(Charsets.UTF_8).size !in 1..MAX_CATCH_UP_PAGE_BYTES ||
            !sha256Hex(payloadJson).equals(payloadSha256, ignoreCase = true)
        ) {
            return@withTransaction InventoryCatchUpResult(InventoryCatchUpDecision.INVALID, 0L, 0L, false)
        }
        val body = runCatching { JSONObject(payloadJson) }.getOrNull()
            ?: return@withTransaction InventoryCatchUpResult(InventoryCatchUpDecision.INVALID, 0L, 0L, false)
        val merchantId = body.optString("merchantId")
        val storeId = body.optString("storeId")
        val authorityDeviceId = body.optString("authorityDeviceId")
        val epoch = body.optLong("authorityEpoch", -1L)
        val after = body.optLong("afterSequence", -1L)
        val highWater = body.optLong("highWaterSequence", -1L)
        if (body.optInt("schemaVersion") != 1 || merchantId != expectedMerchantId ||
            storeId != expectedStoreId || authorityDeviceId != expectedAuthorityDeviceId
        ) return@withTransaction InventoryCatchUpResult(InventoryCatchUpDecision.INVALID, 0L, highWater, false)
        val currentState = syncDao.getReplicaSyncState(
            merchantId, storeId, authorityDeviceId, expectedAuthorityEpoch
        )
        val cursor = currentState?.lastAppliedAuthoritySequence ?: 0L
        if (epoch != expectedAuthorityEpoch) {
            return@withTransaction InventoryCatchUpResult(InventoryCatchUpDecision.WRONG_EPOCH, cursor, highWater, false)
        }
        val array = body.optJSONArray("events")
            ?: return@withTransaction InventoryCatchUpResult(InventoryCatchUpDecision.INVALID, cursor, highWater, false)
        if (array.length() > InventoryAuthoritySequencePolicy.MAX_CATCH_UP_PAGE_SIZE) {
            return@withTransaction InventoryCatchUpResult(InventoryCatchUpDecision.INVALID, cursor, highWater, false)
        }
        val events = runCatching {
            (0 until array.length()).map { eventFromJson(array.getJSONObject(it)) }
        }.getOrNull() ?: return@withTransaction InventoryCatchUpResult(
            InventoryCatchUpDecision.INVALID, cursor, highWater, false
        )
        val ordering = InventoryAuthoritySequencePolicy.evaluatePage(
            expectedAuthorityEpoch, cursor, epoch, after, highWater,
            events.map { it.authoritySequence }, InventoryAuthoritySequencePolicy.MAX_CATCH_UP_PAGE_SIZE
        )
        if (ordering != InventoryAuthoritySequenceDecision.CONTIGUOUS) {
            val decision = when (ordering) {
                InventoryAuthoritySequenceDecision.WRONG_EPOCH -> InventoryCatchUpDecision.WRONG_EPOCH
                InventoryAuthoritySequenceDecision.GAP,
                InventoryAuthoritySequenceDecision.CURSOR_MISMATCH,
                InventoryAuthoritySequenceDecision.HIGH_WATER_REGRESSION -> InventoryCatchUpDecision.GAP
                else -> InventoryCatchUpDecision.INVALID
            }
            return@withTransaction InventoryCatchUpResult(decision, cursor, highWater, false)
        }

        // Validate the entire page before the first insert. A conflict late in a page
        // must not commit an earlier prefix while leaving the cursor unchanged.
        val existingRows = mutableMapOf<String, InventoryAuthorityEventEntity>()
        val productProjections = mutableMapOf<String, id.berkahtigaputeri.basicpos.data.local.entity.InventoryReplicaStockProjectionEntity>()
        for (event in events) {
            if (event.authorityDeviceId != authorityDeviceId ||
                event.merchantId != merchantId || event.storeId != storeId ||
                event.authorityEpoch != epoch ||
                !InventoryLedgerFingerprint.sha256(event.asLedgerEvent()).equals(event.requestSha256, true)
            ) return@withTransaction InventoryCatchUpResult(
                InventoryCatchUpDecision.INVALID, cursor, highWater, false
            )
            val existingProjection = syncDao.findReplicaStockProjection(
                merchantId, storeId, authorityDeviceId, epoch, event.productSyncId
            )
            val introducesZeroStockCatalogProduct =
                existingProjection == null &&
                    event.movementType == "OPENING_BALANCE" &&
                    event.quantityDelta == 0L &&
                    event.resultingStockQuantity == 0L
            if ((existingProjection == null && !introducesZeroStockCatalogProduct) ||
                existingProjection?.isTombstoned == true
            ) {
                return@withTransaction InventoryCatchUpResult(
                    InventoryCatchUpDecision.UNKNOWN_PRODUCT, cursor, highWater, false
                )
            }
            productProjections[event.productSyncId] = existingProjection
                ?: id.berkahtigaputeri.basicpos.data.local.entity.InventoryReplicaStockProjectionEntity(
                    merchantId = merchantId,
                    storeId = storeId,
                    authorityDeviceId = authorityDeviceId,
                    authorityEpoch = epoch,
                    productSyncId = event.productSyncId,
                    productNameSnapshot = event.productNameSnapshot,
                    skuSnapshot = event.skuSnapshot,
                    barcodeSnapshot = null,
                    stockQuantity = event.resultingStockQuantity,
                    isTombstoned = false,
                    lastAuthoritySequence = cursor,
                    authorityRecordedAtEpochMillis = event.recordedAtEpochMillis,
                    appliedAtEpochMillis = nowEpochMillis
                )
            val existing = syncDao.findReplicaEventBySequence(
                merchantId, storeId, epoch, event.authoritySequence
            ) ?: syncDao.findReplicaEventById(event.eventId)
                ?: syncDao.findReplicaEventByIdempotencyKey(
                    merchantId, storeId, event.originatingDeviceId, event.idempotencyKey
                )
            if (existing != null) {
                if (!replicaEventMatches(existing, event)) {
                    return@withTransaction InventoryCatchUpResult(
                        InventoryCatchUpDecision.CONFLICT, cursor, highWater, false
                    )
                }
                existingRows[event.eventId] = existing
            }
        }
        for (event in events) {
            if (event.eventId !in existingRows &&
                syncDao.insertReplicaEvent(event) == -1L
            ) {
                // An unexpected unique-key collision after preflight must roll back this page.
                throw IllegalStateException("INVENTORY_CATCH_UP_UNEXPECTED_UNIQUE_CONFLICT")
            }
        }
        events.forEach { event ->
            val previousProjection = productProjections.getValue(event.productSyncId)
            val nextProjection = id.berkahtigaputeri.basicpos.data.local.entity.InventoryReplicaStockProjectionEntity(
                merchantId = merchantId,
                storeId = storeId,
                authorityDeviceId = authorityDeviceId,
                authorityEpoch = epoch,
                productSyncId = event.productSyncId,
                productNameSnapshot = event.productNameSnapshot,
                skuSnapshot = event.skuSnapshot,
                barcodeSnapshot = previousProjection.barcodeSnapshot,
                stockQuantity = event.resultingStockQuantity,
                isTombstoned = event.movementType == "PRODUCT_TOMBSTONE",
                lastAuthoritySequence = event.authoritySequence,
                authorityRecordedAtEpochMillis = event.recordedAtEpochMillis,
                appliedAtEpochMillis = nowEpochMillis
            )
            syncDao.putReplicaStockProjection(nextProjection)

            // Shared product identity follows the designated Authority. Preserve local-only
            // selling price, local on-hand balance, category, and HPP/carrying value.
            val localProduct = database.posDao().getProductBySyncId(event.productSyncId)
            if (event.movementType != "PRODUCT_TOMBSTONE") {
                if (localProduct == null) {
                    database.posDao().upsertProductWithUniqueIdentifiers(
                        ProductEntity(
                            syncId = event.productSyncId,
                            name = event.productNameSnapshot,
                            sku = event.skuSnapshot,
                            barcode = previousProjection.barcodeSnapshot,
                            priceRupiah = 0L,
                            stockQuantity = 0L,
                            categoryId = null,
                            updatedAtEpochMillis = nowEpochMillis,
                            inventoryValueRupiah = 0L
                        )
                    )
                } else {
                    database.posDao().upsertProductWithUniqueIdentifiers(
                        localProduct.copy(
                            name = event.productNameSnapshot,
                            sku = event.skuSnapshot,
                            updatedAtEpochMillis = nowEpochMillis
                        )
                    )
                }
            }
        }
        val last = events.lastOrNull()?.authoritySequence ?: cursor
        syncDao.putReplicaSyncState(
            InventoryReplicaSyncStateEntity(
                merchantId = merchantId,
                storeId = storeId,
                authorityDeviceId = authorityDeviceId,
                authorityEpoch = epoch,
                lastAppliedAuthoritySequence = last,
                lastSnapshotSha256 = currentState?.lastSnapshotSha256.orEmpty(),
                lastSnapshotPayload = currentState?.lastSnapshotPayload.orEmpty(),
                updatedAtEpochMillis = nowEpochMillis
            )
        )
        InventoryCatchUpResult(
            if (events.isEmpty()) InventoryCatchUpDecision.NO_CHANGES else InventoryCatchUpDecision.APPLIED,
            last, highWater, last < highWater
        )
    }

    fun observeReplicaStockProjections(
        merchantId: String,
        storeId: String,
        authorityDeviceId: String,
        authorityEpoch: Long
    ): kotlinx.coroutines.flow.Flow<List<id.berkahtigaputeri.basicpos.data.local.entity.InventoryReplicaStockProjectionEntity>> =
        syncDao.observeReplicaStockProjections(merchantId, storeId, authorityDeviceId, authorityEpoch)

    suspend fun replicaStockProjections(
        merchantId: String,
        storeId: String,
        authorityDeviceId: String,
        authorityEpoch: Long,
        productSyncIds: List<String>
    ): List<id.berkahtigaputeri.basicpos.data.local.entity.InventoryReplicaStockProjectionEntity> {
        if (productSyncIds.isEmpty()) return emptyList()
        return syncDao.replicaStockProjections(
            merchantId, storeId, authorityDeviceId, authorityEpoch, productSyncIds.distinct()
        )
    }

    private fun eventToJson(event: InventoryLedgerEventEntity): JSONObject =
        JSONObject()
            .put("eventId", event.eventId)
            .put("merchantId", event.merchantId)
            .put("storeId", event.storeId)
            .put("productSyncId", event.productSyncId)
            .put("productNameSnapshot", event.productNameSnapshot)
            .put("skuSnapshot", event.skuSnapshot ?: JSONObject.NULL)
            .put("movementType", event.movementType)
            .put("quantityDelta", event.quantityDelta)
            .put("resultingStockQuantity", event.resultingStockQuantity)
            .put("originatingDeviceId", event.originatingDeviceId)
            .put("authorityDeviceId", event.authorityDeviceId)
            .put("authorityEpoch", event.authorityEpoch)
            .put("authoritySequence", event.authoritySequence)
            .put("idempotencyKey", event.idempotencyKey)
            .put("occurredAtEpochMillis", event.occurredAtEpochMillis)
            .put("recordedAtEpochMillis", event.recordedAtEpochMillis)
            .put("requestSha256", event.requestSha256.ifBlank { InventoryLedgerFingerprint.sha256(event) })
            .put("resultCode", event.resultCode)
            .put("resultPayload", event.resultPayload.ifBlank { "${event.eventId}:${event.authoritySequence}:${event.resultingStockQuantity}" })

    private fun eventFromJson(json: JSONObject): InventoryAuthorityEventEntity =
        InventoryAuthorityEventEntity(
            eventId = json.getString("eventId"),
            merchantId = json.getString("merchantId"),
            storeId = json.getString("storeId"),
            productSyncId = json.getString("productSyncId"),
            productNameSnapshot = json.getString("productNameSnapshot"),
            skuSnapshot = if (json.isNull("skuSnapshot")) null else json.getString("skuSnapshot"),
            movementType = json.getString("movementType"),
            quantityDelta = json.getLong("quantityDelta"),
            resultingStockQuantity = json.getLong("resultingStockQuantity"),
            originatingDeviceId = json.getString("originatingDeviceId"),
            authorityDeviceId = json.getString("authorityDeviceId"),
            authorityEpoch = json.getLong("authorityEpoch"),
            authoritySequence = json.getLong("authoritySequence"),
            idempotencyKey = json.getString("idempotencyKey"),
            occurredAtEpochMillis = json.getLong("occurredAtEpochMillis"),
            recordedAtEpochMillis = json.getLong("recordedAtEpochMillis"),
            requestSha256 = json.getString("requestSha256"),
            resultCode = json.getString("resultCode"),
            resultPayload = json.getString("resultPayload")
        )

    private fun InventoryAuthorityEventEntity.asLedgerEvent() = InventoryLedgerEventEntity(
        eventId, merchantId, storeId, productSyncId, productNameSnapshot, skuSnapshot,
        movementType, quantityDelta, resultingStockQuantity, originatingDeviceId,
        authorityDeviceId, authorityEpoch, authoritySequence, idempotencyKey,
        occurredAtEpochMillis, recordedAtEpochMillis, requestSha256, resultCode, resultPayload
    )

    private fun replicaEventMatches(
        left: InventoryAuthorityEventEntity,
        right: InventoryAuthorityEventEntity
    ): Boolean =
        left == right

    private fun sha256Hex(value: String): String =
        MessageDigest.getInstance("SHA-256")
            .digest(value.toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it.toInt() and 0xff) }

    companion object {
        const val MAX_CATCH_UP_PAGE_BYTES = 48 * 1024
        const val MAX_STOCK_SNAPSHOT_PRODUCTS = 500
        const val MAX_STOCK_SNAPSHOT_BYTES = 48 * 1024
        const val STOCK_SNAPSHOT_REFRESH_INTERVAL_MILLIS = 60_000L
    }
}
