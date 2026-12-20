package id.berkahtigaputeri.basicpos.licensing

import id.berkahtigaputeri.basicpos.domain.licensing.DeviceCondition
import id.berkahtigaputeri.basicpos.domain.licensing.LicenseEntitlement
import id.berkahtigaputeri.basicpos.domain.licensing.LicenseState
import id.berkahtigaputeri.basicpos.ui.licensing.LicenseStatusPresentation
import org.junit.Assert.assertEquals
import org.junit.Test

class LicenseStatusPresentationTest {
    @Test
    fun eachOfTheSevenSsotStatesHasOneExplicitLabel() {
        assertEquals("Belum diaktivasi", LicenseStatusPresentation.label(LicenseState.NOT_FOUND))
        assertEquals("Trial aktif", LicenseStatusPresentation.label(LicenseState.TRIAL_ACTIVE))
        assertEquals("Aktif", LicenseStatusPresentation.label(LicenseState.ACTIVE))
        assertEquals(
            "Kedaluwarsa • grace informasi perpanjangan",
            LicenseStatusPresentation.label(LicenseState.EXPIRED_GRACE)
        )
        assertEquals("Kedaluwarsa", LicenseStatusPresentation.label(LicenseState.EXPIRED))
        assertEquals("Lisensi tidak valid", LicenseStatusPresentation.label(LicenseState.INVALID))
        assertEquals(
            "CLOCK_TAMPERED • waktu perangkat perlu diverifikasi",
            LicenseStatusPresentation.label(LicenseState.CLOCK_TAMPERED)
        )
    }

    @Test
    fun formatsActiveUntilAsIndonesianUtcCalendarDateWithoutTimezoneShift() {
        assertEquals(
            "23 Des 2026",
            LicenseStatusPresentation.formatActiveUntilUtc("2026-12-23")
        )
    }

    @Test
    fun unavailableHwidIsShownAsDeviceConditionNotASeparateLicenseState() {
        val entitlement = LicenseEntitlement(
            status = LicenseState.INVALID,
            deviceCondition = DeviceCondition.HWID_UNAVAILABLE,
            message = "HWID is unavailable"
        )
        assertEquals("HWID_UNAVAILABLE", LicenseStatusPresentation.label(entitlement))
        assertEquals("Lisensi tidak valid", LicenseStatusPresentation.label(LicenseState.INVALID))
    }
}
