package id.berkahtigaputeri.basicpos.ui.shared

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PermissionDenialPolicyTest {

    @Test
    fun firstRequestDoesNotOfferSettingsBeforeAnyDenial() {
        assertFalse(
            shouldOpenApplicationSettings(
                requestWasMade = false,
                shouldShowRationale = false
            )
        )
    }

    @Test
    fun rationalePathKeepsNormalPermissionRequestAvailable() {
        assertFalse(
            shouldOpenApplicationSettings(
                requestWasMade = true,
                shouldShowRationale = true
            )
        )
    }

    @Test
    fun deniedPermissionWithoutFurtherPromptPathOffersApplicationSettings() {
        assertTrue(
            shouldOpenApplicationSettings(
                requestWasMade = true,
                shouldShowRationale = false
            )
        )
    }
}
