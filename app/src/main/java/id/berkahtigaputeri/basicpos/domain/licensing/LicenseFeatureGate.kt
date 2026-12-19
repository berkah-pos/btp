package id.berkahtigaputeri.basicpos.domain.licensing

object LicenseFeatureGate {
    private val readOnlyFeatures = setOf(
        LicenseFeature.VIEW_PRODUCTS,
        LicenseFeature.VIEW_TRANSACTIONS,
        LicenseFeature.VIEW_REPORTS,
        LicenseFeature.EXPORT_DATA,
        LicenseFeature.CREATE_BACKUP,
        LicenseFeature.RESTORE_BACKUP,
        LicenseFeature.VIEW_LICENSE,
        LicenseFeature.OPEN_ACTIVATION
    )

    fun isAllowed(status: LicenseStatus, feature: LicenseFeature): Boolean {
        if (feature in readOnlyFeatures) return true
        return status == LicenseStatus.ACTIVE || status == LicenseStatus.TRIAL_ACTIVE
    }

    fun denialMessage(status: LicenseStatus): String = when (status) {
        LicenseStatus.EXPIRED_GRACE ->
            "Lisensi telah kedaluwarsa. Masa grace hanya untuk informasi perpanjangan; operasi penulisan tetap terkunci."
        LicenseStatus.EXPIRED ->
            "Lisensi telah kedaluwarsa. Data dan laporan tetap dapat dilihat, diekspor, dicadangkan, dan dipulihkan."
        LicenseStatus.CLOCK_TAMPERED, LicenseStatus.CLOCK_ROLLBACK ->
            "Tanggal perangkat tidak valid atau terdeteksi mundur. Operasi penulisan dikunci sampai jam diperbaiki dan pemeriksaan online berhasil."
        LicenseStatus.CLOCK_STATE_UNAVAILABLE ->
            "Status keamanan waktu tidak dapat diverifikasi. Operasi penulisan dikunci."
        LicenseStatus.HWID_UNAVAILABLE ->
            "Identitas perangkat tidak tersedia. Aktivasi lisensi tidak dapat diverifikasi."
        LicenseStatus.HWID_MISMATCH ->
            "Lisensi ini terikat pada perangkat lain."
        LicenseStatus.SIGNATURE_INVALID ->
            "Tanda tangan lisensi tidak valid."
        LicenseStatus.PUBLIC_KEY_NOT_CONFIGURED ->
            "Kunci verifikasi lisensi belum dikonfigurasi."
        LicenseStatus.INVALID, LicenseStatus.INVALID_PAYLOAD ->
            "Data lisensi tidak valid."
        LicenseStatus.NOT_FOUND, LicenseStatus.NOT_ACTIVATED ->
            "BERKAH POS belum diaktivasi. Lakukan aktivasi lisensi sebelum mencatat perubahan usaha."
        LicenseStatus.ACTIVE, LicenseStatus.TRIAL_ACTIVE ->
            "Operasi diizinkan."
    }
}
