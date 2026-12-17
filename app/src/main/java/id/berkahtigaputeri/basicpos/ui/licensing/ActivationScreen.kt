package id.berkahtigaputeri.basicpos.ui.licensing

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import id.berkahtigaputeri.basicpos.data.licensing.HwidResult
import id.berkahtigaputeri.basicpos.data.licensing.LicenseServiceStatus
import id.berkahtigaputeri.basicpos.data.update.VersionManifest
import id.berkahtigaputeri.basicpos.domain.licensing.LicenseEntitlement
import id.berkahtigaputeri.basicpos.domain.licensing.LicenseReminderPolicy
import id.berkahtigaputeri.basicpos.domain.licensing.LicenseStatus
import id.berkahtigaputeri.basicpos.ui.licensing.LicenseStatusPresentation
import id.berkahtigaputeri.basicpos.domain.licensing.LicenseUtcDate
import id.berkahtigaputeri.basicpos.ui.components.BerkahPosSectionHeader
import id.berkahtigaputeri.basicpos.ui.components.BerkahPosTopAppBar
import id.berkahtigaputeri.basicpos.ui.theme.BerkahDimens

@Composable
fun ActivationScreen(
    viewModel: ActivationViewModel,
    onBack: () -> Unit
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val uriHandler = LocalUriHandler.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val importLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) viewModel.importLicenseFile(uri)
    }

    var todayUtc by remember {
        mutableStateOf(LicenseUtcDate.todayUtc(System.currentTimeMillis()))
    }
    DisposableEffect(lifecycleOwner, viewModel) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                todayUtc = LicenseUtcDate.todayUtc(System.currentTimeMillis())
                viewModel.refreshLicense()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            BerkahPosTopAppBar(
                pageTitle = "Lisensi & Aktivasi",
                actions = {
                    TextButton(onClick = onBack) { Text("Kembali") }
                }
            )
        }
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .padding(horizontal = BerkahDimens.screenHorizontal)
                .verticalScroll(rememberScrollState())
                .padding(vertical = BerkahDimens.screenVertical)
                .testTag("licensing.screen"),
            verticalArrangement = Arrangement.spacedBy(BerkahDimens.sectionGap)
        ) {
            LicenseStatusCard(state.entitlement, todayUtc)

            ActivationHwidCard(
                result = state.hwidResult,
                onCopy = {
                    val hwid = (state.hwidResult as? HwidResult.Available)?.hwid
                    if (hwid != null) {
                        val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                        clipboard.setPrimaryClip(ClipData.newPlainText("BERKAH POS HWID v2", hwid))
                    }
                }
            )

            state.message?.let { message ->
                StatusMessage(message = message, error = state.messageIsError)
            }

            state.trialResponse?.let { response ->
                val (title, note, error) = when (response.status) {
                    LicenseServiceStatus.PENDING_VERIFICATION ->
                        Triple(
                            "Periksa email Anda",
                            "Permintaan hanya membuat status menunggu verifikasi. Masa trial tujuh hari belum dimulai.",
                            false
                        )
                    LicenseServiceStatus.VERIFIED ->
                        Triple(
                            "Email berhasil diverifikasi",
                            "Server menerbitkan lisensi dan mengirim file .btplic ke email. Impor file tersebut untuk mengaktifkan aplikasi. HTTP berhasil saja tidak mengaktifkan lisensi lokal.",
                            false
                        )
                    LicenseServiceStatus.TRIAL_ALREADY_USED ->
                        Triple("Trial sudah pernah digunakan", response.message, true)
                    LicenseServiceStatus.EMAIL_NOT_VERIFIED ->
                        Triple("Email belum diverifikasi", response.message, true)
                    LicenseServiceStatus.RATE_LIMITED ->
                        Triple("Batas permintaan tercapai", response.message, true)
                    LicenseServiceStatus.TRIAL_ACTIVE ->
                        Triple("Status server: trial aktif", "Server sudah menerbitkan trial. Impor file .btplic yang dikirim ke email agar aplikasi mengaktifkan entitlement lokal.\n${response.message}", false)
                    LicenseServiceStatus.ACTIVE ->
                        Triple("Status server: lisensi aktif", "Impor atau perbarui file .btplic yang dikirim ke email agar entitlement lokal diperbarui.\n${response.message}", false)
                    LicenseServiceStatus.EXPIRED ->
                        Triple("Status server: lisensi kedaluwarsa", response.message, true)
                    LicenseServiceStatus.NOT_FOUND ->
                        Triple("Permintaan tidak ditemukan", response.message, true)
                    LicenseServiceStatus.UNKNOWN_ERROR ->
                        Triple("Layanan lisensi tidak tersedia", response.message, true)
                    else -> Triple("Status layanan lisensi", response.message, false)
                }
                StatusCard(title, note + "\n" + response.message, error)
            }

            TrialActivationCard(
                state = state,
                onEmailChanged = viewModel::onEmailChanged,
                onCodeChanged = viewModel::onVerificationCodeChanged,
                onRequest = viewModel::requestFreeTrial,
                onVerify = viewModel::verifyEmailCode,
                onCheck = viewModel::checkTrialStatus
            )

            LicenseImportCard(
                pastedLicense = state.pastedLicense,
                isBusy = state.isBusy,
                onLicenseChanged = viewModel::onPastedLicenseChanged,
                onPasteFromClipboard = {
                    val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                    val content = clipboard.primaryClip?.getItemAt(0)?.coerceToText(context)?.toString()
                    if (!content.isNullOrBlank()) viewModel.onPastedLicenseChanged(content)
                },
                onActivate = viewModel::pasteAndActivateLicense,
                onImportFile = { importLauncher.launch(arrayOf("*/*")) }
            )

            PurchaseAndRenewalCard(
                email = state.email,
                hwidResult = state.hwidResult,
                onPurchase = {
                    val hwid = (state.hwidResult as? HwidResult.Available)?.hwid
                    if (hwid != null) uriHandler.openUri(LicensePurchaseLinkBuilder.build(state.email, hwid))
                },
                onRenew = {
                    val hwid = (state.hwidResult as? HwidResult.Available)?.hwid
                    if (hwid != null) uriHandler.openUri(LicensePurchaseLinkBuilder.build(state.email, hwid))
                }
            )

            ProductionUpdateCard(
                availableUpdate = state.availableUpdate,
                downloaded = state.downloadedUpdate != null,
                message = state.updateMessage,
                isBusy = state.isUpdateBusy,
                onCheck = viewModel::checkForProductionUpdate,
                onDownload = viewModel::downloadAvailableUpdate,
                onInstall = viewModel::installDownloadedUpdate
            )

            Text(
                text = "Data produk, stok, transaksi, laporan, analitik, dan backup tetap tersimpan lokal. Koneksi internet hanya digunakan saat Anda meminta aktivasi, memeriksa status verifikasi, atau memeriksa/mengunduh pembaruan Production.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Text(
                text = "Produk tunggal: BERKAH POS COMPLETE. Bulanan Rp99.900 / 30 hari • Tahunan Rp999.000 / 365 hari. Trial gratis tujuh hari hanya diterbitkan server setelah verifikasi email.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

@Composable
fun LicenseReminderBanner(
    entitlement: LicenseEntitlement,
    onOpenLicensing: () -> Unit
) {
    var reminderTodayUtc by remember {
        mutableStateOf(LicenseUtcDate.todayUtc(System.currentTimeMillis()))
    }
    val reminderLifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(reminderLifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                reminderTodayUtc = LicenseUtcDate.todayUtc(System.currentTimeMillis())
            }
        }
        reminderLifecycleOwner.lifecycle.addObserver(observer)
        onDispose { reminderLifecycleOwner.lifecycle.removeObserver(observer) }
    }
    val reminder = remember(entitlement, reminderTodayUtc) {
        LicenseReminderPolicy.reminderFor(entitlement, reminderTodayUtc)
    } ?: return
    Surface(
        color = MaterialTheme.colorScheme.secondaryContainer,
        contentColor = MaterialTheme.colorScheme.onSecondaryContainer
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(reminder.title, style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold)
                Text(reminder.message, style = MaterialTheme.typography.bodySmall)
            }
            TextButton(onClick = onOpenLicensing) { Text("Lisensi") }
        }
    }
}

