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
        LicenseFeature.OPEN_ACTIVATION,
        LicenseFeature.IMPORT_LICENSE,
        LicenseFeature.RENEW_LICENSE
    )

    /**
     * Default-deny engine gate. A trusted online clock initialization is an additional
     * prerequisite even when the signed entitlement itself is ACTIVE/TRIAL_ACTIVE.
     */
    fun isAllowed(
        status: LicenseState,
        feature: LicenseFeature,
        clockWriteReady: Boolean = false
    ): Boolean {
        if (feature in readOnlyFeatures) return true
        return clockWriteReady && status in setOf(LicenseState.ACTIVE, LicenseState.TRIAL_ACTIVE)
    }

    fun denialMessage(status: LicenseState): String = when (status) {
        LicenseState.NOT_FOUND ->
            "BERKAH POS belum diaktivasi. Impor lisensi atau mulai aktivasi."
        LicenseState.EXPIRED_GRACE ->
            "Lisensi telah kedaluwarsa. Masa grace hanya untuk informasi perpanjangan; operasi penulisan tetap terkunci."
        LicenseState.EXPIRED ->
            "Lisensi telah kedaluwarsa. Data dan laporan tetap dapat dilihat, diekspor, dicadangkan, dan dipulihkan."
        LicenseState.CLOCK_TAMPERED ->
            "CLOCK_TAMPERED: waktu perangkat perlu diperbaiki dan diverifikasi secara online. Operasi penulisan dikunci."
        LicenseState.INVALID ->
            "Lisensi tidak valid atau belum dapat diverifikasi. Operasi penulisan dikunci."
        LicenseState.ACTIVE, LicenseState.TRIAL_ACTIVE ->
            "Operasi diizinkan."
    }

    fun denialMessage(entitlement: LicenseEntitlement): String =
        when {
            entitlement.status == LicenseState.CLOCK_TAMPERED ->
                denialMessage(LicenseState.CLOCK_TAMPERED)
            !entitlement.clockWriteReady ->
                "Pemeriksaan waktu server pertama diperlukan sebelum fitur tulis dapat digunakan."
            else -> denialMessage(entitlement.status)
        }
}
