package id.berkahtigaputeri.basicpos.domain.licensing

import java.nio.ByteBuffer
import java.nio.charset.CodingErrorAction
import java.nio.charset.StandardCharsets
import java.net.IDN
import java.text.Normalizer
import java.util.Locale

sealed class CanonicalPayloadResult {
    data class Valid(val payload: LicensePayload) : CanonicalPayloadResult()
    data class Invalid(val message: String) : CanonicalPayloadResult()
}

/** Email normalization shared with the Worker fixtures. Received signed payloads are never rewritten. */
object LicenseEmailNormalizer {
    fun normalize(value: String): String {
        val trimmed = value.trim { it == ' ' || it == '\t' || it == '\r' || it == '\n' }
        return Normalizer.normalize(trimmed, Normalizer.Form.NFC).lowercase(Locale.ROOT)
    }
}

/**
 * Serializes and parses the exact seven-field licence contract.
 * Signature verification is performed by LicenseManager over these exact received bytes.
 */
object CanonicalLicensePayload {
    fun serialize(payload: LicensePayload): ByteArray {
        val json = buildString {
            append("{\"v\":")
            append(payload.version)
            append(",\"email\":")
            append(escapeString(payload.email))
            append(",\"hwid\":")
            append(escapeString(payload.hwid))
            append(",\"plan\":")
            append(escapeString(payload.plan))
            append(",\"modules\":[")
            payload.modules.forEachIndexed { index, module ->
                if (index > 0) append(',')
                append(escapeString(module))
            }
            append("],\"exp\":")
            append(escapeString(payload.exp))
            append(",\"issued\":")
            append(escapeString(payload.issued))
            append('}')
        }
        return encodeUtf8Strict(json)
    }

    /** Public for exact canonical-JSON fixture assertions. */
    fun escapeString(value: String): String = buildString {
        append('"')
        value.forEach { char ->
            when (char) {
                '"' -> append("\\\"")
                '\\' -> append("\\\\")
                '\b' -> append("\\b")
                '\u000C' -> append("\\f")
                '\n' -> append("\\n")
                '\r' -> append("\\r")
                '\t' -> append("\\t")
                else -> if (char.code < 0x20) {
                    append("\\u00")
                    append(char.code.toString(16).uppercase(Locale.ROOT).padStart(2, '0'))
                } else {
                    append(char)
                }
            }
        }
        append('"')
    }

    fun parseCanonical(bytes: ByteArray): CanonicalPayloadResult {
        return try {
            val json = decodeUtf8Strict(bytes)
            require(!json.startsWith('\uFEFF')) { "BOM tidak diizinkan pada payload lisensi." }
            val cursor = JsonCursor(json)
            cursor.expect('{')
            cursor.expectName("v")
            cursor.expect(':')
            val version = cursor.readInteger()
            cursor.expect(',')
            cursor.expectName("email")
            cursor.expect(':')
            val email = cursor.readString()
            cursor.expect(',')
            cursor.expectName("hwid")
            cursor.expect(':')
            val hwid = cursor.readString()
            cursor.expect(',')
            cursor.expectName("plan")
            cursor.expect(':')
            val plan = cursor.readString()
            cursor.expect(',')
            cursor.expectName("modules")
            cursor.expect(':')
            cursor.expect('[')
            val module = cursor.readString()
            cursor.expect(']')
            cursor.expect(',')
            cursor.expectName("exp")
            cursor.expect(':')
            val exp = cursor.readString()
            cursor.expect(',')
            cursor.expectName("issued")
            cursor.expect(':')
            val issued = cursor.readString()
            cursor.expect('}')
            require(cursor.isAtEnd()) { "Payload memiliki field atau karakter tambahan." }

            require(version > 0) { "Versi payload lisensi harus berupa integer positif." }
            require(isCanonicalEmail(email)) { "Email lisensi tidak valid atau tidak kanonis." }
            require(hwid.matches(Regex("[0-9a-f]{64}"))) {
                "HWID harus berupa 64 karakter hex lowercase."
            }
            require(plan in setOf("TRIAL", "MONTHLY", "ANNUAL")) {
                "Plan lisensi tidak didukung."
            }
            require(module == "COMPLETE") { "Modul lisensi tidak didukung." }
            require(LicenseUtcDate.isValid(exp) && LicenseUtcDate.isValid(issued)) {
                "Tanggal lisensi harus menggunakan format YYYY-MM-DD yang valid."
            }
            val termDays = LicenseUtcDate.daysBetween(issued, exp)
            require(termDays != null && termDays > 0L) {
                "Tanggal exp harus lebih akhir daripada issued."
            }
            require(
                (plan == "TRIAL") ||
                    (plan == "MONTHLY" && termDays == 30L) ||
                    (plan == "ANNUAL" && termDays == 365L)
            ) {
                "Durasi lisensi tidak sesuai dengan plan."
            }

            val payload = LicensePayload(
                version = version,
                email = email,
                hwid = hwid,
                plan = plan,
                modules = listOf(module),
                exp = exp,
                issued = issued
            )
            require(serialize(payload).contentEquals(bytes)) {
                "Payload JSON tidak menggunakan serialisasi kanonis."
            }
            CanonicalPayloadResult.Valid(payload)
        } catch (error: Exception) {
            CanonicalPayloadResult.Invalid(error.message ?: "Payload lisensi tidak valid.")
        }
    }

