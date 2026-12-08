package id.berkahtigaputeri.basicpos.data.multiterminal

import android.util.Base64
import androidx.room.withTransaction
import id.berkahtigaputeri.basicpos.data.local.BerkahPosDatabase
import id.berkahtigaputeri.basicpos.data.local.dao.StockReservationDao
import id.berkahtigaputeri.basicpos.data.local.entity.InventoryLedgerEventEntity
import id.berkahtigaputeri.basicpos.data.local.entity.StockReservationCommandEntity
import id.berkahtigaputeri.basicpos.data.local.entity.StockReservationEntity
import id.berkahtigaputeri.basicpos.data.local.entity.StockReservationItemEntity
import id.berkahtigaputeri.basicpos.domain.model.InventoryCostingCalculator
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.UUID
import org.json.JSONArray
import org.json.JSONObject

data class StockReservationLine(
    val productSyncId: String,
    val quantity: Long
)

data class StockReservationGrant(
    val reservationId: String,
    val reservationToken: String,
    val cartFingerprint: String,
    val expiresAtEpochSeconds: Long
)

sealed interface StockReservationAttempt {
    data class Granted(val grant: StockReservationGrant) : StockReservationAttempt
    data class Rejected(val reason: String) : StockReservationAttempt
    data object Unavailable : StockReservationAttempt
}

/**
 * Owns the authority-side reservation state machine and replica-side durable COMMIT/CANCEL
 * queue. Authority callbacks are invoked from DeviceCommandReplayRepository's Room transaction;
 * the WithinTransaction methods deliberately do not open a second transaction.
 */
