package id.berkahtigaputeri.basicpos.data.repository

import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import id.berkahtigaputeri.basicpos.data.local.BerkahPosDatabase
import id.berkahtigaputeri.basicpos.data.local.entity.QrisReconciliationEntity
import id.berkahtigaputeri.basicpos.data.local.entity.QrisStatementBatchEntity
import id.berkahtigaputeri.basicpos.data.local.entity.QrisStatementEntryEntity
import id.berkahtigaputeri.basicpos.domain.model.CheckoutLine
import id.berkahtigaputeri.basicpos.domain.model.CheckoutRequest
import id.berkahtigaputeri.basicpos.domain.model.PaymentMethod
import id.berkahtigaputeri.basicpos.domain.model.PaymentStatus
import id.berkahtigaputeri.basicpos.domain.model.Product
import id.berkahtigaputeri.basicpos.domain.model.QrisMerchantInformation
import id.berkahtigaputeri.basicpos.domain.model.QrisManualStatementEntryRequest
import id.berkahtigaputeri.basicpos.domain.model.QrisProviderTransaction
import id.berkahtigaputeri.basicpos.domain.model.QrisVerificationMethods
import id.berkahtigaputeri.basicpos.domain.model.QrisProviderTransactionStatus
import id.berkahtigaputeri.basicpos.domain.model.QrisReconciliationViolation
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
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
    fun duplicateProviderReferenceIsRejectedWithinProviderAndMerchantScope() = runBlocking {
        val first = manualEntry(
            reference = "PROVIDER-SCOPED-REF",
            amountRupiah = 10_000L,
            merchantId = "MID-A"
        )
        val duplicate = runCatching {
            manualEntry(
                reference = "PROVIDER-SCOPED-REF",
                amountRupiah = 10_000L,
                merchantId = "MID-A"
            )
        }
        val otherMerchant = manualEntry(
            reference = "PROVIDER-SCOPED-REF",
            amountRupiah = 10_000L,
            merchantId = "MID-B"
        )

        assertTrue(duplicate.isFailure)
        assertEquals("MID-A", first.merchantId)
        assertEquals("MID-B", otherMerchant.merchantId)
        assertEquals(2, repository.observeQrisStatementBatches().first().size)
        assertEquals(2, repository.observeUnmatchedQrisStatementEntries().first().size)
    }

    @Test
    fun duplicateProviderReferenceIsRejectedWhenEitherMerchantScopeIsMissing() = runBlocking {
        manualEntry(
            reference = "PROVIDER-REFERENCE-WITH-MID",
            amountRupiah = 10_000L,
            merchantId = "MID-A"
        )
        val missingMidDuplicate = runCatching {
            manualEntry(
                reference = "PROVIDER-REFERENCE-WITH-MID",
                amountRupiah = 10_000L,
                merchantId = null
            )
        }

        manualEntry(
            reference = "PROVIDER-REFERENCE-WITHOUT-MID",
            amountRupiah = 10_000L,
            merchantId = null
        )
        val knownMidDuplicate = runCatching {
            manualEntry(
                reference = "PROVIDER-REFERENCE-WITHOUT-MID",
                amountRupiah = 10_000L,
                merchantId = "MID-B"
            )
        }

        assertTrue("A missing MID must not bypass an existing scoped reference.", missingMidDuplicate.isFailure)
        assertTrue("A known MID must not bypass an existing unscoped reference.", knownMidDuplicate.isFailure)
        assertEquals(2, repository.observeQrisStatementBatches().first().size)
        assertEquals(2, repository.observeUnmatchedQrisStatementEntries().first().size)
    }

    @Test
    fun confirmationRejectsLegacyDuplicateWhenEitherMerchantScopeIsMissing() = runBlocking {
        val sale = createPendingSale("LEGACY-AMBIGUOUS-REFERENCE", 12_000L)
        val reference = "PROVIDER-LEGACY-AMBIGUOUS-REFERENCE"
        val selectedEntry = manualEntry(
            reference = reference,
            amountRupiah = sale.sale.totalRupiah,
            merchantId = "MID-A",
            transactionAtEpochMillis = sale.sale.createdAtEpochMillis
        )

        // Simulate an ambiguous row already present from an earlier database/backup state.
        // The repository path now blocks new rows like this, but confirmation must also fail closed.
        val legacyBatchId = database.posDao().insertQrisStatementBatch(
            QrisStatementBatchEntity(
                provider = "TEST_PROVIDER",
                sourceType = "MANUAL",
                importedAtEpochMillis = sale.sale.createdAtEpochMillis + 1L,
                totalEntries = 1,
                validEntries = 1,
                invalidEntries = 0
            )
        )
        database.posDao().insertQrisStatementEntries(
            listOf(
                QrisStatementEntryEntity(
                    batchId = legacyBatchId,
                    provider = "TEST_PROVIDER",
                    providerTransactionReference = reference,
                    merchantId = null,
                    amountRupiah = sale.sale.totalRupiah,
                    currencyCode = "IDR",
                    providerTransactionDateEpochMillis = sale.sale.createdAtEpochMillis,
                    providerTransactionStatus = "SUCCESS"
                )
            )
        )

        val result = confirm(
            saleId = sale.sale.id,
            entryId = selectedEntry.id,
            reconciledAt = sale.sale.createdAtEpochMillis + 2_000L,
            merchantInformation = QrisMerchantInformation(merchantId = "MID-A")
        )

        assertFalse(result.success)
        assertTrue(
            result.violations.toString(),
            QrisReconciliationViolation.PROVIDER_TRANSACTION_REFERENCE_ALREADY_USED in result.violations
        )
        assertEquals(
            "PENDING_VERIFICATION",
            database.posDao().getTransactionById(sale.sale.id)?.paymentStatus
        )
        assertTrue(repository.observeQrisReconciliationHistory().first().isEmpty())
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
        val entry = manualEntry(
            reference = "PROVIDER-SUGGESTION-REF",
            amountRupiah = sale.sale.totalRupiah,
            transactionAtEpochMillis = sale.sale.createdAtEpochMillis,
        )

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
            PaymentStatus.PENDING_VERIFICATION.name,
            database.posDao().getTransactionById(sale.sale.id)?.paymentStatus
        )
        assertTrue(repository.observeQrisReconciliationHistory().first().isEmpty())
    }

    @Test
    fun exactReferenceCandidateStillRequiresExplicitConfirmationAndDoesNotPaySale() = runBlocking {
        val sale = createPendingSale(
            sku = "CANDIDATE-EXACT",
            priceRupiah = 22_000L,
            paymentReference = "PROVIDER-EXACT-REF"
        )
        val entry = manualEntry(
            reference = "PROVIDER-EXACT-REF",
            amountRupiah = sale.sale.totalRupiah,
            transactionAtEpochMillis = sale.sale.createdAtEpochMillis,
        )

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
    fun reconciliationTimestampEarlierThanSaleIsRejectedWithoutMutation() = runBlocking {
        val sale = createPendingSale(
            "RECONCILIATION-TIMESTAMP-REPOSITORY",
            26_000L
        )
        assertTrue(
            "The test requires a positive sale timestamp.",
            sale.sale.createdAtEpochMillis > 1L
        )
        val entry = manualEntry(
            reference = "PROVIDER-RECONCILIATION-TIMESTAMP-REPOSITORY",
            amountRupiah = sale.sale.totalRupiah,
            transactionAtEpochMillis = sale.sale.createdAtEpochMillis
        )

        val result = confirm(
            saleId = sale.sale.id,
            entryId = entry.id,
            reconciledAt = sale.sale.createdAtEpochMillis - 1L
        )

        assertFalse(result.success)
        assertTrue(result.message.contains("earlier than POS transaction time"))
        assertTrue(repository.observeQrisReconciliationHistory().first().isEmpty())
        val stored = database.posDao().getTransactionById(sale.sale.id)
        assertEquals("PENDING_VERIFICATION", stored?.paymentStatus)
        assertEquals(0L, stored?.paidRupiah)
        assertEquals(0L, stored?.changeRupiah)
        assertNull(stored?.paymentConfirmedAtEpochMillis)
        assertNull(stored?.paymentReference)
    }

    @Test
    fun repositoryAndDaoAcceptReconciliationAtExactSaleCreationTimestamp() = runBlocking {
        val sale = createPendingSale(
            "RECONCILIATION-TIMESTAMP-EQUAL",
            28_000L
        )
        val entry = manualEntry(
            reference = "PROVIDER-RECONCILIATION-TIMESTAMP-EQUAL",
            amountRupiah = sale.sale.totalRupiah,
            transactionAtEpochMillis = sale.sale.createdAtEpochMillis
        )

        val result = confirm(
            saleId = sale.sale.id,
            entryId = entry.id,
            reconciledAt = sale.sale.createdAtEpochMillis
        )

        assertTrue(result.message, result.success)
        val stored = database.posDao().getTransactionById(sale.sale.id)
        assertEquals("PAID", stored?.paymentStatus)
        assertEquals(sale.sale.createdAtEpochMillis, stored?.paymentConfirmedAtEpochMillis)
        assertEquals(1, repository.observeQrisReconciliationHistory().first().size)
    }

    @Test
    fun concurrentConfirmationOfSameSaleAndStatementEntryCreatesOnlyOnePairing() = runBlocking {
        val sale = createPendingSale("RECONCILIATION-CONCURRENT", 29_000L)
        val entry = manualEntry(
            reference = "PROVIDER-RECONCILIATION-CONCURRENT",
            amountRupiah = sale.sale.totalRupiah,
            transactionAtEpochMillis = sale.sale.createdAtEpochMillis
        )
        val reconciledAt = sale.sale.createdAtEpochMillis + 1_000L

        val attempts = listOf(
            async(Dispatchers.IO) {
                confirm(sale.sale.id, entry.id, reconciledAt = reconciledAt)
            },
            async(Dispatchers.IO) {
                confirm(sale.sale.id, entry.id, reconciledAt = reconciledAt)
            }
        ).awaitAll()

        assertEquals(1, attempts.count { it.success })
        assertEquals(1, attempts.count { !it.success })
        assertEquals(1, repository.observeQrisReconciliationHistory().first().size)
        assertEquals(1, database.posDao().getQrisReconciliationHistory().size)
        val storedSale = database.posDao().getTransactionById(sale.sale.id)
        assertEquals("PAID", storedSale?.paymentStatus)
        assertEquals(entry.providerTransactionReference, storedSale?.paymentReference)
        assertTrue(repository.observeUnmatchedQrisStatementEntries().first().isEmpty())
    }

    @Test
    fun daoRejectsEarlierReconciliationTimestampInsideRoomTransaction() = runBlocking {
        val sale = createPendingSale(
            "RECONCILIATION-TIMESTAMP-DAO",
            27_000L
        )
        assertTrue(
            "The test requires a positive sale timestamp.",
            sale.sale.createdAtEpochMillis > 1L
        )
        val entry = manualEntry(
            reference = "PROVIDER-RECONCILIATION-TIMESTAMP-DAO",
            amountRupiah = sale.sale.totalRupiah,
            transactionAtEpochMillis = sale.sale.createdAtEpochMillis
        )

        val attempt = runCatching {
            database.posDao().insertQrisReconciliationRecord(
                reconciliation = QrisReconciliationEntity(
                    posTransactionId = sale.sale.id,
                    statementEntryId = entry.id,
                    verificationMethod = QrisVerificationMethods.MANUAL_STATEMENT_ENTRY,
                    reconciledAtEpochMillis = sale.sale.createdAtEpochMillis - 1L,
                    reconciledByLabel = "Synthetic cashier"
                )
            )
        }

        assertTrue(attempt.isFailure)
        assertTrue(
            attempt.exceptionOrNull()?.message.orEmpty()
                .contains("earlier than POS transaction time")
        )
        assertTrue(repository.observeQrisReconciliationHistory().first().isEmpty())
        val stored = database.posDao().getTransactionById(sale.sale.id)
        assertEquals("PENDING_VERIFICATION", stored?.paymentStatus)
        assertEquals(0L, stored?.paidRupiah)
        assertEquals(0L, stored?.changeRupiah)
        assertNull(stored?.paymentConfirmedAtEpochMillis)
        assertNull(stored?.paymentReference)
    }

    @Test
    fun successfulReconciliationPaysOnlySelectedSaleAndPersistsReferenceTimestampAndHistory() = runBlocking {
        val selectedSale = createPendingSale("SELECTED-SALE", 25_000L)
        val otherSale = createPendingSale("OTHER-SALE", 17_000L)
        val entry = manualEntry(
            reference = "PROVIDER-CONFIRMED-25000",
            amountRupiah = selectedSale.sale.totalRupiah,
            merchantId = "MID-SELECTED",
            transactionAtEpochMillis = selectedSale.sale.createdAtEpochMillis,
        )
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
        assertEquals("PROVIDER-CONFIRMED-25000", selectedStored?.paymentReference)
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
        assertEquals(QrisVerificationMethods.MANUAL_STATEMENT_ENTRY, history.single().verificationMethod)
        assertEquals(reconciledAt, history.single().reconciledAtEpochMillis)

        val pendingIds = repository.observePendingQrisTransactions().first().map { it.id }
        assertEquals(listOf(otherSale.sale.id), pendingIds)
        assertTrue(repository.observeUnmatchedQrisStatementEntries().first().isEmpty())
    }

    @Test
    fun reusingStatementEntryOrPosSaleIsRejectedWithoutDuplicateHistory() = runBlocking {
        val firstSale = createPendingSale("REUSE-FIRST", 30_000L)
        val secondSale = createPendingSale("REUSE-SECOND", 31_000L)
        val firstEntry = manualEntry(
            reference = "PROVIDER-REUSE-ENTRY",
            amountRupiah = firstSale.sale.totalRupiah,
            transactionAtEpochMillis = firstSale.sale.createdAtEpochMillis,
        )
        val firstResult = confirm(firstSale.sale.id, firstEntry.id)
        assertTrue(firstResult.message, firstResult.success)

        val reusedEntryResult = confirm(secondSale.sale.id, firstEntry.id)
        assertFalse(reusedEntryResult.success)
        assertTrue(reusedEntryResult.message.contains("already been reconciled"))

        val secondEntry = manualEntry(
            reference = "PROVIDER-REUSE-SALE",
            amountRupiah = firstSale.sale.totalRupiah,
            transactionAtEpochMillis = firstSale.sale.createdAtEpochMillis,
        )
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
        val entry = manualEntry(
            reference = "PROVIDER-WRONG-AMOUNT",
            amountRupiah = 39_999L,
            transactionAtEpochMillis = sale.sale.createdAtEpochMillis,
        )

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
    fun manualEntryRejectsFailedReversedAndUnknownProviderStatuses() = runBlocking {
        val statuses = listOf(
            QrisProviderTransactionStatus.FAILED,
            QrisProviderTransactionStatus.REVERSED,
            QrisProviderTransactionStatus.UNKNOWN
        )
        statuses.forEach { status ->
            val sale = createPendingSale("STATUS-${status.name}", 45_000L)
            val result = runCatching {
                manualEntry(
                    reference = "PROVIDER-STATUS-${status.name}",
                    amountRupiah = sale.sale.totalRupiah,
                    transactionAtEpochMillis = sale.sale.createdAtEpochMillis,
                    status = status
                )
            }
            assertTrue("Unexpected manual entry acceptance for $status.", result.isFailure)
            assertEquals(
                "PENDING_VERIFICATION",
                database.posDao().getTransactionById(sale.sale.id)?.paymentStatus
            )
        }
        assertTrue(repository.observeQrisReconciliationHistory().first().isEmpty())
    }

    @Test
    fun manualEntryRejectsUnsupportedCurrency() = runBlocking {
        val sale = createPendingSale("UNSUPPORTED-CURRENCY", 50_000L)
        val result = runCatching {
            manualEntry(
                reference = "PROVIDER-UNSUPPORTED-CURRENCY",
                amountRupiah = sale.sale.totalRupiah,
                currency = "USD",
                transactionAtEpochMillis = sale.sale.createdAtEpochMillis
            )
        }

        assertTrue(result.isFailure)
        assertEquals(
            "PENDING_VERIFICATION",
            database.posDao().getTransactionById(sale.sale.id)?.paymentStatus
        )
    }

    @Test
    fun merchantMismatchIsRejected() = runBlocking {
        val sale = createPendingSale("MERCHANT-MISMATCH", 55_000L)
        val entry = manualEntry(
            reference = "PROVIDER-MERCHANT-MISMATCH",
            amountRupiah = sale.sale.totalRupiah,
            merchantId = "MID-STATEMENT",
            transactionAtEpochMillis = sale.sale.createdAtEpochMillis,
        )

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
        val entry = manualEntry(
            reference = "PROVIDER-ROLLBACK-REF",
            amountRupiah = sale.sale.totalRupiah,
            transactionAtEpochMillis = sale.sale.createdAtEpochMillis,
        )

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
        val entry = manualEntry(
            reference = "PROVIDER-REPEATED-REF",
            amountRupiah = sale.sale.totalRupiah,
            transactionAtEpochMillis = sale.sale.createdAtEpochMillis,
        )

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
        assertEquals("PROVIDER-REPEATED-REF", stored?.paymentReference)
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

    private suspend fun manualEntry(
        reference: String,
        amountRupiah: Long,
        merchantId: String? = null,
        currency: String? = "IDR",
        transactionAtEpochMillis: Long = 1_800_000_000_000L,
        status: QrisProviderTransactionStatus = QrisProviderTransactionStatus.SUCCESS
    ) = repository.createManualQrisStatementEntry(
        QrisManualStatementEntryRequest(
            provider = "TEST_PROVIDER",
            transaction = QrisProviderTransaction(
                providerTransactionReference = reference,
                status = status,
                amountRupiah = amountRupiah,
                currency = currency,
                transactionAtEpochMillis = transactionAtEpochMillis,
                merchantInformation = merchantId?.let {
                    QrisMerchantInformation(merchantId = it)
                }
            ),
            attestedAgainstActualStatement = true,
            enteredAtEpochMillis = transactionAtEpochMillis,
            enteredByLabel = "Synthetic cashier"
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
        verificationMethod = QrisVerificationMethods.MANUAL_STATEMENT_ENTRY,
        reconciledAtEpochMillis = reconciledAt,
        reconciledByLabel = "Synthetic cashier"
    )
}
