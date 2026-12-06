package id.berkahtigaputeri.basicpos.domain.multiterminal

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class InventoryMovementIntentTest {
    private val base = InventoryMovementIntent(
        EventId("event-0001"),
        MerchantId("merchant-x-0001"),
        StoreId("store-x-0001"),
        "product-sync-0001",
        -2L,
        StockMovementType.SALE,
        DeviceId("device-x-b-0001"),
        AuthorityEpoch(1L),
        1_700_000_000_000L,
        RequestId("idempotency-0001")
    )

    @Test
    fun stockIntentContainsOnlyScopedStockFields() {
        assertEquals(-2L, base.quantityDelta)
        assertEquals(StockMovementType.SALE, base.movementType)
    }

    @Test
    fun rejectsZeroQuantityInvalidEpochAndBlankProductIdentity() {
        assertThrows(IllegalArgumentException::class.java) { base.copy(quantityDelta = 0L) }
        assertThrows(IllegalArgumentException::class.java) { AuthorityEpoch(0L) }
        assertThrows(IllegalArgumentException::class.java) { base.copy(productSyncId = " ") }
    }
}
