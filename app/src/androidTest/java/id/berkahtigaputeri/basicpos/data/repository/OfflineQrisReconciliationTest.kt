package id.berkahtigaputeri.basicpos.data.repository

import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import id.berkahtigaputeri.basicpos.data.local.BerkahPosDatabase
import id.berkahtigaputeri.basicpos.data.local.entity.ProductEntity
import id.berkahtigaputeri.basicpos.data.preferences.UserPreferencesRepository
import id.berkahtigaputeri.basicpos.domain.model.CheckoutLine
import id.berkahtigaputeri.basicpos.domain.model.CheckoutRequest
import id.berkahtigaputeri.basicpos.domain.model.PaymentMethod
import id.berkahtigaputeri.basicpos.domain.model.PaymentStatus
import id.berkahtigaputeri.basicpos.domain.model.ProviderTransactionStatus
import id.berkahtigaputeri.basicpos.domain.model.QrisReconciliation
import id.berkahtigaputeri.basicpos.domain.model.QrisStatementBatch
import id.berkahtigaputeri.basicpos.domain.model.QrisStatementEntry
import id.berkahtigaputeri.basicpos.domain.model.ReconciliationStatus
import id.berkahtigaputeri.basicpos.domain.model.StatementSourceType
import id.berkahtigaputeri.basicpos.domain.model.VerificationMethod
import id.berkahtigaputeri.basicpos.ui.reconciliation.QrisReconciliationViewModel
import id.berkahtigaputeri.basicpos.ui.reconciliation.QrisStatementImportStage
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.util.UUID

@RunWith(AndroidJUnit4::class)
class OfflineQrisReconciliationTest {
    private lateinit var database: BerkahPosDatabase
    private lateinit var repository: PosRepositoryImpl
    private var now = 1_765_000_000_000L
    private var configuredMerchantId: String? = "ID-MERCHANT-001"

    @Before
    fun setUp() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        database = Room.inMemoryDatabaseBuilder(context, BerkahPosDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        repository = PosRepositoryImpl(
            database = database,
            nowProvider = { now },
            configuredQrisMerchantIdProvider = { configuredMerchantId }
        )
    }

    @After
    fun tearDown() {
        database.close()
    }

    @Test
    fun pendingCheckoutPersistsSnapshotsAndDeductsStockAtomically() = runBlocking {
        val product = insertProduct("Kopi QRIS", "QRIS-PENDING-01", 7_500L, 5L)

        val receipt = repository.createPendingQrisTransaction(
            CheckoutRequest(
                lines = listOf(CheckoutLine(product.id, 2L)),
                discountRupiah = 500L,
                taxRupiah = 0L,
                paidRupiah = 0L,
                paymentMethod = PaymentMethod.QRIS_STATIC,
                paymentConfirmedByCashier = false,
                paymentStatus = PaymentStatus.PENDING_VERIFICATION
            )
        )

        assertEquals(PaymentStatus.PENDING_VERIFICATION, receipt.sale.paymentStatus)
        assertEquals(0L, receipt.sale.paidRupiah)
        assertEquals(0L, receipt.sale.changeRupiah)
        assertNull(receipt.sale.paymentReference)
        assertEquals(14_500L, receipt.sale.totalRupiah)
        assertEquals("Kopi QRIS", receipt.items.single().productName)
        assertEquals(2L, receipt.items.single().quantity)
        assertEquals(3L, database.posDao().getProductById(product.id)?.stockQuantity)

        val stored = database.posDao().getTransactionById(receipt.sale.id)
        assertNotNull(stored)
        assertEquals("PENDING_VERIFICATION", stored?.paymentStatus)
        assertEquals(0L, stored?.paidRupiah)
        assertEquals(0L, stored?.changeRupiah)
        assertNull(stored?.paymentReference)
        assertEquals(null, stored?.paymentConfirmedAtEpochMillis)
        assertEquals(1, repository.observePendingQrisTransactions().first().size)

        val normalCheckout = runCatching {
            repository.checkout(
                CheckoutRequest(
                    lines = listOf(CheckoutLine(product.id, 1L)),
                    paidRupiah = 0L,
                    paymentMethod = PaymentMethod.QRIS_STATIC,
                    paymentConfirmedByCashier = false,
                    paymentStatus = PaymentStatus.PENDING_VERIFICATION
                )
            )
        }
        assertTrue("Normal checkout must not create an unconfirmed QRIS sale.", normalCheckout.isFailure)
        assertEquals(3L, database.posDao().getProductById(product.id)?.stockQuantity)
    }

