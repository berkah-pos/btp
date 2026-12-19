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
            androidId = "0123456789ABCDEF",
            model = "  Pixel   8 ",
            manufacturer = "Google"
        )
        assertEquals(
            HwidResult.Available("ef1eff316195f5ddd2f84541496ddc3d0dad56cbd294d87660d33eab7bce0ef1"),
            result
        )
    }

    @Test
    fun normalizesAndroidIdAndDeviceWhitespaceCaseExactly() {
        val compact = HwidV2.create("0123456789abcdef", "Pixel 8", "Google")
        val spaced = HwidV2.create(" 0123456789ABCDEF ", "  Pixel\u00a0\t 8 ", " Google ")
        assertEquals(compact, spaced)
    }

    @Test
    fun unavailableWhenAndroidIdIsMissingUnknownOrNotExactlySixteenHex() {
        listOf(
            null,
            "",
            "   ",
            "unknown",
            "UNKNOWN",
            "123456789012345",
            "12345678901234567",
            "12345678901234XY"
        ).forEach { invalid ->
            assertTrue(
                "Expected HWID_UNAVAILABLE for Android ID: $invalid",
                HwidV2.create(invalid, "Pixel", "Google") is HwidResult.Unavailable
            )
        }
    }

    @Test
    fun unavailableWhenModelOrManufacturerIsMissingOrUnknown() {
        listOf(null, "", " ", "UNKNOWN", "unknown").forEach { invalid ->
            assertTrue(HwidV2.create("0123456789abcdef", invalid, "Google") is HwidResult.Unavailable)
            assertTrue(HwidV2.create("0123456789abcdef", "Pixel 8", invalid) is HwidResult.Unavailable)
        }
    }

    @Test
    fun outputIsExactlySixtyFourLowercaseHexCharacters() {
        val result = HwidV2.create("0123456789abcdef", "Pixel 8", "Google")
        val hwid = (result as HwidResult.Available).hwid
        assertEquals(64, hwid.length)
        assertTrue(hwid.matches(Regex("[0-9a-f]{64}")))
        assertEquals("ef1e****0ef1", HwidV2.mask(hwid))
    }
}
