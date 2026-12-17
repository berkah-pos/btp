package id.berkahtigaputeri.basicpos.data.licensing

import android.content.Context
import android.os.Build
import android.provider.Settings
import java.security.MessageDigest
import java.text.Normalizer
import java.util.Locale

sealed class HwidResult {
    data class Available(val hwid: String) : HwidResult()
    data class Unavailable(val component: String, val reason: String) : HwidResult()
}

interface HwidSource {
    fun androidId(): String?
    fun model(): String?
    fun manufacturer(): String?
}

class AndroidHwidSource(context: Context) : HwidSource {
    private val appContext = context.applicationContext

    override fun androidId(): String? =
        Settings.Secure.getString(appContext.contentResolver, Settings.Secure.ANDROID_ID)

    override fun model(): String? = Build.MODEL

    override fun manufacturer(): String? = Build.MANUFACTURER
}

class HwidProvider(private val source: HwidSource) {
    fun getHwid(): HwidResult = HwidV2.create(
        androidId = source.androidId(),
        model = source.model(),
        manufacturer = source.manufacturer()
    )
}

object HwidV2 {
    private const val PREFIX = "BPT-HWID-V2|"

    fun create(androidId: String?, model: String?, manufacturer: String?): HwidResult {
        val normalizedAndroidId = normalizeAndroidId(androidId)
            ?: return HwidResult.Unavailable(
                "ANDROID_ID",
                "Android ID kosong, UNKNOWN, bukan hexadecimal, atau melebihi 16 karakter."
            )
        val normalizedModel = normalizeDeviceComponent(model)
            ?: return HwidResult.Unavailable("MODEL", "Build.MODEL kosong, UNKNOWN, atau tidak valid.")
        val normalizedManufacturer = normalizeDeviceComponent(manufacturer)
            ?: return HwidResult.Unavailable(
                "MANUFACTURER",
                "Build.MANUFACTURER kosong, UNKNOWN, atau tidak valid."
            )

        val input = PREFIX + normalizedAndroidId + "|" + normalizedModel + "|" + normalizedManufacturer
        val hash = MessageDigest.getInstance("SHA-256")
            .digest(input.toByteArray(Charsets.UTF_8))
            .joinToString("") { byte -> "%02x".format(Locale.ROOT, byte.toInt() and 0xff) }
        return HwidResult.Available(hash)
    }

    private fun normalizeAndroidId(value: String?): String? {
        val trimmed = value?.unicodeTrim() ?: return null
        if (trimmed.isEmpty() || trimmed.equals("unknown", ignoreCase = true)) return null
        if (!trimmed.matches(Regex("[0-9A-Fa-f]{1,16}"))) return null
        return trimmed.lowercase(Locale.ROOT).padStart(16, '0')
    }

    private fun normalizeDeviceComponent(value: String?): String? {
        if (value == null || value.contains('|')) return null
        val nfc = Normalizer.normalize(value, Normalizer.Form.NFC).unicodeTrim()
        if (nfc.isEmpty()) return null
        val collapsed = buildString {
            var previousWasWhitespace = false
            nfc.forEach { char ->
                val isWhitespace = char.isWhitespace() || Character.isSpaceChar(char)
                if (isWhitespace) {
                    if (!previousWasWhitespace) append(' ')
                } else {
                    append(char)
                }
                previousWasWhitespace = isWhitespace
            }
        }.trim()
        if (collapsed.isEmpty()) return null
        val normalized = collapsed.uppercase(Locale.ROOT)
        if (normalized == "UNKNOWN" || normalized.contains('|')) return null
        return normalized
    }

    private fun String.unicodeTrim(): String =
        trim { char -> char.isWhitespace() || Character.isSpaceChar(char) }
}
