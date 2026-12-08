package id.berkahtigaputeri.basicpos.data.multiterminal

import androidx.room.withTransaction
import id.berkahtigaputeri.basicpos.data.local.BerkahPosDatabase
import id.berkahtigaputeri.basicpos.data.local.entity.InventoryCatalogChangeRequestEntity
import id.berkahtigaputeri.basicpos.data.local.entity.ProductEntity
import id.berkahtigaputeri.basicpos.data.local.entity.InventoryLedgerEventEntity
import id.berkahtigaputeri.basicpos.domain.model.ProductCatalogChangeRequest
import id.berkahtigaputeri.basicpos.domain.multiterminal.TerminalRole
import id.berkahtigaputeri.basicpos.data.multiterminal.AuthorityAppendDecision
import java.security.MessageDigest
import java.util.UUID
import kotlinx.coroutines.flow.map
import org.json.JSONObject

data class ProductCatalogChangeDraft(
    val productSyncId: String,
    val operation: String,
    val productName: String,
    val sku: String?,
    val barcode: String?
)

enum class CatalogChangeReviewDecision { APPROVED, REJECTED, BARCODE_CONFLICT, SKU_CONFLICT, PRODUCT_NOT_FOUND, PRODUCT_ALREADY_EXISTS, PRODUCT_STOCK_NOT_ZERO, INVALID_SCOPE }

class ProductCatalogChangeRepository(private val database: BerkahPosDatabase) {
    private val syncDao = database.inventoryAuthoritySyncDao()
    private val posDao = database.posDao()
    private val inventorySyncRepository = InventoryAuthoritySyncRepository(database)

    suspend fun createReplicaRequest(
        identity: LocalTransportIdentity,
        draft: ProductCatalogChangeDraft,
        nowEpochMillis: Long
    ): InventoryCatalogChangeRequestEntity {
        require(identity.role == TerminalRole.POS_REPLICA.name)
        require(identity.canSubmitStockCommands)
        val authorityId = identity.trustSnapshot.authorityDeviceId
            ?.takeIf(String::isNotBlank) ?: throw SecurityException("INVENTORY_AUTHORITY_UNAVAILABLE")
        val requestId = UUID.randomUUID().toString()
        val operation = draft.operation.uppercase()
        require(operation in OPERATIONS)
        require(draft.productSyncId.isNotBlank() && draft.productSyncId.length <= 128)
        require(draft.productName.isNotBlank() && draft.productName.length <= 256)
        require((draft.sku?.length ?: 0) <= 128)
        require((draft.barcode?.length ?: 0) <= 128)
        val idempotencyKey = "catalog-change:$requestId"
        val payload = payloadJson(
            requestId = requestId,
            productSyncId = draft.productSyncId,
            operation = operation,
            productName = draft.productName.trim(),
            sku = draft.sku?.trim()?.takeIf(String::isNotEmpty),
            barcode = draft.barcode?.trim()?.takeIf(String::isNotEmpty),
            idempotencyKey = idempotencyKey
        )
        val row = InventoryCatalogChangeRequestEntity(
            requestId = requestId,
            merchantId = identity.merchantId,
            storeId = identity.storeId,
            authorityDeviceId = authorityId,
            authorityEpoch = identity.trustSnapshot.authorityEpoch,
            requestingDeviceId = identity.deviceId,
            requestingInstallationId = identity.installationId,
            productSyncId = draft.productSyncId,
            operation = operation,
            productName = draft.productName.trim(),
            sku = draft.sku?.trim()?.takeIf(String::isNotEmpty),
            barcode = draft.barcode?.trim()?.takeIf(String::isNotEmpty),
            idempotencyKey = idempotencyKey,
            requestSha256 = sha256Hex(payload),
            state = STATE_QUEUED,
            lastFailureCode = null,
            createdAtEpochMillis = nowEpochMillis,
            reviewedAtEpochMillis = null
        )
        database.withTransaction {
            check(syncDao.insertCatalogChangeRequest(row) != -1L) {
                "CATALOG_CHANGE_REQUEST_ID_COLLISION"
            }
        }
        return row
    }

    fun requestPayload(row: InventoryCatalogChangeRequestEntity): String =
        payloadJson(
            requestId = row.requestId,
            productSyncId = row.productSyncId,
            operation = row.operation,
            productName = row.productName,
            sku = row.sku,
            barcode = row.barcode,
            idempotencyKey = row.idempotencyKey
        )

    suspend fun getRequest(requestId: String): InventoryCatalogChangeRequestEntity? =
        syncDao.getCatalogChangeRequest(requestId)

