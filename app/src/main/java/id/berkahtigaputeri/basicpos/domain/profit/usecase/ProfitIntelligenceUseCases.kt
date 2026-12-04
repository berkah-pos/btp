package id.berkahtigaputeri.basicpos.domain.profit.usecase

import id.berkahtigaputeri.basicpos.domain.profit.model.ProfitExpenseSummary
import id.berkahtigaputeri.basicpos.domain.profit.model.ProfitIntelligenceSnapshot
import id.berkahtigaputeri.basicpos.domain.profit.model.ProfitPeriod
import id.berkahtigaputeri.basicpos.domain.profit.model.ProfitSummary
import id.berkahtigaputeri.basicpos.domain.profit.model.ProfitTrendPoint
import id.berkahtigaputeri.basicpos.domain.profit.model.ProductProfitability
import id.berkahtigaputeri.basicpos.domain.repository.ProfitIntelligenceRepository
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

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

/** Explicit manual-DI bundle; no reflection or external DI framework is used. */
class ProfitIntelligenceUseCases(repository: ProfitIntelligenceRepository) {
    val observe = ObserveProfitIntelligence(repository)
    val getProfitSummary = GetProfitSummary(repository)
    val getProductProfitability = GetProductProfitability(repository)
    val getExpenseSummary = GetExpenseSummary(repository)
    val getProfitTrend = GetProfitTrend(repository)
}
