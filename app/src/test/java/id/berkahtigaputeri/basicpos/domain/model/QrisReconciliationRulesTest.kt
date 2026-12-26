package id.berkahtigaputeri.basicpos.domain.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class QrisReconciliationRulesTest {
    @Test
    fun acceptsSuccessfulIdrProviderTransactionWithExactPosAmount() {
        val result = QrisReconciliationRules.validate(
            providerTransaction = providerTransaction(),
            posTransaction = pendingQrisSale()
        )

        assertTrue(result.violations.toString(), result.isValid)
        assertTrue(result.canConfirmPayment)
        assertTrue(result.warnings.isEmpty())
    }

    @Test
    fun rejectsFailedProviderStatus() {
        val result = validate(status = QrisProviderTransactionStatus.FAILED)

        assertTrue(
            result.violations.toString(),
            QrisReconciliationViolation.PROVIDER_TRANSACTION_NOT_SUCCESSFUL in result.violations
        )
    }

    @Test
    fun rejectsReversedProviderStatusAndSeparateReversalIndicator() {
        val reversedStatus = validate(status = QrisProviderTransactionStatus.REVERSED)
        assertTrue(
            reversedStatus.violations.toString(),
            QrisReconciliationViolation.PROVIDER_TRANSACTION_REVERSED in reversedStatus.violations
        )
        assertTrue(
            reversedStatus.violations.toString(),
            QrisReconciliationViolation.PROVIDER_TRANSACTION_NOT_SUCCESSFUL in reversedStatus.violations
        )

        val reversalIndicator = QrisReconciliationRules.validate(
            providerTransaction = providerTransaction(isReversed = true),
            posTransaction = pendingQrisSale()
        )
        assertTrue(
            reversalIndicator.violations.toString(),
            QrisReconciliationViolation.PROVIDER_TRANSACTION_REVERSED in reversalIndicator.violations
        )
        assertTrue(
            reversalIndicator.violations.toString(),
            QrisReconciliationViolation.PROVIDER_TRANSACTION_NOT_SUCCESSFUL in reversalIndicator.violations
        )
    }

    @Test
    fun rejectsUnknownProviderStatus() {
        val result = validate(status = QrisProviderTransactionStatus.UNKNOWN)

        assertTrue(
            result.violations.toString(),
            QrisReconciliationViolation.PROVIDER_TRANSACTION_NOT_SUCCESSFUL in result.violations
        )
    }

    @Test
    fun rejectsMissingOrBlankProviderReference() {
        listOf(null, "", "   ").forEach { reference ->
            val result = QrisReconciliationRules.validate(
                providerTransaction = providerTransaction(reference = reference),
                posTransaction = pendingQrisSale()
            )

            assertTrue(
                "Expected missing reference violation for '$reference': ${result.violations}",
                QrisReconciliationViolation.MISSING_PROVIDER_TRANSACTION_REFERENCE in result.violations
            )
        }
    }

    @Test
    fun rejectsZeroAndNegativeProviderAmounts() {
        listOf(0L, -1L).forEach { amount ->
            val result = validate(amountRupiah = amount)

            assertTrue(
                "Expected non-positive amount violation for $amount: ${result.violations}",
                QrisReconciliationViolation.PROVIDER_AMOUNT_NOT_POSITIVE in result.violations
            )
        }
    }

    @Test
    fun rejectsProviderAmountThatDoesNotMatchPosTotal() {
        val result = validate(amountRupiah = 25_001L)

        assertTrue(
            result.violations.toString(),
            QrisReconciliationViolation.PROVIDER_AMOUNT_DOES_NOT_MATCH_POS in result.violations
        )
    }

    @Test
    fun rejectsUnsupportedAndMissingCurrency() {
        listOf("USD", "", "   ", null).forEach { currency ->
            val result = QrisReconciliationRules.validate(
                providerTransaction = providerTransaction(currency = currency),
                posTransaction = pendingQrisSale()
            )

            assertTrue(
                "Expected unsupported currency violation for '$currency': ${result.violations}",
                QrisReconciliationViolation.UNSUPPORTED_CURRENCY in result.violations
            )
        }
    }

    @Test
    fun rejectsMerchantIdMismatchWhenBothSidesProvideMid() {
        val result = QrisReconciliationRules.validate(
            providerTransaction = providerTransaction(
                merchantInformation = QrisMerchantInformation(merchantId = "MERCHANT-OTHER")
            ),
            posTransaction = pendingQrisSale(),
            expectedMerchantInformation = QrisMerchantInformation(merchantId = "MERCHANT-POS")
        )

        assertTrue(
            result.violations.toString(),
            QrisReconciliationViolation.MERCHANT_INFORMATION_MISMATCH in result.violations
        )
    }

    @Test
    fun rejectsMerchantNameMismatchWhenBothSidesProvideMerchantName() {
        val result = QrisReconciliationRules.validate(
            providerTransaction = providerTransaction(
                merchantInformation = QrisMerchantInformation(merchantName = "Other Merchant")
            ),
            posTransaction = pendingQrisSale(),
            expectedMerchantInformation = QrisMerchantInformation(merchantName = "BERKAH POS")
        )

        assertTrue(
            result.violations.toString(),
            QrisReconciliationViolation.MERCHANT_INFORMATION_MISMATCH in result.violations
        )
    }

    @Test
    fun warnsWhenStatementMerchantInformationCannotBeCompared() {
        val result = QrisReconciliationRules.validate(
            providerTransaction = providerTransaction(
                merchantInformation = QrisMerchantInformation(
                    merchantId = "MERCHANT-STATEMENT",
                    merchantName = "BERKAH POS"
                )
            ),
            posTransaction = pendingQrisSale(),
            expectedMerchantInformation = null
        )

        assertTrue(result.violations.toString(), result.isValid)
        assertTrue(
            result.warnings.toString(),
            QrisReconciliationWarning.MERCHANT_INFORMATION_NOT_COMPARABLE in result.warnings
        )
        assertTrue(
            result.warnings.single().displayMessage.contains("belum dapat diverifikasi")
        )
    }

    @Test
    fun warnsWhenConfiguredMerchantInformationCannotBeComparedToStatement() {
        val result = QrisReconciliationRules.validate(
            providerTransaction = providerTransaction(merchantInformation = null),
            posTransaction = pendingQrisSale(),
            expectedMerchantInformation = QrisMerchantInformation(
                merchantId = "MERCHANT-POS",
                merchantName = "BERKAH POS"
            )
        )

        assertTrue(result.violations.toString(), result.isValid)
        assertTrue(
            result.warnings.toString(),
            QrisReconciliationWarning.MERCHANT_INFORMATION_NOT_COMPARABLE in result.warnings
        )
        assertTrue(
            result.warnings.single().displayMessage.contains("Periksa nama merchant atau MID")
        )
    }

    @Test
    fun rejectsPreviouslyUsedProviderReference() {
        val result = QrisReconciliationRules.validate(
            providerTransaction = providerTransaction(),
            posTransaction = pendingQrisSale(),
            providerTransactionReferenceAlreadyUsed = true
        )

        assertTrue(
            result.violations.toString(),
            QrisReconciliationViolation.PROVIDER_TRANSACTION_REFERENCE_ALREADY_USED in result.violations
        )
    }

    @Test
    fun rejectsNonQrisSale() {
        val result = QrisReconciliationRules.validate(
            providerTransaction = providerTransaction(),
            posTransaction = paidSale(paymentMethod = PaymentMethod.CASH)
        )

        assertTrue(
            result.violations.toString(),
            QrisReconciliationViolation.POS_TRANSACTION_NOT_QRIS_STATIC in result.violations
        )
    }

    @Test
    fun rejectsAlreadyPaidQrisSale() {
        val result = QrisReconciliationRules.validate(
            providerTransaction = providerTransaction(),
            posTransaction = paidSale(paymentMethod = PaymentMethod.QRIS_STATIC)
        )

        assertTrue(
            result.violations.toString(),
            QrisReconciliationViolation.POS_PAYMENT_NOT_PENDING_VERIFICATION in result.violations
        )
    }

    @Test
    fun acceptsPendingQrisSaleWhenAllRequirementsPass() {
        val result = QrisReconciliationRules.validate(
            providerTransaction = providerTransaction(),
            posTransaction = pendingQrisSale()
        )

        assertTrue(result.violations.toString(), result.isValid)
        assertTrue(result.canConfirmPayment)
    }

    @Test
    fun exactReferenceIdentifiesCandidateButStillRequiresExplicitConfirmation() {
        val sale = pendingQrisSale(paymentReference = "QRIS-REF-1001")
        val result = QrisReconciliationRules.findCandidates(
            providerTransaction = providerTransaction(reference = " QRIS-REF-1001 "),
            posTransactions = listOf(sale),
            maxTimeDifferenceMillis = 5_000L
        )

        assertEquals(QrisCandidateMatchType.EXACT_REFERENCE, result.matchType)
        assertEquals(listOf(sale), result.candidates)
        assertFalse(result.requiresManualSelection)
        assertTrue(result.requiresExplicitConfirmation)
        assertNotNull(result.uniquelyIdentifiedCandidate)
        assertEquals(PaymentStatus.PENDING_VERIFICATION, sale.paymentStatus)
    }

    @Test
    fun amountAndTimeSuggestionRequiresManualSelectionAndConfirmation() {
        val sale = pendingQrisSale(createdAtEpochMillis = 100_000L)
        val result = QrisReconciliationRules.findCandidates(
            providerTransaction = providerTransaction(
                reference = "UNMATCHED-REFERENCE",
                transactionAtEpochMillis = 105_000L
            ),
            posTransactions = listOf(sale),
            maxTimeDifferenceMillis = 5_000L
        )

        assertEquals(QrisCandidateMatchType.AMOUNT_AND_TIME_SUGGESTION, result.matchType)
        assertEquals(listOf(sale), result.candidates)
        assertTrue(result.requiresManualSelection)
        assertTrue(result.requiresExplicitConfirmation)
        assertNull(result.uniquelyIdentifiedCandidate)
        assertEquals(PaymentStatus.PENDING_VERIFICATION, sale.paymentStatus)
    }

    @Test
    fun amountAloneWithoutTimestampDoesNotCreateCandidate() {
        val result = QrisReconciliationRules.findCandidates(
            providerTransaction = providerTransaction(
                reference = null,
                transactionAtEpochMillis = null
            ),
            posTransactions = listOf(pendingQrisSale()),
            maxTimeDifferenceMillis = 60_000L
        )

        assertEquals(QrisCandidateMatchType.NONE, result.matchType)
        assertTrue(result.candidates.isEmpty())
        assertFalse(result.requiresManualSelection)
        assertFalse(result.requiresExplicitConfirmation)
        assertNull(result.uniquelyIdentifiedCandidate)
    }

    private fun validate(
        status: QrisProviderTransactionStatus = QrisProviderTransactionStatus.SUCCESS,
        amountRupiah: Long = 25_000L
    ) = QrisReconciliationRules.validate(
        providerTransaction = providerTransaction(
            status = status,
            amountRupiah = amountRupiah
        ),
        posTransaction = pendingQrisSale()
    )

    private fun providerTransaction(
        reference: String? = "QRIS-REF-1001",
        status: QrisProviderTransactionStatus = QrisProviderTransactionStatus.SUCCESS,
        amountRupiah: Long = 25_000L,
        currency: String? = "IDR",
        transactionAtEpochMillis: Long? = 100_000L,
        merchantInformation: QrisMerchantInformation? = null,
        isReversed: Boolean = false
    ) = QrisProviderTransaction(
        providerTransactionReference = reference,
        status = status,
        amountRupiah = amountRupiah,
        currency = currency,
        transactionAtEpochMillis = transactionAtEpochMillis,
        merchantInformation = merchantInformation,
        isReversed = isReversed
    )

    private fun pendingQrisSale(
        paymentReference: String? = null,
        createdAtEpochMillis: Long = 100_000L
    ) = SaleSummary(
        id = 1L,
        transactionNumber = "POS-TEST-001",
        createdAtEpochMillis = createdAtEpochMillis,
        subtotalRupiah = 25_000L,
        discountRupiah = 0L,
        taxRupiah = 0L,
        totalRupiah = 25_000L,
        paidRupiah = 0L,
        changeRupiah = 0L,
        paymentMethod = PaymentMethod.QRIS_STATIC,
        paymentReference = paymentReference,
        paymentConfirmedAtEpochMillis = null,
        paymentStatus = PaymentStatus.PENDING_VERIFICATION
    )

    private fun paidSale(paymentMethod: PaymentMethod) = SaleSummary(
        id = 2L,
        transactionNumber = "POS-TEST-002",
        createdAtEpochMillis = 100_000L,
        subtotalRupiah = 25_000L,
        discountRupiah = 0L,
        taxRupiah = 0L,
        totalRupiah = 25_000L,
        paidRupiah = 25_000L,
        changeRupiah = 0L,
        paymentMethod = paymentMethod,
        paymentReference = "QRIS-REF-PAID",
        paymentConfirmedAtEpochMillis = 100_001L,
        paymentStatus = PaymentStatus.PAID
    )
}
