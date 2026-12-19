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
    @Volatile
    private var lastServerTimeUtc: String? = null

    @Volatile
    private var configuredGraceDays: Int = DEFAULT_GRACE_DAYS

    private val mutableEntitlement = MutableStateFlow(
        LicenseEntitlement(
            status = LicenseStatus.NOT_FOUND,
            message = "BERKAH POS belum diaktivasi."
        )
    )

    override val entitlement: StateFlow<LicenseEntitlement> =
        mutableEntitlement.asStateFlow()

    override suspend fun refresh(): LicenseEntitlement =
        refresh(lastServerTimeUtc, configuredGraceDays)

    override suspend fun refresh(
        serverTimeUtc: String?,
        graceDays: Int
    ): LicenseEntitlement {
        lastServerTimeUtc = serverTimeUtc
        configuredGraceDays = graceDays.coerceIn(0, MAX_GRACE_DAYS)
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
                    LicenseStatus.NOT_FOUND,
                    message = "BERKAH POS belum diaktivasi."
                )
            )
        }
        return update(validateContent(saved, lastServerTimeUtc, configuredGraceDays).toEntitlement())
    }

    override suspend fun activate(licenseContent: String): LicenseActivationResult {
        // Re-read the prior entitlement first so a rejected import never hides a valid licence.
        refresh()
        val candidate = try {
            validateContent(licenseContent, lastServerTimeUtc, configuredGraceDays)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            return rejected(error.message ?: "Lisensi tidak dapat divalidasi.")
        }

        if (
            !candidate.valid ||
            candidate.status != LicenseStatus.ACTIVE &&
            candidate.status != LicenseStatus.TRIAL_ACTIVE
        ) {
            return rejected(candidate.message, candidate.status)
        }

        // A valid, later server-issued licence always replaces the stored licence.
        // An invalid, expired, wrong-HWID or unsupported-version licence never reaches here.
        return try {
            persistence.writeLicenseContent(licenseContent)
            val accepted = candidate.toEntitlement()
            update(accepted)
            LicenseActivationResult(
                LicenseActivationOutcome.ACTIVATED,
                accepted,
                "Lisensi BERKAH POS COMPLETE berhasil diaktifkan."
            )
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            rejected(error.message ?: "Lisensi tidak dapat disimpan.")
        }
    }

    override suspend fun requireAccess(feature: LicenseFeature) {
        val current = refresh()
        if (!LicenseFeatureGate.isAllowed(current.status, feature)) {
            throw LicenseAccessDeniedException(LicenseFeatureGate.denialMessage(current.status))
        }
    }

    suspend fun validateContent(
        content: String,
        serverTimeUtc: String? = lastServerTimeUtc,
        graceDays: Int = configuredGraceDays
    ): LicenseValidationResult {
        val parsedFile = when (val parsed = LicenseFileParser.parse(content)) {
            is LicenseFileParseResult.Valid -> parsed.file
            is LicenseFileParseResult.Invalid ->
                return invalid(LicenseStatus.INVALID, parsed.message)
        }

        val payload = when (val result = CanonicalLicensePayload.parseCanonical(parsedFile.payloadBytes)) {
            is CanonicalPayloadResult.Valid -> result.payload
            is CanonicalPayloadResult.Invalid ->
                return invalid(LicenseStatus.INVALID, result.message)
        }

        // Payload version selects the embedded key. No key is fetched from the network.
        val signatureResult = signatureVerifier.verify(
            payload.version,
            parsedFile.payloadBytes,
            parsedFile.signatureBytes
        )
        when (signatureResult.status) {
            LicenseSignatureStatus.VALID -> Unit
            LicenseSignatureStatus.PUBLIC_KEY_NOT_CONFIGURED ->
                return invalid(LicenseStatus.PUBLIC_KEY_NOT_CONFIGURED, signatureResult.message)
            LicenseSignatureStatus.UNSUPPORTED_PUBLIC_KEY,
            LicenseSignatureStatus.UNSUPPORTED_VERSION ->
                return invalid(LicenseStatus.INVALID, signatureResult.message)
            LicenseSignatureStatus.INVALID ->
                return invalid(LicenseStatus.SIGNATURE_INVALID, signatureResult.message)
        }

        val currentHwid = when (val result = hwidProvider.getHwid()) {
            is HwidResult.Available -> result.hwid
            is HwidResult.Unavailable ->
                return invalid(
                    LicenseStatus.HWID_UNAVAILABLE,
                    "HWID ${result.component} tidak tersedia: ${result.reason}"
                )
        }
        if (payload.hwid != currentHwid) {
            return invalid(LicenseStatus.HWID_MISMATCH, "Lisensi ini diterbitkan untuk perangkat lain.")
        }

        val todayDeviceUtc = LicenseUtcDate.todayUtc(nowProvider())
        val clockState = try {
            clockStore.checkAndAdvance(todayDeviceUtc, serverTimeUtc, 0L)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            return invalid(
                LicenseStatus.CLOCK_STATE_UNAVAILABLE,
                error.message ?: "Status waktu terenkripsi tidak dapat diverifikasi."
            )
        }

        when (clockState.status) {
            LicenseClockStatus.CLOCK_TAMPERED,
            LicenseClockStatus.CLOCK_ROLLBACK -> return invalid(
                LicenseStatus.CLOCK_TAMPERED,
                clockState.clockWarning
                    ?: clockState.message.ifBlank {
                        "Tanggal perangkat terdeteksi mundur. Perbaiki jam dan lakukan pemeriksaan online."
                    },
                payload,
                clockState.clockWarning
            )
            LicenseClockStatus.UNAVAILABLE -> return invalid(
                LicenseStatus.CLOCK_STATE_UNAVAILABLE,
                clockState.message.ifBlank { "Status waktu terenkripsi tidak tersedia." }
            )
            LicenseClockStatus.INITIALIZED,
            LicenseClockStatus.UNCHANGED,
            LicenseClockStatus.ADVANCED -> Unit
        }

        val effectiveToday = clockState.effectiveDateUtc
            ?: clockState.storedDateUtc
            ?: todayDeviceUtc
        val effectiveGraceDays = graceDays.coerceIn(0, MAX_GRACE_DAYS)
        val status = when {
            effectiveToday < payload.exp -> {
                if (payload.termDays == 7L) LicenseStatus.TRIAL_ACTIVE else LicenseStatus.ACTIVE
            }
            effectiveToday < (LicenseUtcDate.plusDays(payload.exp, effectiveGraceDays) ?: payload.exp) ->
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
                    "Lisensi kedaluwarsa. Grace hanya untuk informasi perpanjangan; operasi penulisan tetap terkunci."
                LicenseStatus.EXPIRED -> "Lisensi telah kedaluwarsa."
                else -> LicenseFeatureGate.denialMessage(status)
            },
            clockWarning = clockState.clockWarning
        )
    }

    private fun LicenseValidationResult.toEntitlement(): LicenseEntitlement {
        val currentPayload = payload
        return LicenseEntitlement(
            status = status,
            payload = currentPayload,
            activeUntilUtc = currentPayload?.let { LicenseUtcDate.minusDays(it.exp, 1) },
            firstLockedDateUtc = currentPayload?.exp,
            message = message,
            clockWarning = clockWarning
        )
    }

    private fun rejected(
        message: String,
        status: LicenseStatus = mutableEntitlement.value.status
    ): LicenseActivationResult {
        val current = mutableEntitlement.value
        val result = if (current.payload != null) current else current.copy(
            status = status,
            message = message
        )
        update(result)
        return LicenseActivationResult(LicenseActivationOutcome.REJECTED, result, message)
    }

    private fun invalid(
        status: LicenseStatus,
        message: String,
        payload: id.berkahtigaputeri.basicpos.domain.licensing.LicensePayload? = null,
        clockWarning: String? = null
    ) = LicenseValidationResult(
        valid = false,
        status = status,
        payload = payload,
        message = message,
        clockWarning = clockWarning
    )

    private fun update(value: LicenseEntitlement): LicenseEntitlement {
        mutableEntitlement.value = value
        return value
    }

    private companion object {
        const val DEFAULT_GRACE_DAYS = 3
        const val MAX_GRACE_DAYS = 30
    }
}
