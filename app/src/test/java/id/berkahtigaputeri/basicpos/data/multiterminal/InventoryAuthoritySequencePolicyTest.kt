package id.berkahtigaputeri.basicpos.data.multiterminal

import org.junit.Assert.assertEquals
import org.junit.Test

class InventoryAuthoritySequencePolicyTest {
    @Test
    fun acceptsContiguousPageAndReportsBoundedContinuationSeparately() {
        assertEquals(
            InventoryAuthoritySequenceDecision.CONTIGUOUS,
            InventoryAuthoritySequencePolicy.evaluatePage(4, 10, 4, 10, 14, listOf(11, 12, 13, 14), 4)
        )
    }

    @Test
    fun rejectsSequenceGapAndCursorMismatch() {
        assertEquals(
            InventoryAuthoritySequenceDecision.GAP,
            InventoryAuthoritySequencePolicy.evaluatePage(4, 10, 4, 10, 13, listOf(11, 13))
        )
        assertEquals(
            InventoryAuthoritySequenceDecision.CURSOR_MISMATCH,
            InventoryAuthoritySequencePolicy.evaluatePage(4, 10, 4, 9, 13, listOf(10, 11))
        )
    }

    @Test
    fun epochChangeDoesNotReuseAnExistingEpochCursor() {
        assertEquals(
            InventoryAuthoritySequenceDecision.WRONG_EPOCH,
            InventoryAuthoritySequencePolicy.evaluatePage(5, 0, 4, 0, 10, listOf(1))
        )
        assertEquals(
            InventoryAuthoritySequenceDecision.CONTIGUOUS,
            InventoryAuthoritySequencePolicy.evaluatePage(5, 0, 5, 0, 1, listOf(1))
        )
    }

    @Test
    fun rejectsOversizedPagesAndRegressingHighWater() {
        assertEquals(
            InventoryAuthoritySequenceDecision.PAGE_TOO_LARGE,
            InventoryAuthoritySequencePolicy.evaluatePage(4, 0, 4, 0, 3, listOf(1, 2, 3), 2)
        )
        assertEquals(
            InventoryAuthoritySequenceDecision.HIGH_WATER_REGRESSION,
            InventoryAuthoritySequencePolicy.evaluatePage(4, 3, 4, 3, 2, emptyList())
        )
    }

    @Test
    fun emptyPageIsValidOnlyAtTheHighWaterMark() {
        assertEquals(
            InventoryAuthoritySequenceDecision.CONTIGUOUS,
            InventoryAuthoritySequencePolicy.evaluatePage(4, 3, 4, 3, 3, emptyList())
        )
        assertEquals(
            InventoryAuthoritySequenceDecision.GAP,
            InventoryAuthoritySequencePolicy.evaluatePage(4, 3, 4, 3, 4, emptyList())
        )
    }
}
