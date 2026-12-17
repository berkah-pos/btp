package id.berkahtigaputeri.basicpos.licensing

import id.berkahtigaputeri.basicpos.data.licensing.LicenseFileNamePolicy
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LicenseFileNamePolicyTest {
    @Test
    fun acceptsBtplicExtensionRegardlessOfCaseAndProviderMime() {
        assertTrue(LicenseFileNamePolicy.accepts("BERKAH-POS.BTPLIC"))
        assertTrue(LicenseFileNamePolicy.accepts("license.btplic"))
    }

    @Test
    fun rejectsOtherExtensionsAndAmbiguousNames() {
        assertFalse(LicenseFileNamePolicy.accepts(null))
        assertFalse(LicenseFileNamePolicy.accepts(""))
        assertFalse(LicenseFileNamePolicy.accepts("license.txt"))
        assertFalse(LicenseFileNamePolicy.accepts("license.btpbackup"))
        assertFalse(LicenseFileNamePolicy.accepts("../license.btplic"))
    }
}
