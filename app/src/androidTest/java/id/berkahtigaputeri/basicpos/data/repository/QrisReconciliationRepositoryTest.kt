package id.berkahtigaputeri.basicpos.data.repository

import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import id.berkahtigaputeri.basicpos.data.local.BerkahPosDatabase
import id.berkahtigaputeri.basicpos.domain.model.CheckoutLine
import id.berkahtigaputeri.basicpos.domain.model.CheckoutRequest
import id.berkahtigaputeri.basicpos.domain.model.PaymentMethod
import id.berkahtigaputeri.basicpos.domain.model.PaymentStatus
import id.berkahtigaputeri.basicpos.domain.model.Product
import id.berkahtigaputeri.basicpos.domain.model.QrisMerchantInformation
import id.berkahtigaputeri.basicpos.domain.model.QrisProviderTransactionStatus
import id.berkahtigaputeri.basicpos.domain.model.QrisReconciliationViolation
import id.berkahtigaputeri.basicpos.domain.model.QrisStatementBatch
import id.berkahtigaputeri.basicpos.domain.model.QrisStatementEntry
import id.berkahtigaputeri.basicpos.domain.model.QrisStatementImportResult
import id.berkahtigaputeri.basicpos.domain.model.QrisStatementSourceType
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

@RunWith(AndroidJUnit4::class)
class QrisReconciliationRepositoryTest {
    private lateinit var database: BerkahPosDatabase
    private lateinit var repository: PosRepositoryImpl

    @Before
    fun setUp() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        database = Room.inMemoryDatabaseBuilder(context, BerkahPosDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        repository = PosRepositoryImpl(database)
    }

    @After
    fun tearDown() {
        database.close()
    }

    @Test
    fun importsBatchAndValidEntriesAndObservesThemAsUnmatched() = runBlocking {
        val imported = importEntry(
            reference = "BRI-IMPORT-001",
            amountRupiah = 12_500L,
            merchantId = "MID-IMPORT",
            hashChar = 'a'
        )

        assertTrue(imported.batch.id > 0L)
        assertEquals("BRI", imported.batch.provider)
        assertEquals(QrisStatementSourceType.CSV, imported.batch.sourceType)
        assertEquals(1, imported.batch.totalEntries)
        assertEquals(1, imported.batch.validEntries)
        assertEquals(0, imported.batch.invalidEntries)
        assertEquals(1, imported.validEntries.size)
        assertEquals(imported.batch.id, imported.validEntries.single().batchId)
        assertEquals("BRI-IMPORT-001", imported.validEntries.single().providerTransactionReference)

        val batches = repository.observeQrisStatementBatches().first()
        assertEquals(1, batches.size)
        assertEquals(imported.batch.id, batches.single().id)

        val unmatched = repository.observeUnmatchedQrisStatementEntries().first()
        assertEquals(1, unmatched.size)
        assertEquals(imported.validEntries.single().id, unmatched.single().id)
        assertEquals("BRI-IMPORT-001", unmatched.single().providerTransactionReference)
    }

    @Test
    fun duplicateContentHashIsRejectedForTheSameProvider() = runBlocking {
        val first = importEntry(
            reference = "BRI-HASH-FIRST",
            amountRupiah = 10_000L,
            hashChar = 'b'
        )
        val duplicate = repository.importQrisStatementBatch(
            importRequest(
                reference = "BRI-HASH-SECOND",
                amountRupiah = 20_000L,
                hashChar = 'b'
            )
        )

        assertEquals(1, first.validEntries.size)
        assertTrue(duplicate.validEntries.isEmpty())
        assertEquals(1, duplicate.duplicateEntries.size)
        assertTrue(duplicate.duplicateEntries.single().reason.contains("already been imported"))
        assertEquals(1, repository.observeQrisStatementBatches().first().size)
        assertEquals(1, repository.observeUnmatchedQrisStatementEntries().first().size)
    }

    @Test
    fun duplicateProviderReferenceIsRejectedWithinProviderAndMerchantScope() = runBlocking {
        val first = importEntry(
            reference = "BRI-SCOPED-REF",
            amountRupiah = 10_000L,
            merchantId = "MID-A",
            hashChar = 'c'
        )
        val duplicate = repository.importQrisStatementBatch(
            importRequest(
                reference = "BRI-SCOPED-REF",
                amountRupiah = 10_000L,
                merchantId = "MID-A",
                hashChar = 'd'
            )
        )
        val otherMerchant = repository.importQrisStatementBatch(
            importRequest(
                reference = "BRI-SCOPED-REF",
                amountRupiah = 10_000L,
                merchantId = "MID-B",
                hashChar = 'e'
            )
        )

        assertEquals(1, first.validEntries.size)
        assertTrue(duplicate.validEntries.isEmpty())
        assertEquals(1, duplicate.duplicateEntries.size)
        assertEquals(1, otherMerchant.validEntries.size)
        assertEquals("MID-B", otherMerchant.validEntries.single().merchantId)
    }

