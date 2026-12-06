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
        assertThrows(IllegalArgumentException::class.java) { CertificateId("cert/id-0001") }
        assertThrows(IllegalArgumentException::class.java) { EventId("event id") }
        assertThrows(IllegalArgumentException::class.java) { RequestId("request") }
    }

    @Test
    fun authorityEpochIsPositiveComparableAndOverflowSafe() {
        val first = AuthorityEpoch(1L)
        val second = first.next()
        assertEquals(2L, second.value)
        assertEquals(-1, first.compareTo(second))
        assertThrows(IllegalArgumentException::class.java) { AuthorityEpoch(0L) }
        assertThrows(ArithmeticException::class.java) {
            AuthorityEpoch(Long.MAX_VALUE).next()
        }
    }

    @Test
    fun terminalLabelIsPresentationOnlyAndBounded() {
        val identity = TerminalIdentity(
            MerchantId("merchant-x-0001"),
            StoreId("store-x-0001"),
            DeviceId("device-x-a-0001"),
            InstallationId("install-x-a-0001"),
            "Terminal A",
            TerminalRole.INVENTORY_AUTHORITY,
            EnrollmentStatus.APPROVED,
            CertificateId("certificate-x-a-01")
        )
        assertEquals("Terminal A", identity.displayLabel)
        assertThrows(IllegalArgumentException::class.java) { identity.copy(displayLabel = " ") }
        assertThrows(IllegalArgumentException::class.java) {
            identity.copy(displayLabel = "T".repeat(65))
        }
        assertThrows(IllegalArgumentException::class.java) {
            identity.copy(displayLabel = "Terminal\nA")
        }
    }

    @Test
    fun ownerHandoverMustUseHigherEpoch() {
        val first = StoreAuthorityAssignment(
            MerchantId("merchant-x-0001"),
            StoreId("store-x-0001"),
            DeviceId("device-x-a-0001"),
            AuthorityEpoch(1L)
        )
        val next = first.copy(
            authorityDeviceId = DeviceId("device-x-b-0001"),
            authorityEpoch = first.authorityEpoch.next()
        )
        assertNotEquals(first, next)
        assertEquals(2L, next.authorityEpoch.value)
    }
}
