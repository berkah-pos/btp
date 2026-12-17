package id.berkahtigaputeri.basicpos.data.licensing

import id.berkahtigaputeri.basicpos.domain.licensing.CanonicalPayloadResult
import id.berkahtigaputeri.basicpos.domain.licensing.CanonicalLicensePayload
import id.berkahtigaputeri.basicpos.domain.licensing.LicenseAccessDeniedException
import id.berkahtigaputeri.basicpos.domain.licensing.LicenseActivationOutcome
import id.berkahtigaputeri.basicpos.domain.licensing.LicenseActivationResult
import id.berkahtigaputeri.basicpos.domain.licensing.LicenseClockStatus
import id.berkahtigaputeri.basicpos.domain.licensing.LicenseEntitlement
import id.berkahtigaputeri.basicpos.domain.licensing.LicenseFeature
import id.berkahtigaputeri.basicpos.domain.licensing.LicenseFeatureGate
import id.berkahtigaputeri.basicpos.domain.licensing.LicensePayload
import id.berkahtigaputeri.basicpos.domain.licensing.LicenseRepository
import id.berkahtigaputeri.basicpos.domain.licensing.LicenseStatus
import id.berkahtigaputeri.basicpos.domain.licensing.LicenseUtcDate
import id.berkahtigaputeri.basicpos.domain.licensing.LicenseValidationResult
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