    private fun isCanonicalEmail(value: String): Boolean {
        if (value.isEmpty() || value.any { it.isWhitespace() || Character.isISOControl(it) }) return false
        if (value != LicenseEmailNormalizer.normalize(value)) return false
        if (value.count { it == '@' } != 1) return false
        val local = value.substringBefore('@')
        val domain = value.substringAfter('@')
        if (local.isEmpty() || domain.isEmpty() || domain != domain.lowercase(Locale.ROOT)) return false
        return try {
            IDN.toASCII(domain, IDN.USE_STD3_ASCII_RULES) == domain &&
                domain.contains('.') &&
                domain.split('.').all { label ->
                    label.isNotEmpty() && label.length <= 63 &&
                        !label.startsWith('-') && !label.endsWith('-')
                }
        } catch (_: IllegalArgumentException) {
            false
        }
    }

    private fun encodeUtf8Strict(value: String): ByteArray {
        val encoder = StandardCharsets.UTF_8.newEncoder()
            .onMalformedInput(CodingErrorAction.REPORT)
            .onUnmappableCharacter(CodingErrorAction.REPORT)
        val buffer = encoder.encode(java.nio.CharBuffer.wrap(value))
        return ByteArray(buffer.remaining()).also(buffer::get)
    }

    private fun decodeUtf8Strict(value: ByteArray): String {
        val decoder = StandardCharsets.UTF_8.newDecoder()
            .onMalformedInput(CodingErrorAction.REPORT)
            .onUnmappableCharacter(CodingErrorAction.REPORT)
        return decoder.decode(ByteBuffer.wrap(value)).toString()
    }

    private class JsonCursor(private val input: String) {
        private var index = 0

        fun isAtEnd(): Boolean = index == input.length

        fun expect(char: Char) {
            require(index < input.length && input[index] == char) {
                "Struktur JSON lisensi tidak kanonis."
            }
            index += 1
        }

        fun expectName(name: String) {
            expect('"')
            val actual = readStringBody()
            require(actual == name) { "Urutan field JSON lisensi tidak sesuai kontrak." }
            expect('"')
        }

        fun readInteger(): Int {
            val start = index
            while (index < input.length && input[index] in '0'..'9') index += 1
            require(index > start) { "Versi payload harus berupa integer." }
            return input.substring(start, index).toInt()
        }

        fun readString(): String {
            expect('"')
            val result = readStringBody()
            expect('"')
            return result
        }

        private fun readStringBody(): String {
            val result = StringBuilder()
            while (index < input.length) {
                val char = input[index++]
                when {
                    char == '"' -> {
                        index -= 1
                        return result.toString()
                    }
                    char == '\\' -> {
                        require(index < input.length) { "Escape JSON terpotong." }
                        when (val escaped = input[index++]) {
                            '"' -> result.append('"')
                            '\\' -> result.append('\\')
                            '/' -> result.append('/')
                            'b' -> result.append('\b')
                            'f' -> result.append('\u000C')
                            'n' -> result.append('\n')
                            'r' -> result.append('\r')
                            't' -> result.append('\t')
                            'u' -> {
                                require(index + 4 <= input.length) { "Escape Unicode JSON terpotong." }
                                val digits = input.substring(index, index + 4)
                                require(digits.matches(Regex("[0-9A-Fa-f]{4}"))) {
                                    "Escape Unicode JSON tidak valid."
                                }
                                result.append(digits.toInt(16).toChar())
                                index += 4
                            }
                            else -> throw IllegalArgumentException("Escape JSON tidak dikenal: $escaped")
                        }
                    }
                    char.code < 0x20 -> throw IllegalArgumentException("Karakter kontrol JSON tidak di-escape.")
                    else -> result.append(char)
                }
            }
            throw IllegalArgumentException("String JSON tidak ditutup.")
        }
    }
}
