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
import id.berkahtigaputeri.basicpos.domain.model.QrisManualStatementEntryRequest
import id.berkahtigaputeri.basicpos.domain.model.QrisMerchantInformation
import id.berkahtigaputeri.basicpos.domain.model.QrisProviderTransaction
import id.berkahtigaputeri.basicpos.domain.model.QrisProviderTransactionStatus
import id.berkahtigaputeri.basicpos.domain.model.QrisStatementBatch
import id.berkahtigaputeri.basicpos.domain.model.QrisStatementEntry
import id.berkahtigaputeri.basicpos.domain.model.QrisStatementImportIssue
import id.berkahtigaputeri.basicpos.domain.model.QrisStatementImportResult
import id.berkahtigaputeri.basicpos.domain.model.QrisStatementSourceType
import id.berkahtigaputeri.basicpos.domain.model.QrisVerificationMethods
import id.berkahtigaputeri.basicpos.domain.model.QrisCandidateMatchType
import id.berkahtigaputeri.basicpos.domain.model.SalesReturnLineInput
import id.berkahtigaputeri.basicpos.domain.model.SalesReturnRequest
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
class PosRepositoryQrisReconciliationTest {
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
    fun pendingQrisCheckoutIsExplicitZeroPaidAndExcludedFromPaidFinance() = runBlocking {
        val product = insertProduct("Pending QRIS", "QRIS-PENDING-01")
        val receipt = repository.createPendingQrisTransaction(pendingRequest(product.id))

        assertEquals(PaymentMethod.QRIS_STATIC, receipt.sale.paymentMethod)
        assertEquals(PaymentStatus.PENDING_VERIFICATION, receipt.sale.paymentStatus)
        assertEquals(0L, receipt.sale.paidRupiah)
        assertEquals(0L, receipt.sale.changeRupiah)
        assertNull(receipt.sale.paymentConfirmedAtEpochMillis)

        val persisted = repository.getTransactionReceipt(receipt.sale.id)
        assertNotNull(persisted)
        assertEquals(PaymentStatus.PENDING_VERIFICATION, persisted?.sale?.paymentStatus)
        assertEquals(1, repository.observePendingQrisTransactions().first().size)
        assertEquals(0L, database.posDao().observeTransactionCount().first())
        assertEquals(
            0L,
            database.posDao().observeSalesBetween(0L, System.currentTimeMillis() + 60_000L).first()
        )

        val refundAttempt = runCatching {
            repository.returnSaleItems(
                SalesReturnRequest(
                    sourceTransactionId = receipt.sale.id,
                    lines = listOf(
                        SalesReturnLineInput(
                            sourceTransactionItemId = receipt.items.single().id,
                            quantity = 1L,
                            restock = false
                        )
                    )
                )
            )
        }
        assertTrue("An unpaid pending QRIS sale must not create a cash refund.", refundAttempt.isFailure)
        assertEquals(0L, database.posDao().observeTransactionCount().first())
    }

    @Test
    fun dashboardKeepsPaidTotalsSeparateAndIncludesPendingAcrossDifferentDates() = runBlocking {
        val yesterday = java.util.Calendar.getInstance().apply {
            set(java.util.Calendar.HOUR_OF_DAY, 9)
            set(java.util.Calendar.MINUTE, 0)
            set(java.util.Calendar.SECOND, 0)
            set(java.util.Calendar.MILLISECOND, 0)
            add(java.util.Calendar.DAY_OF_YEAR, -1)
        }.timeInMillis
        var transactionTimestamp = yesterday
        val clockedRepository = PosRepositoryImpl(
            database = database,
            nowProvider = { transactionTimestamp }
        )
        clockedRepository.saveProduct(
            Product(
                name = "Dashboard QRIS",
                sku = "DASHBOARD-QRIS-01",
                priceRupiah = 5_000L,
                stockQuantity = 6L,
                inputAverageCostRupiah = 2_000L
            )
        )
        val product = clockedRepository.observeProducts().first()
            .single { it.sku == "DASHBOARD-QRIS-01" }

        val yesterdayPending = clockedRepository.createPendingQrisTransaction(
            pendingRequest(product.id).copy(taxRupiah = 500L)
        )

        transactionTimestamp = System.currentTimeMillis()
        val todayPending = clockedRepository.createPendingQrisTransaction(
            pendingRequest(product.id).copy(taxRupiah = 500L)
        )
        val paidToday = clockedRepository.checkout(
            CheckoutRequest(
                lines = listOf(CheckoutLine(product.id, 1L)),
                taxRupiah = 1_000L,
                paidRupiah = 6_000L
            )
        )

        val summary = clockedRepository.observeDashboardSummary().first()

        assertEquals(PaymentStatus.PAID, paidToday.sale.paymentStatus)
        assertEquals(PaymentStatus.PENDING_VERIFICATION, yesterdayPending.sale.paymentStatus)
        assertEquals(PaymentStatus.PENDING_VERIFICATION, todayPending.sale.paymentStatus)
        assertEquals(1L, summary.transactionCountToday)
        assertEquals(paidToday.sale.totalRupiah, summary.totalSalesTodayRupiah)
        assertEquals(2L, summary.pendingQrisTransactionCount)
        assertEquals(
            Math.addExact(
                yesterdayPending.sale.totalRupiah,
                todayPending.sale.totalRupiah
            ),
            summary.pendingQrisTotalRupiah
        )
        assertEquals(6_000L, summary.totalSalesTodayRupiah)
        assertEquals(11_000L, summary.pendingQrisTotalRupiah)
        assertEquals(
            setOf(PaymentStatus.PAID, PaymentStatus.PENDING_VERIFICATION),
            summary.recentTransactions.map { it.paymentStatus }.toSet()
        )

        val profitProjection = database.posDao().observeProfitLossBetween(
            yesterday,
            System.currentTimeMillis() + 60_000L
        ).first()
        assertEquals(1L, profitProjection.transactionCount)
        assertEquals(paidToday.sale.subtotalRupiah, profitProjection.grossSalesRupiah)
    }

