package id.berkahtigaputeri.basicpos.domain.model

data class SalesInsightInput(
    val currentCandle: SalesGrowthCandle,
    val historicalCandles: List<SalesGrowthCandle>
)

data class SalesInsightResult(
    val isSufficient: Boolean,
    val interpretation: String,
    val recommendation: String,
    val historicalDirection: String?
)

/** Explainable on-device rule engine. It does not call or emulate a generative model. */
object SalesInsightEngine {
    fun analyzeForCandle(
        selectedCandle: SalesGrowthCandle,
        allCandles: List<SalesGrowthCandle>
    ): SalesInsightResult = analyze(
        SalesInsightInput(
            currentCandle = selectedCandle,
            historicalCandles = allCandles
                .filter { it.periodStartEpochMillis < selectedCandle.periodStartEpochMillis }
                .takeLast(3)
        )
    )

    fun analyze(input: SalesInsightInput): SalesInsightResult {
        val current = input.currentCandle
        val open = current.openSalesAmountRupiah
        val close = current.closeSalesAmountRupiah
        val openTransactions = current.openTransactionCount
        val closeTransactions = current.closeTransactionCount

        if (open == 0L && close == 0L) {
            return SalesInsightResult(
                isSufficient = false,
                interpretation = "Data belum cukup untuk menghasilkan analisis yang dapat diandalkan.",
                recommendation = "Catat transaksi aktual dan bandingkan kembali setelah tersedia data pada kedua periode.",
                historicalDirection = historicalDirection(input.historicalCandles)
            )
        }

        if (open == 0L && close > 0L) {
            return SalesInsightResult(
                isSufficient = true,
                interpretation = "Omzet tercatat pada periode terpilih, sedangkan nilai pembanding Rp0. Persentase pertumbuhan tidak dapat dihitung.",
                recommendation = "Pantau periode berikutnya agar omzet memiliki nilai pembanding yang dapat dihitung.",
                historicalDirection = historicalDirection(input.historicalCandles)
            )
        }

        val salesDirection = close.compareTo(open)
        val transactionDirection = closeTransactions.compareTo(openTransactions)
        val interpretation = when {
            salesDirection > 0 && transactionDirection > 0 ->
                "Omzet meningkat dibandingkan periode sebelumnya. Jumlah transaksi juga meningkat."
            salesDirection > 0 && transactionDirection < 0 ->
                "Omzet meningkat meskipun jumlah transaksi menurun. Nilai rata-rata omzet per transaksi meningkat."
            salesDirection > 0 && transactionDirection == 0 ->
                "Omzet meningkat sementara jumlah transaksi relatif tetap. Nilai rata-rata omzet per transaksi meningkat."
            salesDirection < 0 && transactionDirection < 0 ->
                "Omzet menurun seiring berkurangnya jumlah transaksi."
            salesDirection < 0 && transactionDirection > 0 ->
                "Omzet menurun meskipun jumlah transaksi meningkat. Nilai rata-rata omzet per transaksi menurun."
            salesDirection < 0 && transactionDirection == 0 ->
                "Omzet menurun sementara jumlah transaksi relatif tetap. Nilai rata-rata omzet per transaksi menurun."
            transactionDirection > 0 ->
                "Omzet tetap, sementara jumlah transaksi meningkat."
            transactionDirection < 0 ->
                "Omzet tetap, sementara jumlah transaksi menurun."
            else ->
                "Omzet dan jumlah transaksi tidak berubah dibandingkan periode pembanding."
        }

        val recommendation = when {
            transactionDirection < 0 ->
                "Tinjau perubahan jumlah transaksi pada kedua periode sebelum mengambil keputusan operasional."
            current.closeAverageSalesPerTransactionRupiah != null &&
                current.openAverageSalesPerTransactionRupiah != null &&
                current.closeAverageSalesPerTransactionRupiah >
                current.openAverageSalesPerTransactionRupiah ->
                "Pantau apakah kenaikan nilai rata-rata penjualan per transaksi berlanjut pada periode berikutnya."
            current.closeAverageSalesPerTransactionRupiah != null &&
                current.openAverageSalesPerTransactionRupiah != null &&
                current.closeAverageSalesPerTransactionRupiah <
                current.openAverageSalesPerTransactionRupiah ->
                "Tinjau nilai rata-rata penjualan dan detail struk pada periode terpilih."
            else ->
                "Lanjutkan pemantauan omzet dan jumlah transaksi pada periode berikutnya."
        }

        return SalesInsightResult(
            isSufficient = true,
            interpretation = interpretation,
            recommendation = recommendation,
            historicalDirection = historicalDirection(input.historicalCandles)
        )
    }

    private fun historicalDirection(candles: List<SalesGrowthCandle>): String? {
        // Zero-data candles are not evidence of a flat historical sales trend.
        val observed = candles.filter { candle ->
            candle.openSalesAmountRupiah > 0L ||
                candle.closeSalesAmountRupiah > 0L ||
                candle.openTransactionCount > 0L ||
                candle.closeTransactionCount > 0L
        }
        if (observed.size < 3) return null
        val recent = observed.takeLast(3)
        val increased = recent.count { it.differenceRupiah > 0L }
        val decreased = recent.count { it.differenceRupiah < 0L }
        val unchanged = recent.size - increased - decreased
        return "Dalam 3 perbandingan historis yang memiliki transaksi atau omzet, omzet meningkat pada $increased periode, menurun pada $decreased periode, dan tetap pada $unchanged periode."
    }
}
