package id.berkahtigaputeri.basicpos.licensing

import id.berkahtigaputeri.basicpos.data.licensing.LicenseEmailNormalizer
import org.junit.Assert.assertEquals
import org.junit.Test

class LicenseEmailNormalizerTest {
    @Test
    fun trimsOnlyAsciiSpaceTabCrAndLfFromEdges() {
        assertEquals(
            "user@example.com",
            LicenseEmailNormalizer.normalizeInput(" \tUSER@EXAMPLE.COM\r\n")
        )
    }

    @Test
    fun normalizesUnicodeToNfcAndLowercasesLocaleIndependently() {
        assertEquals(
            "é@example.com",
            LicenseEmailNormalizer.normalizeInput("E\u0301@EXAMPLE.COM")
        )
    }

    @Test
    fun preservesPlusAddressing() {
        assertEquals(
            "buyer+pos@example.com",
            LicenseEmailNormalizer.normalizeInput(" BUYER+POS@EXAMPLE.COM ")
        )
    }

    @Test
    fun doesNotTrimNonAsciiWhitespace() {
        assertEquals(
            "\u00a0user@example.com",
            LicenseEmailNormalizer.normalizeInput("\u00a0USER@EXAMPLE.COM")
        )
    }
}
