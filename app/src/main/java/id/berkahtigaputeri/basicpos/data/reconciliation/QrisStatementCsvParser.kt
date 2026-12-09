package id.berkahtigaputeri.basicpos.data.reconciliation

import id.berkahtigaputeri.basicpos.domain.model.ProviderTransactionStatus
import java.io.InputStream
import java.nio.ByteBuffer
import java.nio.charset.CodingErrorAction
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.text.Normalizer
import java.util.Locale

/**
 * Identifies the columns required to interpret one provider's statement format.
 *
 * The indices refer to [QrisStatementCsvProviderAdapter.mapHeaders]'s normalized header list.
 * Optional columns must be null when that provider's documented export does not contain them.
 */
data class QrisStatementCsvHeaderMapping(
    val providerTransactionIdColumn: Int,
    val amountColumn: Int,
    val transactionDateTimeColumn: Int,
    val providerStatusColumn: Int,
    val retrievalReferenceNumberColumn: Int? = null,
    val merchantIdColumn: Int? = null
)

/**
 * Explicit provider-specific interpretation of a CSV export.
 *
 * Implementations must map only documented column names/positions for that provider and
 * must parse dates using the provider's documented format and timezone. Return null for
 * malformed values. Header names passed to [mapHeaders] have already been normalized.
 */
interface QrisStatementCsvProviderAdapter {
    /** Stable provider key stored with imported reconciliation records, e.g. BRI. */
    val providerId: String

    @Throws(UnsupportedQrisStatementCsvFormatException::class)
    fun mapHeaders(normalizedHeaders: List<String>): QrisStatementCsvHeaderMapping

    /** Converts a provider amount into whole Rupiah, or null when it is malformed. */
    fun parseAmountRupiah(rawValue: String): Long?

    /** Converts the provider's transaction date/time into epoch milliseconds, or null. */
    fun parseTransactionDateTime(rawValue: String): Long?

    /** Maps the provider's status to the domain status, or null when it is malformed. */
    fun parseProviderStatus(rawValue: String): ProviderTransactionStatus?
}

/** A validated statement transaction. Raw CSV fields and file contents are never retained. */
data class QrisStatementCsvRecord(
    val rowNumber: Int,
    val providerTransactionId: String,
    val retrievalReferenceNumber: String?,
    val merchantId: String?,
    val amountRupiah: Long,
    val transactionAtEpochMillis: Long,
    val providerStatus: ProviderTransactionStatus
)

/** A rejected data row. Reasons intentionally do not include the source cell contents. */
data class QrisStatementCsvInvalidRecord(
    val rowNumber: Int,
    val reason: String
)

/**
 * Parse output contains only validated values, row-level rejection reasons and a digest.
 * It deliberately has no field capable of retaining the original CSV or a raw row.
 */
data class QrisStatementCsvParseResult(
    val provider: String,
    val contentHash: String,
    val validRecords: List<QrisStatementCsvRecord>,
    val invalidRecords: List<QrisStatementCsvInvalidRecord>
) {
    val totalRecords: Int
        get() = validRecords.size + invalidRecords.size
}

class UnsupportedQrisStatementCsvFormatException(
    message: String
) : IllegalArgumentException(message)

class MalformedQrisStatementCsvException(
    message: String,
    cause: Throwable? = null
) : IllegalArgumentException(message, cause)

/**
 * Offline CSV parser for statement files selected through Android's Storage Access Framework.
 *
 * Pass the InputStream returned by ContentResolver.openInputStream(uri). The caller owns and
 * closes that stream (normally with use { ... }); this parser does not close it. No Android
 * permission, ContentResolver, network client or third-party CSV library is required here.
 *
 * The parser hashes the exact input bytes (including a UTF-8 BOM, when present), decodes strict
 * UTF-8, normalizes only the header labels, then delegates the explicit column mapping and
 * provider-specific value parsing to the selected adapter. File contents are never persisted
 * or included in the returned result.
 */
object QrisStatementCsvParser {
    private const val MAX_PROVIDER_FIELD_LENGTH = 100

    fun parse(
        inputStream: InputStream,
        adapter: QrisStatementCsvProviderAdapter
    ): QrisStatementCsvParseResult = parse(inputStream.readBytes(), adapter)

