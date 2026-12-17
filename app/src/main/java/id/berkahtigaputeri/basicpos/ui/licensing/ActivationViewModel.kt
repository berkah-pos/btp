package id.berkahtigaputeri.basicpos.ui.licensing

import android.content.Context
import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import id.berkahtigaputeri.basicpos.data.licensing.AndroidLicenseContentReader
import id.berkahtigaputeri.basicpos.data.licensing.HwidProvider
import id.berkahtigaputeri.basicpos.data.licensing.HwidResult
import id.berkahtigaputeri.basicpos.data.licensing.HttpLicenseActivationApi
import id.berkahtigaputeri.basicpos.data.licensing.LicenseActivationApi
import id.berkahtigaputeri.basicpos.data.licensing.LicenseContentReader
import id.berkahtigaputeri.basicpos.data.licensing.LicenseFileReadResult
import id.berkahtigaputeri.basicpos.data.licensing.LicenseServiceResponse
import id.berkahtigaputeri.basicpos.data.licensing.LicenseServiceStatus
import id.berkahtigaputeri.basicpos.data.update.AndroidAppUpdateManager
import id.berkahtigaputeri.basicpos.data.update.InstallerLaunchResult
import id.berkahtigaputeri.basicpos.data.update.UpdateCheckResult
import id.berkahtigaputeri.basicpos.data.update.UpdateDownloadResult
import id.berkahtigaputeri.basicpos.data.update.VersionManifest
import id.berkahtigaputeri.basicpos.domain.licensing.LicenseActivationOutcome
import id.berkahtigaputeri.basicpos.domain.licensing.LicenseEntitlement
import id.berkahtigaputeri.basicpos.domain.licensing.LicenseRepository
import id.berkahtigaputeri.basicpos.domain.licensing.LicenseStatus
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
    val entitlement: LicenseEntitlement = LicenseEntitlement(LicenseStatus.NOT_ACTIVATED),
    val email: String = "",
    val verificationCode: String = "",
    val pastedLicense: String = "",
    val isBusy: Boolean = false,
    val message: String? = null,
    val messageIsError: Boolean = true,
    val trialResponse: LicenseServiceResponse? = null,
    val isUpdateBusy: Boolean = false,
    val updateMessage: String? = null,
    val availableUpdate: VersionManifest? = null,
    val downloadedUpdate: File? = null
)

object LicensePurchaseLinkBuilder {
    const val PURCHASE_URL = "https://berkahtigaputeri.co.id/beli"

    fun build(email: String, hwid: String): String {
        val encodedEmail = URLEncoder.encode(email.trim(), StandardCharsets.UTF_8.name())
        val encodedHwid = URLEncoder.encode(hwid, StandardCharsets.UTF_8.name())
        return "$PURCHASE_URL?email=$encodedEmail&hwid=$encodedHwid"
    }
}

