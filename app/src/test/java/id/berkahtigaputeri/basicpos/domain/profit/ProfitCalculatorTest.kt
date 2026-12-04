package id.berkahtigaputeri.basicpos.domain.profit

import id.berkahtigaputeri.basicpos.domain.profit.calculator.ProfitCalculator
import id.berkahtigaputeri.basicpos.domain.profit.model.HppCoverageStatus
import id.berkahtigaputeri.basicpos.domain.profit.model.InventoryLossFacts
import id.berkahtigaputeri.basicpos.domain.profit.model.ProfitCalculationInput
import id.berkahtigaputeri.basicpos.domain.profit.model.ProfitCalculationStatus
import id.berkahtigaputeri.basicpos.domain.profit.model.ProfitOperatingExpenseInput
import id.berkahtigaputeri.basicpos.domain.profit.model.ProfitSaleInput
import id.berkahtigaputeri.basicpos.domain.profit.model.ProfitSaleLineInput
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class ProfitCalculatorTest {
    private val calculator = ProfitCalculator()

    @Test
    fun completeHistoricalHppProducesGrossAndOperatingProfit() {
        val result = calculator.calculate(input(
            lines = listOf(line(id = 1, total = 10_000, cost = 4_000)),
            expenses = listOf(ProfitOperatingExpenseInput("SEWA", 1_000))
        ))
        assertEquals(ProfitCalculationStatus.COMPLETE, result.status)
        assertEquals(10_000L, result.netSalesRupiah)
        assertEquals(4_000L, result.costOfGoodsSoldRupiah)
        assertEquals(6_000L, result.grossProfitRupiah)
        assertEquals(1_000L, result.operatingExpenseRupiah)
        assertEquals(5_000L, result.estimatedOperatingProfitRupiah)
        assertEquals(HppCoverageStatus.COMPLETE, result.hppCoverage.status)
        assertEquals("100.00", result.hppCoverage.coveragePercent?.toPlainString())
        assertEquals(0L, result.inventoryLossFacts?.inventoryLossRupiah)
        assertEquals(0L, result.inventoryLossFacts?.knownInventoryLossRecordCount)
        assertEquals(0L, result.inventoryLossFacts?.unknownInventoryLossQuantity)
        assertTrue(result.inventoryLossFacts?.isComplete == true)
    }

    @Test
    fun exactHistoricalLineCostRemainsAuthoritativeOverRoundedUnitCostSnapshot() {
        val result = calculator.calculate(input(
            lines = listOf(
                line(
                    id = 1,
                    total = 1_000,
                    cost = 401,
                    quantity = 2,
                    unitCost = 200
                )
            )
        ))

        assertEquals(401L, result.costOfGoodsSoldRupiah)
        assertEquals(599L, result.grossProfitRupiah)
    }

    @Test
    fun completeHppWithoutOperatingExpensesStillProducesProfit() {
        val result = calculator.calculate(input(
            lines = listOf(line(id = 1, total = 2_000, cost = 750))
        ))

        assertEquals(2_000L, result.netSalesRupiah)
        assertEquals(750L, result.costOfGoodsSoldRupiah)
        assertEquals(1_250L, result.grossProfitRupiah)
        assertEquals(0L, result.operatingExpenseRupiah)
        assertEquals(1_250L, result.estimatedOperatingProfitRupiah)
    }

    @Test
    fun percentageRoundingUsesBigDecimalHalfUpToTwoDecimalPlaces() {
        val result = calculator.calculate(input(
            lines = listOf(line(id = 1, total = 3L, cost = 2L))
        ))

        assertEquals("33.33", result.grossMarginPercent?.toPlainString())
        assertEquals("33.33", result.operatingMarginPercent?.toPlainString())
    }

    @Test
    fun rejectsDuplicateTransactionSnapshotsToPreventDoubleCounting() {
        val duplicate = ProfitSaleInput(
            transactionId = 1L,
            subtotalRupiah = 100L,
            discountRupiah = 0L,
            lines = listOf(line(id = 1L, total = 100L, cost = 50L))
        )
        assertThrows(IllegalArgumentException::class.java) {
            ProfitCalculationInput(
                sales = listOf(duplicate, duplicate),
                operatingExpenses = emptyList()
            )
        }
    }

    @Test
    fun unknownHppIsNotConvertedToZero() {
        val result = calculator.calculate(input(lines = listOf(line(id = 1, total = 10_000, cost = null))))
        assertEquals(ProfitCalculationStatus.PARTIAL, result.status)
        assertNull(result.costOfGoodsSoldRupiah)
        assertNull(result.grossProfitRupiah)
        assertNull(result.estimatedOperatingProfitRupiah)
        assertEquals(10_000L, result.partialGrossProfitRupiah)
        assertEquals(HppCoverageStatus.NONE, result.hppCoverage.status)
        assertEquals(0, result.hppCoverage.coveragePercent?.compareTo(java.math.BigDecimal.ZERO) ?: 0)
    }

    @Test
    fun rejectsUnitBasisWhenHistoricalHppIsUnknown() {
        assertThrows(IllegalArgumentException::class.java) {
            line(id = 1, total = 100, cost = null).copy(
                costingUnitBasisSnapshot = "PRODUCT_STOCK_UNIT"
            )
        }
    }

    @Test
    fun explicitZeroHppIsKnownAndDifferentFromUnknown() {
        val result = calculator.calculate(input(lines = listOf(line(id = 1, total = 5_000, cost = 0L))))
        assertEquals(ProfitCalculationStatus.COMPLETE, result.status)
        assertEquals(0L, result.costOfGoodsSoldRupiah)
        assertEquals(5_000L, result.grossProfitRupiah)
        assertEquals(HppCoverageStatus.COMPLETE, result.hppCoverage.status)
    }

    @Test
    fun partialCoverageExposesOnlyQualifiedPartialGrossProfit() {
        val result = calculator.calculate(input(lines = listOf(
            line(id = 1, total = 6_000, cost = 2_000),
            line(id = 2, total = 4_000, cost = null)
        )))
        assertEquals(ProfitCalculationStatus.PARTIAL, result.status)
        assertEquals(2_000L, result.knownCogsRupiah)
        assertEquals(8_000L, result.partialGrossProfitRupiah)
        assertNull(result.grossProfitRupiah)
        assertNull(result.grossMarginPercent)
        assertNull(result.estimatedOperatingProfitRupiah)
        assertEquals("60.00", result.hppCoverage.coveragePercent?.toPlainString())
    }

    @Test
    fun noSalesRetainsStatusAndCalculatesRecordedDeductionsWithoutMargins() {
        // Finance source: PosRepositoryImpl.toDomain(ProfitLossProjection) computes
        // grossProfit = netSales - netHpp and netProfit = grossProfit - expenses - inventoryLoss.
        // With no sales, netSales and netHpp are zero; NO_SALES and null margins remain explicit here.
        val lossFacts = InventoryLossFacts(
            inventoryLossRupiah = 200L,
            knownInventoryLossRecordCount = 1L,
            unknownInventoryLossQuantity = 0L
        )
        val result = calculator.calculate(
            ProfitCalculationInput(
                sales = emptyList(),
                operatingExpenses = listOf(ProfitOperatingExpenseInput("SEWA", 500L)),
                inventoryLossFacts = lossFacts
            )
        )

        assertEquals(ProfitCalculationStatus.NO_SALES, result.status)
        assertEquals(HppCoverageStatus.NOT_APPLICABLE, result.hppCoverage.status)
        assertEquals(0L, result.netSalesRupiah)
        assertNull(result.grossProfitRupiah)
        assertNull(result.grossMarginPercent)
        assertEquals(500L, result.operatingExpenseRupiah)
        assertEquals(lossFacts, result.inventoryLossFacts)
        assertEquals(-700L, result.estimatedOperatingProfitRupiah)
        assertNull(result.operatingMarginPercent)
    }

    @Test
    fun noSalesWithIncompleteInventoryLossRetainsKnownDeductionsButWithholdsResult() {
        val facts = InventoryLossFacts(
            inventoryLossRupiah = 1_250L,
            knownInventoryLossRecordCount = 1L,
            unknownInventoryLossQuantity = 2L
        )
        val result = calculator.calculate(
            ProfitCalculationInput(
                sales = emptyList(),
                operatingExpenses = listOf(ProfitOperatingExpenseInput("SEWA", 500L)),
                inventoryLossFacts = facts
            )
        )

        assertEquals(ProfitCalculationStatus.NO_SALES, result.status)
        assertEquals(ProfitCalculationStatus.NO_SALES, result.status)
        assertEquals(HppCoverageStatus.NOT_APPLICABLE, result.hppCoverage.status)
        assertEquals(0L, result.netSalesRupiah)
        assertEquals(500L, result.operatingExpenseRupiah)
        assertEquals(facts, result.inventoryLossFacts)
        assertEquals(2L, result.inventoryLossFacts?.unknownInventoryLossQuantity)
        assertNull(result.grossProfitRupiah)
        assertNull(result.estimatedOperatingProfitRupiah)
        assertNull(result.operatingMarginPercent)
    }

    @Test
    fun expensesCanExceedGrossProfitWithoutClampingLoss() {
        val result = calculator.calculate(input(
            lines = listOf(line(id = 1, total = 1_000, cost = 700)),
            expenses = listOf(ProfitOperatingExpenseInput("SEWA", 800))
        ))
        assertEquals(-500L, result.estimatedOperatingProfitRupiah)
        assertEquals("-50.00", result.operatingMarginPercent?.toPlainString())
    }

    @Test
    fun zeroNetSalesHasNoUndefinedMargin() {
        val result = calculator.calculate(input(
            lines = listOf(line(id = 1, total = 1_000, cost = 400, discount = 1_000)),
            discount = 1_000
        ))
        assertEquals(0L, result.netSalesRupiah)
        // The 100% discount removes revenue, not the original cost of goods sold.
        assertEquals(-400L, result.grossProfitRupiah)
        assertNull(result.grossMarginPercent)
        assertNull(result.operatingMarginPercent)
        assertNull(result.hppCoverage.coveragePercent)
    }

    @Test
    fun transactionLevelDiscountIsAllocatedDeterministically() {
        val result = calculator.calculate(ProfitCalculationInput(
            sales = listOf(ProfitSaleInput(
                transactionId = 11,
                subtotalRupiah = 10_000,
                discountRupiah = 1_001,
                lines = listOf(
                    line(id = 9, total = 5_000, cost = 1_000),
                    line(id = 2, total = 5_000, cost = 1_000)
                )
            )),
            operatingExpenses = emptyList()
        ))
        assertEquals(8_999L, result.netSalesRupiah)
        assertEquals(8_999L, result.salesGrowthOmzetRupiah)
        assertEquals(1_001L, result.resolvedLines.sumOf { 5_000L - it.netSalesRupiah })
    }

    @Test
    fun providedLineDiscountsMustReconcileExactly() {
        val failure = assertThrows(IllegalArgumentException::class.java) {
            calculator.calculate(input(
                lines = listOf(line(id = 1, total = 10_000, cost = 2_000, discount = 100)),
                discount = 200
            ))
        }
        assertTrue(failure.message.orEmpty().contains("tidak sama"))
    }

    @Test
    fun mixedLegacyAndPersistedDiscountAllocationsAreRejected() {
        val failure = assertThrows(IllegalArgumentException::class.java) {
            calculator.calculate(input(lines = listOf(
                line(id = 1, total = 5_000, cost = 1_000, discount = 100),
                line(id = 2, total = 5_000, cost = 1_000, discount = null)
            ), discount = 200))
        }
        assertTrue(failure.message.orEmpty().contains("bercampur"))
    }

    @Test
    fun returnsReduceNetSalesAndOnlyRestockedReturnsReverseHpp() {
        val result = calculator.calculate(input(lines = listOf(
            line(id = 1, total = 10_000, cost = 4_000, returnedSales = 2_000, returnedCost = 1_000)
        )))
        assertEquals(8_000L, result.netSalesRupiah)
        assertEquals(3_000L, result.costOfGoodsSoldRupiah)
        assertEquals(5_000L, result.grossProfitRupiah)
    }

    @Test
    fun rejectsNegativeAndOverReversedFinancialInputs() {
        assertThrows(IllegalArgumentException::class.java) {
            line(id = 1, total = -1, cost = 0)
        }
        assertThrows(IllegalArgumentException::class.java) {
            calculator.calculate(input(
                lines = listOf(line(id = 1, total = 100, cost = 10, returnedSales = 101))
            ))
        }
        assertThrows(IllegalArgumentException::class.java) {
            line(id = 1, total = 100, cost = 10, returnedCost = 11)
        }
    }

    @Test
    fun arithmeticOverflowFailsClosedAcrossMultipleSales() {
        val input = ProfitCalculationInput(
            sales = listOf(
                ProfitSaleInput(1, Long.MAX_VALUE, 0, listOf(line(id = 1, total = Long.MAX_VALUE, cost = 0))),
                ProfitSaleInput(2, 1, 0, listOf(line(id = 2, total = 1, cost = 0)))
            ),
            operatingExpenses = emptyList()
        )
        assertThrows(ArithmeticException::class.java) { calculator.calculate(input) }
    }

    @Test
    fun coverageNeverExceedsOneHundredPercent() {
        val result = calculator.calculate(input(lines = listOf(
            line(id = 1, total = 1_000, cost = 0),
            line(id = 2, total = 1_000, cost = null)
        )))
        assertTrue(result.hppCoverage.coveragePercent!! <= java.math.BigDecimal("100.00"))
        assertTrue(result.hppCoverage.coveragePercent!! >= java.math.BigDecimal.ZERO)
    }

    @Test
    fun expenseValidationAcceptsUnknownFutureCategoryAndOptionalDescription() {
        val result = calculator.calculate(input(
            lines = listOf(line(id = 1, total = 1_000, cost = 500)),
            expenses = listOf(ProfitOperatingExpenseInput("BIAYA_MASA_DEPAN", 100, null))
        ))
        assertEquals(100L, result.operatingExpenseRupiah)
    }

    private fun input(
        lines: List<ProfitSaleLineInput>,
        discount: Long = 0,
        expenses: List<ProfitOperatingExpenseInput> = emptyList()
    ) = ProfitCalculationInput(
        sales = listOf(ProfitSaleInput(
            transactionId = 1,
            subtotalRupiah = lines.fold(0L) { sum, line -> Math.addExact(sum, line.lineTotalRupiah) },
            discountRupiah = discount,
            lines = lines
        )),
        operatingExpenses = expenses,
        inventoryLossFacts = InventoryLossFacts(
            inventoryLossRupiah = 0L,
            knownInventoryLossRecordCount = 0L,
            unknownInventoryLossQuantity = 0L
        )
    )

    private fun line(
        id: Long,
        total: Long,
        cost: Long?,
        discount: Long? = null,
        returnedSales: Long = 0,
        returnedCost: Long = 0,
        quantity: Long = 1,
        unitCost: Long? = null
    ) = ProfitSaleLineInput(
        transactionItemId = id,
        productId = id,
        productNameSnapshot = "Produk $id",
        quantity = quantity,
        lineTotalRupiah = total,
        lineDiscountRupiah = discount,
        lineCostRupiah = cost,
        unitCostRupiah = unitCost,
        returnedSalesRupiah = returnedSales,
        returnedCostRupiah = returnedCost
    )

    @Test
    fun inventoryLossFactsPreserveNoRecordZeroUnknownAndMixedStates() {
        val noLossRecords = InventoryLossFacts(
            inventoryLossRupiah = 0L,
            knownInventoryLossRecordCount = 0L,
            unknownInventoryLossQuantity = 0L
        )
        val explicitZeroLossRecord = InventoryLossFacts(
            inventoryLossRupiah = 0L,
            knownInventoryLossRecordCount = 1L,
            unknownInventoryLossQuantity = 0L
        )
        val unknownLossRecord = InventoryLossFacts(
            inventoryLossRupiah = 0L,
            knownInventoryLossRecordCount = 0L,
            unknownInventoryLossQuantity = 3L
        )
        val mixedKnownAndUnknownLoss = InventoryLossFacts(
            inventoryLossRupiah = 1_250L,
            knownInventoryLossRecordCount = 2L,
            unknownInventoryLossQuantity = 3L
        )

        assertTrue(noLossRecords.isComplete)
        assertTrue(explicitZeroLossRecord.isComplete)
        assertEquals(0L, noLossRecords.knownInventoryLossRecordCount)
        assertEquals(1L, explicitZeroLossRecord.knownInventoryLossRecordCount)
        assertEquals(3L, unknownLossRecord.unknownInventoryLossQuantity)
        assertEquals(1_250L, mixedKnownAndUnknownLoss.inventoryLossRupiah)
        assertEquals(2L, mixedKnownAndUnknownLoss.knownInventoryLossRecordCount)
        assertEquals(3L, mixedKnownAndUnknownLoss.unknownInventoryLossQuantity)
        assertTrue(!unknownLossRecord.isComplete)
        assertTrue(!mixedKnownAndUnknownLoss.isComplete)
    }

    @Test
    fun completeKnownInventoryLossIsSeparateOperatingDeduction() {
        val facts = InventoryLossFacts(
            inventoryLossRupiah = 1_250L,
            knownInventoryLossRecordCount = 2L,
            unknownInventoryLossQuantity = 0L
        )
        val result = calculator.calculate(input(
            lines = listOf(line(id = 1, total = 10_000L, cost = 4_000L)),
            expenses = listOf(ProfitOperatingExpenseInput("SEWA", 1_000L))
        ).copy(inventoryLossFacts = facts))

        assertEquals(ProfitCalculationStatus.COMPLETE, result.status)
        assertEquals(6_000L, result.grossProfitRupiah)
        assertEquals(1_000L, result.operatingExpenseRupiah)
        assertEquals(facts, result.inventoryLossFacts)
        val operatingProfitBeforeInventoryLoss = Math.subtractExact(
            checkNotNull(result.grossProfitRupiah),
            result.operatingExpenseRupiah
        )
        assertEquals(5_000L, operatingProfitBeforeInventoryLoss)
        assertEquals(
            1_250L,
            Math.subtractExact(
                operatingProfitBeforeInventoryLoss,
                checkNotNull(result.estimatedOperatingProfitRupiah)
            )
        )
        assertEquals(3_750L, result.estimatedOperatingProfitRupiah)
        assertEquals("37.50", result.operatingMarginPercent?.toPlainString())
    }

    @Test
    fun explicitZeroInventoryLossRecordDoesNotBlockOperatingProfit() {
        val facts = InventoryLossFacts(
            inventoryLossRupiah = 0L,
            knownInventoryLossRecordCount = 1L,
            unknownInventoryLossQuantity = 0L
        )
        val result = calculator.calculate(input(
            lines = listOf(line(id = 1, total = 10_000L, cost = 4_000L)),
            expenses = listOf(ProfitOperatingExpenseInput("SEWA", 1_000L))
        ).copy(inventoryLossFacts = facts))

        assertEquals(ProfitCalculationStatus.COMPLETE, result.status)
        assertEquals(facts, result.inventoryLossFacts)
        assertEquals(6_000L, result.grossProfitRupiah)
        assertEquals(5_000L, result.estimatedOperatingProfitRupiah)
    }

    @Test
    fun incompleteInventoryLossPreservesGrossProfitButWithholdsOperatingResult() {
        val facts = InventoryLossFacts(
            inventoryLossRupiah = 1_250L,
            knownInventoryLossRecordCount = 1L,
            unknownInventoryLossQuantity = 2L
        )

        val result = calculator.calculate(input(
            lines = listOf(line(id = 1, total = 10_000L, cost = 4_000L)),
            expenses = listOf(ProfitOperatingExpenseInput("SEWA", 1_000L))
        ).copy(inventoryLossFacts = facts))

        assertEquals(ProfitCalculationStatus.PARTIAL, result.status)
        assertEquals(facts, result.inventoryLossFacts)
        assertEquals(1L, result.inventoryLossFacts?.knownInventoryLossRecordCount)
        assertEquals(1_250L, result.inventoryLossFacts?.inventoryLossRupiah)
        assertEquals(2L, result.inventoryLossFacts?.unknownInventoryLossQuantity)
        assertEquals(HppCoverageStatus.COMPLETE, result.hppCoverage.status)
        assertTrue(!facts.isComplete)
        assertEquals(6_000L, result.grossProfitRupiah)
        assertEquals("60.00", result.grossMarginPercent?.toPlainString())
        assertEquals(1_000L, result.operatingExpenseRupiah)
        assertEquals(1_250L, result.inventoryLossFacts?.inventoryLossRupiah)
        assertNull(result.estimatedOperatingProfitRupiah)
        assertNull(result.operatingMarginPercent)
    }

    @Test
    fun nullInventoryLossFactsRemainUnavailableInsteadOfDefaultingToKnownZero() {
        val input = ProfitCalculationInput(
            sales = emptyList(),
            operatingExpenses = emptyList()
        )

        val result = calculator.calculate(input)

        assertNull(input.inventoryLossFacts)
        assertNull(result.inventoryLossFacts)
        assertNull(result.estimatedOperatingProfitRupiah)
    }


    @Test
    fun unknownInventoryLossQuantityPreservesCompleteGrossProfit() {
        val facts = InventoryLossFacts(
            inventoryLossRupiah = 0L,
            knownInventoryLossRecordCount = 0L,
            unknownInventoryLossQuantity = 3L
        )
        val result = calculator.calculate(input(
            lines = listOf(line(id = 1, total = 10_000L, cost = 4_000L)),
            expenses = listOf(ProfitOperatingExpenseInput("SEWA", 1_000L))
        ).copy(inventoryLossFacts = facts))

        assertEquals(ProfitCalculationStatus.PARTIAL, result.status)
        assertEquals(HppCoverageStatus.COMPLETE, result.hppCoverage.status)
        assertEquals(6_000L, result.grossProfitRupiah)
        assertEquals("60.00", result.grossMarginPercent?.toPlainString())
        assertEquals(facts, result.inventoryLossFacts)
        assertEquals(0L, result.inventoryLossFacts?.inventoryLossRupiah)
        assertEquals(3L, result.inventoryLossFacts?.unknownInventoryLossQuantity)
        assertNull(result.estimatedOperatingProfitRupiah)
        assertNull(result.operatingMarginPercent)
    }

    @Test
    fun incompleteHppWithCompleteKnownInventoryLossKeepsHppResultUnavailable() {
        val facts = InventoryLossFacts(
            inventoryLossRupiah = 750L,
            knownInventoryLossRecordCount = 1L,
            unknownInventoryLossQuantity = 0L
        )
        val result = calculator.calculate(input(
            lines = listOf(
                line(id = 1, total = 6_000L, cost = 2_000L),
                line(id = 2, total = 4_000L, cost = null)
            ),
            expenses = listOf(ProfitOperatingExpenseInput("SEWA", 1_000L))
        ).copy(inventoryLossFacts = facts))

        assertEquals(ProfitCalculationStatus.PARTIAL, result.status)
        assertEquals(HppCoverageStatus.PARTIAL, result.hppCoverage.status)
        assertEquals(1, result.hppCoverage.unknownLineCount)
        assertEquals(2_000L, result.knownCogsRupiah)
        assertNull(result.costOfGoodsSoldRupiah)
        assertEquals(8_000L, result.partialGrossProfitRupiah)
        assertNull(result.grossProfitRupiah)
        assertNull(result.grossMarginPercent)
        assertEquals(facts, result.inventoryLossFacts)
        assertTrue(facts.isComplete)
        assertNull(result.estimatedOperatingProfitRupiah)
        assertNull(result.operatingMarginPercent)
    }

    @Test
    fun incompleteHppAndUnknownInventoryLossExposeBothCompletenessReasons() {
        val facts = InventoryLossFacts(
            inventoryLossRupiah = 300L,
            knownInventoryLossRecordCount = 1L,
            unknownInventoryLossQuantity = 4L
        )
        val result = calculator.calculate(input(
            lines = listOf(
                line(id = 1, total = 6_000L, cost = 2_000L),
                line(id = 2, total = 4_000L, cost = null)
            )
        ).copy(inventoryLossFacts = facts))

        assertEquals(ProfitCalculationStatus.PARTIAL, result.status)
        assertEquals(HppCoverageStatus.PARTIAL, result.hppCoverage.status)
        assertEquals(1, result.hppCoverage.unknownLineCount)
        assertEquals(300L, result.inventoryLossFacts?.inventoryLossRupiah)
        assertEquals(4L, result.inventoryLossFacts?.unknownInventoryLossQuantity)
        assertTrue(result.inventoryLossFacts?.isComplete == false)
        assertNull(result.grossProfitRupiah)
        assertNull(result.grossMarginPercent)
        assertNull(result.estimatedOperatingProfitRupiah)
        assertNull(result.operatingMarginPercent)
    }

    @Test
    fun noSalesWithoutExpensesOrInventoryLossRemainsExplicitlyNotApplicable() {
        val facts = InventoryLossFacts(
            inventoryLossRupiah = 0L,
            knownInventoryLossRecordCount = 0L,
            unknownInventoryLossQuantity = 0L
        )
        val result = calculator.calculate(
            ProfitCalculationInput(
                sales = emptyList(),
                operatingExpenses = emptyList(),
                inventoryLossFacts = facts
            )
        )

        assertEquals(ProfitCalculationStatus.NO_SALES, result.status)
        assertEquals(HppCoverageStatus.NOT_APPLICABLE, result.hppCoverage.status)
        assertEquals(0L, result.netSalesRupiah)
        assertNull(result.costOfGoodsSoldRupiah)
        assertNull(result.grossProfitRupiah)
        assertNull(result.grossMarginPercent)
        assertEquals(0L, result.operatingExpenseRupiah)
        assertEquals(facts, result.inventoryLossFacts)
        assertEquals(0L, result.estimatedOperatingProfitRupiah)
        assertNull(result.operatingMarginPercent)
    }

    @Test
    fun expensesAboveGrossProfitAndInventoryLossProduceExactNegativeOperatingResult() {
        val facts = InventoryLossFacts(
            inventoryLossRupiah = 50L,
            knownInventoryLossRecordCount = 1L,
            unknownInventoryLossQuantity = 0L
        )
        val result = calculator.calculate(input(
            lines = listOf(line(id = 1, total = 1_000L, cost = 700L)),
            expenses = listOf(ProfitOperatingExpenseInput("SEWA", 800L))
        ).copy(inventoryLossFacts = facts))

        assertEquals(ProfitCalculationStatus.COMPLETE, result.status)
        assertEquals(300L, result.grossProfitRupiah)
        assertEquals(800L, result.operatingExpenseRupiah)
        assertEquals(50L, result.inventoryLossFacts?.inventoryLossRupiah)
        assertEquals(-550L, result.estimatedOperatingProfitRupiah)
        assertEquals("-55.00", result.operatingMarginPercent?.toPlainString())
    }

    @Test
    fun largeLongAmountsKeepExactLossDeductionAndPercentage() {
        val facts = InventoryLossFacts(
            inventoryLossRupiah = 2_000_000_000_000_000_000L,
            knownInventoryLossRecordCount = 1L,
            unknownInventoryLossQuantity = 0L
        )
        val result = calculator.calculate(input(
            lines = listOf(line(
                id = 1,
                total = 9_000_000_000_000_000_000L,
                cost = 4_000_000_000_000_000_000L
            )),
            expenses = listOf(ProfitOperatingExpenseInput(
                "SEWA",
                1_000_000_000_000_000_000L
            ))
        ).copy(inventoryLossFacts = facts))

        assertEquals(9_000_000_000_000_000_000L, result.netSalesRupiah)
        assertEquals(4_000_000_000_000_000_000L, result.costOfGoodsSoldRupiah)
        assertEquals(5_000_000_000_000_000_000L, result.grossProfitRupiah)
        assertEquals(1_000_000_000_000_000_000L, result.operatingExpenseRupiah)
        assertEquals(2_000_000_000_000_000_000L, result.inventoryLossFacts?.inventoryLossRupiah)
        assertEquals(2_000_000_000_000_000_000L, result.estimatedOperatingProfitRupiah)
        assertEquals("22.22", result.operatingMarginPercent?.toPlainString())
    }

    @Test
    fun operatingProfitUnderflowFromExpensesAndInventoryLossFailsClosed() {
        val facts = InventoryLossFacts(
            inventoryLossRupiah = 2L,
            knownInventoryLossRecordCount = 1L,
            unknownInventoryLossQuantity = 0L
        )
        val input = input(
            lines = listOf(line(id = 1, total = 1L, cost = 1L)),
            expenses = listOf(ProfitOperatingExpenseInput("SEWA", Long.MAX_VALUE))
        ).copy(inventoryLossFacts = facts)

        assertThrows(ArithmeticException::class.java) {
            calculator.calculate(input)
        }
    }

    @Test
    fun inventoryLossDoesNotChangeSalesHppGrossProfitOrGrossMargin() {
        val baseInput = input(
            lines = listOf(line(id = 1, total = 10_000L, cost = 4_000L)),
            discount = 1_000L,
            expenses = listOf(ProfitOperatingExpenseInput("SEWA", 1_000L))
        )
        val noLoss = calculator.calculate(baseInput.copy(
            inventoryLossFacts = InventoryLossFacts(
                inventoryLossRupiah = 0L,
                knownInventoryLossRecordCount = 0L,
                unknownInventoryLossQuantity = 0L
            )
        ))
        val withLoss = calculator.calculate(baseInput.copy(
            inventoryLossFacts = InventoryLossFacts(
                inventoryLossRupiah = 250L,
                knownInventoryLossRecordCount = 1L,
                unknownInventoryLossQuantity = 0L
            )
        ))

        assertEquals(noLoss.netSalesRupiah, withLoss.netSalesRupiah)
        assertEquals(noLoss.salesGrowthOmzetRupiah, withLoss.salesGrowthOmzetRupiah)
        assertEquals(noLoss.knownCogsRupiah, withLoss.knownCogsRupiah)
        assertEquals(noLoss.costOfGoodsSoldRupiah, withLoss.costOfGoodsSoldRupiah)
        assertEquals(noLoss.grossProfitRupiah, withLoss.grossProfitRupiah)
        assertEquals(noLoss.grossMarginPercent, withLoss.grossMarginPercent)
        assertEquals(9_000L, withLoss.netSalesRupiah)
        assertEquals(4_000L, withLoss.costOfGoodsSoldRupiah)
        assertEquals(5_000L, withLoss.grossProfitRupiah)
        assertEquals("55.56", withLoss.grossMarginPercent?.toPlainString())
        assertEquals(4_000L, noLoss.estimatedOperatingProfitRupiah)
        assertEquals(3_750L, withLoss.estimatedOperatingProfitRupiah)
    }
}
