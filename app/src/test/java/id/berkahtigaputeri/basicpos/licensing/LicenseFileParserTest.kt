package id.berkahtigaputeri.basicpos.licensing

import id.berkahtigaputeri.basicpos.data.licensing.LicenseBase64
import id.berkahtigaputeri.basicpos.data.licensing.LicenseFileParseResult
import id.berkahtigaputeri.basicpos.data.licensing.LicenseFileParser
import id.berkahtigaputeri.basicpos.domain.licensing.LicensePayload
import id.berkahtigaputeri.basicpos.domain.licensing.CanonicalLicensePayload
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class LicenseFileParserTest {
    private fun payloadBytes() = CanonicalLicensePayload.serialize(
        LicensePayload(
            version = 1,
            email = "user+promo@example.com",
            hwid = "d8b954b894c5e2eae827a953c04f6a0d80b03e8ddc637512a15eb124263ca2c1",
            plan = "TRIAL",
            modules = listOf("COMPLETE"),
            exp = "2026-12-24",
            issued = "2026-12-17"
        )
    )

    private fun validContent(): String =
        LicenseBase64.encodeUrlNoPadding(payloadBytes()) + "." +
            LicenseBase64.encodeUrlNoPadding(ByteArray(64) { 7 })

    @Test
    fun acceptsExactlyTwoCanonicalBase64UrlSegmentsWithoutPadding() {
        val parsed = LicenseFileParser.parse(validContent())
        assertTrue(parsed is LicenseFileParseResult.Valid)
        parsed as LicenseFileParseResult.Valid
        assertEquals(payloadBytes().toList(), parsed.file.payloadBytes.toList())
        assertEquals(64, parsed.file.signatureBytes.size)
    }

    @Test
    fun rejectsMissingMultipleAndEmptySeparators() {
        listOf("abc", ".signature", "payload.", "a.b.c").forEach {
            assertTrue(LicenseFileParser.parse(it) is LicenseFileParseResult.Invalid)
        }
    }

    @Test
    fun rejectsWhitespaceInvalidBase64AndInvalidSignatureLength() {
        val payload = LicenseBase64.encodeUrlNoPadding(payloadBytes())
        val signature = LicenseBase64.encodeUrlNoPadding(ByteArray(64))
        val shortSignature = LicenseBase64.encodeUrlNoPadding(ByteArray(63))
        listOf(
            " $payload.$signature",
            "$payload.$signature\n",
            "not*base64.$signature",
            "$payload.$shortSignature"
        ).forEach {
            assertTrue(LicenseFileParser.parse(it) is LicenseFileParseResult.Invalid)
        }
    }

    @Test
    fun rejectsPaddingInEitherBase64UrlSegment() {
        val payload = LicenseBase64.encodeUrlNoPadding(payloadBytes())
        val signature = LicenseBase64.encodeUrlNoPadding(ByteArray(64))
        assertTrue(LicenseFileParser.parse("$payload=.$signature") is LicenseFileParseResult.Invalid)
        assertTrue(LicenseFileParser.parse("$payload.$signature=") is LicenseFileParseResult.Invalid)
    }

    @Test
    fun rejectsOversizedContent() {
        val oversized = "A".repeat(LicenseFileParser.MAX_FILE_LENGTH + 1) + ".AA"
        assertTrue(LicenseFileParser.parse(oversized) is LicenseFileParseResult.Invalid)
    }
}