    fun parse(
        contentBytes: ByteArray,
        adapter: QrisStatementCsvProviderAdapter
    ): QrisStatementCsvParseResult {
        val provider = adapter.providerId.trim().uppercase(Locale.ROOT)
        if (provider.isEmpty() || provider.length > MAX_PROVIDER_FIELD_LENGTH) {
            throw UnsupportedQrisStatementCsvFormatException(
                "Provider statement CSV adapter has an invalid provider identifier."
            )
        }

        val contentHash = sha256Hex(contentBytes)
        val csvText = decodeUtf8(contentBytes)
        val rows = parseCsvRows(csvText)
        if (rows.isEmpty()) {
            throw UnsupportedQrisStatementCsvFormatException(
                "CSV file is empty or does not contain a header row."
            )
        }

        val headerRow = rows.first()
        val normalizedHeaders = headerRow.cells.map(::normalizeHeader)
        if (normalizedHeaders.isEmpty() || normalizedHeaders.all(String::isEmpty)) {
            throw UnsupportedQrisStatementCsvFormatException(
                "CSV file does not contain recognizable column headers."
            )
        }

        val mapping = adapter.mapHeaders(normalizedHeaders)
        validateMapping(mapping, normalizedHeaders.size)

        val validRecords = mutableListOf<QrisStatementCsvRecord>()
        val invalidRecords = mutableListOf<QrisStatementCsvInvalidRecord>()

        rows.drop(1).forEach { row ->
            if (row.cells.size != normalizedHeaders.size) {
                invalidRecords += QrisStatementCsvInvalidRecord(
                    rowNumber = row.startLine,
                    reason = "Jumlah kolom pada baris transaksi tidak sesuai dengan header."
                )
                return@forEach
            }

            val providerTransactionId = cell(row, mapping.providerTransactionIdColumn)
                ?.takeIf(String::isNotEmpty)
            val retrievalReferenceNumber = mapping.retrievalReferenceNumberColumn
                ?.let { cell(row, it)?.takeIf(String::isNotEmpty) }
            val merchantId = mapping.merchantIdColumn
                ?.let { cell(row, it)?.takeIf(String::isNotEmpty) }
            val rawAmount = cell(row, mapping.amountColumn)
                ?.takeIf(String::isNotEmpty)
            val rawDateTime = cell(row, mapping.transactionDateTimeColumn)
                ?.takeIf(String::isNotEmpty)
            val rawStatus = cell(row, mapping.providerStatusColumn)
                ?.takeIf(String::isNotEmpty)

            val invalidReason = when {
                providerTransactionId == null ->
                    "ID transaksi provider wajib diisi."
                providerTransactionId.length > MAX_PROVIDER_FIELD_LENGTH ->
                    "ID transaksi provider melebihi batas panjang."
                retrievalReferenceNumber?.length?.let { it > MAX_PROVIDER_FIELD_LENGTH } == true ->
                    "RRN melebihi batas panjang."
                merchantId?.length?.let { it > MAX_PROVIDER_FIELD_LENGTH } == true ->
                    "ID merchant melebihi batas panjang."
                rawAmount == null ->
                    "Nominal transaksi wajib diisi."
                rawDateTime == null ->
                    "Tanggal dan waktu transaksi wajib diisi."
                rawStatus == null ->
                    "Status transaksi provider wajib diisi."
                else -> null
            }

            if (invalidReason != null) {
                invalidRecords += QrisStatementCsvInvalidRecord(row.startLine, invalidReason)
                return@forEach
            }

            val amountRupiah = adapter.parseAmountRupiah(rawAmount!!)
            val transactionAtEpochMillis = adapter.parseTransactionDateTime(rawDateTime!!)
            val providerStatus = adapter.parseProviderStatus(rawStatus!!)

            val parsedValueError = when {
                amountRupiah == null -> "Nominal transaksi tidak valid."
                amountRupiah <= 0L -> "Nominal transaksi harus lebih besar dari nol."
                transactionAtEpochMillis == null || transactionAtEpochMillis <= 0L ->
                    "Tanggal dan waktu transaksi tidak valid."
                providerStatus == null -> "Status transaksi provider tidak valid."
                else -> null
            }

            if (parsedValueError != null) {
                invalidRecords += QrisStatementCsvInvalidRecord(
                    rowNumber = row.startLine,
                    reason = parsedValueError
                )
                return@forEach
            }

            validRecords += QrisStatementCsvRecord(
                rowNumber = row.startLine,
                providerTransactionId = providerTransactionId!!,
                retrievalReferenceNumber = retrievalReferenceNumber,
                merchantId = merchantId,
                amountRupiah = amountRupiah!!,
                transactionAtEpochMillis = transactionAtEpochMillis!!,
                providerStatus = providerStatus!!
            )
        }

        return QrisStatementCsvParseResult(
            provider = provider,
            contentHash = contentHash,
            validRecords = validRecords,
            invalidRecords = invalidRecords
        )
    }

