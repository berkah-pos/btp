package id.berkahtigaputeri.basicpos.domain.profit.usecase

import id.berkahtigaputeri.basicpos.domain.profit.calculator.ProfitCalculator
import id.berkahtigaputeri.basicpos.domain.profit.model.ProfitCalculationInput
import id.berkahtigaputeri.basicpos.domain.profit.model.ProfitSummary

class CalculateProfitSummary(
    private val calculator: ProfitCalculator
) {
    operator fun invoke(input: ProfitCalculationInput): ProfitSummary = calculator.calculate(input)
}
