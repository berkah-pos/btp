package id.berkahtigaputeri.basicpos.data.licensing

data class ParsedLicenseFile(
    val payloadBytes: ByteArray,
    val signatureBytes: ByteArray
)

sealed class LicenseFileParseResult {
    data class Valid(val file: ParsedLicenseFile) : LicenseFileParseResult()
    data class Invalid(val message: String) : LicenseFileParseResult()
}

/** Strict P0 token parser: payloadBase64Url.signatureBase64Url, both without padding. */
object LicenseFileParser {
    const val MAX_FILE_LENGTH = 64 * 1024

    fun parse(content: String): LicenseFileParseResult {
        return try {
            require(content.isNotEmpty() && content.length <= MAX_FILE_LENGTH) {
                "File lisensi kosong atau melebihi batas 64 KiB."
            }
            require(content.none { it.isWhitespace() || Character.isISOControl(it) }) {
                "File lisensi tidak boleh berisi whitespace."
            }
            require(content.count { it == '.' } == 1) {
                "Format lisensi harus memiliki tepat satu pemisah titik."
            }
            val payloadSegment = content.substringBefore('.')
            val signatureSegment = content.substringAfter('.')
            require(payloadSegment.isNotEmpty() && signatureSegment.isNotEmpty()) {
                "Segmen payload dan tanda tangan wajib tersedia."
            }
            val payload = LicenseBase64.decodeUrlNoPadding(payloadSegment)
            val signature = LicenseBase64.decodeUrlNoPadding(signatureSegment)
            require(signature.size == 64) { "Panjang tanda tangan Ed25519 harus 64 byte." }
            LicenseFileParseResult.Valid(ParsedLicenseFile(payload, signature))
        } catch (error: Exception) {
            LicenseFileParseResult.Invalid(error.message ?: "Format file lisensi tidak valid.")
        }
    }
}