    /**
     * Parses whole-Rupiah values without floating-point arithmetic.
     *
     * Supports plain digits, Indonesian thousands grouping (1.234 or 1.234.567),
     * English thousands grouping (1,234), and an explicit zero fractional part
     * (1.234,00 or 1,234.00). Fractional Rupiah, signs, malformed grouping and overflow
     * are rejected. Provider adapters remain responsible for confirming the provider's
     * documented amount convention before using this helper.
     */
    fun parseRupiahAmount(rawValue: String): Long? {
        var value = rawValue.trim()
        if (value.isEmpty()) return null

        when {
            value.startsWith("IDR", ignoreCase = true) -> value = value.drop(3)
            value.startsWith("Rp", ignoreCase = true) -> {
                value = value.drop(2)
                if (value.startsWith('.')) value = value.drop(1)
            }
        }

        value = value.filterNot(Char::isWhitespace)
        if (value.isEmpty() || value.any { it !in '0'..'9' && it != '.' && it != ',' }) {
            return null
        }

        val hasDot = '.' in value
        val hasComma = ',' in value

        val integerDigits = when {
            hasDot && hasComma -> {
                val decimalSeparator = if (value.lastIndexOf('.') > value.lastIndexOf(',')) {
                    '.'
                } else {
                    ','
                }
                val decimalIndex = value.lastIndexOf(decimalSeparator)
                val fraction = value.substring(decimalIndex + 1)
                if (fraction != "00") return null

                val integerPart = value.substring(0, decimalIndex)
                val groupingSeparator = if (decimalSeparator == '.') ',' else '.'
                if (!isValidGroupedInteger(integerPart, groupingSeparator)) return null
                integerPart.filter(Char::isDigit)
            }

            hasDot || hasComma -> {
                val separator = if (hasDot) '.' else ','
                val pieces = value.split(separator)
                if (pieces.size == 2 && pieces[1] == "00" && pieces[0].all(Char::isDigit)) {
                    pieces[0]
                } else if (isValidGroupedInteger(value, separator)) {
                    value.filter(Char::isDigit)
                } else {
                    return null
                }
            }

            else -> value
        }

        if (integerDigits.isEmpty() || integerDigits.any { it !in '0'..'9' }) return null
        return integerDigits.toLongOrNull()
    }

    private fun decodeUtf8(contentBytes: ByteArray): String {
        val decoder = StandardCharsets.UTF_8.newDecoder()
            .onMalformedInput(CodingErrorAction.REPORT)
            .onUnmappableCharacter(CodingErrorAction.REPORT)

        val decoded = try {
            decoder.decode(ByteBuffer.wrap(contentBytes)).toString()
        } catch (error: Exception) {
            throw MalformedQrisStatementCsvException(
                "CSV file is not valid UTF-8.",
                error
            )
        }

        return if (decoded.startsWith('\uFEFF')) decoded.drop(1) else decoded
    }

    private fun normalizeHeader(value: String): String =
        Normalizer.normalize(value.removePrefix("\uFEFF").trim(), Normalizer.Form.NFKC)
            .lowercase(Locale.ROOT)
            .filter(Char::isLetterOrDigit)

    private fun validateMapping(
        mapping: QrisStatementCsvHeaderMapping,
        headerCount: Int
    ) {
        val required = listOf(
            mapping.providerTransactionIdColumn,
            mapping.amountColumn,
            mapping.transactionDateTimeColumn,
            mapping.providerStatusColumn
        )
        val allColumns = required + listOfNotNull(
            mapping.retrievalReferenceNumberColumn,
            mapping.merchantIdColumn
        )

        if (required.any { it !in 0 until headerCount } ||
            allColumns.any { it !in 0 until headerCount } ||
            allColumns.distinct().size != allColumns.size
        ) {
            throw UnsupportedQrisStatementCsvFormatException(
                "Provider adapter returned an invalid or ambiguous CSV column mapping."
            )
        }
    }

    private fun cell(row: CsvRow, column: Int): String? =
        row.cells.getOrNull(column)?.trim()

    private fun isValidGroupedInteger(value: String, separator: Char): Boolean {
        val groups = value.split(separator)
        return groups.size > 1 &&
            groups.first().length in 1..3 &&
            groups.first().all(Char::isDigit) &&
            groups.drop(1).all { group ->
                group.length == 3 && group.all(Char::isDigit)
            }
    }

