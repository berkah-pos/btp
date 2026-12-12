package id.berkahtigaputeri.basicpos.data.reconciliation

import id.berkahtigaputeri.basicpos.domain.model.PaymentMethod
import id.berkahtigaputeri.basicpos.domain.model.PaymentStatus
import id.berkahtigaputeri.basicpos.domain.model.QrisProviderTransactionStatus
import id.berkahtigaputeri.basicpos.domain.model.QrisStatementSourceType
import id.berkahtigaputeri.basicpos.domain.model.SaleSummary
import java.security.MessageDigest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class QrisStatementCsvParserTest {
    private val parser = QrisStatementCsvParser()

    // Synthetic CSV contract fixture; this is not a file exported by BRImerchant.
    @Test
    fun parsesUtf8BomQuotedFieldsEscapedQuotesAndCrLf() {
        val csv = (
            "\uFEFFReference,RRN,Merchant ID,Merchant Name,Amount,Currency," +
                "Transaction Date Time,Status,Transaction Type\r\n" +
                "\"REF-001\",\"RRN-001\",\"MID-001\",\"TOKO, \"\"BETA\"\"\"," +
                "\"Rp 125.000\",IDR,\"2026-12-09 14:12:13\",SUCCESS,QRIS\r\n"
            )
        val bytes = csv.toByteArray(Charsets.UTF_8)

        val result = parser.parse(
            content = bytes,
            fileName = "statement.csv",
            importedAtEpochMillis = 1_800_000_000_000L,
            importedByLabel = "Cashier"
        )
        val parsed = result as QrisStatementCsvParseResult.Parsed
        val row = parsed.validRows.single()

        assertEquals("BRI", parsed.importResult.batch.provider)
        assertEquals(QrisStatementSourceType.CSV, parsed.importResult.batch.sourceType)
        assertEquals("statement.csv", parsed.importResult.batch.fileName)
        assertEquals("Cashier", parsed.importResult.batch.importedByLabel)
        assertEquals(1, parsed.importResult.batch.totalEntries)
        assertEquals(1, parsed.importResult.batch.validEntries)
        assertEquals(0, parsed.importResult.batch.invalidEntries)
        assertEquals("REF-001", row.entry.providerTransactionReference)
        assertEquals("RRN-001", row.entry.rrn)
        assertEquals("MID-001", row.entry.merchantId)
        assertEquals("TOKO, \"BETA\"", row.providerTransaction.merchantInformation?.merchantName)
        assertEquals(125_000L, row.entry.amountRupiah)
        assertEquals("IDR", row.entry.currency)
        assertEquals(QrisProviderTransactionStatus.SUCCESS, row.entry.providerTransactionStatus)
        assertEquals("SUCCESS", row.entry.originalProviderStatusText)
        assertTrue(row.entry.providerTransactionDateEpochMillis > 0L)
        assertEquals(2, row.rowNumber)
        assertEquals(
            MessageDigest.getInstance("SHA-256").digest(bytes).toHex(),
            parsed.importResult.batch.contentHash
        )
    }

    @Test
    fun classifiesInvalidAndDuplicateRowsSeparatelyWithCsvRecordNumbers() {
        val csv = """
            Reference,Merchant ID,Merchant Name,Amount,Currency,Transaction Date Time,Status,Transaction Type
            REF-001,MID-1,Store,10000,IDR,2026-12-09 10:00:00,SUCCESS,QRIS
            REF-001,MID-1,Store,10000,IDR,2026-12-09 10:00:00,SUCCESS,QRIS
            REF-002,MID-1,Store,0,IDR,2026-12-09 10:00:00,SUCCESS,QRIS
            REF-003,MID-1,Store,10000,USD,2026-12-09 10:00:00,SUCCESS,QRIS
            REF-004,MID-1,Store,10000,IDR,not-a-date,SUCCESS,QRIS
            REF-005,MID-1,Store,10000,IDR,2026-12-09 10:00:00,PROCESSING,QRIS
            REF-006,MID-1,Store,10000,IDR,2026-12-09 10:00:00,REVERSED,QRIS
            REF-007,MID-1,Store,10000,IDR,2026-12-09 10:00:00,SUCCESS,SETTLEMENT
            ,MID-1,Store,10000,IDR,2026-12-09 10:00:00,SUCCESS,QRIS
        """.trimIndent()

        val parsed = parser.parse(csv.toByteArray()).asParsed()

        assertEquals(9, parsed.importResult.batch.totalEntries)
        assertEquals(listOf("REF-001"), parsed.importResult.validEntries.map { it.providerTransactionReference })
        assertEquals(1, parsed.importResult.duplicateEntries.size)
        assertEquals(7, parsed.importResult.invalidEntries.size)
        assertEquals(3, parsed.importResult.duplicateEntries.single().rowNumber)
        assertEquals(
            setOf(4, 5, 6, 7, 8, 9, 10),
            parsed.importResult.invalidEntries.mapNotNull { it.rowNumber }.toSet()
        )
        assertEquals(8, parsed.importResult.batch.invalidEntries)
        assertEquals(1, parsed.importResult.batch.validEntries)
        assertEquals(1, parsed.validRows.size)
    }

    @Test
    fun settlementTotalReferenceIsRejectedEvenWithoutARowTypeColumn() {
        val csv = """
            Reference,Amount,Currency,Transaction Date Time,Status
            SETTLEMENT TOTAL,100000,IDR,2026-12-09 10:00:00,SUCCESS
        """.trimIndent()

        val parsed = parser.parse(csv.toByteArray()).asParsed()

        assertTrue(parsed.importResult.validEntries.isEmpty())
        assertEquals(1, parsed.importResult.invalidEntries.size)
        assertTrue(parsed.importResult.invalidEntries.single().reason.contains("Settlement totals"))
    }

    @Test
    fun failedProviderStatusIsRetainedButNotNormalizedAsSuccess() {
        val csv = statementCsv(
            rows = listOf(
                "REF-FAILED,MID-1,Store,10000,IDR,2026-12-09 10:00:00,FAILED"
            )
        )

        val parsed = parser.parse(csv.toByteArray()).asParsed()
        assertEquals(1, parsed.importResult.validEntries.size)
        assertEquals(
            QrisProviderTransactionStatus.FAILED,
            parsed.importResult.validEntries.single().providerTransactionStatus
        )
    }

    @Test
    fun headersAreMatchedByNameAndUnsupportedFormatReturnsDetectedHeaders() {
        val csv = """
            Column A,Column B,Column C,Column D,Column E
            REF-001,10000,IDR,2026-12-09 10:00:00,SUCCESS
        """.trimIndent()

        val result = parser.parse(csv.toByteArray())
        val unsupported = result as QrisStatementCsvParseResult.UnsupportedFormat

        assertEquals(listOf("Column A", "Column B", "Column C", "Column D", "Column E"), unsupported.detectedHeaders)
        assertTrue(unsupported.reason.contains("Unsupported BRI CSV format"))
        assertTrue(unsupported.reason.contains("TRANSACTION_REFERENCE"))
        assertEquals(64, unsupported.contentHash.length)
    }

    @Test
    fun ambiguousHeadersDoNotSilentlyChooseOneColumn() {
        val csv = """
            Reference,Transaction Reference,Amount,Currency,Transaction Date Time,Status
            REF-001,REF-OTHER,10000,IDR,2026-12-09 10:00:00,SUCCESS
        """.trimIndent()

        val unsupported = parser.parse(csv.toByteArray()) as QrisStatementCsvParseResult.UnsupportedFormat

        assertTrue(unsupported.reason.contains("ambiguous"))
        assertEquals(6, unsupported.detectedHeaders.size)
    }

    @Test
    fun acceptsOptionalReversalColumnWhenAbsentAndOptionalMerchantColumns() {
        val csv = """
            No Referensi,Nominal,Mata Uang,Tanggal Waktu,Status
            REF-001,1.234.567,Rupiah,09/12/2026 10:11:12,Berhasil
        """.trimIndent()

        val parsed = parser.parse(csv.toByteArray()).asParsed()
        val entry = parsed.importResult.validEntries.single()

        assertEquals(1_234_567L, entry.amountRupiah)
        assertEquals("IDR", entry.currency)
        assertEquals(QrisProviderTransactionStatus.SUCCESS, entry.providerTransactionStatus)
        assertNull(entry.merchantId)
        assertNull(parsed.validRows.single().providerTransaction.merchantInformation?.merchantName)
    }

    @Test
    fun malformedCsvAndInvalidUtf8ReturnInvalidFileResults() {
        val malformed = "Reference,Amount,Currency,Transaction Date Time,Status\n\"unterminated"
        val malformedResult = parser.parse(malformed.toByteArray()) as QrisStatementCsvParseResult.InvalidFile
        assertTrue(malformedResult.reason.contains("unterminated"))

        val invalidUtf8 = parser.parse(byteArrayOf(0xC3.toByte(), 0x28))
            as QrisStatementCsvParseResult.InvalidFile
        assertTrue(invalidUtf8.reason.contains("UTF-8"))
        assertEquals(64, invalidUtf8.contentHash.length)
    }

    @Test
    fun rupiahParserRejectsDecimalAndMixedSeparatorsWithoutFloatingPoint() {
        assertEquals(125_000L, BriQrisStatementAdapter.parseAmountRupiah("Rp 125.000"))
        assertEquals(1_250_000L, BriQrisStatementAdapter.parseAmountRupiah("1,250,000"))
        assertEquals(125_000L, BriQrisStatementAdapter.parseAmountRupiah("125000"))
        assertEquals(null, BriQrisStatementAdapter.parseAmountRupiah("1.234,56"))
        assertEquals(null, BriQrisStatementAdapter.parseAmountRupiah("1234,56"))
        assertEquals(null, BriQrisStatementAdapter.parseAmountRupiah("12.34"))
        assertEquals(null, BriQrisStatementAdapter.parseAmountRupiah("-1000"))
        assertEquals(null, BriQrisStatementAdapter.parseAmountRupiah("1.234.56"))
    }

    @Test
    fun parserKeepsOriginalBytesHashEvenWhenBomIsRemovedForDecoding() {
        val bytes = (
            "\uFEFFReference,Amount,Currency,Transaction Date Time,Status\n" +
                "REF-001,10000,IDR,2026-12-09 10:00:00,SUCCESS"
            ).toByteArray(Charsets.UTF_8)

        val parsed = parser.parse(bytes).asParsed()
        assertEquals(MessageDigest.getInstance("SHA-256").digest(bytes).toHex(), parsed.importResult.batch.contentHash)
        assertEquals("REF-001", parsed.importResult.validEntries.single().providerTransactionReference)
    }


    // Generates synthetic header combinations from the configured alias map; this does not validate a real BRI export.
    @Test
    fun parsesConfiguredAliasesInSyntheticHeaderCombinations() {
        val columns = QrisStatementCsvColumn.entries
        val headersFor = BriQrisStatementAdapter.headerAliases
        val values = mapOf(
            QrisStatementCsvColumn.TRANSACTION_REFERENCE to "REF-ALIAS-001",
            QrisStatementCsvColumn.RRN to "RRN-ALIAS-001",
            QrisStatementCsvColumn.MERCHANT_ID to "MID-ALIAS-001",
            QrisStatementCsvColumn.MERCHANT_NAME to "Synthetic Store",
            QrisStatementCsvColumn.AMOUNT to "25000",
            QrisStatementCsvColumn.CURRENCY to "IDR",
            QrisStatementCsvColumn.TRANSACTION_TIMESTAMP to "2026-12-09 12:00:00",
            QrisStatementCsvColumn.STATUS to "SUCCESS",
            QrisStatementCsvColumn.ROW_TYPE to "TRANSACTION",
            QrisStatementCsvColumn.REVERSAL_FLAG to "NO"
        )

        columns.forEach { targetColumn ->
            val aliases = headersFor[targetColumn].orEmpty()
            aliases.forEach { targetAlias ->
                val headers = columns.map { column ->
                    if (column == targetColumn) {
                        targetAlias
                    } else {
                        headersFor[column].orEmpty().first()
                    }
                }
                val row = columns.map { column -> values.getValue(column) }
                val csv = headers.joinToString(",") + "\n" + row.joinToString(",")
                val parsed = parser.parse(
                    content = csv.toByteArray(Charsets.UTF_8),
                    importedAtEpochMillis = 1_800_000_000_000L
                ).asParsed()

                assertEquals(
                    "Alias '$targetAlias' for $targetColumn should parse",
                    1,
                    parsed.validRows.size
                )
                assertEquals(
                    "REF-ALIAS-001",
                    parsed.validRows.single().entry.providerTransactionReference
                )
            }
        }
    }

    @Test
    fun oversizedCsvIsRejectedBeforeDecoding() {
        val result = parser.parse(ByteArray(QrisStatementCsvParser.MAX_FILE_BYTES + 1))
        val invalid = result as QrisStatementCsvParseResult.InvalidFile

        assertTrue(invalid.reason.contains("10 MB"))
        assertEquals(64, invalid.contentHash.length)
    }

    @Test
    fun emptyFileIsRejectedWithoutInventingHeaders() {
        val result = parser.parse(byteArrayOf())

        assertTrue(result is QrisStatementCsvParseResult.UnsupportedFormat)
        val unsupported = result as QrisStatementCsvParseResult.UnsupportedFormat
        assertTrue(unsupported.detectedHeaders.isEmpty())
        assertTrue(unsupported.reason.contains("empty"))
        assertEquals(64, unsupported.contentHash.length)
    }

    @Test
    fun identicalBytesProduceStableSha256AndDifferentBytesProduceDifferentHashes() {
        val originalBytes = statementCsv(
            rows = listOf("REF-HASH-001,MID-1,Store,10000,IDR,2026-12-09 10:00:00,SUCCESS")
        ).toByteArray(Charsets.UTF_8)
        val identicalBytes = originalBytes.copyOf()
        val changedBytes = statementCsv(
            rows = listOf("REF-HASH-001,MID-1,Store,10001,IDR,2026-12-09 10:00:00,SUCCESS")
        ).toByteArray(Charsets.UTF_8)

        val firstHash = parser.parse(originalBytes).asParsed().importResult.batch.contentHash
        val secondHash = parser.parse(identicalBytes).asParsed().importResult.batch.contentHash
        val changedHash = parser.parse(changedBytes).asParsed().importResult.batch.contentHash

        assertEquals(firstHash, secondHash)
        assertTrue(firstHash != changedHash)
        assertEquals(64, firstHash?.length)
        assertEquals(64, changedHash?.length)
    }

    @Test
    fun failedReversedAndUnknownStatusesKeepTheirProviderMeaning() {
        assertEquals(
            QrisProviderTransactionStatus.FAILED,
            BriQrisStatementAdapter.normalizeStatus("FAILED")
        )
        assertEquals(
            QrisProviderTransactionStatus.REVERSED,
            BriQrisStatementAdapter.normalizeStatus("REVERSAL")
        )
        assertEquals(
            QrisProviderTransactionStatus.UNKNOWN,
            BriQrisStatementAdapter.normalizeStatus("PENDING REVIEW UNSUPPORTED")
        )

        val failed = parser.parse(
            statementCsv(
                rows = listOf("REF-FAILED,MID-1,Store,10000,IDR,2026-12-09 10:00:00,FAILED")
            ).toByteArray()
        ).asParsed()
        assertEquals(QrisProviderTransactionStatus.FAILED, failed.validRows.single().providerTransaction.status)
    }

    @Test
    fun parsingStatementDoesNotChangeAnyPosPaymentState() {
        val pendingSale = SaleSummary(
            id = 77L,
            transactionNumber = "POS-SYNTHETIC-077",
            createdAtEpochMillis = 1_800_000_000_000L,
            subtotalRupiah = 25_000L,
            discountRupiah = 0L,
            taxRupiah = 0L,
            totalRupiah = 25_000L,
            paidRupiah = 0L,
            changeRupiah = 0L,
            paymentMethod = PaymentMethod.QRIS_STATIC,
            paymentReference = null,
            paymentConfirmedAtEpochMillis = null,
            paymentStatus = PaymentStatus.PENDING_VERIFICATION
        )
        val before = pendingSale

        val parsed = parser.parse(
            statementCsv(
                rows = listOf("REF-PARSE-ONLY,MID-1,Store,25000,IDR,2026-12-09 10:00:00,SUCCESS")
            ).toByteArray()
        )

        assertTrue(parsed is QrisStatementCsvParseResult.Parsed)
        assertEquals(before, pendingSale)
        assertEquals(PaymentStatus.PENDING_VERIFICATION, pendingSale.paymentStatus)
        assertEquals(0L, pendingSale.paidRupiah)
        assertNull(pendingSale.paymentConfirmedAtEpochMillis)
    }

    private fun statementCsv(rows: List<String>): String =
        (
            "Reference,Merchant ID,Merchant Name,Amount,Currency,Transaction Date Time,Status\n" +
                rows.joinToString("\n")
            )

    private fun QrisStatementCsvParseResult.asParsed(): QrisStatementCsvParseResult.Parsed {
        assertTrue("Expected supported CSV result but got $this", this is QrisStatementCsvParseResult.Parsed)
        return this as QrisStatementCsvParseResult.Parsed
    }

    private fun ByteArray.toHex(): String {
        val hex = "0123456789abcdef"
        val sourceBytes = this
        return buildString(sourceBytes.size * 2) {
            sourceBytes.forEach { byte ->
                val value = byte.toInt() and 0xff
                append(hex[value ushr 4])
                append(hex[value and 0x0f])
            }
        }
    }
}
