package id.berkahtigaputeri.basicpos.domain.profit.calculator

import id.berkahtigaputeri.basicpos.domain.profit.model.ExpenseValidationResult
import id.berkahtigaputeri.basicpos.domain.profit.model.ProfitOperatingExpenseInput
import java.util.Locale

/** Stable canonical category tokens; unknown non-empty future values remain lossless. */
object OperatingExpenseCategories {
    const val RENT = "SEWA"
    const val UTILITIES = "LISTRIK_AIR"
    const val SALARIES = "GAJI"
    const val TRANSPORT = "TRANSPORTASI"
    const val MARKETING = "PEMASARAN"
    const val MAINTENANCE = "PEMELIHARAAN"
    const val OTHER = "LAINNYA"

    val knownStorageValues: Set<String> = setOf(
        RENT, UTILITIES, SALARIES, TRANSPORT, MARKETING, MAINTENANCE, OTHER
    )
}

object OperatingExpenseValidator {
    const val MAX_DESCRIPTION_LENGTH = 500

    fun validate(expense: ProfitOperatingExpenseInput): ExpenseValidationResult {
        val errors = buildList {
            if (expense.category.isBlank()) add("Kategori biaya wajib diisi.")
            if (expense.category.trim().length > 80) add("Kategori biaya maksimal 80 karakter.")
            if (expense.amountRupiah <= 0L) add("Nominal biaya harus lebih dari nol.")
            if ((expense.description?.length ?: 0) > MAX_DESCRIPTION_LENGTH) {
                add("Keterangan biaya maksimal $MAX_DESCRIPTION_LENGTH karakter.")
            }
        }
        return ExpenseValidationResult(errors)
    }

    fun requireValid(expense: ProfitOperatingExpenseInput) {
        val result = validate(expense)
        require(result.isValid) { result.errors.joinToString(" ") }
    }

    /**
     * Store known categories as stable keys. Unknown non-empty values are retained verbatim
     * (apart from surrounding whitespace) so newer categories remain forward compatible.
     */
    fun normalizeCategory(storageValue: String): String {
        require(storageValue.isNotBlank())
        val trimmed = storageValue.trim()
        return when (trimmed.uppercase(Locale.ROOT)) {
            "SEWA" -> OperatingExpenseCategories.RENT
            "LISTRIK", "LISTRIK & AIR", "LISTRIK_AIR" ->
                OperatingExpenseCategories.UTILITIES
            "GAJI" -> OperatingExpenseCategories.SALARIES
            "TRANSPORTASI" -> OperatingExpenseCategories.TRANSPORT
            "PEMASARAN" -> OperatingExpenseCategories.MARKETING
            "PEMELIHARAAN" -> OperatingExpenseCategories.MAINTENANCE
            "LAINNYA" -> OperatingExpenseCategories.OTHER
            else -> trimmed
        }
    }

    /** Convert known storage keys to Indonesian labels; unknown future values pass through. */
    fun toDisplayCategory(storageValue: String): String = when (storageValue) {
        OperatingExpenseCategories.RENT -> "Sewa"
        OperatingExpenseCategories.UTILITIES -> "Listrik & Air"
        OperatingExpenseCategories.SALARIES -> "Gaji"
        OperatingExpenseCategories.TRANSPORT -> "Transportasi"
        OperatingExpenseCategories.MARKETING -> "Pemasaran"
        OperatingExpenseCategories.MAINTENANCE -> "Pemeliharaan"
        OperatingExpenseCategories.OTHER -> "Lainnya"
        else -> storageValue
    }
}
