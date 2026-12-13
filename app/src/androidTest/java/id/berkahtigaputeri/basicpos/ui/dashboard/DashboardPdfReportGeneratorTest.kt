package id.berkahtigaputeri.basicpos.ui.dashboard

import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import id.berkahtigaputeri.basicpos.domain.model.DashboardSummary
import id.berkahtigaputeri.basicpos.domain.model.Product
import org.junit.Assert.assertFalse
import androidx.test.filters.SdkSuppress
import id.berkahtigaputeri.basicpos.domain.model.PaymentStatus
import id.berkahtigaputeri.basicpos.domain.model.PaymentMethod
import id.berkahtigaputeri.basicpos.domain.model.SaleSummary
import id.berkahtigaputeri.basicpos.domain.model.SalesPeriodType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

@RunWith(AndroidJUnit4::class)
class DashboardPdfReportGeneratorTest {
    private val context
        get() = InstrumentationRegistry.getInstrumentation().targetContext

    @Test
    fun reportWithLongDashboardContentCreatesReadableMultiplePagesInCache() {
        val generatedAt = 1_800_000_000_000L
        val products = (1L..30L).map { id ->
            Product(
                id = id,
                name = "Produk stok rendah $id",
                priceRupiah = 15_000L,
                stockQuantity = id
            )
        }
        val transactions = (1L..30L).map { id ->
            SaleSummary(
                id = id,
                transactionNumber = "TRX-2026-${id.toString().padStart(4, '0')}",
                createdAtEpochMillis = generatedAt - id * 60_000L,
                subtotalRupiah = 10_000L,
                discountRupiah = 0L,
                taxRupiah = 0L,
                totalRupiah = 10_000L,
                paidRupiah = 10_000L,
                changeRupiah = 0L
            )
        }
        val summary = DashboardSummary(
            totalSalesTodayRupiah = 300_000L,
            transactionCountToday = transactions.size.toLong(),
            productCount = 30L,
            lowStockThreshold = 5L,
            lowStockCount = products.size.toLong(),
            lowStockProducts = products,
            recentTransactions = transactions
        )

        val file = DashboardPdfReportGenerator(context).generate(
            DashboardPdfReportData(
                summary = summary,
                salesGrowth = SalesGrowthUiState.Loading,
                predictive = PredictiveIntelligenceUiState.Loading,
                selectedSalesPeriod = SalesPeriodType.DAILY,
                generatedAtEpochMillis = generatedAt
            )
        )

        assertTrue(file.isFile)
        assertTrue(file.length() > 0L)
        assertEquals(File(context.cacheDir, "reports").canonicalFile, file.parentFile?.canonicalFile)

        val descriptor = ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
        val renderer = PdfRenderer(descriptor)
        try {
            assertTrue("Expected the report to span more than one page.", renderer.pageCount > 1)
            val firstPage = renderer.openPage(0)
            try {
                assertTrue(firstPage.width > 0)
                assertTrue(firstPage.height > 0)
            } finally {
                firstPage.close()
            }
        } finally {
            renderer.close()
            descriptor.close()
            file.delete()
        }
    }

    @Test
    fun unavailableDashboardDataStillCreatesAValidSinglePageReport() {
        val file = DashboardPdfReportGenerator(context).generate(
            DashboardPdfReportData(
                summary = null,
                salesGrowth = SalesGrowthUiState.Loading,
                predictive = PredictiveIntelligenceUiState.Loading,
                selectedSalesPeriod = SalesPeriodType.DAILY,
                generatedAtEpochMillis = 1_800_000_000_000L
            )
        )

        assertTrue(file.isFile)
        assertTrue(file.length() > 0L)

        val descriptor = ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
        val renderer = PdfRenderer(descriptor)
        try {
            assertEquals(1, renderer.pageCount)
        } finally {
            renderer.close()
            descriptor.close()
            file.delete()
        }
    }
    @Test
    fun emptyDashboardCollectionsStillCreateAValidReport() {
        val summary = DashboardSummary(
            totalSalesTodayRupiah = 0L,
            transactionCountToday = 0L,
            productCount = 0L,
            lowStockThreshold = 5L,
            lowStockCount = 0L,
            lowStockProducts = emptyList(),
            recentTransactions = emptyList()
        )
        val file = DashboardPdfReportGenerator(context).generate(
            DashboardPdfReportData(
                summary = summary,
                salesGrowth = SalesGrowthUiState.Loading,
                predictive = PredictiveIntelligenceUiState.Loading,
                selectedSalesPeriod = SalesPeriodType.DAILY,
                generatedAtEpochMillis = 1_800_000_000_000L
            )
        )

        assertTrue(file.isFile)
        assertTrue(file.length() > 0L)
        val descriptor = ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
        val renderer = PdfRenderer(descriptor)
        try {
            assertEquals(1, renderer.pageCount)
        } finally {
            renderer.close()
            descriptor.close()
            file.delete()
        }
    }