    @Test
    fun suppliedPendingReferenceCanIdentifyExactCandidateWithoutConfirmingPayment() = runBlocking {
        val product = insertProduct("QRIS Exact Reference", "QRIS-EXACT-01")
        val providerReference = "BRI-REF-EXACT-01"
        val sale = repository.createPendingQrisTransaction(
            pendingRequest(product.id, paymentReference = providerReference)
        )
        assertEquals(providerReference, sale.sale.paymentReference)
        assertEquals(
            PaymentStatus.PENDING_VERIFICATION,
            repository.getTransactionReceipt(sale.sale.id)?.sale?.paymentStatus
        )

        val imported = repository.importQrisStatementBatch(
            QrisStatementImportResult(
                batch = csvBatch(hash = "d".repeat(64), total = 1),
                validEntries = listOf(
                    statementEntry(
                        reference = providerReference,
                        amountRupiah = sale.sale.totalRupiah,
                        timestamp = sale.sale.createdAtEpochMillis
                    )
                )
            )
        )
        val candidates = repository.findQrisMatchingCandidates(
            statementEntryId = imported.validEntries.single().id,
            maxTimeDifferenceMillis = 60_000L
        )
        assertEquals(QrisCandidateMatchType.EXACT_REFERENCE, candidates.matchType)
        assertEquals(sale.sale.id, candidates.uniquelyIdentifiedCandidate?.id)
        assertTrue(candidates.requiresExplicitConfirmation)
        assertEquals(
            PaymentStatus.PENDING_VERIFICATION,
            repository.getTransactionReceipt(sale.sale.id)?.sale?.paymentStatus
        )
    }

    @Test
    fun statementImportRetainsInvalidAndDuplicateRowsAndNeverPaysSale() = runBlocking {
        val product = insertProduct("Imported QRIS", "QRIS-IMPORT-01")
        val sale = repository.createPendingQrisTransaction(pendingRequest(product.id))
        val now = System.currentTimeMillis()
        val duplicateEntry = statementEntry(
            reference = "BRI-REF-DUPLICATE",
            amountRupiah = sale.sale.totalRupiah,
            timestamp = now
        )
        val invalidEntry = statementEntry(
            reference = "BRI-REF-INVALID",
            amountRupiah = 0L,
            timestamp = now
        )
        val imported = repository.importQrisStatementBatch(
            QrisStatementImportResult(
                batch = csvBatch(hash = "a".repeat(64), total = 3),
                validEntries = listOf(duplicateEntry, duplicateEntry, invalidEntry)
            )
        )

        assertEquals(1, imported.validEntries.size)
        assertEquals(1, imported.duplicateEntries.size)
        assertEquals(1, imported.invalidEntries.size)
        assertEquals(1, imported.batch.validEntries)
        assertEquals(2, imported.batch.invalidEntries)
        assertEquals(1, repository.observeUnmatchedQrisStatementEntries().first().size)
        assertEquals(PaymentStatus.PENDING_VERIFICATION, repository.getTransactionReceipt(sale.sale.id)?.sale?.paymentStatus)

        val reusedReference = repository.importQrisStatementBatch(
            QrisStatementImportResult(
                batch = csvBatch(hash = "b".repeat(64), total = 1),
                validEntries = listOf(duplicateEntry)
            )
        )
        assertTrue(reusedReference.validEntries.isEmpty())
        assertEquals(1, reusedReference.duplicateEntries.size)
        assertEquals(0, reusedReference.batch.validEntries)

        val reusedFile = repository.importQrisStatementBatch(
            QrisStatementImportResult(
                batch = csvBatch(hash = "a".repeat(64), total = 1),
                validEntries = listOf(duplicateEntry)
            )
        )
        assertTrue(reusedFile.validEntries.isEmpty())
        assertTrue(reusedFile.warnings.any { it.contains("already been imported") })
        assertEquals(2, repository.observeQrisStatementBatches().first().size)
        assertEquals(PaymentStatus.PENDING_VERIFICATION, repository.getTransactionReceipt(sale.sale.id)?.sale?.paymentStatus)
        assertEquals(0L, database.posDao().observeTransactionCount().first())
    }

