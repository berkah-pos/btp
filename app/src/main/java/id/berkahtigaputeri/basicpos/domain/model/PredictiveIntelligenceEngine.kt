package id.berkahtigaputeri.basicpos.domain.model

import java.math.BigDecimal
import java.math.RoundingMode

/**
 * Explainable, deterministic statistical calculations for local POS observations.
 * This is not a trained machine-learning model or a generative AI service.
 */
object PredictiveIntelligenceEngine {
    const val MIN_FORECAST_HISTORY_DAYS = 56
    const val INITIAL_TRAINING_DAYS = 28
    const val FORECAST_HORIZON_DAYS = 7
    const val PRODUCT_WINDOW_DAYS = 28
    const val MIN_PRODUCT_SALES_DATES = 3
    const val MIN_SAME_WEEKDAY_OBSERVATIONS = 8
    const val ANOMALY_CANDIDATE_DAYS = 28
    const val ANOMALY_BASELINE_LOOKBACK_DAYS = 120

    private val methods = SalesForecastMethod.entries
    private val zero = BigDecimal.ZERO
    private val modifiedZMultiplier = BigDecimal("0.6745")
    private val modifiedZThreshold = BigDecimal("3.5")

    fun forecast(
        history: List<DailyTurnoverObservation>,
        futureDays: List<PredictiveCalendarDay>
    ): SalesForecastResult {
        val coverageStart = history.firstOrNull()?.day?.localDate
        val coverageEnd = history.lastOrNull()?.day?.localDate
        val insufficient = history.size < MIN_FORECAST_HISTORY_DAYS ||
            !hasContinuousOrderedDays(history) ||
            !isValidFutureHorizon(history, futureDays)

        if (insufficient) {
            return SalesForecastResult(
                status = SalesForecastStatus.INSUFFICIENT_HISTORY,
                dailyForecasts = emptyList(),
                totalForecastRupiah = null,
                method = null,
                historyCoverageDays = history.size,
                coverageStartDate = coverageStart,
                coverageEndDate = coverageEnd,
                historicalMaeRupiah = null,
                validationWindowCount = 0,
                validationDayCount = 0,
                candidateScores = emptyList(),
                explanation = "Prediksi memerlukan minimal 56 hari kalender lengkap dan berurutan, serta tujuh tanggal berikutnya."
            )
        }

        history.forEach { observation ->
            require(observation.turnoverRupiah >= 0L) { "Omzet historis tidak boleh negatif." }
            require(observation.transactionCount >= 0L) { "Jumlah transaksi historis tidak boleh negatif." }
        }

        val recordedTransactions = history.fold(0L) { total, row ->
            Math.addExact(total, row.transactionCount)
        }
        val recordedTurnover = history.fold(0L) { total, row ->
            Math.addExact(total, row.turnoverRupiah)
        }
        if (recordedTransactions == 0L && recordedTurnover == 0L) {
            return SalesForecastResult(
                status = SalesForecastStatus.NO_RECORDED_SALES,
                dailyForecasts = emptyList(),
                totalForecastRupiah = null,
                method = null,
                historyCoverageDays = history.size,
                coverageStartDate = coverageStart,
                coverageEndDate = coverageEnd,
                historicalMaeRupiah = null,
                validationWindowCount = 0,
                validationDayCount = 0,
                candidateScores = emptyList(),
                explanation = "Tidak ada transaksi atau omzet yang tercatat pada rentang hari lengkap yang dianalisis."
            )
        }

        val candidateScores = evaluateCandidates(history)
        val seasonalNaive = candidateScores.single {
            it.method == SalesForecastMethod.SEASONAL_NAIVE
        }
        val selected = selectCandidate(candidateScores)

        val values = forecastWeek(selected.method, history, futureDays)
        val total = values.fold(0L) { sum, value -> Math.addExact(sum, value) }
        val daily = futureDays.mapIndexed { index, day ->
            SalesForecastDay(day = day, turnoverRupiah = values[index])
        }

        return SalesForecastResult(
            status = SalesForecastStatus.AVAILABLE,
            dailyForecasts = daily,
            totalForecastRupiah = total,
            method = selected.method,
            historyCoverageDays = history.size,
            coverageStartDate = coverageStart,
            coverageEndDate = coverageEnd,
            historicalMaeRupiah = selected.maeRupiah,
            validationWindowCount = selected.validationWindows,
            validationDayCount = selected.evaluatedDays,
            candidateScores = candidateScores,
            explanation = when (selected.method) {
                SalesForecastMethod.SEASONAL_NAIVE ->
                    "Setiap hari menggunakan observasi lengkap terakhir dengan hari lokal yang sama; hari berjalan yang belum lengkap tidak digunakan. Metode dipilih berdasarkan MAE terendah pada backtesting kronologis."
                SalesForecastMethod.RECENT_WEEKDAY_MEDIAN ->
                    "Setiap hari menggunakan median maksimal delapan observasi terbaru pada hari lokal yang sama. Metode dipilih berdasarkan MAE terendah pada backtesting kronologis."
                SalesForecastMethod.TRAILING_7_DAY_AVERAGE ->
                    "Setiap hari menggunakan rata-rata tujuh hari lengkap terakhir. Metode dipilih berdasarkan MAE terendah pada backtesting kronologis."
            }
        )
    }