    @Test
    @SdkSuppress(minSdkVersion = 35)
    fun generatedPdfTextContainsPendingRowsExplanationAndEveryRecentPaymentStatus() {

        val paid = transaction(
            id = 11L,
            number = "TRX-PDF-PAID",
            amountRupiah = 7_000L,
            status = PaymentStatus.PAID
        )
        val pending = transaction(
            id = 12L,
            number = "TRX-PDF-PENDING",
            amountRupiah = 14_000L,
            status = PaymentStatus.PENDING_VERIFICATION
        )
        val summary = DashboardSummary(
            totalSalesTodayRupiah = 7_000L,
            transactionCountToday = 1L,
            productCount = 1L,
            lowStockThreshold = 5L,
            lowStockCount = 0L,
            lowStockProducts = emptyList(),
            recentTransactions = listOf(pending, paid),
            pendingQrisTransactionCount = 1L,
            pendingQrisTotalRupiah = 14_000L
        )

        val text = generatedPdfText(summary)

        assertTrue(text.contains("TRX-PDF-PAID"))
        assertTrue(text.contains("TRX-PDF-PENDING"))
        assertTrue("PDF text extraction must include the QRIS pending label: [$text]", text.contains("QRIS"))
        assertTrue(text.contains("menunggu verifikasi: 1 transaksi"))
        assertTrue(text.contains("Total tagihan QRIS"))
        assertTrue(text.contains("menunggu verifikasi: Rp 14.000"))
        assertTrue(text.contains("tidak masuk omzet atau laba sampai pembayaran dikonfirmasi"))
        assertTrue(text.contains("Status pembayaran: PAID"))
        assertTrue(text.contains("Status pembayaran: Menunggu verifikasi"))
        // PDF canvas extraction may expose the wrapped method label as separate text runs.
        assertTrue(text.contains("Metode pembayaran"))
        assertTrue(text.contains("QRIS"))
        assertTrue(text.contains("Transfer"))
        assertTrue(text.contains("Pribadi"))
        assertTrue(text.contains("Eksperimental"))
        assertTrue(text.contains("Waktu konfirmasi"))
        assertTrue(text.contains("Nilai tagihan: Rp 7.000"))
        assertTrue(text.contains("Nilai tagihan: Rp 14.000"))
    }

