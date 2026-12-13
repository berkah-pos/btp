package id.berkahtigaputeri.basicpos.ui.dashboard

import id.berkahtigaputeri.basicpos.domain.model.DashboardSummary
import id.berkahtigaputeri.basicpos.domain.model.PaymentMethod
import id.berkahtigaputeri.basicpos.domain.model.PaymentStatus
import id.berkahtigaputeri.basicpos.domain.model.SaleSummary
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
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
            recentTransactions = emptyList(),
            pendingQrisTransactionCount = 2L,
            pendingQrisTotalRupiah = 45_000L
        )

        assertEquals(
            listOf(
                "Total nilai transaksi terkonfirmasi hari ini (termasuk pajak)" to "Rp 300.000",
                "Transaksi terkonfirmasi hari ini" to "7",
                "QRIS menunggu verifikasi" to "2 transaksi",
                "Total tagihan QRIS menunggu verifikasi" to "Rp 45.000",
                "Catatan pembayaran pending" to "Mencakup QRIS Statis dan QRIS Transfer Pribadi yang masih pending, termasuk hari sebelumnya; tidak masuk omzet atau laba sampai pembayaran dikonfirmasi.",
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
            paymentMethod = PaymentMethod.PERSONAL_QRIS_TRANSFER,
            paymentConfirmedAtEpochMillis = 1_800_000_030_000L,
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
            paymentMethod = PaymentMethod.PERSONAL_QRIS_TRANSFER,
            paymentStatus = PaymentStatus.PENDING_VERIFICATION
        )

        val expectedConfirmationTime = SimpleDateFormat(
            "dd MMM yyyy, HH:mm",
            Locale.forLanguageTag("id-ID")
        ).format(Date(1_800_000_030_000L))
        assertEquals(
            listOf(
                "Metode pembayaran" to "QRIS Transfer Pribadi (Eksperimental)",
                "Nilai tagihan" to "Rp 12.000",
                "Status pembayaran" to "PAID",
                "Waktu konfirmasi" to expectedConfirmationTime
            ),
            dashboardRecentTransactionReportRows(paid)
        )
        assertEquals(
            listOf(
                "Metode pembayaran" to "QRIS Transfer Pribadi (Eksperimental)",
                "Nilai tagihan" to "Rp 20.000",
                "Status pembayaran" to "Menunggu verifikasi"
            ),
            dashboardRecentTransactionReportRows(pending)
        )
    }
}
