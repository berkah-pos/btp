package id.berkahtigaputeri.basicpos.ui.settings

import id.berkahtigaputeri.basicpos.ui.barcode.BarcodeScannerDialog
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.Switch
import id.berkahtigaputeri.basicpos.ui.components.BerkahPosTopAppBar
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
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
    isDemoMode: Boolean,
    isDarkTheme: Boolean,
    onDarkThemeChange: (Boolean) -> Unit,
    onEnterDemoMode: () -> Unit,
    onResetDemoMode: () -> Unit,
    onExitDemoMode: () -> Unit
) {
    val profile by viewModel.profile.collectAsState()
    val message by viewModel.message.collectAsState()
    val saving by viewModel.isSaving.collectAsState()
    val backupBusy by viewModel.isBackupBusy.collectAsState()
    val lowStockThreshold by viewModel.lowStockThreshold.collectAsState()
    val staticQris by viewModel.staticQrisConfiguration.collectAsState()
    val uriHandler = LocalUriHandler.current
    val enrollmentSnapshot by viewModel.enrollmentSnapshot.collectAsState()
    val enrollmentBusy by viewModel.isEnrollmentBusy.collectAsState()
    var showEnrollmentScanner by remember { mutableStateOf(false) }
    var showKeyRotationConfirmation by remember { mutableStateOf(false) }
    var showIdentityRecoveryConfirmation by remember { mutableStateOf(false) }

    var showRestoreConfirmation by remember { mutableStateOf(false) }
    var showDemoResetConfirmation by remember { mutableStateOf(false) }
    var showQrisEnableConfirmation by remember { mutableStateOf(false) }
    val exportBackupLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/json")
    ) { uri ->
        if (uri != null) viewModel.exportBackup(uri)
    }
    val importBackupLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) viewModel.restoreBackup(uri)
    }
    var qrisMerchantName by remember { mutableStateOf("") }
    val qrisImageLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) viewModel.saveStaticQris(uri, qrisMerchantName)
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

    LaunchedEffect(isDemoMode) {
        if (!isDemoMode) viewModel.validateEnrollmentIdentity()
    }

    LaunchedEffect(lowStockThreshold) {
        lowStockThresholdText = lowStockThreshold.toString()
    }

    LaunchedEffect(staticQris.merchantName) {
        qrisMerchantName = staticQris.merchantName
    }

    LaunchedEffect(profile) {
        storeName = profile?.storeName.orEmpty()
        ownerName = profile?.ownerName.orEmpty()
        address = profile?.address.orEmpty()
        phoneNumber = profile?.phoneNumber.orEmpty()
        receiptFooter = profile?.receiptFooter.orEmpty()
    }

    Scaffold(
        topBar = { BerkahPosTopAppBar(pageTitle = "Pengaturan") }
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .padding(16.dp)
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            if (!isDemoMode) {
                Card(modifier = Modifier.fillMaxWidth()) {
                    Column(
                        modifier = Modifier.padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text("Pendaftaran Terminal", style = MaterialTheme.typography.titleMedium)
                        Text(
                            "Hubungkan instalasi ini ke toko melalui QR undangan Owner. Identitas perangkat dibuat lokal dengan Android Keystore; hanya metadata enrollment yang dikirim melalui HTTPS.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Text(
                            "Status: ${enrollmentSnapshot.status}",
                            style = MaterialTheme.typography.titleSmall,
                            modifier = Modifier.testTag("settings.enrollment.status")
                        )
                        Text(
                            enrollmentSnapshot.message,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        if (enrollmentSnapshot.status == "KEY_LOST") {
                            OutlinedButton(
                                onClick = { showIdentityRecoveryConfirmation = true },
                                enabled = !enrollmentBusy,
                                modifier = Modifier.fillMaxWidth().testTag("settings.enrollment.recover")
                            ) {
                                Text("Siapkan pendaftaran ulang")
                            }
                        }
                        if (enrollmentSnapshot.displayLabel.isNotBlank()) {
                            Text(
                                "${enrollmentSnapshot.displayLabel} · ${enrollmentSnapshot.role} · Toko ${enrollmentSnapshot.storeId}",
                                style = MaterialTheme.typography.labelMedium
                            )
                        }
                        Button(
                            onClick = { showEnrollmentScanner = true },
                            enabled = !enrollmentBusy &&
                                enrollmentSnapshot.status !in setOf("PENDING_APPROVAL", "APPROVED", "SUSPENDED", "KEY_LOST"),
                            modifier = Modifier.fillMaxWidth().testTag("settings.enrollment.scan")
                        ) { Text("Pindai QR undangan Owner") }
                        OutlinedButton(
                            onClick = {
                                viewModel.refreshEnrollmentStatus()
                            },
                            enabled = !enrollmentBusy &&
                                enrollmentSnapshot.status in setOf("PENDING_APPROVAL", "APPROVED", "RETRY_REQUIRED"),
                            modifier = Modifier.fillMaxWidth().testTag("settings.enrollment.refresh")
                        ) {
                            if (enrollmentBusy) CircularProgressIndicator() else Text("Periksa status / credential")
                        }
                        if (enrollmentSnapshot.status == "APPROVED") {
                            Text(
                                "Status rotasi kunci: ${enrollmentSnapshot.keyRotationStatus.ifBlank { "Tidak ada proses rotasi" }}",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            OutlinedButton(
                                onClick = { showKeyRotationConfirmation = true },
                                enabled = !enrollmentBusy && enrollmentSnapshot.keyRotationStatus !in
                                    setOf("PENDING_OWNER_APPROVAL", "OWNER_APPROVED", "PREPARED"),
                                modifier = Modifier.fillMaxWidth().testTag("settings.enrollment.rotateKey")
                            ) {
                                Text("Rotasi kunci terminal")
                            }
                        }
                    }
                }
            }
            if (showKeyRotationConfirmation) {
                AlertDialog(
                    onDismissRequest = { showKeyRotationConfirmation = false },
                    title = { Text("Rotasi kunci terminal?") },
                    text = {
                        Text(
                            "Aplikasi akan membuat pasangan kunci baru di Android Keystore. Kunci lama dan credential aktif tetap digunakan sampai Owner menyetujui rotasi dan server mengonfirmasi aktivasi. Jangan hapus data aplikasi selama proses berlangsung."
                        )
                    },
                    confirmButton = {
                        TextButton(
                            onClick = {
                                showKeyRotationConfirmation = false
                                viewModel.requestDeviceKeyRotation()
                            },
                            enabled = !enrollmentBusy
                        ) { Text("Ajukan rotasi") }
                    },
                    dismissButton = {
                        TextButton(onClick = { showKeyRotationConfirmation = false }) { Text("Batal") }
                    }
                )
            }
            if (showEnrollmentScanner) {
                BarcodeScannerDialog(
                    qrOnly = true,
                    onBarcodeDetected = { payload ->
                        showEnrollmentScanner = false
                        viewModel.redeemEnrollmentInvitation(payload)
                    },
                    onDismiss = { showEnrollmentScanner = false }
                )
            }
            if (showIdentityRecoveryConfirmation) {
                AlertDialog(
                    onDismissRequest = { showIdentityRecoveryConfirmation = false },
                    title = { Text("Reset identitas terminal?") },
                    text = {
                        Text(
                            "Identitas dan credential pendaftaran perangkat yang lama akan dihapus dari instalasi ini. " +
                                "Data produk, stok, transaksi, QRIS, dan database POS tidak dihapus. " +
                                "Setelah reset, pindai QR undangan Owner untuk mendaftar dengan kunci baru."
                        )
                    },
                    confirmButton = {
                        TextButton(
                            onClick = {
                                showIdentityRecoveryConfirmation = false
                                viewModel.recoverLostDeviceIdentity()
                            }
                        ) { Text("Reset identitas") }
                    },
                    dismissButton = {
                        TextButton(
                            onClick = { showIdentityRecoveryConfirmation = false }
                        ) { Text("Batal") }
                    }
                )
            }

            Card(modifier = Modifier.fillMaxWidth()) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text("Mode demonstrasi AI Insight", style = MaterialTheme.typography.titleMedium)
                    Text(
                        if (isDemoMode) {
                            "Anda sedang menggunakan database demo terpisah. Produk, transaksi, stok, profil, dan preferensi demo tidak bercampur dengan data usaha utama."
                        } else {
                            "Coba seluruh alur POS dan AI Insight Level 1–2 menggunakan katalog 24 produk dan histori transaksi sintetis 120 hari. Data usaha utama tetap terpisah dan tidak diubah."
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

            Card(modifier = Modifier.fillMaxWidth()) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Text("Pembayaran QRIS Statis", style = MaterialTheme.typography.titleMedium)
                    Text(
                        if (isDemoMode) {
                            "Pembayaran QRIS nyata dinonaktifkan selama mode demonstrasi. Gunakan data sintetis hanya untuk menguji alur POS."
                        } else {
                            "Gunakan satu QRIS MPM Statis resmi dari BRI. Pelanggan memasukkan nominal transaksi pada aplikasi pembayaran mereka."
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
                            label = { Text("Nama merchant sesuai registrasi BRI") }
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
                            modifier = Modifier.fillMaxWidth(),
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
                                onCheckedChange = { enabled ->
                                    if (enabled) {
                                        showQrisEnableConfirmation = true
                                    } else {
                                        viewModel.setStaticQrisEnabled(false)
                                    }
                                },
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
                            "File disimpan hanya pada perangkat ini. BERKAH POS tidak menghubungi BRI dan tidak memverifikasi pembayaran otomatis. Setelah pelanggan membayar, periksa transaksi berhasil pada kanal resmi merchant BRI sebelum menekan konfirmasi di Kasir. Screenshot pelanggan bukan bukti dana diterima.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error
                        )
                    }
                }
            }

            Text("Profil usaha", style = MaterialTheme.typography.titleLarge)
            Text(
                "Informasi ini digunakan pada data toko dan struk transaksi.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            OutlinedTextField(
                value = storeName,
                onValueChange = { storeName = it; validationMessage = null },
                modifier = Modifier.fillMaxWidth(),
                enabled = !backupBusy,
                singleLine = true,
                label = { Text("Nama toko *") }
            )
            OutlinedTextField(
                value = ownerName,
                onValueChange = { ownerName = it },
                modifier = Modifier.fillMaxWidth(),
                enabled = !backupBusy,
                singleLine = true,
                label = { Text("Nama pemilik (opsional)") }
            )
            OutlinedTextField(
                value = address,
                onValueChange = { address = it },
                modifier = Modifier.fillMaxWidth(),
                enabled = !backupBusy,
                label = { Text("Alamat (opsional)") }
            )
            OutlinedTextField(
                value = phoneNumber,
                onValueChange = { phoneNumber = it },
                modifier = Modifier.fillMaxWidth(),
                enabled = !backupBusy,
                singleLine = true,
                label = { Text("Nomor telepon (opsional)") }
            )
            OutlinedTextField(
                value = receiptFooter,
                onValueChange = { receiptFooter = it },
                modifier = Modifier.fillMaxWidth(),
                enabled = !backupBusy,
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
                modifier = Modifier.fillMaxWidth(),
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

            if (message != null) {
                Card(
                    modifier = Modifier
                        .fillMaxWidth()
                        .semantics { liveRegion = LiveRegionMode.Polite }
                ) {
                    Column(modifier = Modifier.padding(12.dp)) {
                        Text(message!!)
                        TextButton(onClick = viewModel::dismissMessage) {
                            Text("Tutup")
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(8.dp))
            Text("BERKAH TIGA PUTERI", style = MaterialTheme.typography.titleLarge)
            Text(
                "Pemilik dan pengelola aplikasi BERKAH POS.",
                style = MaterialTheme.typography.titleMedium
            )
            Text(
                "Fungsi POS pada versi Android saat ini berjalan secara lokal di perangkat dan tidak memerlukan akun.",
                style = MaterialTheme.typography.bodyMedium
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

            Text("Pengaturan stok", style = MaterialTheme.typography.titleLarge)
            Text(
                "Produk dengan stok sama dengan atau di bawah ambang ini akan ditandai sebagai stok rendah pada ringkasan usaha.",
                style = MaterialTheme.typography.bodyMedium
            )
            OutlinedTextField(
                value = lowStockThresholdText,
                onValueChange = {
                    lowStockThresholdText = it.filter(Char::isDigit)
                    thresholdValidationMessage = null
                },
                modifier = Modifier.fillMaxWidth(),
                enabled = !backupBusy,
                singleLine = true,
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
                modifier = Modifier.fillMaxWidth(),
                enabled = !backupBusy && lowStockThresholdText.toLongOrNull()?.let { it in 0L..1_000_000L } == true
            ) {
                Text("Simpan pengaturan stok")
            }

            Text("Backup dan pemulihan", style = MaterialTheme.typography.titleLarge)
            Text(
                "Cadangan mencakup profil toko, kategori, produk, stok, transaksi, rincian struk, dan ambang stok rendah. QRIS Statis disimpan terpisah di perangkat ini dan perlu diunggah ulang pada perangkat baru. File JSON tidak dienkripsi oleh aplikasi; simpan di lokasi yang aman.",
                style = MaterialTheme.typography.bodyMedium
            )
            Button(
                onClick = { exportBackupLauncher.launch("berkah-pos-backup.json") },
                modifier = Modifier.fillMaxWidth(),
                enabled = !backupBusy
            ) {
                Text(if (backupBusy) "Memproses..." else "Ekspor backup JSON")
            }
            TextButton(
                onClick = { showRestoreConfirmation = true },
                enabled = !backupBusy
            ) {
                Text("Pulihkan dari file JSON")
            }
            Text(
                "Pemulihan akan mengganti seluruh data POS lokal dengan isi file cadangan. Simpan backup terbaru sebelum melanjutkan.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.error
            )

            Text("Informasi hukum", style = MaterialTheme.typography.titleLarge)
            TextButton(onClick = { legalDocument = LegalDocument.PRIVACY }) {
                Text("Kebijakan Privasi")
            }
            TextButton(onClick = { uriHandler.openUri(BuildConfig.PRIVACY_POLICY_URL) }) {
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

    when (legalDocument) {
        LegalDocument.PRIVACY -> AlertDialog(
            onDismissRequest = { legalDocument = null },
            title = { Text("Kebijakan Privasi") },
            text = {
                Column(
                    modifier = Modifier
                        .heightIn(max = 440.dp)
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(
                        """Kebijakan Privasi BERKAH POS
Versi 1.1 — terakhir diperbarui 6 Desember 2026.

Pengelola aplikasi
Berkah Tiga Puteri adalah pemilik dan pengelola aplikasi BERKAH POS.
Email dukungan dan privasi: admin@berkahtigaputeri.co.id.
Telepon resmi: ${BuildConfig.SUPPORT_PHONE}.
Website: https://berkahtigaputeri.co.id/.
Kebijakan lengkap: https://berkahtigaputeri.co.id/kebijakan-privasi/.

Data yang disimpan
Data usaha seperti profil toko, kategori, produk, harga, stok, transaksi, pembelian, QRIS, biaya dan laporan disimpan lokal melalui SQLite/Room dan Preferences DataStore.

Pendaftaran terminal
Izin INTERNET digunakan khusus untuk HTTPS pendaftaran terminal dan pemeriksaan status/credential melalui control plane Owner. Metadata yang dikirim meliputi token undangan sekali-pakai, device ID, installation ID, label/peran terminal, public key/fingerprint, challenge/nonce, tanda tangan bukti kepemilikan, serta permintaan status/credential. Private key tetap di Android Keystore. Control plane tidak menerima data penjualan, produk, stok, pelanggan, transaksi, pembayaran atau hasil analitik. Owner approval diperlukan sebelum credential aktif diberikan.

Backup dan berbagi
Backup JSON dibuat melalui pemilih file Android. File backup tidak dienkripsi oleh aplikasi dan tidak diunggah ke control plane. Berbagi struk hanya dilakukan setelah pengguna memilih aplikasi penerima.

Retensi dan penghapusan
Data operasional tetap lokal sampai pengguna mengubah/menghapusnya atau menghapus data aplikasi. Metadata enrollment, status perangkat, credential dan audit disimpan pada control plane selama diperlukan untuk pengelolaan kepercayaan perangkat; Owner dapat mencabut perangkat.

Hak dan kontak
Pertanyaan privasi atau permintaan terkait metadata enrollment dapat disampaikan melalui admin@berkahtigaputeri.co.id. Pengelola tidak dapat membaca data POS lokal dari jarak jauh.

Jangan mengirim file backup atau data pelanggan melalui email kecuali benar-benar diperlukan dan Anda memahami isi file tersebut."""
                    )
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
            title = { Text("Syarat dan Ketentuan — Versi 1.1") },
            text = {
                Column(
                    modifier = Modifier
                        .heightIn(max = 440.dp)
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(
                        """BERKAH POS — Syarat dan Ketentuan
Versi 1.1 — berlaku 30 November 2026.
Pengelola: Berkah Tiga Puteri.
Website resmi: https://berkahtigaputeri.co.id/.

Harap membaca ketentuan ini sebelum menggunakan aplikasi. Jika Anda tidak menyetujuinya, hentikan penggunaan aplikasi.

1. Pengelola dan ruang lingkup
BERKAH POS dikelola oleh Berkah Tiga Puteri. Ketentuan ini berlaku untuk versi Android yang menyediakan fungsi Point of Sale lokal, termasuk pengelolaan produk dan stok, pencatatan transaksi, pembayaran, struk, dan analisis penjualan pada perangkat. Aplikasi saat ini dapat digunakan tanpa akun atau backend. Ketentuan ini tidak membentuk perjanjian langganan atau pembelian layanan. Layanan online atau SaaS di masa mendatang memerlukan ketentuan khusus sebelum digunakan.

2. Tanggung jawab pengguna
Pengguna bertanggung jawab atas kebenaran data produk, SKU, harga, stok, pajak, diskon, jumlah barang, pembayaran, profil toko, dan transaksi. Periksa transaksi sebelum menyelesaikan pembayaran. Pengguna tetap bertanggung jawab atas pembukuan, pajak, kewajiban kepada konsumen, dan kepatuhan usaha. BERKAH POS bukan pengganti penasihat hukum, konsultan pajak, atau akuntan. Pengguna hanya boleh memproses data pribadi jika memiliki dasar dan kewenangan yang diperlukan serta memenuhi kewajiban pemberitahuan dan pemrosesan menurut hukum.

3. Penyimpanan data dan backup
Data POS disimpan secara lokal pada perangkat. Pengelola tidak menerima salinan data POS pada server dan tidak dapat melihat, mengubah, atau memulihkannya dari jarak jauh. Backup JSON dapat berisi profil toko, kategori, produk, stok, transaksi, snapshot identitas toko, rincian struk, dan preferensi. File backup tidak dienkripsi oleh aplikasi. Pengguna bertanggung jawab menyimpan file dengan aman, membatasi akses, menguji pemulihan, dan menghapus salinan yang tidak diperlukan. Data yang tidak memiliki backup dapat hilang akibat kerusakan perangkat, reset, penghapusan aplikasi, atau kegagalan penyimpanan.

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
                    "Sebelum QRIS tersedia di Kasir, pastikan gambar yang diunggah adalah QRIS Statis resmi yang diterbitkan BRI untuk usaha ini, nama merchant pada QR cocok dengan nama yang terdaftar, dan dana masuk ke rekening merchant yang benar. BERKAH POS hanya menyimpan serta menampilkan gambar; aplikasi tidak membaca atau memverifikasi identitas QR maupun status pembayaran."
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

    if (showRestoreConfirmation) {
        AlertDialog(
            onDismissRequest = { showRestoreConfirmation = false },
            title = { Text("Ganti data POS lokal?") },
            text = {
                Text(
                    "Data profil toko, produk, stok, kategori, transaksi, rincian struk, dan ambang stok rendah saat ini akan diganti oleh isi file backup. Operasi hanya diterapkan setelah file lolos validasi."
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        showRestoreConfirmation = false
                        importBackupLauncher.launch(arrayOf("application/json", "text/json"))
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