    suspend fun queuedReplicaRequests(
        identity: LocalTransportIdentity,
        limit: Int
    ): List<InventoryCatalogChangeRequestEntity> {
        val authorityId = identity.trustSnapshot.authorityDeviceId ?: return emptyList()
        if (identity.role != TerminalRole.POS_REPLICA.name) return emptyList()
        return syncDao.queuedReplicaCatalogChangeRequests(
            identity.merchantId,
            identity.storeId,
            authorityId,
            identity.trustSnapshot.authorityEpoch,
            identity.deviceId,
            limit.coerceIn(1, 50)
        )
    }

    suspend fun markReplicaRequestState(
        requestId: String,
        state: String,
        failureCode: String? = null,
        nowEpochMillis: Long = System.currentTimeMillis()
    ) {
        require(state in setOf(STATE_QUEUED, STATE_SUBMITTED, STATE_PENDING, STATE_APPROVED, STATE_REJECTED, STATE_CONFLICT))
        syncDao.updateCatalogChangeState(
            requestId, state, failureCode,
            if (state in TERMINAL_STATES) nowEpochMillis else null
        )
    }

    /** Called only after the coordinator has authenticated the sender against the signed roster. */
    suspend fun acceptRequestWithinTransaction(
        identity: LocalTransportIdentity,
        senderDeviceId: String,
        senderInstallationId: String,
        payloadJson: String,
        nowEpochMillis: Long
    ): String {
        require(identity.role == TerminalRole.INVENTORY_AUTHORITY.name)
        require(identity.deviceId == identity.trustSnapshot.authorityDeviceId)
        val json = JSONObject(payloadJson)
        val requestId = json.getString("requestId")
        val productSyncId = json.getString("productSyncId")
        val operation = json.getString("operation")
        val productName = json.getString("productName")
        val sku = if (json.isNull("sku")) null else json.getString("sku")
        val barcode = if (json.isNull("barcode")) null else json.getString("barcode")
        val idempotencyKey = json.getString("idempotencyKey")
        require(requestId.matches(UUID_PATTERN))
        require(productSyncId.isNotBlank() && productSyncId.length <= 128)
        require(operation in OPERATIONS)
        require(productName.isNotBlank() && productName.length <= 256)
        require((sku?.length ?: 0) <= 128 && (barcode?.length ?: 0) <= 128)
        require(idempotencyKey == "catalog-change:$requestId")
        val requestHash = sha256Hex(payloadJson)
        val existing = syncDao.findCatalogChangeByIdempotency(
            identity.merchantId, identity.storeId, senderDeviceId, idempotencyKey
        )
        if (existing != null) {
            return if (existing.requestSha256.equals(requestHash, ignoreCase = true)) {
                existing.state
            } else {
                STATE_CONFLICT
            }
        }
        val row = InventoryCatalogChangeRequestEntity(
            requestId = requestId,
            merchantId = identity.merchantId,
            storeId = identity.storeId,
            authorityDeviceId = identity.deviceId,
            authorityEpoch = identity.trustSnapshot.authorityEpoch,
            requestingDeviceId = senderDeviceId,
            requestingInstallationId = senderInstallationId,
            productSyncId = productSyncId,
            operation = operation,
            productName = productName,
            sku = sku,
            barcode = barcode,
            idempotencyKey = idempotencyKey,
            requestSha256 = requestHash,
            state = STATE_PENDING,
            lastFailureCode = null,
            createdAtEpochMillis = nowEpochMillis,
            reviewedAtEpochMillis = null
        )
        val inserted = syncDao.insertCatalogChangeRequest(row)
        if (inserted == -1L) {
            val duplicate = syncDao.getCatalogChangeRequest(requestId)
                ?: throw IllegalStateException("CATALOG_CHANGE_REQUEST_INSERT_CONFLICT")
            require(duplicate.requestSha256.equals(requestHash, ignoreCase = true)) {
                "CATALOG_CHANGE_REQUEST_ID_CONFLICT"
            }
            return duplicate.state
        }
        return STATE_PENDING
    }

    fun observePendingRequests(identity: LocalTransportIdentity) =
        syncDao.observePendingCatalogChangeRequests(
            identity.merchantId,
            identity.storeId,
            identity.deviceId,
            identity.trustSnapshot.authorityEpoch
        ).map { rows -> rows.map(::toDomain) }

