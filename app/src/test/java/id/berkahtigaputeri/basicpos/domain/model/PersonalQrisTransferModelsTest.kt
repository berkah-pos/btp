package id.berkahtigaputeri.basicpos.domain.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PersonalQrisTransferModelsTest {

    @Test
    fun paymentMethodsKeepExistingStorageValuesAndLabels() {
        assertEquals("CASH", PaymentMethod.CASH.storageValue)
        assertEquals("Tunai", PaymentMethod.CASH.label)
        assertEquals("QRIS_STATIC", PaymentMethod.QRIS_STATIC.storageValue)
        assertEquals("QRIS Statis", PaymentMethod.QRIS_STATIC.label)

        assertEquals(
            "PERSONAL_QRIS_TRANSFER",
            PaymentMethod.PERSONAL_QRIS_TRANSFER.storageValue
        )
        assertEquals(
            "QRIS Transfer Pribadi (Eksperimental)",
            PaymentMethod.PERSONAL_QRIS_TRANSFER.label
        )
        assertEquals(
            PaymentMethod.PERSONAL_QRIS_TRANSFER,
            PaymentMethod.fromStorage("PERSONAL_QRIS_TRANSFER")
        )
        assertEquals(PaymentMethod.CASH, PaymentMethod.fromStorage("UNKNOWN_LEGACY_VALUE"))
    }

    @Test
    fun bothQrisMethodsAcceptPendingPaymentWithZeroPaidAndChange() {
        listOf(PaymentMethod.QRIS_STATIC, PaymentMethod.PERSONAL_QRIS_TRANSFER).forEach { method ->
            val sale = pendingSale(method)
            assertEquals(PaymentStatus.PENDING_VERIFICATION, sale.paymentStatus)
            assertEquals(0L, sale.paidRupiah)
            assertEquals(0L, sale.changeRupiah)
            assertEquals(null, sale.paymentConfirmedAtEpochMillis)

            val request = pendingRequest(method)
            assertEquals(PaymentStatus.PENDING_VERIFICATION, request.paymentStatus)
            assertEquals(0L, request.paidRupiah)
        }
    }

    @Test
    fun pendingPaymentRejectsNonzeroPaidAmountAndCashierConfirmation() {
        listOf(PaymentMethod.QRIS_STATIC, PaymentMethod.PERSONAL_QRIS_TRANSFER).forEach { method ->
            assertIllegalArgument {
                pendingSale(method, paidRupiah = 1L)
            }
            assertIllegalArgument {
                pendingSale(method, changeRupiah = 1L)
            }
            assertIllegalArgument {
                pendingSale(method, paymentConfirmedAtEpochMillis = 1L)
            }
            assertIllegalArgument {
                pendingRequest(method, paidRupiah = 1L)
            }
            assertIllegalArgument {
                pendingRequest(method, paymentConfirmedByCashier = true)
            }
        }
    }

    @Test
    fun personalTransferCannotBePaidWithoutExplicitCashierConfirmation() {
        assertIllegalArgument {
            CheckoutRequest(
                lines = emptyList(),
                paidRupiah = 10_000L,
                paymentMethod = PaymentMethod.PERSONAL_QRIS_TRANSFER
            )
        }

        val confirmedRequest = CheckoutRequest(
            lines = emptyList(),
            paidRupiah = 10_000L,
            paymentMethod = PaymentMethod.PERSONAL_QRIS_TRANSFER,
            paymentConfirmedByCashier = true
        )
        assertTrue(confirmedRequest.paymentConfirmedByCashier)
        assertIllegalArgument {
            pendingSale(
                method = PaymentMethod.PERSONAL_QRIS_TRANSFER,
                paymentStatus = PaymentStatus.PAID,
                paidRupiah = 10_000L
            )
        }

        val confirmedSale = pendingSale(
            method = PaymentMethod.PERSONAL_QRIS_TRANSFER,
            paymentStatus = PaymentStatus.PAID,
            paidRupiah = 10_000L,
            paymentConfirmedAtEpochMillis = 1L
        )
        assertEquals(PaymentStatus.PAID, confirmedSale.paymentStatus)
    }

    @Test
    fun cashAndExistingStaticQrisValidationRemainCompatible() {
        CheckoutRequest(
            lines = emptyList(),
            paidRupiah = 10_000L,
            paymentMethod = PaymentMethod.CASH
        )
        CheckoutRequest(
            lines = emptyList(),
            paidRupiah = 10_000L,
            paymentMethod = PaymentMethod.QRIS_STATIC,
            paymentConfirmedByCashier = true
        )
        assertIllegalArgument {
            CheckoutRequest(
                lines = emptyList(),
                paidRupiah = 10_000L,
                paymentMethod = PaymentMethod.QRIS_STATIC
            )
        }

        val cashSale = pendingSale(
            method = PaymentMethod.CASH,
            paymentStatus = PaymentStatus.PAID,
            paidRupiah = 10_000L
        )
        assertEquals(PaymentMethod.CASH, cashSale.paymentMethod)
    }

    @Test
    fun personalTransferSessionContainsOnlyValidatedMetadataForExistingPendingSale() {
        val validResult = PersonalQrisQrValidationResult(
            isValid = true,
            transferAmount = ValidatedPersonalQrisTransferAmount(25_000L)
        )
        val session = PersonalQrisTransferSession(
            pendingTransactionId = 42L,
            validationResult = validResult
        )

        assertEquals(42L, session.pendingTransactionId)
        assertEquals(25_000L, session.validationResult.transferAmount?.rupiah)
        assertEquals(
            listOf(
                PersonalQrisTransferSessionState.IDLE,
                PersonalQrisTransferSessionState.CAPTURED,
                PersonalQrisTransferSessionState.ACTIVE,
                PersonalQrisTransferSessionState.EXPIRED,
                PersonalQrisTransferSessionState.INVALIDATED
            ),
            PersonalQrisTransferSessionState.values().toList()
        )
    }

    @Test
    fun validationModelsRejectContradictoryResultsAndInvalidAmounts() {
        assertIllegalArgument {
            ValidatedPersonalQrisTransferAmount(0L)
        }
        assertIllegalArgument {
            PersonalQrisQrValidationResult(isValid = true)
        }
        assertIllegalArgument {
            PersonalQrisQrValidationResult(
                isValid = false,
                transferAmount = ValidatedPersonalQrisTransferAmount(1_000L),
                errors = listOf(PersonalQrisValidationError.INVALID_QR_FORMAT)
            )
        }
        assertIllegalArgument {
            PersonalQrisTransferSession(
                pendingTransactionId = 42L,
                validationResult = PersonalQrisQrValidationResult(
                    isValid = false,
                    errors = listOf(PersonalQrisValidationError.EMPTY_QR_PAYLOAD)
                )
            )
        }
        assertIllegalArgument {
            PersonalQrisTransferSession(
                pendingTransactionId = 0L,
                validationResult = PersonalQrisQrValidationResult(
                    isValid = true,
                    transferAmount = ValidatedPersonalQrisTransferAmount(1_000L)
                )
            )
        }
    }

    private fun pendingSale(
        method: PaymentMethod,
        paymentStatus: PaymentStatus = PaymentStatus.PENDING_VERIFICATION,
        paidRupiah: Long = 0L,
        changeRupiah: Long = 0L,
        paymentConfirmedAtEpochMillis: Long? = null
    ) = SaleSummary(
        id = 1L,
        transactionNumber = "TEST-001",
        createdAtEpochMillis = 1_000L,
        subtotalRupiah = 10_000L,
        discountRupiah = 0L,
        taxRupiah = 0L,
        totalRupiah = 10_000L,
        paidRupiah = paidRupiah,
        changeRupiah = changeRupiah,
        paymentMethod = method,
        paymentConfirmedAtEpochMillis = paymentConfirmedAtEpochMillis,
        paymentStatus = paymentStatus
    )

    private fun pendingRequest(
        method: PaymentMethod,
        paidRupiah: Long = 0L,
        paymentConfirmedByCashier: Boolean = false
    ) = CheckoutRequest(
        lines = emptyList(),
        paidRupiah = paidRupiah,
        paymentMethod = method,
        paymentConfirmedByCashier = paymentConfirmedByCashier,
        paymentStatus = PaymentStatus.PENDING_VERIFICATION,
        expectedTotalRupiah = if (method == PaymentMethod.PERSONAL_QRIS_TRANSFER) 10_000L else null
    )

    private inline fun assertIllegalArgument(block: () -> Unit) {
        try {
            block()
        } catch (_: IllegalArgumentException) {
            return
        }
        throw AssertionError("Expected IllegalArgumentException")
    }
}
