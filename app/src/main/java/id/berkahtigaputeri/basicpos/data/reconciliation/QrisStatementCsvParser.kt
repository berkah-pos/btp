package id.berkahtigaputeri.basicpos.data.reconciliation

import id.berkahtigaputeri.basicpos.domain.model.ProviderTransactionStatus
import java.io.InputStream
import java.nio.ByteBuffer
import java.nio.charset.CodingErrorAction
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.text.Normalizer
import java.text.ParsePosition
import java.text.SimpleDateFormat
import java.util.Locale
import java.util.TimeZone

enum class QrisStatementCsvReportType {
    TRANSACTION,
    SETTLEMENT
}

/**
 * Identifies the columns required to interpret one provider's statement format.
 *
 * Indices refer to the normalized header row selected by the provider adapter. A separate
 * time column is optional; when present, its value is appended to the date column before
 * provider-specific date parsing.
 */
data class QrisStatementCsvHeaderMapping(
    val providerTransactionIdColumn: Int,
    val amountColumn: Int,
    val transactionDateTimeColumn: Int,
    val providerStatusColumn: Int,
    val retrievalReferenceNumberColumn: Int? = null,
    val merchantIdColumn: Int? = null,
    val transactionTimeColumn: Int? = null,
    val paymentMethodColumn: Int? = null,
    val qrisPaymentMethodOnly: Boolean = false,
    val reportType: QrisStatementCsvReportType? = null
)

/**
 * Explicit provider-specific interpretation of a CSV export.
 *
 * Implementations map only known header aliases and parse dates with an explicit timezone.
 * Header rows passed to these methods have already been normalized (lowercase, NFKC,
 * punctuation and whitespace removed).
 */
interface QrisStatementCsvProviderAdapter {
    val providerId: String

    /** Defaults to the first non-empty row; providers may skip known metadata rows. */
    fun findHeaderRow(normalizedRows: List<List<String>>): Int = 0

    @Throws(UnsupportedQrisStatementCsvFormatException::class)
    fun mapHeaders(normalizedHeaders: List<String>): QrisStatementCsvHeaderMapping

    fun parseAmountRupiah(rawValue: String): Long?

    fun parseTransactionDateTime(rawValue: String): Long?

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
    val providerStatus: ProviderTransactionStatus,
    val paymentMethod: String? = null
)

/** A rejected data row. Reasons intentionally do not include source cell contents. */
data class QrisStatementCsvInvalidRecord(
    val rowNumber: Int,
    val reason: String
)

/**
 * Parse output contains validated values, row-level rejection reasons and a digest only.
 * It deliberately has no field capable of retaining the original CSV or a raw row.
 */
