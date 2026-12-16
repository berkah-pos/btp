package id.berkahtigaputeri.basicpos.ui.settings

import android.Manifest
import android.bluetooth.BluetoothAdapter
import android.content.Intent
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import id.berkahtigaputeri.basicpos.domain.printer.BluetoothPrinterDevice
import id.berkahtigaputeri.basicpos.ui.shared.applicationSettingsIntent
import id.berkahtigaputeri.basicpos.ui.shared.shouldOpenApplicationSettings
import id.berkahtigaputeri.basicpos.ui.shared.shouldShowPermissionRationale
import id.berkahtigaputeri.basicpos.ui.components.BerkahPosSectionHeader

@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
fun BluetoothPrinterSettingsSection(
    viewModel: BluetoothPrinterViewModel
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val context = LocalContext.current
    var showPrinterPicker by remember { mutableStateOf(false) }
    var showPermissionHelp by remember { mutableStateOf(false) }
    var bluetoothPermissionDenialCount by rememberSaveable { mutableIntStateOf(0) }
    var bluetoothPermissionPermanentlyDenied by rememberSaveable { mutableStateOf(false) }

    val permissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        val permanentlyDenied = !granted && shouldOpenApplicationSettings(
            permissionDeniedBefore = bluetoothPermissionDenialCount > 0,
            shouldShowRationale = context.shouldShowPermissionRationale(
                Manifest.permission.BLUETOOTH_CONNECT
            )
        )
        if (granted) {
            bluetoothPermissionDenialCount = 0
            bluetoothPermissionPermanentlyDenied = false
            viewModel.refreshPairedPrinters()
        } else {
            bluetoothPermissionDenialCount += 1
            bluetoothPermissionPermanentlyDenied = permanentlyDenied
            viewModel.onBluetoothPermissionDenied()
        }
    }
    val applicationSettingsLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartActivityForResult()
    ) {
        if (viewModel.hasBluetoothPermission()) {
            bluetoothPermissionDenialCount = 0
            bluetoothPermissionPermanentlyDenied = false
            viewModel.refreshPairedPrinters()
        } else {
            viewModel.onBluetoothPermissionDenied()
        }
    }
    val enableBluetoothLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartActivityForResult()
    ) {
        viewModel.refreshPairedPrinters()
    }

    LaunchedEffect(uiState.isConnected, uiState.isConnecting) {
        if (showPrinterPicker && uiState.isConnected && !uiState.isConnecting) {
            showPrinterPicker = false
        }
    }

    fun openPrinterPicker() {
        showPrinterPicker = true
        if (!uiState.bluetoothSupported) {
            return
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
            !viewModel.hasBluetoothPermission()
        ) {
            viewModel.onBluetoothPermissionDenied()
            if (!bluetoothPermissionPermanentlyDenied) {
                permissionLauncher.launch(Manifest.permission.BLUETOOTH_CONNECT)
            }
        } else {
            viewModel.refreshPairedPrinters()
        }
    }

    fun openBluetoothSettings() {
        runCatching {
            context.startActivity(Intent(Settings.ACTION_BLUETOOTH_SETTINGS))
        }.onFailure {
            showPermissionHelp = true
        }
    }

    Card(
        modifier = Modifier.fillMaxWidth().testTag("settings.section.printer"),
        shape = MaterialTheme.shapes.large,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = androidx.compose.foundation.BorderStroke(
            1.dp,
            MaterialTheme.colorScheme.outlineVariant
        )
    ) {
        Column(
            modifier = Modifier.padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            BerkahPosSectionHeader(
                title = "Cetak Nota",
                supportingText = "Gunakan printer thermal Bluetooth yang sudah dipasangkan dengan Android."
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        "Sambungkan Printer",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold
                    )
                    Text(
                        uiState.selectedPrinter
                            ?.takeIf { uiState.isConnected }
                            ?.let { "Terhubung: ${it.name}" }
                            ?: "Belum Tersambung",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                OutlinedButton(
                    onClick = ::openPrinterPicker,
                    modifier = Modifier.testTag("printer.choose")
                ) {
                    Text(if (uiState.isConnected) "Ganti" else "Sambungkan")
                }
            }
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        "Tes Cetak",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold
                    )
                    Text(
                        "Kirim halaman uji untuk memeriksa koneksi dan kompatibilitas ESC/POS.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Button(
                    onClick = viewModel::printTestReceipt,
                    enabled = uiState.isConnected && !uiState.isPrinting && !uiState.isConnecting,
                    modifier = Modifier.testTag("printer.test")
                ) {
                    if (uiState.isPrinting) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(18.dp),
                            strokeWidth = 2.dp,
                            color = MaterialTheme.colorScheme.onPrimary
                        )
                    } else {
                        Text("Cetak")
                    }
                }
            }
            uiState.message?.let { message ->
                Text(
                    text = message,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.testTag("printer.message")
                )
            }
            uiState.error?.let { error ->
                Text(
                    text = error,
                    color = MaterialTheme.colorScheme.error,
                    modifier = Modifier.testTag("printer.error")
                )
            }
        }
    }

    if (showPrinterPicker) {
        ModalBottomSheet(
            onDismissRequest = { showPrinterPicker = false },
            modifier = Modifier.testTag("printer.picker")
        ) {
            Column(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp)
            ) {
                Text(
                    "Pilih Printer",
                    style = MaterialTheme.typography.headlineSmall,
                    fontWeight = FontWeight.Bold
                )
                uiState.error?.let { error ->
                    Text(error, color = MaterialTheme.colorScheme.error)
                }
                when {
                    !uiState.bluetoothSupported -> {
                        Text("Perangkat ini tidak memiliki Bluetooth.")
                        OutlinedButton(
                            onClick = { showPrinterPicker = false },
                            modifier = Modifier.fillMaxWidth()
                        ) { Text("Tutup") }
                    }
                    uiState.permissionRequired -> {
                        Text(
                            if (bluetoothPermissionPermanentlyDenied) {
                                "Izin Bluetooth tidak dapat diminta lagi dari dialog ini. Buka Pengaturan aplikasi > Izin untuk mengaktifkan akses perangkat Bluetooth."
                            } else {
                                "Izin Bluetooth diperlukan untuk menampilkan printer yang sudah dipasangkan."
                            }
                        )
                        Button(
                            onClick = {
                                if (bluetoothPermissionPermanentlyDenied) {
                                    applicationSettingsLauncher.launch(context.applicationSettingsIntent())
                                } else {
                                    permissionLauncher.launch(Manifest.permission.BLUETOOTH_CONNECT)
                                }
                            },
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text(
                                if (bluetoothPermissionPermanentlyDenied) {
                                    "Buka Pengaturan aplikasi"
                                } else {
                                    "Izinkan Bluetooth"
                                }
                            )
                        }
                        OutlinedButton(
                            onClick = { showPrinterPicker = false },
                            modifier = Modifier.fillMaxWidth()
                        ) { Text("Tutup") }
                    }
                    uiState.bluetoothEnabled == false -> {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(14.dp)
                        ) {
                            Surface(
                                shape = MaterialTheme.shapes.extraLarge,
                                color = MaterialTheme.colorScheme.tertiaryContainer,
                                modifier = Modifier.size(48.dp)
                            ) {
                                androidx.compose.foundation.layout.Box(
                                    contentAlignment = Alignment.Center
                                ) {
                                    Text(
                                        "!",
                                        style = MaterialTheme.typography.headlineMedium,
                                        color = MaterialTheme.colorScheme.onTertiaryContainer
                                    )
                                }
                            }
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    "Aktifkan Bluetooth",
                                    style = MaterialTheme.typography.titleMedium,
                                    fontWeight = FontWeight.SemiBold
                                )
                                Text(
                                    "Anda perlu mengaktifkan Bluetooth untuk menyambungkan printer.",
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            OutlinedButton(
                                onClick = { showPrinterPicker = false },
                                modifier = Modifier.weight(1f)
                            ) { Text("Tutup") }
                            Button(
                                onClick = {
                                    enableBluetoothLauncher.launch(
                                        Intent(BluetoothAdapter.ACTION_REQUEST_ENABLE)
                                    )
                                },
                                modifier = Modifier.weight(1f)
                            ) { Text("Aktifkan") }
                        }
                    }
                    uiState.isConnecting -> {
                        CircularProgressIndicator()
                        Text("Menyambungkan ke printer...")
                    }
                    uiState.isLoading -> {
                        CircularProgressIndicator()
                    }
                    uiState.pairedPrinters.isEmpty() -> {
                        Text(
                            "Belum ada printer yang dipasangkan. Pasangkan printer melalui Pengaturan Bluetooth Android, lalu kembali ke sini."
                        )
                        Button(
                            onClick = ::openBluetoothSettings,
                            modifier = Modifier.fillMaxWidth()
                        ) { Text("Buka Pengaturan Bluetooth") }
                        OutlinedButton(
                            onClick = viewModel::refreshPairedPrinters,
                            modifier = Modifier.fillMaxWidth()
                        ) { Text("Periksa Lagi") }
                    }
                    else -> {
                        Text(
                            "Pilih perangkat printer yang sudah dipasangkan pada Android."
                        )
                        uiState.pairedPrinters.forEach { device ->
                            PairedPrinterRow(
                                device = device,
                                selected = device.address == uiState.selectedPrinter?.address &&
                                    uiState.isConnected,
                                enabled = !uiState.isConnecting,
                                onClick = {
                                    viewModel.connectToPrinter(device)
                                }
                            )
                        }
                    }
                }
                Spacer(Modifier.height(12.dp))
            }
        }
    }

    if (showPermissionHelp) {
        AlertDialog(
            onDismissRequest = { showPermissionHelp = false },
            title = { Text("Pengaturan Bluetooth") },
            text = { Text("Pengaturan Bluetooth Android tidak dapat dibuka pada perangkat ini.") },
            confirmButton = {
                TextButton(onClick = { showPermissionHelp = false }) { Text("Tutup") }
            }
        )
    }
}

@Composable
private fun PairedPrinterRow(
    device: BluetoothPrinterDevice,
    selected: Boolean,
    enabled: Boolean,
    onClick: () -> Unit
) {
    Card(
        modifier = Modifier.fillMaxWidth().clickable(enabled = enabled, onClick = onClick),
        colors = CardDefaults.cardColors(
            containerColor = if (selected) {
                MaterialTheme.colorScheme.secondaryContainer
            } else {
                MaterialTheme.colorScheme.surfaceVariant
            }
        )
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Text(device.name, style = MaterialTheme.typography.titleMedium)
            Text(
                device.address,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}
