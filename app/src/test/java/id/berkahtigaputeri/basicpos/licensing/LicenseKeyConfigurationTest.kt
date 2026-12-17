package id.berkahtigaputeri.basicpos.licensing

import id.berkahtigaputeri.basicpos.data.licensing.LicenseBase64
import id.berkahtigaputeri.basicpos.data.licensing.LicenseKeyConfiguration
import java.security.MessageDigest
import org.junit.Assert.assertEquals
import org.junit.Test

class LicenseKeyConfigurationTest {
    @Test
    fun configuredProductionKeyMatchesRecordedSpkiFingerprint() {
        val der = LicenseBase64.decodeStandard(
            LicenseKeyConfiguration.PRODUCTION_PUBLIC_KEY_SPKI_BASE64
        )
        val fingerprint = MessageDigest.getInstance("SHA-256")
            .digest(der)
            .joinToString("") { "%02x".format(it.toInt() and 0xff) }
        assertEquals(LicenseKeyConfiguration.PRODUCTION_PUBLIC_KEY_SHA256, fingerprint)
        assertEquals(44, der.size)
    }
}
