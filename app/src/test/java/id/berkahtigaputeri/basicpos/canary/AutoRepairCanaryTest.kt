package id.berkahtigaputeri.basicpos.canary

import org.junit.Assert.assertEquals
import org.junit.Test

class AutoRepairCanaryTest {
    @Test
    fun stateReportsReady() {
        assertEquals("ready", AutoRepairCanary.state())
    }
}
