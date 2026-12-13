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
import id.berkahtigaputeri.basicpos.domain.model.QrisStatementSourceType
import id.berkahtigaputeri.basicpos.domain.model.QrisVerificationMethods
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
    fun manualEntryRequiresAttestationAndUsesManualVerificationMethod() = runBlocking {
        val product = insertProduct("Manual QRIS", "QRIS-MANUAL-01")
        val sale = repository.createPendingQrisTransaction(pendingRequest(product.id))
        val now = sale.sale.createdAtEpochMillis
        val transaction = QrisProviderTransaction(
            providerTransactionReference = "PROVIDER-MANUAL-REF-01",
            status = QrisProviderTransactionStatus.SUCCESS,
            amountRupiah = sale.sale.totalRupiah,
            currency = "IDR",
            transactionAtEpochMillis = now,
            merchantInformation = QrisMerchantInformation(merchantId = "MID-MANUAL")
        )

        val missingAttestation = runCatching {
            repository.createManualQrisStatementEntry(
                QrisManualStatementEntryRequest(
                    provider = "TEST_PROVIDER",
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
                provider = "TEST_PROVIDER",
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
            verificationMethod = "INVALID_VERIFICATION_METHOD",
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

    @Test
    fun personalTransferReceiptConfirmationMarksPaidWithoutStatementArtifacts() = runBlocking {
        val product = insertProduct("Personal transfer", "PERSONAL-TRANSFER-01")
        val pending = createPendingPersonalTransfer(product.id)
        val confirmedAt = pending.sale.createdAtEpochMillis + 2_000L

        repository.confirmPersonalQrisTransferReceived(
            transactionId = pending.sale.id,
            expectedTotalRupiah = pending.sale.totalRupiah,
            confirmedAtEpochMillis = confirmedAt
        )

        val confirmed = repository.getTransactionReceipt(pending.sale.id)!!.sale
        assertEquals(PaymentMethod.PERSONAL_QRIS_TRANSFER, confirmed.paymentMethod)
        assertEquals(PaymentStatus.PAID, confirmed.paymentStatus)
        assertEquals(confirmed.totalRupiah, confirmed.paidRupiah)
        assertEquals(0L, confirmed.changeRupiah)
        assertEquals(confirmedAt, confirmed.paymentConfirmedAtEpochMillis)
        assertNull(confirmed.paymentReference)
        assertEquals(1L, database.posDao().observeTransactionCount().first())
        assertTrue(repository.observeQrisStatementBatches().first().isEmpty())
        assertTrue(repository.observeQrisReconciliationHistory().first().isEmpty())
        assertEquals(
            3L,
            repository.observeProducts().first().single { it.id == product.id }.stockQuantity
        )
    }

    @Test
    fun repeatedPersonalTransferConfirmationIsRejectedWithoutChangingAccountingValues() = runBlocking {
        val product = insertProduct("Repeat transfer", "PERSONAL-TRANSFER-02")
        val pending = createPendingPersonalTransfer(product.id)
        val firstConfirmedAt = pending.sale.createdAtEpochMillis + 2_000L

        repository.confirmPersonalQrisTransferReceived(
            transactionId = pending.sale.id,
            expectedTotalRupiah = pending.sale.totalRupiah,
            confirmedAtEpochMillis = firstConfirmedAt
        )

        val repeatedAttempt = runCatching {
            repository.confirmPersonalQrisTransferReceived(
                transactionId = pending.sale.id,
                expectedTotalRupiah = pending.sale.totalRupiah,
                confirmedAtEpochMillis = firstConfirmedAt + 5_000L
            )
        }
        assertTrue("Already-paid personal transfers must reject repeated confirmation.", repeatedAttempt.isFailure)

        val duplicateDaoUpdate = database.posDao().confirmPendingPersonalQrisTransfer(
            transactionId = pending.sale.id,
            expectedTotalRupiah = pending.sale.totalRupiah,
            paymentConfirmedAtEpochMillis = firstConfirmedAt + 10_000L
        )
        assertEquals(0, duplicateDaoUpdate)

        val unchanged = repository.getTransactionReceipt(pending.sale.id)!!.sale
        assertEquals(PaymentStatus.PAID, unchanged.paymentStatus)
        assertEquals(unchanged.totalRupiah, unchanged.paidRupiah)
        assertEquals(0L, unchanged.changeRupiah)
        assertEquals(firstConfirmedAt, unchanged.paymentConfirmedAtEpochMillis)
        assertEquals(1L, database.posDao().observeTransactionCount().first())
        assertTrue(repository.observeQrisReconciliationHistory().first().isEmpty())
        assertEquals(
            3L,
            repository.observeProducts().first().single { it.id == product.id }.stockQuantity
        )
    }

    @Test
    fun personalTransferConfirmationRejectsMissingTransactionInvalidAndStaleAmounts() = runBlocking {
        val product = insertProduct("Validation transfer", "PERSONAL-TRANSFER-03")
        val pending = createPendingPersonalTransfer(product.id)
        val confirmedAt = pending.sale.createdAtEpochMillis + 2_000L

        val missing = runCatching {
            repository.confirmPersonalQrisTransferReceived(
                transactionId = Long.MAX_VALUE,
                expectedTotalRupiah = pending.sale.totalRupiah,
                confirmedAtEpochMillis = confirmedAt
            )
        }
        assertTrue(missing.isFailure)

        val invalidAmount = runCatching {
            repository.confirmPersonalQrisTransferReceived(
                transactionId = pending.sale.id,
                expectedTotalRupiah = 0L,
                confirmedAtEpochMillis = confirmedAt
            )
        }
        assertTrue(invalidAmount.isFailure)

        val staleAmount = runCatching {
            repository.confirmPersonalQrisTransferReceived(
                transactionId = pending.sale.id,
                expectedTotalRupiah = pending.sale.totalRupiah + 1L,
                confirmedAtEpochMillis = confirmedAt
            )
        }
        assertTrue(staleAmount.isFailure)

        val unchanged = repository.getTransactionReceipt(pending.sale.id)!!.sale
        assertEquals(PaymentStatus.PENDING_VERIFICATION, unchanged.paymentStatus)
        assertEquals(0L, unchanged.paidRupiah)
        assertEquals(0L, unchanged.changeRupiah)
        assertNull(unchanged.paymentConfirmedAtEpochMillis)
        assertEquals(0L, database.posDao().observeTransactionCount().first())
    }

    @Test
    fun personalTransferConfirmationRejectsCashAndStaticQrisTransactions() = runBlocking {
        val product = insertProduct("Wrong method", "PERSONAL-TRANSFER-04")
        val cashSale = repository.checkout(
            CheckoutRequest(
                lines = listOf(CheckoutLine(product.id, 1L)),
                paidRupiah = 5_000L,
                paymentMethod = PaymentMethod.CASH
            )
        )
        val pendingStaticQris = repository.createPendingQrisTransaction(
            pendingRequest(product.id)
        )
        val confirmedAt = System.currentTimeMillis()

        val cashAttempt = runCatching {
            repository.confirmPersonalQrisTransferReceived(
                transactionId = cashSale.sale.id,
                expectedTotalRupiah = cashSale.sale.totalRupiah,
                confirmedAtEpochMillis = confirmedAt
            )
        }
        assertTrue(cashAttempt.isFailure)

        val staticQrisAttempt = runCatching {
            repository.confirmPersonalQrisTransferReceived(
                transactionId = pendingStaticQris.sale.id,
                expectedTotalRupiah = pendingStaticQris.sale.totalRupiah,
                confirmedAtEpochMillis = confirmedAt
            )
        }
        assertTrue(staticQrisAttempt.isFailure)

        assertEquals(
            PaymentStatus.PAID,
            repository.getTransactionReceipt(cashSale.sale.id)!!.sale.paymentStatus
        )
        val unchangedStatic = repository.getTransactionReceipt(pendingStaticQris.sale.id)!!.sale
        assertEquals(PaymentStatus.PENDING_VERIFICATION, unchangedStatic.paymentStatus)
        assertEquals(0L, unchangedStatic.paidRupiah)
        assertNull(unchangedStatic.paymentConfirmedAtEpochMillis)
        assertTrue(repository.observeQrisReconciliationHistory().first().isEmpty())
    }

    private suspend fun createPendingPersonalTransfer(productId: Long) =
        repository.createPendingPersonalQrisTransferTransaction(
            CheckoutRequest(
                lines = listOf(CheckoutLine(productId = productId, quantity = 1L)),
                paidRupiah = 0L,
                paymentMethod = PaymentMethod.PERSONAL_QRIS_TRANSFER,
                paymentReference = null,
                paymentConfirmedByCashier = false,
                paymentStatus = PaymentStatus.PENDING_VERIFICATION,
                expectedTotalRupiah = 5_000L
            )
        )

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

}
