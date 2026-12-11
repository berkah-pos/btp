package id.berkahtigaputeri.basicpos.data.reconciliation

import id.berkahtigaputeri.basicpos.domain.model.QrisMerchantInformation
import id.berkahtigaputeri.basicpos.domain.model.QrisProviderTransaction
import id.berkahtigaputeri.basicpos.domain.model.QrisProviderTransactionStatus
import id.berkahtigaputeri.basicpos.domain.model.QrisStatementBatch
import id.berkahtigaputeri.basicpos.domain.model.QrisStatementEntry
import id.berkahtigaputeri.basicpos.domain.model.QrisStatementImportIssue
import id.berkahtigaputeri.basicpos.domain.model.QrisStatementImportResult
import id.berkahtigaputeri.basicpos.domain.model.QrisStatementSourceType
import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.CodingErrorAction
import java.security.MessageDigest
import java.text.ParsePosition
import java.text.SimpleDateFormat
import java.util.Locale
import java.util.TimeZone

/**
 * Logical columns understood by a provider's QRIS transaction-statement adapter.
 *
 * The CSV tokenizer does not know provider column names. Adapters map their own header
 * aliases to these stable fields so additional providers can be added without changing
 * tokenization or row validation.
 */
enum class QrisStatementCsvColumn {
    TRANSACTION_REFERENCE,
    RRN,
    MERCHANT_ID,
    MERCHANT_NAME,
    AMOUNT,
    CURRENCY,
    TRANSACTION_TIMESTAMP,
    STATUS,
    ROW_TYPE,
    REVERSAL_FLAG
}

/** Provider-specific header and value normalization used by [QrisStatementCsvParser]. */
interface QrisStatementCsvProviderAdapter {
    val providerName: String
    val headerAliases: Map<QrisStatementCsvColumn, Set<String>>

    fun normalizeStatus(value: String): QrisProviderTransactionStatus
    fun normalizeCurrency(value: String): String?
    fun parseAmountRupiah(value: String): Long?
    fun parseTransactionTimestamp(value: String): Long?
    fun isTransactionLevelRow(value: String): Boolean
    fun normalizeReversalFlag(value: String): Boolean?
}

/**
 * Provisional BRI QRIS CSV adapter.
 *
 * Header aliases are parser configuration, not an official BRI CSV schema. The current parser
 * tests use synthetic CSV strings generated in test code; no real BRImerchant export has been
 * used to validate compatibility. Do not describe a merchant report format as supported until
 * an actual, redacted export has been checked against these aliases and value normalizers.
 *
 * Header matching is name-based only; unrecognized or ambiguous required columns are never
 * inferred from their position.
 */
object BriQrisStatementAdapter : QrisStatementCsvProviderAdapter {
    override val providerName: String = "BRI"

    val BRI_HEADER_ALIASES: Map<QrisStatementCsvColumn, Set<String>> = mapOf(
        QrisStatementCsvColumn.TRANSACTION_REFERENCE to setOf(
            "transaction reference",
            "provider transaction reference",
            "reference number",
            "reference no",
            "ref no",
            "reference",
            "transaction id",
            "id transaksi",
            "nomor referensi",
            "no referensi"
        ),
        QrisStatementCsvColumn.RRN to setOf(
            "rrn",
            "retrieval reference number",
            "retrieval reference",
            "nomor rrn"
        ),
        QrisStatementCsvColumn.MERCHANT_ID to setOf(
            "merchant id",
            "merchant id mid",
            "mid",
            "merchant code",
            "id merchant",
            "kode merchant"
        ),
        QrisStatementCsvColumn.MERCHANT_NAME to setOf(
            "merchant name",
            "merchant",
            "nama merchant",
            "nama pedagang"
        ),
        QrisStatementCsvColumn.AMOUNT to setOf(
            "amount",
            "transaction amount",
            "trx amount",
            "nominal",
            "jumlah",
            "jumlah transaksi",
            "nilai transaksi"
        ),
        QrisStatementCsvColumn.CURRENCY to setOf(
            "currency",
            "currency code",
            "mata uang",
            "kode mata uang"
        ),
        QrisStatementCsvColumn.TRANSACTION_TIMESTAMP to setOf(
            "transaction date time",
            "transaction datetime",
            "transaction timestamp",
            "date time",
            "datetime",
            "tanggal waktu",
            "waktu transaksi",
            "tanggal transaksi"
        ),
        QrisStatementCsvColumn.STATUS to setOf(
            "status",
            "transaction status",
            "payment status",
            "status transaksi",
            "status pembayaran"
        ),
        QrisStatementCsvColumn.ROW_TYPE to setOf(
            "transaction type",
            "record type",
            "row type",
            "jenis transaksi",
            "tipe transaksi",
            "jenis record"
        ),
        QrisStatementCsvColumn.REVERSAL_FLAG to setOf(
            "reversal",
            "is reversal",
            "reversal flag",
            "is reversed",
            "flag reversal",
            "indikasi reversal"
        )
    )

