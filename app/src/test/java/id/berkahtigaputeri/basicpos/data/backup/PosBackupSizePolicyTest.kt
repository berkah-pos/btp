package id.berkahtigaputeri.basicpos.data.backup

import org.junit.Assert.assertThrows
import org.junit.Test

class PosBackupSizePolicyTest {
    @Test
    fun acceptsPayloadsAtOrBelowTheConfiguredLimit() {
        validatePosBackupPayloadSize(0L)
        validatePosBackupPayloadSize(POS_BACKUP_MAX_BYTES.toLong() - 1L)
        validatePosBackupPayloadSize(POS_BACKUP_MAX_BYTES.toLong())
    }

    @Test
    fun rejectsPayloadOneByteAboveTheConfiguredLimit() {
        assertThrows(IllegalArgumentException::class.java) {
            validatePosBackupPayloadSize(POS_BACKUP_MAX_BYTES.toLong() + 1L)
        }
    }

    @Test
    fun rejectsNegativePayloadSize() {
        assertThrows(IllegalArgumentException::class.java) {
            validatePosBackupPayloadSize(-1L)
        }
    }
}
