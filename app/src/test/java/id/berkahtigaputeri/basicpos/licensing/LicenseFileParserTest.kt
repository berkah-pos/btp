package id.berkahtigaputeri.basicpos.licensing

import id.berkahtigaputeri.basicpos.data.licensing.LicenseBase64
import id.berkahtigaputeri.basicpos.data.licensing.LicenseFileParseResult
import id.berkahtigaputeri.basicpos.data.licensing.LicenseFileParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class LicenseFileParserTest {
    private fun validContent(): String =
        LicenseBase64.encodeStandard("{}".toByteArray()) + "." +
            LicenseBase64.encodeUrlNoPadding(ByteArray(64) { 7 })

    @Test
    fun acceptsExactlyTwoCanonicalSegments() {
        val parsed = LicenseFileParser.parse(validContent())
        assertTrue(parsed is LicenseFileParseResult.Valid)
        assertEquals(2, validContent().count { it == '.' })
    }

    @Test
    fun rejectsMissingMultipleAndEmptySeparators() {
        listOf("abc", ".signature", "payload.", "a.b.c").forEach { value ->
            assertTrue(LicenseFileParser.parse(value) is LicenseFileParseResult.Invalid)
        }
    }

    @Test
    fun rejectsWhitespaceInvalidBase64AndInvalidSignatureLength() {
        val payload = LicenseBase64.encodeStandard("{}".toByteArray())
        val signature = LicenseBase64.encodeUrlNoPadding(ByteArray(64))
        val shortSignature = LicenseBase64.encodeUrlNoPadding(ByteArray(63))
        listOf(
            " $payload.$signature",
            "$payload.$signature\n",
            "not*base64.$signature",
            "$payload.$shortSignature"
        ).forEach { value ->
            assertTrue(LicenseFileParser.parse(value) is LicenseFileParseResult.Invalid)
        }
    }

    @Test
    fun rejectsOversizedContent() {
        val oversized = "A".repeat(LicenseFileParser.MAX_FILE_LENGTH + 1) + ".AA"
        assertTrue(LicenseFileParser.parse(oversized) is LicenseFileParseResult.Invalid)
    }
}