    /**
     * Each candidate receives only the training prefix. Validation actuals are not part of
     * the predictor interface, preventing accidental look-ahead in a forecast origin.
     */
    internal fun forecastWeek(
        method: SalesForecastMethod,
        training: List<DailyTurnoverObservation>,
        futureDays: List<PredictiveCalendarDay>
    ): List<Long> {
        require(training.isNotEmpty()) { "Data pelatihan tidak boleh kosong." }
        require(futureDays.size == FORECAST_HORIZON_DAYS) { "Horizon prediksi harus tujuh hari." }
        require(training.all { it.turnoverRupiah >= 0L }) { "Omzet pelatihan tidak boleh negatif." }

        val lastSevenAverage = training.takeLast(FORECAST_HORIZON_DAYS)
            .takeIf { it.size == FORECAST_HORIZON_DAYS }
            ?.let { rows ->
                rows.fold(BigDecimal.ZERO) { total, row ->
                    total.add(BigDecimal.valueOf(row.turnoverRupiah))
                }.divide(BigDecimal.valueOf(FORECAST_HORIZON_DAYS.toLong()), 0, RoundingMode.HALF_UP)
            }

        return futureDays.mapIndexed { index, target ->
            val estimate = when (method) {
                SalesForecastMethod.SEASONAL_NAIVE -> {
                    val previousCompletedWeekday = training.lastOrNull {
                        it.day.dayOfWeek == target.dayOfWeek
                    } ?: throw IllegalArgumentException(
                        "Tidak ada observasi lengkap untuk hari lokal yang sama."
                    )
                    BigDecimal.valueOf(previousCompletedWeekday.turnoverRupiah)
                }
                SalesForecastMethod.RECENT_WEEKDAY_MEDIAN -> {
                    val weekdayValues = training.asSequence()
                        .filter { it.day.dayOfWeek == target.dayOfWeek }
                        .map { BigDecimal.valueOf(it.turnoverRupiah) }
                        .toList()
                        .takeLast(8)
                    require(weekdayValues.isNotEmpty()) {
                        "Tidak ada observasi pelatihan untuk hari lokal yang sama."
                    }
                    median(weekdayValues)
                }
                SalesForecastMethod.TRAILING_7_DAY_AVERAGE -> {
                    lastSevenAverage ?: throw IllegalArgumentException(
                        "Rata-rata bergerak memerlukan tujuh hari pelatihan."
                    )
                }
            }

            estimate.max(zero).setScale(0, RoundingMode.HALF_UP).longValueExact()
        }
    }

