package id.berkahtigaputeri.basicpos.ui.shared

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PermissionDenialPolicyTest {

    @Test
    fun firstDenialDoesNotImmediatelyTreatMissingRationaleAsPermanent() {
        assertFalse(
            shouldOpenApplicationSettings(
                permissionDeniedBefore = false,
                shouldShowRationale = false
            )
        )
    }

    @Test
    fun previouslyDeniedPermissionCanStillBeRequestedWhenRationaleIsAvailable() {
        assertFalse(
            shouldOpenApplicationSettings(
                permissionDeniedBefore = true,
                shouldShowRationale = true
            )
        )
    }

    @Test
    fun repeatedDenialWithoutFurtherPromptPathOffersApplicationSettings() {
        assertTrue(
            shouldOpenApplicationSettings(
                permissionDeniedBefore = true,
                shouldShowRationale = false
            )
        )
    }
}