    @Test
    fun statementImportStoresOnlyValidatedUniqueRowsAndRejectsDuplicateHashes() = runBlocking {
        val first = statementEntry(
            reference = "BRI-REF-DUP-1",
            amount = 14_500L,
            merchantId = "ID-MERCHANT-001"
        )
        val duplicateInFile = first.copy(id = 0L, batchId = 0L)
        val invalid = first.copy(
            id = 0L,
            batchId = 0L,
            providerTransactionId = "",
            amountRupiah = 0L
        )

        val imported = repository.importQrisStatementBatch(
            batch = statementBatch("hash-import-001", total = 3),
            entries = listOf(first, duplicateInFile, invalid)
        )

        assertEquals(1, imported.validEntries.size)
        assertEquals(1, imported.duplicateEntries.size)
        assertEquals(1, imported.invalidEntries.size)
        assertEquals(ReconciliationStatus.UNMATCHED, imported.validEntries.single().matchingStatus)
        assertEquals(1, repository.observeImportedQrisStatementEntries().first().size)

        val duplicateReferenceFromLaterFile = repository.importQrisStatementBatch(
            batch = statementBatch("hash-import-002", total = 1),
            entries = listOf(first.copy(id = 0L, batchId = 0L))
        )
        assertTrue(duplicateReferenceFromLaterFile.validEntries.isEmpty())
        assertEquals(1, duplicateReferenceFromLaterFile.duplicateEntries.size)

        val repeatedHash = runCatching {
            repository.importQrisStatementBatch(
                batch = statementBatch("hash-import-001", total = 1),
                entries = listOf(
                    statementEntry(
                        reference = "BRI-REF-NEW",
                        amount = 1_000L,
                        merchantId = "ID-MERCHANT-001"
                    )
                )
            )
        }
        assertTrue("A previously imported content hash must be rejected.", repeatedHash.isFailure)
    }

    @Test
    fun statementBatchHistoryPersistsAuditMetadataAndRejectsDuplicateRrnWithoutChangingPayment() = runBlocking {
        val product = insertProduct("Teh QRIS Audit", "QRIS-AUDIT-01", 8_000L, 3L)
        val pending = repository.createPendingQrisTransaction(
            pendingRequest(product.id, 1L, 0L)
        )
        val first = statementEntry(
            reference = "BRI-AUDIT-REF-01",
            amount = 8_000L
        ).copy(
            provider = "BRI",
            retrievalReferenceNumber = "BRI-AUDIT-RRN-01",
            transactionAtEpochMillis = now - 1_000L
        )
        val duplicateRrn = first.copy(
            providerTransactionId = "BRI-AUDIT-REF-02",
            transactionAtEpochMillis = now + 1_000L
        )
        val unsupportedCurrency = first.copy(
            providerTransactionId = "BRI-AUDIT-REF-03",
            retrievalReferenceNumber = "BRI-AUDIT-RRN-03",
            currencyCode = "USD",
            transactionAtEpochMillis = now + 2_000L
        )

        val imported = repository.importQrisStatementBatch(
            batch = statementBatch("hash-audit-001", total = 3).copy(
                fileName = "bri-qris-audit.csv"
            ),
            entries = listOf(first, duplicateRrn, unsupportedCurrency)
        )

        assertEquals(1, imported.validEntries.size)
        assertEquals(1, imported.duplicateEntries.size)
        assertEquals(1, imported.invalidEntries.size)
        val savedBatch = repository.observeImportedQrisStatementBatches().first().single()
        assertEquals("BRI", savedBatch.provider)
        assertEquals("bri-qris-audit.csv", savedBatch.fileName)
        assertEquals(3, savedBatch.totalEntries)
        assertEquals(1, savedBatch.validEntries)
        assertEquals(2, savedBatch.invalidEntries)
        assertEquals(now - 1_000L, savedBatch.statementStartAtEpochMillis)
        assertEquals(now + 2_000L, savedBatch.statementEndAtEpochMillis)
        assertEquals(
            id.berkahtigaputeri.basicpos.domain.model.QrisStatementBatchValidationStatus.PARTIALLY_VALID,
            savedBatch.validationStatus
        )
        assertEquals(
            id.berkahtigaputeri.basicpos.domain.model.QrisStatementImportStatus.IMPORTED,
            savedBatch.importStatus
        )

        val savedEntry = repository.observeImportedQrisStatementEntries().first().single()
        assertEquals("BRI", savedEntry.provider)
        assertEquals("IDR", savedEntry.currencyCode)
        assertEquals(
            id.berkahtigaputeri.basicpos.domain.model.QrisStatementEntryValidationStatus.VALID,
            savedEntry.validationStatus
        )
        assertEquals(ReconciliationStatus.UNMATCHED, savedEntry.matchingStatus)
        assertEquals(
            PaymentStatus.PENDING_VERIFICATION,
            repository.getTransactionReceipt(pending.sale.id)?.sale?.paymentStatus
        )

        val duplicateFromAnotherBatch = repository.importQrisStatementBatch(
            batch = statementBatch("hash-audit-002", total = 1),
            entries = listOf(
                first.copy(
                    providerTransactionId = "BRI-AUDIT-REF-04",
                    retrievalReferenceNumber = "BRI-AUDIT-RRN-01"
                )
            )
        )
        assertTrue(duplicateFromAnotherBatch.validEntries.isEmpty())
        assertEquals(1, duplicateFromAnotherBatch.duplicateEntries.size)
        assertEquals(
            PaymentStatus.PENDING_VERIFICATION,
            repository.getTransactionReceipt(pending.sale.id)?.sale?.paymentStatus
        )
    }

