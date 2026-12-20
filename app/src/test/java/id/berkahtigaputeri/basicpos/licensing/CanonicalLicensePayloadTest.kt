package id.berkahtigaputeri.basicpos.licensing

import id.berkahtigaputeri.basicpos.domain.licensing.CanonicalLicensePayload
import id.berkahtigaputeri.basicpos.domain.licensing.CanonicalPayloadResult
import id.berkahtigaputeri.basicpos.domain.licensing.LicenseEmailNormalizer
import id.berkahtigaputeri.basicpos.domain.licensing.LicensePayload
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CanonicalLicensePayloadTest {
    private val hwid = "d8b954b894c5e2eae827a953c04f6a0d80b03e8ddc637512a15eb124263ca2c1"
    private val payload = LicensePayload(
        version = 1,
        email = "user+promo@example.com",
        hwid = hwid,
        plan = "TRIAL",
        modules = listOf("COMPLETE"),
        exp = "2026-12-24",
        issued = "2026-12-17"
    )

    @Test
    fun serializesExactlySevenFieldsInSpecifiedOrderWithoutWhitespace() {
        val expected =
            "{\"v\":1,\"email\":\"user+promo@example.com\",\"hwid\":\"$hwid\",\"plan\":\"TRIAL\",\"modules\":[\"COMPLETE\"],\"exp\":\"2026-12-24\",\"issued\":\"2026-12-17\"}"
        assertEquals(expected, String(CanonicalLicensePayload.serialize(payload), Charsets.UTF_8))
    }

    @Test
    fun normalizesEmailUsingAsciiEdgeWhitespaceNfcLowercaseAndPreservesPlusTag() {
        assertEquals(
            "user+promo@example.com",
            LicenseEmailNormalizer.normalize("  User+Promo@Example.COM\t")
        )
        assertEquals(
            "café+trial@example.com",
            LicenseEmailNormalizer.normalize("Cafe\u0301+Trial@Example.com")
        )
        assertEquals(
            "admin@berkahtigaputeri.co.id",
            LicenseEmailNormalizer.normalize("\r\nADMIN@BERKAHTIGAPUTERI.CO.ID\n")
        )
    }

    @Test
    fun parsesCanonicalUnicodeLocalPartWithoutRewritingReceivedPayloadBytes() {
        val unicodePayload = payload.copy(email = "tést+shop@example.com")
        val bytes = CanonicalLicensePayload.serialize(unicodePayload)
        val result = CanonicalLicensePayload.parseCanonical(bytes)
        assertTrue(result is CanonicalPayloadResult.Valid)
        val parsed = (result as CanonicalPayloadResult.Valid).payload
        assertEquals("tést+shop@example.com", parsed.email)
        assertEquals(bytes.toList(), CanonicalLicensePayload.serialize(parsed).toList())
    }

    @Test
    fun canonicalEscapingUsesUppercaseControlHexAndDoesNotEscapeSlashOrUnicode() {
        assertEquals(
            "\"quote\\\" slash/ backslash\\\\ newline\\n control\\u001A café\"",
            CanonicalLicensePayload.escapeString("quote\" slash/ backslash\\ newline\n control\u001a café")
        )
    }

    @Test
    fun rejectsWrongFieldOrderAdditionalWhitespaceUnsupportedPlanAndModules() {
        val canonical = String(CanonicalLicensePayload.serialize(payload), Charsets.UTF_8)
        val reordered = canonical.replace(
            "\"v\":1,\"email\":\"user+promo@example.com\"",
            "\"email\":\"user+promo@example.com\",\"v\":1"
        )
        val spaced = canonical.replace(",", ", ")
        val unsupportedPlan = canonical.replace("\"TRIAL\"", "\"STARTER\"")
        val unsupportedModule = canonical.replace("\"COMPLETE\"", "\"REPORTS\"")
        listOf(reordered, spaced, unsupportedPlan, unsupportedModule).forEach {
            assertTrue(CanonicalLicensePayload.parseCanonical(it.toByteArray()).isInvalid())
        }
    }

    @Test
    fun serverIssuedPlanTermsAreNotHardCodedInAndroidParser() {
        val monthly = payload.copy(
            version = 2,
            plan = "MONTHLY",
            issued = "2026-12-24",
            exp = "2027-02-23"
        )
        val annual = payload.copy(
            version = 2,
            plan = "ANNUAL",
            issued = "2026-12-24",
            exp = "2027-12-24"
        )
        assertTrue(CanonicalLicensePayload.parseCanonical(
            CanonicalLicensePayload.serialize(monthly)
        ) is CanonicalPayloadResult.Valid)
        assertTrue(CanonicalLicensePayload.parseCanonical(
            CanonicalLicensePayload.serialize(annual)
        ) is CanonicalPayloadResult.Valid)
    }

    @Test
    fun rejectsMalformedHwidAndInvalidCalendarDates() {
        listOf(
            payload.copy(hwid = "A".repeat(64)),
            payload.copy(exp = "2026-02-30"),
            payload.copy(issued = "2026-12-25")
        ).forEach { candidate ->
            assertTrue(CanonicalLicensePayload.parseCanonical(
                CanonicalLicensePayload.serialize(candidate)
            ).isInvalid())
        }
    }

    private fun CanonicalPayloadResult.isInvalid() = this is CanonicalPayloadResult.Invalid
}