    @Test
    fun pendingQrisSaleIsObservedSeparatelyFromPaidSales() = runBlocking {
        val pending = createPendingSale("PENDING-OBSERVED", 15_000L)
        val rows = repository.observePendingQrisTransactions().first()

        assertTrue(rows.any { it.id == pending.sale.id })
        assertEquals(PaymentStatus.PENDING_VERIFICATION, rows.single().paymentStatus)
        assertEquals(0L, rows.single().paidRupiah)
        assertEquals(0L, rows.single().changeRupiah)
    }

    @Test
    fun amountAndDateCandidateLookupIsOnlyAManualSuggestion() = runBlocking {
        val sale = createPendingSale("CANDIDATE-SUGGESTION", 18_000L)
        val entry = importEntry(
            reference = "BRI-SUGGESTION-REF",
            amountRupiah = sale.sale.totalRupiah,
            transactionAtEpochMillis = sale.sale.createdAtEpochMillis,
            hashChar = 'f'
        ).validEntries.single()

        val candidates = repository.findQrisMatchingCandidates(
            statementEntryId = entry.id,
            maxTimeDifferenceMillis = 1_000L
        )

        assertEquals(
            id.berkahtigaputeri.basicpos.domain.model.QrisCandidateMatchType.AMOUNT_AND_TIME_SUGGESTION,
            candidates.matchType
        )
        assertEquals(listOf(sale.sale.id), candidates.candidates.map { it.id })
        assertTrue(candidates.requiresManualSelection)
        assertTrue(candidates.requiresExplicitConfirmation)
        assertNull(candidates.uniquelyIdentifiedCandidate)
        assertEquals(
            PaymentStatus.PENDING_VERIFICATION,
            database.posDao().getTransactionById(sale.sale.id)?.paymentStatus
                ?.let(PaymentStatus::valueOf)
        )
        assertTrue(repository.observeQrisReconciliationHistory().first().isEmpty())
    }

    @Test
    fun exactReferenceCandidateStillRequiresExplicitConfirmationAndDoesNotPaySale() = runBlocking {
        val sale = createPendingSale(
            sku = "CANDIDATE-EXACT",
            priceRupiah = 22_000L,
            paymentReference = "BRI-EXACT-REF"
        )
        val entry = importEntry(
            reference = "BRI-EXACT-REF",
            amountRupiah = sale.sale.totalRupiah,
            transactionAtEpochMillis = sale.sale.createdAtEpochMillis,
            hashChar = 'a'
        ).validEntries.single()

        val candidates = repository.findQrisMatchingCandidates(
            statementEntryId = entry.id,
            maxTimeDifferenceMillis = 60_000L
        )

        assertEquals(
            id.berkahtigaputeri.basicpos.domain.model.QrisCandidateMatchType.EXACT_REFERENCE,
            candidates.matchType
        )
        assertEquals(sale.sale.id, candidates.uniquelyIdentifiedCandidate?.id)
        assertFalse(candidates.requiresManualSelection)
        assertTrue(candidates.requiresExplicitConfirmation)
        assertEquals(
            PaymentStatus.PENDING_VERIFICATION,
            repository.observePendingQrisTransactions().first().single().paymentStatus
        )
        assertTrue(repository.observeQrisReconciliationHistory().first().isEmpty())
    }