    @Test
    fun matchingUsesAmountAndDateAndConfirmationIsAtomicAndIdempotent() = runBlocking {
        val product = insertProduct("Teh QRIS", "QRIS-MATCH-01", 10_000L, 4L)
        val pending = repository.createPendingQrisTransaction(
            pendingRequest(product.id, 1L, 0L)
        )
        val imported = repository.importQrisStatementBatch(
            batch = statementBatch("hash-match-001", total = 1),
            entries = listOf(
                statementEntry(
                    reference = "BRI-TRX-0001",
                    amount = 10_000L,
                    merchantId = "ID-MERCHANT-001"
                )
            )
        )
        val entry = imported.validEntries.single()

        val candidates = repository.findMatchingPosTransactionCandidates(entry)
        assertEquals(1, candidates.size)
        assertEquals(pending.sale.id, candidates.single().saleId)
        assertTrue(candidates.single().matchWarnings.isEmpty())

        val request = QrisReconciliation(
            id = 0L,
            saleId = pending.sale.id,
            statementEntryId = entry.id,
            verificationMethod = VerificationMethod.STATEMENT_IMPORT,
            reconciledAtEpochMillis = now
        )
        val result = repository.confirmQrisReconciliation(request)
        assertTrue(result.error.orEmpty(), result.success)
        assertEquals(PaymentStatus.PAID, result.reconciledTransaction?.paymentStatus)
        assertEquals(10_000L, result.reconciledTransaction?.paidRupiah)
        assertEquals(0L, result.reconciledTransaction?.changeRupiah)
        assertEquals("BRI-TRX-0001", result.reconciledTransaction?.paymentReference)
        assertEquals(now, result.reconciledTransaction?.paymentConfirmedAtEpochMillis)
        assertNotNull(result.verificationMetadata)

        val retried = repository.confirmQrisReconciliation(request)
        assertTrue(retried.error.orEmpty(), retried.success)
        assertEquals(result.verificationMetadata?.id, retried.verificationMetadata?.id)
        assertEquals(1, database.posDao().getQrisReconciliationHistory().size)
        assertEquals(PaymentStatus.PAID, repository.getTransactionReceipt(pending.sale.id)?.sale?.paymentStatus)
        assertTrue(
            repository.observeImportedQrisStatementEntries().first()
                .single { it.id == entry.id }.matchingStatus == ReconciliationStatus.MATCHED
        )

        // Reusing a reconciled statement entry for another pending sale is never idempotent.
        val secondPending = repository.createPendingQrisTransaction(
            pendingRequest(product.id, 1L, 0L)
        )
        val reusedEntry = repository.confirmQrisReconciliation(
            request.copy(saleId = secondPending.sale.id)
        )
        assertFalse(reusedEntry.success)
        assertEquals(PaymentStatus.PENDING_VERIFICATION, secondPending.sale.paymentStatus)
        assertEquals(1, database.posDao().getQrisReconciliationHistory().size)
    }


    @Test
    fun candidateLookupRejectsStatementsOutsideDateWindowAndAlreadyReconciledEntries() = runBlocking {
        val product = insertProduct("QRIS Date Window", "QRIS-DATE-01", 5_000L, 4L)
        val pending = repository.createPendingQrisTransaction(
            pendingRequest(product.id, 1L, 0L)
        )

        val outsideWindow = repository.importQrisStatementBatch(
            batch = statementBatch("hash-date-window-outside", total = 1),
            entries = listOf(
                statementEntry("BRI-OUTSIDE-DATE", 5_000L).copy(
                    transactionAtEpochMillis = now + (3L * 24L * 60L * 60L * 1_000L)
                )
            )
        ).validEntries.single()
        assertTrue(repository.findMatchingPosTransactionCandidates(outsideWindow).isEmpty())
        assertEquals(
            PaymentStatus.PENDING_VERIFICATION,
            repository.getTransactionReceipt(pending.sale.id)?.sale?.paymentStatus
        )

        val matchingEntry = repository.importQrisStatementBatch(
            batch = statementBatch("hash-date-window-inside", total = 1),
            entries = listOf(statementEntry("BRI-INSIDE-DATE", 5_000L))
        ).validEntries.single()
        assertEquals(
            pending.sale.id,
            repository.findMatchingPosTransactionCandidates(matchingEntry).single().saleId
        )
        val confirmed = repository.confirmQrisReconciliation(
            QrisReconciliation(
                id = 0L,
                saleId = pending.sale.id,
                statementEntryId = matchingEntry.id,
                verificationMethod = VerificationMethod.STATEMENT_IMPORT,
                reconciledAtEpochMillis = now
            )
        )
        assertTrue(confirmed.error.orEmpty(), confirmed.success)
        assertTrue(repository.findMatchingPosTransactionCandidates(matchingEntry).isEmpty())
    }

