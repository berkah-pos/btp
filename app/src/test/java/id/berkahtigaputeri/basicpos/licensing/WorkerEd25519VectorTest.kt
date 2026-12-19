package id.berkahtigaputeri.basicpos.licensing

import id.berkahtigaputeri.basicpos.data.licensing.Ed25519LicenseSignatureVerifier
import id.berkahtigaputeri.basicpos.data.licensing.LicenseBase64
import id.berkahtigaputeri.basicpos.data.licensing.LicenseFileParseResult
import id.berkahtigaputeri.basicpos.data.licensing.LicenseFileParser
import id.berkahtigaputeri.basicpos.data.licensing.LicenseSignatureStatus
import id.berkahtigaputeri.basicpos.domain.licensing.CanonicalLicensePayload
import id.berkahtigaputeri.basicpos.domain.licensing.CanonicalPayloadResult
import id.berkahtigaputeri.basicpos.domain.licensing.LicenseEmailNormalizer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** The shared fixture and all keys in it are TEST ONLY. */
class WorkerEd25519VectorTest {
    private val fixture: String by lazy {
        val stream = checkNotNull(
            javaClass.classLoader?.getResourceAsStream("licensing/test-vectors.json")
        ) { "Shared test-vectors.json fixture is missing." }
        stream.bufferedReader(Charsets.UTF_8).use { it.readText() }
    }

    private fun objectBlock(name: String): String {
        val marker = Regex("\"name\"\\s*:\\s*\"" + Regex.escape(name) + "\"")
            .find(fixture) ?: error("Missing vector: " + name)
        val start = fixture.lastIndexOf('{', marker.range.first)
        require(start >= 0)
        var depth = 0
        var quoted = false
        var escaped = false
        for (index in start until fixture.length) {
            val char = fixture[index]
            if (quoted) {
                if (escaped) escaped = false
                else if (char == '\\') escaped = true
                else if (char == '"') quoted = false
            } else {
                when (char) {
                    '"' -> quoted = true
                    '{' -> depth += 1
                    '}' -> {
                        depth -= 1
                        if (depth == 0) return fixture.substring(start, index + 1)
                    }
                }
            }
        }
        error("Unclosed vector object: " + name)
    }

    private fun property(block: String, name: String): String {
        val match = Regex("\"" + Regex.escape(name) + "\"\\s*:\\s*\"([^\"]*)\"")
            .find(block) ?: error("Missing fixture property: " + name)
        return match.groupValues[1]
    }

    private fun token(name: String) = property(objectBlock(name), "license_token")

    private fun verifier(): Ed25519LicenseSignatureVerifier {
        val publicKeys = Regex("\"public_key_raw_base64url\"\\s*:\\s*\"([^\"]+)\"")
            .findAll(fixture)
            .map { it.groupValues[1] }
            .toList()
        check(publicKeys.size == 2) { "Fixture must provide exactly v1 and v2 test public keys." }
        val prefix = byteArrayOf(
            0x30, 0x2a, 0x30, 0x05, 0x06, 0x03, 0x2b, 0x65, 0x70, 0x03, 0x21, 0x00
        )
        val ring = publicKeys.mapIndexed { index, raw ->
            (index + 1) to LicenseBase64.encodeStandard(
                prefix + LicenseBase64.decodeUrlNoPadding(raw)
            )
        }.toMap()
        return Ed25519LicenseSignatureVerifier(ring)
    }

    private fun status(name: String): LicenseSignatureStatus {
        val parsed = LicenseFileParser.parse(token(name))
        check(parsed is LicenseFileParseResult.Valid) { "Fixture vector must be a canonical .btplic file." }
        parsed as LicenseFileParseResult.Valid
        val payload = CanonicalLicensePayload.parseCanonical(parsed.file.payloadBytes)
        check(payload is CanonicalPayloadResult.Valid) { "Fixture canonical payload did not parse." }
        payload as CanonicalPayloadResult.Valid
        return verifier().verify(
            payload.payload.version,
            parsed.file.payloadBytes,
            parsed.file.signatureBytes
        ).status
    }

    @Test
    fun sharedFixtureResourceContainsOnlyDocumentedTestVectorSet() {
        listOf(
            "\"schema\": \"berkah-pos-test-vectors/v1\"",
            "\"warning\": \"TEST ONLY.",
            "valid_v1",
            "valid_v2",
            "invalid_signature",
            "modified_payload",
            "unknown_key_version",
            "padding_rejected"
        ).forEach { assertTrue(fixture.contains(it)) }
    }

    @Test
    fun acceptsBothSharedValidEd25519Versions() {
        assertEquals(LicenseSignatureStatus.VALID, status("valid_v1"))
        assertEquals(LicenseSignatureStatus.VALID, status("valid_v2"))
    }

    @Test
    fun rejectsInvalidSignatureAndModifiedPayloadVectors() {
        assertEquals(LicenseSignatureStatus.INVALID, status("invalid_signature"))
        assertEquals(LicenseSignatureStatus.INVALID, status("modified_payload"))
    }

    @Test
    fun unknownKeyVersionIsReportedSeparatelyWithoutFallback() {
        assertEquals(LicenseSignatureStatus.UNKNOWN_KEY_VERSION, status("unknown_key_version"))
    }

    @Test
    fun rejectsPaddedBase64UrlVector() {
        assertTrue(LicenseFileParser.parse(token("padding_rejected")) is LicenseFileParseResult.Invalid)
    }

    @Test
    fun canonicalPayloadBytesMatchSharedV1AndV2Utf8Hex() {
        for (name in listOf("valid_v1", "valid_v2")) {
            val parsed = LicenseFileParser.parse(token(name))
            assertTrue(parsed is LicenseFileParseResult.Valid)
            parsed as LicenseFileParseResult.Valid
            val actualHex = parsed.file.payloadBytes.joinToString("") {
                "%02x".format(it.toInt() and 0xff)
            }
            assertEquals(property(objectBlock(name), "canonical_utf8_hex"), actualHex)
        }
    }

    @Test
    fun emailAndHwidVectorsArePresentAndPlusTagIsPreserved() {
        assertEquals("user+promo@example.com", LicenseEmailNormalizer.normalize("  User+Promo@Example.COM\t"))
        assertTrue(fixture.contains("\"expected_hwid\": \"d8b954b894c5e2eae827a953c04f6a0d80b03e8ddc637512a15eb124263ca2c1\""))
        assertTrue(fixture.contains("\"expected_hwid\": \"24af8aef003df0e5d774748f8f1b9d2b4e519a858dd378de0f0d5a6bac57fcd2\""))
        assertTrue(fixture.contains("\"expected_hwid\": \"f91144784b5497322208cd7c7d91aa52465f58062c80e1b562b50d2c912a7ec1\""))
    }
}
