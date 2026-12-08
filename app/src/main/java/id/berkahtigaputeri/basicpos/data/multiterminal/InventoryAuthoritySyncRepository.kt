package id.berkahtigaputeri.basicpos.data.multiterminal

import androidx.room.withTransaction
import id.berkahtigaputeri.basicpos.data.local.BerkahPosDatabase
import id.berkahtigaputeri.basicpos.data.local.entity.InventoryAuthorityEventEntity
import id.berkahtigaputeri.basicpos.data.local.entity.InventoryAuthoritySequenceEntity
import id.berkahtigaputeri.basicpos.data.local.entity.InventoryLedgerEventEntity
import id.berkahtigaputeri.basicpos.data.local.entity.InventoryReplicaSyncStateEntity
import java.security.MessageDigest
import org.json.JSONArray
import org.json.JSONObject

enum class AuthorityAppendDecision { APPENDED, DUPLICATE, IDEMPOTENCY_CONFLICT }

data class AuthorityAppendResult(
    val decision: AuthorityAppendDecision,
    val event: InventoryLedgerEventEntity
)

enum class InventoryCatchUpDecision { APPLIED, NO_CHANGES, GAP, CONFLICT, WRONG_EPOCH, INVALID }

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

    /** A signed page carries the authority epoch, high-water sequence and SHA-256 checksum. */
    suspend fun createSignedPage(
        merchantId: String,
        storeId: String,
        authorityDeviceId: String,
        authorityEpoch: Long,
        afterSequence: Long,
        requestedPageSize: Int
    ): SignedInventoryLedgerPage {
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
        val hash = sha256Hex(payload)
        return SignedInventoryLedgerPage(payload, hash, highWater, events.lastOrNull()?.authoritySequence?.let { it < highWater } ?: false)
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
        if (!sha256Hex(payloadJson).equals(payloadSha256, ignoreCase = true)) {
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
        val cursor = syncDao.getReplicaSyncState(
            merchantId, storeId, authorityDeviceId, expectedAuthorityEpoch
        )?.lastAppliedAuthoritySequence ?: 0L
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
        for (event in events) {
            if (event.authorityDeviceId != authorityDeviceId ||
                event.merchantId != merchantId || event.storeId != storeId ||
                event.authorityEpoch != epoch ||
                !InventoryLedgerFingerprint.sha256(event.asLedgerEvent()).equals(event.requestSha256, true)
            ) return@withTransaction InventoryCatchUpResult(
                InventoryCatchUpDecision.INVALID, cursor, highWater, false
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
        val last = events.lastOrNull()?.authoritySequence ?: cursor
        syncDao.putReplicaSyncState(
            InventoryReplicaSyncStateEntity(
                merchantId, storeId, authorityDeviceId, epoch, last, payloadSha256, nowEpochMillis
            )
        )
        InventoryCatchUpResult(
            if (events.isEmpty()) InventoryCatchUpDecision.NO_CHANGES else InventoryCatchUpDecision.APPLIED,
            last, highWater, last < highWater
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
}
