package id.berkahtigaputeri.basicpos.data.multiterminal

import androidx.room.withTransaction
import id.berkahtigaputeri.basicpos.data.local.BerkahPosDatabase
import id.berkahtigaputeri.basicpos.data.local.entity.InventoryEventOutboxEntity

/**
 * Durable claims, ACKs and bounded retries for local-LAN inventory event delivery.
 * Expired IN_FLIGHT leases become claimable after process death/reboot.
 */
class InventoryOutboxRepository(private val database: BerkahPosDatabase) {
    private val dao = database.inventoryEventOutboxDao()

    suspend fun claimDueBatch(nowEpochMillis: Long, limit: Int = DEFAULT_BATCH_SIZE): List<InventoryEventOutboxEntity> =
        database.withTransaction {
            require(nowEpochMillis >= 0L && limit in 1..MAX_BATCH_SIZE)
            dao.due(nowEpochMillis, limit).mapNotNull { candidate ->
                val leaseUntil = Math.addExact(nowEpochMillis, InventoryEventOutboxEntity.DELIVERY_LEASE_MILLIS)
                if (dao.claim(candidate.outboxId, nowEpochMillis, leaseUntil) == 1) dao.get(candidate.outboxId) else null
            }
        }

    /** Refreshes only expiry; message ID, sequence, nonce and payload remain unchanged. */
    suspend fun renewExpiredEnvelope(outboxId: String, trustedNowEpochSeconds: Long): InventoryEventOutboxEntity? =
        database.withTransaction {
            require(trustedNowEpochSeconds > 0L)
            val current = dao.get(outboxId) ?: return@withTransaction null
            if (current.state != InventoryEventOutboxEntity.STATE_IN_FLIGHT) return@withTransaction null
            if (current.expiresAtEpochSeconds > trustedNowEpochSeconds) return@withTransaction current
            if (dao.renewExpiry(outboxId, Math.addExact(trustedNowEpochSeconds, MAX_MESSAGE_VALIDITY_SECONDS)) != 1) {
                return@withTransaction null
            }
            dao.get(outboxId)
        }

    suspend fun scheduleRetry(event: InventoryEventOutboxEntity, nowEpochMillis: Long, failureCode: String): Boolean {
        require(nowEpochMillis >= 0L && failureCode.matches(Regex("[A-Z0-9_]{1,64}")))
        val nextAttemptAt = Math.addExact(nowEpochMillis, backoffMillis(event.attemptCount))
        return dao.scheduleRetry(event.outboxId, event.attemptCount, nextAttemptAt, failureCode) == 1
    }

    suspend fun acknowledge(event: InventoryEventOutboxEntity, nowEpochMillis: Long, resultCode: String, resultPayload: String): Boolean {
        require(nowEpochMillis >= 0L && resultCode.length in 1..64)
        require(resultPayload.toByteArray(Charsets.UTF_8).size <= MAX_ACK_RESULT_BYTES)
        return dao.acknowledge(event.outboxId, event.attemptCount, nowEpochMillis, resultCode, resultPayload) == 1
    }

    suspend fun pendingCount(): Long = dao.pendingCount()
    suspend fun totalCount(): Long = dao.totalCount()

    companion object {
        const val DEFAULT_BATCH_SIZE = 16
        const val MAX_BATCH_SIZE = 64
        const val MAX_MESSAGE_VALIDITY_SECONDS = 120L
        const val MAX_ACK_RESULT_BYTES = 1024

        fun backoffMillis(attemptCount: Int): Long {
            require(attemptCount >= 1)
            val exponent = (attemptCount - 1).coerceAtMost(30)
            return (InventoryEventOutboxEntity.BASE_BACKOFF_MILLIS * (1L shl exponent))
                .coerceAtMost(InventoryEventOutboxEntity.MAX_BACKOFF_MILLIS)
        }
    }
}