    @Test
    fun successfulReconciliationPaysOnlySelectedSaleAndPersistsReferenceTimestampAndHistory() = runBlocking {
        val selectedSale = createPendingSale("SELECTED-SALE", 25_000L)
        val otherSale = createPendingSale("OTHER-SALE", 17_000L)
        val entry = importEntry(
            reference = "BRI-CONFIRMED-25000",
            amountRupiah = selectedSale.sale.totalRupiah,
            merchantId = "MID-SELECTED",
            transactionAtEpochMillis = selectedSale.sale.createdAtEpochMillis,
            hashChar = 'b'
        ).validEntries.single()
        val reconciledAt = 1_800_000_000_123L

        val result = confirm(
            saleId = selectedSale.sale.id,
            entryId = entry.id,
            reconciledAt = reconciledAt,
            merchantInformation = QrisMerchantInformation(merchantId = "MID-SELECTED")
        )

        assertTrue(result.message, result.success)
        assertNotNull(result.reconciliationId)

        val selectedStored = database.posDao().getTransactionById(selectedSale.sale.id)
        assertNotNull(selectedStored)
        assertEquals("PAID", selectedStored?.paymentStatus)
        assertEquals("QRIS_STATIC", selectedStored?.paymentMethod)
        assertEquals(selectedStored?.totalRupiah, selectedStored?.paidRupiah)
        assertEquals(0L, selectedStored?.changeRupiah)
        assertEquals("BRI-CONFIRMED-25000", selectedStored?.paymentReference)
        assertEquals(reconciledAt, selectedStored?.paymentConfirmedAtEpochMillis)

        val otherStored = database.posDao().getTransactionById(otherSale.sale.id)
        assertNotNull(otherStored)
        assertEquals("PENDING_VERIFICATION", otherStored?.paymentStatus)
        assertEquals(0L, otherStored?.paidRupiah)
        assertEquals(null, otherStored?.paymentConfirmedAtEpochMillis)

        val history = repository.observeQrisReconciliationHistory().first()
        assertEquals(1, history.size)
        assertEquals(result.reconciliationId, history.single().id)
        assertEquals(selectedSale.sale.id, history.single().posTransactionId)
        assertEquals(entry.id, history.single().statementEntryId)
        assertEquals("CSV_STATEMENT_REVIEW", history.single().verificationMethod)
        assertEquals(reconciledAt, history.single().reconciledAtEpochMillis)

        val pendingIds = repository.observePendingQrisTransactions().first().map { it.id }
        assertEquals(listOf(otherSale.sale.id), pendingIds)
        assertTrue(repository.observeUnmatchedQrisStatementEntries().first().isEmpty())
    }

    @Test
    fun reusingStatementEntryOrPosSaleIsRejectedWithoutDuplicateHistory() = runBlocking {
        val firstSale = createPendingSale("REUSE-FIRST", 30_000L)
        val secondSale = createPendingSale("REUSE-SECOND", 31_000L)
        val firstEntry = importEntry(
            reference = "BRI-REUSE-ENTRY",
            amountRupiah = firstSale.sale.totalRupiah,
            transactionAtEpochMillis = firstSale.sale.createdAtEpochMillis,
            hashChar = 'c'
        ).validEntries.single()
        val firstResult = confirm(firstSale.sale.id, firstEntry.id)
        assertTrue(firstResult.message, firstResult.success)

        val reusedEntryResult = confirm(secondSale.sale.id, firstEntry.id)
        assertFalse(reusedEntryResult.success)
        assertTrue(reusedEntryResult.message.contains("already been reconciled"))

        val secondEntry = importEntry(
            reference = "BRI-REUSE-SALE",
            amountRupiah = firstSale.sale.totalRupiah,
            transactionAtEpochMillis = firstSale.sale.createdAtEpochMillis,
            hashChar = 'd'
        ).validEntries.single()
        val reusedSaleResult = confirm(firstSale.sale.id, secondEntry.id)
        assertFalse(reusedSaleResult.success)
        assertTrue(reusedSaleResult.message.contains("already been reconciled"))

        assertEquals(1, repository.observeQrisReconciliationHistory().first().size)
        assertEquals("PAID", database.posDao().getTransactionById(firstSale.sale.id)?.paymentStatus)
        assertEquals(
            "PENDING_VERIFICATION",
            database.posDao().getTransactionById(secondSale.sale.id)?.paymentStatus
        )
    }

    @Test
    fun wrongStatementAmountIsRejectedAndSaleRemainsPending() = runBlocking {
        val sale = createPendingSale("WRONG-AMOUNT", 40_000L)
        val entry = importEntry(
            reference = "BRI-WRONG-AMOUNT",
            amountRupiah = 39_999L,
            transactionAtEpochMillis = sale.sale.createdAtEpochMillis,
            hashChar = 'e'
        ).validEntries.single()

        val result = confirm(sale.sale.id, entry.id)

        assertFalse(result.success)
        assertTrue(
            result.violations.toString(),
            QrisReconciliationViolation.PROVIDER_AMOUNT_DOES_NOT_MATCH_POS in result.violations
        )
        assertEquals("PENDING_VERIFICATION", database.posDao().getTransactionById(sale.sale.id)?.paymentStatus)
        assertTrue(repository.observeQrisReconciliationHistory().first().isEmpty())
    }

