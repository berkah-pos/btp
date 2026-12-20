package id.berkahtigaputeri.basicpos.data.licensing

import id.berkahtigaputeri.basicpos.domain.licensing.ArchivedLicense
import id.berkahtigaputeri.basicpos.domain.licensing.CanonicalPayloadResult
import id.berkahtigaputeri.basicpos.domain.licensing.CanonicalLicensePayload
import id.berkahtigaputeri.basicpos.domain.licensing.DeviceCondition
import id.berkahtigaputeri.basicpos.domain.licensing.LicenseAccessDeniedException
import id.berkahtigaputeri.basicpos.domain.licensing.LicenseActivationOutcome
import id.berkahtigaputeri.basicpos.domain.licensing.LicenseActivationResult
import id.berkahtigaputeri.basicpos.domain.licensing.LicenseClockState
import id.berkahtigaputeri.basicpos.domain.licensing.LicenseClockStatus
import id.berkahtigaputeri.basicpos.domain.licensing.LicenseEntitlement
import id.berkahtigaputeri.basicpos.domain.licensing.LicenseErrorCode
import id.berkahtigaputeri.basicpos.domain.licensing.LicenseFeature
import id.berkahtigaputeri.basicpos.domain.licensing.LicenseFeatureGate
import id.berkahtigaputeri.basicpos.domain.licensing.LicensePersistenceSnapshot
import id.berkahtigaputeri.basicpos.domain.licensing.LicenseRepository
import id.berkahtigaputeri.basicpos.domain.licensing.LicenseState
import id.berkahtigaputeri.basicpos.domain.licensing.LicenseValidationResult
import id.berkahtigaputeri.basicpos.domain.licensing.LicenseUtcDate
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

