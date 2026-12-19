package id.berkahtigaputeri.basicpos.ui.licensing

import android.content.Context
import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import id.berkahtigaputeri.basicpos.data.licensing.AndroidLicenseContentReader
import id.berkahtigaputeri.basicpos.data.licensing.AndroidPublicLicenseConfigProvider
import id.berkahtigaputeri.basicpos.data.licensing.HwidProvider
import id.berkahtigaputeri.basicpos.data.licensing.HwidResult
import id.berkahtigaputeri.basicpos.data.licensing.HttpLicenseActivationApi
import id.berkahtigaputeri.basicpos.data.licensing.LicenseActivationApi
import id.berkahtigaputeri.basicpos.data.licensing.LicenseContentReader
import id.berkahtigaputeri.basicpos.data.licensing.LicenseFileReadResult
import id.berkahtigaputeri.basicpos.data.licensing.LicenseEmailNormalizer
import id.berkahtigaputeri.basicpos.data.licensing.LicenseServiceResponse
import id.berkahtigaputeri.basicpos.data.licensing.LicenseServiceStatus
import id.berkahtigaputeri.basicpos.data.licensing.PublicConfigSource
import id.berkahtigaputeri.basicpos.data.licensing.PublicLicenseConfig
import id.berkahtigaputeri.basicpos.data.licensing.PublicLicenseConfigProvider
import id.berkahtigaputeri.basicpos.data.update.AndroidAppUpdateManager
import id.berkahtigaputeri.basicpos.data.update.InstallerLaunchResult
import id.berkahtigaputeri.basicpos.data.update.UpdateCheckResult
import id.berkahtigaputeri.basicpos.data.update.UpdateDownloadResult
import id.berkahtigaputeri.basicpos.data.update.VersionManifest
import id.berkahtigaputeri.basicpos.domain.licensing.ActivationFlowState
import id.berkahtigaputeri.basicpos.domain.licensing.LicenseActivationOutcome
import id.berkahtigaputeri.basicpos.domain.licensing.LicenseEntitlement
import id.berkahtigaputeri.basicpos.domain.licensing.LicenseErrorCode
import id.berkahtigaputeri.basicpos.domain.licensing.LicenseRepository
import id.berkahtigaputeri.basicpos.domain.licensing.LicenseState
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.io.File
import java.net.URLEncoder
import java.nio.charset.StandardCharsets

data class ActivationUiState(
    val hwidResult: HwidResult,
    val entitlement: LicenseEntitlement = LicenseEntitlement(LicenseState.NOT_FOUND),
    val email: String = "",
    val pastedLicense: String = "",
    val pendingLicenseContent: String? = null,
    val isBusy: Boolean = false,
    val message: String? = null,
    val messageIsError: Boolean = true,
    val trialResponse: LicenseServiceResponse? = null,
    val activationFlowState: ActivationFlowState? = null,
    val publicConfig: PublicLicenseConfig = PublicLicenseConfig.FALLBACK,
    val publicConfigSource: PublicConfigSource = PublicConfigSource.FALLBACK,
    val clockRecoveryToken: String = "",
    val isClockRecoveryBusy: Boolean = false,
    val isUpdateBusy: Boolean = false,
    val updateMessage: String? = null,
    val availableUpdate: VersionManifest? = null,
    val downloadedUpdate: File? = null
)

object LicensePurchaseLinkBuilder {
    const val PURCHASE_URL = "https://berkahtigaputeri.co.id/beli"

    fun build(email: String, hwid: String): String {
        val normalizedEmail = LicenseEmailNormalizer.normalizeInput(email)
        val encodedEmail = URLEncoder.encode(normalizedEmail, StandardCharsets.UTF_8.name())
        val encodedHwid = URLEncoder.encode(hwid, StandardCharsets.UTF_8.name())
        return "$PURCHASE_URL?email=$encodedEmail&hwid=$encodedHwid"
    }
}

