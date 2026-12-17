package id.berkahtigaputeri.basicpos.licensing

import id.berkahtigaputeri.basicpos.data.licensing.HttpLicenseActivationApi
import id.berkahtigaputeri.basicpos.data.licensing.LicenseServiceStatus
import org.junit.Assert.assertEquals
import org.junit.Test

class LicenseServiceStatusTest {
    @Test
    fun recognizesTrialLifecycleAndServerErrorStates() {
        assertEquals(
            LicenseServiceStatus.PENDING_VERIFICATION,
            HttpLicenseActivationApi.parseLicenseServiceStatus("PENDING_VERIFICATION", 200)
        )
        assertEquals(
            LicenseServiceStatus.TRIAL_ALREADY_USED,
            HttpLicenseActivationApi.parseLicenseServiceStatus("TRIAL_ALREADY_USED", 409)
        )
        assertEquals(
            LicenseServiceStatus.EMAIL_NOT_VERIFIED,
            HttpLicenseActivationApi.parseLicenseServiceStatus("EMAIL_NOT_VERIFIED", 403)
        )
        assertEquals(
            LicenseServiceStatus.RATE_LIMITED,
            HttpLicenseActivationApi.parseLicenseServiceStatus("ANY", 429)
        )
        assertEquals(
            LicenseServiceStatus.UNKNOWN_ERROR,
            HttpLicenseActivationApi.parseLicenseServiceStatus("UNRECOGNIZED", 200)
        )
    }
}
