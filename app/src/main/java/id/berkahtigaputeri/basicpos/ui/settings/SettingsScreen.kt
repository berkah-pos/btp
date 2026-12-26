package id.berkahtigaputeri.basicpos.ui.settings

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.selection.toggleable

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.Switch
import id.berkahtigaputeri.basicpos.ui.components.BerkahPosSectionHeader
import id.berkahtigaputeri.basicpos.ui.components.BerkahPosTopAppBar
import id.berkahtigaputeri.basicpos.ui.settings.BluetoothPrinterSettingsSection
import id.berkahtigaputeri.basicpos.ui.settings.BluetoothPrinterViewModel
import id.berkahtigaputeri.basicpos.ui.theme.BerkahDimens
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.testTag
import id.berkahtigaputeri.basicpos.BuildConfig
import androidx.compose.ui.unit.dp
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import id.berkahtigaputeri.basicpos.domain.model.StoreProfile
import id.berkahtigaputeri.basicpos.ui.payment.LocalQrisImage

private enum class LegalDocument { PRIVACY, TERMS }

@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(
    viewModel: SettingsViewModel,
    printerViewModel: BluetoothPrinterViewModel? = null,
    isDemoMode: Boolean,
    isDarkTheme: Boolean,
    onDarkThemeChange: (Boolean) -> Unit,
    onEnterDemoMode: () -> Unit,
    onResetDemoMode: () -> Unit,
    onExitDemoMode: () -> Unit,
    onOpenLicensing: () -> Unit
) {
    val profile by viewModel.profile.collectAsStateWithLifecycle()
    val message by viewModel.message.collectAsStateWithLifecycle()
    val saving by viewModel.isSaving.collectAsStateWithLifecycle()
    val backupBusy by viewModel.isBackupBusy.collectAsStateWithLifecycle()
    val lowStockThreshold by viewModel.lowStockThreshold.collectAsStateWithLifecycle()
    val staticQris by viewModel.staticQrisConfiguration.collectAsStateWithLifecycle()
    val uriHandler = LocalUriHandler.current

    var showRestoreConfirmation by remember { mutableStateOf(false) }
    var showExportPasswordDialog by remember { mutableStateOf(false) }
    var showRestorePasswordDialog by remember { mutableStateOf(false) }
    var exportBackupPassword by remember { mutableStateOf("") }
    var confirmExportBackupPassword by remember { mutableStateOf("") }
    var pendingExportBackupPassword by remember { mutableStateOf<CharArray?>(null) }
    var restoreBackupPassword by remember { mutableStateOf("") }
    var backupPasswordError by remember { mutableStateOf<String?>(null) }
    var selectedRestoreUri by remember { mutableStateOf<android.net.Uri?>(null) }
    var showDemoResetConfirmation by remember { mutableStateOf(false) }
    var showQrisEnableConfirmation by remember { mutableStateOf(false) }

    val exportBackupLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/octet-stream")
    ) { uri ->
        val password = pendingExportBackupPassword
        if (uri != null && password != null) {
            viewModel.exportBackup(uri, password)
        } else {
            password?.fill('\u0000')
        }
        pendingExportBackupPassword = null
        exportBackupPassword = ""
        confirmExportBackupPassword = ""
    }
    val importBackupLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            selectedRestoreUri = uri
            restoreBackupPassword = ""
            backupPasswordError = null
            showRestorePasswordDialog = true
        }
    }
    var qrisMerchantName by remember { mutableStateOf("") }
    var qrisMerchantId by remember { mutableStateOf("") }
    val qrisImageLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) viewModel.saveStaticQris(uri, qrisMerchantName, qrisMerchantId)
    }

    var storeName by remember { mutableStateOf("") }
    var ownerName by remember { mutableStateOf("") }
    var address by remember { mutableStateOf("") }
    var phoneNumber by remember { mutableStateOf("") }
    var receiptFooter by remember { mutableStateOf("") }
    var validationMessage by remember { mutableStateOf<String?>(null) }
    var lowStockThresholdText by remember { mutableStateOf("5") }
    var thresholdValidationMessage by remember { mutableStateOf<String?>(null) }
    var legalDocument by remember { mutableStateOf<LegalDocument?>(null) }

    LaunchedEffect(lowStockThreshold) {
        lowStockThresholdText = lowStockThreshold.toString()
    }

    LaunchedEffect(staticQris.merchantName) {
        qrisMerchantName = staticQris.merchantName
    }

    LaunchedEffect(staticQris.merchantId) {
        qrisMerchantId = staticQris.merchantId.orEmpty()
    }

    LaunchedEffect(profile) {
        storeName = profile?.storeName.orEmpty()
        ownerName = profile?.ownerName.orEmpty()
        address = profile?.address.orEmpty()
        phoneNumber = profile?.phoneNumber.orEmpty()
        receiptFooter = profile?.receiptFooter.orEmpty()
    }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        topBar = { BerkahPosTopAppBar(pageTitle = "Pengaturan") }
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .padding(horizontal = BerkahDimens.screenHorizontal)
                .verticalScroll(rememberScrollState())
                .padding(
                    top = BerkahDimens.screenVertical,
                    bottom = BerkahDimens.screenVertical + 16.dp
                )
                .testTag("settings.list"),
            verticalArrangement = Arrangement.spacedBy(BerkahDimens.sectionGap)
        ) {
            Card(
                modifier = Modifier.fillMaxWidth().testTag("settings.section.license"),
                shape = MaterialTheme.shapes.large,
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
            ) {
                Column(
                    modifier = Modifier.padding(BerkahDimens.cardPadding),
                    verticalArrangement = Arrangement.spacedBy(BerkahDimens.componentGap)
                ) {
                    BerkahPosSectionHeader(
                        title = "Lisensi dan aktivasi",
                        supportingText = "Periksa status BERKAH POS COMPLETE, aktivasi trial terverifikasi, impor lisensi, perpanjangan, dan pembaruan Production."
                    )
                    OutlinedButton(
                        onClick = onOpenLicensing,
                        modifier = Modifier.fillMaxWidth().testTag("settings.open-licensing")
                    ) {
                        Text("Lisensi & Aktivasi")
                    }
                }
            }

            Card(
                modifier = Modifier.fillMaxWidth().testTag("settings.section.appearance"),
                shape = MaterialTheme.shapes.large,
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
            ) {
                Column(
                    modifier = Modifier.padding(BerkahDimens.cardPadding),
                    verticalArrangement = Arrangement.spacedBy(BerkahDimens.componentGap)
                ) {
                    BerkahPosSectionHeader(
                        title = "Tampilan aplikasi",
                        supportingText = "Pilih tema yang nyaman. Pilihan disimpan di perangkat dan berlaku untuk seluruh menu BERKAH POS."
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        if (isDarkTheme) {
                            OutlinedButton(
                                onClick = { onDarkThemeChange(false) },
                                modifier = Modifier.weight(1f).testTag("settings.theme.light")
                            ) { Text("☀ Terang") }
                            Button(
                                onClick = { onDarkThemeChange(true) },
                                modifier = Modifier.weight(1f).testTag("settings.theme.dark")
                            ) { Text("☾ Gelap") }
                        } else {
                            Button(
                                onClick = { onDarkThemeChange(false) },
                                modifier = Modifier.weight(1f).testTag("settings.theme.light")
                            ) { Text("☀ Terang") }
                            OutlinedButton(
                                onClick = { onDarkThemeChange(true) },
                                modifier = Modifier.weight(1f).testTag("settings.theme.dark")
                            ) { Text("☾ Gelap") }
                        }
                    }
                    Text(
                        if (isDarkTheme) "Tema aktif: Dark Premium" else "Tema aktif: Light Premium",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.primary
                    )
                }
            }

            Card(
                modifier = Modifier.fillMaxWidth().testTag("settings.section.demo"),
                shape = MaterialTheme.shapes.large,
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
            ) {
                Column(
                    modifier = Modifier.padding(BerkahDimens.cardPadding),
                    verticalArrangement = Arrangement.spacedBy(BerkahDimens.componentGap)
                ) {
                    BerkahPosSectionHeader(
                        title = "Mode demonstrasi AI Insight",
                        supportingText = "Database demonstrasi dipisahkan dari data usaha utama."
                    )
                    Text(
                        if (isDemoMode) {
                            "Anda sedang menggunakan database demo terpisah. Data sintetis produk, transaksi, stok, profil, dan preferensi tidak bercampur dengan usaha utama. Akses Kasir, checkout, dan operasi tulis tetap mengikuti pemeriksaan lisensi aktif dan jam tepercaya."
                        } else {
                            "Jelajahi dashboard, katalog, dan histori transaksi sintetis serta AI Insight Level 1–2 dengan 24 produk dan 120 hari data contoh. Akses Kasir, checkout, dan operasi tulis tetap memerlukan lisensi aktif serta jam tepercaya; mode demo tidak melewati pemeriksaan tersebut. Data usaha utama tetap terpisah dan tidak diubah."
                        },
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    if (isDemoMode) {
                        OutlinedButton(
                            onClick = { showDemoResetConfirmation = true },
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text("Reset data demonstrasi")
                        }
                        TextButton(
                            onClick = onExitDemoMode,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text("Keluar dari mode demo")
                        }
                    } else {
                        Button(
                            onClick = onEnterDemoMode,
                            modifier = Modifier.fillMaxWidth(),
                            enabled = !backupBusy && !saving
                        ) {
                            Text("Mulai demonstrasi AI Insight")
                        }
                    }
                }
            }

            Card(
                modifier = Modifier.fillMaxWidth().testTag("settings.section.qris"),
                shape = MaterialTheme.shapes.large,
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
            ) {
                Column(
                    modifier = Modifier.padding(BerkahDimens.cardPadding),
                    verticalArrangement = Arrangement.spacedBy(BerkahDimens.componentGap)
                ) {
                    BerkahPosSectionHeader(title = "Pembayaran QRIS Statis")
                    Text(
                        if (isDemoMode) {
                            "Pembayaran QRIS nyata dinonaktifkan selama mode demonstrasi. Gunakan data sintetis hanya untuk menguji alur POS."
                        } else {
                            "Gunakan QRIS MPM Statis resmi yang terdaftar untuk usaha ini. Pelanggan memasukkan nominal transaksi pada aplikasi pembayaran yang mendukung QRIS."
                        },
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    if (isDemoMode) {
                        Text(
                            "Keluar dari mode demo untuk mengatur QRIS merchant.",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.secondary
                        )
                    } else {
                        OutlinedTextField(
                            value = qrisMerchantName,
                            onValueChange = { qrisMerchantName = it.take(100) },
                            modifier = Modifier.fillMaxWidth().testTag("settings.qris.merchant"),
                            singleLine = true,
                            enabled = !saving && !backupBusy,
                            label = { Text("Nama merchant sesuai data pendaftaran QRIS") }
                        )
                        OutlinedTextField(
                            value = qrisMerchantId,
                            onValueChange = { qrisMerchantId = it.take(64) },
                            modifier = Modifier.fillMaxWidth().testTag("settings.qris.merchantId"),
                            singleLine = true,
                            enabled = !saving && !backupBusy,
                            label = { Text("MID (opsional)") },
                            supportingText = {
                                Text(
                                    "Digunakan hanya untuk membandingkan identitas merchant pada statement provider saat rekonsiliasi, jika statement menyertakan MID."
                                )
                            }
                        )
                        OutlinedButton(
                            onClick = { qrisImageLauncher.launch(arrayOf("image/png", "image/jpeg", "image/webp")) },
                            modifier = Modifier.fillMaxWidth().testTag("settings.qris.upload"),
                            enabled = !saving && !backupBusy && qrisMerchantName.isNotBlank()
                        ) {
                            Text(if (staticQris.isConfigured) "Ganti QRIS resmi merchant" else "Unggah QRIS resmi merchant")
                        }
                        staticQris.qrImagePath?.let { imagePath ->
                            LocalQrisImage(
                                imagePath = imagePath,
                                contentDescription = "QRIS Statis merchant ${staticQris.merchantName}",
                                modifier = Modifier.fillMaxWidth(),
                                testTag = "settings.qris.preview"
                            )
                        }
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .toggleable(
                                    value = staticQris.enabled && staticQris.isConfigured,
                                    enabled = !saving && !backupBusy && staticQris.isConfigured,
                                    role = Role.Switch,
                                    onValueChange = { enabled ->
                                        if (enabled) {
                                            showQrisEnableConfirmation = true
                                        } else {
                                            viewModel.setStaticQrisEnabled(false)
                                        }
                                    }
                                )
                                .testTag("settings.qris.enabled"),
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text("Aktifkan QRIS di Kasir", style = MaterialTheme.typography.bodyLarge)
                                Text(
                                    when {
                                        !staticQris.isConfigured -> "Unggah gambar QRIS dan nama merchant terlebih dahulu."
                                        staticQris.enabled -> "QRIS Statis tersedia sebagai metode pembayaran."
                                        else -> "QRIS tersimpan tetapi belum tersedia di Kasir."
                                    },
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            Switch(
                                checked = staticQris.enabled && staticQris.isConfigured,
                                onCheckedChange = null,
                                modifier = Modifier.testTag("settings.qris.enabled.control"),
                                enabled = !saving && !backupBusy && staticQris.isConfigured
                            )
                        }
                        if (staticQris.isConfigured) {
                            TextButton(
                                onClick = viewModel::removeStaticQris,
                                enabled = !saving && !backupBusy,
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Text("Hapus QRIS dari perangkat")
                            }
                        }
                        Text(
                            "File disimpan hanya pada perangkat ini. BERKAH POS tidak menghubungi penyedia QRIS dan tidak memverifikasi pembayaran otomatis. Setelah pelanggan membayar, periksa transaksi berhasil melalui kanal resmi merchant pada penyedia QRIS sebelum menekan konfirmasi di Kasir. Screenshot pelanggan bukan bukti dana diterima.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error
                        )
                    }
                }
            }

            printerViewModel?.let { printer ->
                BluetoothPrinterSettingsSection(viewModel = printer)
            }

            Card(
                modifier = Modifier.fillMaxWidth().testTag("settings.section.profile"),
                shape = MaterialTheme.shapes.large,
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
            ) {
                Column(
                    modifier = Modifier.padding(BerkahDimens.cardPadding),
                    verticalArrangement = Arrangement.spacedBy(BerkahDimens.componentGap)
                ) {
                    BerkahPosSectionHeader(
                        title = "Profil usaha",
                        supportingText = "Informasi ini digunakan pada data toko dan struk transaksi."
                    )
            OutlinedTextField(
                value = storeName,
                onValueChange = { storeName = it; validationMessage = null },
                modifier = Modifier.fillMaxWidth().testTag("settings.profile.storeName"),
                enabled = !backupBusy,
                singleLine = true,
                shape = MaterialTheme.shapes.medium,
                label = { Text("Nama toko *") }
            )
            OutlinedTextField(
                value = ownerName,
                onValueChange = { ownerName = it },
                modifier = Modifier.fillMaxWidth().testTag("settings.profile.ownerName"),
                enabled = !backupBusy,
                singleLine = true,
                shape = MaterialTheme.shapes.medium,
                label = { Text("Nama pemilik (opsional)") }
            )
            OutlinedTextField(
                value = address,
                onValueChange = { address = it },
                modifier = Modifier.fillMaxWidth().testTag("settings.profile.address"),
                enabled = !backupBusy,
                shape = MaterialTheme.shapes.medium,
                label = { Text("Alamat (opsional)") }
            )
            OutlinedTextField(
                value = phoneNumber,
                onValueChange = { phoneNumber = it },
                modifier = Modifier.fillMaxWidth().testTag("settings.profile.phone"),
                enabled = !backupBusy,
                singleLine = true,
                shape = MaterialTheme.shapes.medium,
                label = { Text("Nomor telepon (opsional)") }
            )
            OutlinedTextField(
                value = receiptFooter,
                onValueChange = { receiptFooter = it },
                modifier = Modifier.fillMaxWidth().testTag("settings.profile.receiptFooter"),
                enabled = !backupBusy,
                shape = MaterialTheme.shapes.medium,
                label = { Text("Catatan bawah struk (opsional)") }
            )
            if (validationMessage != null) {
                Text(
                    validationMessage!!,
                    modifier = Modifier.semantics { liveRegion = LiveRegionMode.Assertive },
                    color = MaterialTheme.colorScheme.error
                )
            }
            Button(
                onClick = {
                    if (storeName.isBlank()) {
                        validationMessage = "Nama toko wajib diisi."
                    } else {
                        viewModel.saveProfile(
                            StoreProfile(
                                storeName = storeName,
                                ownerName = ownerName,
                                address = address,
                                phoneNumber = phoneNumber,
                                receiptFooter = receiptFooter
                            )
                        )
                    }
                },
                modifier = Modifier.fillMaxWidth()
                    .heightIn(min = BerkahDimens.minimumTouchTarget)
                    .testTag("settings.profile.save"),
                shape = MaterialTheme.shapes.medium,
                enabled = !saving && !backupBusy
            ) {
                if (saving) {
                    CircularProgressIndicator(
                        modifier = Modifier.semantics {
                            contentDescription = "Menyimpan profil toko"
                        }
                    )
                } else {
                    Text("Simpan profil toko")
                }
                }
            }
            }

            if (message != null) {
                Card(
                    modifier = Modifier.fillMaxWidth()
                        .semantics { liveRegion = LiveRegionMode.Polite },
                    shape = MaterialTheme.shapes.large,
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer)
                ) {
                    Column(modifier = Modifier.padding(BerkahDimens.cardPadding)) {
                        Text(message!!)
                        TextButton(onClick = viewModel::dismissMessage) {
                            Text("Tutup")
                        }
                    }
                }
            }

            Card(
                modifier = Modifier.fillMaxWidth().testTag("settings.section.about"),
                shape = MaterialTheme.shapes.large,
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
            ) {
                Column(
                    modifier = Modifier.padding(BerkahDimens.cardPadding),
                    verticalArrangement = Arrangement.spacedBy(BerkahDimens.compactGap)
                ) {
                    BerkahPosSectionHeader(title = "Tentang BERKAH POS")
                    Text("BERKAH TIGA PUTERI", style = MaterialTheme.typography.titleLarge)
                    Text(
                        "Pemilik dan pengelola aplikasi BERKAH POS. Fungsi POS harian berjalan lokal tanpa akun kasir. Aktivasi lisensi dan pembaruan Production adalah alur online terpisah yang hanya memakai koneksi saat diminta pengguna; data POS tetap lokal.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    TextButton(onClick = { uriHandler.openUri(BuildConfig.WEBSITE_URL) }) {
                        Text("Website resmi: berkahtigaputeri.co.id")
                    }
                    if (BuildConfig.SUPPORT_EMAIL.isNotBlank()) {
                        TextButton(onClick = { uriHandler.openUri("mailto:" + BuildConfig.SUPPORT_EMAIL) }) {
                            Text("Email resmi: ${BuildConfig.SUPPORT_EMAIL}")
                        }
                    }
                    TextButton(onClick = { uriHandler.openUri("tel:" + BuildConfig.SUPPORT_PHONE) }) {
                        Text("Telepon resmi: ${BuildConfig.SUPPORT_PHONE}")
                    }
                }
            }

            Card(
                modifier = Modifier.fillMaxWidth().testTag("settings.section.stock"),
                shape = MaterialTheme.shapes.large,
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
            ) {
                Column(
                    modifier = Modifier.padding(BerkahDimens.cardPadding),
                    verticalArrangement = Arrangement.spacedBy(BerkahDimens.componentGap)
                ) {
                    BerkahPosSectionHeader(
                        title = "Pengaturan stok",
                        supportingText = "Produk pada atau di bawah ambang ini akan ditandai sebagai stok rendah."
                    )
            OutlinedTextField(
                value = lowStockThresholdText,
                onValueChange = {
                    lowStockThresholdText = it.filter(Char::isDigit)
                    thresholdValidationMessage = null
                },
                modifier = Modifier.fillMaxWidth().testTag("settings.stock.threshold"),
                enabled = !backupBusy,
                singleLine = true,
                shape = MaterialTheme.shapes.medium,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                label = { Text("Ambang stok rendah (unit)") }
            )
            if (thresholdValidationMessage != null) {
                Text(
                    thresholdValidationMessage!!,
                    modifier = Modifier.semantics { liveRegion = LiveRegionMode.Assertive },
                    color = MaterialTheme.colorScheme.error,
                    style = MaterialTheme.typography.bodySmall
                )
            }
            Button(
                onClick = {
                    val parsed = lowStockThresholdText.toLongOrNull()
                    when {
                        parsed == null -> thresholdValidationMessage = "Masukkan angka antara 0 dan 1.000.000."
                        parsed !in 0L..1_000_000L -> thresholdValidationMessage = "Ambang stok harus antara 0 dan 1.000.000."
                        else -> viewModel.saveLowStockThreshold(parsed)
                    }
                },
                modifier = Modifier.fillMaxWidth()
                    .heightIn(min = BerkahDimens.minimumTouchTarget)
                    .testTag("settings.stock.save"),
                shape = MaterialTheme.shapes.medium,
                enabled = !backupBusy && lowStockThresholdText.toLongOrNull()?.let { it in 0L..1_000_000L } == true
            ) {
                Text("Simpan pengaturan stok")
            }
                }
            }

            Card(
                modifier = Modifier.fillMaxWidth().testTag("settings.section.backup"),
                shape = MaterialTheme.shapes.large,
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
            ) {
                Column(
                    modifier = Modifier.padding(BerkahDimens.cardPadding),
                    verticalArrangement = Arrangement.spacedBy(BerkahDimens.componentGap)
                ) {
                    BerkahPosSectionHeader(
                        title = "Backup dan pemulihan",
                        supportingText = "Ekspor dan pulihkan backup POS lokal melalui file terenkripsi."
                    )
                    Surface(
                        modifier = Modifier.fillMaxWidth(),
                        shape = MaterialTheme.shapes.large,
                        color = MaterialTheme.colorScheme.errorContainer
                    ) {
                        Text(
                            "Backup baru disimpan sebagai file .btpbackup terenkripsi AES-256-GCM. Kunci diturunkan dari kata sandi pilihan Anda menggunakan PBKDF2-HMAC-SHA256 600.000 iterasi. Kata sandi 12–128 karakter tidak disimpan dan tidak dapat dipulihkan. Isi backup memakai JSON BERKAH_POS_BACKUP schema versi 10 (maks. 25 MiB); pemulihan mendukung versi 2–10. File JSON lama tetap dapat dipulihkan tetapi tidak dienkripsi. Backup mencakup profil toko, katalog/stok dan nilai persediaan, transaksi/item/status pembayaran, pembelian, beban, penyesuaian, retur, data statement/rekonsiliasi QRIS, dan ambang stok rendah. Konfigurasi/gambar QRIS merchant serta pilihan tema tidak termasuk. Simpan file dan kata sandinya secara terpisah di lokasi tepercaya.",
                            modifier = Modifier.padding(BerkahDimens.cardPadding)
                                .testTag("settings.backup.disclosure"),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onErrorContainer
                        )
                    }
                    Column(verticalArrangement = Arrangement.spacedBy(BerkahDimens.compactGap)) {
                        Button(
                            onClick = {
                                backupPasswordError = null
                                exportBackupPassword = ""
                                confirmExportBackupPassword = ""
                                showExportPasswordDialog = true
                            },
                            modifier = Modifier.fillMaxWidth()
                                .heightIn(min = BerkahDimens.minimumTouchTarget)
                                .testTag("settings.backup.export"),
                            shape = MaterialTheme.shapes.medium,
                            enabled = !backupBusy
                        ) {
                            Text(if (backupBusy) "Memproses..." else "Ekspor backup terenkripsi")
                        }
                        OutlinedButton(
                            onClick = { showRestoreConfirmation = true },
                            modifier = Modifier.fillMaxWidth()
                                .heightIn(min = BerkahDimens.minimumTouchTarget)
                                .testTag("settings.backup.restore"),
                            shape = MaterialTheme.shapes.medium,
                            enabled = !backupBusy
                        ) {
                            Text("Pulihkan dari file backup")
                        }
                    }
                    Text(
                        "Pemulihan akan mengganti seluruh data POS lokal dengan isi file cadangan. Simpan backup terbaru sebelum melanjutkan.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            Card(
                modifier = Modifier.fillMaxWidth().testTag("settings.section.legal"),
                shape = MaterialTheme.shapes.large,
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
            ) {
                Column(
                    modifier = Modifier.padding(BerkahDimens.cardPadding),
                    verticalArrangement = Arrangement.spacedBy(BerkahDimens.compactGap)
                ) {
                    BerkahPosSectionHeader(title = "Informasi hukum")
            TextButton(
                onClick = { legalDocument = LegalDocument.PRIVACY },
                modifier = Modifier.testTag("settings.privacy.open")
            ) {
                Text("Kebijakan Privasi")
            }
            TextButton(
                onClick = { uriHandler.openUri(BuildConfig.PRIVACY_POLICY_URL) },
                modifier = Modifier.heightIn(min = BerkahDimens.minimumTouchTarget)
            ) {
                Text("Baca Kebijakan Privasi lengkap di website")
            }
            TextButton(onClick = { legalDocument = LegalDocument.TERMS }) {
                Text("Syarat dan Ketentuan")
            }
            Text(
                "Pemilik aplikasi: Berkah Tiga Puteri. Email dukungan dan privasi: admin@berkahtigaputeri.co.id. Telepon resmi: ${BuildConfig.SUPPORT_PHONE}.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
                }
            }
        }
    }

    when (legalDocument) {
        LegalDocument.PRIVACY -> AlertDialog(
            onDismissRequest = { legalDocument = null },
            shape = MaterialTheme.shapes.extraLarge,
            containerColor = MaterialTheme.colorScheme.surface,
            title = { Text("Kebijakan Privasi", style = MaterialTheme.typography.titleLarge) },
            text = {
                Column(
                    modifier = Modifier
                        .heightIn(max = 440.dp)
                        .verticalScroll(rememberScrollState())
                        .testTag("settings.privacy.content"),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    inAppPrivacyPolicyParagraphs(BuildConfig.SUPPORT_PHONE).forEach { paragraph ->
                        Text(
                            paragraph,
                            style = MaterialTheme.typography.bodyMedium
                        )
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { uriHandler.openUri(BuildConfig.PRIVACY_POLICY_URL) }) {
                    Text("Baca versi lengkap")
                }
            },
            dismissButton = {
                TextButton(onClick = { legalDocument = null }) { Text("Tutup") }
            }
        )
        LegalDocument.TERMS -> AlertDialog(
            onDismissRequest = { legalDocument = null },
            title = { Text("Syarat dan Ketentuan — Versi 1.4") },
            text = {
                Column(
                    modifier = Modifier
                        .heightIn(max = 440.dp)
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(
                        """BERKAH POS — Syarat dan Ketentuan
Versi 1.4 — berlaku 24 Desember 2026.
Pengelola: Berkah Tiga Puteri.
Website resmi: https://berkahtigaputeri.co.id/.

Harap membaca ketentuan ini sebelum menggunakan aplikasi. Jika Anda tidak menyetujuinya, hentikan penggunaan aplikasi.

1. Pengelola dan ruang lingkup
BERKAH POS dikelola oleh Berkah Tiga Puteri. Fungsi Point of Sale harian—produk, stok, penjualan, transaksi, pembayaran, struk, analitik, backup, dan restore—tetap disimpan serta diproses secara lokal di perangkat dan tidak memerlukan akun/login kasir. Aktivasi lisensi merupakan alur terpisah yang memerlukan koneksi internet hanya ketika diminta pengguna.

Produk yang ditawarkan hanya BERKAH POS COMPLETE dengan modul COMPLETE. Harga dan durasi final ditetapkan dari konfigurasi layanan saat pesanan dibuat dan disimpan sebagai snapshot order. Nilai default/fallback yang mungkin ditampilkan ketika konfigurasi tidak dapat dimuat bukan penawaran final; pelanggan harus melihat nilai yang dihitung server pada halaman harga/checkout. Trial gratis berlangsung tujuh hari, satu kali per HWID v2 yang memenuhi syarat, dan hanya diterbitkan server setelah email diverifikasi melalui konfirmasi eksplisit. Aplikasi tidak membuat trial lokal.

Pembelian dan perpanjangan bersifat prabayar serta dimulai oleh pelanggan. Tidak ada debit berulang atau perpanjangan otomatis. Tanggal exp adalah hari UTC pertama ketika operasi penulisan dikunci; label pelanggan Aktif sampai adalah satu hari UTC sebelumnya. Grace tiga hari hanya untuk informasi perpanjangan dan tidak mengizinkan operasi kasir/penulisan setelah tanggal exp. Tanggal UTC berganti pukul 07:00 WIB.

Aktivasi, pengiriman ulang verifikasi/lisensi, dan pemeriksaan status mengirim email serta hash HWID v2 melalui HTTPS ke layanan lisensi. Pemeriksaan konfigurasi/waktu server dan pemulihan waktu satu kali juga memerlukan internet saat diminta pengguna. Aplikasi tidak mengirim data POS. File lisensi diverifikasi lokal sebelum entitlement disimpan. Pembaruan Production hanya diperiksa setelah tindakan pengguna: manifest, SHA-256, application ID, versi, dan kesinambungan sertifikat divalidasi sebelum installer Android dibuka. Installer meminta konfirmasi pengguna. QA Preview tidak memakai manifest pembaruan Production.


Distribusi dan keamanan APK
Aplikasi pelanggan didistribusikan sebagai Production Signed APK melalui website resmi perusahaan pada tautan HTTPS yang tervalidasi. Kanal social-commerce hanya untuk promosi, komunikasi, dan koordinasi pesanan; bukan sumber file APK kanonis. Google Play, Play Store, Play Billing, dan Google Play Console bukan bagian dari distribusi yang dipilih. Unduh hanya dari domain resmi berkahtigaputeri.co.id setelah tautan unduhan tersedia dan cocokkan SHA-256 yang ditampilkan. Jangan memasang APK dari lampiran chat, akun personal, atau domain lain; jangan menonaktifkan Play Protect atau mengabaikan peringatan Android. Hentikan pemasangan dan hubungi dukungan resmi apabila peringatan tidak dapat dijelaskan. Minimum SDK saat ini Android API 24 (Android 7.0); ini bukan jaminan seluruh model telah diuji.

Pengembalian dana dan keluhan
Permintaan refund dapat diajukan paling lambat 7 hari sejak pembelian hanya apabila aplikasi tidak dapat berjalan pada perangkat pelanggan. Pelanggan diminta memberikan model perangkat, versi Android, HWID v2, dan bukti foto/video singkat yang relevan. Pengelola meninjau permintaan; refund tidak otomatis disetujui dan bukan pengembalian dana umum karena perubahan pikiran. Hak konsumen yang wajib menurut hukum tetap berlaku. Lisensi bertanda tangan yang telah diimpor secara offline tidak dijanjikan dapat dicabut seketika; salinan tersebut dapat tetap berlaku sampai masa berlaku bertanda tangan berakhir. Untuk keluhan atau refund, hubungi admin@berkahtigaputeri.co.id atau +6288298980621. Jangan mengirim database POS, file backup, kata sandi backup, atau data pelanggan yang tidak diperlukan.

2. Tanggung jawab pengguna
Pengguna bertanggung jawab atas kebenaran data produk, SKU, harga, stok, pajak, diskon, jumlah barang, pembayaran, profil toko, dan transaksi. Periksa transaksi sebelum menyelesaikan pembayaran. Pengguna tetap bertanggung jawab atas pembukuan, pajak, kewajiban kepada konsumen, dan kepatuhan usaha. BERKAH POS bukan pengganti penasihat hukum, konsultan pajak, atau akuntan. Pengguna hanya boleh memproses data pribadi jika memiliki dasar dan kewenangan yang diperlukan serta memenuhi kewajiban pemberitahuan dan pemrosesan menurut hukum.

3. Penyimpanan data dan backup
Data POS disimpan secara lokal pada perangkat. Pengelola tidak menerima salinan data POS pada server dan tidak dapat melihat, mengubah, atau memulihkannya dari jarak jauh. Backup baru menggunakan file .btpbackup berisi payload JSON BERKAH_POS_BACKUP schema versi 10 yang dienkripsi AES-256-GCM. Kunci diturunkan dari kata sandi pilihan pengguna dengan PBKDF2-HMAC-SHA256 600.000 iterasi; kata sandi 12–128 karakter tidak disimpan dan tidak dapat dipulihkan. File dapat berisi profil toko, katalog/stok/nilai persediaan, transaksi dan item, pembelian, biaya, penyesuaian, retur, status pembayaran, data statement/rekonsiliasi QRIS, dan ambang stok rendah. Konfigurasi/gambar QRIS merchant serta pilihan tema tidak termasuk. Pemulihan mendukung schema versi 2–10. File JSON plaintext dari versi lama tetap dapat dipulihkan, tetapi tidak dienkripsi dan perlu diamankan secara terpisah. Pengguna bertanggung jawab menyimpan file dan kata sandi secara terpisah. Data yang tidak memiliki backup dapat hilang akibat kerusakan perangkat, reset, penghapusan aplikasi, atau kegagalan penyimpanan.

4. Analisis dan informasi penjualan
Dashboard, Insight Penjualan, Sales Growth Candle, prediksi omzet, sales velocity, estimasi cakupan stok, dan kandidat anomali dihitung secara deterministik di perangkat. Analisis bukan model machine learning terlatih atau layanan AI generatif eksternal. Hasilnya adalah informasi bantu, bukan jaminan hasil usaha, saran pembelian, tanggal pasti stok habis, atau bukti kecurangan. Kandidat anomali harus diperiksa pengguna. Omzet analitik dihitung setelah diskon dan sebelum pajak; bukan laba atau laba bersih dan belum memperhitungkan retur/refund yang tidak tercatat.

5. Penggunaan yang diperbolehkan
Gunakan aplikasi secara sah. Jangan mengganggu keamanan atau integritas aplikasi, memperoleh akses tanpa kewenangan, menyebarkan kode berbahaya, atau melanggar hak pihak lain maupun peraturan. Ketentuan ini tidak membatasi hak pengguna yang tidak dapat dikesampingkan oleh hukum, termasuk hak konsumen.

6. Hak kekayaan intelektual
Nama BERKAH POS, identitas Pengelola, desain, tampilan, teks, materi, dan komponen aplikasi dimiliki Pengelola atau pemegang hak masing-masing. Pengguna memperoleh hak terbatas dan tidak eksklusif untuk menggunakan aplikasi sesuai fungsi yang disediakan. Penggunaan di luar izin hukum atau persetujuan tertulis tidak diperbolehkan.

7. Ketersediaan dan layanan pihak ketiga
Pengelola dapat memperbarui, memelihara, mengubah, atau menghentikan fitur untuk alasan operasional, keamanan, atau pengembangan. Aplikasi tidak dijamin selalu bebas gangguan pada semua perangkat dan kondisi. Jika pengguna memilih berbagi struk, konten diteruskan ke aplikasi penerima pilihannya. Aplikasi pihak ketiga tunduk pada ketentuan dan kebijakan penyedianya.

8. Batas tanggung jawab
Sepanjang diperbolehkan hukum, Pengelola tidak bertanggung jawab atas keputusan usaha yang hanya didasarkan pada estimasi yang belum diverifikasi, kesalahan data masukan pengguna, atau kehilangan backup di luar penguasaan Pengelola. Ketentuan ini tidak menghapus tanggung jawab yang tidak boleh dikesampingkan hukum, termasuk hak konsumen.

9. Hukum dan penyelesaian perselisihan
Ketentuan ini ditafsirkan berdasarkan hukum Republik Indonesia. Para pihak dapat terlebih dahulu mengupayakan musyawarah melalui kanal kontak resmi. Jika tidak tercapai kesepakatan, penyelesaian dapat ditempuh melalui lembaga atau pengadilan yang berwenang sesuai peraturan perundang-undangan. Hak untuk mengajukan pengaduan atau upaya hukum tetap berlaku.

10. Perubahan ketentuan
Pengelola dapat memperbarui ketentuan jika aplikasi atau peraturan berubah. Versi dan tanggal berlaku terbaru dicantumkan pada dokumentasi resmi. Penggunaan setelah perubahan dipublikasikan berarti pengguna melanjutkan penggunaan berdasarkan ketentuan terbaru, dengan tetap memperhatikan hak yang dilindungi hukum.

11. Kontak resmi
Pengelola: Berkah Tiga Puteri.
Email: admin@berkahtigaputeri.co.id.
Telepon: ${BuildConfig.SUPPORT_PHONE}.
Website: https://berkahtigaputeri.co.id/.
Alamat korespondensi tidak dipublikasikan pada halaman kontak resmi. Gunakan email atau telepon di atas untuk korespondensi."""
                    )
                }
            },
            confirmButton = {
                TextButton(onClick = { uriHandler.openUri("https://berkahtigaputeri.co.id/syarat-ketentuan/") }) {
                    Text("Baca versi lengkap")
                }
            },
            dismissButton = {
                TextButton(onClick = { legalDocument = null }) { Text("Tutup") }
            }
        )
        null -> Unit
    }

    if (showQrisEnableConfirmation) {
        AlertDialog(
            onDismissRequest = { showQrisEnableConfirmation = false },
            title = { Text("Verifikasi QRIS merchant") },
            text = {
                Text(
                    "Sebelum QRIS tersedia di Kasir, pastikan gambar yang diunggah adalah QRIS Statis resmi dari penyedia QRIS yang digunakan usaha ini, nama merchant pada QR cocok dengan data pendaftaran, dan dana masuk ke rekening merchant yang benar. BERKAH POS hanya menyimpan serta menampilkan gambar; aplikasi tidak membaca atau memverifikasi identitas QR maupun status pembayaran."
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        showQrisEnableConfirmation = false
                        viewModel.setStaticQrisEnabled(true)
                    }
                ) {
                    Text("Saya sudah memeriksa QRIS")
                }
            },
            dismissButton = {
                TextButton(onClick = { showQrisEnableConfirmation = false }) {
                    Text("Periksa lagi")
                }
            }
        )
    }

    if (showDemoResetConfirmation) {
        AlertDialog(
            onDismissRequest = { showDemoResetConfirmation = false },
            title = { Text("Reset data demonstrasi?") },
            text = {
                Text(
                    "Seluruh perubahan di database demo akan diganti dengan dataset sintetis awal. Database usaha utama tidak terpengaruh."
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        showDemoResetConfirmation = false
                        onResetDemoMode()
                    }
                ) {
                    Text("Reset demo")
                }
            },
            dismissButton = {
                TextButton(onClick = { showDemoResetConfirmation = false }) {
                    Text("Batal")
                }
            }
        )
    }

    if (showExportPasswordDialog) {
        AlertDialog(
            onDismissRequest = {
                showExportPasswordDialog = false
                exportBackupPassword = ""
                confirmExportBackupPassword = ""
                backupPasswordError = null
            },
            title = { Text("Enkripsi backup baru") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        "Buat kata sandi 12–128 karakter untuk membuka file backup di perangkat ini atau perangkat lain. Kata sandi tidak disimpan oleh aplikasi dan tidak dapat dipulihkan."
                    )
                    OutlinedTextField(
                        value = exportBackupPassword,
                        onValueChange = {
                            exportBackupPassword = it
                            backupPasswordError = null
                        },
                        modifier = Modifier.fillMaxWidth().testTag("settings.backup.export.password"),
                        singleLine = true,
                        label = { Text("Kata sandi backup") },
                        visualTransformation = PasswordVisualTransformation(),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password)
                    )
                    OutlinedTextField(
                        value = confirmExportBackupPassword,
                        onValueChange = {
                            confirmExportBackupPassword = it
                            backupPasswordError = null
                        },
                        modifier = Modifier.fillMaxWidth().testTag("settings.backup.export.password.confirm"),
                        singleLine = true,
                        label = { Text("Ulangi kata sandi") },
                        visualTransformation = PasswordVisualTransformation(),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password)
                    )
                    backupPasswordError?.let {
                        Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                    }
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        when {
                            exportBackupPassword.length !in 12..128 ->
                                backupPasswordError = "Kata sandi harus 12–128 karakter."
                            exportBackupPassword != confirmExportBackupPassword ->
                                backupPasswordError = "Konfirmasi kata sandi tidak sama."
                            else -> {
                                pendingExportBackupPassword = exportBackupPassword.toCharArray()
                                exportBackupPassword = ""
                                confirmExportBackupPassword = ""
                                showExportPasswordDialog = false
                                backupPasswordError = null
                                exportBackupLauncher.launch("berkah-pos-backup.btpbackup")
                            }
                        }
                    }
                ) { Text("Lanjutkan") }
            },
            dismissButton = {
                TextButton(
                    onClick = {
                        showExportPasswordDialog = false
                        exportBackupPassword = ""
                        confirmExportBackupPassword = ""
                        backupPasswordError = null
                    }
                ) { Text("Batal") }
            }
        )
    }

    if (showRestorePasswordDialog) {
        AlertDialog(
            onDismissRequest = {
                showRestorePasswordDialog = false
                selectedRestoreUri = null
                restoreBackupPassword = ""
                backupPasswordError = null
            },
            title = { Text("Kata sandi backup") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        "Untuk file .btpbackup, masukkan kata sandi yang digunakan saat ekspor. Untuk file JSON lama yang belum dienkripsi, biarkan kolom ini kosong."
                    )
                    OutlinedTextField(
                        value = restoreBackupPassword,
                        onValueChange = {
                            restoreBackupPassword = it
                            backupPasswordError = null
                        },
                        modifier = Modifier.fillMaxWidth().testTag("settings.backup.restore.password"),
                        singleLine = true,
                        label = { Text("Kata sandi backup (opsional untuk JSON lama)") },
                        visualTransformation = PasswordVisualTransformation(),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password)
                    )
                    backupPasswordError?.let {
                        Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                    }
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        val uri = selectedRestoreUri
                        if (uri != null) {
                            val password = restoreBackupPassword.takeIf { it.isNotEmpty() }?.toCharArray()
                            showRestorePasswordDialog = false
                            selectedRestoreUri = null
                            restoreBackupPassword = ""
                            backupPasswordError = null
                            viewModel.restoreBackup(uri, password)
                        }
                    },
                    enabled = !backupBusy
                ) { Text("Pulihkan backup") }
            },
            dismissButton = {
                TextButton(
                    onClick = {
                        showRestorePasswordDialog = false
                        selectedRestoreUri = null
                        restoreBackupPassword = ""
                        backupPasswordError = null
                    }
                ) { Text("Batal") }
            }
        )
    }

    if (showRestoreConfirmation) {
        AlertDialog(
            onDismissRequest = { showRestoreConfirmation = false },
            shape = MaterialTheme.shapes.extraLarge,
            containerColor = MaterialTheme.colorScheme.surface,
            title = { Text("Ganti data POS lokal?", style = MaterialTheme.typography.titleLarge) },
            text = {
                Text(
                    "Pemulihan akan mengganti seluruh data POS lokal pada database yang aktif. Pilih hanya file backup dari sumber tepercaya. File .btpbackup memerlukan kata sandi; file JSON lama dapat dipulihkan tanpa kata sandi tetapi tidak terenkripsi."
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        showRestoreConfirmation = false
                        importBackupLauncher.launch(
                            arrayOf("application/octet-stream", "application/json", "text/json")
                        )
                    }
                ) { Text("Pilih file backup") }
            },
            dismissButton = {
                TextButton(onClick = { showRestoreConfirmation = false }) {
                    Text("Batal")
                }
            }
        )
    }
}
