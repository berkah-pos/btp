package id.berkahtigaputeri.basicpos.ui.settings

import android.net.Uri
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
import id.berkahtigaputeri.basicpos.ui.components.BerkahPosTopAppBar
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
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
    val uriHandler = LocalUriHandler.current

    var showRestoreConfirmation by remember { mutableStateOf(false) }
    var showExportPasswordDialog by remember { mutableStateOf(false) }
    var showRestorePasswordDialog by remember { mutableStateOf(false) }
    var showDemoResetConfirmation by remember { mutableStateOf(false) }
    var exportBackupPassword by remember { mutableStateOf("") }
    var confirmExportBackupPassword by remember { mutableStateOf("") }
    var pendingExportBackupPassword by remember { mutableStateOf<String?>(null) }
    var restoreBackupPassword by remember { mutableStateOf("") }
    var backupPasswordError by remember { mutableStateOf<String?>(null) }
    var selectedRestoreUri by remember { mutableStateOf<Uri?>(null) }
    val exportBackupLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/octet-stream")
    ) { uri ->
        val password = pendingExportBackupPassword
        if (uri != null && password != null) {
            viewModel.exportBackup(uri, password.toCharArray())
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
            Card(modifier = Modifier.fillMaxWidth()) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text("Tampilan aplikasi", style = MaterialTheme.typography.titleMedium)
                    Text(
                        "Pilih tampilan yang paling nyaman. Pilihan disimpan di perangkat dan berlaku untuk seluruh menu BERKAH POS.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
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
                "Backup baru dienkripsi dengan AES-256-GCM. Anda membuat kata sandi 12–128 karakter; simpan secara terpisah karena kata sandi tidak dapat dipulihkan. File JSON lama tetap dapat dipulihkan, tetapi tidak memiliki enkripsi.",
                style = MaterialTheme.typography.bodyMedium
            )
            Button(
                onClick = {
                    backupPasswordError = null
                    exportBackupPassword = ""
                    confirmExportBackupPassword = ""
                    showExportPasswordDialog = true
                },
                modifier = Modifier.fillMaxWidth(),
                enabled = !backupBusy
            ) {
                Text(if (backupBusy) "Memproses..." else "Ekspor backup terenkripsi")
            }
            TextButton(
                onClick = { showRestoreConfirmation = true },
                enabled = !backupBusy
            ) {
                Text("Pulihkan dari file backup")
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
Versi 1.4 — terakhir diperbarui 1 Desember 2026.

Pengelola aplikasi
Berkah Tiga Puteri adalah pemilik dan pengelola aplikasi BERKAH POS.
Email dukungan dan privasi: admin@berkahtigaputeri.co.id.
Telepon resmi: ${BuildConfig.SUPPORT_PHONE}.
Website: https://berkahtigaputeri.co.id/.
Kebijakan lengkap: https://berkahtigaputeri.co.id/kebijakan-privasi/.

Data yang disimpan dan diproses
Aplikasi menyimpan data operasional usaha yang dimasukkan pengguna, termasuk:
- Profil toko: nama toko, nama pemilik, alamat, nomor telepon, catatan bawah struk, dan snapshot informasi toko pada transaksi.
- Katalog dan persediaan: kategori, nama produk, SKU, barcode, harga jual, jumlah stok, serta nilai persediaan dan biaya pokok yang tercatat.
- Penjualan: nomor dan waktu transaksi, subtotal, diskon, pajak, total, jumlah dibayar, kembalian, rincian produk, kuantitas, harga, dan snapshot nama produk/SKU.
- Pembelian persediaan: nomor dan tanggal pembelian, nama pemasok, catatan, subtotal, biaya tambahan, total biaya perolehan, rincian barang, kuantitas, harga beli, alokasi biaya tambahan, dan nilai persediaan setelah pembelian.
- Beban operasional: kategori, uraian, nominal, tanggal pencatatan, dan status pembatalan.
- Penyesuaian persediaan: jenis penyesuaian, produk, kuantitas, perubahan nilai persediaan, nilai kerugian finansial, catatan, dan waktu pencatatan.
- Retur penjualan: nomor dan tanggal retur, transaksi asal, nilai pembalikan penjualan dan pajak, nilai pengembalian kas, pembalikan biaya pokok, rincian barang yang diretur, kuantitas, dan status barang dikembalikan ke stok.
- Preferensi aplikasi, termasuk ambang stok rendah dan pilihan tampilan yang disimpan pada perangkat.

Data tersebut disimpan secara lokal melalui SQLite/Room dan Preferences DataStore. Data yang dimasukkan pengguna dapat memuat informasi pribadi milik pemilik toko, pemasok, atau pelanggan; pengguna bertanggung jawab memastikan dasar pemrosesan dan pemberitahuan yang diperlukan sebelum memasukkannya.

Pengiriman data
Fungsi POS inti tidak memerlukan akun, sinkronisasi, atau server. Pada source/build yang diperiksa, aplikasi tidak mendeklarasikan izin INTERNET dan tidak menyertakan SDK iklan, analitik, Firebase, atau pelaporan crash pihak ketiga. Data POS lokal tidak dikirimkan ke server Berkah Tiga Puteri.

Analisis di perangkat
Dashboard dan fitur Insight membaca data transaksi, produk, persediaan, pembelian, retur, dan beban yang relevan untuk menghasilkan ringkasan penjualan, pertumbuhan, prediksi omzet, kecepatan penjualan produk, estimasi cakupan stok, dan kandidat anomali. Perhitungan analitik dijalankan di perangkat; hasilnya merupakan informasi bantu dan bukan jaminan atau nasihat profesional.

Backup dan berbagi
Ekspor backup baru dibuat melalui pemilih file Android sebagai .btpbackup dan mengenkripsi payload JSON dengan AES-256-GCM. Payload mencakup profil toko, kategori, produk, stok dan nilai persediaan, transaksi dan rincian item, pembelian dan rincian pembelian, beban operasional, penyesuaian persediaan, retur dan rincian retur, serta preferensi ambang stok rendah. Kunci diturunkan dari kata sandi pilihan pengguna melalui PBKDF2-HMAC-SHA256 600.000 iterasi; kata sandi 12–128 karakter tidak disimpan oleh aplikasi dan tidak dapat dipulihkan. File JSON dari versi lama tetap dapat dipulihkan, tetapi tidak dienkripsi dan harus diamankan secara terpisah. Berbagi struk hanya dilakukan setelah pengguna memilih aplikasi penerima.

Retensi dan penghapusan
Data lokal tetap tersimpan sampai pengguna mengubah atau menghapusnya, menghapus data aplikasi melalui pengaturan Android, atau menghapus aplikasi. File backup yang diekspor harus dihapus sendiri oleh pengguna bila tidak lagi diperlukan.

Hak dan kontak
Pertanyaan privasi atau permintaan terkait informasi yang dikirimkan secara sukarela kepada pengelola dapat disampaikan melalui admin@berkahtigaputeri.co.id. Pengelola tidak dapat mengakses atau menghapus data POS lokal dari jarak jauh.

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
            title = { Text("Syarat dan Ketentuan — Versi 1.3") },
            text = {
                Column(
                    modifier = Modifier
                        .heightIn(max = 440.dp)
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(
                        """BERKAH POS — Syarat dan Ketentuan
Versi 1.3 — berlaku 1 Desember 2026.
Pengelola: Berkah Tiga Puteri.
Website resmi: https://berkahtigaputeri.co.id/.

Harap membaca ketentuan ini sebelum menggunakan aplikasi. Jika Anda tidak menyetujuinya, hentikan penggunaan aplikasi.

1. Pengelola dan ruang lingkup
BERKAH POS dikelola oleh Berkah Tiga Puteri. Ketentuan ini berlaku untuk versi Android yang menyediakan fungsi Point of Sale lokal, termasuk pengelolaan produk dan stok, pencatatan transaksi, pembayaran, struk, dan analisis penjualan pada perangkat. Aplikasi saat ini dapat digunakan tanpa akun atau backend. Ketentuan ini tidak membentuk perjanjian langganan atau pembelian layanan. Layanan online atau SaaS di masa mendatang memerlukan ketentuan khusus sebelum digunakan.

2. Tanggung jawab pengguna
Pengguna bertanggung jawab atas kebenaran data produk, SKU, harga, stok, pajak, diskon, jumlah barang, pembayaran, profil toko, dan transaksi. Periksa transaksi sebelum menyelesaikan pembayaran. Pengguna tetap bertanggung jawab atas pembukuan, pajak, kewajiban kepada konsumen, dan kepatuhan usaha. BERKAH POS bukan pengganti penasihat hukum, konsultan pajak, atau akuntan. Pengguna hanya boleh memproses data pribadi jika memiliki dasar dan kewenangan yang diperlukan serta memenuhi kewajiban pemberitahuan dan pemrosesan menurut hukum.

3. Penyimpanan data dan backup
Data POS disimpan secara lokal pada perangkat. Pengelola tidak menerima salinan data POS pada server dan tidak dapat melihat, mengubah, atau memulihkannya dari jarak jauh. Ekspor backup baru menggunakan file .btpbackup dengan payload JSON yang dienkripsi AES-256-GCM. Kunci diturunkan dari kata sandi pilihan pengguna melalui PBKDF2-HMAC-SHA256 600.000 iterasi; kata sandi 12–128 karakter tidak disimpan oleh aplikasi. File JSON dari versi lama tetap dapat dipulihkan, tetapi tidak dienkripsi. Pengguna bertanggung jawab menyimpan file dan kata sandi secara terpisah, membatasi akses, menguji pemulihan, dan menghapus salinan yang tidak diperlukan. Data yang tidak memiliki backup dapat hilang akibat kerusakan perangkat, reset, penghapusan aplikasi, atau kegagalan penyimpanan.

4. Analisis dan informasi penjualan
Dashboard, Insight Penjualan, Sales Growth Candle, prediksi omzet, sales velocity, estimasi cakupan stok, dan kandidat anomali dihitung secara deterministik di perangkat. Analisis bukan model machine learning terlatih atau layanan AI generatif eksternal. Hasilnya adalah informasi bantu, bukan jaminan hasil usaha, saran pembelian, tanggal pasti stok habis, atau bukti kecurangan. Kandidat anomali harus diperiksa pengguna. Omzet analitik (termasuk Sales Growth Candle dan prediksi omzet) dihitung dari subtotal transaksi dikurangi diskon, sebelum pajak. Rumus ini tidak mengurangi pembalikan penjualan dari retur yang tercatat, sehingga omzet analitik tidak sama dengan penjualan bersih pada laporan laba-rugi.

Fitur Retur mencatat pembalikan penjualan, pajak, dan HPP terkait secara lokal. Pada laporan laba-rugi, penjualan bersih dihitung dari subtotal penjualan dikurangi diskon dan pembalikan penjualan retur yang tercatat. Pembalikan HPP retur diperhitungkan berdasarkan nilai biaya item yang tersimpan. Pencatatan retur tidak memproses pembayaran atau transfer dana secara otomatis; pengguna tetap bertanggung jawab menyelesaikan pengembalian dana kepada pembeli.

Hasil analitik dan laporan bergantung pada data yang dimasukkan dan dicatat pengguna. Nilai modal atau HPP yang tidak tersedia pada transaksi lama tidak dapat dianggap sebagai nilai yang diketahui.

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
                    "Data profil toko, produk, stok dan nilai persediaan, kategori, transaksi, pembelian, beban operasional, penyesuaian stok, retur, serta ambang stok rendah saat ini akan diganti oleh isi file backup. Operasi hanya diterapkan setelah file lolos validasi."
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
                        modifier = Modifier.fillMaxWidth(),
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
                        modifier = Modifier.fillMaxWidth(),
                        singleLine = true,
                        label = { Text("Ulangi kata sandi") },
                        visualTransformation = PasswordVisualTransformation(),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password)
                    )
                    if (backupPasswordError != null) {
                        Text(
                            backupPasswordError!!,
                            color = MaterialTheme.colorScheme.error,
                            style = MaterialTheme.typography.bodySmall
                        )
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
                                pendingExportBackupPassword = exportBackupPassword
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
                        modifier = Modifier.fillMaxWidth(),
                        singleLine = true,
                        label = { Text("Kata sandi backup (opsional untuk JSON lama)") },
                        visualTransformation = PasswordVisualTransformation(),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password)
                    )
                    if (backupPasswordError != null) {
                        Text(
                            backupPasswordError!!,
                            color = MaterialTheme.colorScheme.error,
                            style = MaterialTheme.typography.bodySmall
                        )
                    }
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        val uri = selectedRestoreUri
                        if (uri != null) {
                            val password = restoreBackupPassword
                                .takeIf { it.isNotEmpty() }
                                ?.toCharArray()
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

}
