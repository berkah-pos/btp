package id.berkahtigaputeri.basicpos.data.reconciliation

import id.berkahtigaputeri.basicpos.domain.model.ProviderTransactionStatus
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.time.Instant
import java.time.format.DateTimeParseException
import java.util.Locale
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class QrisStatementCsvParserTest {
    @Test
    fun parsesUtf8BomQuotedCommasAndEscapedQuotesAndHashesOriginalBytes() {
        val csv = "\uFEFFTransaction ID,RRN,Merchant ID,Amount,Transaction Date Time,Status,Description\r\n" +
            "\"TX,001\",RRN-01,MID-01,\"Rp 12.345\",2026-12-09T03:15:00Z,SUCCESS,\"Paid, \"\"confirmed\"\"\"\r\n"
        val bytes = csv.toByteArray(StandardCharsets.UTF_8)

        val result = QrisStatementCsvParser.parse(bytes, TestAdapter)

        assertEquals("TEST", result.provider)
        assertEquals(1, result.validRecords.size)
        assertTrue(result.invalidRecords.isEmpty())
        val record = result.validRecords.single()
        assertEquals(2, record.rowNumber)
        assertEquals("TX,001", record.providerTransactionId)
        assertEquals("RRN-01", record.retrievalReferenceNumber)
        assertEquals("MID-01", record.merchantId)
        assertEquals(12_345L, record.amountRupiah)
        assertEquals(Instant.parse("2026-12-09T03:15:00Z").toEpochMilli(), record.transactionAtEpochMillis)
        assertEquals(ProviderTransactionStatus.SUCCESS, record.providerStatus)
        assertEquals(sha256(bytes), result.contentHash)
        assertEquals(1, result.totalRecords)
    }

    @Test
    fun separatesMalformedTransactionsFromValidTransactions() {
        val csv = listOf(
            "Transaction ID,RRN,Merchant ID,Amount,Transaction Date Time,Status",
            "TX-OK,RRN-OK,MID-01,10000,2026-12-09T03:15:00Z,SUCCESS",
            ",RRN-EMPTY,MID-01,10000,2026-12-09T03:15:00Z,SUCCESS",
            "TX-AMOUNT,RRN-02,MID-01,ten,2026-12-09T03:15:00Z,SUCCESS",
            "TX-DATE,RRN-03,MID-01,10000,not-a-date,SUCCESS",
            "TX-STATUS,RRN-04,MID-01,10000,2026-12-09T03:15:00Z,"
        ).joinToString("\n")

        val result = QrisStatementCsvParser.parse(
            csv.toByteArray(StandardCharsets.UTF_8),
            TestAdapter
        )

        assertEquals(1, result.validRecords.size)
        assertEquals(4, result.invalidRecords.size)
        assertEquals(listOf(3, 4, 5, 6), result.invalidRecords.map { it.rowNumber })
        assertEquals(5, result.totalRecords)
    }

    @Test
    fun supportsEmbeddedNewLinesInsideQuotedCellsWithoutBreakingFollowingRows() {
        val csv = "Transaction ID,RRN,Merchant ID,Amount,Transaction Date Time,Status,Description\n" +
            "TX-1,RRN-1,MID-1,10000,2026-12-09T03:15:00Z,SUCCESS,\"first line\nsecond line\"\n" +
            "TX-2,RRN-2,MID-1,20000,2026-12-09T03:16:00Z,FAILED,\"one line\""

        val result = QrisStatementCsvParser.parse(
            csv.toByteArray(StandardCharsets.UTF_8),
            TestAdapter
        )

        assertEquals(2, result.validRecords.size)
        assertEquals(2, result.validRecords[0].rowNumber)
        assertEquals(4, result.validRecords[1].rowNumber)
        assertTrue(result.invalidRecords.isEmpty())
    }

    @Test
    fun rejectsMalformedCsvQuoting() {
        val csv = "Transaction ID,RRN,Merchant ID,Amount,Transaction Date Time,Status\n" +
            "TX-1,RRN-1,MID-1,10000,2026-12-09T03:15:00Z,SUCCESS\"unterminated"

        assertThrows(MalformedQrisStatementCsvException::class.java) {
            QrisStatementCsvParser.parse(
                csv.toByteArray(StandardCharsets.UTF_8),
                TestAdapter
            )
        }
    }

    @Test
    fun rejectsInvalidUtf8RatherThanSilentlyReplacingBytes() {
        val bytes = byteArrayOf(
            'T'.code.toByte(),
            'X'.code.toByte(),
            ','.code.toByte(),
            0xC3.toByte(),
            0x28.toByte()
        )

        assertThrows(MalformedQrisStatementCsvException::class.java) {
            QrisStatementCsvParser.parse(bytes, TestAdapter)
        }
    }

    @Test
    fun rejectsBriUntilActualExportHeadersOrSanitizedSampleAreAvailable() {
        val csv = "Transaction ID,Amount,Date,Status\nTX-1,10000,2026-12-09,SUCCESS"

        val error = assertThrows(UnsupportedQrisStatementCsvFormatException::class.java) {
            QrisStatementCsvParser.parse(
                csv.toByteArray(StandardCharsets.UTF_8),
                BriQrisStatementCsvAdapter
            )
        }

        assertTrue(error.message.orEmpty().contains("belum didukung"))
    }

    @Test
    fun parsesWholeRupiahWithoutFloatingPointOrGuessingFractionalValues() {
        assertEquals(12_345L, QrisStatementCsvParser.parseRupiahAmount("Rp 12.345"))
        assertEquals(1_234_567L, QrisStatementCsvParser.parseRupiahAmount("1.234.567"))
        assertEquals(12_345L, QrisStatementCsvParser.parseRupiahAmount("12.345,00"))
        assertEquals(12_345L, QrisStatementCsvParser.parseRupiahAmount("12,345.00"))
        assertEquals(12_345L, QrisStatementCsvParser.parseRupiahAmount("IDR 12345"))
        assertEquals(0L, QrisStatementCsvParser.parseRupiahAmount("0"))
        assertNull(QrisStatementCsvParser.parseRupiahAmount("10,50"))
        assertNull(QrisStatementCsvParser.parseRupiahAmount("1.23.45"))
        assertNull(QrisStatementCsvParser.parseRupiahAmount("-1000"))
        assertNull(QrisStatementCsvParser.parseRupiahAmount("999999999999999999999999999"))
    }

    @Test
    fun rejectsRowsWithAnUnexpectedColumnCount() {
        val csv = "Transaction ID,RRN,Merchant ID,Amount,Transaction Date Time,Status\n" +
            "TX-1,RRN-1,MID-1,10000,2026-12-09T03:15:00Z,SUCCESS,EXTRA"

        val result = QrisStatementCsvParser.parse(
            csv.toByteArray(StandardCharsets.UTF_8),
            TestAdapter
        )

        assertTrue(result.validRecords.isEmpty())
        assertEquals(1, result.invalidRecords.size)
        assertTrue(result.invalidRecords.single().reason.contains("Jumlah kolom"))
    }

    private fun sha256(bytes: ByteArray): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(bytes)
        val hex = "0123456789abcdef"
        return buildString(digest.size * 2) {
            digest.forEach { byte ->
                val value = byte.toInt() and 0xff
                append(hex[value ushr 4])
                append(hex[value and 0x0f])
            }
        }
    }

    private object TestAdapter : QrisStatementCsvProviderAdapter {
        override val providerId: String = " test "

        override fun mapHeaders(
            normalizedHeaders: List<String>
        ): QrisStatementCsvHeaderMapping {
            fun index(name: String): Int =
                normalizedHeaders.indexOf(name).takeIf { it >= 0 }
                    ?: throw UnsupportedQrisStatementCsvFormatException(
                        "Test CSV is missing a required column."
                    )

            return QrisStatementCsvHeaderMapping(
                providerTransactionIdColumn = index("transactionid"),
                retrievalReferenceNumberColumn = index("rrn"),
                merchantIdColumn = index("merchantid"),
                amountColumn = index("amount"),
                transactionDateTimeColumn = index("transactiondatetime"),
                providerStatusColumn = index("status")
            )
        }

        override fun parseAmountRupiah(rawValue: String): Long? =
            QrisStatementCsvParser.parseRupiahAmount(rawValue)

        override fun parseTransactionDateTime(rawValue: String): Long? =
            try {
                Instant.parse(rawValue).toEpochMilli()
            } catch (_: DateTimeParseException) {
                null
            }

        override fun parseProviderStatus(rawValue: String): ProviderTransactionStatus? =
            when (rawValue.trim().uppercase(Locale.ROOT)) {
                "SUCCESS" -> ProviderTransactionStatus.SUCCESS
                "FAILED" -> ProviderTransactionStatus.FAILED
                "REVERSED" -> ProviderTransactionStatus.REVERSED
                "UNKNOWN" -> ProviderTransactionStatus.UNKNOWN
                else -> null
            }
    }
}
