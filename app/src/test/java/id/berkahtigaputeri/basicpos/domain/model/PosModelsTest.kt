package id.berkahtigaputeri.basicpos.domain.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class PosModelsTest {
    private val checkoutLines = listOf(CheckoutLine(productId = 1L, quantity = 1L))

    @Test
    fun checkoutRequestDefaultsToPaidForCashAndConfirmedQris() {
        val cashRequest = CheckoutRequest(
            lines = checkoutLines,
            paidRupiah = 10_000L
        )
        val confirmedQrisRequest = CheckoutRequest(
            lines = checkoutLines,
            paidRupiah = 10_000L,
            paymentMethod = PaymentMethod.QRIS_STATIC,
            paymentConfirmedByCashier = true
        )

        assertEquals(PaymentStatus.PAID, cashRequest.paymentStatus)
        assertEquals(PaymentStatus.PAID, confirmedQrisRequest.paymentStatus)
    }

    @Test
    fun unconfirmedQrisCannotBecomePendingWhenPaymentStatusIsOmitted() {
        assertThrows(IllegalArgumentException::class.java) {
            CheckoutRequest(
                lines = checkoutLines,
                paidRupiah = 0L,
                paymentMethod = PaymentMethod.QRIS_STATIC,
                paymentConfirmedByCashier = false
            )
        }
    }

    @Test
    fun pendingQrisMustBeExplicitUnpaidUnconfirmedAndUnreferenced() {
        val pendingRequest = CheckoutRequest(
            lines = checkoutLines,
            paidRupiah = 0L,
            paymentMethod = PaymentMethod.QRIS_STATIC,
            paymentConfirmedByCashier = false,
            paymentStatus = PaymentStatus.PENDING_VERIFICATION
        )

        assertEquals(PaymentStatus.PENDING_VERIFICATION, pendingRequest.paymentStatus)

        assertThrows(IllegalArgumentException::class.java) {
            CheckoutRequest(
                lines = checkoutLines,
                paidRupiah = 1L,
                paymentMethod = PaymentMethod.QRIS_STATIC,
                paymentConfirmedByCashier = false,
                paymentStatus = PaymentStatus.PENDING_VERIFICATION
            )
        }
        assertThrows(IllegalArgumentException::class.java) {
            CheckoutRequest(
                lines = checkoutLines,
                paidRupiah = 0L,
                paymentMethod = PaymentMethod.QRIS_STATIC,
                paymentReference = "BRI-UNVERIFIED-REF",
                paymentConfirmedByCashier = false,
                paymentStatus = PaymentStatus.PENDING_VERIFICATION
            )
        }
        assertThrows(IllegalArgumentException::class.java) {
            CheckoutRequest(
                lines = checkoutLines,
                paidRupiah = 0L,
                paymentMethod = PaymentMethod.CASH,
                paymentConfirmedByCashier = false,
                paymentStatus = PaymentStatus.PENDING_VERIFICATION
            )
        }
    }

    @Test
    fun pendingSaleSummaryCannotContainPaymentReferenceOrConfirmationTimestamp() {
        val pendingSale = pendingSaleSummary()

        assertEquals(PaymentStatus.PENDING_VERIFICATION, pendingSale.paymentStatus)

        assertThrows(IllegalArgumentException::class.java) {
            pendingSaleSummary(paymentReference = "BRI-UNVERIFIED-REF")
        }
        assertThrows(IllegalArgumentException::class.java) {
            pendingSaleSummary(paymentConfirmedAtEpochMillis = 1L)
        }
        assertThrows(IllegalArgumentException::class.java) {
            pendingSaleSummary(paidRupiah = 1L)
        }
        assertThrows(IllegalArgumentException::class.java) {
            pendingSaleSummary(paymentMethod = PaymentMethod.CASH)
        }
    }

    private fun pendingSaleSummary(
        paymentReference: String? = null,
        paymentConfirmedAtEpochMillis: Long? = null,
        paidRupiah: Long = 0L,
        paymentMethod: PaymentMethod = PaymentMethod.QRIS_STATIC
    ) = SaleSummary(
        id = 1L,
        transactionNumber = "TEST-1",
        createdAtEpochMillis = 1L,
        subtotalRupiah = 10_000L,
        discountRupiah = 0L,
        taxRupiah = 0L,
        totalRupiah = 10_000L,
        paidRupiah = paidRupiah,
        changeRupiah = 0L,
        paymentMethod = paymentMethod,
        paymentReference = paymentReference,
        paymentConfirmedAtEpochMillis = paymentConfirmedAtEpochMillis,
        paymentStatus = PaymentStatus.PENDING_VERIFICATION
    )
}
