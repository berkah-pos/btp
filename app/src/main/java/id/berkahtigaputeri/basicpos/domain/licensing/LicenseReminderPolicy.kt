package id.berkahtigaputeri.basicpos.domain.licensing

data class LicenseReminder(
    val code: String,
    val title: String,
    val message: String
)

/** Pure reminder policy using the same date-only UTC rules as LicenseManager. */
object LicenseReminderPolicy {
    fun reminderFor(
        entitlement: LicenseEntitlement,
        todayUtc: String
    ): LicenseReminder? {
        val payload = entitlement.payload ?: return null
        if (!LicenseUtcDate.isValid(todayUtc) || !LicenseUtcDate.isValid(payload.exp)) return null
        val daysRemaining = LicenseUtcDate.daysBetween(todayUtc, payload.exp) ?: return null

        if (daysRemaining <= 0L) {
            if (entitlement.status != LicenseStatus.EXPIRED_GRACE &&
                entitlement.status != LicenseStatus.EXPIRED
            ) return null
            return LicenseReminder(
                code = "H0",
                title = "Lisensi mencapai tanggal kedaluwarsa",
                message = "Lisensi telah memasuki tanggal pertama terkunci. Operasi penulisan, termasuk kasir, tidak tersedia. Grace ${entitlement.graceDays} hari hanya untuk informasi perpanjangan."
            )
        }

        return when (daysRemaining) {
            7L -> if (payload.termDays == 7L) null else LicenseReminder(
                "H-7",
                "Lisensi berakhir dalam 7 hari",
                "Perpanjang lisensi sebelum tanggal kedaluwarsa agar operasi usaha tidak terkunci."
            )
            3L -> LicenseReminder(
                "H-3",
                "Lisensi berakhir dalam 3 hari",
                "Siapkan perpanjangan lisensi sebelum tanggal pertama terkunci."
            )
            1L -> LicenseReminder(
                "H-1",
                "Lisensi berakhir besok",
                "Perpanjang lisensi sebelum tanggal UTC berikutnya. Di WIB, tanggal UTC berganti pukul 07:00."
            )
            else -> null
        }
    }
}
