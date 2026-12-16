package id.berkahtigaputeri.basicpos.data.printer

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothSocket
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.content.ContextCompat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.util.UUID
import id.berkahtigaputeri.basicpos.domain.printer.BluetoothPrinterDevice
import id.berkahtigaputeri.basicpos.domain.printer.BluetoothPrinterGateway

/**
 * Local Bluetooth Classic SPP transport for paired ESC/POS receipt printers.
 *
 * Pairing and discovery are handled by Android Settings. The manager only reads
 * the paired-device list, opens an RFCOMM connection, and sends ESC/POS bytes.
 */
class BluetoothPrinterManager(context: Context) : BluetoothPrinterGateway {
    private val appContext = context.applicationContext
    private val connectionMutex = Mutex()

    @Volatile
    private var activeSocket: BluetoothSocket? = null

    @Volatile
    private var activeDevice: BluetoothPrinterDevice? = null

    private val adapter: BluetoothAdapter?
        get() = appContext.getSystemService(BluetoothManager::class.java)?.adapter

    override fun isSupported(): Boolean = adapter != null

    override fun hasConnectPermission(): Boolean =
        Build.VERSION.SDK_INT < Build.VERSION_CODES.S ||
            ContextCompat.checkSelfPermission(
                appContext,
                Manifest.permission.BLUETOOTH_CONNECT
            ) == PackageManager.PERMISSION_GRANTED

    override fun connectedPrinter(): BluetoothPrinterDevice? =
        activeDevice.takeIf { activeSocket?.isConnected == true }

    @SuppressLint("MissingPermission")
    override fun isBluetoothEnabled(): Boolean {
        requireConnectPermission()
        return adapter?.isEnabled == true
    }

    @SuppressLint("MissingPermission")
    override suspend fun getPairedPrinters(): List<BluetoothPrinterDevice> =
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
                .sortedBy { it.name.lowercase() }
        }

    @SuppressLint("MissingPermission")
    override suspend fun connect(address: String): BluetoothPrinterDevice =
        withContext(Dispatchers.IO) {
            requireConnectPermission()
            val currentAdapter = adapter
                ?: throw IllegalStateException("Perangkat ini tidak mendukung Bluetooth.")
            check(currentAdapter.isEnabled) { "Aktifkan Bluetooth sebelum menyambungkan printer." }
            require(address.matches(Regex("(?i)^[0-9a-f]{2}(:[0-9a-f]{2}){5}$"))) {
                "Alamat printer Bluetooth tidak valid."
            }

            connectionMutex.withLock {
                closeActiveSocket()
                val device = currentAdapter.getRemoteDevice(address)
                val socket = device.createRfcommSocketToServiceRecord(SERIAL_PORT_PROFILE_UUID)
                try {
                    socket.connect()
                    val selected = BluetoothPrinterDevice(
                        name = device.name?.takeIf(String::isNotBlank) ?: "Printer Bluetooth",
                        address = device.address
                    )
                    activeSocket = socket
                    activeDevice = selected
                    selected
                } catch (error: Exception) {
                    runCatching { socket.close() }
                    throw error
                }
            }
        }

    override suspend fun disconnect() = withContext(Dispatchers.IO) {
        connectionMutex.withLock { closeActiveSocket() }
    }

    override suspend fun printTestReceipt() = withContext(Dispatchers.IO) {
        connectionMutex.withLock {
            val socket = activeSocket
                ?: error("Printer belum tersambung. Sambungkan printer terlebih dahulu.")
            check(socket.isConnected) {
                "Printer belum tersambung. Sambungkan printer terlebih dahulu."
            }
            val output = socket.outputStream
            output.write(EscPosTestReceiptEncoder.encode())
            output.flush()
        }
    }

    /** Called when the owning ViewModel is cleared. */
    override fun close() {
        closeActiveSocket()
    }

    private fun closeActiveSocket() {
        val socket = activeSocket
        activeSocket = null
        activeDevice = null
        runCatching { socket?.close() }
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