    private fun evaluateCandidates(
        history: List<DailyTurnoverObservation>
    ): List<ForecastCandidateScore> {
        val totalAbsoluteErrors = methods.associateWith { BigDecimal.ZERO }.toMutableMap()
        val evaluatedDays = methods.associateWith { 0 }.toMutableMap()
        val validationDates = methods.associateWith { mutableListOf<String>() }.toMutableMap()
        var origin = INITIAL_TRAINING_DAYS
        var windows = 0

        while (origin + FORECAST_HORIZON_DAYS <= history.size) {
            val training = history.subList(0, origin)
            val actual = history.subList(origin, origin + FORECAST_HORIZON_DAYS)
            val predictions = methods.associateWith { method ->
                forecastWeek(method, training, actual.map { it.day })
            }

            methods.forEach { method ->
                predictions.getValue(method).forEachIndexed { index, predicted ->
                    val error = BigDecimal.valueOf(actual[index].turnoverRupiah)
                        .subtract(BigDecimal.valueOf(predicted))
                        .abs()
                    totalAbsoluteErrors[method] = totalAbsoluteErrors.getValue(method).add(error)
                    evaluatedDays[method] = Math.addExact(evaluatedDays.getValue(method), 1)
                }
                validationDates.getValue(method).add(actual.first().day.localDate)
            }
            windows = Math.addExact(windows, 1)
            origin = Math.addExact(origin, FORECAST_HORIZON_DAYS)
        }

        return methods.map { method ->
            val count = evaluatedDays.getValue(method)
            require(count > 0) { "Tidak ada hari validasi backtesting." }
            ForecastCandidateScore(
                method = method,
                maeRupiah = totalAbsoluteErrors.getValue(method)
                    .divide(BigDecimal.valueOf(count.toLong()), 2, RoundingMode.HALF_UP),
                totalAbsoluteErrorRupiah = totalAbsoluteErrors.getValue(method),
                evaluatedDays = count,
                validationWindows = windows,
                validationStartDates = validationDates.getValue(method).toList()
            )
        }
    }

    internal fun selectCandidate(
        candidateScores: List<ForecastCandidateScore>
    ): ForecastCandidateScore {
        require(candidateScores.isNotEmpty()) { "Minimal satu kandidat forecast harus tersedia." }
        val seasonalNaive = candidateScores.single {
            it.method == SalesForecastMethod.SEASONAL_NAIVE
        }
        val best = candidateScores.minWithOrNull(
            compareBy<ForecastCandidateScore> { it.totalAbsoluteErrorRupiah }
                .thenBy { it.method.ordinal }
        ) ?: seasonalNaive

        // All candidates share the same validation dates, so comparing exact absolute-error
        // totals is equivalent to comparing MAE and avoids a display-rounding tie.
        return if (best.totalAbsoluteErrorRupiah.compareTo(seasonalNaive.totalAbsoluteErrorRupiah) <= 0) {
            best
        } else {
            seasonalNaive
        }
    }

