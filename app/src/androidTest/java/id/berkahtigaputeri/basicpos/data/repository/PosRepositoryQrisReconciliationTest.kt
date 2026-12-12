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


}
