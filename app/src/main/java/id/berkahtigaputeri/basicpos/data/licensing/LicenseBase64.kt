package id.berkahtigaputeri.basicpos.data.licensing

import java.io.ByteArrayOutputStream

/** Small strict Base64 codec so minSdk 24 does not depend on java.util.Base64 (API 26). */
internal object LicenseBase64 {
    private const val STANDARD = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/"
    private const val URL = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789-_"

    fun encodeStandard(bytes: ByteArray): String = encode(bytes, STANDARD, padded = true)

    fun encodeUrlNoPadding(bytes: ByteArray): String = encode(bytes, URL, padded = false)

    fun decodeStandard(value: String): ByteArray {
        require(value.isNotEmpty() && value.length % 4 == 0) {
            "Payload Base64 standar harus menggunakan padding kanonis."
        }
        require(value.matches(Regex("[A-Za-z0-9+/]*={0,2}"))) {
            "Payload bukan Base64 standar."
        }
        val decoded = decode(value, STANDARD, allowPadding = true)
        require(encodeStandard(decoded) == value) { "Encoding Base64 payload tidak kanonis." }
        return decoded
    }

    fun decodeUrlNoPadding(value: String): ByteArray {
        require(value.isNotEmpty() && '=' !in value) {
            "Tanda tangan harus menggunakan Base64URL tanpa padding."
        }
        require(value.matches(Regex("[A-Za-z0-9_-]+"))) { "Tanda tangan bukan Base64URL." }
        require(value.length % 4 != 1) { "Panjang Base64URL tanda tangan tidak valid." }
        val decoded = decode(value, URL, allowPadding = false)
        require(encodeUrlNoPadding(decoded) == value) {
            "Encoding Base64URL tanda tangan tidak kanonis."
        }
        return decoded
    }

    private fun encode(bytes: ByteArray, alphabet: String, padded: Boolean): String {
        val output = StringBuilder(((bytes.size + 2) / 3) * 4)
        var index = 0
        while (index < bytes.size) {
            val remaining = bytes.size - index
            val a = bytes[index].toInt() and 0xff
            val b = if (remaining > 1) bytes[index + 1].toInt() and 0xff else 0
            val c = if (remaining > 2) bytes[index + 2].toInt() and 0xff else 0
            output.append(alphabet[a ushr 2])
            output.append(alphabet[((a and 0x03) shl 4) or (b ushr 4)])
            if (remaining > 1) {
                output.append(alphabet[((b and 0x0f) shl 2) or (c ushr 6)])
            } else if (padded) {
                output.append('=')
            }
            if (remaining > 2) {
                output.append(alphabet[c and 0x3f])
            } else if (padded) {
                output.append('=')
            }
            index += 3
        }
        return output.toString()
    }

    private fun decode(
        value: String,
        alphabet: String,
        allowPadding: Boolean
    ): ByteArray {
        val padding = if (allowPadding) value.takeLastWhile { it == '=' }.length else 0
        require(padding <= 2) { "Padding Base64 tidak valid." }
        val dataLength = value.length - padding
        val output = ByteArrayOutputStream((value.length * 3) / 4)
        var accumulator = 0
        var bits = 0
        for (index in 0 until dataLength) {
            val digit = alphabet.indexOf(value[index])
            require(digit >= 0) { "Karakter Base64 tidak valid." }
            accumulator = (accumulator shl 6) or digit
            bits += 6
            if (bits >= 8) {
                bits -= 8
                output.write((accumulator ushr bits) and 0xff)
                accumulator = accumulator and ((1 shl bits) - 1)
            }
        }
        require(bits == 0 || (bits == 2 && (accumulator and 0x03) == 0) ||
            (bits == 4 && (accumulator and 0x0f) == 0)
        ) { "Bit sisa Base64 tidak kanonis." }
        if (allowPadding) {
            require((padding == 0 && bits == 0) ||
                (padding == 1 && bits == 2) ||
                (padding == 2 && bits == 4)
            ) { "Padding Base64 tidak sesuai panjang payload." }
        }
        return output.toByteArray()
    }
}