    fun estimateProductSalesVelocity(
        products: List<ProductVelocityInput>,
        calendarDays: Int = PRODUCT_WINDOW_DAYS,
        minimumDistinctSalesDates: Long = MIN_PRODUCT_SALES_DATES.toLong()
    ): List<ProductSalesVelocityEstimate> {
        require(calendarDays > 0) { "Rentang hari harus lebih dari nol." }
        require(minimumDistinctSalesDates > 0L) { "Batas bukti penjualan harus lebih dari nol." }

        return products.map { product ->
            val invalid = product.productId <= 0L ||
                product.productName.isBlank() ||
                product.currentStockQuantity < 0L ||
                product.unitsSold < 0L ||
                product.distinctSalesDates < 0L ||
                product.distinctSalesDates > calendarDays.toLong()

            if (invalid) {
                return@map ProductSalesVelocityEstimate(
                    productId = product.productId,
                    productName = product.productName,
                    sku = product.sku,
                    unitsSoldInWindow = product.unitsSold,
                    distinctSalesDates = product.distinctSalesDates,
                    averageUnitsPerCalendarDay = null,
                    currentStockQuantity = product.currentStockQuantity,
                    estimatedCoverageDays = null,
                    status = ProductCoverageStatus.INVALID_DATA,
                    explanation = "Data produk atau agregat penjualan tidak valid; estimasi tidak dihitung."
                )
            }

            val average = if (product.unitsSold > 0L && product.historyCoverageSufficient) {
                BigDecimal.valueOf(product.unitsSold)
                    .divide(BigDecimal.valueOf(calendarDays.toLong()), 4, RoundingMode.HALF_UP)
            } else {
                null
            }

            when {
                product.currentStockQuantity == 0L -> ProductSalesVelocityEstimate(
                    productId = product.productId,
                    productName = product.productName,
                    sku = product.sku,
                    unitsSoldInWindow = product.unitsSold,
                    distinctSalesDates = product.distinctSalesDates,
                    averageUnitsPerCalendarDay = average,
                    currentStockQuantity = 0L,
                    estimatedCoverageDays = null,
                    status = ProductCoverageStatus.OUT_OF_STOCK,
                    explanation = "Stok saat ini 0 unit. Perkiraan cakupan hari tidak dihitung."
                )
                !product.historyCoverageSufficient -> ProductSalesVelocityEstimate(
                    productId = product.productId,
                    productName = product.productName,
                    sku = product.sku,
                    unitsSoldInWindow = product.unitsSold,
                    distinctSalesDates = product.distinctSalesDates,
                    averageUnitsPerCalendarDay = null,
                    currentStockQuantity = product.currentStockQuantity,
                    estimatedCoverageDays = null,
                    status = ProductCoverageStatus.INSUFFICIENT_HISTORY,
                    explanation = "Riwayat transaksi belum mencakup seluruh 28 hari kalender yang diperlukan; status penjualan dan cakupan stok belum dapat dipastikan."
                )
                product.unitsSold == 0L -> ProductSalesVelocityEstimate(
                    productId = product.productId,
                    productName = product.productName,
                    sku = product.sku,
                    unitsSoldInWindow = 0L,
                    distinctSalesDates = product.distinctSalesDates,
                    averageUnitsPerCalendarDay = null,
                    currentStockQuantity = product.currentStockQuantity,
                    estimatedCoverageDays = null,
                    status = ProductCoverageStatus.NO_RECORDED_SALES,
                    explanation = "Tidak ada penjualan produk yang tercatat dalam 28 hari lengkap. Ini bukan bukti bahwa permintaan pelanggan nol."
                )
                product.distinctSalesDates < minimumDistinctSalesDates -> ProductSalesVelocityEstimate(
                    productId = product.productId,
                    productName = product.productName,
                    sku = product.sku,
                    unitsSoldInWindow = product.unitsSold,
                    distinctSalesDates = product.distinctSalesDates,
                    averageUnitsPerCalendarDay = average,
                    currentStockQuantity = product.currentStockQuantity,
                    estimatedCoverageDays = null,
                    status = ProductCoverageStatus.INSUFFICIENT_EVIDENCE,
                    explanation = "Bukti belum cukup: penjualan perlu tercatat pada minimal $minimumDistinctSalesDates tanggal berbeda dalam 28 hari lengkap."
                )
                else -> {
                    val coverage = BigDecimal.valueOf(product.currentStockQuantity)
                        .multiply(BigDecimal.valueOf(calendarDays.toLong()))
                        .divide(BigDecimal.valueOf(product.unitsSold), 1, RoundingMode.HALF_UP)
                    ProductSalesVelocityEstimate(
                        productId = product.productId,
                        productName = product.productName,
                        sku = product.sku,
                        unitsSoldInWindow = product.unitsSold,
                        distinctSalesDates = product.distinctSalesDates,
                        averageUnitsPerCalendarDay = average,
                        currentStockQuantity = product.currentStockQuantity,
                        estimatedCoverageDays = coverage,
                        status = ProductCoverageStatus.ELIGIBLE,
                        explanation = "Estimasi bersyarat dari stok saat ini dibagi laju penjualan tercatat rata-rata selama 28 hari kalender."
                    )
                }
            }
        }.sortedWith(
            compareBy<ProductSalesVelocityEstimate> { it.estimatedCoverageDays == null }
                .thenBy { it.estimatedCoverageDays ?: BigDecimal.ZERO }
                .thenBy { it.productName.lowercase() }
        )
    }

