package id.berkahtigaputeri.basicpos.ui.licensing

import id.berkahtigaputeri.basicpos.domain.licensing.DeviceCondition
import id.berkahtigaputeri.basicpos.domain.licensing.LicenseEntitlement
import id.berkahtigaputeri.basicpos.domain.licensing.LicenseState

object LicenseStatusPresentation {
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
