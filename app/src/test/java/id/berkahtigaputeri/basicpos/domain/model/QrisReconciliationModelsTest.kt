package id.berkahtigaputeri.basicpos.domain.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class QrisReconciliationModelsTest {
    @Test
    fun manualBatchCanOmitFileMetadata() {
        val batch = QrisStatementBatch(
            id = 0L,
            provider = "BRI",
            sourceType = StatementSourceType.MANUAL,
            importedAtEpochMillis = 1_800_000_000_000L,
            totalEntries = 1,
            validEntries = 0,
            invalidEntries = 0
        )

        assertNull(batch.fileName)
        assertNull(batch.contentHash)
    }

    @Test
    fun statementEntryExposesCanonicalProviderFieldsWithoutDuplicatingStoredValues() {
        val entry = QrisStatementEntry(
            id = 1L,
            batchId = 2L,
            provider = "BRI",
            providerTransactionId = "REF-001",
            retrievalReferenceNumber = "RRN-001",
            merchantId = "MID-001",
            amountRupiah = 9_007_199_254_740L,
            currencyCode = "IDR",
            transactionAtEpochMillis = 1_800_000_000_000L,
            providerStatus = ProviderTransactionStatus.SUCCESS,
            matchingStatus = ReconciliationStatus.UNMATCHED,
            originalProviderStatusText = "Successful"
        )

        assertEquals("REF-001", entry.providerTransactionReference)
        assertEquals("RRN-001", entry.rrn)
        assertEquals("IDR", entry.currency)
        assertEquals(1_800_000_000_000L, entry.providerTransactionDateTimeEpochMillis)
        assertEquals(ProviderTransactionStatus.SUCCESS, entry.normalizedProviderStatus)
        assertEquals("Successful", entry.originalProviderStatusText)
    }

    @Test
    fun candidateSuggestionIsNeverPaymentConfirmation() {
        val candidate = QrisReconciliationCandidate(
            saleId = 12L,
            transactionNumber = "POS-0012",
            saleAmountRupiah = 25_000L,
            saleDate = "2026-12-09 10:00",
            saleAtEpochMillis = 1_800_000_000_000L,
            matchType = QrisCandidateMatchType.AMOUNT_AND_TIME_SUGGESTION
        )

        assertEquals(12L, candidate.posTransactionId)
        assertEquals(25_000L, candidate.saleTotalRupiah)
        assertFalse(candidate.isPaymentConfirmed)
        assertTrue(candidate.matchSuggestionWarning.isNotBlank())
    }

    @Test
    fun reconciliationResultExposesSuccessfulRecordIdentifier() {
        val reconciliation = QrisReconciliation(
            id = 42L,
            saleId = 12L,
            statementEntryId = 7L,
            verificationMethod = VerificationMethod.STATEMENT_IMPORT,
            reconciledAtEpochMillis = 1_800_000_000_000L
        )
        val result = QrisReconciliationResult(
            success = true,
            verificationMetadata = reconciliation
        )

        assertTrue(result.success)
        assertEquals(42L, result.reconciliationId)
        assertEquals(12L, reconciliation.posTransactionId)
        assertNull(result.error)
    }
}
