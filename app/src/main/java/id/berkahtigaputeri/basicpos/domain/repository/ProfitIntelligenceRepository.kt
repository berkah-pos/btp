package id.berkahtigaputeri.basicpos.domain.repository

import id.berkahtigaputeri.basicpos.domain.profit.model.ProfitIntelligenceSnapshot
import id.berkahtigaputeri.basicpos.domain.profit.model.ProfitPeriod
import kotlinx.coroutines.flow.Flow

/** Repository contract for period-bounded, persisted Profit Intelligence analytics. */
interface ProfitIntelligenceRepository {
    /** Emits immediately and whenever a persisted source used by Profit Intelligence changes. */
    fun observeProfitIntelligenceDataChanges(): Flow<Unit>

    fun observeProfitIntelligence(period: ProfitPeriod): Flow<ProfitIntelligenceSnapshot>
}
