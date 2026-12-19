package id.berkahtigaputeri.basicpos.licensing

import id.berkahtigaputeri.basicpos.domain.licensing.CanonicalLicensePayload
import id.berkahtigaputeri.basicpos.domain.licensing.CanonicalPayloadResult
import id.berkahtigaputeri.basicpos.domain.licensing.LicensePayload
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CanonicalLicensePayloadTest {
    private val payload = LicensePayload(
        version = 1,
        email = "Buyer+Store@example.com",
        hwid = "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa",
        plan = "COMPLETE",
        modules = listOf("COMPLETE"),
        exp = "2026-12-24",
        issued = "2026-12-17"
    )

    @Test
    fun serializesExactlySevenFieldsInSpecifiedOrderWithoutWhitespace() {
        val serialized = String(CanonicalLicensePayload.serialize(payload), Charsets.UTF_8)
        assertEquals(
            "{\"v\":1,\"email\":\"Buyer+Store@example.com\",\"hwid\":\"aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa\",\"plan\":\"COMPLETE\",\"modules\":[\"COMPLETE\"],\"exp\":\"2026-12-24\",\"issued\":\"2026-12-17\"}",
            serialized
        )
    }

    @Test
    fun parsesCanonicalPlusAddressAndNonAsciiLocalPartWithoutRewritingIt() {
        val unicodePayload = payload.copy(email = "Tést+Shop@example.com")
        val bytes = CanonicalLicensePayload.serialize(unicodePayload)
        val result = CanonicalLicensePayload.parseCanonical(bytes)
        assertTrue(result is CanonicalPayloadResult.Valid)
        assertEquals(
            "Tést+Shop@example.com",
            (result as CanonicalPayloadResult.Valid).payload.email
        )
    }

    @Test
    fun acceptsCanonicalPayloadVersionTwoDuringKeyRotation() {
        val versionTwo = payload.copy(version = 2)
        val parsed = CanonicalLicensePayload.parseCanonical(CanonicalLicensePayload.serialize(versionTwo))
        assertTrue(parsed is CanonicalPayloadResult.Valid)
        assertEquals(2, (parsed as CanonicalPayloadResult.Valid).payload.version)
    }

    @Test
    fun rejectsUnknownVersion() {
        val unknownVersion = payload.copy(version = 3)
        assertTrue(
            CanonicalLicensePayload.parseCanonical(CanonicalLicensePayload.serialize(unknownVersion))
                is CanonicalPayloadResult.Invalid
        )
    }

    @Test
    fun rejectsWrongFieldOrderAndAdditionalWhitespace() {
        val reordered = "{\"email\":\"Buyer+Store@example.com\",\"v\":1,\"hwid\":\"aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa\",\"plan\":\"COMPLETE\",\"modules\":[\"COMPLETE\"],\"exp\":\"2026-12-24\",\"issued\":\"2026-12-17\"}"
        val spaced = String(CanonicalLicensePayload.serialize(payload), Charsets.UTF_8)
            .replace(",", ", ")
        assertTrue(CanonicalLicensePayload.parseCanonical(reordered.toByteArray()).isInvalid())
        assertTrue(CanonicalLicensePayload.parseCanonical(spaced.toByteArray()).isInvalid())
    }

    @Test
    fun rejectsInvalidModulePlanHwidAndDates() {
        val invalidCases = listOf(
            payload.copy(plan = "STARTER"),
            payload.copy(modules = listOf("COMPLETE", "REPORTS")),
            payload.copy(hwid = "A".repeat(64)),
            payload.copy(exp = "2026-02-30"),
            payload.copy(issued = "2026-12-01")
        )
        invalidCases.forEach { candidate ->
            assertTrue(CanonicalLicensePayload.parseCanonical(
                CanonicalLicensePayload.serialize(candidate)
            ).isInvalid())
        }
    }

    private fun CanonicalPayloadResult.isInvalid() = this is CanonicalPayloadResult.Invalid
}