    @Test
    fun failedReversedAndUnknownProviderStatusesAreRejected() = runBlocking {
        val statuses = listOf(
            QrisProviderTransactionStatus.FAILED,
            QrisProviderTransactionStatus.REVERSED,
            QrisProviderTransactionStatus.UNKNOWN
        )
        statuses.forEachIndexed { index, status ->
            val sale = createPendingSale("STATUS-${status.name}", 45_000L)
            val entry = importEntry(
                reference = "BRI-STATUS-${status.name}",
                amountRupiah = sale.sale.totalRupiah,
                transactionAtEpochMillis = sale.sale.createdAtEpochMillis,
                status = status,
                hashChar = ('f'.code - index).toChar()
            ).validEntries.single()

            val result = confirm(sale.sale.id, entry.id)
            assertFalse("Unexpected acceptance for $status.", result.success)
            assertTrue(
                "Missing unsuccessful-status violation for $status: ${result.violations}",
                QrisReconciliationViolation.PROVIDER_TRANSACTION_NOT_SUCCESSFUL in result.violations
            )
            assertEquals(
                "PENDING_VERIFICATION",
                database.posDao().getTransactionById(sale.sale.id)?.paymentStatus
            )
        }
        assertTrue(repository.observeQrisReconciliationHistory().first().isEmpty())
    }

    @Test
    fun unsupportedCurrencyIsRejected() = runBlocking {
        val sale = createPendingSale("UNSUPPORTED-CURRENCY", 50_000L)
        val entry = importEntry(
            reference = "BRI-UNSUPPORTED-CURRENCY",
            amountRupiah = sale.sale.totalRupiah,
            currency = "USD",
            transactionAtEpochMillis = sale.sale.createdAtEpochMillis,
            hashChar = 'a'
        ).validEntries.single()

        val result = confirm(sale.sale.id, entry.id)

        assertFalse(result.success)
        assertTrue(
            result.violations.toString(),
            QrisReconciliationViolation.UNSUPPORTED_CURRENCY in result.violations
        )
        assertEquals(
            "PENDING_VERIFICATION",
            database.posDao().getTransactionById(sale.sale.id)?.paymentStatus
        )
    }

    @Test
    fun merchantMismatchIsRejected() = runBlocking {
        val sale = createPendingSale("MERCHANT-MISMATCH", 55_000L)
        val entry = importEntry(
            reference = "BRI-MERCHANT-MISMATCH",
            amountRupiah = sale.sale.totalRupiah,
            merchantId = "MID-STATEMENT",
            transactionAtEpochMillis = sale.sale.createdAtEpochMillis,
            hashChar = 'b'
        ).validEntries.single()

        val result = confirm(
            saleId = sale.sale.id,
            entryId = entry.id,
            merchantInformation = QrisMerchantInformation(merchantId = "MID-POS")
        )

        assertFalse(result.success)
        assertTrue(
            result.violations.toString(),
            QrisReconciliationViolation.MERCHANT_INFORMATION_MISMATCH in result.violations
        )
        assertTrue(repository.observeQrisReconciliationHistory().first().isEmpty())
        assertEquals(
            "PENDING_VERIFICATION",
            database.posDao().getTransactionById(sale.sale.id)?.paymentStatus
        )
    }

    @Test
    fun internalPaymentUpdateFailureRollsBackReconciliationRecordAndSaleUpdate() = runBlocking {
        val sale = createPendingSale("ROLLBACK-RECONCILIATION", 60_000L)
        val entry = importEntry(
            reference = "BRI-ROLLBACK-REF",
            amountRupiah = sale.sale.totalRupiah,
            transactionAtEpochMillis = sale.sale.createdAtEpochMillis,
            hashChar = 'c'
        ).validEntries.single()

        database.openHelper.writableDatabase.execSQL(
            """
            CREATE TRIGGER fail_qris_payment_transition
            BEFORE UPDATE OF paymentStatus ON sales_transactions
            WHEN OLD.id = ${sale.sale.id}
            BEGIN
                SELECT RAISE(ABORT, 'simulated QRIS payment transition failure');
            END
            """.trimIndent()
        )

        val result = confirm(sale.sale.id, entry.id)

        assertFalse(result.success)
        assertTrue(result.message.contains("conflicts", ignoreCase = true))
        assertTrue(repository.observeQrisReconciliationHistory().first().isEmpty())
        val stored = database.posDao().getTransactionById(sale.sale.id)
        assertEquals("PENDING_VERIFICATION", stored?.paymentStatus)
        assertEquals(0L, stored?.paidRupiah)
        assertEquals(0L, stored?.changeRupiah)
        assertNull(stored?.paymentConfirmedAtEpochMillis)
    }

