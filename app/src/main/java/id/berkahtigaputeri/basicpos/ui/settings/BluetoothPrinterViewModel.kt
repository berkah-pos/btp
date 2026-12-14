package id.berkahtigaputeri.basicpos.ui.settings

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import id.berkahtigaputeri.basicpos.data.printer.BluetoothPrinterDevice
import id.berkahtigaputeri.basicpos.data.printer.BluetoothPrinterManager
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class BluetoothPrinterUiState(
    val bluetoothSupported: Boolean = true,
    val bluetoothEnabled: Boolean? = null,
    val permissionRequired: Boolean = false,
    val pairedPrinters: List<BluetoothPrinterDevice> = emptyList(),
    val selectedPrinter: BluetoothPrinterDevice? = null,
    val isLoading: Boolean = false,
    val isPrinting: Boolean = false,
    val message: String? = null,
    val error: String? = null
)

class BluetoothPrinterViewModel(
    private val printerManager: BluetoothPrinterManager
) : ViewModel() {
    private val mutableUiState = MutableStateFlow(
        BluetoothPrinterUiState(bluetoothSupported = printerManager.isSupported())
    )
    val uiState: StateFlow<BluetoothPrinterUiState> = mutableUiState.asStateFlow()

    fun hasBluetoothPermission(): Boolean = printerManager.hasConnectPermission()

    fun refreshPairedPrinters() {
        if (!printerManager.isSupported()) {
            mutableUiState.update {
                it.copy(
                    bluetoothEnabled = null,
                    pairedPrinters = emptyList(),
                    error = "Perangkat ini tidak mendukung Bluetooth."
                )
            }
            return
        }
        if (!printerManager.hasConnectPermission()) {
            onBluetoothPermissionDenied()
            return
        }

        viewModelScope.launch {
            mutableUiState.update {
                it.copy(isLoading = true, error = null, message = null, permissionRequired = false)
            }
            try {
                val enabled = printerManager.isBluetoothEnabled()
                val devices = if (enabled) printerManager.getPairedPrinters() else emptyList()
                mutableUiState.update { current ->
                    val selected = current.selectedPrinter?.let { previous ->
                        devices.firstOrNull { it.address == previous.address }
                    }
                    current.copy(
                        bluetoothEnabled = enabled,
                        pairedPrinters = devices,
                        selectedPrinter = selected,
                        isLoading = false,
                        error = null
                    )
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                mutableUiState.update {
                    it.copy(
                        isLoading = false,
                        error = error.message ?: "Daftar perangkat Bluetooth tidak dapat dibaca."
                    )
                }
            }
        }
    }

    fun onBluetoothPermissionDenied() {
        mutableUiState.update {
            it.copy(
                permissionRequired = true,
                isLoading = false,
                error = "Izin Bluetooth diperlukan untuk membaca perangkat yang sudah dipasangkan."
            )
        }
    }

    fun selectPrinter(device: BluetoothPrinterDevice) {
        val current = mutableUiState.value
        if (device !in current.pairedPrinters) return
        mutableUiState.update {
            it.copy(
                selectedPrinter = device,
                message = "Printer ${device.name} dipilih.",
                error = null
            )
        }
    }

    fun printTestReceipt() {
        val printer = mutableUiState.value.selectedPrinter
        if (printer == null) {
            mutableUiState.update {
                it.copy(error = "Pilih printer Bluetooth terlebih dahulu.")
            }
            return
        }
        if (mutableUiState.value.isPrinting) return

        viewModelScope.launch {
            mutableUiState.update {
                it.copy(isPrinting = true, message = null, error = null)
            }
            try {
                printerManager.printTestReceipt(printer.address)
                mutableUiState.update {
                    it.copy(
                        isPrinting = false,
                        message = "Tes cetak berhasil dikirim ke ${printer.name}."
                    )
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                mutableUiState.update {
                    it.copy(
                        isPrinting = false,
                        error = error.message ?: "Tes cetak gagal. Periksa printer dan koneksi Bluetooth."
                    )
                }
            }
        }
    }

    fun dismissFeedback() {
        mutableUiState.update { it.copy(message = null, error = null) }
    }

    class Factory(context: Context) : ViewModelProvider.Factory {
        private val appContext = context.applicationContext

        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T {
            if (modelClass.isAssignableFrom(BluetoothPrinterViewModel::class.java)) {
                return BluetoothPrinterViewModel(
                    BluetoothPrinterManager(appContext)
                ) as T
            }
            throw IllegalArgumentException("Unknown ViewModel class: ${modelClass.name}")
        }
    }
}
