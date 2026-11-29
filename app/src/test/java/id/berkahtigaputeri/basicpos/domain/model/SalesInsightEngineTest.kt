package id.berkahtigaputeri.basicpos.domain.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SalesInsightEngineTest {
    private fun candle(
        open: Long,
        close: Long,
        openTransactions: Long,
        closeTransactions: Long
    ): SalesGrowthCandle {
        val window = SalesPeriodWindow(
            periodStartEpochMillis = 100L,
            periodEndExclusiveEpochMillis = 200L,
            comparisonStartEpochMillis = 0L,
            comparisonEndExclusiveEpochMillis = 100L,
            selectedEndExclusiveEpochMillis = 200L,
            isCurrentPeriodIncomplete = false,
            isComparisonPartial = false,
            hasCommonElapsedCutoff = false
        )
        return SalesGrowthCalculator.createCandle(
            window,
            SalesPeriodAggregate(0L, 100L, open, openTransactions),
            SalesPeriodAggregate(100L, 200L, close, closeTransactions)
        )
    }

    @Test
    fun reportsHigherSalesAndHigherTransactionVolume() {
        val result = SalesInsightEngine.analyze(SalesInsightInput(candle(1000, 1500, 10, 12), emptyList()))
        assertTrue(result.interpretation.contains("Jumlah transaksi juga meningkat"))
        assertTrue(result.recommendation.isNotBlank())
    }

    @Test
    fun reportsHigherSalesWithFewerTransactionsAndHigherAverage() {
        val result = SalesInsightEngine.analyze(SalesInsightInput(candle(1000, 1200, 10, 8), emptyList()))
        assertTrue(result.interpretation.contains("meskipun jumlah transaksi menurun"))
        assertTrue(result.interpretation.contains("rata-rata omzet per transaksi meningkat"))
    }

    @Test
    fun reportsLowerSalesAndLowerTransactionVolume() {
        val result = SalesInsightEngine.analyze(SalesInsightInput(candle(1200, 900, 12, 8), emptyList()))
        assertTrue(result.interpretation.contains("Omzet menurun seiring berkurangnya jumlah transaksi"))
        assertTrue(result.recommendation.contains("jumlah transaksi"))
    }

    @Test
    fun reportsHigherAverageWhenTransactionCountIsUnchanged() {
        val result = SalesInsightEngine.analyze(SalesInsightInput(candle(1000, 1200, 10, 10), emptyList()))
        assertTrue(result.interpretation.contains("jumlah transaksi relatif tetap"))
        assertTrue(result.recommendation.contains("nilai rata-rata"))
    }

    @Test
    fun reportsLowerSalesDespiteMoreTransactions() {
        val result = SalesInsightEngine.analyze(SalesInsightInput(candle(1200, 900, 10, 12), emptyList()))
        assertTrue(result.interpretation.contains("jumlah transaksi meningkat"))
        assertTrue(result.interpretation.contains("rata-rata omzet per transaksi menurun"))
    }

    @Test
    fun zeroBaselineDoesNotClaimPercentGrowth() {
        val result = SalesInsightEngine.analyze(SalesInsightInput(candle(0, 500, 0, 2), emptyList()))
        assertTrue(result.interpretation.contains("nilai pembanding Rp0"))
        assertTrue(result.recommendation.contains("nilai pembanding"))
    }

    @Test
    fun zeroSalesInBothPeriodsIsInsufficient() {
        val result = SalesInsightEngine.analyze(SalesInsightInput(candle(0, 0, 0, 0), emptyList()))
        assertFalse(result.isSufficient)
        assertTrue(result.interpretation.contains("Data belum cukup"))
    }

    @Test
    fun zeroDataPeriodsAreNotReportedAsFlatHistoricalDirection() {
        val result = SalesInsightEngine.analyze(
            SalesInsightInput(
                currentCandle = candle(100, 120, 1, 1),
                historicalCandles = listOf(
                    candle(0, 0, 0, 0),
                    candle(100, 100, 1, 1),
                    candle(0, 0, 0, 0)
                )
            )
        )
        assertEquals(null, result.historicalDirection)
    }

    @Test
    fun selectedHistoricalCandleDrivesItsOwnInsightAndRecommendation() {
        val older = candle(1000, 1500, 10, 12)
        val newer = candle(2000, 1000, 15, 8).copy(periodStartEpochMillis = 300L)
        val result = SalesInsightEngine.analyzeForCandle(older, listOf(older, newer))

        assertTrue(result.interpretation.contains("Jumlah transaksi juga meningkat"))
        assertFalse(result.interpretation.contains("Omzet menurun"))
    }

    @Test
    fun historicalDirectionIsReportedOnlyWithThreeComparisons() {
        val history = listOf(
            candle(100, 110, 1, 1),
            candle(110, 90, 1, 1),
            candle(90, 90, 1, 1)
        )
        val result = SalesInsightEngine.analyze(SalesInsightInput(candle(100, 120, 1, 1), history))
        assertNotNull(result.historicalDirection)
        assertTrue(result.historicalDirection!!.contains("meningkat pada 1 periode"))
        assertTrue(result.historicalDirection!!.contains("menurun pada 1 periode"))
    }
}
