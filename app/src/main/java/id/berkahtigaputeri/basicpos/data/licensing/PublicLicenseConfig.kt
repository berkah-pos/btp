package id.berkahtigaputeri.basicpos.data.licensing

import android.content.Context
import android.content.SharedPreferences
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.net.URL
import javax.net.ssl.HttpsURLConnection

data class PublicLicenseConfig(
    val trialDays: Int,
    val monthlyDays: Int,
    val annualDays: Int,
    val graceDays: Int,
    val priceMonthly: Long,
    val priceAnnual: Long
) {
    companion object {
        val FALLBACK = PublicLicenseConfig(
            trialDays = 7,
            monthlyDays = 30,
            annualDays = 365,
            graceDays = 3,
            priceMonthly = 99_900L,
            priceAnnual = 999_000L
        )

        fun parseEnvelope(jsonText: String): PublicLicenseConfig {
            val envelope = JSONObject(jsonText)
            require(envelope.optBoolean("ok", false)) {
                "Konfigurasi lisensi tidak tersedia."
            }
            val data = envelope.optJSONObject("data")
                ?: throw IllegalArgumentException("Envelope config tidak memuat data.")
            return PublicLicenseConfig(
                trialDays = data.requiredInt("trial_days", minimum = 1),
                monthlyDays = data.requiredInt("monthly_days", minimum = 1),
                annualDays = data.requiredInt("annual_days", minimum = 1),
                graceDays = data.requiredInt("grace_days", minimum = 0),
                priceMonthly = data.requiredLong("price_monthly", minimum = 0L),
                priceAnnual = data.requiredLong("price_annual", minimum = 0L)
            )
        }

        private fun JSONObject.requiredInt(name: String, minimum: Int): Int {
            val raw = opt(name)
            require(raw is Number) { "$name harus berupa angka." }
            val value = raw.toLong()
            require(value in minimum.toLong()..Int.MAX_VALUE.toLong() && raw.toDouble() == value.toDouble()) {
                "$name berada di luar rentang yang valid."
            }
            return value.toInt()
        }

        private fun JSONObject.requiredLong(name: String, minimum: Long): Long {
            val raw = opt(name)
            require(raw is Number) { "$name harus berupa angka." }
            val value = raw.toLong()
            require(value >= minimum && raw.toDouble() == value.toDouble()) {
                "$name berada di luar rentang yang valid."
            }
            return value
        }
    }
}

enum class PublicConfigSource {
    SERVER,
    CACHE,
    FALLBACK
}

data class PublicLicenseConfigSnapshot(
    val config: PublicLicenseConfig,
    val source: PublicConfigSource
)

interface PublicLicenseConfigProvider {
    suspend fun load(): PublicLicenseConfigSnapshot
}

/**
 * Public purchase/trial settings are cached separately from signed license and anti-clock
 * records. These values are display-only; the Worker remains authoritative for order pricing.
 */
class AndroidPublicLicenseConfigProvider(
    context: Context,
    private val manifestUrl: String = CONFIG_URL
) : PublicLicenseConfigProvider {
    private val preferences: SharedPreferences = context.applicationContext.getSharedPreferences(
        PREFERENCES_NAME,
        Context.MODE_PRIVATE
    )

    override suspend fun load(): PublicLicenseConfigSnapshot = withContext(Dispatchers.IO) {
        val fromServer = runCatching { fetchPublicConfig(manifestUrl) }.getOrNull()
        if (fromServer != null) {
            writeCache(fromServer)
            return@withContext PublicLicenseConfigSnapshot(fromServer, PublicConfigSource.SERVER)
        }
        val cached = readCache()
        if (cached != null) {
            PublicLicenseConfigSnapshot(cached, PublicConfigSource.CACHE)
        } else {
            PublicLicenseConfigSnapshot(PublicLicenseConfig.FALLBACK, PublicConfigSource.FALLBACK)
        }
    }

    private fun fetchPublicConfig(url: String): PublicLicenseConfig {
        require(url == CONFIG_URL) { "URL konfigurasi lisensi tidak diizinkan." }
        var connection: HttpsURLConnection? = null
        try {
            connection = (URL(url).openConnection() as HttpsURLConnection).apply {
                connectTimeout = 8_000
                readTimeout = 8_000
                instanceFollowRedirects = false
                requestMethod = "GET"
                setRequestProperty("Accept", "application/json")
            }
            val code = connection.responseCode
            require(code in 200..299) {
                if (code in 300..399) {
                    "Redirect konfigurasi lisensi dihentikan demi keamanan."
                } else {
                    "Konfigurasi lisensi tidak tersedia (HTTP $code)."
                }
            }
            val output = ByteArrayOutputStream()
            connection.inputStream.use { input ->
                val buffer = ByteArray(1024)
                var total = 0
                while (true) {
                    val count = input.read(buffer)
                    if (count < 0) break
                    total += count
                    require(total <= MAX_RESPONSE_BYTES) { "Respons konfigurasi lisensi terlalu besar." }
                    output.write(buffer, 0, count)
                }
            }
            return PublicLicenseConfig.parseEnvelope(output.toString("UTF-8"))
        } finally {
            connection?.disconnect()
        }
    }

    private fun writeCache(config: PublicLicenseConfig) {
        preferences.edit()
            .putInt(KEY_TRIAL_DAYS, config.trialDays)
            .putInt(KEY_MONTHLY_DAYS, config.monthlyDays)
            .putInt(KEY_ANNUAL_DAYS, config.annualDays)
            .putInt(KEY_GRACE_DAYS, config.graceDays)
            .putLong(KEY_PRICE_MONTHLY, config.priceMonthly)
            .putLong(KEY_PRICE_ANNUAL, config.priceAnnual)
            .putBoolean(KEY_CONFIG_PRESENT, true)
            .apply()
    }

    private fun readCache(): PublicLicenseConfig? {
        if (!preferences.getBoolean(KEY_CONFIG_PRESENT, false)) return null
        return runCatching {
            PublicLicenseConfig(
                trialDays = preferences.getInt(KEY_TRIAL_DAYS, -1).also { require(it >= 1) },
                monthlyDays = preferences.getInt(KEY_MONTHLY_DAYS, -1).also { require(it >= 1) },
                annualDays = preferences.getInt(KEY_ANNUAL_DAYS, -1).also { require(it >= 1) },
                graceDays = preferences.getInt(KEY_GRACE_DAYS, -1).also { require(it >= 0) },
                priceMonthly = preferences.getLong(KEY_PRICE_MONTHLY, -1L).also { require(it >= 0L) },
                priceAnnual = preferences.getLong(KEY_PRICE_ANNUAL, -1L).also { require(it >= 0L) }
            )
        }.getOrNull()
    }

    companion object {
        const val CONFIG_URL = "https://berkahtigaputeri.co.id/api/config"
        const val PREFERENCES_NAME = "berkah_pos_public_license_config"
        private const val MAX_RESPONSE_BYTES = 16 * 1024
        private const val KEY_CONFIG_PRESENT = "config_present"
        private const val KEY_TRIAL_DAYS = "trial_days"
        private const val KEY_MONTHLY_DAYS = "monthly_days"
        private const val KEY_ANNUAL_DAYS = "annual_days"
        private const val KEY_GRACE_DAYS = "grace_days"
        private const val KEY_PRICE_MONTHLY = "price_monthly"
        private const val KEY_PRICE_ANNUAL = "price_annual"
    }
}
