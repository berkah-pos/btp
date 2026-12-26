package id.berkahtigaputeri.basicpos.data.qristransfer

import id.berkahtigaputeri.basicpos.domain.model.PersonalQrisQrValidationResult
import id.berkahtigaputeri.basicpos.domain.model.PersonalQrisValidationError
import id.berkahtigaputeri.basicpos.domain.model.ValidatedPersonalQrisTransferAmount

/**
 * Validates an EMVCo Merchant-Presented QRIS payload for the experimental personal-transfer flow.
 *
 * This is a structural QRIS validator, not a bank/provider identifier and not a payment confirmation.
 * The supplied payload is processed only in memory. It is neither logged nor returned.
 */
object EmvQrisTransferParser {
    private const val PAYLOAD_FORMAT_INDICATOR = "01"
    private const val DYNAMIC_POINT_OF_INITIATION = "12"
    private const val STATIC_POINT_OF_INITIATION = "11"
    private const val QRIS_MERCHANT_ACCOUNT_TAG = "51"
    private const val QRIS_GLOBAL_UNIQUE_IDENTIFIER = "ID.CO.QRIS.WWW"
    private const val INDONESIAN_RUPIAH_CURRENCY = "360"
    private const val INDONESIA_COUNTRY_CODE = "ID"
    private const val CRC_TAG = "63"

    /**
     * Parses and validates [payload] against [expectedAmountRupiah].
     *
     * A valid result means only that the encoded QRIS request is structurally valid,
     * dynamic, denominated in IDR, and contains the expected amount. It does not prove
     * that a customer has scanned the code, initiated a transfer, or that funds were received.
     */
    fun parse(
        payload: String,
        expectedAmountRupiah: Long
    ): PersonalQrisQrValidationResult {
        if (payload.isEmpty()) {
            return invalid(PersonalQrisValidationError.EMPTY_QR_PAYLOAD)
        }
        if (expectedAmountRupiah <= 0L) {
            return invalid(PersonalQrisValidationError.INVALID_TRANSFER_AMOUNT)
        }
        if (payload.any { it.code !in MIN_PRINTABLE_ASCII..MAX_PRINTABLE_ASCII }) {
            return invalid(PersonalQrisValidationError.INVALID_QR_FORMAT)
        }

        val fields = parseTlv(payload)
            ?: return invalid(PersonalQrisValidationError.INVALID_QR_FORMAT)

        val crcField = fields.lastOrNull()
            ?.takeIf { it.tag == CRC_TAG }
            ?: return invalid(PersonalQrisValidationError.INVALID_QR_FORMAT)

        if (!CRC_VALUE_PATTERN.matches(crcField.value)) {
            return invalid(PersonalQrisValidationError.INVALID_QR_FORMAT)
        }

        // EMVCo CRC coverage includes the complete "6304" field header, but not its value.
        val crcInput = payload.substring(0, crcField.valueStart)
        val calculatedCrc = crc16CcittFalse(crcInput)
        if (!calculatedCrc.equals(crcField.value, ignoreCase = true)) {
            return invalid(PersonalQrisValidationError.INVALID_QR_FORMAT)
        }

        val root = fields.associateBy(TlvField::tag)

        if (root["00"]?.value != PAYLOAD_FORMAT_INDICATOR) {
            return invalid(PersonalQrisValidationError.INVALID_QR_FORMAT)
        }

        when (root["01"]?.value) {
            DYNAMIC_POINT_OF_INITIATION -> Unit
            STATIC_POINT_OF_INITIATION, null -> {
                return invalid(PersonalQrisValidationError.INVALID_QR_FORMAT)
            }
            else -> return invalid(PersonalQrisValidationError.INVALID_QR_FORMAT)
        }

        if (!hasValidMerchantAccountTemplates(fields)) {
            return invalid(PersonalQrisValidationError.INVALID_QR_FORMAT)
        }

        if (root["52"]?.value?.matches(FOUR_DIGIT_PATTERN) != true ||
            root["53"]?.value?.matches(THREE_DIGIT_PATTERN) != true ||
            root["58"]?.value?.length != 2 ||
            root["59"]?.value?.let { it.isNotEmpty() && it.length <= MAX_MERCHANT_NAME_LENGTH } != true
        ) {
            return invalid(PersonalQrisValidationError.INVALID_QR_FORMAT)
        }

        if (root["53"]?.value != INDONESIAN_RUPIAH_CURRENCY) {
            return invalid(PersonalQrisValidationError.UNSUPPORTED_CURRENCY)
        }
        if (root["58"]?.value != INDONESIA_COUNTRY_CODE) {
            return invalid(PersonalQrisValidationError.INVALID_QR_FORMAT)
        }

        val amountField = root["54"]
            ?: return invalid(PersonalQrisValidationError.TRANSFER_AMOUNT_MISSING)

        val amountText = amountField.value
        // IDR has zero minor-unit decimal places. EMVCo permits a trailing decimal mark
        // with no fractional digits (for example, "25000."); fractional Rupiah is rejected.
        if (!IDR_AMOUNT_PATTERN.matches(amountText)) {
            return invalid(PersonalQrisValidationError.INVALID_TRANSFER_AMOUNT)
        }

        val amountRupiah = amountText.removeSuffix(".").toLongOrNull()
            ?: return invalid(PersonalQrisValidationError.INVALID_TRANSFER_AMOUNT)

        // Transaction Amount is at most 13 characters in the EMVCo MPM specification.
        if (amountText.length > MAX_TRANSACTION_AMOUNT_LENGTH || amountRupiah <= 0L) {
            return invalid(PersonalQrisValidationError.INVALID_TRANSFER_AMOUNT)
        }
        if (amountRupiah != expectedAmountRupiah) {
            return invalid(PersonalQrisValidationError.INVALID_TRANSFER_AMOUNT)
        }

        return PersonalQrisQrValidationResult(
            isValid = true,
            transferAmount = ValidatedPersonalQrisTransferAmount(amountRupiah)
        )
    }

