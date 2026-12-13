package id.berkahtigaputeri.basicpos.data.qristransfer

import id.berkahtigaputeri.basicpos.domain.model.PersonalQrisValidationError
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class EmvQrisTransferParserTest {

    @Test
    fun acceptsValidSyntheticDynamicQrisPayloadWithExactAmount() {
        val result = parse(withValidCrc(rawPayload()))

        assertTrue(result.isValid)
        assertEquals(25_000L, result.transferAmount?.rupiah)
        assertTrue(result.errors.isEmpty())
    }

    @Test
    fun crc16CcittFalseMatchesTheStandardCheckVector() {
        assertEquals(
            "29B1",
            EmvQrisTransferParser.crc16CcittFalse("123456789")
        )
    }

    @Test
    fun rejectsMissingCrc() {
        val result = parse(rawPayload())

        assertRejected(result, PersonalQrisValidationError.INVALID_QR_FORMAT)
    }

    @Test
    fun rejectsInvalidCrc() {
        val payload = withValidCrc(rawPayload())
        val alteredLastCharacter = if (payload.last() == '0') '1' else '0'
        val result = parse(payload.dropLast(1) + alteredLastCharacter)

        assertRejected(result, PersonalQrisValidationError.INVALID_QR_FORMAT)
    }

    @Test
    fun rejectsMalformedTlvLengthEvenWhenCrcIsRecalculated() {
        val validRawPayload = rawPayload()
        val validMerchantNameField = tlv("59", SYNTHETIC_MERCHANT_NAME)
        val malformedRawPayload = validRawPayload.replace(
            oldValue = validMerchantNameField,
            newValue = "5999$SYNTHETIC_MERCHANT_NAME"
        )

        val result = parse(withValidCrc(malformedRawPayload))

        assertRejected(result, PersonalQrisValidationError.INVALID_QR_FORMAT)
    }

    @Test
    fun rejectsUnsupportedPayloadFormatIndicator() {
        val result = parse(
            withValidCrc(rawPayload(payloadFormatIndicator = "02"))
        )

        assertRejected(result, PersonalQrisValidationError.INVALID_QR_FORMAT)
    }

    @Test
    fun rejectsStaticQr() {
        val result = parse(withValidCrc(rawPayload(pointOfInitiation = "11")))

        assertRejected(result, PersonalQrisValidationError.INVALID_QR_FORMAT)
    }

    @Test
    fun rejectsMissingAmount() {
        val result = parse(withValidCrc(rawPayload(amount = null)))

        assertRejected(result, PersonalQrisValidationError.TRANSFER_AMOUNT_MISSING)
    }

    @Test
    fun rejectsAmountMismatch() {
        val result = parse(
            payload = withValidCrc(rawPayload(amount = "25000")),
            expectedAmountRupiah = 25_001L
        )

        assertRejected(result, PersonalQrisValidationError.INVALID_TRANSFER_AMOUNT)
    }

    @Test
    fun rejectsUnsupportedCurrency() {
        val result = parse(withValidCrc(rawPayload(currency = "840")))

        assertRejected(result, PersonalQrisValidationError.UNSUPPORTED_CURRENCY)
    }

    @Test
    fun rejectsInvalidCountry() {
        val result = parse(withValidCrc(rawPayload(country = "US")))

        assertRejected(result, PersonalQrisValidationError.INVALID_QR_FORMAT)
    }

    @Test
    fun rejectsIntegerOverflow() {
        val result = parse(
            payload = withValidCrc(rawPayload(amount = "9223372036854775808")),
            expectedAmountRupiah = Long.MAX_VALUE
        )

        assertRejected(result, PersonalQrisValidationError.INVALID_TRANSFER_AMOUNT)
    }

    @Test
    fun rejectsDynamicPayloadWithoutQrisNationalTemplateIdentifier() {
        val result = parse(
            withValidCrc(rawPayload(qrisGlobalUniqueIdentifier = "ID.TEST.ACQUIRER"))
        )

        assertRejected(result, PersonalQrisValidationError.INVALID_QR_FORMAT)
    }

    @Test
    fun rejectsZeroAmountAndFractionalRupiah() {
        val zeroResult = parse(withValidCrc(rawPayload(amount = "0")))
        val fractionalResult = parse(withValidCrc(rawPayload(amount = "25000.50")))

        assertRejected(zeroResult, PersonalQrisValidationError.INVALID_TRANSFER_AMOUNT)
        assertRejected(fractionalResult, PersonalQrisValidationError.INVALID_TRANSFER_AMOUNT)
    }

    @Test
    fun rejectsNonPositiveExpectedPosAmount() {
        val result = parse(
            payload = withValidCrc(rawPayload()),
            expectedAmountRupiah = 0L
        )

        assertRejected(result, PersonalQrisValidationError.INVALID_TRANSFER_AMOUNT)
    }

    private fun parse(
        payload: String,
        expectedAmountRupiah: Long = EXPECTED_AMOUNT_RUPIAH
    ) = EmvQrisTransferParser.parse(payload, expectedAmountRupiah)

    private fun assertRejected(
        result: id.berkahtigaputeri.basicpos.domain.model.PersonalQrisQrValidationResult,
        expectedError: PersonalQrisValidationError
    ) {
        assertFalse(result.isValid)
        assertNull(result.transferAmount)
        assertEquals(listOf(expectedError), result.errors)
    }

    private fun rawPayload(
        payloadFormatIndicator: String = "01",
        pointOfInitiation: String = "12",
        currency: String = "360",
        country: String = "ID",
        amount: String? = EXPECTED_AMOUNT_RUPIAH.toString(),
        qrisGlobalUniqueIdentifier: String = "ID.CO.QRIS.WWW"
    ): String {
        val merchantAccountTemplate = buildString {
            append(tlv("00", qrisGlobalUniqueIdentifier))
            append(tlv("02", "TEST-NMID-01"))
            append(tlv("03", "UMI"))
        }

        return buildString {
            append(tlv("00", payloadFormatIndicator))
            append(tlv("01", pointOfInitiation))
            append(tlv("51", merchantAccountTemplate))
            append(tlv("52", "5411"))
            append(tlv("53", currency))
            amount?.let { append(tlv("54", it)) }
            append(tlv("58", country))
            append(tlv("59", SYNTHETIC_MERCHANT_NAME))
        }
    }

    private fun withValidCrc(rawPayload: String): String {
        // The CRC input includes the CRC tag and length ("6304"), but excludes its value.
        val crcInput = rawPayload + "6304"
        return crcInput + EmvQrisTransferParser.crc16CcittFalse(crcInput)
    }

    private fun tlv(tag: String, value: String): String =
        tag + value.length.toString().padStart(2, '0') + value

    private companion object {
        const val EXPECTED_AMOUNT_RUPIAH = 25_000L
        const val SYNTHETIC_MERCHANT_NAME = "SYNTHETIC MERCHANT"
    }
}
