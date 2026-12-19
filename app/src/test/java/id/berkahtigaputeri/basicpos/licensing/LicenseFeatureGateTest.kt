package id.berkahtigaputeri.basicpos.licensing

import id.berkahtigaputeri.basicpos.domain.licensing.LicenseFeature
import id.berkahtigaputeri.basicpos.domain.licensing.LicenseFeatureGate
import id.berkahtigaputeri.basicpos.domain.licensing.LicenseStatus
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LicenseFeatureGateTest {
    @Test
    fun activeAndTrialEntitlementsAllowRestrictedWrites() {
        listOf(LicenseStatus.ACTIVE, LicenseStatus.TRIAL_ACTIVE).forEach { status ->
            assertTrue(LicenseFeatureGate.isAllowed(status, LicenseFeature.PRODUCT_WRITE))
            assertTrue(LicenseFeatureGate.isAllowed(status, LicenseFeature.CHECKOUT))
            assertTrue(LicenseFeatureGate.isAllowed(status, LicenseFeature.INVENTORY_WRITE))
        }
    }

    @Test
    fun expiryGraceAndClockErrorsLockRestrictedWritesImmediately() {
        listOf(
            LicenseStatus.EXPIRED_GRACE,
            LicenseStatus.EXPIRED,
            LicenseStatus.CLOCK_TAMPERED,
            LicenseStatus.CLOCK_TAMPERED,
            LicenseStatus.CLOCK_ROLLBACK,
            LicenseStatus.CLOCK_STATE_UNAVAILABLE,
            LicenseStatus.INVALID,
            LicenseStatus.NOT_FOUND,
            LicenseStatus.HWID_MISMATCH,
            LicenseStatus.HWID_UNAVAILABLE,
            LicenseStatus.SIGNATURE_INVALID,
            LicenseStatus.NOT_ACTIVATED
        ).forEach { status ->
            assertFalse(LicenseFeatureGate.isAllowed(status, LicenseFeature.PRODUCT_WRITE))
            assertFalse(LicenseFeatureGate.isAllowed(status, LicenseFeature.CHECKOUT))
        }
    }

    @Test
    fun historicalReadExportBackupAndRestoreRemainAvailable() {
        listOf(
            LicenseStatus.NOT_FOUND,
            LicenseStatus.NOT_ACTIVATED,
            LicenseStatus.EXPIRED_GRACE,
            LicenseStatus.EXPIRED,
            LicenseStatus.CLOCK_ROLLBACK,
            LicenseStatus.CLOCK_STATE_UNAVAILABLE
        ).forEach { status ->
            assertTrue(LicenseFeatureGate.isAllowed(status, LicenseFeature.VIEW_PRODUCTS))
            assertTrue(LicenseFeatureGate.isAllowed(status, LicenseFeature.VIEW_TRANSACTIONS))
            assertTrue(LicenseFeatureGate.isAllowed(status, LicenseFeature.VIEW_REPORTS))
            assertTrue(LicenseFeatureGate.isAllowed(status, LicenseFeature.EXPORT_DATA))
            assertTrue(LicenseFeatureGate.isAllowed(status, LicenseFeature.CREATE_BACKUP))
            assertTrue(LicenseFeatureGate.isAllowed(status, LicenseFeature.RESTORE_BACKUP))
        }
    }
}