    private fun sha256Hex(bytes: ByteArray): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(bytes)
        val hex = "0123456789abcdef"
        return buildString(digest.size * 2) {
            digest.forEach { byte ->
                val unsigned = byte.toInt() and 0xff
                append(hex[unsigned ushr 4])
                append(hex[unsigned and 0x0f])
            }
        }
    }

    private data class CsvRow(
        val cells: List<String>,
        val startLine: Int
    )

    private enum class CsvState {
        FIELD_START,
        UNQUOTED,
        QUOTED,
        AFTER_QUOTE
    }

    /**
     * Small RFC-4180-style state machine. It preserves commas and line breaks inside quoted
     * cells, supports doubled quote escapes, and rejects quotes in unquoted cells or
     * non-whitespace characters after a closing quote.
     */
    private fun parseCsvRows(text: String): List<CsvRow> {
        if (text.isEmpty()) return emptyList()

        val rows = mutableListOf<CsvRow>()
        val cells = mutableListOf<String>()
        val field = StringBuilder()
        var state = CsvState.FIELD_START
        var line = 1
        var rowStartLine = 1
        var rowTouched = false
        var index = 0

        fun finishField() {
            cells += field.toString()
            field.setLength(0)
            state = CsvState.FIELD_START
        }

        fun finishRow() {
            finishField()
            if (cells.any { it.isNotBlank() }) {
                rows += CsvRow(cells.toList(), rowStartLine)
            }
            cells.clear()
            rowTouched = false
            rowStartLine = line + 1
        }

        while (index < text.length) {
            val character = text[index]
            when (state) {
                CsvState.FIELD_START -> when (character) {
                    ',' -> {
                        rowTouched = true
                        finishField()
                    }
                    '"' -> {
                        rowTouched = true
                        state = CsvState.QUOTED
                    }
                    '\r', '\n' -> {
                        finishRow()
                        if (character == '\r' && text.getOrNull(index + 1) == '\n') {
                            index++
                        }
                        line++
                        rowStartLine = line
                    }
                    else -> {
                        rowTouched = true
                        field.append(character)
                        state = CsvState.UNQUOTED
                    }
                }

                CsvState.UNQUOTED -> when (character) {
                    ',' -> finishField()
                    '"' -> throw MalformedQrisStatementCsvException(
                        "CSV contains a quote inside an unquoted field at line $line."
                    )
                    '\r', '\n' -> {
                        finishRow()
                        if (character == '\r' && text.getOrNull(index + 1) == '\n') {
                            index++
                        }
                        line++
                        rowStartLine = line
                    }
                    else -> field.append(character)
                }

                CsvState.QUOTED -> when (character) {
                    '"' -> {
                        if (text.getOrNull(index + 1) == '"') {
                            field.append('"')
                            index++
                        } else {
                            state = CsvState.AFTER_QUOTE
                        }
                    }
                    '\r' -> {
                        field.append(character)
                        if (text.getOrNull(index + 1) == '\n') {
                            field.append('\n')
                            index++
                        }
                        line++
                    }
                    '\n' -> {
                        field.append(character)
                        line++
                    }
                    else -> field.append(character)
                }

                CsvState.AFTER_QUOTE -> when (character) {
                    ',' -> finishField()
                    '\r', '\n' -> {
                        finishRow()
                        if (character == '\r' && text.getOrNull(index + 1) == '\n') {
                            index++
                        }
                        line++
                        rowStartLine = line
                    }
                    ' ', '\t' -> Unit
                    else -> throw MalformedQrisStatementCsvException(
                        "CSV contains unexpected characters after a quoted field at line $line."
                    )
                }
            }
            index++
        }

        if (state == CsvState.QUOTED) {
            throw MalformedQrisStatementCsvException(
                "CSV contains an unterminated quoted field beginning before line $line."
            )
        }

        if (rowTouched || cells.isNotEmpty() || field.isNotEmpty()) {
            finishRow()
        }

        return rows
    }
}

/**
 * BRI Merchant reports can be downloaded as CSV, but the actual export header/column schema
 * is not documented in the available official material and no sanitized BRI export sample
 * is present in this project. Do not infer mappings from BRIAPI or generic report descriptions.
 *
 * This adapter intentionally fails closed until a real, reviewed BRI CSV sample or a
 * provider-published CSV schema is added with verified field mapping and parsing rules.
 */
object BriQrisStatementCsvAdapter : QrisStatementCsvProviderAdapter {
    override val providerId: String = "BRI"

    override fun mapHeaders(
        normalizedHeaders: List<String>
    ): QrisStatementCsvHeaderMapping {
        throw UnsupportedQrisStatementCsvFormatException(
            "Format CSV BRI Merchant belum didukung: header dan pemetaan kolom ekspor " +
                "belum terdokumentasi dan belum tersedia sampel CSV tersanitasi."
        )
    }

    override fun parseAmountRupiah(rawValue: String): Long? = null

    override fun parseTransactionDateTime(rawValue: String): Long? = null

    override fun parseProviderStatus(rawValue: String): ProviderTransactionStatus? = null
}
