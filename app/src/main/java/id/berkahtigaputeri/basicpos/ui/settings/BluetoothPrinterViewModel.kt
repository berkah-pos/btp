package id.berkahtigaputeri.basicpos.ui.settings

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import id.berkahtigaputeri.basicpos.domain.printer.BluetoothPrinterDevice
import id.berkahtigaputeri.basicpos.domain.printer.BluetoothPrinterGateway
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
    val isConnected: Boolean = false,
    val isLoading: Boolean = false,
    val isConnecting: Boolean = false,
    val isPrinting: Boolean = false,
    val message: String? = null,
    val error: String? = null
)

class BluetoothPrinterViewModel(
    private val printerGateway: BluetoothPrinterGateway
) : ViewModel() {
    private val mutableUiState = MutableStateFlow(
        BluetoothPrinterUiState(
            bluetoothSupported = printerGateway.isSupported(),
            selectedPrinter = printerGateway.connectedPrinter(),
            isConnected = printerGateway.connectedPrinter() != null
        )
    )
    val uiState: StateFlow<BluetoothPrinterUiState> = mutableUiState.asStateFlow()

    fun hasBluetoothPermission(): Boolean = printerGateway.hasConnectPermission()

    fun refreshPairedPrinters() {
        if (!printerGateway.isSupported()) {
            mutableUiState.update {
                it.copy(
                    bluetoothEnabled = null,
                    pairedPrinters = emptyList(),
                    selectedPrinter = null,
                    isConnected = false,
                    error = "Perangkat ini tidak mendukung Bluetooth."
                )
            }
            return
        }
        if (!printerGateway.hasConnectPermission()) {
            onBluetoothPermissionDenied()
            return
        }

        viewModelScope.launch {
            mutableUiState.update {
                it.copy(isLoading = true, error = null, message = null, permissionRequired = false)
            }
            try {
                val enabled = printerGateway.isBluetoothEnabled()
                val devices = if (enabled) printerGateway.getPairedPrinters() else emptyList()
                if (!enabled) printerGateway.disconnect()
                val connected = printerGateway.connectedPrinter()
                    ?.takeIf { active -> devices.any { it.address == active.address } }
                mutableUiState.update {
                    it.copy(
                        bluetoothEnabled = enabled,
                        pairedPrinters = devices,
                        selectedPrinter = connected,
                        isConnected = connected != null,
                        isLoading = false,
                        error = null
                    )
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                runCatching { printerGateway.disconnect() }
                mutableUiState.update {
                    it.copy(
                        selectedPrinter = null,
                        isLoading = false,
                        isConnected = false,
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
                selectedPrinter = null,
                isConnected = false,
                isLoading = false,
                isConnecting = false,
                error = "Izin Bluetooth diperlukan untuk membaca perangkat yang sudah dipasangkan."
            )
        }
    }

    fun connectToPrinter(device: BluetoothPrinterDevice) {
        val current = mutableUiState.value
        if (device !in current.pairedPrinters || current.isConnecting) return

        viewModelScope.launch {
            mutableUiState.update {
                it.copy(
                    isConnecting = true,
                    selectedPrinter = null,
                    isConnected = false,
                    message = null,
                    error = null
                )
            }
            try {
                val connected = printerGateway.connect(device.address)
                mutableUiState.update {
                    it.copy(
                        selectedPrinter = connected,
                        isConnected = true,
                        isConnecting = false,
                        message = "Printer ${connected.name} berhasil tersambung.",
                        error = null
                    )
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                mutableUiState.update {
                    it.copy(
                        selectedPrinter = null,
                        isConnected = false,
                        isConnecting = false,
                        error = error.message ?: "Printer tidak dapat disambungkan. Periksa printer dan coba lagi."
                    )
                }
            }
        }
    }

    fun printTestReceipt() {
        val printer = mutableUiState.value.selectedPrinter
        if (printer == null || !mutableUiState.value.isConnected) {
            mutableUiState.update {
                it.copy(error = "Sambungkan printer Bluetooth terlebih dahulu.")
            }
            return
        }
        if (mutableUiState.value.isPrinting) return

        viewModelScope.launch {
            mutableUiState.update {
                it.copy(isPrinting = true, message = null, error = null)
            }
            try {
                printerGateway.printTestReceipt()
                mutableUiState.update {
                    it.copy(
                        isPrinting = false,
                        message = "Data tes cetak berhasil dikirim ke ${printer.name}."
                    )
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                runCatching { printerGateway.disconnect() }
                mutableUiState.update {
                    it.copy(
                        selectedPrinter = null,
                        isConnected = false,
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

    override fun onCleared() {
        printerGateway.close()
        super.onCleared()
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
