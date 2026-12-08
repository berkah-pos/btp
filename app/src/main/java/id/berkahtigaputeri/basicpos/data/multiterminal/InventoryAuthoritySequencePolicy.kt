package id.berkahtigaputeri.basicpos.data.multiterminal

enum class InventoryAuthoritySequenceDecision {
    CONTIGUOUS,
    WRONG_EPOCH,
    CURSOR_MISMATCH,
    HIGH_WATER_REGRESSION,
    INVALID_SEQUENCE,
    PAGE_TOO_LARGE,
    GAP
}

/** Pure ordering guard for signed authority catch-up pages. Timestamps never participate in order. */
object InventoryAuthoritySequencePolicy {
    const val MAX_CATCH_UP_PAGE_SIZE = 50

    fun evaluatePage(
        expectedEpoch: Long,
        currentSequence: Long,
        pageEpoch: Long,
        afterSequence: Long,
        highWaterSequence: Long,
        eventSequences: List<Long>,
        pageLimit: Int = MAX_CATCH_UP_PAGE_SIZE
    ): InventoryAuthoritySequenceDecision {
        if (pageEpoch != expectedEpoch) return InventoryAuthoritySequenceDecision.WRONG_EPOCH
        if (currentSequence < 0L || afterSequence < 0L || highWaterSequence < 0L ||
            eventSequences.any { it <= 0L }
        ) return InventoryAuthoritySequenceDecision.INVALID_SEQUENCE
        if (pageLimit !in 1..MAX_CATCH_UP_PAGE_SIZE || eventSequences.size > pageLimit) {
            return InventoryAuthoritySequenceDecision.PAGE_TOO_LARGE
        }
        if (afterSequence != currentSequence) return InventoryAuthoritySequenceDecision.CURSOR_MISMATCH
        if (highWaterSequence < currentSequence) return InventoryAuthoritySequenceDecision.HIGH_WATER_REGRESSION
        if (eventSequences.isEmpty()) {
            return if (highWaterSequence == currentSequence) {
                InventoryAuthoritySequenceDecision.CONTIGUOUS
            } else {
                InventoryAuthoritySequenceDecision.GAP
            }
        }
        var expected = currentSequence
        for (sequence in eventSequences) {
            if (expected == Long.MAX_VALUE) return InventoryAuthoritySequenceDecision.INVALID_SEQUENCE
            expected += 1L
            if (sequence != expected) return InventoryAuthoritySequenceDecision.GAP
        }
        if (eventSequences.last() > highWaterSequence) return InventoryAuthoritySequenceDecision.INVALID_SEQUENCE
        return InventoryAuthoritySequenceDecision.CONTIGUOUS
    }
}
