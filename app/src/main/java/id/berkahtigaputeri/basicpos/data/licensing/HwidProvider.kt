package id.berkahtigaputeri.basicpos.data.licensing

import android.content.Context
import android.os.Build
import android.provider.Settings
import java.security.MessageDigest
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
    private val androidIdPattern = Regex("[0-9a-f]{16}")

    fun create(androidId: String?, model: String?, manufacturer: String?): HwidResult {
        val normalizedAndroidId = androidId
            ?.trim()
            ?.lowercase(Locale.ROOT)
            ?.takeIf { it.isNotEmpty() && it != "unknown" && androidIdPattern.matches(it) }
            ?: return HwidResult.Unavailable(
                "ANDROID_ID",
                "Android ID harus tersedia dan berisi tepat 16 karakter hexadecimal."
            )

        val normalizedModel = normalizeDeviceComponent(model)
            ?: return HwidResult.Unavailable(
                "MODEL",
                "Build.MODEL kosong atau bernilai unknown."
            )
        val normalizedManufacturer = normalizeDeviceComponent(manufacturer)
            ?: return HwidResult.Unavailable(
                "MANUFACTURER",
                "Build.MANUFACTURER kosong atau bernilai unknown."
            )

        val input = "$PREFIX$normalizedAndroidId|$normalizedModel|$normalizedManufacturer"
        val digest = MessageDigest.getInstance("SHA-256")
            .digest(input.toByteArray(Charsets.UTF_8))
        val hex = buildString(digest.size * 2) {
            digest.forEach { byte ->
                append(HEX[(byte.toInt() ushr 4) and 0x0f])
                append(HEX[byte.toInt() and 0x0f])
            }
        }
        return HwidResult.Available(hex)
    }

    fun mask(hwid: String): String {
        require(hwid.matches(Regex("[0-9a-f]{64}"))) { "HWID v2 tidak valid." }
        return "${hwid.take(4)}****${hwid.takeLast(4)}"
    }

    private fun normalizeDeviceComponent(value: String?): String? {
        if (value == null) return null
        val trimmed = value.trim()
        if (trimmed.isEmpty()) return null

        val collapsed = buildString {
            var previousWasWhitespace = false
            trimmed.forEach { char ->
                val whitespace = char.isWhitespace() || Character.isSpaceChar(char)
                if (whitespace) {
                    if (!previousWasWhitespace) append(' ')
                } else {
                    append(char)
                }
                previousWasWhitespace = whitespace
            }
        }.trim().uppercase(Locale.ROOT)

        return collapsed.takeIf { it.isNotEmpty() && it != "UNKNOWN" }
    }

    private const val HEX = "0123456789abcdef"
}
