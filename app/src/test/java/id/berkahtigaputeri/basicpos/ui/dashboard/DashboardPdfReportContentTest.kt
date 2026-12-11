package id.berkahtigaputeri.basicpos.ui.dashboard

import id.berkahtigaputeri.basicpos.domain.model.DashboardSummary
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
}
