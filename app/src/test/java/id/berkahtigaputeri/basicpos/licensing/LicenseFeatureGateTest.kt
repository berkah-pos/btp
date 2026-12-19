package id.berkahtigaputeri.basicpos.licensing

import id.berkahtigaputeri.basicpos.domain.licensing.LicenseFeature
import id.berkahtigaputeri.basicpos.domain.licensing.LicenseFeatureGate
import id.berkahtigaputeri.basicpos.domain.licensing.LicenseState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LicenseFeatureGateTest {
    @Test
    fun licenseStateContainsOnlySevenSsotValues() {
        assertEquals(
            setOf(
                LicenseState.NOT_FOUND,
                LicenseState.TRIAL_ACTIVE,
                LicenseState.ACTIVE,
                LicenseState.EXPIRED_GRACE,
                LicenseState.EXPIRED,
                LicenseState.INVALID,
                LicenseState.CLOCK_TAMPERED
            ),
            LicenseState.entries.toSet()
        )
    }

    @Test
    fun onlyActiveAndTrialActiveWithTrustedClockAllowWrites() {
        listOf(LicenseState.ACTIVE, LicenseState.TRIAL_ACTIVE).forEach { state ->
            assertTrue(LicenseFeatureGate.isAllowed(state, LicenseFeature.PRODUCT_WRITE, true))
            assertTrue(LicenseFeatureGate.isAllowed(state, LicenseFeature.CHECKOUT, true))
            assertTrue(LicenseFeatureGate.isAllowed(state, LicenseFeature.INVENTORY_WRITE, true))
            assertTrue(LicenseFeatureGate.isAllowed(state, LicenseFeature.FINANCE_WRITE, true))
        }
    }

    @Test
    fun writeGateDefaultsToDenyEvenForActiveStateUntilClockIsTrusted() {
        assertFalse(LicenseFeatureGate.isAllowed(LicenseState.ACTIVE, LicenseFeature.CHECKOUT))
        assertFalse(LicenseFeatureGate.isAllowed(LicenseState.TRIAL_ACTIVE, LicenseFeature.CHECKOUT))
        assertFalse(LicenseFeatureGate.isAllowed(
            LicenseState.ACTIVE,
            LicenseFeature.CHECKOUT,
            clockWriteReady = false
        ))
    }

    @Test
    fun everyNonActiveStateRejectsWritesButReadOnlyOperationsRemainAvailable() {
        listOf(
            LicenseState.NOT_FOUND,
            LicenseState.EXPIRED_GRACE,
            LicenseState.EXPIRED,
            LicenseState.INVALID,
            LicenseState.CLOCK_TAMPERED
        ).forEach { state ->
            assertFalse(LicenseFeatureGate.isAllowed(state, LicenseFeature.PRODUCT_WRITE, true))
            assertFalse(LicenseFeatureGate.isAllowed(state, LicenseFeature.CHECKOUT, true))
            assertFalse(LicenseFeatureGate.isAllowed(state, LicenseFeature.INVENTORY_WRITE, true))
            listOf(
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
            ).forEach { feature ->
                assertTrue("$state must allow $feature", LicenseFeatureGate.isAllowed(state, feature))
            }
        }
    }
}
