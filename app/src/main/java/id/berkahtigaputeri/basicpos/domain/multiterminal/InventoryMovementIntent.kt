package id.berkahtigaputeri.basicpos.domain.multiterminal

enum class StockMovementType {
    SALE,
    PURCHASE_RECEIPT,
    MANUAL_ADJUSTMENT,
    LOSS,
    RETURN_RESTOCK,
    OPENING_BALANCE,
    OWNER_CORRECTION,
    PRODUCT_TOMBSTONE
}

/**
 * Inventory-only intent. Financial, customer and transaction details remain in the
 * originating installation's local Room database and are not replicated in this payload.
 */
data class InventoryMovementIntent(
    val eventId: EventId,
    val merchantId: MerchantId,
    val storeId: StoreId,
    val productSyncId: String,
    val quantityDelta: Long,
    val movementType: StockMovementType,
    val originatingDeviceId: DeviceId,
    val authorityEpoch: AuthorityEpoch,
    val occurredAtEpochMillis: Long,
    val idempotencyKey: RequestId
) {
    init {
        require(productSyncId.isNotBlank() && productSyncId.length <= 128) {
            "Product sync ID tidak valid."
        }
        require(quantityDelta != 0L || movementType in setOf(StockMovementType.OPENING_BALANCE, StockMovementType.PRODUCT_TOMBSTONE)) {
            "Perubahan stok tidak boleh nol kecuali event saldo awal."
        }
        require(occurredAtEpochMillis > 0L) { "Waktu peristiwa tidak valid." }
    }
}

data class CanonicalStockReceipt(
    val eventId: EventId,
    val authorityDeviceId: DeviceId,
    val authorityEpoch: AuthorityEpoch,
    val authoritySequence: Long,
    val resultingStockQuantity: Long
) {
    init {
        require(authoritySequence >= 1L)
        require(resultingStockQuantity >= 0L)
    }
}