    fun detectSalesAnomalies(
        history: List<DailyTurnoverObservation>
    ): SalesAnomalyAnalysis {
        if (history.isEmpty()) {
            return SalesAnomalyAnalysis(0, 0, 0, 0, emptyList())
        }
        require(history.all {
            it.turnoverRupiah >= 0L && it.transactionCount >= 0L
        }) { "Observasi anomali tidak boleh negatif." }
        require(hasContinuousOrderedDays(history)) {
            "Observasi anomali harus berurutan dan mencakup hari kalender lengkap."
        }

        val start = (history.size - ANOMALY_CANDIDATE_DAYS).coerceAtLeast(0)
        val candidates = mutableListOf<SalesAnomalyCandidate>()
        var eligibleComparisons = 0
        var insufficientComparisons = 0
        var zeroMadComparisons = 0

        for (index in start until history.size) {
            val current = history[index]
            val baseline = history.subList(0, index)
                .takeLast(ANOMALY_BASELINE_LOOKBACK_DAYS)
                .filter { it.day.dayOfWeek == current.day.dayOfWeek }

            listOf(
                SalesAnomalyMetric.TURNOVER to baseline.map { BigDecimal.valueOf(it.turnoverRupiah) },
                SalesAnomalyMetric.TRANSACTION_COUNT to baseline.map { BigDecimal.valueOf(it.transactionCount) }
            ).forEach { (metric, values) ->
                if (values.size < MIN_SAME_WEEKDAY_OBSERVATIONS) {
                    insufficientComparisons = Math.addExact(insufficientComparisons, 1)
                } else {
                    val center = median(values)
                    val mad = median(values.map { it.subtract(center).abs() })
                    if (mad.compareTo(zero) == 0) {
                        zeroMadComparisons = Math.addExact(zeroMadComparisons, 1)
                    } else {
                        eligibleComparisons = Math.addExact(eligibleComparisons, 1)
                        val observed = when (metric) {
                            SalesAnomalyMetric.TURNOVER -> current.turnoverRupiah
                            SalesAnomalyMetric.TRANSACTION_COUNT -> current.transactionCount
                        }
                        val scoreNumerator = BigDecimal.valueOf(observed)
                            .subtract(center)
                            .multiply(modifiedZMultiplier)
                        val score = scoreNumerator.divide(mad, 8, RoundingMode.HALF_UP)
                        // Compare the exact numerator before rounding the displayed score.
                        // This preserves the strict > 3.5 boundary even for values very close to it.
                        if (scoreNumerator.abs().compareTo(mad.multiply(modifiedZThreshold)) > 0) {
                            candidates.add(
                                SalesAnomalyCandidate(
                                    day = current.day,
                                    metric = metric,
                                    observedValue = observed,
                                    historicalMedian = center,
                                    modifiedZScore = score,
                                    baselineObservationCount = values.size
                                )
                            )
                        }
                    }
                }
            }
        }

        return SalesAnomalyAnalysis(
            evaluatedCandidateDays = history.size - start,
            eligibleMetricEvaluations = eligibleComparisons,
            insufficientBaselineEvaluations = insufficientComparisons,
            zeroMadEvaluations = zeroMadComparisons,
            candidates = candidates.sortedWith(
                compareByDescending<SalesAnomalyCandidate> { it.day.ordinal }
                    .thenByDescending { it.modifiedZScore.abs() }
            )
        )
    }

    private fun median(values: List<BigDecimal>): BigDecimal {
        require(values.isNotEmpty()) { "Median memerlukan observasi." }
        val sorted = values.sorted()
        val middle = sorted.size / 2
        return if (sorted.size % 2 == 1) {
            sorted[middle]
        } else {
            sorted[middle - 1].add(sorted[middle])
                .divide(BigDecimal("2"), 8, RoundingMode.HALF_UP)
        }
    }

    private fun hasContinuousOrderedDays(history: List<DailyTurnoverObservation>): Boolean {
        if (history.isEmpty()) return false
        return history.zipWithNext().all { (previous, current) ->
            previous.day.ordinal != Long.MAX_VALUE &&
                current.day.ordinal == previous.day.ordinal + 1L
        }
    }

    private fun isValidFutureHorizon(
        history: List<DailyTurnoverObservation>,
        futureDays: List<PredictiveCalendarDay>
    ): Boolean {
        if (futureDays.size != FORECAST_HORIZON_DAYS || history.isEmpty()) return false
        // The current local day is intentionally excluded from both history and forecast.
        // Therefore the next complete forecast day is two calendar days after the last
        // completed historical observation (yesterday -> today -> tomorrow).
        val lastCompletedOrdinal = history.last().day.ordinal
        if (lastCompletedOrdinal > Long.MAX_VALUE - 2L) return false
        var expectedOrdinal = lastCompletedOrdinal + 2L
        for (index in futureDays.indices) {
            if (futureDays[index].ordinal != expectedOrdinal) return false
            if (index < futureDays.lastIndex) {
                if (expectedOrdinal == Long.MAX_VALUE) return false
                expectedOrdinal++
            }
        }
        return true
    }
}