class LicenseManager(
    private val hwidProvider: HwidProvider,
    private val signatureVerifier: Ed25519LicenseSignatureVerifier,
    private val persistence: LicensePersistence,
    private val clockStore: LicenseClockStore,
    private val nowProvider: () -> Long = { System.currentTimeMillis() }
) : LicenseRepository {
    private val mutableEntitlement = MutableStateFlow(
        LicenseEntitlement(
            status = LicenseStatus.NOT_ACTIVATED,
            message = "BERKAH POS belum diaktivasi."
        )
    )

    override val entitlement: StateFlow<LicenseEntitlement> =
        mutableEntitlement.asStateFlow()

    override suspend fun refresh(): LicenseEntitlement {
        val saved = try {
            persistence.readLicenseContent()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            return update(
                LicenseEntitlement(
                    LicenseStatus.CLOCK_STATE_UNAVAILABLE,
                    message = error.message ?: "Penyimpanan lisensi lokal tidak dapat dibaca."
                )
            )
        }
        if (saved.isNullOrEmpty()) {
            return update(
                LicenseEntitlement(
                    LicenseStatus.NOT_ACTIVATED,
                    message = "BERKAH POS belum diaktivasi."
                )
            )
        }
        val validation = validateContent(saved)
        return update(validation.toEntitlement())
    }

    override suspend fun activate(licenseContent: String): LicenseActivationResult {
        val previousContent = try {
            persistence.readLicenseContent()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            val current = update(
                LicenseEntitlement(
                    LicenseStatus.CLOCK_STATE_UNAVAILABLE,
                    message = error.message ?: "Penyimpanan lisensi lokal tidak dapat dibaca."
                )
            )
            return LicenseActivationResult(
                LicenseActivationOutcome.REJECTED,
                current,
                current.message
            )
        }

        val candidate = validateContent(licenseContent)
        if (
            !candidate.valid ||
            candidate.status != LicenseStatus.ACTIVE &&
            candidate.status != LicenseStatus.TRIAL_ACTIVE
        ) {
            val current = if (!previousContent.isNullOrEmpty()) {
                validateContent(previousContent).toEntitlement()
            } else {
                mutableEntitlement.value
            }
            update(current)
            return LicenseActivationResult(
                LicenseActivationOutcome.REJECTED,
                current,
                candidate.message
            )
        }

        val existingValidation = if (!previousContent.isNullOrEmpty()) {
            validateContent(previousContent)
        } else null

        val existingPayload = existingValidation?.payload
        val newPayload = candidate.payload
        if (
            existingValidation?.valid == true &&
            existingValidation.status in setOf(LicenseStatus.ACTIVE, LicenseStatus.TRIAL_ACTIVE) &&
            existingPayload != null &&
            newPayload != null &&
            existingPayload.exp >= newPayload.exp
        ) {
            val existingEntitlement = existingValidation.toEntitlement()
            update(existingEntitlement)
            return LicenseActivationResult(
                LicenseActivationOutcome.EXISTING_ENTITLEMENT_PRESERVED,
                existingEntitlement,
                "Lisensi yang tersimpan memiliki masa aktif yang sama atau lebih panjang; lisensi tersebut dipertahankan."
            )
        }

        return try {
            persistence.writeLicenseContent(licenseContent)
            val newEntitlement = candidate.toEntitlement()
            update(newEntitlement)
            LicenseActivationResult(
                LicenseActivationOutcome.ACTIVATED,
                newEntitlement,
                "Lisensi BERKAH POS COMPLETE berhasil diaktifkan."
            )
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            val current = if (!previousContent.isNullOrEmpty()) {
                validateContent(previousContent).toEntitlement()
            } else {
                mutableEntitlement.value
            }
            update(current)
            LicenseActivationResult(
                LicenseActivationOutcome.REJECTED,
                current,
                error.message ?: "Lisensi tidak dapat disimpan."
            )
        }
    }

    override suspend fun requireAccess(feature: LicenseFeature) {
        val current = refresh()
        if (!LicenseFeatureGate.isAllowed(current.status, feature)) {
            throw LicenseAccessDeniedException(LicenseFeatureGate.denialMessage(current.status))
        }
    }

    suspend fun validateContent(content: String): LicenseValidationResult {
        val parsedFile = when (val parsed = LicenseFileParser.parse(content)) {
            is LicenseFileParseResult.Valid -> parsed.file
            is LicenseFileParseResult.Invalid ->
                return invalid(LicenseStatus.INVALID_PAYLOAD, parsed.message)
        }

        // Verify the exact signed bytes before parsing or trusting any payload field.
        val signatureResult = signatureVerifier.verify(
            parsedFile.payloadBytes,
            parsedFile.signatureBytes
        )
        when (signatureResult.status) {
            LicenseSignatureStatus.VALID -> Unit
            LicenseSignatureStatus.PUBLIC_KEY_NOT_CONFIGURED ->
                return invalid(LicenseStatus.PUBLIC_KEY_NOT_CONFIGURED, signatureResult.message)
            LicenseSignatureStatus.UNSUPPORTED_PUBLIC_KEY ->
                return invalid(LicenseStatus.PUBLIC_KEY_NOT_CONFIGURED, signatureResult.message)
            LicenseSignatureStatus.INVALID ->
                return invalid(LicenseStatus.SIGNATURE_INVALID, signatureResult.message)
        }

        val payload = when (val result = CanonicalLicensePayload.parseCanonical(parsedFile.payloadBytes)) {
            is CanonicalPayloadResult.Valid -> result.payload
            is CanonicalPayloadResult.Invalid ->
                return invalid(LicenseStatus.INVALID_PAYLOAD, result.message)
        }

        val hwid = when (val result = hwidProvider.getHwid()) {
            is HwidResult.Available -> result.hwid
            is HwidResult.Unavailable ->
                return invalid(
                    LicenseStatus.HWID_UNAVAILABLE,
                    "HWID \${result.component} tidak tersedia: \${result.reason}"
                )
        }
        if (payload.hwid != hwid) {
            return invalid(
                LicenseStatus.HWID_MISMATCH,
                "Lisensi ini diterbitkan untuk perangkat lain."
            )
        }

        val todayUtc = LicenseUtcDate.todayUtc(nowProvider())
        val clockState = try {
            clockStore.checkAndAdvance(todayUtc)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            return invalid(
                LicenseStatus.CLOCK_STATE_UNAVAILABLE,
                error.message ?: "Status waktu terenkripsi tidak dapat diverifikasi."
            )
        }
        when (clockState.status) {
            LicenseClockStatus.INITIALIZED,
            LicenseClockStatus.UNCHANGED,
            LicenseClockStatus.ADVANCED -> Unit
            LicenseClockStatus.CLOCK_ROLLBACK ->
                return invalid(
                    LicenseStatus.CLOCK_ROLLBACK,
                    clockState.message.ifBlank { "Tanggal perangkat terdeteksi mundur." }
                )
            LicenseClockStatus.UNAVAILABLE ->
                return invalid(
                    LicenseStatus.CLOCK_STATE_UNAVAILABLE,
                    clockState.message.ifBlank { "Status waktu terenkripsi tidak tersedia." }
                )
        }

        val status = when {
            todayUtc < payload.exp -> {
                if (payload.termDays == 7L) LicenseStatus.TRIAL_ACTIVE else LicenseStatus.ACTIVE
            }
            todayUtc < (LicenseUtcDate.plusDays(payload.exp, 3) ?: payload.exp) ->
                LicenseStatus.EXPIRED_GRACE
            else -> LicenseStatus.EXPIRED
        }
        return LicenseValidationResult(
            valid = true,
            status = status,
            payload = payload,
            message = when (status) {
                LicenseStatus.TRIAL_ACTIVE -> "Trial BERKAH POS COMPLETE aktif."
                LicenseStatus.ACTIVE -> "Lisensi BERKAH POS COMPLETE aktif."
                LicenseStatus.EXPIRED_GRACE ->
                    "Lisensi kedaluwarsa. Grace tiga hari hanya untuk informasi perpanjangan; operasi penulisan tetap terkunci."
                LicenseStatus.EXPIRED -> "Lisensi telah kedaluwarsa."
                else -> LicenseFeatureGate.denialMessage(status)
            }
        )
    }

    private fun LicenseValidationResult.toEntitlement(): LicenseEntitlement {
        val currentPayload = payload
        return LicenseEntitlement(
            status = status,
            payload = currentPayload,
            activeUntilUtc = currentPayload?.let { LicenseUtcDate.minusDays(it.exp, 1) },
            firstLockedDateUtc = currentPayload?.exp,
            message = message
        )
    }

    private fun invalid(status: LicenseStatus, message: String) =
        LicenseValidationResult(
            valid = false,
            status = status,
            message = message
        )

    private fun update(value: LicenseEntitlement): LicenseEntitlement {
        mutableEntitlement.value = value
        return value
    }
}
