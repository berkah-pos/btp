package id.berkahtigaputeri.basicpos.domain.licensing

import org.json.JSONObject

data class LicensePublicConfig(
    val trialDays: Int,
    val monthlyDays: Int,
    val annualDays: Int,
    val graceDays: Int,
    val priceMonthly: Long,
    val priceAnnual: Long,
    val serverTimeUtc: String? = null,
    val isEstimate: Boolean = false
) {
    fun toCacheJson(): String = JSONObject()
        .put("trial_days", trialDays)
        .put("monthly_days", monthlyDays)
        .put("annual_days", annualDays)
        .put("grace_days", graceDays)
        .put("price_monthly", priceMonthly)
        .put("price_annual", priceAnnual)
        .put("server_time_utc", serverTimeUtc ?: JSONObject.NULL)
        .toString()

    fun forOfflineCache(): LicensePublicConfig = copy(serverTimeUtc = null, isEstimate = false)

    companion object {
        val FALLBACK = LicensePublicConfig(
            trialDays = 7,
            monthlyDays = 30,
            annualDays = 365,
            graceDays = 3,
            priceMonthly = 99_900L,
            priceAnnual = 999_000L,
            isEstimate = true
        )

        fun fromCacheJson(value: String): LicensePublicConfig {
            val json = JSONObject(value)
            return validate(
                trialDays = json.getInt("trial_days"),
                monthlyDays = json.getInt("monthly_days"),
                annualDays = json.getInt("annual_days"),
                graceDays = json.getInt("grace_days"),
                priceMonthly = json.getLong("price_monthly"),
                priceAnnual = json.getLong("price_annual"),
                serverTimeUtc = json.optString("server_time_utc")
                    .takeIf { it.isNotBlank() && it != "null" }
            )
        }

        fun fromServerJson(value: String): LicensePublicConfig {
            val json = JSONObject(value)
            return validate(
                trialDays = json.getInt("trial_days"),
                monthlyDays = json.getInt("monthly_days"),
                annualDays = json.getInt("annual_days"),
                graceDays = json.getInt("grace_days"),
                priceMonthly = json.getLong("price_monthly"),
                priceAnnual = json.getLong("price_annual"),
                serverTimeUtc = json.getString("server_time_utc")
            )
        }

        private fun validate(
            trialDays: Int,
            monthlyDays: Int,
            annualDays: Int,
            graceDays: Int,
            priceMonthly: Long,
            priceAnnual: Long,
            serverTimeUtc: String?
        ): LicensePublicConfig {
            require(trialDays in 1..30) { "trial_days harus 1 sampai 30." }
            require(monthlyDays in 1..90) { "monthly_days harus 1 sampai 90." }
            require(annualDays in 1..730) { "annual_days harus 1 sampai 730." }
            require(graceDays in 0..30) { "grace_days harus 0 sampai 30." }
            require(priceMonthly >= 0L && priceAnnual >= 0L) { "Harga config tidak boleh negatif." }
            require(!serverTimeUtc.isNullOrBlank() && serverTimeUtc.length <= 64) {
                "server_time_utc tidak valid."
            }
            val date = serverTimeUtc!!.take(10)
            require(date.matches(Regex("[0-9]{4}-[0-9]{2}-[0-9]{2}"))) {
                "server_time_utc harus memuat tanggal ISO UTC."
            }
            return LicensePublicConfig(
                trialDays, monthlyDays, annualDays, graceDays,
                priceMonthly, priceAnnual, serverTimeUtc, false
            )
        }
    }
}
