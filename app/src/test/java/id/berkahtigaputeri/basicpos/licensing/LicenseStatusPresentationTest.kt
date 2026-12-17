package id.berkahtigaputeri.basicpos.licensing

import id.berkahtigaputeri.basicpos.domain.licensing.LicenseStatus
import id.berkahtigaputeri.basicpos.ui.licensing.LicenseStatusPresentation
import org.junit.Assert.assertEquals
import org.junit.Test

class LicenseStatusPresentationTest {
    @Test
    fun allChildOneStatesHaveExplicitActivationLabels() {
        assertEquals("Belum diaktivasi", LicenseStatusPresentation.label(LicenseStatus.NOT_ACTIVATED))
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
            "Data lisensi tidak valid",
            LicenseStatusPresentation.label(LicenseStatus.INVALID_PAYLOAD)
        )
        assertEquals(
            "Tanggal perangkat terdeteksi mundur",
            LicenseStatusPresentation.label(LicenseStatus.CLOCK_ROLLBACK)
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
