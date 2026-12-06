package id.berkahtigaputeri.basicpos.data.multiterminal

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class EnrollmentQrPayloadParserTest {
    private val token = "A".repeat(43)

    @Test
    fun parsesVersionOneEnrollmentQr() {
        assertEquals(token, EnrollmentQrPayloadParser.invitationToken("berkahpos://enroll?v=1&token=$token"))
    }

    @Test
    fun rejectsOtherSchemesHostsVersionsAndMalformedTokens() {
        listOf(
            "https://example.com/?v=1&token=$token",
            "berkahpos://other?v=1&token=$token",
            "berkahpos://enroll?v=2&token=$token",
            "berkahpos://enroll?v=1&token=short",
            "berkahpos://enroll?v=1&token=$token&token=$token",
            "berkahpos://enroll?v=1&token=$token#fragment"
        ).forEach { payload ->
            assertThrows(IllegalArgumentException::class.java) {
                EnrollmentQrPayloadParser.invitationToken(payload)
            }
        }
    }

    @Test
    fun proofDomainsAreSeparatedByPurpose() {
        val claim = EnrollmentProofMessages.claim("device-0001", "install-0001", "challenge-01", "nonce", "hash")
        val status = EnrollmentProofMessages.status("device-0001", "install-0001", "challenge-01", "nonce")
        val credential = EnrollmentProofMessages.credential("device-0001", "challenge-01", "nonce")
        assertEquals(false, claim == status)
        assertEquals(false, status == credential)
    }
}