    suspend fun approve(identity: LocalTransportIdentity, requestId: String): CatalogChangeReviewDecision =
        database.withTransaction {
            val row = syncDao.getCatalogChangeRequest(requestId)
                ?: return@withTransaction CatalogChangeReviewDecision.PRODUCT_NOT_FOUND
            if (!isAuthorityScope(identity, row) || row.state != STATE_PENDING) {
                return@withTransaction CatalogChangeReviewDecision.INVALID_SCOPE
            }
            val existing = posDao.getProductBySyncId(row.productSyncId)
            when (row.operation) {
                OP_CREATE -> {
                    if (existing != null) return@withTransaction finishConflict(
                        row, STATE_CONFLICT, "PRODUCT_ALREADY_EXISTS",
                        CatalogChangeReviewDecision.PRODUCT_ALREADY_EXISTS
                    )
                    val conflict = uniquenessConflict(row)
                    if (conflict != null) return@withTransaction finishConflict(
                        row, STATE_CONFLICT, conflict.first, conflict.second
                    )
                    posDao.upsertProductWithUniqueIdentifiers(
                        ProductEntity(
                            syncId = row.productSyncId,
                            name = row.productName,
                            sku = row.sku,
                            barcode = row.barcode,
                            priceRupiah = 0L,
                            stockQuantity = 0L,
                            categoryId = null,
                            updatedAtEpochMillis = System.currentTimeMillis(),
                            inventoryValueRupiah = 0L
                        )
                    )
                    val created = posDao.getProductBySyncId(row.productSyncId)
                        ?: throw IllegalStateException("CATALOG_PRODUCT_CREATE_FAILED")
                    appendCatalogMovement(identity, created, "OPENING_BALANCE", 0L, 0L)
                }
                OP_UPDATE -> {
                    val product = existing ?: return@withTransaction finishConflict(
                        row, STATE_CONFLICT, "PRODUCT_NOT_FOUND",
                        CatalogChangeReviewDecision.PRODUCT_NOT_FOUND
                    )
                    val conflict = uniquenessConflict(row)
                    if (conflict != null) return@withTransaction finishConflict(
                        row, STATE_CONFLICT, conflict.first, conflict.second
                    )
                    posDao.upsertProductWithUniqueIdentifiers(
                        product.copy(
                            name = row.productName,
                            sku = row.sku,
                            barcode = row.barcode,
                            updatedAtEpochMillis = System.currentTimeMillis()
                        )
                    )
                    val updated = posDao.getProductBySyncId(row.productSyncId)
                        ?: throw IllegalStateException("CATALOG_PRODUCT_UPDATE_FAILED")
                    appendCatalogMovement(
                        identity, updated, "OPENING_BALANCE", 0L, updated.stockQuantity
                    )
                }
                OP_DELETE -> {
                    val product = existing ?: return@withTransaction finishConflict(
                        row, STATE_CONFLICT, "PRODUCT_NOT_FOUND",
                        CatalogChangeReviewDecision.PRODUCT_NOT_FOUND
                    )
                    appendCatalogMovement(
                        identity, product, "PRODUCT_TOMBSTONE", 0L, product.stockQuantity
                    )
                    posDao.deleteProduct(product)
                }
                else -> return@withTransaction CatalogChangeReviewDecision.INVALID_SCOPE
            }
            syncDao.updateCatalogChangeState(
                requestId, STATE_APPROVED, null, System.currentTimeMillis()
            )
            CatalogChangeReviewDecision.APPROVED
        }

    suspend fun reject(identity: LocalTransportIdentity, requestId: String): CatalogChangeReviewDecision =
        database.withTransaction {
            val row = syncDao.getCatalogChangeRequest(requestId)
                ?: return@withTransaction CatalogChangeReviewDecision.PRODUCT_NOT_FOUND
            if (!isAuthorityScope(identity, row) || row.state != STATE_PENDING) {
                return@withTransaction CatalogChangeReviewDecision.INVALID_SCOPE
            }
            syncDao.updateCatalogChangeState(
                requestId, STATE_REJECTED, "AUTHORITY_REJECTED", System.currentTimeMillis()
            )
            CatalogChangeReviewDecision.REJECTED
        }

    suspend fun applyCompletedResultsWithinTransaction(
        merchantId: String,
        storeId: String,
        requestingDeviceId: String,
        results: List<Pair<String, Pair<String, String?>>>
    ) {
        results.forEach { (requestId, result) ->
            val state = result.first
            val code = result.second
            if (state in TERMINAL_STATES) {
                syncDao.updateCatalogChangeState(
                    requestId, state, code, System.currentTimeMillis()
                )
            }
        }
    }

