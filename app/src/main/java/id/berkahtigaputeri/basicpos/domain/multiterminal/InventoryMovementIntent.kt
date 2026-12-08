package id.berkahtigaputeri.basicpos.domain.multiterminal

enum class StockMovementType {
    SALE,
    PURCHASE_RECEIPT,
    MANUAL_ADJUSTMENT,
    LOSS,
    RETURN_RESTOCK,
    OPENING_BALANCE,
    OWNER_CORRECTION
}

/**
 * Minimal inventory-only intent. Financial and customer details intentionally stay
 * in the originating terminal's Room database and are not replicated in this payload.
 */
data class InventoryMovementIntent(
    val eventId: String,
    val merchantId: MerchantId,
    val storeId: StoreId,
    val productSyncId: String,
    val quantityDelta: Long,
    val movementType: StockMovementType,
    val originatingDeviceId: DeviceId,
    val authorityEpoch: Long,
    val occurredAtEpochMillis: Long,
    val idempotencyKey: String
) {
    init {
        require(eventId.isNotBlank() && eventId.length <= 128) { "Event ID tidak valid." }
        require(productSyncId.isNotBlank() && productSyncId.length <= 128) {
            "Product sync ID tidak valid."
        }
        require(quantityDelta != 0L) { "Perubahan stok tidak boleh nol." }
        require(authorityEpoch >= 1L) { "Authority epoch tidak valid." }
        require(occurredAtEpochMillis > 0L) { "Waktu peristiwa tidak valid." }
        require(idempotencyKey.isNotBlank() && idempotencyKey.length <= 128) {
            "Idempotency key tidak valid."
        }
    }
}

data class CanonicalStockReceipt(
    val eventId: String,
    val authorityDeviceId: DeviceId,
    val authorityEpoch: Long,
    val authoritySequence: Long,
    val resultingStockQuantity: Long
) {
    init {
        require(eventId.isNotBlank())
        require(authorityEpoch >= 1L)
        require(authoritySequence >= 1L)
        require(resultingStockQuantity >= 0L)
    }
}