    @Test
    fun providerStatusAndMerchantMismatchCannotConfirmPayment() = runBlocking {
        val product = insertProduct("Susu QRIS", "QRIS-STATUS-01", 8_000L, 3L)
        val pending = repository.createPendingQrisTransaction(
            pendingRequest(product.id, 1L, 0L)
        )
        val imported = repository.importQrisStatementBatch(
            batch = statementBatch("hash-status-001", total = 6),
            entries = listOf(
                statementEntry(
                    reference = "BRI-FAILED-001",
                    amount = 8_000L,
                    status = ProviderTransactionStatus.FAILED
                ),
                statementEntry(
                    reference = "BRI-MERCHANT-001",
                    amount = 8_000L,
                    merchantId = "ID-MERCHANT-OTHER"
                ),
                statementEntry(
                    reference = "BRI-WRONG-AMOUNT-001",
                    amount = 8_001L
                ),
                statementEntry(
                    reference = "BRI-REVERSED-001",
                    amount = 8_000L,
                    status = ProviderTransactionStatus.REVERSED
                ),
                statementEntry(
                    reference = "BRI-PENDING-001",
                    amount = 8_000L,
                    status = ProviderTransactionStatus.PENDING
                ),
                statementEntry(
                    reference = "BRI-UNKNOWN-001",
                    amount = 8_000L,
                    status = ProviderTransactionStatus.UNKNOWN
                )
            )
        )
        val failedProvider = imported.validEntries[0]
        val badMerchant = imported.validEntries[1]
        val wrongAmount = imported.validEntries[2]
        val reversedProvider = imported.validEntries[3]
        val pendingProvider = imported.validEntries[4]
        val unknownProvider = imported.validEntries[5]
        assertTrue(repository.findMatchingPosTransactionCandidates(wrongAmount).isEmpty())

        val providerResult = repository.confirmQrisReconciliation(
            QrisReconciliation(
                id = 0L,
                saleId = pending.sale.id,
                statementEntryId = failedProvider.id,
                verificationMethod = VerificationMethod.STATEMENT_IMPORT,
                reconciledAtEpochMillis = now
            )
        )
        assertFalse(providerResult.success)

        val merchantResult = repository.confirmQrisReconciliation(
            QrisReconciliation(
                id = 0L,
                saleId = pending.sale.id,
                statementEntryId = badMerchant.id,
                verificationMethod = VerificationMethod.STATEMENT_IMPORT,
                reconciledAtEpochMillis = now
            )
        )
        assertFalse(merchantResult.success)
        val wrongAmountResult = repository.confirmQrisReconciliation(
            QrisReconciliation(
                id = 0L,
                saleId = pending.sale.id,
                statementEntryId = wrongAmount.id,
                verificationMethod = VerificationMethod.STATEMENT_IMPORT,
                reconciledAtEpochMillis = now
            )
        )
        assertFalse(wrongAmountResult.success)
        listOf(reversedProvider, pendingProvider, unknownProvider).forEach { invalidProvider ->
            val invalidResult = repository.confirmQrisReconciliation(
                QrisReconciliation(
                    id = 0L,
                    saleId = pending.sale.id,
                    statementEntryId = invalidProvider.id,
                    verificationMethod = VerificationMethod.STATEMENT_IMPORT,
                    reconciledAtEpochMillis = now
                )
            )
            assertFalse(
                "Provider status ${invalidProvider.providerStatus} must not confirm payment.",
                invalidResult.success
            )
        }
        assertEquals(
            PaymentStatus.PENDING_VERIFICATION,
            repository.getTransactionReceipt(pending.sale.id)?.sale?.paymentStatus
        )
        assertEquals(0, database.posDao().getQrisReconciliationHistory().size)
    }