    private suspend fun appendCatalogMovement(
        identity: LocalTransportIdentity,
        product: ProductEntity,
        movementType: String,
        quantityDelta: Long,
        resultingStockQuantity: Long
    ) {
        val eventId = UUID.randomUUID().toString()
        val event = InventoryLedgerEventEntity(
            eventId = eventId,
            merchantId = identity.merchantId,
            storeId = identity.storeId,
            productSyncId = product.syncId,
            productNameSnapshot = product.name,
            skuSnapshot = product.sku,
            movementType = movementType,
            quantityDelta = quantityDelta,
            resultingStockQuantity = resultingStockQuantity,
            originatingDeviceId = identity.deviceId,
            authorityDeviceId = identity.deviceId,
            authorityEpoch = identity.trustSnapshot.authorityEpoch,
            authoritySequence = null,
            idempotencyKey = "catalog-event:$eventId",
            occurredAtEpochMillis = System.currentTimeMillis(),
            recordedAtEpochMillis = System.currentTimeMillis()
        )
        val appended = inventorySyncRepository.appendAuthorityEventWithinTransaction(event)
        check(appended.decision != AuthorityAppendDecision.IDEMPOTENCY_CONFLICT) {
            "CATALOG_EVENT_IDEMPOTENCY_CONFLICT"
        }
    }

    private suspend fun uniquenessConflict(
        row: InventoryCatalogChangeRequestEntity
    ): Pair<String, CatalogChangeReviewDecision>? {
        val skuConflict = row.sku?.takeIf(String::isNotBlank)?.let {
            syncDao.countProductsWithSkuConflict(it, row.productSyncId) > 0
        } ?: false
        if (skuConflict) return "SKU_CONFLICT" to CatalogChangeReviewDecision.SKU_CONFLICT
        val barcodeConflict = row.barcode?.takeIf(String::isNotBlank)?.let {
            syncDao.countProductsWithBarcodeConflict(it, row.productSyncId) > 0
        } ?: false
        if (barcodeConflict) return "BARCODE_CONFLICT" to CatalogChangeReviewDecision.BARCODE_CONFLICT
        return null
    }

    private suspend fun finishConflict(
        row: InventoryCatalogChangeRequestEntity,
        state: String,
        failureCode: String,
        decision: CatalogChangeReviewDecision
    ): CatalogChangeReviewDecision {
        syncDao.updateCatalogChangeState(
            row.requestId, state, failureCode, System.currentTimeMillis()
        )
        return decision
    }

    private fun isAuthorityScope(
        identity: LocalTransportIdentity,
        row: InventoryCatalogChangeRequestEntity
    ): Boolean =
        identity.role == TerminalRole.INVENTORY_AUTHORITY.name &&
            identity.deviceId == identity.trustSnapshot.authorityDeviceId &&
            row.merchantId == identity.merchantId &&
            row.storeId == identity.storeId &&
            row.authorityDeviceId == identity.deviceId &&
            row.authorityEpoch == identity.trustSnapshot.authorityEpoch

    private fun toDomain(row: InventoryCatalogChangeRequestEntity) = ProductCatalogChangeRequest(
        requestId = row.requestId,
        productSyncId = row.productSyncId,
        operation = row.operation,
        productName = row.productName,
        sku = row.sku,
        barcode = row.barcode,
        requestingDeviceId = row.requestingDeviceId,
        state = row.state,
        lastFailureCode = row.lastFailureCode,
        createdAtEpochMillis = row.createdAtEpochMillis
    )

    private fun payloadJson(
        requestId: String,
        productSyncId: String,
        operation: String,
        productName: String,
        sku: String?,
        barcode: String?,
        idempotencyKey: String
    ): String = JSONObject()
        .put("schemaVersion", 1)
        .put("requestId", requestId)
        .put("productSyncId", productSyncId)
        .put("operation", operation)
        .put("productName", productName)
        .put("sku", sku ?: JSONObject.NULL)
        .put("barcode", barcode ?: JSONObject.NULL)
        .put("idempotencyKey", idempotencyKey)
        .toString()

    private fun sha256Hex(value: String): String =
        MessageDigest.getInstance("SHA-256")
            .digest(value.toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it.toInt() and 0xff) }

    companion object {
        const val STATE_QUEUED = "QUEUED"
        const val STATE_SUBMITTED = "SUBMITTED"
        const val STATE_PENDING = "PENDING"
        const val STATE_APPROVED = "APPROVED"
        const val STATE_REJECTED = "REJECTED"
        const val STATE_CONFLICT = "CONFLICT"
        const val OP_CREATE = "CREATE"
        const val OP_UPDATE = "UPDATE"
        const val OP_DELETE = "DELETE"
        private val OPERATIONS = setOf(OP_CREATE, OP_UPDATE, OP_DELETE)
        private val TERMINAL_STATES = setOf(STATE_APPROVED, STATE_REJECTED, STATE_CONFLICT)
        private val UUID_PATTERN = Regex("[A-Fa-f0-9-]{36}")
    }
}
