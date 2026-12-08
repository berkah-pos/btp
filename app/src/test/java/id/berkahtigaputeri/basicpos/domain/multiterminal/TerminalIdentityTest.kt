package id.berkahtigaputeri.basicpos.domain.multiterminal

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class TerminalIdentityTest {
    @Test
    fun opaqueIdsRejectShortAndMalformedValues() {
        assertThrows(IllegalArgumentException::class.java) { MerchantId("x") }
        assertThrows(IllegalArgumentException::class.java) { StoreId("bad id with spaces") }
        assertThrows(IllegalArgumentException::class.java) { DeviceId("") }
        assertThrows(IllegalArgumentException::class.java) { InstallationId("1234567") }
    }

    @Test
    fun terminalLabelIsPresentationOnlyAndBounded() {
        val identity = TerminalIdentity(
            merchantId = MerchantId("merchant-x-0001"),
            storeId = StoreId("store-x-0001"),
            deviceId = DeviceId("device-x-a-0001"),
            installationId = InstallationId("install-x-a-0001"),
            displayLabel = "Terminal A",
            role = TerminalRole.INVENTORY_AUTHORITY,
            enrollmentStatus = EnrollmentStatus.APPROVED
        )
        assertEquals("Terminal A", identity.displayLabel)
        assertThrows(IllegalArgumentException::class.java) {
            identity.copy(displayLabel = " ")
        }
        assertThrows(IllegalArgumentException::class.java) {
            identity.copy(displayLabel = "T".repeat(65))
        }
    }

    @Test
    fun authorityEpochMustBePositiveAndHandoverMustAdvance() {
        val merchant = MerchantId("merchant-x-0001")
        val store = StoreId("store-x-0001")
        val first = StoreAuthorityAssignment(
            merchant,
            store,
            DeviceId("device-x-a-0001"),
            authorityEpoch = 1L
        )
        assertThrows(IllegalArgumentException::class.java) {
            StoreAuthorityAssignment(merchant, store, DeviceId("device-x-a-0001"), 0L)
        }
        val next = first.copy(authorityDeviceId = DeviceId("device-x-b-0001"), authorityEpoch = 2L)
        assertNotEquals(first, next)
    }
}