    @Test
    fun suppliedMerchantIdFailsClosedUntilConfiguredAndMatchesExactly() = runBlocking {
        val product = insertProduct("Roti QRIS", "QRIS-MERCHANT-01", 6_000L, 2L)
        val pending = repository.createPendingQrisTransaction(
            pendingRequest(product.id, 1L, 0L)
        )
        val imported = repository.importQrisStatementBatch(
            batch = statementBatch("hash-merchant-001", total = 1),
            entries = listOf(
                statementEntry(
                    reference = "BRI-MERCHANT-MATCH",
                    amount = 6_000L,
                    merchantId = "ID-MERCHANT-001"
                )
            )
        )
        val entry = imported.validEntries.single()

        configuredMerchantId = null
        val candidatesWithoutConfig = repository.findMatchingPosTransactionCandidates(entry)
        assertTrue(candidatesWithoutConfig.single().matchWarnings.isNotEmpty())
        val blocked = repository.confirmQrisReconciliation(
            QrisReconciliation(
                id = 0L,
                saleId = pending.sale.id,
                statementEntryId = entry.id,
                verificationMethod = VerificationMethod.STATEMENT_IMPORT,
                reconciledAtEpochMillis = now
            )
        )
        assertFalse(blocked.success)

        configuredMerchantId = "ID-MERCHANT-001"
        val allowed = repository.confirmQrisReconciliation(
            QrisReconciliation(
                id = 0L,
                saleId = pending.sale.id,
                statementEntryId = entry.id,
                verificationMethod = VerificationMethod.STATEMENT_IMPORT,
                reconciledAtEpochMillis = now
            )
        )
        assertTrue(allowed.error.orEmpty(), allowed.success)
        assertEquals(PaymentStatus.PAID, allowed.reconciledTransaction?.paymentStatus)
    }

    @Test
    fun merchantIdentifierIsPersistedLocallyAndCanBeCleared() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val preferences = UserPreferencesRepository(
            context = context,
            dataStoreName = "qris-merchant-id-test-${UUID.randomUUID()}"
        )

        preferences.setStaticQrisMerchantId("  ID-MERCHANT-TEST  ")
        assertEquals("ID-MERCHANT-TEST", preferences.staticQrisConfiguration.first().merchantId)