data class QrisStatementCsvParseResult(
    val provider: String,
    val contentHash: String,
    val validRecords: List<QrisStatementCsvRecord>,
    val invalidRecords: List<QrisStatementCsvInvalidRecord>,
    val reportType: QrisStatementCsvReportType? = null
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
 * Offline CSV parser for files selected through Android's Storage Access Framework.
 *
 * Pass the InputStream returned by ContentResolver.openInputStream(uri). The caller owns and
 * closes that stream (normally with use { ... }); this parser does not close it. No Android
 * permission, ContentResolver, network client or third-party CSV library is required here.
 *
 * The parser hashes the exact input bytes (including a UTF-8 BOM), decodes strict UTF-8,
 * auto-detects comma or semicolon delimiters, normalizes headers, then delegates column mapping
 * and provider-specific value parsing to the selected adapter. Source content is never persisted.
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
        val rows = parseCsvRows(csvText, detectDelimiter(csvText))
        if (rows.isEmpty()) {
            throw UnsupportedQrisStatementCsvFormatException(
                "CSV file is empty or does not contain a header row."
            )
        }

        val normalizedRows = rows.map { row -> row.cells.map(::normalizeHeader) }
        val headerRowIndex = adapter.findHeaderRow(normalizedRows)
        if (headerRowIndex !in normalizedRows.indices) {
            throw UnsupportedQrisStatementCsvFormatException(
                "Provider adapter could not identify a supported CSV header row."
            )
        }

        val normalizedHeaders = normalizedRows[headerRowIndex]
        if (normalizedHeaders.isEmpty() || normalizedHeaders.all(String::isEmpty)) {
            throw UnsupportedQrisStatementCsvFormatException(
                "CSV file does not contain recognizable column headers."
            )
        }

        val mapping = adapter.mapHeaders(normalizedHeaders)
        validateMapping(mapping, normalizedHeaders.size)

        val validRecords = mutableListOf<QrisStatementCsvRecord>()
        val invalidRecords = mutableListOf<QrisStatementCsvInvalidRecord>()

        rows.drop(headerRowIndex + 1).forEach { row ->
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
            val rawDate = cell(row, mapping.transactionDateTimeColumn)
                ?.takeIf(String::isNotEmpty)
            val rawTime = mapping.transactionTimeColumn
                ?.let { cell(row, it)?.takeIf(String::isNotEmpty) }
            val rawDateTime = when {
                rawDate == null -> null
                rawTime == null -> rawDate
                else -> rawDate + " " + rawTime
            }
            val rawStatus = cell(row, mapping.providerStatusColumn)
                ?.takeIf(String::isNotEmpty)
            val paymentMethod = mapping.paymentMethodColumn
                ?.let { cell(row, it)?.takeIf(String::isNotEmpty) }

            val invalidReason = when {
                providerTransactionId == null ->
                    "ID transaksi atau referensi unik provider wajib diisi."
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
                mapping.paymentMethodColumn != null && paymentMethod == null ->
                    "Metode pembayaran provider wajib diisi."
                mapping.qrisPaymentMethodOnly && !isQrisPaymentMethod(paymentMethod) ->
                    "Baris ini bukan transaksi QRIS."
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
                providerStatus = providerStatus!!,
                paymentMethod = paymentMethod
            )
        }

        return QrisStatementCsvParseResult(
            provider = provider,
            contentHash = contentHash,
            validRecords = validRecords,
            invalidRecords = invalidRecords,
            reportType = mapping.reportType
        )
    }

    /**
     * Parses whole-Rupiah values without floating-point arithmetic.
     *
     * Supports plain digits, Indonesian thousands grouping (1.234), English thousands
     * grouping (1,234), and an explicit zero fractional part (1.234,00 or 1,234.00).
     * Fractional Rupiah, signs, malformed grouping and overflow are rejected. An adapter
     * should use this helper only when it accepts these amount conventions.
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
        val structuralColumns = listOf(
            mapping.amountColumn,
            mapping.transactionDateTimeColumn,
            mapping.providerStatusColumn
        ) + listOfNotNull(
            mapping.merchantIdColumn,
            mapping.transactionTimeColumn,
            mapping.paymentMethodColumn
        )

        val allColumns = listOf(mapping.providerTransactionIdColumn) +
            listOfNotNull(mapping.retrievalReferenceNumberColumn) + structuralColumns

        val duplicateColumnsAreAllowedOnlyForIdAndRrn =
            mapping.providerTransactionIdColumn == mapping.retrievalReferenceNumberColumn ||
                allColumns.distinct().size == allColumns.size

        if (allColumns.any { it !in 0 until headerCount } ||
            structuralColumns.distinct().size != structuralColumns.size ||
            mapping.providerTransactionIdColumn in structuralColumns ||
            mapping.retrievalReferenceNumberColumn?.let { it in structuralColumns } == true ||
            !duplicateColumnsAreAllowedOnlyForIdAndRrn
        ) {
            throw UnsupportedQrisStatementCsvFormatException(
                "Provider adapter returned an invalid or ambiguous CSV column mapping."
            )
        }
    }

    private fun cell(row: CsvRow, column: Int): String? =
        row.cells.getOrNull(column)?.trim()

    private fun isQrisPaymentMethod(value: String?): Boolean =
        value?.let { normalizeHeader(it).startsWith("qris") } == true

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

    /**
     * Chooses the delimiter with the highest number of unquoted separators in one logical row.
     * Looking at a row maximum instead of total file counts prevents large text values in
     * descriptions from outvoting the actual header delimiter.
     */
    private fun detectDelimiter(text: String): Char {
        var inQuotes = false
        var commaCount = 0
        var semicolonCount = 0
        var maxCommaCount = 0
        var maxSemicolonCount = 0
        var index = 0
        var completedRows = 0

        while (index < text.length && completedRows < 12) {
            when (val character = text[index]) {
                '"' -> {
                    if (inQuotes && text.getOrNull(index + 1) == '"') {
                        index++
                    } else {
                        inQuotes = !inQuotes
                    }
                }

                ',' -> if (!inQuotes) commaCount++
                ';' -> if (!inQuotes) semicolonCount++
                '\r', '\n' -> if (!inQuotes) {
                    maxCommaCount = maxOf(maxCommaCount, commaCount)
                    maxSemicolonCount = maxOf(maxSemicolonCount, semicolonCount)
                    commaCount = 0
                    semicolonCount = 0
                    completedRows++
                    if (character == '\r' && text.getOrNull(index + 1) == '\n') {
                        index++
                    }
                }
            }
            index++
        }

        maxCommaCount = maxOf(maxCommaCount, commaCount)
        maxSemicolonCount = maxOf(maxSemicolonCount, semicolonCount)
        return if (maxSemicolonCount > maxCommaCount) ';' else ','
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

    /** RFC-4180-style state machine with configurable comma/semicolon field delimiters. */
    private fun parseCsvRows(text: String, delimiter: Char): List<CsvRow> {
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
                    delimiter -> {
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
                    delimiter -> finishField()
                    '"' -> throw MalformedQrisStatementCsvException(
                        "CSV contains a quote inside an unquoted field at line " + line + "."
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
                    delimiter -> finishField()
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
                        "CSV contains unexpected characters after a quoted field at line " +
                            line + "."
                    )
                }
            }
            index++
        }

        if (state == CsvState.QUOTED) {
            throw MalformedQrisStatementCsvException(
                "CSV contains an unterminated quoted field beginning before line " + line + "."
            )
        }

        if (rowTouched || cells.isNotEmpty() || field.isNotEmpty()) {
            finishRow()
        }

        return rows
    }
}