    @Test
    fun repeatedConfirmationDoesNotDuplicateAuditOrChangePayment() = runBlocking {
        val sale = createPendingSale("REPEATED-CONFIRMATION", 65_000L)
        val entry = importEntry(
            reference = "BRI-REPEATED-REF",
            amountRupiah = sale.sale.totalRupiah,
            transactionAtEpochMillis = sale.sale.createdAtEpochMillis,
            hashChar = 'd'
        ).validEntries.single()

        val first = confirm(sale.sale.id, entry.id, reconciledAt = 1_800_000_000_100L)
        val second = confirm(sale.sale.id, entry.id, reconciledAt = 1_800_000_000_200L)

        assertTrue(first.message, first.success)
        assertFalse(second.success)
        assertTrue(second.message.contains("already been reconciled"))
        assertEquals(1, repository.observeQrisReconciliationHistory().first().size)

        val stored = database.posDao().getTransactionById(sale.sale.id)
        assertEquals("PAID", stored?.paymentStatus)
        assertEquals(65_000L, stored?.paidRupiah)
        assertEquals(0L, stored?.changeRupiah)
        assertEquals(1_800_000_000_100L, stored?.paymentConfirmedAtEpochMillis)
        assertEquals("BRI-REPEATED-REF", stored?.paymentReference)
    }

    private suspend fun createPendingSale(
        sku: String,
        priceRupiah: Long,
        paymentReference: String? = null
    ) = run {
        repository.saveProduct(
            Product(
                name = "Produk $sku",
                sku = sku,
                priceRupiah = priceRupiah,
                stockQuantity = 10L
            )
        )
        val product = repository.observeProducts().first().single { it.sku == sku }
        repository.createPendingQrisTransaction(
            CheckoutRequest(
                lines = listOf(CheckoutLine(productId = product.id, quantity = 1L)),
                paidRupiah = 0L,
                paymentMethod = PaymentMethod.QRIS_STATIC,
                paymentReference = paymentReference,
                paymentStatus = PaymentStatus.PENDING_VERIFICATION
            )
        )
    }

    private suspend fun importEntry(
        reference: String,
        amountRupiah: Long,
        merchantId: String? = null,
        currency: String? = "IDR",
        transactionAtEpochMillis: Long = 1_800_000_000_000L,
        status: QrisProviderTransactionStatus = QrisProviderTransactionStatus.SUCCESS,
        hashChar: Char
    ) = repository.importQrisStatementBatch(
        importRequest(
            reference = reference,
            amountRupiah = amountRupiah,
            merchantId = merchantId,
            currency = currency,
            transactionAtEpochMillis = transactionAtEpochMillis,
            status = status,
            hashChar = hashChar
        )
    )

    private fun importRequest(
        reference: String,
        amountRupiah: Long,
        merchantId: String? = null,
        currency: String? = "IDR",
        transactionAtEpochMillis: Long = 1_800_000_000_000L,
        status: QrisProviderTransactionStatus = QrisProviderTransactionStatus.SUCCESS,
        hashChar: Char
    ) = QrisStatementImportResult(
        batch = QrisStatementBatch(
            provider = "BRI",
            sourceType = QrisStatementSourceType.CSV,
            fileName = "synthetic-$hashChar.csv",
            contentHash = hashChar.toString().repeat(64),
            importedAtEpochMillis = 1_800_000_000_000L,
            totalEntries = 1,
            validEntries = 1,
            invalidEntries = 0
        ),
        validEntries = listOf(
            QrisStatementEntry(
                batchId = 0L,
                provider = "BRI",
                providerTransactionReference = reference,
                merchantId = merchantId,
                amountRupiah = amountRupiah,
                currency = currency,
                providerTransactionDateEpochMillis = transactionAtEpochMillis,
                providerTransactionStatus = status
            )
        )
    )

    private suspend fun confirm(
        saleId: Long,
        entryId: Long,
        reconciledAt: Long = 1_800_000_000_000L,
        merchantInformation: QrisMerchantInformation? = null
    ) = repository.confirmQrisReconciliation(
        posTransactionId = saleId,
        statementEntryId = entryId,
        expectedMerchantInformation = merchantInformation,
        verificationMethod = "CSV_STATEMENT_REVIEW",
        reconciledAtEpochMillis = reconciledAt,
        reconciledByLabel = "Synthetic cashier"
    )
}
