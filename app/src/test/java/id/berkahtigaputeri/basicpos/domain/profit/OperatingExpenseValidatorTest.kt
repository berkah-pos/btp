package id.berkahtigaputeri.basicpos.domain.profit

import id.berkahtigaputeri.basicpos.domain.profit.calculator.OperatingExpenseCategories
import id.berkahtigaputeri.basicpos.domain.profit.calculator.OperatingExpenseValidator
import id.berkahtigaputeri.basicpos.domain.profit.model.ProfitOperatingExpenseInput
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class OperatingExpenseValidatorTest {
    @Test
    fun validatesPositiveAmountAndOptionalDescription() {
        val valid = OperatingExpenseValidator.validate(
            ProfitOperatingExpenseInput(OperatingExpenseCategories.RENT, 1_000L, null)
        )
        assertTrue(valid.isValid)
    }

    @Test
    fun preservesUnknownFutureCategory() {
        assertEquals("BIAYA_BARU", OperatingExpenseValidator.normalizeCategory(" BIAYA_BARU "))
        assertTrue(OperatingExpenseCategories.RENT in OperatingExpenseCategories.knownStorageValues)
    }

    @Test
    fun knownExpenseLabelsMapToStableStorageKeysAndUnknownValuesRemainCompatible() {
        assertEquals(
            OperatingExpenseCategories.UTILITIES,
            OperatingExpenseValidator.normalizeCategory("Listrik & Air")
        )
        assertEquals(
            "Listrik & Air",
            OperatingExpenseValidator.toDisplayCategory(OperatingExpenseCategories.UTILITIES)
        )
        assertEquals(
            "BIAYA_BARU",
            OperatingExpenseValidator.normalizeCategory(" BIAYA_BARU ")
        )
        assertEquals(
            "BIAYA_BARU",
            OperatingExpenseValidator.toDisplayCategory("BIAYA_BARU")
        )
    }

    @Test
    fun rejectsBlankCategoryAndNonPositiveAmount() {
        val result = OperatingExpenseValidator.validate(ProfitOperatingExpenseInput(" ", 0L, "Sewa"))
        assertFalse(result.isValid)
        assertEquals(2, result.errors.size)
    }

    @Test
    fun enforcesDescriptionLength() {
        val result = OperatingExpenseValidator.validate(
            ProfitOperatingExpenseInput("SEWA", 100L, "x".repeat(501))
        )
        assertFalse(result.isValid)
    }
}