class ActivationViewModel(
    private val licenseRepository: LicenseRepository,
    hwidProvider: HwidProvider,
    private val activationApi: LicenseActivationApi,
    private val licenseContentReader: LicenseContentReader,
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
                        email = current.email.ifBlank { entitlement.payload?.email.orEmpty() }
                    )
                }
            }
        }
        refreshLicense()
    }

    fun onEmailChanged(value: String) {
        mutableState.update { it.copy(email = value, trialResponse = null, message = null) }
    }

    fun onVerificationCodeChanged(value: String) {
        mutableState.update { it.copy(verificationCode = value, trialResponse = null, message = null) }
    }

    fun onPastedLicenseChanged(value: String) {
        mutableState.update { it.copy(pastedLicense = value, message = null) }
    }

    fun refreshLicense() {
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

    fun pasteAndActivateLicense() {
        val content = mutableState.value.pastedLicense
        activateLicenseContent(content)
    }

    fun importLicenseFile(uri: Uri) {
        if (mutableState.value.isBusy) return
        viewModelScope.launch {
            mutableState.update { it.copy(isBusy = true, message = null) }
            try {
                when (val result = licenseContentReader.read(uri)) {
                    is LicenseFileReadResult.Content -> {
                        mutableState.update { it.copy(pastedLicense = result.text) }
                        activateLicenseContentInternal(result.text)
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

    fun activateLicenseContent(content: String) {
        if (mutableState.value.isBusy) return
        viewModelScope.launch {
            mutableState.update { it.copy(isBusy = true, message = null) }
            try {
                activateLicenseContentInternal(content)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                mutableState.update {
                    it.copy(message = error.message ?: "Lisensi tidak dapat divalidasi.")
                }
            } finally {
                mutableState.update { it.copy(isBusy = false) }
            }
        }
    }

    private suspend fun activateLicenseContentInternal(content: String) {
        if (content.isBlank()) {
            mutableState.update { it.copy(message = "Tempel atau pilih file .btplic terlebih dahulu.") }
            return
        }
        val result = licenseRepository.activate(content)
        mutableState.update {
            it.copy(
                message = result.message,
                messageIsError = result.outcome == LicenseActivationOutcome.REJECTED,
                pastedLicense = if (result.outcome == LicenseActivationOutcome.REJECTED) it.pastedLicense else ""
            )
        }
        // The repository already validates and stores the signed payload. Refresh makes
        // the observable entitlement reflect the persisted representation.
        licenseRepository.refresh()
    }

    fun requestFreeTrial() {
        if (!networkActivationAllowed) {
            mutableState.update {
                it.copy(message = "Aktivasi online tersedia pada Production dan QA Preview yang memakai sertifikat produksi.")
            }
            return
        }
        if (mutableState.value.isBusy) return
        viewModelScope.launch {
            mutableState.update { it.copy(isBusy = true, trialResponse = null, message = null) }
            try {
                val entitlement = licenseRepository.refresh()
                if (entitlement.status == LicenseStatus.ACTIVE ||
                    entitlement.status == LicenseStatus.TRIAL_ACTIVE
                ) {
                    mutableState.update {
                        it.copy(message = "Lisensi masih aktif. Perpanjangan dapat dilakukan melalui website.")
                    }
                    return@launch
                }
                val email = mutableState.value.email.trim()
                val hwid = (mutableState.value.hwidResult as? HwidResult.Available)?.hwid
                if (email.isBlank() || !email.contains("@") ||
                    !email.substringAfterLast("@").contains(".") ||
                    email.any { it.isWhitespace() || Character.isISOControl(it) }) {
                    mutableState.update { it.copy(message = "Masukkan alamat email yang valid.") }
                    return@launch
                }
                if (hwid == null) {
                    mutableState.update { it.copy(message = "HWID_UNAVAILABLE. Trial tidak dapat diminta tanpa identitas perangkat yang valid.") }
                    return@launch
                }
                val response = activationApi.requestTrial(email, hwid)
                mutableState.update { it.copy(trialResponse = response) }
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

    fun verifyEmailCode() {
        if (!networkActivationAllowed) {
            mutableState.update {
                it.copy(message = "Verifikasi email tersedia pada Production dan QA Preview.")
            }
            return
        }
        if (mutableState.value.isBusy) return
        viewModelScope.launch {
            mutableState.update { it.copy(isBusy = true, trialResponse = null, message = null) }
            try {
                val email = mutableState.value.email.trim()
                val code = mutableState.value.verificationCode.trim()
                val hwid = (mutableState.value.hwidResult as? HwidResult.Available)?.hwid
                if (email.isBlank() || email.any { Character.isISOControl(it) }) {
                    mutableState.update { it.copy(message = "Masukkan alamat email yang digunakan untuk permintaan trial.") }
                    return@launch
                }
                if (hwid == null) {
                    mutableState.update { it.copy(message = "HWID_UNAVAILABLE. Kode verifikasi tidak dapat dikirim.") }
                    return@launch
                }
                if (code.isBlank() || code.length > 256 ||
                    code.any { it.isWhitespace() || Character.isISOControl(it) }) {
                    mutableState.update { it.copy(message = "Masukkan kode verifikasi yang valid.") }
                    return@launch
                }
                val response = activationApi.verifyCode(email, hwid, code)
                mutableState.update {
                    it.copy(
                        trialResponse = response,
                        verificationCode = if (response.status == LicenseServiceStatus.VERIFIED) "" else it.verificationCode
                    )
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                mutableState.update {
                    it.copy(message = error.message ?: "Kode verifikasi tidak dapat dikirim.")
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
                val email = mutableState.value.email.trim()
                val hwid = (mutableState.value.hwidResult as? HwidResult.Available)?.hwid
                if (email.isBlank() || hwid == null) {
                    mutableState.update { it.copy(message = "Email dan HWID yang valid diperlukan untuk memeriksa status.") }
                    return@launch
                }
                mutableState.update {
                    it.copy(trialResponse = activationApi.checkStatus(email, hwid))
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                mutableState.update {
                    it.copy(message = error.message ?: "Status verifikasi tidak dapat diperiksa.")
                }
            } finally {
                mutableState.update { it.copy(isBusy = false) }
            }
        }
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
            mutableState.update { it.copy(isUpdateBusy = true, updateMessage = "Mengunduh dan memverifikasi APK Production...") }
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
                    updateManager = AndroidAppUpdateManager(context),
                    networkActivationAllowed = networkActivationAllowed
                ) as T
            }
            throw IllegalArgumentException("Unknown ViewModel class: \${modelClass.name}")
        }
    }
}
