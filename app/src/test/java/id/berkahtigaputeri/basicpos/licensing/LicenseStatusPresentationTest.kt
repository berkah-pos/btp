package id.berkahtigaputeri.basicpos.licensing

import id.berkahtigaputeri.basicpos.domain.licensing.LicenseStatus
import id.berkahtigaputeri.basicpos.ui.licensing.LicenseStatusPresentation
import org.junit.Assert.assertEquals
import org.junit.Test

class LicenseStatusPresentationTest {
    @Test
    fun allChildOneStatesHaveExplicitActivationLabels() {
        assertEquals("NOT_FOUND", LicenseStatusPresentation.label(LicenseStatus.NOT_FOUND))\n        assertEquals("NOT_FOUND", LicenseStatusPresentation.label(LicenseStatus.NOT_ACTIVATED))
        assertEquals("Trial aktif", LicenseStatusPresentation.label(LicenseStatus.TRIAL_ACTIVE))
        assertEquals("Aktif", LicenseStatusPresentation.label(LicenseStatus.ACTIVE))
        assertEquals(
            "Kedaluwarsa • grace informasi perpanjangan",
            LicenseStatusPresentation.label(LicenseStatus.EXPIRED_GRACE)
        )
        assertEquals("Kedaluwarsa", LicenseStatusPresentation.label(LicenseStatus.EXPIRED))
        assertEquals(
            "Lisensi untuk perangkat lain",
            LicenseStatusPresentation.label(LicenseStatus.HWID_MISMATCH)
        )
        assertEquals(
            "Tanda tangan tidak valid",
            LicenseStatusPresentation.label(LicenseStatus.SIGNATURE_INVALID)
        )
        assertEquals(
            "INVALID",
            LicenseStatusPresentation.label(LicenseStatus.INVALID)
        )
        assertEquals(
            "CLOCK_TAMPERED",
            LicenseStatusPresentation.label(LicenseStatus.CLOCK_TAMPERED)
        )
        assertEquals(
            "Status keamanan waktu tidak tersedia",
            LicenseStatusPresentation.label(LicenseStatus.CLOCK_STATE_UNAVAILABLE)
        )
        assertEquals(
            "Kunci publik lisensi belum dikonfigurasi",
            LicenseStatusPresentation.label(LicenseStatus.PUBLIC_KEY_NOT_CONFIGURED)
        )
        assertEquals("HWID_UNAVAILABLE", LicenseStatusPresentation.label(LicenseStatus.HWID_UNAVAILABLE))
    }
}
