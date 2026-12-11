package id.berkahtigaputeri.basicpos.ui.dashboard

import id.berkahtigaputeri.basicpos.domain.model.DashboardSummary
import id.berkahtigaputeri.basicpos.domain.model.PaymentMethod
import id.berkahtigaputeri.basicpos.domain.model.PaymentStatus
import id.berkahtigaputeri.basicpos.domain.model.SaleSummary
import org.junit.Assert.assertEquals
import org.junit.Test

class DashboardPdfReportContentTest {
    @Test
    fun summaryRowsMatchDashboardValuesAndUseIndonesianRupiahFormatting() {
        val summary = DashboardSummary(
            totalSalesTodayRupiah = 300_000L,
            transactionCountToday = 7L,
            productCount = 12L,
            lowStockThreshold = 5L,
            lowStockCount = 2L,
            lowStockProducts = emptyList(),
            recentTransactions = emptyList()
        )

        assertEquals(
            listOf(
                "Total nilai transaksi hari ini (termasuk pajak)" to "Rp 300.000",
                "Transaksi hari ini" to "7",
                "Total produk" to "12",
                "Stok rendah" to "2",
                "Ambang stok rendah" to "5 unit"
            ),
            dashboardSummaryReportRows(summary)
        )
    }
    @Test
    fun recentTransactionRowsDistinguishPaidAndPendingQrisPayments() {
        val paid = SaleSummary(
            id = 1L,
            transactionNumber = "TRX-PAID",
            createdAtEpochMillis = 1_800_000_000_000L,
            subtotalRupiah = 12_000L,
            discountRupiah = 0L,
            taxRupiah = 0L,
            totalRupiah = 12_000L,
            paidRupiah = 12_000L,
            changeRupiah = 0L,
            paymentMethod = PaymentMethod.CASH,
            paymentStatus = PaymentStatus.PAID
        )
        val pending = SaleSummary(
            id = 2L,
            transactionNumber = "TRX-PENDING",
            createdAtEpochMillis = 1_800_000_060_000L,
            subtotalRupiah = 20_000L,
            discountRupiah = 0L,
            taxRupiah = 0L,
            totalRupiah = 20_000L,
            paidRupiah = 0L,
            changeRupiah = 0L,
            paymentMethod = PaymentMethod.QRIS_STATIC,
            paymentStatus = PaymentStatus.PENDING_VERIFICATION
        )

        assertEquals(
            listOf(
                "Total" to "Rp 12.000",
                "Status pembayaran" to "Lunas"
            ),
            dashboardRecentTransactionReportRows(paid)
        )
        assertEquals(
            listOf(
                "Total" to "Rp 20.000",
                "Status pembayaran" to "Menunggu verifikasi QRIS"
            ),
            dashboardRecentTransactionReportRows(pending)
        )
    }
}
