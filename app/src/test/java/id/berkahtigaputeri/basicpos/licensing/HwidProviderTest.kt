package id.berkahtigaputeri.basicpos.licensing

import id.berkahtigaputeri.basicpos.data.licensing.HwidResult
import id.berkahtigaputeri.basicpos.data.licensing.HwidV2
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class HwidProviderTest {
    @Test
    fun allThreeSharedHwidV2VectorsMatchExactly() {
        assertEquals(
            HwidResult.Available("d8b954b894c5e2eae827a953c04f6a0d80b03e8ddc637512a15eb124263ca2c1"),
            HwidV2.create("0123456789ABCDEF", " SM-A145F ", "samsung")
        )
        assertEquals(
            HwidResult.Available("24af8aef003df0e5d774748f8f1b9d2b4e519a858dd378de0f0d5a6bac57fcd2"),
            HwidV2.create("fedcba9876543210", "Redmi  Note   12", "Xiaomi")
        )
        assertEquals(
            HwidResult.Available("f91144784b5497322208cd7c7d91aa52465f58062c80e1b562b50d2c912a7ec1"),
            HwidV2.create("0011223344556677", "CPH2387", "OPPO")
        )
    }

    @Test
    fun normalizationCollapsesWhitespaceAndCaseWithoutPaddingAndroidId() {
        val compact = HwidV2.create("fedcba9876543210", "REDMI NOTE 12", "XIAOMI")
        val spaced = HwidV2.create(" fedcba9876543210 ", " Redmi\u00a0 Note  12 ", " xiaomi ")
        assertEquals(compact, spaced)
    }

    @Test
    fun rejectsMissingUnknownMalformedAndNonSixteenDigitAndroidIds() {
        listOf(
            null, "", "   ", "unknown", "123456789012345",
            "12345678901234567", "0123456789ABCDEG"
        ).forEach { invalid ->
            assertTrue(HwidV2.create(invalid, "SM-A145F", "samsung") is HwidResult.Unavailable)
        }
    }

    @Test
    fun rejectsMissingUnknownAndDelimiterConflictingDeviceComponents() {
        listOf(null, "", " ", "UNKNOWN", "SM|A145F").forEach { invalid ->
            assertTrue(HwidV2.create("0123456789ABCDEF", invalid, "samsung") is HwidResult.Unavailable)
            assertTrue(HwidV2.create("0123456789ABCDEF", "SM-A145F", invalid) is HwidResult.Unavailable)
        }
    }

    @Test
    fun outputIsExactlySixtyFourLowercaseHexCharacters() {
        val result = HwidV2.create("0123456789ABCDEF", "SM-A145F", "samsung")
        val hwid = (result as HwidResult.Available).hwid
        assertEquals(64, hwid.length)
        assertTrue(hwid.matches(Regex("[0-9a-f]{64}")))
    }
}
