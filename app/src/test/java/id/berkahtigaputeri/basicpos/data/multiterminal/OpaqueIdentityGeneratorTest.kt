package id.berkahtigaputeri.basicpos.data.multiterminal

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class OpaqueIdentityGeneratorTest {
    @Test
    fun generatedIdsAreUniqueOpaqueUuidV4Values() {
        val ids = listOf(
            OpaqueIdentityGenerator.newMerchantId().value,
            OpaqueIdentityGenerator.newStoreId().value,
            OpaqueIdentityGenerator.newDeviceId().value,
            OpaqueIdentityGenerator.newInstallationId().value,
            OpaqueIdentityGenerator.newCertificateId().value,
            OpaqueIdentityGenerator.newEventId().value,
            OpaqueIdentityGenerator.newRequestId().value
        )
        assertEquals(ids.size, ids.distinct().size)
        ids.forEach {
            assertEquals(32, it.length)
            assertTrue(it.matches(Regex("[0-9a-f]{12}4[0-9a-f]{3}[89ab][0-9a-f]{15}")))
        }
        assertNotEquals(
            OpaqueIdentityGenerator.newDeviceId().value,
            OpaqueIdentityGenerator.newDeviceId().value
        )
    }
}
