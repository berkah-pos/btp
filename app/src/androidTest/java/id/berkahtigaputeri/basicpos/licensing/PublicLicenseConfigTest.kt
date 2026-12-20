package id.berkahtigaputeri.basicpos.licensing

import androidx.test.ext.junit.runners.AndroidJUnit4
import id.berkahtigaputeri.basicpos.data.licensing.PublicLicenseConfig
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class PublicLicenseConfigTest {
    @Test
    fun parsesAllPublicValuesFromConfigEnvelope() {
        val config = PublicLicenseConfig.parseEnvelope(
            """{"ok":true,"data":{"trial_days":10,"monthly_days":31,"annual_days":366,"grace_days":4,"price_monthly":105000,"price_annual":1050000,"server_time_utc":"2026-12-20T00:00:00Z"}}"""
        )

        assertEquals(10, config.trialDays)
        assertEquals(31, config.monthlyDays)
        assertEquals(366, config.annualDays)
        assertEquals(4, config.graceDays)
        assertEquals(105_000L, config.priceMonthly)
        assertEquals(1_050_000L, config.priceAnnual)
    }

    @Test
    fun rejectsIncompleteConfigInsteadOfSilentlyUsingHardcodedPrices() {
        assertThrows(IllegalArgumentException::class.java) {
            PublicLicenseConfig.parseEnvelope(
                """{"ok":true,"data":{"trial_days":7,"monthly_days":30,"annual_days":365,"grace_days":3,"price_monthly":99900}}"""
            )
        }
    }

    @Test
    fun fallbackIsExplicitlyTheSpecifiedOfflineEstimate() {
        assertEquals(7, PublicLicenseConfig.FALLBACK.trialDays)
        assertEquals(30, PublicLicenseConfig.FALLBACK.monthlyDays)
        assertEquals(365, PublicLicenseConfig.FALLBACK.annualDays)
        assertEquals(3, PublicLicenseConfig.FALLBACK.graceDays)
        assertEquals(99_900L, PublicLicenseConfig.FALLBACK.priceMonthly)
        assertEquals(999_000L, PublicLicenseConfig.FALLBACK.priceAnnual)
    }
}
