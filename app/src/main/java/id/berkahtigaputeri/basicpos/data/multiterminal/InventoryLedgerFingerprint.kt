package id.berkahtigaputeri.basicpos.data.multiterminal

import id.berkahtigaputeri.basicpos.data.local.entity.InventoryLedgerEventEntity
import java.security.MessageDigest

/** Stable SHA-256 over immutable request fields. Sequence, resulting balance and local record time are outcomes. */
object InventoryLedgerFingerprint {
    fun sha256(event: InventoryLedgerEventEntity): String {
        val fields = listOf(
            event.eventId,
            event.merchantId,
            event.storeId,
            event.productSyncId,
            event.productNameSnapshot,
            event.skuSnapshot,
            event.movementType,
            event.quantityDelta.toString(),
            event.originatingDeviceId,
            event.authorityDeviceId,
            event.authorityEpoch?.toString(),
            event.occurredAtEpochMillis.toString(),
            event.idempotencyKey
        )
        val canonical = buildString {
            fields.forEach { value ->
                if (value == null) {
                    append("-1:")
                } else {
                    append(value.length).append(':').append(value)
                }
                append('|')
            }
        }
        return MessageDigest.getInstance("SHA-256")
            .digest(canonical.toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it.toInt() and 0xff) }
    }
}