class ActivationViewModel(
    private val licenseRepository: LicenseRepository,
    hwidProvider: HwidProvider,
    private val activationApi: LicenseActivationApi,
    private val licenseContentReader: LicenseContentReader,
    private val publicConfigProvider: PublicLicenseConfigProvider,
    private val updateManager: AndroidAppUpdateManager,
    private val networkActivationAllowed: Boolean
) : ViewModel() {
    private val mutableState = MutableStateFlow(
        ActivationUiState(hwidResult = hwidProvider.getHwid())
    )
    val uiState: StateFlow<ActivationUiState> = mutableState.asStateFlow()

    init {
        viewModelScope.launch {
            licenseRepository.entitlement.collect { entitlement ->
                mutableState.update { current ->
                    current.copy(
                        entitlement = entitlement,
                        email = current.email.ifBlank { entitlement.payload?.email.orEmpty() },
                        activationFlowState = entitlement.activationFlowState ?: current.activationFlowState
                    )
                }
            }
        }
        refreshLicense()
    }

    fun onEmailChanged(value: String) {
        mutableState.update {
            it.copy(email = value, trialResponse = null, activationFlowState = null, message = null)
        }
    }

    fun onPastedLicenseChanged(value: String) {
        mutableState.update { it.copy(pastedLicense = value, message = null) }
    }

    fun onClockRecoveryTokenChanged(value: String) {
        mutableState.update { it.copy(clockRecoveryToken = value, message = null) }
    }

    fun refreshLicense() {
        refreshPublicConfig()
        viewModelScope.launch {
            try {
                licenseRepository.refresh()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                mutableState.update {
                    it.copy(message = error.message ?: "Status lisensi lokal tidak dapat diperbarui.")
                }
            }
        }
    }

    fun refreshPublicConfig() {
        viewModelScope.launch {
            try {
                val snapshot = publicConfigProvider.load()
                mutableState.update {
                    it.copy(
                        publicConfig = snapshot.config,
                        publicConfigSource = snapshot.source
                    )
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                mutableState.update {
                    it.copy(
                        publicConfig = PublicLicenseConfig.FALLBACK,
                        publicConfigSource = PublicConfigSource.FALLBACK
                    )
                }
            }
        }
    }

    fun pasteAndActivateLicense() {
        prepareLicenseImport(mutableState.value.pastedLicense)
    }

    fun importLicenseFile(uri: Uri) {
        if (mutableState.value.isBusy) return
        viewModelScope.launch {
            mutableState.update { it.copy(isBusy = true, message = null) }
            try {
                when (val result = licenseContentReader.read(uri)) {
                    is LicenseFileReadResult.Content -> {
                        mutableState.update { it.copy(pastedLicense = result.text) }
                        prepareLicenseImport(result.text)
                    }
                    is LicenseFileReadResult.Invalid -> {
                        mutableState.update { it.copy(message = result.message) }
                    }
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                mutableState.update {
                    it.copy(message = error.message ?: "File lisensi tidak dapat diimpor.")
                }
            } finally {
                mutableState.update { it.copy(isBusy = false) }
            }
        }
    }

    private fun prepareLicenseImport(content: String) {
        if (content.isBlank()) {
            mutableState.update { it.copy(message = "Tempel atau pilih file .btplic terlebih dahulu.") }
            return
        }
        mutableState.update {
            it.copy(pendingLicenseContent = content, message = null, messageIsError = false)
        }
    }

    fun cancelLicenseImport() {
        mutableState.update { it.copy(pendingLicenseContent = null) }
    }

    fun confirmLicenseImport() {
        val content = mutableState.value.pendingLicenseContent ?: return
        if (mutableState.value.isBusy) return
        viewModelScope.launch {
            mutableState.update { it.copy(isBusy = true, message = null) }
            try {
                val result = licenseRepository.activate(content)
                mutableState.update {
                    it.copy(
                        pendingLicenseContent = null,
                        message = result.message,
                        messageIsError = result.outcome == LicenseActivationOutcome.REJECTED,
                        pastedLicense = if (result.outcome == LicenseActivationOutcome.REJECTED) {
                            it.pastedLicense
                        } else {
                            ""
                        }
                    )
                }
                // LicenseManager validates first and writes its current/archive snapshot atomically.
                licenseRepository.refresh()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                mutableState.update {
                    it.copy(
                        pendingLicenseContent = null,
                        message = error.message ?: "Lisensi tidak dapat divalidasi.",
                        messageIsError = true
                    )
                }
            } finally {
                mutableState.update { it.copy(isBusy = false) }
            }
        }
    }

    fun requestFreeTrial() {
        if (!networkActivationAllowed) {
            mutableState.update {
                it.copy(message = "Permintaan trial online tersedia pada Production dan QA Preview.")
            }
            return
        }
        if (mutableState.value.isBusy) return
        viewModelScope.launch {
            mutableState.update { it.copy(isBusy = true, trialResponse = null, message = null) }
            try {
                val entitlement = licenseRepository.refresh()
                if (entitlement.status == LicenseState.ACTIVE ||
                    entitlement.status == LicenseState.TRIAL_ACTIVE
                ) {
                    mutableState.update {
                        it.copy(message = "Lisensi masih aktif. Gunakan Perpanjang Lisensi untuk melanjutkan masa aktif.")
                    }
                    return@launch
                }
                val email = LicenseEmailNormalizer.normalizeInput(mutableState.value.email)
                val hwid = (mutableState.value.hwidResult as? HwidResult.Available)?.hwid
                if (!isValidEmailInput(email)) {
                    mutableState.update { it.copy(message = "Masukkan alamat email yang valid.") }
                    return@launch
                }
                if (hwid == null) {
                    mutableState.update {
                        it.copy(message = "HWID_UNAVAILABLE. Trial tidak dapat diminta tanpa identitas perangkat yang valid.")
                    }
                    return@launch
                }
                val response = activationApi.requestTrial(email, hwid)
                mutableState.update {
                    it.copy(
                        trialResponse = response,
                        activationFlowState = activationFlowStateFor(response.status)
                    )
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                mutableState.update {
                    it.copy(message = error.message ?: "Permintaan trial tidak dapat dikirim.")
                }
            } finally {
                mutableState.update { it.copy(isBusy = false) }
            }
        }
    }

    fun resendVerification() = sendNonEnumeratingEmail(
        request = { email, hwid -> activationApi.resendVerification(email, hwid) },
        successMessage = "Jika permintaan memenuhi syarat, email verifikasi akan dikirim. Periksa kotak masuk dan folder spam."
    )

    fun resendLicense() = sendNonEnumeratingEmail(
        request = { email, hwid -> activationApi.resendLicense(email, hwid) },
        successMessage = "Jika lisensi untuk email dan perangkat ini tersedia, file lisensi akan dikirim. Periksa kotak masuk dan folder spam."
    )

    private fun sendNonEnumeratingEmail(
        request: suspend (email: String, hwid: String) -> LicenseServiceResponse,
        successMessage: String
    ) {
        if (!networkActivationAllowed || mutableState.value.isBusy) return
        viewModelScope.launch {
            mutableState.update { it.copy(isBusy = true, message = null, trialResponse = null) }
            try {
                val email = LicenseEmailNormalizer.normalizeInput(mutableState.value.email)
                val hwid = (mutableState.value.hwidResult as? HwidResult.Available)?.hwid
                if (!isValidEmailInput(email) || hwid == null) {
                    mutableState.update {
                        it.copy(message = "Masukkan email yang digunakan dan pastikan identitas perangkat tersedia.")
                    }
                    return@launch
                }
                // The UI deliberately does not reveal whether an address has a matching record.
                request(email, hwid)
                mutableState.update { it.copy(message = successMessage, messageIsError = false) }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                mutableState.update {
                    it.copy(
                        message = "Permintaan belum dapat dikirim. Periksa koneksi internet lalu coba lagi.",
                        messageIsError = true
                    )
                }
            } finally {
                mutableState.update { it.copy(isBusy = false) }
            }
        }
    }

    fun checkTrialStatus() {
        if (!networkActivationAllowed || mutableState.value.isBusy) return
        viewModelScope.launch {
            mutableState.update { it.copy(isBusy = true, trialResponse = null, message = null) }
            try {
                val email = LicenseEmailNormalizer.normalizeInput(mutableState.value.email)
                val hwid = (mutableState.value.hwidResult as? HwidResult.Available)?.hwid
                if (!isValidEmailInput(email) || hwid == null) {
                    mutableState.update {
                        it.copy(message = "Email dan HWID yang valid diperlukan untuk memeriksa status.")
                    }
                    return@launch
                }
                val response = activationApi.checkStatus(email, hwid)
                mutableState.update {
                    it.copy(
                        trialResponse = response,
                        activationFlowState = activationFlowStateFor(response.status)
                    )
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                mutableState.update {
                    it.copy(message = error.message ?: "Status lisensi tidak dapat diperiksa.")
                }
            } finally {
                mutableState.update { it.copy(isBusy = false) }
            }
        }
    }

    fun redeemClockRecovery() {
        if (!networkActivationAllowed || mutableState.value.isClockRecoveryBusy) return
        viewModelScope.launch {
            val state = mutableState.value
            val token = state.clockRecoveryToken.trim()
            val email = state.entitlement.payload?.email
                ?: LicenseEmailNormalizer.normalizeInput(state.email)
            val hwid = (state.hwidResult as? HwidResult.Available)?.hwid
            if (token.isBlank() || email.isBlank() || hwid == null) {
                mutableState.update {
                    it.copy(message = "Token pemulihan, email, dan HWID perangkat diperlukan.")
                }
                return@launch
            }
            mutableState.update { it.copy(isClockRecoveryBusy = true, message = null) }
            try {
                val entitlement = licenseRepository.redeemClockRecovery(token, email, hwid)
                val failed = entitlement.status == LicenseState.CLOCK_TAMPERED ||
                    entitlement.errorCode == LicenseErrorCode.RECOVERY_TOKEN_INVALID
                mutableState.update {
                    it.copy(
                        entitlement = entitlement,
                        clockRecoveryToken = if (failed) it.clockRecoveryToken else "",
                        message = if (failed) entitlement.message
                            else "Token pemulihan diterima. Pemeriksaan waktu server selesai; status lisensi telah diperbarui.",
                        messageIsError = failed
                    )
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                mutableState.update {
                    it.copy(
                        message = error.message ?: "Pemulihan jam tidak dapat dilakukan. Pastikan perangkat terhubung ke internet.",
                        messageIsError = true
                    )
                }
            } finally {
                mutableState.update { it.copy(isClockRecoveryBusy = false) }
            }
        }
    }

    private fun isValidEmailInput(email: String): Boolean =
        email.isNotBlank() &&
            email.contains("@") &&
            email.substringAfterLast("@").contains(".") &&
            email.none {
                Character.isISOControl(it) || Character.isWhitespace(it) || Character.isSpaceChar(it)
            }

    private fun activationFlowStateFor(status: LicenseServiceStatus): ActivationFlowState? =
        when (status) {
            LicenseServiceStatus.PENDING_VERIFICATION -> ActivationFlowState.PENDING_VERIFICATION
            LicenseServiceStatus.TRIAL_ALREADY_USED -> ActivationFlowState.TRIAL_ALREADY_USED
            else -> null
        }

    fun checkForProductionUpdate() {
        if (mutableState.value.isUpdateBusy) return
        viewModelScope.launch {
            mutableState.update {
                it.copy(isUpdateBusy = true, updateMessage = null, availableUpdate = null, downloadedUpdate = null)
            }
            try {
                when (val result = updateManager.checkForUpdate()) {
                    is UpdateCheckResult.Available -> mutableState.update {
                        it.copy(
                            availableUpdate = result.manifest,
                            updateMessage = "Pembaruan Production tersedia."
                        )
                    }
                    UpdateCheckResult.UpToDate -> mutableState.update {
                        it.copy(updateMessage = "BERKAH POS sudah menggunakan versi Production terbaru.")
                    }
                    UpdateCheckResult.UnsupportedBuild -> mutableState.update {
                        it.copy(updateMessage = "Pemeriksaan pembaruan hanya tersedia pada Production Signed APK. QA Preview tidak mengambil pembaruan Production.")
                    }
                    is UpdateCheckResult.Unavailable -> mutableState.update {
                        it.copy(updateMessage = result.message)
                    }
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                mutableState.update {
                    it.copy(updateMessage = error.message ?: "Pemeriksaan pembaruan gagal.")
                }
            } finally {
                mutableState.update { it.copy(isUpdateBusy = false) }
            }
        }
    }

    fun downloadAvailableUpdate() {
        val manifest = mutableState.value.availableUpdate ?: return
        if (mutableState.value.isUpdateBusy) return
        viewModelScope.launch {
            mutableState.update {
                it.copy(isUpdateBusy = true, updateMessage = "Mengunduh dan memverifikasi APK Production...")
            }
            try {
                when (val result = updateManager.downloadAndVerify(manifest)) {
                    is UpdateDownloadResult.Ready -> mutableState.update {
                        it.copy(
                            downloadedUpdate = result.file,
                            updateMessage = "Checksum, Application ID, version, dan sertifikat Production berhasil diverifikasi."
                        )
                    }
                    is UpdateDownloadResult.Failed -> mutableState.update {
                        it.copy(downloadedUpdate = null, updateMessage = result.message)
                    }
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                mutableState.update {
                    it.copy(downloadedUpdate = null, updateMessage = error.message ?: "Unduhan pembaruan gagal.")
                }
            } finally {
                mutableState.update { it.copy(isUpdateBusy = false) }
            }
        }
    }

    fun installDownloadedUpdate() {
        val file = mutableState.value.downloadedUpdate ?: return
        try {
            val result = updateManager.installDownloadedUpdate(file)
            mutableState.update {
                it.copy(
                    updateMessage = if (result == InstallerLaunchResult.LAUNCHED) {
                        "Installer Android dibuka. Konfirmasi pemasangan pada dialog sistem."
                    } else {
                        "Izinkan sumber pemasangan untuk BERKAH POS, lalu kembali dan tekan Pasang Pembaruan."
                    }
                )
            }
        } catch (error: Exception) {
            mutableState.update {
                it.copy(updateMessage = error.message ?: "Installer Android tidak dapat dibuka.")
            }
        }
    }

    fun dismissMessages() {
        mutableState.update { it.copy(message = null, trialResponse = null) }
    }

    class Factory(
        private val context: Context,
        private val licenseRepository: LicenseRepository,
        private val hwidProvider: HwidProvider,
        private val networkActivationAllowed: Boolean
    ) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T {
            if (modelClass.isAssignableFrom(ActivationViewModel::class.java)) {
                return ActivationViewModel(
                    licenseRepository = licenseRepository,
                    hwidProvider = hwidProvider,
                    activationApi = HttpLicenseActivationApi(),
                    licenseContentReader = AndroidLicenseContentReader(context),
                    publicConfigProvider = AndroidPublicLicenseConfigProvider(context),
                    updateManager = AndroidAppUpdateManager(context),
                    networkActivationAllowed = networkActivationAllowed
                ) as T
            }
            throw IllegalArgumentException("Unknown ViewModel class: ${modelClass.name}")
        }
    }
}