    override val headerAliases: Map<QrisStatementCsvColumn, Set<String>>
        get() = BRI_HEADER_ALIASES

    override fun normalizeStatus(value: String): QrisProviderTransactionStatus =
        when (normalizeQrisCsvToken(value)) {
            "SUCCESS",
            "SUCCESSFUL",
            "SUCCEEDED",
            "PAID",
            "COMPLETED",
            "SETTLED",
            "BERHASIL",
            "SUKSES" -> QrisProviderTransactionStatus.SUCCESS

            "FAILED",
            "FAIL",
            "FAILURE",
            "UNSUCCESSFUL",
            "DECLINED",
            "REJECTED",
            "DITOLAK",
            "GAGAL" -> QrisProviderTransactionStatus.FAILED

            "REVERSED",
            "REVERSAL",
            "REVERSEDTRANSACTION",
            "TRANSACTIONREVERSED" -> QrisProviderTransactionStatus.REVERSED

            else -> QrisProviderTransactionStatus.UNKNOWN
        }

    override fun normalizeCurrency(value: String): String? =
        when (normalizeQrisCsvToken(value)) {
            "IDR",
            "RP",
            "RUPIAH",
            "INDONESIANRUPIAH" -> "IDR"

            else -> null
        }

    /**
     * Parses whole-Rupiah values without floating point.
     *
     * A plain integer is preferred. One separator (dot or comma) is accepted only when it
     * forms complete three-digit grouping throughout. Decimal fractions, mixed separators,
     * malformed grouping, signs, and other symbols are rejected.
     */
    override fun parseAmountRupiah(value: String): Long? {
        var normalized = value.trim()
        if (normalized.isEmpty()) return null

        normalized = normalized.replace(Regex("(?i)^rp\\s*"), "")
        normalized = normalized.replace(Regex("(?i)^idr\\s*"), "")
        normalized = normalized.replace(Regex("(?i)\\s*(idr|rp)$"), "")
        normalized = normalized.trim()

        if (normalized.isEmpty() || normalized.any { it.isWhitespace() }) return null
        if (!normalized.matches(Regex("[0-9]+([.,][0-9]+)*"))) return null
        if (normalized.contains('.') && normalized.contains(',')) return null

        if (!normalized.contains('.') && !normalized.contains(',')) {
            return normalized.toLongOrNull()
        }

        val separator = if (normalized.contains('.')) '.' else ','
        val groups = normalized.split(separator)
        if (groups.size < 2) return null
        if (groups.first().length !in 1..3 || groups.first().any { !it.isDigit() }) return null
        if (groups.drop(1).any { group -> group.length != 3 || group.any { !it.isDigit() } }) {
            return null
        }
        return groups.joinToString(separator = "").toLongOrNull()
    }

