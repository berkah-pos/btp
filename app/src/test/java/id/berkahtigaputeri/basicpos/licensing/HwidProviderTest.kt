package id.berkahtigaputeri.basicpos.licensing

import id.berkahtigaputeri.basicpos.data.licensing.HwidResult
import id.berkahtigaputeri.basicpos.data.licensing.HwidV2
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class HwidProviderTest {
    @Test
    fun goldenVectorMatchesExactHwidV2Contract() {
        val result = HwidV2.create(
            androidId = "1A2B",
            model = "  Pixel   8 ",
            manufacturer = "Google"
        )
        assertEquals(
            HwidResult.Available("8fa8081c0fd44e2cba88f1addae147a1f0498f814193cf9d64842dbf8dd1dece"),
            result
        )
    }

    @Test
    fun normalizesUnicodeWhitespaceAndNfcBeforeUppercasing() {
        val compact = HwidV2.create("1a2b", "Pixel 8", "Google")
        val spaced = HwidV2.create(" 1A2B ", "  Pixel\u00a0\t 8 ", " Google ")
        assertEquals(compact, spaced)
    }

    @Test
    fun rejectsMissingUnknownMalformedAndOversizedAndroidIds() {
        listOf(null, "", "   ", "unknown", "12345678901234567", "XYZ").forEach { invalid ->
            assertTrue(HwidV2.create(invalid, "Pixel", "Google") is HwidResult.Unavailable)
        }
    }

    @Test
    fun rejectsMissingUnknownAndDelimiterConflictingDeviceComponents() {
        listOf(null, "", " ", "UNKNOWN", "Pixel|8").forEach { invalid ->
            assertTrue(HwidV2.create("1A2B", invalid, "Google") is HwidResult.Unavailable)
            assertTrue(HwidV2.create("1A2B", "Pixel 8", invalid) is HwidResult.Unavailable)
        }
    }

    @Test
    fun outputIsStableAndExactlySixtyFourLowercaseHexCharacters() {
        val first = HwidV2.create("1A2B", "Pixel 8", "Google")
        val second = HwidV2.create("1A2B", "Pixel 8", "Google")
        assertEquals(first, second)
        val hwid = (first as HwidResult.Available).hwid
        assertEquals(64, hwid.length)
        assertTrue(hwid.matches(Regex("[0-9a-f]{64}")))
    }
}
