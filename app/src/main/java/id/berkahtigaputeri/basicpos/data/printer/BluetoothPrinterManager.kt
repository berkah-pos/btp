package id.berkahtigaputeri.basicpos.data.printer

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothManager
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.content.ContextCompat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.UUID

data class BluetoothPrinterDevice(
    val name: String,
    val address: String
)

/**
 * Local Bluetooth Classic SPP transport for paired ESC/POS receipt printers.
 *
 * The app does not perform device discovery or pairing. Users pair a printer through
 * Android Settings; this class only reads the OS paired-device list and opens a socket
 * when a print operation is requested.
 */
class BluetoothPrinterManager(context: Context) {
    private val appContext = context.applicationContext

    private val adapter: BluetoothAdapter?
        get() = appContext.getSystemService(BluetoothManager::class.java)?.adapter

    fun isSupported(): Boolean = adapter != null

    fun hasConnectPermission(): Boolean =
        Build.VERSION.SDK_INT < Build.VERSION_CODES.S ||
            ContextCompat.checkSelfPermission(
                appContext,
                Manifest.permission.BLUETOOTH_CONNECT
            ) == PackageManager.PERMISSION_GRANTED

    @SuppressLint("MissingPermission")
    fun isBluetoothEnabled(): Boolean {
        requireConnectPermission()
        return adapter?.isEnabled == true
    }

    @SuppressLint("MissingPermission")
    suspend fun getPairedPrinters(): List<BluetoothPrinterDevice> =
        withContext(Dispatchers.IO) {
            requireConnectPermission()
            val currentAdapter = adapter
                ?: throw IllegalStateException("Perangkat ini tidak mendukung Bluetooth.")

            currentAdapter.bondedDevices.orEmpty()
                .map { device ->
                    BluetoothPrinterDevice(
                        name = device.name?.takeIf(String::isNotBlank) ?: "Printer Bluetooth",
                        address = device.address
                    )
                }
                .sortedWith(compareBy(String.CASE_INSENSITIVE_ORDER) { it.name })
        }

    @SuppressLint("MissingPermission")
    suspend fun printTestReceipt(address: String) = withContext(Dispatchers.IO) {
        requireConnectPermission()
        val currentAdapter = adapter
            ?: throw IllegalStateException("Perangkat ini tidak mendukung Bluetooth.")
        check(currentAdapter.isEnabled) { "Aktifkan Bluetooth sebelum mencetak." }
        require(address.matches(Regex("(?i)^[0-9a-f]{2}(:[0-9a-f]{2}){5}$"))) {
            "Alamat printer Bluetooth tidak valid."
        }

        val device = currentAdapter.getRemoteDevice(address)
        val socket = device.createRfcommSocketToServiceRecord(SERIAL_PORT_PROFILE_UUID)
        try {
            socket.connect()
            socket.outputStream.apply {
                write(EscPosTestReceiptEncoder.encode())
                flush()
            }
        } finally {
            runCatching { socket.close() }
        }
    }

    private fun requireConnectPermission() {
        check(hasConnectPermission()) {
            "Izin Bluetooth diperlukan untuk memilih dan menggunakan printer."
        }
    }

    private companion object {
        val SERIAL_PORT_PROFILE_UUID: UUID =
            UUID.fromString("00001101-0000-1000-8000-00805F9B34FB")
    }
}

/** Pure ESC/POS test page. ASCII text avoids assuming a printer-specific code page. */
internal object EscPosTestReceiptEncoder {
    fun encode(): ByteArray = buildList<Byte> {
        add(0x1B.toByte())
        add(0x40.toByte()) // Initialize printer.

        add(0x1B.toByte())
        add(0x61.toByte())
        add(0x01.toByte()) // Center alignment.
        addAll("BERKAH POS\n".encodeToByteArray().toList())

        add(0x1B.toByte())
        add(0x45.toByte())
        add(0x01.toByte()) // Bold on.
        addAll("TES CETAK PRINTER\n".encodeToByteArray().toList())

        add(0x1B.toByte())
        add(0x45.toByte())
        add(0x00.toByte()) // Bold off.
        add(0x1B.toByte())
        add(0x61.toByte())
        add(0x00.toByte()) // Left alignment.
        addAll("Bluetooth Classic / ESC-POS\n".encodeToByteArray().toList())
        addAll("Printer berhasil menerima data.\n".encodeToByteArray().toList())
        addAll("\n\n\n".encodeToByteArray().toList())
    }.toByteArray()
}