@Composable
private fun LicenseStatusCard(entitlement: LicenseEntitlement, todayUtc: String) {
    Card(
        modifier = Modifier.fillMaxWidth().testTag("licensing.status"),
        shape = MaterialTheme.shapes.large,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
    ) {
        Column(
            modifier = Modifier.padding(BerkahDimens.cardPadding),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            BerkahPosSectionHeader(
                title = "Status lisensi",
                supportingText = "BERKAH POS COMPLETE"
            )
            Text(LicenseStatusPresentation.label(entitlement.status), style = MaterialTheme.typography.titleMedium)
            Text(
                entitlement.message,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            entitlement.payload?.let { payload ->
                Text("Paket: \${payload.plan}")
                Text("Aktif sampai: \${entitlement.activeUntilUtc ?: "tidak tersedia"}")
                val days = LicenseUtcDate.daysBetween(todayUtc, payload.exp)
                if (days != null) {
                    Text(
                        if (days > 0) "Sisa masa aktif: $days hari"
                        else if (days == 0L) "Hari ini adalah tanggal pertama terkunci"
                        else "Lisensi telah melewati tanggal pertama terkunci"
                    )
                }
            }
            Text(
                "Tanggal lisensi memakai kalender UTC. Di WIB, tanggal UTC berganti pukul 07:00; penguncian tidak selalu dimulai pukul 00:00 WIB.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

@Composable
private fun ActivationHwidCard(
    result: HwidResult,
    onCopy: () -> Unit
) {
    Card(
        modifier = Modifier.fillMaxWidth().testTag("licensing.hwid"),
        shape = MaterialTheme.shapes.large,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
    ) {
        Column(
            modifier = Modifier.padding(BerkahDimens.cardPadding),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            BerkahPosSectionHeader(
                title = "Identitas perangkat",
                supportingText = "HWID v2 digunakan untuk mengikat lisensi ke perangkat ini."
            )
            when (result) {
                is HwidResult.Available -> {
                    Text(result.hwid, style = MaterialTheme.typography.bodySmall)
                    OutlinedButton(onClick = onCopy, modifier = Modifier.testTag("licensing.copy-hwid")) {
                        Text("Salin HWID")
                    }
                }
                is HwidResult.Unavailable -> {
                    Text("HWID_UNAVAILABLE • \${result.component}", color = MaterialTheme.colorScheme.error)
                    Text(result.reason, style = MaterialTheme.typography.bodySmall)
                    Text(
                        "Aplikasi tidak membuat atau mengganti HWID dengan nilai lain.",
                        style = MaterialTheme.typography.bodySmall
                    )
                }
            }
        }
    }
}

@Composable
private fun TrialActivationCard(
    state: ActivationUiState,
    onEmailChanged: (String) -> Unit,
    onCodeChanged: (String) -> Unit,
    onRequest: () -> Unit,
    onVerify: () -> Unit,
    onCheck: () -> Unit
) {
    val isActive = state.entitlement.status == LicenseStatus.ACTIVE ||
        state.entitlement.status == LicenseStatus.TRIAL_ACTIVE
    val hwidAvailable = state.hwidResult is HwidResult.Available
    Card(
        modifier = Modifier.fillMaxWidth().testTag("licensing.trial"),
        shape = MaterialTheme.shapes.large,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
    ) {
        Column(
            modifier = Modifier.padding(BerkahDimens.cardPadding),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            BerkahPosSectionHeader(
                title = "Aktivasi pertama",
                supportingText = "Trial gratis 7 hari hanya dimulai setelah email diverifikasi oleh server."
            )
            OutlinedTextField(
                value = state.email,
                onValueChange = onEmailChanged,
                modifier = Modifier.fillMaxWidth().testTag("licensing.email"),
                enabled = !state.isBusy,
                singleLine = true,
                label = { Text("Email") },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email)
            )
            Button(
                onClick = onRequest,
                modifier = Modifier.fillMaxWidth().testTag("licensing.request-trial"),
                enabled = !state.isBusy && !isActive && hwidAvailable
            ) {
                Text("Mulai Trial Gratis 7 Hari")
            }
            Text(
                "Permintaan awal hanya membuat status menunggu verifikasi. Membuka tautan email (GET) tidak memulai trial; trial dimulai setelah konfirmasi POST dengan kode satu kali.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            OutlinedTextField(
                value = state.verificationCode,
                onValueChange = onCodeChanged,
                modifier = Modifier.fillMaxWidth().testTag("licensing.verification-code"),
                enabled = !state.isBusy && hwidAvailable,
                singleLine = true,
                label = { Text("Kode verifikasi email") }
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(
                    onClick = onVerify,
                    modifier = Modifier.weight(1f).testTag("licensing.verify-code"),
                    enabled = !state.isBusy && state.verificationCode.isNotBlank() && hwidAvailable
                ) { Text("Verifikasi kode") }
                OutlinedButton(
                    onClick = onCheck,
                    modifier = Modifier.weight(1f).testTag("licensing.check-status"),
                    enabled = !state.isBusy && state.email.isNotBlank() && hwidAvailable
                ) { Text("Periksa status") }
            }
            if (state.isBusy) {
                Text("Memproses permintaan...", style = MaterialTheme.typography.bodySmall)
            }
        }
    }
}

@Composable
private fun LicenseImportCard(
    pastedLicense: String,
    isBusy: Boolean,
    onLicenseChanged: (String) -> Unit,
    onPasteFromClipboard: () -> Unit,
    onActivate: () -> Unit,
    onImportFile: () -> Unit
) {
    Card(
        modifier = Modifier.fillMaxWidth().testTag("licensing.import"),
        shape = MaterialTheme.shapes.large,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
    ) {
        Column(
            modifier = Modifier.padding(BerkahDimens.cardPadding),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            BerkahPosSectionHeader(
                title = "Impor lisensi",
                supportingText = "Gunakan file .btplic yang dikirim setelah email diverifikasi atau pembayaran terkonfirmasi."
            )
            OutlinedTextField(
                value = pastedLicense,
                onValueChange = onLicenseChanged,
                modifier = Modifier.fillMaxWidth().testTag("licensing.license-content"),
                enabled = !isBusy,
                minLines = 2,
                maxLines = 5,
                label = { Text("Konten .btplic") }
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(
                    onClick = onPasteFromClipboard,
                    modifier = Modifier.weight(1f).testTag("licensing.paste"),
                    enabled = !isBusy
                ) { Text("Tempel Lisensi") }
                OutlinedButton(
                    onClick = onImportFile,
                    modifier = Modifier.weight(1f).testTag("licensing.import-file"),
                    enabled = !isBusy
                ) { Text("Import File Lisensi") }
            }
            Button(
                onClick = onActivate,
                modifier = Modifier.fillMaxWidth().testTag("licensing.activate"),
                enabled = !isBusy && pastedLicense.isNotBlank()
            ) {
                Text("Validasi dan Aktifkan")
            }
            Text(
                "Tanda tangan Ed25519, HWID, tanggal, dan payload tetap divalidasi oleh LicenseManager. Konten yang tidak valid tidak disimpan sebagai lisensi.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

@Composable
private fun PurchaseAndRenewalCard(
    email: String,
    hwidResult: HwidResult,
    onPurchase: () -> Unit,
    onRenew: () -> Unit
) {
    val available = hwidResult is HwidResult.Available
    Card(
        modifier = Modifier.fillMaxWidth().testTag("licensing.purchase"),
        shape = MaterialTheme.shapes.large,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
    ) {
        Column(
            modifier = Modifier.padding(BerkahDimens.cardPadding),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            BerkahPosSectionHeader(
                title = "Pembelian dan perpanjangan",
                supportingText = "Satu produk: BERKAH POS COMPLETE. Pembelian dan perpanjangan dilakukan di website."
            )
            Text("Bulanan: Rp99.900 untuk 30 hari")
            Text("Tahunan: Rp999.000 untuk 365 hari")
            Text(
                "Pembayaran bersifat prabayar. Tidak ada debit otomatis atau perpanjangan berulang.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Button(
                onClick = onPurchase,
                modifier = Modifier.fillMaxWidth().testTag("licensing.buy"),
                enabled = available && email.isNotBlank()
            ) { Text("Download / Beli Lisensi") }
            OutlinedButton(
                onClick = onRenew,
                modifier = Modifier.fillMaxWidth().testTag("licensing.renew"),
                enabled = available && email.isNotBlank()
            ) { Text("Perpanjang Lisensi") }
            if (!available) {
                Text("HWID belum tersedia; tautan pembelian dengan identitas perangkat dinonaktifkan.")
            }
        }
    }
}

@Composable
private fun ProductionUpdateCard(
    availableUpdate: VersionManifest?,
    downloaded: Boolean,
    message: String?,
    isBusy: Boolean,
    onCheck: () -> Unit,
    onDownload: () -> Unit,
    onInstall: () -> Unit
) {
    Card(
        modifier = Modifier.fillMaxWidth().testTag("licensing.updates"),
        shape = MaterialTheme.shapes.large,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
    ) {
        Column(
            modifier = Modifier.padding(BerkahDimens.cardPadding),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            BerkahPosSectionHeader(
                title = "Pembaruan aplikasi",
                supportingText = "Manifest publik hanya menunjuk Production Signed APK dan checksum final setelah signing."
            )
            Button(
                onClick = onCheck,
                modifier = Modifier.fillMaxWidth().testTag("licensing.check-update"),
                enabled = !isBusy
            ) { Text("Periksa Pembaruan Production") }
            message?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
            availableUpdate?.let { manifest ->
                Text("Versi tersedia: \${manifest.versionName}", fontWeight = FontWeight.SemiBold)
                Text(manifest.releaseNotes, style = MaterialTheme.typography.bodySmall)
                Button(
                    onClick = onDownload,
                    modifier = Modifier.fillMaxWidth().testTag("licensing.download-update"),
                    enabled = !isBusy && !downloaded
                ) { Text("Download APK Production") }
            }
            if (downloaded) {
                Button(
                    onClick = onInstall,
                    modifier = Modifier.fillMaxWidth().testTag("licensing.install-update"),
                    enabled = !isBusy
                ) { Text("Pasang Pembaruan") }
            }
            Text(
                "QA Preview tidak menerima pembaruan otomatis dari manifest Production. Unduhan disimpan privat, SHA-256 dan sertifikat diperiksa, lalu Android tetap meminta konfirmasi pemasangan.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

@Composable
private fun StatusMessage(message: String, error: Boolean) {
    StatusCard(
        title = if (error) "Informasi" else "Berhasil",
        message = message,
        error = error
    )
}

@Composable
private fun StatusCard(title: String, message: String, error: Boolean) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        color = if (error) MaterialTheme.colorScheme.errorContainer else MaterialTheme.colorScheme.tertiaryContainer,
        shape = MaterialTheme.shapes.medium
    ) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(title, fontWeight = FontWeight.SemiBold)
            Text(message, style = MaterialTheme.typography.bodySmall)
        }
    }
}