    @Test
    fun amountAndTimeSuggestionRequiresFinalValidationAndAtomicConfirmation() = runBlocking {
        val product = insertProduct("QRIS Match", "QRIS-MATCH-01")
        val sale = repository.createPendingQrisTransaction(pendingRequest(product.id))
        val now = sale.sale.createdAtEpochMillis
        val imported = repository.importQrisStatementBatch(
            QrisStatementImportResult(
                batch = csvBatch(hash = "c".repeat(64), total = 1),
                validEntries = listOf(
                    statementEntry(
                        reference = "BRI-REF-MATCH-01",
                        amountRupiah = sale.sale.totalRupiah,
                        timestamp = now,
                        merchantId = "MID-001"
                    )
                )
            )
        )
        val entry = imported.validEntries.single()

        val candidates = repository.findQrisMatchingCandidates(
            statementEntryId = entry.id,
            maxTimeDifferenceMillis = 60_000L
        )
        assertEquals(QrisCandidateMatchType.AMOUNT_AND_TIME_SUGGESTION, candidates.matchType)
        assertTrue(candidates.requiresManualSelection)
        assertTrue(candidates.requiresExplicitConfirmation)
        assertEquals(PaymentStatus.PENDING_VERIFICATION, repository.getTransactionReceipt(sale.sale.id)?.sale?.paymentStatus)

        val reconciledAt = now + 1_000L
        val result = repository.confirmQrisReconciliation(
            posTransactionId = sale.sale.id,
            statementEntryId = entry.id,
            expectedMerchantInformation = QrisMerchantInformation(merchantId = "MID-001"),
            verificationMethod = "CSV_STATEMENT_REVIEW",
            reconciledAtEpochMillis = reconciledAt,
            reconciledByLabel = "Cashier"
        )
        assertTrue(result.message, result.success)
        assertNotNull(result.reconciliationId)
        assertTrue(result.warnings.isEmpty())

        val paidReceipt = repository.getTransactionReceipt(sale.sale.id)!!
        assertEquals(PaymentStatus.PAID, paidReceipt.sale.paymentStatus)
        assertEquals(paidReceipt.sale.totalRupiah, paidReceipt.sale.paidRupiah)
        assertEquals(0L, paidReceipt.sale.changeRupiah)
        assertEquals(reconciledAt, paidReceipt.sale.paymentConfirmedAtEpochMillis)
        assertEquals("BRI-REF-MATCH-01", paidReceipt.sale.paymentReference)
        assertTrue(repository.observePendingQrisTransactions().first().isEmpty())
        assertEquals(1L, database.posDao().observeTransactionCount().first())
        assertEquals(
            paidReceipt.sale.totalRupiah,
            database.posDao().observeSalesBetween(0L, System.currentTimeMillis() + 60_000L).first()
        )

        val history = repository.observeQrisReconciliationHistory().first().single()
        assertEquals(result.reconciliationId, history.id)
        assertEquals(sale.sale.id, history.posTransactionId)
        assertEquals(entry.id, history.statementEntryId)
        assertEquals("CSV_STATEMENT_REVIEW", history.verificationMethod)

        val repeated = repository.confirmQrisReconciliation(
            posTransactionId = sale.sale.id,
            statementEntryId = entry.id,
            expectedMerchantInformation = QrisMerchantInformation(merchantId = "MID-001"),
            verificationMethod = "CSV_STATEMENT_REVIEW",
            reconciledAtEpochMillis = reconciledAt + 1L,
            reconciledByLabel = "Cashier"
        )
        assertFalse(repeated.success)
        assertTrue(repeated.message.contains("already been reconciled"))
        assertEquals(1, repository.observeQrisReconciliationHistory().first().size)
    }

