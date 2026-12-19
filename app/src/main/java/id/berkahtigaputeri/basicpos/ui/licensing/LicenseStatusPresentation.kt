package id.berkahtigaputeri.basicpos.ui.licensing

import id.berkahtigaputeri.basicpos.domain.licensing.LicenseStatus

object LicenseStatusPresentation {
    fun label(status: LicenseStatus): String = when (status) {
        LicenseStatus.NOT_FOUND, LicenseStatus.NOT_ACTIVATED -> "NOT_FOUND"
        LicenseStatus.TRIAL_ACTIVE -> "Trial aktif"
        LicenseStatus.ACTIVE -> "Aktif"
        LicenseStatus.EXPIRED_GRACE -> "Kedaluwarsa • grace informasi perpanjangan"
        LicenseStatus.EXPIRED -> "Kedaluwarsa"
        LicenseStatus.HWID_MISMATCH -> "Lisensi untuk perangkat lain"
        LicenseStatus.SIGNATURE_INVALID -> "Tanda tangan tidak valid"
        LicenseStatus.INVALID, LicenseStatus.INVALID_PAYLOAD -> "INVALID"
        LicenseStatus.CLOCK_TAMPERED, LicenseStatus.CLOCK_ROLLBACK -> "CLOCK_TAMPERED"
        LicenseStatus.CLOCK_STATE_UNAVAILABLE -> "Status keamanan waktu tidak tersedia"
        LicenseStatus.PUBLIC_KEY_NOT_CONFIGURED -> "Kunci publik lisensi belum dikonfigurasi"
        LicenseStatus.HWID_UNAVAILABLE -> "HWID_UNAVAILABLE"
    }
}