    override fun parseTransactionTimestamp(value: String): Long? {
        val normalized = value.trim()
        if (normalized.isEmpty()) return null

        val patterns = listOf(
            "yyyy-MM-dd'T'HH:mm:ss.SSSXXX",
            "yyyy-MM-dd'T'HH:mm:ssXXX",
            "yyyy-MM-dd'T'HH:mm:ss.SSS",
            "yyyy-MM-dd'T'HH:mm:ss",
            "yyyy-MM-dd HH:mm:ss",
            "dd/MM/yyyy HH:mm:ss",
            "dd-MM-yyyy HH:mm:ss",
            "yyyy/MM/dd HH:mm:ss",
            "dd MMM yyyy HH:mm:ss"
        )

        patterns.forEach { pattern ->
            val formatter = SimpleDateFormat(pattern, Locale.forLanguageTag("id-ID")).apply {
                isLenient = false
                timeZone = TimeZone.getDefault()
            }
            val position = ParsePosition(0)
            val parsed = formatter.parse(normalized, position)
            if (parsed != null && position.index == normalized.length) {
                return parsed.time.takeIf { it > 0L }
            }
        }
        return null
    }

    override fun isTransactionLevelRow(value: String): Boolean =
        when (normalizeQrisCsvToken(value)) {
            "TRANSACTION",
            "TRANSAKSI",
            "QRIS",
            "QRISTRANSACTION",
            "QRISTRANSAKSI",
            "PAYMENT",
            "PEMBAYARAN",
            "QRISPAYMENT",
            "TRANSAKSIQRIS" -> true

            else -> false
        }

    override fun normalizeReversalFlag(value: String): Boolean? =
        when (normalizeQrisCsvToken(value)) {
            "" -> false
            "TRUE", "YES", "Y", "1", "REVERSED", "REVERSAL" -> true
            "FALSE", "NO", "N", "0", "TIDAK" -> false
            else -> null
        }
}

/** One valid CSV row, including merchant name which is not part of the persisted entry model. */
data class QrisStatementCsvValidRow(
    val rowNumber: Int,
    val entry: QrisStatementEntry,
    val providerTransaction: QrisProviderTransaction
)

/** Parser result; unsupported headers are distinct from malformed CSV and row-level issues. */
sealed interface QrisStatementCsvParseResult {
    data class Parsed(
        val importResult: QrisStatementImportResult,
        val validRows: List<QrisStatementCsvValidRow>,
        val detectedHeaders: List<String>
    ) : QrisStatementCsvParseResult

    data class UnsupportedFormat(
        val provider: String,
        val fileName: String?,
        val contentHash: String,
        val detectedHeaders: List<String>,
        val reason: String
    ) : QrisStatementCsvParseResult

    data class InvalidFile(
        val provider: String,
        val fileName: String?,
        val contentHash: String,
        val reason: String
    ) : QrisStatementCsvParseResult
}

/**
 * Pure Kotlin CSV parser for offline QRIS statement imports.
 *
 * Supply original bytes obtained by the caller (for example, through Android's Storage
 * Access Framework). This class neither reads a URI nor stores the source bytes.
 */
