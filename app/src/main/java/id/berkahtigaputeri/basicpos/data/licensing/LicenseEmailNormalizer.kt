package id.berkahtigaputeri.basicpos.data.licensing

import java.text.Normalizer
import java.util.Locale

/**
 * Normalizes user-supplied email input using the shared licensing contract.
 * It is never applied to an already-issued license payload.
 */
object LicenseEmailNormalizer {
    fun normalizeInput(value: String): String {
        var start = 0
        var end = value.length

        while (start < end && isAsciiEdgeWhitespace(value[start])) start++
        while (end > start && isAsciiEdgeWhitespace(value[end - 1])) end--

        return Normalizer.normalize(value.substring(start, end), Normalizer.Form.NFC)
            .lowercase(Locale.ROOT)
    }

    private fun isAsciiEdgeWhitespace(char: Char): Boolean =
        char == ' ' || char == '\t' || char == '\r' || char == '\n'
}