    @Test
    @SdkSuppress(minSdkVersion = 35)
    fun generatedPdfTextPreservesEmptyOnlyPendingAndOnlyPaidStates() {

        val emptySummary = DashboardSummary(
            totalSalesTodayRupiah = 0L,
            transactionCountToday = 0L,
            productCount = 0L,
            lowStockThreshold = 5L,
            lowStockCount = 0L,
            lowStockProducts = emptyList(),
            recentTransactions = emptyList(),
            pendingQrisTransactionCount = 0L,
            pendingQrisTotalRupiah = 0L
        )
        val emptyText = generatedPdfText(emptySummary)
        assertTrue("PDF text extraction must include the QRIS pending label: [$emptyText]", emptyText.contains("QRIS"))
        assertTrue(emptyText.contains("menunggu verifikasi: 0 transaksi"))
        assertTrue(emptyText.contains("Total tagihan QRIS"))
        assertTrue(emptyText.contains("menunggu verifikasi: Rp 0"))
        assertTrue(emptyText.contains("Belum ada transaksi tersimpan"))

        val pendingOne = transaction(
            id = 21L,
            number = "TRX-PENDING-ONLY-1",
            amountRupiah = 14_000L,
            status = PaymentStatus.PENDING_VERIFICATION
        )
        val pendingTwo = transaction(
            id = 22L,
            number = "TRX-PENDING-ONLY-2",
            amountRupiah = 14_000L,
            status = PaymentStatus.PENDING_VERIFICATION
        )
        val pendingOnlyText = generatedPdfText(
            DashboardSummary(
                totalSalesTodayRupiah = 0L,
                transactionCountToday = 0L,
                productCount = 1L,
                lowStockThreshold = 5L,
                lowStockCount = 0L,
                lowStockProducts = emptyList(),
                recentTransactions = listOf(pendingOne, pendingTwo),
                pendingQrisTransactionCount = 2L,
                pendingQrisTotalRupiah = 28_000L
            )
        )
        assertTrue(pendingOnlyText.contains("Transaksi terkonfirmasi hari ini: 0"))
        assertTrue(pendingOnlyText.contains("QRIS"))
        assertTrue(pendingOnlyText.contains("menunggu verifikasi: 2 transaksi"))
        assertTrue(pendingOnlyText.contains("Total tagihan QRIS"))
        assertTrue(pendingOnlyText.contains("menunggu verifikasi: Rp 28.000"))
        assertTrue(pendingOnlyText.contains("TRX-PENDING-ONLY-1"))
        assertTrue(pendingOnlyText.contains("TRX-PENDING-ONLY-2"))
        assertTrue(pendingOnlyText.contains("Status pembayaran: Menunggu verifikasi"))
        assertFalse(pendingOnlyText.contains("Status pembayaran: PAID"))

        val paid = transaction(
            id = 23L,
            number = "TRX-PAID-ONLY",
            amountRupiah = 7_000L,
            status = PaymentStatus.PAID
        )
        val paidOnlyText = generatedPdfText(
            DashboardSummary(
                totalSalesTodayRupiah = 7_000L,
                transactionCountToday = 1L,
                productCount = 1L,
                lowStockThreshold = 5L,
                lowStockCount = 0L,
                lowStockProducts = emptyList(),
                recentTransactions = listOf(paid),
                pendingQrisTransactionCount = 0L,
                pendingQrisTotalRupiah = 0L
            )
        )
        assertTrue(paidOnlyText.contains("Transaksi terkonfirmasi hari ini: 1"))
        assertTrue(paidOnlyText.contains("QRIS"))
        assertTrue(paidOnlyText.contains("menunggu verifikasi: 0 transaksi"))
        assertTrue(paidOnlyText.contains("Total tagihan QRIS"))
        assertTrue(paidOnlyText.contains("menunggu verifikasi: Rp 0"))
        assertTrue(paidOnlyText.contains("TRX-PAID-ONLY"))
        assertTrue(paidOnlyText.contains("Status pembayaran: PAID"))
        assertFalse(paidOnlyText.contains("Status pembayaran: Menunggu verifikasi"))
    }

    private fun transaction(
        id: Long,
        number: String,
        amountRupiah: Long,
        status: PaymentStatus
    ) = SaleSummary(
        id = id,
        transactionNumber = number,
        createdAtEpochMillis = 1_800_000_000_000L + id,
        subtotalRupiah = amountRupiah,
        discountRupiah = 0L,
        taxRupiah = 0L,
        totalRupiah = amountRupiah,
        paidRupiah = if (status == PaymentStatus.PAID) amountRupiah else 0L,
        changeRupiah = 0L,
        paymentMethod = PaymentMethod.PERSONAL_QRIS_TRANSFER,
        paymentReference = null,
        paymentConfirmedAtEpochMillis = if (status == PaymentStatus.PAID) {
            1_800_000_000_500L
        } else {
            null
        },
        paymentStatus = status
    )

    @androidx.annotation.RequiresApi(35)
    private fun generatedPdfText(summary: DashboardSummary): String {
        val generatedAt = 1_800_000_000_000L
        val file = DashboardPdfReportGenerator(context).generate(
            DashboardPdfReportData(
                summary = summary,
                salesGrowth = SalesGrowthUiState.Loading,
                predictive = PredictiveIntelligenceUiState.Loading,
                selectedSalesPeriod = SalesPeriodType.DAILY,
                generatedAtEpochMillis = generatedAt
            )
        )
        try {
            assertTrue(file.isFile)
            assertTrue(file.length() > 0L)
            val descriptor = ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
            val renderer = PdfRenderer(descriptor)
            try {
                return buildString {
                    for (index in 0 until renderer.pageCount) {
                        val page = renderer.openPage(index)
                        try {
                            page.getTextContents().forEach { content ->
                                append(content.getText()).append(' ')
                            }
                        } finally {
                            page.close()
                        }
                    }
                }.replace(Regex("\\s+"), " ").trim()
            } finally {
                renderer.close()
                descriptor.close()
            }
        } finally {
            file.delete()
        }
    }

}