class StockReservationRepository(
    private val database: BerkahPosDatabase,
    private val authoritySyncRepository: InventoryAuthoritySyncRepository =
        InventoryAuthoritySyncRepository(database),
    private val dao: StockReservationDao = database.stockReservationDao()
) {
    private val posDao = database.posDao()

    suspend fun prepareWithinTransaction(
        merchantId: String,
        storeId: String,
        authorityDeviceId: String,
        authorityEpoch: Long,
        senderDeviceId: String,
        senderInstallationId: String,
        idempotencyKey: String,
        cartFingerprint: String,
        requestedLines: List<StockReservationLine>,
        trustedNowEpochSeconds: Long,
        nowEpochMillis: Long
    ): DurableCommandResult {
        val lines = canonicalLines(requestedLines)
        require(merchantId.isNotBlank() && storeId.isNotBlank() && authorityDeviceId.isNotBlank())
        require(senderDeviceId.isNotBlank() && senderInstallationId.isNotBlank())
        require(idempotencyKey.matches(Regex("[A-Za-z0-9._:-]{8,128}")))
        require(cartFingerprint.matches(Regex("[A-Fa-f0-9]{64}")))
        require(cartFingerprint.equals(fingerprint(lines), ignoreCase = true))
        require(trustedNowEpochSeconds > 0L && nowEpochMillis >= 0L)
        expirePreparedWithinTransaction(trustedNowEpochSeconds, nowEpochMillis)

        val existing = dao.findByIdempotencyKey(
            merchantId, storeId, senderDeviceId, idempotencyKey
        )
        if (existing != null) {
            if (!existing.cartFingerprint.equals(cartFingerprint, ignoreCase = true) ||
                existing.authorityEpoch != authorityEpoch ||
                existing.senderInstallationId != senderInstallationId
            ) return DurableCommandResult("STOCK_RESERVATION_IDEMPOTENCY_CONFLICT", "")
            return when {
                existing.state == STATE_PREPARED &&
                    existing.expiresAtEpochSeconds > trustedNowEpochSeconds ->
                    DurableCommandResult(
                        RESULT_GRANTED,
                        grantPayload(
                            existing.reservationId,
                            existing.reservationToken,
                            existing.cartFingerprint,
                            existing.expiresAtEpochSeconds
                        )
                    )
                existing.state == STATE_COMMITTED ->
                    DurableCommandResult("STOCK_RESERVATION_ALREADY_COMMITTED", existing.reservationId)
                existing.state == STATE_EXPIRED ->
                    DurableCommandResult("STOCK_RESERVATION_EXPIRED", existing.reservationId)
                existing.state == STATE_CANCELLED ->
                    DurableCommandResult("STOCK_RESERVATION_ALREADY_CANCELLED", existing.reservationId)
                else -> DurableCommandResult("STOCK_RESERVATION_NOT_AVAILABLE", existing.state)
            }
        }

        for (line in lines) {
            val product = posDao.getProductBySyncId(line.productSyncId)
                ?: return DurableCommandResult("STOCK_RESERVATION_PRODUCT_NOT_FOUND", line.productSyncId)
            val reserved = dao.activeReservedQuantity(
                merchantId = merchantId,
                storeId = storeId,
                authorityEpoch = authorityEpoch,
                productSyncId = line.productSyncId,
                nowEpochSeconds = trustedNowEpochSeconds
            )
            val required = Math.addExact(reserved, line.quantity)
            if (product.stockQuantity < required) {
                return DurableCommandResult(
                    "STOCK_RESERVATION_INSUFFICIENT_STOCK",
                    line.productSyncId
                )
            }
        }

        val token = newReservationToken()
        val reservationId = UUID.randomUUID().toString()
        val expiresAt = Math.addExact(trustedNowEpochSeconds, RESERVATION_TTL_SECONDS)
        dao.insertReservation(
            StockReservationEntity(
                reservationId = reservationId,
                merchantId = merchantId,
                storeId = storeId,
                authorityDeviceId = authorityDeviceId,
                authorityEpoch = authorityEpoch,
                senderDeviceId = senderDeviceId,
                senderInstallationId = senderInstallationId,
                idempotencyKey = idempotencyKey,
                cartFingerprint = cartFingerprint.lowercase(),
                reservationToken = token,
                reservationTokenSha256 = sha256Hex(token),
                state = STATE_PREPARED,
                expiresAtEpochSeconds = expiresAt,
                createdAtEpochMillis = nowEpochMillis,
                updatedAtEpochMillis = nowEpochMillis
            )
        )
        dao.insertReservationItems(
            lines.map { StockReservationItemEntity(reservationId, it.productSyncId, it.quantity) }
        )
        return DurableCommandResult(
            RESULT_GRANTED,
            grantPayload(reservationId, token, cartFingerprint, expiresAt)
        )
    }

    suspend fun commitWithinTransaction(
        merchantId: String,
        storeId: String,
        authorityDeviceId: String,
        authorityEpoch: Long,
        senderDeviceId: String,
        senderInstallationId: String,
        reservationId: String,
        reservationToken: String,
        cartFingerprint: String,
        trustedNowEpochSeconds: Long,
        nowEpochMillis: Long
    ): DurableCommandResult {
        val reservation = dao.getReservation(reservationId)
            ?: return DurableCommandResult("STOCK_RESERVATION_NOT_FOUND", reservationId)
        if (!matchesScope(
                reservation, merchantId, storeId, authorityDeviceId, authorityEpoch, senderDeviceId, senderInstallationId
            ) || !reservation.cartFingerprint.equals(cartFingerprint, ignoreCase = true) ||
            !tokenMatches(reservation, reservationToken)
        ) return DurableCommandResult("STOCK_RESERVATION_INVALID_TOKEN_OR_SCOPE", reservationId)

        if (reservation.state == STATE_COMMITTED) {
            return DurableCommandResult("STOCK_RESERVATION_ALREADY_COMMITTED", reservationId)
        }
        if (reservation.state == STATE_CANCELLED) {
            return DurableCommandResult("STOCK_RESERVATION_ALREADY_CANCELLED", reservationId)
        }
        if (reservation.state == STATE_EXPIRED ||
            reservation.expiresAtEpochSeconds <= trustedNowEpochSeconds
        ) {
            dao.transitionPreparedReservation(reservationId, STATE_EXPIRED, nowEpochMillis)
            return DurableCommandResult("STOCK_RESERVATION_EXPIRED", reservationId)
        }
        if (reservation.state != STATE_PREPARED) {
            return DurableCommandResult("STOCK_RESERVATION_NOT_PREPARED", reservation.state)
        }

        val items = dao.reservationItems(reservationId)
        if (items.isEmpty()) {
            dao.transitionPreparedReservation(reservationId, STATE_CANCELLED, nowEpochMillis)
            return DurableCommandResult("STOCK_RESERVATION_INVALIDATED", "EMPTY_RESERVATION")
        }
        // Validate the complete cart before the first stock/ledger write. A missing or
        // unexpectedly depleted later line must never leave an earlier line committed.
        val validatedItems = items.map { item ->
            val product = posDao.getProductBySyncId(item.productSyncId)
                ?: return DurableCommandResult("STOCK_RESERVATION_PRODUCT_NOT_FOUND", item.productSyncId)
            val otherReserved = dao.activeReservedQuantity(
                merchantId = merchantId,
                storeId = storeId,
                authorityEpoch = authorityEpoch,
                productSyncId = item.productSyncId,
                nowEpochSeconds = trustedNowEpochSeconds,
                excludedReservationId = reservationId
            )
            if (product.stockQuantity < Math.addExact(item.quantity, otherReserved)) {
                dao.transitionPreparedReservation(reservationId, STATE_CANCELLED, nowEpochMillis)
                return DurableCommandResult("STOCK_RESERVATION_INVALIDATED", item.productSyncId)
            }
            item to product
        }
        for ((item, product) in validatedItems) {
            val nextQuantity = Math.subtractExact(product.stockQuantity, item.quantity)
            val cost = InventoryCostingCalculator.costOfIssue(
                product.inventoryValueRupiah,
                product.stockQuantity,
                item.quantity
            )
            val nextValue = when {
                cost != null -> Math.subtractExact(product.inventoryValueRupiah!!, cost)
                nextQuantity == 0L -> 0L
                else -> null
            }
            check(posDao.updateProductInventory(product.id, nextQuantity, nextValue) == 1) {
                "STOCK_RESERVATION_PRODUCT_CHANGED"
            }
            val eventId = UUID.randomUUID().toString()
            val event = InventoryLedgerEventEntity(
                eventId = eventId,
                merchantId = merchantId,
                storeId = storeId,
                productSyncId = product.syncId,
                productNameSnapshot = product.name,
                skuSnapshot = product.sku,
                movementType = "SALE",
                quantityDelta = Math.negateExact(item.quantity),
                resultingStockQuantity = nextQuantity,
                originatingDeviceId = senderDeviceId,
                authorityDeviceId = authorityDeviceId,
                authorityEpoch = authorityEpoch,
                authoritySequence = null,
                idempotencyKey = "reservation:${sha256Hex(reservationId + ":" + item.productSyncId)}",
                occurredAtEpochMillis = nowEpochMillis,
                recordedAtEpochMillis = nowEpochMillis
            )
            val appended = authoritySyncRepository.appendAuthorityEventWithinTransaction(event)
            check(appended.decision == AuthorityAppendDecision.APPENDED) {
                "STOCK_RESERVATION_LEDGER_APPEND_CONFLICT"
            }
        }
        check(dao.transitionPreparedReservation(reservationId, STATE_COMMITTED, nowEpochMillis) == 1) {
            "STOCK_RESERVATION_STATE_CHANGED_DURING_COMMIT"
        }
        return DurableCommandResult("STOCK_RESERVATION_COMMITTED", reservationId)
    }

    suspend fun cancelWithinTransaction(
        merchantId: String,
        storeId: String,
        authorityDeviceId: String,
        authorityEpoch: Long,
        senderDeviceId: String,
        senderInstallationId: String,
        reservationId: String,
        reservationToken: String,
        cartFingerprint: String,
        trustedNowEpochSeconds: Long,
        nowEpochMillis: Long
    ): DurableCommandResult {
        val reservation = dao.getReservation(reservationId)
            ?: return DurableCommandResult("STOCK_RESERVATION_NOT_FOUND", reservationId)
        if (!matchesScope(
                reservation, merchantId, storeId, authorityDeviceId, authorityEpoch, senderDeviceId, senderInstallationId
            ) || !reservation.cartFingerprint.equals(cartFingerprint, ignoreCase = true) ||
            !tokenMatches(reservation, reservationToken)
        ) return DurableCommandResult("STOCK_RESERVATION_INVALID_TOKEN_OR_SCOPE", reservationId)

        return when (reservation.state) {
            STATE_COMMITTED -> DurableCommandResult("STOCK_RESERVATION_ALREADY_COMMITTED", reservationId)
            STATE_CANCELLED -> DurableCommandResult("STOCK_RESERVATION_ALREADY_CANCELLED", reservationId)
            STATE_EXPIRED -> DurableCommandResult("STOCK_RESERVATION_EXPIRED", reservationId)
            STATE_PREPARED -> {
                if (reservation.expiresAtEpochSeconds <= trustedNowEpochSeconds) {
                    dao.transitionPreparedReservation(reservationId, STATE_EXPIRED, nowEpochMillis)
                    DurableCommandResult("STOCK_RESERVATION_EXPIRED", reservationId)
                } else {
                    check(dao.transitionPreparedReservation(reservationId, STATE_CANCELLED, nowEpochMillis) == 1) {
                        "STOCK_RESERVATION_STATE_CHANGED_DURING_CANCEL"
                    }
                    DurableCommandResult("STOCK_RESERVATION_CANCELLED", reservationId)
                }
            }
            else -> DurableCommandResult("STOCK_RESERVATION_NOT_PREPARED", reservation.state)
        }
    }

    /** Must be called inside the authority's local checkout Room transaction. */
    suspend fun requireAvailableForAuthoritySale(
        merchantId: String,
        storeId: String,
        authorityEpoch: Long,
        productSyncId: String,
        currentStockQuantity: Long,
        requestedQuantity: Long,
        trustedNowEpochSeconds: Long,
        nowEpochMillis: Long
    ) {
        expirePreparedWithinTransaction(trustedNowEpochSeconds, nowEpochMillis)
        val reserved = dao.activeReservedQuantity(
            merchantId = merchantId,
            storeId = storeId,
            authorityEpoch = authorityEpoch,
            productSyncId = productSyncId,
            nowEpochSeconds = trustedNowEpochSeconds
        )
        check(currentStockQuantity >= Math.addExact(reserved, requestedQuantity)) {
            "Stok $productSyncId sedang direservasi oleh terminal kasir lain."
        }
    }

    suspend fun expirePreparedReservations(trustedNowEpochSeconds: Long, nowEpochMillis: Long): Int =
        database.withTransaction {
            expirePreparedWithinTransaction(trustedNowEpochSeconds, nowEpochMillis)
        }

    suspend fun persistClientGrant(
        merchantId: String,
        storeId: String,
        authorityDeviceId: String,
        authorityEpoch: Long,
        senderDeviceId: String,
        senderInstallationId: String,
        grant: StockReservationGrant,
        nowEpochMillis: Long
    ) = database.withTransaction {
        require(grant.reservationId.isNotBlank() && grant.reservationToken.isNotBlank())
        dao.putClientCommand(
            StockReservationCommandEntity(
                reservationId = grant.reservationId,
                merchantId = merchantId,
                storeId = storeId,
                authorityDeviceId = authorityDeviceId,
                authorityEpoch = authorityEpoch,
                senderDeviceId = senderDeviceId,
                senderInstallationId = senderInstallationId,
                cartFingerprint = grant.cartFingerprint,
                reservationToken = grant.reservationToken,
                expiresAtEpochSeconds = grant.expiresAtEpochSeconds,
                state = CLIENT_PREPARED,
                attemptCount = 0,
                nextAttemptAtEpochMillis = nowEpochMillis,
                lastFailureCode = null,
                createdAtEpochMillis = nowEpochMillis
            )
        )
    }

    suspend fun markClientCommitPending(reservationId: String, nowEpochMillis: Long): Boolean =
        dao.markClientCommand(reservationId, CLIENT_COMMIT_PENDING, nowEpochMillis) == 1

    suspend fun markClientCancelPending(reservationId: String, nowEpochMillis: Long): Boolean =
        dao.markClientCommand(reservationId, CLIENT_CANCEL_PENDING, nowEpochMillis) == 1

    suspend fun cancelAbandonedClientGrants(nowEpochMillis: Long): Int =
        dao.cancelAbandonedClientCommands(nowEpochMillis)

    suspend fun getClientCommand(reservationId: String) = dao.getClientCommand(reservationId)

    suspend fun dueClientCommands(nowEpochMillis: Long, limit: Int = CLIENT_BATCH_SIZE) =
        dao.dueClientCommands(nowEpochMillis, limit.coerceIn(1, CLIENT_BATCH_SIZE))

    suspend fun completeClientCommand(reservationId: String): Boolean =
        dao.deleteClientCommand(reservationId) == 1

    suspend fun markClientCommandExpired(
        reservationId: String,
        failureCode: String = "RESERVATION_EXPIRED"
    ): Boolean {
        require(failureCode.matches(Regex("[A-Z0-9_]{1,64}")))
        return dao.markClientCommandExpired(reservationId, failureCode) == 1
    }

    suspend fun scheduleClientRetry(
        row: StockReservationCommandEntity,
        nowEpochMillis: Long,
        failureCode: String
    ): Boolean {
        require(failureCode.matches(Regex("[A-Z0-9_]{1,64}")))
        val exponent = row.attemptCount.coerceAtMost(16)
        val delay = (CLIENT_BASE_BACKOFF_MILLIS * (1L shl exponent))
            .coerceAtMost(CLIENT_MAX_BACKOFF_MILLIS)
        return dao.scheduleClientRetry(
            row.reservationId,
            row.state,
            row.attemptCount,
            Math.addExact(nowEpochMillis, delay),
            failureCode
        ) == 1
    }

    suspend fun pendingClientCommandCount(): Long = dao.pendingClientCommandCount()

    private suspend fun expirePreparedWithinTransaction(
        trustedNowEpochSeconds: Long,
        nowEpochMillis: Long
    ): Int {
        require(trustedNowEpochSeconds > 0L && nowEpochMillis >= 0L)
        return dao.expirePreparedReservations(trustedNowEpochSeconds, nowEpochMillis)
    }

    private fun matchesScope(
        row: StockReservationEntity,
        merchantId: String,
        storeId: String,
        authorityDeviceId: String,
        authorityEpoch: Long,
        senderDeviceId: String,
        senderInstallationId: String
    ): Boolean =
        row.merchantId == merchantId &&
            row.storeId == storeId &&
            row.authorityDeviceId == authorityDeviceId &&
            row.authorityEpoch == authorityEpoch &&
            row.senderDeviceId == senderDeviceId &&
            row.senderInstallationId == senderInstallationId

    private fun tokenMatches(row: StockReservationEntity, token: String): Boolean {
        if (token.isBlank()) return false
        val supplied = sha256Hex(token)
        return MessageDigest.isEqual(
            row.reservationTokenSha256.toByteArray(Charsets.US_ASCII),
            supplied.toByteArray(Charsets.US_ASCII)
        )
    }

    private fun canonicalLines(lines: List<StockReservationLine>): List<StockReservationLine> {
        require(lines.isNotEmpty() && lines.size <= MAX_RESERVATION_LINES)
        val aggregated = linkedMapOf<String, Long>()
        for (line in lines) {
            require(line.productSyncId.isNotBlank() && line.productSyncId.length <= 128)
            require(line.quantity > 0L)
            aggregated[line.productSyncId] = Math.addExact(aggregated[line.productSyncId] ?: 0L, line.quantity)
        }
        return aggregated.entries
            .sortedBy { it.key }
            .map { StockReservationLine(it.key, it.value) }
    }

    companion object {
        const val STATE_PREPARED = "PREPARED"
        const val STATE_COMMITTED = "COMMITTED"
        const val STATE_CANCELLED = "CANCELLED"
        const val STATE_EXPIRED = "EXPIRED"
        const val CLIENT_PREPARED = "PREPARED"
        const val CLIENT_COMMIT_PENDING = "COMMIT_PENDING"
        const val CLIENT_CANCEL_PENDING = "CANCEL_PENDING"
        const val CLIENT_EXPIRED_UNRESOLVED = "EXPIRED_UNRESOLVED"
        const val RESULT_GRANTED = "STOCK_RESERVATION_GRANTED"
        const val RESERVATION_TTL_SECONDS = 90L
        const val MAX_RESERVATION_LINES = 32
        const val CLIENT_BATCH_SIZE = 16
        private const val CLIENT_BASE_BACKOFF_MILLIS = 1_000L
        private const val CLIENT_MAX_BACKOFF_MILLIS = 60_000L
        private val random = SecureRandom()

        fun fingerprint(lines: List<StockReservationLine>): String {
            val canonical = JSONArray().apply {
                lines.sortedBy { it.productSyncId }.forEach { line ->
                    put(
                        JSONObject()
                            .put("productSyncId", line.productSyncId)
                            .put("quantity", line.quantity)
                    )
                }
            }.toString()
            return sha256Hex(canonical)
        }

        fun grantPayload(
            reservationId: String,
            token: String,
            cartFingerprint: String,
            expiresAtEpochSeconds: Long
        ): String = JSONObject()
            .put("reservationId", reservationId)
            .put("reservationToken", token)
            .put("cartFingerprint", cartFingerprint)
            .put("expiresAtEpochSeconds", expiresAtEpochSeconds)
            .toString()

        private fun newReservationToken(): String {
            val bytes = ByteArray(32)
            random.nextBytes(bytes)
            return Base64.encodeToString(
                bytes,
                Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING
            )
        }

        private fun sha256Hex(value: String): String =
            MessageDigest.getInstance("SHA-256")
                .digest(value.toByteArray(Charsets.UTF_8))
                .joinToString("") { "%02x".format(it.toInt() and 0xff) }
    }
}
