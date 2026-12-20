package id.berkahtigaputeri.basicpos.ui.licensing

import id.berkahtigaputeri.basicpos.domain.licensing.DeviceCondition
import id.berkahtigaputeri.basicpos.domain.licensing.LicenseEntitlement
import id.berkahtigaputeri.basicpos.domain.licensing.LicenseState
import java.text.SimpleDateFormat
import java.util.Locale
import java.util.TimeZone

object LicenseStatusPresentation {
    /**
     * exp is date-only UTC. The customer-facing "Aktif sampai" date is exp minus one day,
     * already calculated by LicenseManager; format it without local-timezone conversion.
     */
    fun formatActiveUntilUtc(date: String): String = runCatching {
        val utc = TimeZone.getTimeZone("UTC")
        val parser = SimpleDateFormat("yyyy-MM-dd", Locale.ROOT).apply {
            isLenient = false
            timeZone = utc
        }
        val parsed = parser.parse(date) ?: return@runCatching date
        SimpleDateFormat("d MMM yyyy", Locale("id", "ID")).apply {
            timeZone = utc
        }.format(parsed)
    }.getOrDefault(date)

    fun label(entitlement: LicenseEntitlement): String =
        if (entitlement.deviceCondition == DeviceCondition.HWID_UNAVAILABLE) {
            "HWID_UNAVAILABLE"
        } else {
            label(entitlement.status)
        }

    fun label(status: LicenseState): String = when (status) {
        LicenseState.NOT_FOUND -> "Belum diaktivasi"
        LicenseState.TRIAL_ACTIVE -> "Trial aktif"
        LicenseState.ACTIVE -> "Aktif"
        LicenseState.EXPIRED_GRACE -> "Kedaluwarsa • grace informasi perpanjangan"
        LicenseState.EXPIRED -> "Kedaluwarsa"
        LicenseState.INVALID -> "Lisensi tidak valid"
        LicenseState.CLOCK_TAMPERED -> "CLOCK_TAMPERED • waktu perangkat perlu diverifikasi"
    }
}