/**
 * BRImerchant report adapter.
 *
 * BRI's public material describes transaction and settlement report functionality, but does
 * not publish a formal CSV column specification. The aliases below are therefore explicit
 * compatibility candidates supplied for sample-free import, not a guarantee that every BRI
 * channel/export uses these labels. Unknown layouts fail closed.
 *
 * Only per-transaction identifiers are accepted. MID, TID and Batch No are never promoted
 * to transaction identifiers. The parser imports gross transaction value, not MDR or net
 * settlement amount, so it cannot accidentally reconcile a transaction against a payout.
 */
object BriQrisStatementCsvAdapter : QrisStatementCsvProviderAdapter {
    override val providerId: String = "BRI"

    private val transactionIdAliases = listOf(
        "transactionid",
        "idtransaksi",
        "notransaksi",
        "transactionno",
        "notransaction",
        "orderno",
        "noorder"
    )

    private val rrnAliases = listOf(
        "rrn",
        "retrievalreferencenumber"
    )

    private val referenceAliases = listOf(
        "noreferensi",
        "referenceno",
        "approvalcode",
        "traceno",
        "invoiceno"
    )

    private val grossAmountAliases = listOf(
        "grossamount",
        "nominaltransaksi",
        "nominalkotor",
        "transactionamount",
        "amount",
        "nominal",
        "total"
    )

    private val combinedDateTimeAliases = listOf(
        "tanggalwaktu",
        "tanggaldanwaktu",
        "transactiondatetime",
        "transactiontimestamp",
        "timestamp",
        "datetime"
    )

    private val dateAliases = listOf(
        "tanggaltransaksi",
        "tgltransaksi",
        "transactiondate",
        "tanggalsettlement",
        "tglsettlement",
        "settlementdate",
        "postingdate",
        "tanggal",
        "tgl",
        "date"
    )

    private val timeAliases = listOf(
        "waktutransaksi",
        "transactiontime",
        "jam",
        "waktu",
        "time"
    )

    private val transactionStatusAliases = listOf(
        "statustransaksi",
        "transactionstatus",
        "status"
    )

    private val settlementStatusAliases = listOf(
        "statussettlement",
        "settlementstatus",
        "status"
    )

    override fun findHeaderRow(normalizedRows: List<List<String>>): Int =
        normalizedRows.indices
            .take(4)
            .firstOrNull { isRecognizableHeader(normalizedRows[it]) }
            ?: throw UnsupportedQrisStatementCsvFormatException(
                "Header CSV BRI Merchant tidak ditemukan pada empat baris non-kosong pertama."
            )

    override fun mapHeaders(
        normalizedHeaders: List<String>
    ): QrisStatementCsvHeaderMapping {
        val reportType = detectReportType(normalizedHeaders)
        val transactionIdColumn = findColumn(normalizedHeaders, transactionIdAliases)
            ?: findColumn(normalizedHeaders, referenceAliases)
            ?: findColumn(normalizedHeaders, rrnAliases)
            ?: throw unsupported(
                "kolom ID transaksi, RRN, atau referensi transaksi tidak ditemukan"
            )

        val rrnColumn = findColumn(normalizedHeaders, rrnAliases)
        val amountColumn = findColumn(normalizedHeaders, grossAmountAliases)
            ?: throw unsupported(
                "kolom nominal kotor/transaksi tidak ditemukan; nominal bersih tidak dapat dipakai"
            )

        val combinedDateTimeColumn = findColumn(normalizedHeaders, combinedDateTimeAliases)
        val dateColumn = combinedDateTimeColumn
            ?: findColumn(normalizedHeaders, dateAliases)
            ?: throw unsupported("kolom tanggal transaksi/settlement tidak ditemukan")
        val timeColumn = if (combinedDateTimeColumn == null) {
            findColumn(normalizedHeaders, timeAliases)
        } else {
            null
        }

        val statusAliases = if (reportType == QrisStatementCsvReportType.SETTLEMENT) {
            settlementStatusAliases
        } else {
            transactionStatusAliases
        }
        val statusColumn = findColumn(normalizedHeaders, statusAliases)
            ?: throw unsupported("kolom status transaksi/settlement tidak ditemukan")

        val merchantIdColumn = findColumn(
            normalizedHeaders,
            listOf("mid", "merchantid", "tid", "terminalid")
        )
        val paymentMethodColumn = findColumn(
            normalizedHeaders,
            listOf("metodepembayaran", "jenispembayaran", "paymentmethod", "paymenttype", "channel", "tipekartu")
        )

        return QrisStatementCsvHeaderMapping(
            providerTransactionIdColumn = transactionIdColumn,
            retrievalReferenceNumberColumn = rrnColumn,
            merchantIdColumn = merchantIdColumn,
            amountColumn = amountColumn,
            transactionDateTimeColumn = dateColumn,
            providerStatusColumn = statusColumn,
            transactionTimeColumn = timeColumn,
            paymentMethodColumn = paymentMethodColumn,
            qrisPaymentMethodOnly = paymentMethodColumn != null,
            reportType = reportType
        )
    }

