package id.berkahtigaputeri.basicpos.ui.dashboard

import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import id.berkahtigaputeri.basicpos.domain.model.DashboardSummary
import id.berkahtigaputeri.basicpos.domain.model.Product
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

}