class QrisStatementCsvParser(
    private val adapter: QrisStatementCsvProviderAdapter = BriQrisStatementAdapter
) {
    fun parse(
        content: ByteArray,
        fileName: String? = null,
        importedAtEpochMillis: Long = System.currentTimeMillis(),
        importedByLabel: String? = null
    ): QrisStatementCsvParseResult {
        require(importedAtEpochMillis > 0L) { "Statement import timestamp is invalid." }

        val contentHash = sha256(content)
        val normalizedFileName = fileName?.trim()?.takeIf(String::isNotEmpty)
        val provider = adapter.providerName.trim().uppercase(Locale.ROOT)
        require(provider.isNotEmpty()) { "Statement provider is required." }
        if (content.size > MAX_FILE_BYTES) {
            return QrisStatementCsvParseResult.InvalidFile(
                provider = provider,
                fileName = normalizedFileName,
                contentHash = contentHash,
                reason = "CSV file exceeds the 10 MB size limit."
            )
        }

        val decoded = try {
            decodeUtf8(content)
        } catch (_: CharacterCodingException) {
            return QrisStatementCsvParseResult.InvalidFile(
                provider = provider,
                fileName = normalizedFileName,
                contentHash = contentHash,
                reason = "CSV file is not valid UTF-8."
            )
        }

        val records = try {
            parseCsvRecords(decoded)
        } catch (error: IllegalArgumentException) {
            return QrisStatementCsvParseResult.InvalidFile(
                provider = provider,
                fileName = normalizedFileName,
                contentHash = contentHash,
                reason = error.message ?: "CSV file is malformed."
            )
        }

        val headerIndex = records.indexOfFirst { record -> record.any(String::isNotBlank) }
        if (headerIndex < 0) {
            return QrisStatementCsvParseResult.UnsupportedFormat(
                provider = provider,
                fileName = normalizedFileName,
                contentHash = contentHash,
                detectedHeaders = emptyList(),
                reason = "CSV file is empty and does not contain a header row."
            )
        }

        val detectedHeaders = records[headerIndex].map(String::trim)
        val columnResolution = resolveColumns(detectedHeaders, adapter.headerAliases)
        if (columnResolution.error != null) {
            return QrisStatementCsvParseResult.UnsupportedFormat(
                provider = provider,
                fileName = normalizedFileName,
                contentHash = contentHash,
                detectedHeaders = detectedHeaders,
                reason = columnResolution.error
            )
        }

        val columns = columnResolution.indices
        val dataRecords = records.drop(headerIndex + 1)
            .mapIndexedNotNull { offset, row ->
                if (row.all(String::isBlank)) null else (headerIndex + 2 + offset) to row
            }

        val validEntries = mutableListOf<QrisStatementEntry>()
        val validRows = mutableListOf<QrisStatementCsvValidRow>()
        val invalidIssues = mutableListOf<QrisStatementImportIssue>()
        val duplicateIssues = mutableListOf<QrisStatementImportIssue>()
        val seenReferences = mutableSetOf<Pair<String, String>>()

        dataRecords.forEach { (rowNumber, row) ->
            fun value(column: QrisStatementCsvColumn): String? =
                columns[column]?.let { index -> row.getOrNull(index)?.trim() }

            if (row.size != detectedHeaders.size) {
                invalidIssues += QrisStatementImportIssue(
                    rowNumber = rowNumber,
                    reason = "Row has ${row.size} fields; expected ${detectedHeaders.size}."
                )
                return@forEach
            }

            val reference = value(QrisStatementCsvColumn.TRANSACTION_REFERENCE)
                ?.takeIf(String::isNotBlank)
            val rawAmount = value(QrisStatementCsvColumn.AMOUNT).orEmpty()
            val rawCurrency = value(QrisStatementCsvColumn.CURRENCY).orEmpty()
            val rawTimestamp = value(QrisStatementCsvColumn.TRANSACTION_TIMESTAMP).orEmpty()
            val rawStatus = value(QrisStatementCsvColumn.STATUS).orEmpty()
            val rawRowType = value(QrisStatementCsvColumn.ROW_TYPE)
            val rawReversalFlag = value(QrisStatementCsvColumn.REVERSAL_FLAG)

            val status = adapter.normalizeStatus(rawStatus)
            val currency = adapter.normalizeCurrency(rawCurrency)
            val amount = adapter.parseAmountRupiah(rawAmount)
            val timestamp = adapter.parseTransactionTimestamp(rawTimestamp)
            val reversalFlag = if (rawReversalFlag == null) {
                false
            } else {
                adapter.normalizeReversalFlag(rawReversalFlag)
            }

            val referenceMarker = normalizeQrisCsvToken(reference.orEmpty())
            val invalidReason = when {
                reference == null ->
                    "Provider transaction reference is required."
                referenceMarker in NON_TRANSACTION_REFERENCE_MARKERS ->
                    "Settlement totals and summary rows are not transaction-level records."
                rawRowType != null && !adapter.isTransactionLevelRow(rawRowType) ->
                    "Row is not a transaction-level QRIS record."
                reversalFlag == null ->
                    "Reversal indicator is not recognized."
                status == QrisProviderTransactionStatus.UNKNOWN ->
                    "Provider transaction status is not recognized."
                status == QrisProviderTransactionStatus.REVERSED || reversalFlag ->
                    "Reversal rows cannot be imported for reconciliation."
                amount == null || amount <= 0L ->
                    "Transaction amount is invalid; enter a positive whole-Rupiah amount."
                currency == null ->
                    "Transaction currency is missing or unsupported; only IDR is supported."
                timestamp == null ->
                    "Transaction timestamp is missing or invalid."
                else -> null
            }

            if (invalidReason != null) {
                invalidIssues += QrisStatementImportIssue(
                    rowNumber = rowNumber,
                    providerTransactionReference = reference,
                    reason = invalidReason
                )
                return@forEach
            }

            val merchantId = value(QrisStatementCsvColumn.MERCHANT_ID)
                ?.takeIf(String::isNotBlank)
            val merchantName = value(QrisStatementCsvColumn.MERCHANT_NAME)
                ?.takeIf(String::isNotBlank)
            val rrn = value(QrisStatementCsvColumn.RRN)?.takeIf(String::isNotBlank)
            val acceptedReference = requireNotNull(reference)
            val duplicateKey = (merchantId.orEmpty()) to acceptedReference
            if (!seenReferences.add(duplicateKey)) {
                duplicateIssues += QrisStatementImportIssue(
                    rowNumber = rowNumber,
                    providerTransactionReference = acceptedReference,
                    reason = "Provider transaction reference is duplicated within this statement batch and merchant."
                )
                return@forEach
            }

            val acceptedAmount = requireNotNull(amount)
            val acceptedCurrency = requireNotNull(currency)
            val acceptedTimestamp = requireNotNull(timestamp)
            val merchantInformation = QrisMerchantInformation(
                merchantId = merchantId,
                merchantName = merchantName
            )
            val providerTransaction = QrisProviderTransaction(
                providerTransactionReference = acceptedReference,
                status = status,
                amountRupiah = acceptedAmount,
                currency = acceptedCurrency,
                transactionAtEpochMillis = acceptedTimestamp,
                merchantInformation = merchantInformation
            )
            val entry = QrisStatementEntry(
                batchId = 0L,
                provider = provider,
                providerTransactionReference = acceptedReference,
                rrn = rrn,
                merchantId = merchantId,
                amountRupiah = acceptedAmount,
                currency = acceptedCurrency,
                providerTransactionDateEpochMillis = acceptedTimestamp,
                providerTransactionStatus = status,
                originalProviderStatusText = rawStatus.takeIf(String::isNotBlank)
            )

            validEntries += entry
            validRows += QrisStatementCsvValidRow(
                rowNumber = rowNumber,
                entry = entry,
                providerTransaction = providerTransaction
            )
        }

        val batch = QrisStatementBatch(
            provider = provider,
            sourceType = QrisStatementSourceType.CSV,
            fileName = normalizedFileName,
            contentHash = contentHash,
            importedAtEpochMillis = importedAtEpochMillis,
            importedByLabel = importedByLabel?.trim()?.takeIf(String::isNotEmpty),
            totalEntries = dataRecords.size,
            validEntries = validEntries.size,
            invalidEntries = invalidIssues.size + duplicateIssues.size
        )
        return QrisStatementCsvParseResult.Parsed(
            importResult = QrisStatementImportResult(
                batch = batch,
                validEntries = validEntries,
                invalidEntries = invalidIssues,
                duplicateEntries = duplicateIssues
            ),
            validRows = validRows,
            detectedHeaders = detectedHeaders
        )
    }

    private data class ColumnResolution(
        val indices: Map<QrisStatementCsvColumn, Int>,
        val error: String? = null
    )

    private fun resolveColumns(
        headers: List<String>,
        aliases: Map<QrisStatementCsvColumn, Set<String>>
    ): ColumnResolution {
        val normalizedAliases = aliases.mapValues { (_, values) -> values.map(::normalizeHeader).toSet() }
        val resolved = mutableMapOf<QrisStatementCsvColumn, Int>()

        QrisStatementCsvColumn.entries.forEach { column ->
            val acceptedAliases = normalizedAliases[column].orEmpty()
            val matches = headers.indices.filter { index ->
                normalizeHeader(headers[index]) in acceptedAliases
            }
            if (matches.size > 1) {
                return ColumnResolution(
                    indices = emptyMap(),
                    error = "Header set is ambiguous: multiple columns map to $column."
                )
            }
            matches.singleOrNull()?.let { resolved[column] = it }
        }

        val required = setOf(
            QrisStatementCsvColumn.TRANSACTION_REFERENCE,
            QrisStatementCsvColumn.AMOUNT,
            QrisStatementCsvColumn.CURRENCY,
            QrisStatementCsvColumn.TRANSACTION_TIMESTAMP,
            QrisStatementCsvColumn.STATUS
        )
        val missing = required - resolved.keys
        if (missing.isNotEmpty()) {
            return ColumnResolution(
                indices = emptyMap(),
                error = "Unsupported ${adapter.providerName} CSV format. Missing recognized columns: ${missing.joinToString()}."
            )
        }
        return ColumnResolution(resolved)
    }

    private fun decodeUtf8(content: ByteArray): String {
        val decoded = Charsets.UTF_8.newDecoder()
            .onMalformedInput(CodingErrorAction.REPORT)
            .onUnmappableCharacter(CodingErrorAction.REPORT)
            .decode(ByteBuffer.wrap(content))
            .toString()
        return decoded.removePrefix("\uFEFF")
    }

    /**
     * RFC-4180-style comma tokenizer supporting quoted commas, escaped double quotes,
     * embedded CR/LF inside quoted values, CRLF/LF record boundaries, and empty fields.
     */
    private fun parseCsvRecords(content: String): List<List<String>> {
        val records = mutableListOf<List<String>>()
        val row = mutableListOf<String>()
        val field = StringBuilder()
        var inQuotes = false
        var afterClosingQuote = false
        var index = 0

        fun finishField() {
            row += field.toString()
            field.setLength(0)
            afterClosingQuote = false
        }

        fun finishRecord() {
            finishField()
            records += row.toList()
            row.clear()
        }

        while (index < content.length) {
            val character = content[index]
            if (inQuotes) {
                if (character == '"') {
                    if (index + 1 < content.length && content[index + 1] == '"') {
                        field.append('"')
                        index += 1
                    } else {
                        inQuotes = false
                        afterClosingQuote = true
                    }
                } else {
                    field.append(character)
                }
            } else if (afterClosingQuote) {
                when {
                    character == ',' -> finishField()
                    character == '\r' || character == '\n' -> {
                        finishRecord()
                        if (character == '\r' && index + 1 < content.length && content[index + 1] == '\n') {
                            index += 1
                        }
                    }
                    character == ' ' || character == '\t' -> Unit
                    else -> throw IllegalArgumentException(
                        "CSV contains characters after a closing quote."
                    )
                }
            } else {
                when (character) {
                    '"' -> {
                        if (field.isNotEmpty()) {
                            throw IllegalArgumentException("CSV quote appears inside an unquoted field.")
                        }
                        inQuotes = true
                    }
                    ',' -> finishField()
                    '\r', '\n' -> {
                        finishRecord()
                        if (character == '\r' && index + 1 < content.length && content[index + 1] == '\n') {
                            index += 1
                        }
                    }
                    else -> field.append(character)
                }
            }
            index += 1
        }

        if (inQuotes) {
            throw IllegalArgumentException("CSV contains an unterminated quoted field.")
        }
        if (field.isNotEmpty() || row.isNotEmpty() || afterClosingQuote) {
            finishRecord()
        }
        return records
    }

    private fun sha256(content: ByteArray): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(content)
        val hex = "0123456789abcdef"
        return buildString(digest.size * 2) {
            digest.forEach { byte ->
                val value = byte.toInt() and 0xff
                append(hex[value ushr 4])
                append(hex[value and 0x0f])
            }
        }
    }

    private fun normalizeHeader(value: String): String =
        normalizeQrisCsvToken(value.removePrefix("\uFEFF"))

    companion object {
        const val MAX_FILE_BYTES = 10 * 1024 * 1024
    }
}

private fun normalizeQrisCsvToken(value: String): String =
    value.trim()
        .uppercase(Locale.ROOT)
        .filter(Char::isLetterOrDigit)

private val NON_TRANSACTION_REFERENCE_MARKERS = setOf(
    "TOTAL",
    "GRANDTOTAL",
    "SUBTOTAL",
    "SETTLEMENT",
    "SETTLEMENTTOTAL",
    "SUMMARY",
    "OPENINGBALANCE",
    "CLOSINGBALANCE",
    "SALDOAWAL",
    "SALDOAKHIR",
    "TOTALTRANSAKSI"
)
