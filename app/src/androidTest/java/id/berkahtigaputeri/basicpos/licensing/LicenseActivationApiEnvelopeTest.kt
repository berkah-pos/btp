package id.berkahtigaputeri.basicpos.licensing

import androidx.test.ext.junit.runners.AndroidJUnit4
import id.berkahtigaputeri.basicpos.data.licensing.HttpLicenseActivationApi
import id.berkahtigaputeri.basicpos.data.licensing.LicenseServiceStatus
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class LicenseActivationApiEnvelopeTest {
    @Test
    fun pendingVerificationIsReadFromStandardSuccessEnvelope() {
        val response = HttpLicenseActivationApi.parseEnvelope(
            """{"ok":true,"data":{"status":"PENDING_VERIFICATION","message":"Cek email untuk konfirmasi."}}""",
            200
        )

        assertEquals(LicenseServiceStatus.PENDING_VERIFICATION, response.status)
    }

    @Test
    fun incompleteSuccessEnvelopeIsNotMisclassifiedAsPendingVerification() {
        val response = HttpLicenseActivationApi.parseEnvelope(
            """{"ok":true,"data":{"message":"missing status"}}""",
            200
        )

        assertEquals(LicenseServiceStatus.UNKNOWN_ERROR, response.status)
    }

    @Test
    fun trialAlreadyUsedIsKeptSeparateFromLicenseStates() {
        val response = HttpLicenseActivationApi.parseEnvelope(
            """{"ok":false,"error":{"code":"TRIAL_ALREADY_USED","message":"Trial sudah digunakan."}}""",
            403
        )

        assertEquals(LicenseServiceStatus.TRIAL_ALREADY_USED, response.status)
        assertEquals("TRIAL_ALREADY_USED", response.errorCode)
    }

    @Test
    fun trialDisabledAndRateLimitHaveExplicitStatuses() {
        val disabled = HttpLicenseActivationApi.parseEnvelope(
            """{"ok":false,"error":{"code":"TRIAL_DISABLED","message":"Trial tidak tersedia."}}""",
            403
        )
        val limited = HttpLicenseActivationApi.parseEnvelope(
            """{"ok":false,"error":{"code":"RATE_LIMITED","message":"Coba lagi nanti."}}""",
            429,
            retryAfterSeconds = 60
        )

        assertEquals(LicenseServiceStatus.TRIAL_DISABLED, disabled.status)
        assertEquals(LicenseServiceStatus.RATE_LIMITED, limited.status)
        assertEquals(60L, limited.retryAfterSeconds)
    }

    @Test
    fun statusCheckUsesPostEndpointContractNotLegacyGetRoute() {
        assertEquals("/api/license/check", HttpLicenseActivationApi.LICENSE_CHECK_PATH)
        assertEquals("/api/license/trial-request", HttpLicenseActivationApi.TRIAL_REQUEST_PATH)
        assertEquals("/api/license/verification/resend", HttpLicenseActivationApi.VERIFICATION_RESEND_PATH)
        assertEquals("/api/license/resend", HttpLicenseActivationApi.LICENSE_RESEND_PATH)
    }
}