    /**
     * Checks the EMV Merchant Account Information templates (IDs 02–51).
     *
     * The QRIS national template is ID 51 and its sub-tag 00 must contain the
     * QRIS globally unique identifier. Other template values are only parsed for
     * structural validity; no account number, issuer, or provider identity is extracted.
     */
    private fun hasValidMerchantAccountTemplates(fields: List<TlvField>): Boolean {
        val merchantAccountFields = fields.filter { field ->
            field.tag.toIntOrNull()?.let { it in MERCHANT_ACCOUNT_TAG_RANGE } == true
        }
        if (merchantAccountFields.isEmpty()) return false

        var hasQrisTemplate = false
        for (merchantAccountField in merchantAccountFields) {
            val nestedFields = parseTlv(merchantAccountField.value) ?: return false
            val globalUniqueIdentifier = nestedFields
                .singleOrNull { it.tag == "00" }
                ?.value
                ?: return false

            if (globalUniqueIdentifier.isBlank()) return false
            if (
                merchantAccountField.tag == QRIS_MERCHANT_ACCOUNT_TAG &&
                globalUniqueIdentifier == QRIS_GLOBAL_UNIQUE_IDENTIFIER
            ) {
                hasQrisTemplate = true
            }
        }
        return hasQrisTemplate
    }

    /**
     * Parses a complete EMV TLV sequence. Lengths count printable ASCII characters,
     * which are also the byte lengths for the accepted payload character set.
     */
    private fun parseTlv(encoded: String): List<TlvField>? {
        val fields = mutableListOf<TlvField>()
        val seenTags = mutableSetOf<String>()
        var cursor = 0

        while (cursor < encoded.length) {
            if (cursor + TLV_HEADER_LENGTH > encoded.length) return null

            val tag = encoded.substring(cursor, cursor + TLV_TAG_LENGTH)
            val lengthText = encoded.substring(
                cursor + TLV_TAG_LENGTH,
                cursor + TLV_HEADER_LENGTH
            )
            if (!TWO_DIGIT_PATTERN.matches(tag) || !TWO_DIGIT_PATTERN.matches(lengthText)) {
                return null
            }
            if (!seenTags.add(tag)) return null

            val valueLength = lengthText.toIntOrNull() ?: return null
            if (valueLength <= 0) return null

            val valueStart = cursor + TLV_HEADER_LENGTH
            val valueEnd = valueStart + valueLength
            if (valueEnd > encoded.length) return null

            fields += TlvField(
                tag = tag,
                value = encoded.substring(valueStart, valueEnd),
                valueStart = valueStart
            )
            cursor = valueEnd
        }

        return fields
    }

    /**
     * CRC-16/CCITT-FALSE: polynomial 0x1021, initial value 0xFFFF,
     * no reflection, and no final XOR.
     *
     * Kept internal so the unit tests can assert the standard "123456789" check vector.
     */
    internal fun crc16CcittFalse(input: String): String {
        var crc = 0xFFFF
        for (character in input) {
            crc = crc xor (character.code shl 8)
            repeat(CRC_BITS_PER_BYTE) {
                crc = if ((crc and CRC_HIGH_BIT_MASK) != 0) {
                    (crc shl 1) xor CRC_POLYNOMIAL
                } else {
                    crc shl 1
                }
                crc = crc and CRC_MASK
            }
        }
        return crc.toString(16).uppercase().padStart(CRC_HEX_LENGTH, '0')
    }

    private fun invalid(error: PersonalQrisValidationError) =
        PersonalQrisQrValidationResult(
            isValid = false,
            errors = listOf(error)
        )

    private data class TlvField(
        val tag: String,
        val value: String,
        val valueStart: Int
    )

    private const val MIN_PRINTABLE_ASCII = 0x20
    private const val MAX_PRINTABLE_ASCII = 0x7E
    private const val TLV_TAG_LENGTH = 2
    private const val TLV_HEADER_LENGTH = 4
    private const val CRC_BITS_PER_BYTE = 8
    private const val CRC_HIGH_BIT_MASK = 0x8000
    private const val CRC_POLYNOMIAL = 0x1021
    private const val CRC_MASK = 0xFFFF
    private const val CRC_HEX_LENGTH = 4
    private const val MAX_MERCHANT_NAME_LENGTH = 25
    private const val MAX_TRANSACTION_AMOUNT_LENGTH = 13
    private val MERCHANT_ACCOUNT_TAG_RANGE = 2..51

    private val TWO_DIGIT_PATTERN = Regex("[0-9]{2}")
    private val THREE_DIGIT_PATTERN = Regex("[0-9]{3}")
    private val FOUR_DIGIT_PATTERN = Regex("[0-9]{4}")
    private val CRC_VALUE_PATTERN = Regex("[0-9A-Fa-f]{4}")
    private val IDR_AMOUNT_PATTERN = Regex("[0-9]+\\.?")
}