        preferences.setStaticQrisMerchantId("  ")
        assertNull(preferences.staticQrisConfiguration.first().merchantId)
    }

    @Test
    fun manualStatementEntryRejectsMissingProvider() = runBlocking {
        val missingProvider = statementEntry(
            reference = "NO-PROVIDER-REF",
            amount = 5_000L
        ).copy(provider = null)

        val result = runCatching {
            repository.createManualQrisStatementEntry(missingProvider)
        }

        assertTrue("A manual statement entry must identify its actual provider.", result.isFailure)
        assertTrue(repository.observeImportedQrisStatementEntries().first().isEmpty())
        assertTrue(repository.observeImportedQrisStatementBatches().first().isEmpty())
    }

    @Test
    fun manualStatementEntryIsPersistedAndCanBeReconciledWithManualVerificationMethod() = runBlocking {
        val product = insertProduct("Air QRIS", "QRIS-MANUAL-01", 3_000L, 3L)
        val pending = repository.createPendingQrisTransaction(
            pendingRequest(product.id, 1L, 0L)
        )
        val input = statementEntry(
            reference = "MANUAL-REF-001",
            amount = 3_000L,
            status = ProviderTransactionStatus.SUCCESS
        ).copy(provider = "BRI")
        val manualEntry = repository.createManualQrisStatementEntry(input)
        val repeatedManualEntry = repository.createManualQrisStatementEntry(input)

        assertEquals(manualEntry.id, repeatedManualEntry.id)
        assertEquals("BRI", manualEntry.provider)
        assertEquals(1, repository.observeImportedQrisStatementEntries().first().size)

        val result = repository.confirmQrisReconciliation(
            QrisReconciliation(
                id = 0L,
                saleId = pending.sale.id,
                statementEntryId = manualEntry.id,
                verificationMethod = VerificationMethod.MANUAL_STATEMENT_ENTRY,
                reconciledAtEpochMillis = now
            )
        )
        assertTrue(result.error.orEmpty(), result.success)
        assertEquals(PaymentStatus.PAID, result.reconciledTransaction?.paymentStatus)
        assertEquals("MANUAL-REF-001", result.reconciledTransaction?.paymentReference)
    }


    @Test
    fun manualStatementEntryRejectsInvalidFieldsAndConflictingReferenceReuse() = runBlocking {
        val valid = statementEntry(
            reference = "MANUAL-VALIDATION-REF",
            amount = 5_000L
        ).copy(provider = "BRI")

        val invalidEntries = listOf(
            valid.copy(provider = null),
            valid.copy(providerTransactionId = ""),
            valid.copy(amountRupiah = 0L),
            valid.copy(amountRupiah = -1L),
            valid.copy(currencyCode = "USD"),
            valid.copy(transactionAtEpochMillis = 0L)
        )
        invalidEntries.forEach { invalid ->
            assertTrue(
                "Invalid manual entry must be rejected: $invalid",
                runCatching {
                    repository.createManualQrisStatementEntry(invalid)
                }.isFailure
            )
        }
        assertTrue(repository.observeImportedQrisStatementEntries().first().isEmpty())
        assertTrue(repository.observeImportedQrisStatementBatches().first().isEmpty())

        val saved = repository.createManualQrisStatementEntry(valid)
        val conflictingReuse = runCatching {
            repository.createManualQrisStatementEntry(
                valid.copy(amountRupiah = valid.amountRupiah + 1L)
            )
        }
        assertTrue("A reused reference with different transaction facts must be rejected.", conflictingReuse.isFailure)
        assertEquals(1, repository.observeImportedQrisStatementEntries().first().size)
        assertEquals(saved.id, repository.observeImportedQrisStatementEntries().first().single().id)
    }

    @Test
    fun importManualEntryAndCandidateLookupNeverMarkPendingPaymentPaid() = runBlocking {
        val product = insertProduct("QRIS Payment Guard", "QRIS-GUARD-01", 5_000L, 4L)
        val pending = repository.createPendingQrisTransaction(
            pendingRequest(product.id, 1L, 0L)
        )
        val imported = repository.importQrisStatementBatch(
            batch = statementBatch("hash-payment-guard-001", total = 1),
            entries = listOf(statementEntry("BRI-GUARD-IMPORT", 5_000L))
        )
        assertEquals(1, imported.validEntries.size)
        assertEquals(
            PaymentStatus.PENDING_VERIFICATION,
            repository.getTransactionReceipt(pending.sale.id)?.sale?.paymentStatus
        )

        val manual = repository.createManualQrisStatementEntry(
            statementEntry("BRI-GUARD-MANUAL", 5_000L).copy(provider = "BRI")
        )
        assertTrue(manual.id > 0L)
        assertEquals(
            PaymentStatus.PENDING_VERIFICATION,
            repository.getTransactionReceipt(pending.sale.id)?.sale?.paymentStatus
        )

        val candidates = repository.findMatchingPosTransactionCandidates(imported.validEntries.single())
        assertTrue(candidates.any { it.saleId == pending.sale.id })
        assertEquals(
            PaymentStatus.PENDING_VERIFICATION,
            repository.getTransactionReceipt(pending.sale.id)?.sale?.paymentStatus
        )
        assertTrue(database.posDao().getQrisReconciliationHistory().isEmpty())
    }

    @Test
    fun reconciliationRejectsAlreadyPaidQrisAndNonQrisTransactions() = runBlocking {
        val product = insertProduct("QRIS Invalid State", "QRIS-STATE-01", 4_000L, 5L)
        val paidQris = repository.checkout(
            CheckoutRequest(
                lines = listOf(CheckoutLine(product.id, 1L)),
                paidRupiah = 4_000L,
                paymentMethod = PaymentMethod.QRIS_STATIC,
                paymentConfirmedByCashier = true
            )
        )
        val paidCash = repository.checkout(
            CheckoutRequest(
                lines = listOf(CheckoutLine(product.id, 1L)),
                paidRupiah = 4_000L,
                paymentMethod = PaymentMethod.CASH
            )
        )
        val entry = repository.importQrisStatementBatch(
            batch = statementBatch("hash-invalid-payment-state", total = 1),
            entries = listOf(statementEntry("BRI-INVALID-STATE", 4_000L))
        ).validEntries.single()

        val qrisAttempt = repository.confirmQrisReconciliation(
            QrisReconciliation(
                id = 0L,
                saleId = paidQris.sale.id,
                statementEntryId = entry.id,
                verificationMethod = VerificationMethod.STATEMENT_IMPORT,
                reconciledAtEpochMillis = now
            )
        )
        val cashAttempt = repository.confirmQrisReconciliation(
            QrisReconciliation(
                id = 0L,
                saleId = paidCash.sale.id,
                statementEntryId = entry.id,
                verificationMethod = VerificationMethod.STATEMENT_IMPORT,
                reconciledAtEpochMillis = now
            )
        )

        assertFalse(qrisAttempt.success)
        assertFalse(cashAttempt.success)
        assertEquals(PaymentStatus.PAID, repository.getTransactionReceipt(paidQris.sale.id)?.sale?.paymentStatus)
        assertEquals(PaymentStatus.PAID, repository.getTransactionReceipt(paidCash.sale.id)?.sale?.paymentStatus)
        assertTrue(database.posDao().getQrisReconciliationHistory().isEmpty())
    }

    @Test
    fun concurrentReconciliationAttemptsCommitOnlyOnePaymentAndHistoryRecord() = runBlocking {
        val product = insertProduct("QRIS Concurrent", "QRIS-CONCURRENT-01", 6_000L, 5L)
        val firstPending = repository.createPendingQrisTransaction(
            pendingRequest(product.id, 1L, 0L)
        )
        val secondPending = repository.createPendingQrisTransaction(
            pendingRequest(product.id, 1L, 0L)
        )
        val entry = repository.importQrisStatementBatch(
            batch = statementBatch("hash-concurrent-001", total = 1),
            entries = listOf(statementEntry("BRI-CONCURRENT-REF", 6_000L))
        ).validEntries.single()

        val results = coroutineScope {
            listOf(firstPending.sale.id, secondPending.sale.id).map { saleId ->
                async {
                    repository.confirmQrisReconciliation(
                        QrisReconciliation(
                            id = 0L,
                            saleId = saleId,
                            statementEntryId = entry.id,
                            verificationMethod = VerificationMethod.STATEMENT_IMPORT,
                            reconciledAtEpochMillis = now
                        )
                    )
                }
            }.awaitAll()
        }

        assertEquals(1, results.count { it.success })
        assertEquals(1, database.posDao().getQrisReconciliationHistory().size)
        val saleStatuses = listOf(firstPending.sale.id, secondPending.sale.id).map { saleId ->
            repository.getTransactionReceipt(saleId)?.sale?.paymentStatus
        }
        assertEquals(1, saleStatuses.count { it == PaymentStatus.PAID })
        assertEquals(1, saleStatuses.count { it == PaymentStatus.PENDING_VERIFICATION })
    }

    @Test
    fun failedConditionalPaymentUpdateRollsBackReconciliationHistory() = runBlocking {
        val product = insertProduct("QRIS Rollback", "QRIS-ROLLBACK-01", 7_000L, 2L)
        val pending = repository.createPendingQrisTransaction(
            pendingRequest(product.id, 1L, 0L)
        )
        val entry = repository.importQrisStatementBatch(
            batch = statementBatch("hash-rollback-001", total = 1),
            entries = listOf(statementEntry("BRI-ROLLBACK-REF", 7_000L))
        ).validEntries.single()

        database.openHelper.writableDatabase.execSQL(
            """
            CREATE TRIGGER force_qris_transition_conflict
            AFTER INSERT ON qris_reconciliations
            BEGIN
                UPDATE sales_transactions
                SET paymentStatus = 'PAID'
                WHERE id = NEW.posTransactionId;
            END
            """.trimIndent()
        )

        val result = repository.confirmQrisReconciliation(
            QrisReconciliation(
                id = 0L,
                saleId = pending.sale.id,
                statementEntryId = entry.id,
                verificationMethod = VerificationMethod.STATEMENT_IMPORT,
                reconciledAtEpochMillis = now
            )
        )

        assertFalse(result.success)
        assertEquals(
            PaymentStatus.PENDING_VERIFICATION,
            repository.getTransactionReceipt(pending.sale.id)?.sale?.paymentStatus
        )
        assertTrue(database.posDao().getQrisReconciliationHistory().isEmpty())
        assertEquals(
            ReconciliationStatus.UNMATCHED,
            repository.observeImportedQrisStatementEntries().first().single().matchingStatus
        )
    }

    @Test
    fun viewModelRequiresAttestationSelectionAndFinalConfirmation() = runBlocking {
        val product = insertProduct("QRIS ViewModel Guard", "QRIS-VM-01", 9_000L, 3L)
        val pending = repository.createPendingQrisTransaction(
            pendingRequest(product.id, 1L, 0L)
        )
        val viewModel = QrisReconciliationViewModel(repository, nowProvider = { now })
        val manualEntry = statementEntry("BRI-VM-MANUAL-REF", 9_000L).copy(provider = "BRI")

        viewModel.createManualStatementTransaction(manualEntry, cashierAttested = false)
        assertTrue(viewModel.uiState.value.errorMessage != null)
        assertTrue(repository.observeImportedQrisStatementEntries().first().isEmpty())
        assertEquals(
            PaymentStatus.PENDING_VERIFICATION,
            repository.getTransactionReceipt(pending.sale.id)?.sale?.paymentStatus
        )

        viewModel.createManualStatementTransaction(manualEntry, cashierAttested = true)
        val savedState = viewModel.uiState.first { state ->
            state.statementEntries.any { it.providerTransactionId == manualEntry.providerTransactionId } &&
                !state.isBusy
        }
        assertNull(savedState.selectedCandidate)
        assertEquals(
            PaymentStatus.PENDING_VERIFICATION,
            repository.getTransactionReceipt(pending.sale.id)?.sale?.paymentStatus
        )

        viewModel.confirmReconciliation()
        assertTrue(viewModel.uiState.value.errorMessage != null)
        assertEquals(
            PaymentStatus.PENDING_VERIFICATION,
            repository.getTransactionReceipt(pending.sale.id)?.sale?.paymentStatus
        )

        val savedEntry = savedState.statementEntries.single()
        viewModel.searchMatchingPosTransactions(savedEntry)
        val candidateState = viewModel.uiState.first { state ->
            state.matchingCandidates.isNotEmpty() && !state.isBusy
        }
        viewModel.selectCandidate(candidateState.matchingCandidates.single())
        assertNotNull(viewModel.uiState.value.selectedCandidate)
        assertEquals(
            PaymentStatus.PENDING_VERIFICATION,
            repository.getTransactionReceipt(pending.sale.id)?.sale?.paymentStatus
        )

        viewModel.confirmReconciliation()
        val completed = viewModel.uiState.first { state ->
            state.lastReconciliationResult != null && !state.isBusy
        }
        assertTrue(completed.lastReconciliationResult?.success == true)
        assertEquals(
            PaymentStatus.PAID,
            repository.getTransactionReceipt(pending.sale.id)?.sale?.paymentStatus
        )
    }

    @Test
    fun viewModelStagesCsvAndOnlyExplicitConfirmationChangesPaymentStatus() = runBlocking {
        val product = insertProduct("QRIS CSV ViewModel", "QRIS-VM-CSV-01", 11_000L, 3L)
        val pending = repository.createPendingQrisTransaction(
            pendingRequest(product.id, 1L, 0L)
        )
        val viewModel = QrisReconciliationViewModel(repository, nowProvider = { now })
        viewModel.importStatementFile(
            fileName = "qris-viewmodel.csv",
            provider = "BRI",
            fileContent = "immutable-test-csv-content",
            parsedEntries = listOf(statementEntry("BRI-VM-CSV-REF", 11_000L))
        )

        viewModel.uiState.first { it.importProgress.stage == QrisStatementImportStage.FILE_READY && !it.isBusy }
        viewModel.validateStatement()
        viewModel.uiState.first { it.importProgress.stage == QrisStatementImportStage.VALIDATED && !it.isBusy }
        viewModel.saveStatementBatch()
        val saved = viewModel.uiState.first {
            it.importProgress.stage == QrisStatementImportStage.COMPLETED &&
                it.draftStatementBatch == null &&
                !it.isBusy
        }
        assertEquals(
            PaymentStatus.PENDING_VERIFICATION,
            repository.getTransactionReceipt(pending.sale.id)?.sale?.paymentStatus
        )

        viewModel.searchMatchingPosTransactions(saved.statementEntries.single())
        val candidates = viewModel.uiState.first { it.matchingCandidates.isNotEmpty() && !it.isBusy }
        assertEquals(
            PaymentStatus.PENDING_VERIFICATION,
            repository.getTransactionReceipt(pending.sale.id)?.sale?.paymentStatus
        )

        viewModel.selectCandidate(candidates.matchingCandidates.single())
        assertEquals(
            PaymentStatus.PENDING_VERIFICATION,
            repository.getTransactionReceipt(pending.sale.id)?.sale?.paymentStatus
        )

        viewModel.confirmReconciliation()
        val completed = viewModel.uiState.first { it.lastReconciliationResult != null && !it.isBusy }
        assertTrue(completed.lastReconciliationResult?.success == true)
        assertEquals(
            PaymentStatus.PAID,
            repository.getTransactionReceipt(pending.sale.id)?.sale?.paymentStatus
        )
    }

    private suspend fun insertProduct(
        name: String,
        sku: String,
        priceRupiah: Long,
        stockQuantity: Long
    ): ProductEntity {
        database.posDao().upsertProduct(
            ProductEntity(
                name = name,
                sku = sku,
                priceRupiah = priceRupiah,
                stockQuantity = stockQuantity,
                updatedAtEpochMillis = now
            )
        )
        return database.posDao().observeProducts("").first().single { it.name == name }
    }

    private fun pendingRequest(
        productId: Long,
        quantity: Long,
        discountRupiah: Long
    ) = CheckoutRequest(
        lines = listOf(CheckoutLine(productId, quantity)),
        discountRupiah = discountRupiah,
        paidRupiah = 0L,
        paymentMethod = PaymentMethod.QRIS_STATIC,
        paymentConfirmedByCashier = false,
        paymentStatus = PaymentStatus.PENDING_VERIFICATION
    )

    private fun statementBatch(hash: String, total: Int) = QrisStatementBatch(
        id = 0L,
        provider = "BRI",
        sourceType = StatementSourceType.CSV,
        fileName = "mutasi.csv",
        contentHash = hash,
        importedAtEpochMillis = now,
        totalEntries = total,
        validEntries = total,
        invalidEntries = 0
    )

    private fun statementEntry(
        reference: String,
        amount: Long,
        merchantId: String? = "ID-MERCHANT-001",
        status: ProviderTransactionStatus = ProviderTransactionStatus.SUCCESS
    ) = QrisStatementEntry(
        id = 0L,
        batchId = 0L,
        providerTransactionId = reference,
        retrievalReferenceNumber = "RRN-$reference",
        merchantId = merchantId,
        amountRupiah = amount,
        transactionAtEpochMillis = now,
        providerStatus = status,
        matchingStatus = ReconciliationStatus.UNMATCHED
    )
}