class LicenseManager(
    private val hwidProvider: HwidProvider,
    private val signatureVerifier: Ed25519LicenseSignatureVerifier,
    private val persistence: LicensePersistence,
    private val clockStore: LicenseClockStore,
    private val nowProvider: () -> Long = { System.currentTimeMillis() },
    private val clockApi: LicenseClockApi? = null
) : LicenseRepository {
    private val mutex = Mutex()
    private var graceDays: Int = HttpLicenseClockApi.DEFAULT_GRACE_DAYS
    private var graceCacheLoaded: Boolean = false
    private val mutableEntitlement = MutableStateFlow(
        LicenseEntitlement(
            status = LicenseState.NOT_FOUND,
            message = "BERKAH POS belum diaktivasi."
        )
    )

    override val entitlement: StateFlow<LicenseEntitlement> = mutableEntitlement.asStateFlow()

    override suspend fun refresh(): LicenseEntitlement = mutex.withLock {
        val clock = refreshClock(tryOnline = true)
        refreshFromStoredLicense(clock)
    }

    private suspend fun refreshLocalOnly(): LicenseEntitlement {
        val clock = refreshClock(tryOnline = false)
        return refreshFromStoredLicense(clock)
    }

    private suspend fun refreshFromStoredLicense(clock: LicenseClockState): LicenseEntitlement {
        val snapshot = try {
            persistence.readSnapshot()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            return update(
                LicenseEntitlement(
                    status = LicenseState.INVALID,
                    message = error.message ?: "Penyimpanan lisensi terenkripsi tidak dapat dibaca.",
                    errorCode = LicenseErrorCode.STORAGE_UNAVAILABLE,
                    clockWriteReady = false
                )
            )
        }
        val saved = snapshot.currentLicenseContent
        if (saved.isNullOrEmpty()) {
            return update(LicenseEntitlement(
                status = LicenseState.NOT_FOUND,
                message = "BERKAH POS belum diaktivasi."
            ))
        }
        val validation = validateContentInternal(saved, clock)
        val archiveDate = clock.effectiveTodayUtc
        if (
            validation.valid &&
            validation.clockWriteReady &&
            validation.status in setOf(LicenseState.EXPIRED_GRACE, LicenseState.EXPIRED) &&
            !archiveDate.isNullOrBlank()
        ) {
            val archives = snapshot.archivedLicenses.toMutableList()
            if (archives.none { it.content == saved }) {
                archives += ArchivedLicense(
                    content = saved,
                    status = LicenseState.EXPIRED,
                    archivedAtUtc = archiveDate
                )
            }
            // One encrypted snapshot update moves the expired current licence into its archive.
            persistence.writeSnapshot(
                snapshot.copy(
                    currentLicenseContent = null,
                    archivedLicenses = archives
                )
            )
            return update(
                LicenseEntitlement(
                    status = LicenseState.NOT_FOUND,
                    message = "Lisensi valid telah kedaluwarsa dan dipindahkan ke arsip. Impor lisensi baru untuk melanjutkan."
                )
            )
        }
        return update(validation.toEntitlement())
    }

    override suspend fun activate(licenseContent: String): LicenseActivationResult = mutex.withLock {
        val clock = refreshClock(tryOnline = true)
        val candidate = validateContentInternal(licenseContent, clock)
        if (!candidate.valid || candidate.payload == null) {
            val current = refreshFromStoredLicense(clock)
            return@withLock LicenseActivationResult(
                LicenseActivationOutcome.REJECTED,
                current,
                candidate.message
            )
        }

        val previous = try {
            persistence.readSnapshot()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            val current = update(
                LicenseEntitlement(
                    LicenseState.INVALID,
                    message = error.message ?: "Penyimpanan lisensi tidak tersedia.",
                    errorCode = LicenseErrorCode.STORAGE_UNAVAILABLE,
                    clockWriteReady = false
                )
            )
            return@withLock LicenseActivationResult(
                LicenseActivationOutcome.REJECTED,
                current,
                current.message
            )
        }

        val incoming = candidate.payload
        val currentContent = previous.currentLicenseContent
        val currentValidation = currentContent?.let { validateContentInternal(it, clock) }
        val currentPayload = currentValidation?.payload
        val archiveDate = clock.effectiveTodayUtc ?: LicenseUtcDate.todayUtc(nowProvider())
        val archives = previous.archivedLicenses.toMutableList()

        fun archive(content: String, state: LicenseState) {
            if (archives.none { it.content == content }) {
                archives += ArchivedLicense(content, state, archiveDate)
            }
        }

        if (candidate.status in setOf(LicenseState.EXPIRED_GRACE, LicenseState.EXPIRED) && candidate.clockWriteReady) {
            archive(licenseContent, LicenseState.EXPIRED)
            persistence.writeSnapshot(previous.copy(archivedLicenses = archives))
            val entitlement = if (currentContent != null) {
                refreshFromStoredLicense(clock)
            } else {
                update(LicenseEntitlement(
                    status = LicenseState.NOT_FOUND,
                    message = "Lisensi valid tetapi sudah kedaluwarsa; file disimpan sebagai arsip."
                ))
            }
            return@withLock LicenseActivationResult(
                LicenseActivationOutcome.ARCHIVED_EXPIRED,
                entitlement,
                "Lisensi expired valid disimpan sebagai arsip dan tidak mengganti lisensi aktif."
            )
        }

        if (currentPayload != null && currentPayload.exp >= incoming.exp) {
            archive(licenseContent, candidate.status)
            persistence.writeSnapshot(previous.copy(archivedLicenses = archives))
            val preserved = refreshFromStoredLicense(clock)
            return@withLock LicenseActivationResult(
                LicenseActivationOutcome.EXISTING_ENTITLEMENT_PRESERVED,
                preserved,
                "Lisensi yang tersimpan memiliki tanggal exp sama atau lebih akhir; lisensi tersebut dipertahankan."
            )
        }

        if (currentContent != null && currentValidation?.valid == true && currentPayload != null) {
            archive(currentContent, currentValidation.status)
        }
        persistence.writeSnapshot(
            LicensePersistenceSnapshot(
                currentLicenseContent = licenseContent,
                archivedLicenses = archives
            )
        )
        val activated = update(candidate.toEntitlement())
        LicenseActivationResult(
            LicenseActivationOutcome.ACTIVATED,
            activated,
            if (currentContent == null) {
                "Lisensi BERKAH POS COMPLETE berhasil disimpan."
            } else {
                "Lisensi dengan masa aktif lebih akhir berhasil menggantikan lisensi sebelumnya."
            }
        )
    }

    override suspend fun requireAccess(feature: LicenseFeature) {
        val current = mutex.withLock { refreshLocalOnly() }
        if (!LicenseFeatureGate.isAllowed(current.status, feature, current.clockWriteReady)) {
            throw LicenseAccessDeniedException(LicenseFeatureGate.denialMessage(current))
        }
    }

    override suspend fun redeemClockRecovery(
        token: String,
        email: String,
        hwid: String
    ): LicenseEntitlement = mutex.withLock {
        val api = clockApi ?: return@withLock update(mutableEntitlement.value.copy(
            message = "Layanan pemulihan jam belum dikonfigurasi.",
            errorCode = LicenseErrorCode.RECOVERY_TOKEN_INVALID,
            clockWriteReady = false
        ))
        val response = try {
            api.redeemClockRecovery(token, email, hwid)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            return@withLock update(mutableEntitlement.value.copy(
                message = error.message ?: "Token pemulihan jam tidak dapat ditebus.",
                errorCode = LicenseErrorCode.RECOVERY_TOKEN_INVALID,
                clockWriteReady = false
            ))
        }
        val serverTime = response.serverTimeUtc
        if (serverTime.isNullOrBlank() || response.errorCode != null) {
            return@withLock update(mutableEntitlement.value.copy(
                message = response.message.ifBlank { "Token pemulihan jam tidak valid." },
                errorCode = LicenseErrorCode.RECOVERY_TOKEN_INVALID,
                clockWriteReady = false
            ))
        }
        // Worker has marked the token used before returning its authoritative server time.
        val synchronized = clockStore.acceptOwnerRecovery(serverTime)
        refreshFromStoredLicense(synchronized)
    }

    suspend fun validateContent(content: String): LicenseValidationResult {
        val clock = mutex.withLock { refreshClock(tryOnline = true) }
        return validateContentInternal(content, clock)
    }

    private suspend fun refreshClock(tryOnline: Boolean): LicenseClockState {
        if (!graceCacheLoaded) {
            val cachedGraceDays = try {
                persistence.readGraceDays()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                null
            }
            if (cachedGraceDays != null && cachedGraceDays >= 0) graceDays = cachedGraceDays
            graceCacheLoaded = true
        }
        val localToday = LicenseUtcDate.todayUtc(nowProvider())
        var clock = try {
            clockStore.checkLocal(localToday)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            LicenseClockState(
                LicenseClockStatus.UNAVAILABLE,
                message = error.message ?: "Pemeriksaan waktu lokal gagal.",
                clockWriteReady = false
            )
        }

        if (tryOnline && clockApi != null) {
            val response = try {
                clockApi.fetchConfig()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                null
            }
            val config = response?.config
            if (config != null && response.errorCode == null) {
                graceDays = config.graceDays
                try {
                    persistence.writeGraceDays(graceDays)
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    // Cache failure cannot weaken the write gate.
                }
                clock = try {
                    clockStore.synchronizeOnline(config.serverTimeUtc)
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (error: Exception) {
                    LicenseClockState(
                        LicenseClockStatus.UNAVAILABLE,
                        message = error.message ?: "Sinkronisasi waktu server gagal.",
                        clockWriteReady = false
                    )
                }
            }
        }
        return clock
    }

    private suspend fun validateContentInternal(
        content: String,
        clock: LicenseClockState
    ): LicenseValidationResult {
        val parsedFile = when (val parsed = LicenseFileParser.parse(content)) {
            is LicenseFileParseResult.Valid -> parsed.file
            is LicenseFileParseResult.Invalid ->
                return invalid(LicenseErrorCode.INVALID_FORMAT, parsed.message)
        }

        // Parse canonical structure to read v, then select only that version's public key.
        val payload = when (val result = CanonicalLicensePayload.parseCanonical(parsedFile.payloadBytes)) {
            is CanonicalPayloadResult.Valid -> result.payload
            is CanonicalPayloadResult.Invalid ->
                return invalid(LicenseErrorCode.INVALID_FORMAT, result.message)
        }

        val signatureResult = signatureVerifier.verify(
            payload.version,
            parsedFile.payloadBytes,
            parsedFile.signatureBytes
        )
        when (signatureResult.status) {
            LicenseSignatureStatus.VALID -> Unit
            LicenseSignatureStatus.UNKNOWN_KEY_VERSION ->
                return invalid(LicenseErrorCode.UNKNOWN_KEY_VERSION, signatureResult.message)
            LicenseSignatureStatus.PUBLIC_KEY_NOT_CONFIGURED,
            LicenseSignatureStatus.UNSUPPORTED_PUBLIC_KEY ->
                return invalid(LicenseErrorCode.PUBLIC_KEY_NOT_CONFIGURED, signatureResult.message)
            LicenseSignatureStatus.INVALID ->
                return invalid(LicenseErrorCode.INVALID_SIGNATURE, signatureResult.message)
        }

        val hwid = when (val result = hwidProvider.getHwid()) {
            is HwidResult.Available -> result.hwid
            is HwidResult.Unavailable ->
                return LicenseValidationResult(
                    valid = false,
                    status = LicenseState.INVALID,
                    message = "HWID_UNAVAILABLE: \${result.component} tidak tersedia: \${result.reason}",
                    errorCode = LicenseErrorCode.HWID_UNAVAILABLE,
                    deviceCondition = DeviceCondition.HWID_UNAVAILABLE,
                    clockWriteReady = false
                )
        }
        if (payload.hwid != hwid) {
            return invalid(LicenseErrorCode.HWID_MISMATCH, "Lisensi ini diterbitkan untuk perangkat lain.")
        }

        var evaluatedClock = clock
        val effectiveToday = clock.effectiveTodayUtc
        val issuedFloor = LicenseUtcDate.minusDays(payload.issued, 1)
        if (effectiveToday != null && issuedFloor != null && effectiveToday < issuedFloor) {
            evaluatedClock = clockStore.latchTampered(
                "Tanggal efektif lebih awal dari issued - 1 hari pada payload lisensi."
            )
        }

        val today = evaluatedClock.effectiveTodayUtc ?: payload.issued
        val timeTampered = evaluatedClock.clockTamperedLatched ||
            evaluatedClock.status in setOf(
                LicenseClockStatus.CLOCK_TAMPERED,
                LicenseClockStatus.HIGH_WATER_CONFLICT,
                LicenseClockStatus.CLOCK_ROLLBACK
            )
        val state = when {
            timeTampered -> LicenseState.CLOCK_TAMPERED
            evaluatedClock.status == LicenseClockStatus.UNAVAILABLE -> LicenseState.INVALID
            today < payload.exp -> if (payload.plan == "TRIAL") {
                LicenseState.TRIAL_ACTIVE
            } else {
                LicenseState.ACTIVE
            }
            graceDays > 0 &&
                today < (LicenseUtcDate.plusDays(payload.exp, graceDays) ?: payload.exp) ->
                LicenseState.EXPIRED_GRACE
            else -> LicenseState.EXPIRED
        }

        val writeReady = evaluatedClock.clockWriteReady && !timeTampered &&
            evaluatedClock.status != LicenseClockStatus.UNAVAILABLE
        val message = when {
            state == LicenseState.CLOCK_TAMPERED -> evaluatedClock.message.ifBlank {
                LicenseFeatureGate.denialMessage(LicenseState.CLOCK_TAMPERED)
            }
            !writeReady -> if (evaluatedClock.status == LicenseClockStatus.UNAVAILABLE) {
                evaluatedClock.message.ifBlank { "Status keamanan waktu tidak dapat diverifikasi." }
            } else {
                "Pemeriksaan waktu server pertama diperlukan sebelum fitur tulis dapat digunakan."
            }
            else -> when (state) {
                LicenseState.TRIAL_ACTIVE -> "Trial BERKAH POS COMPLETE aktif."
                LicenseState.ACTIVE -> "Lisensi BERKAH POS COMPLETE aktif."
                LicenseState.EXPIRED_GRACE ->
                    "Lisensi kedaluwarsa. Grace hanya label/reminder; operasi penulisan tetap terkunci."
                LicenseState.EXPIRED -> "Lisensi telah kedaluwarsa."
                LicenseState.NOT_FOUND -> "Lisensi tidak ditemukan."
                LicenseState.INVALID -> "Lisensi tidak valid atau belum dapat diverifikasi."
                LicenseState.CLOCK_TAMPERED -> LicenseFeatureGate.denialMessage(state)
            }
        }

        return LicenseValidationResult(
            valid = true,
            status = state,
            payload = payload,
            message = message,
            errorCode = when {
                timeTampered -> LicenseErrorCode.CLOCK_TAMPERED
                !writeReady -> LicenseErrorCode.CLOCK_CHECK_REQUIRED
                else -> null
            },
            clockWriteReady = writeReady
        )
    }

    private fun LicenseValidationResult.toEntitlement(): LicenseEntitlement =
        LicenseEntitlement(
            status = status,
            payload = payload,
            activeUntilUtc = payload?.let { LicenseUtcDate.minusDays(it.exp, 1) },
            firstLockedDateUtc = payload?.exp,
            message = message,
            deviceCondition = deviceCondition,
            errorCode = errorCode,
            clockWriteReady = clockWriteReady,
            graceDays = graceDays
        )

    private fun invalid(code: LicenseErrorCode, message: String) =
        LicenseValidationResult(
            valid = false,
            status = LicenseState.INVALID,
            message = message,
            errorCode = code,
            clockWriteReady = false
        )

    private fun update(value: LicenseEntitlement): LicenseEntitlement {
        mutableEntitlement.value = value
        return value
    }
}