    @Test
    fun manualEntryRequiresAttestationAndUsesManualVerificationMethod() = runBlocking {
        val product = insertProduct("Manual QRIS", "QRIS-MANUAL-01")
        val sale = repository.createPendingQrisTransaction(pendingRequest(product.id))
        val now = sale.sale.createdAtEpochMillis
        val transaction = QrisProviderTransaction(
            providerTransactionReference = "BRI-MANUAL-REF-01",
            status = QrisProviderTransactionStatus.SUCCESS,
            amountRupiah = sale.sale.totalRupiah,
            currency = "IDR",
            transactionAtEpochMillis = now,
            merchantInformation = QrisMerchantInformation(merchantId = "MID-MANUAL")
        )

        val missingAttestation = runCatching {
            repository.createManualQrisStatementEntry(
                QrisManualStatementEntryRequest(
                    provider = "BRI",
                    transaction = transaction,
                    attestedAgainstActualStatement = false,
                    enteredAtEpochMillis = now,
                    enteredByLabel = "Cashier"
                )
            )
        }
        assertTrue(missingAttestation.isFailure)
        assertTrue(repository.observeQrisStatementBatches().first().isEmpty())

        val entry = repository.createManualQrisStatementEntry(
            QrisManualStatementEntryRequest(
                provider = "BRI",
                transaction = transaction,
                attestedAgainstActualStatement = true,
                enteredAtEpochMillis = now,
                enteredByLabel = "Cashier"
            )
        )
        assertEquals(QrisStatementSourceType.MANUAL, repository.observeQrisStatementBatches().first().single().sourceType)

        val wrongMethod = repository.confirmQrisReconciliation(
            posTransactionId = sale.sale.id,
            statementEntryId = entry.id,
            expectedMerchantInformation = QrisMerchantInformation(merchantId = "MID-MANUAL"),
            verificationMethod = "CSV_STATEMENT_REVIEW",
            reconciledAtEpochMillis = now + 2_000L
        )
        assertFalse(wrongMethod.success)

        val result = repository.confirmQrisReconciliation(
            posTransactionId = sale.sale.id,
            statementEntryId = entry.id,
            expectedMerchantInformation = QrisMerchantInformation(merchantId = "MID-MANUAL"),
            verificationMethod = QrisVerificationMethods.MANUAL_STATEMENT_ENTRY,
            reconciledAtEpochMillis = now + 3_000L,
            reconciledByLabel = "Cashier"
        )
        assertTrue(result.message, result.success)
        assertEquals(
            QrisVerificationMethods.MANUAL_STATEMENT_ENTRY,
            repository.observeQrisReconciliationHistory().first().single().verificationMethod
        )
    }

    private suspend fun insertProduct(name: String, sku: String): Product {
        repository.saveProduct(
            Product(
                name = name,
                sku = sku,
                priceRupiah = 5_000L,
                stockQuantity = 4L,
                inputAverageCostRupiah = 2_000L
            )
        )
        return repository.observeProducts().first().single { it.sku == sku }
    }

    private fun pendingRequest(
        productId: Long,
        paymentReference: String? = null
    ) = CheckoutRequest(
        lines = listOf(CheckoutLine(productId = productId, quantity = 1L)),
        paidRupiah = 0L,
        paymentMethod = PaymentMethod.QRIS_STATIC,
        paymentReference = paymentReference,
        paymentConfirmedByCashier = false,
        paymentStatus = PaymentStatus.PENDING_VERIFICATION
    )

    private fun csvBatch(hash: String, total: Int) = QrisStatementBatch(
        provider = "BRI",
        sourceType = QrisStatementSourceType.CSV,
        fileName = "statement.csv",
        contentHash = hash,
        importedAtEpochMillis = System.currentTimeMillis(),
        importedByLabel = "Cashier",
        totalEntries = total,
        validEntries = total,
        invalidEntries = 0
    )

    private fun statementEntry(
        reference: String,
        amountRupiah: Long,
        timestamp: Long,
        merchantId: String? = "MID-001"
    ) = QrisStatementEntry(
        batchId = 0L,
        provider = "BRI",
        providerTransactionReference = reference,
        merchantId = merchantId,
        amountRupiah = amountRupiah,
        currency = "IDR",
        providerTransactionDateEpochMillis = timestamp,
        providerTransactionStatus = QrisProviderTransactionStatus.SUCCESS
    )
}