    override fun parseAmountRupiah(rawValue: String): Long? =
        QrisStatementCsvParser.parseRupiahAmount(rawValue)

    override fun parseTransactionDateTime(rawValue: String): Long? =
        parseBriDateTime(rawValue)

    override fun parseProviderStatus(rawValue: String): ProviderTransactionStatus? =
        when (rawValue.trim().uppercase(Locale.ROOT)) {
            "BERHASIL", "SUKSES", "SUCCESS", "SETTLED", "PAID" ->
                ProviderTransactionStatus.SUCCESS
            "GAGAL", "FAILED", "VOID", "REFUND", "EXPIRED" ->
                ProviderTransactionStatus.FAILED
            "PENDING", "PROSES", "PROCESSING" ->
                ProviderTransactionStatus.PENDING
            "REVERSED", "REVERSAL" ->
                ProviderTransactionStatus.REVERSED
            else -> null
        }

    private fun isRecognizableHeader(headers: List<String>): Boolean {
        val hasIdentifier = findColumn(headers, transactionIdAliases) != null ||
            findColumn(headers, referenceAliases) != null ||
            findColumn(headers, rrnAliases) != null
        val hasGrossAmount = findColumn(headers, grossAmountAliases) != null
        val hasDate = findColumn(headers, combinedDateTimeAliases) != null ||
            findColumn(headers, dateAliases) != null
        val hasStatus = findColumn(headers, transactionStatusAliases) != null ||
            findColumn(headers, settlementStatusAliases) != null

        return hasIdentifier && hasGrossAmount && hasDate && hasStatus
    }

    private fun detectReportType(headers: List<String>): QrisStatementCsvReportType {
        val settlementMarkers = setOf(
            "mdr",
            "netamount",
            "nominalbersih",
            "tanggalsettlement",
            "settlementdate",
            "settlementamount",
            "statussettlement",
            "settlementstatus"
        )
        return if (headers.any { it in settlementMarkers }) {
            QrisStatementCsvReportType.SETTLEMENT
        } else {
            QrisStatementCsvReportType.TRANSACTION
        }
    }

    private fun findColumn(
        headers: List<String>,
        aliases: List<String>
    ): Int? {
        aliases.forEach { alias ->
            val index = headers.indexOf(alias)
            if (index >= 0) return index
        }
        return null
    }

    private fun parseBriDateTime(rawValue: String): Long? {
        var value = rawValue.trim()
        if (value.isEmpty()) return null

        listOf(" WIB", " WITA", " WIT").forEach { suffix ->
            if (value.endsWith(suffix, ignoreCase = true)) {
                value = value.dropLast(suffix.length).trimEnd()
                return@forEach
            }
        }

        val formats = listOf(
            "dd/MM/yyyy HH:mm:ss",
            "yyyy-MM-dd HH:mm:ss",
            "dd/MM/yyyy HH:mm",
            "yyyy-MM-dd HH:mm",
            "dd/MM/yyyy",
            "yyyy-MM-dd",
            "yyyy-MM-dd'T'HH:mm:ssXXX",
            "yyyy-MM-dd'T'HH:mm:ssX"
        )

        formats.forEach { pattern ->
            val formatter = SimpleDateFormat(pattern, Locale.ROOT).apply {
                isLenient = false
                timeZone = TimeZone.getTimeZone("Asia/Jakarta")
            }
            val position = ParsePosition(0)
            val parsed = formatter.parse(value, position)
            if (parsed != null && position.index == value.length) {
                return parsed.time
            }
        }
        return null
    }

    private fun unsupported(detail: String) =
        UnsupportedQrisStatementCsvFormatException(
            "Format CSV BRI Merchant belum didukung: " + detail + "."
        )
}
