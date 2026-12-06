package id.berkahtigaputeri.basicpos.domain.multiterminal

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class InventoryMovementIntentTest {
    private val base = InventoryMovementIntent(
        eventId = "event-0001",
        merchantId = MerchantId("merchant-x-0001"),
        storeId = StoreId("store-x-0001"),
        productSyncId = "product-sync-0001",
        quantityDelta = -2L,
        movementType = StockMovementType.SALE,
        originatingDeviceId = DeviceId("device-x-b-0001"),
        authorityEpoch = 1L,
        occurredAtEpochMillis = 1_700_000_000_000L,
        idempotencyKey = "idempotency-0001"
    )

    @Test
    fun stockIntentContainsOnlyScopedStockFields() {
        assertEquals(-2L, base.quantityDelta)
        assertEquals(StockMovementType.SALE, base.movementType)
    }

    @Test
    fun rejectsZeroQuantityAndInvalidAuthorityEpoch() {
        assertThrows(IllegalArgumentException::class.java) {
            base.copy(quantityDelta = 0L)
        }
        assertThrows(IllegalArgumentException::class.java) {
            base.copy(authorityEpoch = 0L)
        }
    }

    @Test
    fun rejectsBlankProductIdentityAndIdempotencyKey() {
        assertThrows(IllegalArgumentException::class.java) {
            base.copy(productSyncId = " ")
        }
        assertThrows(IllegalArgumentException::class.java) {
            base.copy(idempotencyKey = "")
        }
    }
}
