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
                paymentConfirmedByCashier = false
            )
        )

        assertEquals(PaymentStatus.PENDING_VERIFICATION, receipt.sale.paymentStatus)
        assertEquals(0L, receipt.sale.paidRupiah)
        assertEquals(0L, receipt.sale.changeRupiah)
        assertEquals(14_500L, receipt.sale.totalRupiah)
        assertEquals("Kopi QRIS", receipt.items.single().productName)
        assertEquals(2L, receipt.items.single().quantity)
        assertEquals(3L, database.posDao().getProductById(product.id)?.stockQuantity)

        val stored = database.posDao().getTransactionById(receipt.sale.id)
        assertNotNull(stored)
        assertEquals("PENDING_VERIFICATION", stored?.paymentStatus)
        assertEquals(0L, stored?.paidRupiah)
        assertEquals(0L, stored?.changeRupiah)
        assertEquals(null, stored?.paymentConfirmedAtEpochMillis)
        assertEquals(1, repository.observePendingQrisTransactions().first().size)

        val normalCheckout = runCatching {
            repository.checkout(
                CheckoutRequest(
                    lines = listOf(CheckoutLine(product.id, 1L)),
                    paidRupiah = 7_500L,
                    paymentMethod = PaymentMethod.QRIS_STATIC,
                    paymentConfirmedByCashier = false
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
    fun providerStatusAndMerchantMismatchCannotConfirmPayment() = runBlocking {
        val product = insertProduct("Susu QRIS", "QRIS-STATUS-01", 8_000L, 3L)
        val pending = repository.createPendingQrisTransaction(
            pendingRequest(product.id, 1L, 0L)
        )
        val imported = repository.importQrisStatementBatch(
            batch = statementBatch("hash-status-001", total = 2),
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
                )
            )
        )
        val failedProvider = imported.validEntries[0]
        val badMerchant = imported.validEntries[1]
        val wrongAmount = imported.validEntries[2]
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
        paymentConfirmedByCashier = false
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
