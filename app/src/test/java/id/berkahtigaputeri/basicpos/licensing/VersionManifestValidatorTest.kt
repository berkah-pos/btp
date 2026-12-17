package id.berkahtigaputeri.basicpos.licensing

import id.berkahtigaputeri.basicpos.data.update.UpdateIntegrity
import id.berkahtigaputeri.basicpos.data.update.VersionManifestValidator
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class VersionManifestValidatorTest {
    private fun validFields(): MutableMap<String, Any?> = mutableMapOf(
        "versionCode" to 42,
        "versionName" to "1.2.0",
        "apkUrl" to "https://berkahtigaputeri.co.id/downloads/berkah-pos.apk",
        "sha256" to "a".repeat(64),
        "releaseNotes" to "Peningkatan stabilitas."
    )

    @Test
    fun acceptsExactProductionManifestAndComparesVersionCodes() {
        val manifest = VersionManifestValidator.validate(validFields())
        assertEquals(42L, manifest.versionCode)
        assertEquals("1.2.0", manifest.versionName)
        assertTrue(VersionManifestValidator.shouldOfferUpdate(41L, manifest))
        assertFalse(VersionManifestValidator.shouldOfferUpdate(42L, manifest))
        assertFalse(VersionManifestValidator.shouldOfferUpdate(43L, manifest))
    }

    @Test
    fun rejectsUnexpectedFieldsAndInvalidVersionOrChecksum() {
        val extra = validFields().apply { put("plan", "COMPLETE") }
        assertThrows(IllegalArgumentException::class.java) {
            VersionManifestValidator.validate(extra)
        }
        val textCode = validFields().apply { put("versionCode", "42") }
        assertThrows(IllegalArgumentException::class.java) {
            VersionManifestValidator.validate(textCode)
        }
        val uppercaseHash = validFields().apply { put("sha256", "A".repeat(64)) }
        assertThrows(IllegalArgumentException::class.java) {
            VersionManifestValidator.validate(uppercaseHash)
        }
    }

    @Test
    fun rejectsUnapprovedHostAndQaOrDebugVersion() {
        val wrongHost = validFields().apply {
            put("apkUrl", "https://evil.example/update.apk")
        }
        assertThrows(IllegalArgumentException::class.java) {
            VersionManifestValidator.validate(wrongHost)
        }
        val qa = validFields().apply { put("versionName", "1.2.0-qa-preview") }
        assertThrows(IllegalArgumentException::class.java) {
            VersionManifestValidator.validate(qa)
        }
        assertFalse(VersionManifestValidator.isApprovedHttpsUrl("http://berkahtigaputeri.co.id/a.apk"))
        assertFalse(VersionManifestValidator.isApprovedHttpsUrl("https://user@berkahtigaputeri.co.id/a.apk"))
    }

    @Test
    fun rejectsDifferentManifestRouteResponses() {
        val primary = """{"versionCode":42,"versionName":"1.2.0","apkUrl":"https://berkahtigaputeri.co.id/downloads/berkah-pos.apk","sha256":"${"a".repeat(64)}","releaseNotes":"Peningkatan stabilitas."}""".toByteArray()
        val identical = primary.copyOf()
        val mismatch = primary + byteArrayOf(0x20.toByte())

        assertTrue(
            VersionManifestValidator.areManifestResponsesByteIdentical(primary, identical)
        )
        assertFalse(
            VersionManifestValidator.areManifestResponsesByteIdentical(primary, mismatch)
        )
        assertThrows(IllegalArgumentException::class.java) {
            VersionManifestValidator.parseMatchingManifests(primary, mismatch)
        }
    }

    @Test
    fun checksumMustMatchExactDownloadedBytes() {
        val bytes = "signed-production-apk".toByteArray()
        val correct = UpdateIntegrity.sha256(bytes)
        assertTrue(UpdateIntegrity.matches(bytes, correct))
        assertFalse(UpdateIntegrity.matches(bytes, "0".repeat(64)))
        assertFalse(UpdateIntegrity.matches(bytes, correct.uppercase()))
    }
}
