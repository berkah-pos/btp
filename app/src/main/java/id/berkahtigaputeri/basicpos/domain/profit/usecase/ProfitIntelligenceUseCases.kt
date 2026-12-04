package id.berkahtigaputeri.basicpos.domain.profit.usecase

import id.berkahtigaputeri.basicpos.domain.profit.model.ProfitExpenseSummary
import id.berkahtigaputeri.basicpos.domain.profit.model.ProfitIntelligenceSnapshot
import id.berkahtigaputeri.basicpos.domain.profit.model.ProfitIntelligenceComparisonSnapshot
import id.berkahtigaputeri.basicpos.domain.profit.model.ProfitPeriod
import id.berkahtigaputeri.basicpos.domain.model.SalesPeriodType
import java.util.TimeZone
import id.berkahtigaputeri.basicpos.domain.profit.model.ProfitSummary
import id.berkahtigaputeri.basicpos.domain.profit.model.ProfitTrendPoint
import id.berkahtigaputeri.basicpos.domain.profit.model.ProductProfitability
import id.berkahtigaputeri.basicpos.domain.profit.model.ProductProfitabilityInsights
import id.berkahtigaputeri.basicpos.domain.profit.model.ProfitGrowthComparison
import id.berkahtigaputeri.basicpos.domain.profit.model.ProfitIntelligenceComparisonSnapshot
import id.berkahtigaputeri.basicpos.domain.profit.calculator.ProductProfitabilityInsightsCalculator
import id.berkahtigaputeri.basicpos.domain.profit.calculator.ProfitGrowthComparisonCalculator
import id.berkahtigaputeri.basicpos.domain.repository.ProfitIntelligenceRepository
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map

class ObserveProfitIntelligenceDataChanges(
    private val repository: ProfitIntelligenceRepository
) {
    operator fun invoke(): Flow<Unit> = repository.observeProfitIntelligenceDataChanges()
}

class ObserveProfitIntelligence(
    private val repository: ProfitIntelligenceRepository
) {
    operator fun invoke(period: ProfitPeriod): Flow<ProfitIntelligenceSnapshot> =
        repository.observeProfitIntelligence(period)
}

class GetProfitSummary(
    private val repository: ProfitIntelligenceRepository
) {
    operator fun invoke(period: ProfitPeriod): Flow<ProfitSummary> =
        repository.observeProfitIntelligence(period).map { it.summary }
}

class GetProductProfitability(
    private val repository: ProfitIntelligenceRepository
) {
    operator fun invoke(period: ProfitPeriod): Flow<List<ProductProfitability>> =
        repository.observeProfitIntelligence(period).map { it.products }
}

class GetExpenseSummary(
    private val repository: ProfitIntelligenceRepository
) {
    operator fun invoke(period: ProfitPeriod): Flow<ProfitExpenseSummary> =
        repository.observeProfitIntelligence(period).map { it.expenses }
}

class GetProfitTrend(
    private val repository: ProfitIntelligenceRepository
) {
    operator fun invoke(period: ProfitPeriod): Flow<List<ProfitTrendPoint>> =
        repository.observeProfitIntelligence(period).map { it.trend }
}

class GetComparableProfitIntelligence(
    private val repository: ProfitIntelligenceRepository,
    private val buildPeriods: BuildComparableProfitPeriods = BuildComparableProfitPeriods()
) {
    operator fun invoke(
        periodType: SalesPeriodType,
        nowEpochMillis: Long,
        timeZone: TimeZone = TimeZone.getDefault()
    ): Flow<ProfitIntelligenceComparisonSnapshot> {
        val periods = buildPeriods(periodType, nowEpochMillis, timeZone)
        return combine(
            repository.observeProfitIntelligence(periods.current),
            repository.observeProfitIntelligence(periods.previous)
        ) { current, previous ->
            ProfitIntelligenceComparisonSnapshot(current = current, previous = previous)
        }
    }
}

class CalculateProfitGrowthComparison(
    private val calculator: ProfitGrowthComparisonCalculator = ProfitGrowthComparisonCalculator()
) {
    operator fun invoke(snapshot: ProfitIntelligenceComparisonSnapshot): ProfitGrowthComparison =
        calculator.calculate(snapshot)
}

class CalculateProductProfitabilityInsights(
    private val calculator: ProductProfitabilityInsightsCalculator = ProductProfitabilityInsightsCalculator()
) {
    operator fun invoke(products: List<ProductProfitability>): ProductProfitabilityInsights =
        calculator.calculate(products)
}

/** Explicit manual-DI bundle; no reflection or external DI framework is used. */
class ProfitIntelligenceUseCases(repository: ProfitIntelligenceRepository) {
    val observe = ObserveProfitIntelligence(repository)
    val observeDataChanges = ObserveProfitIntelligenceDataChanges(repository)
    val getProfitSummary = GetProfitSummary(repository)
    val getProductProfitability = GetProductProfitability(repository)
    val getExpenseSummary = GetExpenseSummary(repository)
    val getProfitTrend = GetProfitTrend(repository)
    val getComparableProfitIntelligence = GetComparableProfitIntelligence(repository)
    val calculateProfitGrowthComparison = CalculateProfitGrowthComparison()
    val calculateProductProfitabilityInsights = CalculateProductProfitabilityInsights()
}
