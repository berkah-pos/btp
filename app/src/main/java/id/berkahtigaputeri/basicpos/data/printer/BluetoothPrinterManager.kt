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
import id.berkahtigaputeri.basicpos.domain.printer.BluetoothPrinterDevice
import id.berkahtigaputeri.basicpos.domain.printer.BluetoothPrinterGateway
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.OutputStream
import java.net.SocketTimeoutException
import java.util.UUID
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.Future
import java.util.concurrent.atomic.AtomicReference
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/**
 * Narrow Bluetooth Classic transport seam. The production adapter below is the only
 * implementation that knows about Android Bluetooth APIs; unit tests use deterministic fakes.
 */
internal interface BluetoothPrinterPlatform {
    fun isSupported(): Boolean
    fun hasConnectPermission(): Boolean
    fun isBluetoothEnabled(): Boolean
    fun getPairedPrinters(): List<BluetoothPrinterDevice>
    fun createSocket(address: String): BluetoothPrinterSocket
}

internal interface BluetoothPrinterSocket {
    val isConnected: Boolean
    val outputStream: OutputStream
    fun connect()
    fun close()
}

/**
 * Local Bluetooth Classic SPP transport for paired ESC/POS printers.
 *
 * A connection attempt owns a pending socket before its blocking RFCOMM connect starts.
 * Disconnect/close invalidates the attempt and closes pending and active sockets. A stale
 * attempt cannot publish itself after a newer connect or a disconnect has taken ownership.
 * The capability remains test-page-only; this manager does not print sales receipts.
 */
class BluetoothPrinterManager internal constructor(
    private val platform: BluetoothPrinterPlatform,
    private val connectionTimeoutMillis: Long = DEFAULT_CONNECTION_TIMEOUT_MILLIS
) : BluetoothPrinterGateway {

    constructor(context: Context) : this(
        AndroidBluetoothPrinterPlatform(context.applicationContext)
    )

    private val stateLock = Any()
    private val connectionExecutor: ExecutorService = Executors.newCachedThreadPool { runnable ->
        Thread(runnable, "berkah-pos-bluetooth-connect").apply { isDaemon = true }
    }

    private var connectionGeneration = 0L
    private var pendingSocket: BluetoothPrinterSocket? = null
    private var activeSocket: BluetoothPrinterSocket? = null
    private var activeDevice: BluetoothPrinterDevice? = null
    private var managerClosed = false

    init {
        require(connectionTimeoutMillis > 0L) {
            "Bluetooth connection timeout must be positive."
        }
    }

    override fun isSupported(): Boolean = platform.isSupported()

    override fun hasConnectPermission(): Boolean = platform.hasConnectPermission()

    override fun connectedPrinter(): BluetoothPrinterDevice? = synchronized(stateLock) {
        activeDevice.takeIf { activeSocket?.isConnected == true }
    }

    override fun isBluetoothEnabled(): Boolean {
        requireConnectPermission()
        return platform.isBluetoothEnabled()
    }

    override suspend fun getPairedPrinters(): List<BluetoothPrinterDevice> =
        withContext(Dispatchers.IO) {
            ensurePlatformReady()
            platform.getPairedPrinters().sortedBy { it.name.lowercase() }
        }

    override suspend fun connect(address: String): BluetoothPrinterDevice =
        withContext(Dispatchers.IO) {
            ensurePlatformReady()
            check(platform.isBluetoothEnabled()) {
                "Aktifkan Bluetooth sebelum menyambungkan printer."
            }
            require(address.matches(Regex("(?i)^[0-9a-f]{2}(:[0-9a-f]{2}){5}$"))) {
                "Alamat printer Bluetooth tidak valid."
            }

            val device = platform.getPairedPrinters().firstOrNull {
                it.address.equals(address, ignoreCase = true)
            } ?: throw IllegalArgumentException(
                "Pilih printer yang sudah dipasangkan melalui Pengaturan Bluetooth."
            )

            val coroutineContext = currentCoroutineContext()
            // Reserve a generation before creating the socket. Disconnect/close or a newer
            // connect invalidates this token even if the socket has not been registered yet.
            val attemptGeneration = synchronized(stateLock) {
                check(!managerClosed) { "Pengelola printer Bluetooth sudah ditutup." }
                connectionGeneration = Math.addExact(connectionGeneration, 1L)
                closePendingSocketLocked()
                closeActiveSocketLocked()
                connectionGeneration
            }
            val socket = platform.createSocket(device.address)
            val registered = synchronized(stateLock) {
                if (!managerClosed && connectionGeneration == attemptGeneration) {
                    pendingSocket = socket
                    true
                } else {
                    false
                }
            }
            if (!registered) {
                closeSocketSafely(socket)
                throw IllegalStateException("Upaya koneksi Bluetooth sudah dibatalkan atau digantikan.")
            }

            try {
                val connected = withTimeoutOrNull(connectionTimeoutMillis) {
                    socket.connectCancellable(connectionExecutor)
                    true
                } ?: throw SocketTimeoutException(
                    "Waktu penyambungan printer habis. Periksa printer lalu coba kembali."
                )

                check(connected)
                coroutineContext.ensureActive()

                synchronized(stateLock) {
                    coroutineContext.ensureActive()
                    check(
                        !managerClosed &&
                            connectionGeneration == attemptGeneration &&
                            pendingSocket === socket
                    ) {
                        "Upaya koneksi Bluetooth sudah dibatalkan atau digantikan."
                    }
                    check(socket.isConnected) {
                        "Printer Bluetooth tidak mempertahankan koneksi RFCOMM."
                    }
                    pendingSocket = null
                    activeSocket = socket
                    activeDevice = device
                }
                device
            } catch (cancelled: CancellationException) {
                abandonConnection(attemptGeneration, socket)
                throw cancelled
            } catch (error: Exception) {
                abandonConnection(attemptGeneration, socket)
                throw error
            }
        }

    override suspend fun disconnect() = withContext(Dispatchers.IO) {
        synchronized(stateLock) {
            connectionGeneration = Math.addExact(connectionGeneration, 1L)
            closePendingSocketLocked()
            closeActiveSocketLocked()
        }
    }

    override suspend fun printTestReceipt() = withContext(Dispatchers.IO) {
        val socket = synchronized(stateLock) {
            val selected = activeSocket
                ?: error("Printer belum tersambung. Sambungkan printer terlebih dahulu.")
            check(selected.isConnected) {
                "Printer belum tersambung. Sambungkan printer terlebih dahulu."
            }
            selected
        }

        try {
            socket.outputStream.write(EscPosTestReceiptEncoder.encode())
            socket.outputStream.flush()
        } catch (error: Exception) {
            synchronized(stateLock) {
                if (activeSocket === socket) {
                    closeActiveSocketLocked()
                } else {
                    closeSocketSafely(socket)
                }
            }
            throw error
        }
    }

    /** Called when the owning ViewModel is cleared. Safe during a blocking connect attempt. */
    override fun close() {
        synchronized(stateLock) {
            if (managerClosed) return
            managerClosed = true
            connectionGeneration = Math.addExact(connectionGeneration, 1L)
            closePendingSocketLocked()
            closeActiveSocketLocked()
        }
        connectionExecutor.shutdownNow()
    }

    private fun ensurePlatformReady() {
        check(platform.isSupported()) {
            "Perangkat ini tidak mendukung Bluetooth."
        }
        requireConnectPermission()
    }

    private fun requireConnectPermission() {
        check(platform.hasConnectPermission()) {
            "Izin Bluetooth diperlukan untuk memilih dan menggunakan printer."
        }
    }

    private fun abandonConnection(
        attemptGeneration: Long,
        socket: BluetoothPrinterSocket
    ) {
        synchronized(stateLock) {
            if (pendingSocket === socket) pendingSocket = null
            if (activeSocket === socket && connectionGeneration == attemptGeneration) {
                closeActiveSocketLocked()
            } else {
                closeSocketSafely(socket)
            }
        }
    }

    private fun closePendingSocketLocked() {
        val socket = pendingSocket
        pendingSocket = null
        closeSocketSafely(socket)
    }

    private fun closeActiveSocketLocked() {
        val socket = activeSocket
        activeSocket = null
        activeDevice = null
        closeSocketSafely(socket)
    }

    private fun closeSocketSafely(socket: BluetoothPrinterSocket?) {
        runCatching { socket?.close() }
    }

    private companion object {
        const val DEFAULT_CONNECTION_TIMEOUT_MILLIS = 15_000L
    }
}

/**
 * Runs blocking BluetoothSocket.connect on a dedicated worker. Cancelling the coroutine closes
 * the socket immediately (which unblocks Android RFCOMM connect) and interrupts the worker task.
 */
private suspend fun BluetoothPrinterSocket.connectCancellable(
    executor: ExecutorService
): Unit = suspendCancellableCoroutine { continuation ->
    val futureReference = AtomicReference<Future<*>?>(null)

    continuation.invokeOnCancellation {
        runCatching { close() }
        futureReference.get()?.cancel(true)
    }

    if (!continuation.isActive) return@suspendCancellableCoroutine

    try {
        val future = executor.submit {
            try {
                connect()
                continuation.resume(Unit)
            } catch (error: Exception) {
                runCatching { continuation.resumeWithException(error) }
            }
        }
        futureReference.set(future)
        // A successfully resumed continuation is no longer active, but it is not cancelled.
        // Only cancellation here should close the socket and interrupt the connect task.
        if (continuation.isCancelled) {
            future.cancel(true)
            runCatching { close() }
        }
    } catch (error: Exception) {
        if (continuation.isActive) continuation.resumeWithException(error)
    }
}

private class AndroidBluetoothPrinterPlatform(
    context: Context
) : BluetoothPrinterPlatform {
    private val appContext = context.applicationContext
    private val adapter: BluetoothAdapter?
        get() = appContext.getSystemService(BluetoothManager::class.java)?.adapter

    override fun isSupported(): Boolean = adapter != null

    override fun hasConnectPermission(): Boolean =
        Build.VERSION.SDK_INT < Build.VERSION_CODES.S ||
            ContextCompat.checkSelfPermission(
                appContext,
                Manifest.permission.BLUETOOTH_CONNECT
            ) == PackageManager.PERMISSION_GRANTED

    @SuppressLint("MissingPermission")
    override fun isBluetoothEnabled(): Boolean {
        requirePermission()
        return adapter?.isEnabled == true
    }

    @SuppressLint("MissingPermission")
    override fun getPairedPrinters(): List<BluetoothPrinterDevice> {
        requirePermission()
        val currentAdapter = adapter
            ?: throw IllegalStateException("Perangkat ini tidak mendukung Bluetooth.")
        return currentAdapter.bondedDevices.orEmpty()
            .map { device ->
                BluetoothPrinterDevice(
                    name = device.name?.takeIf(String::isNotBlank) ?: "Printer Bluetooth",
                    address = device.address
                )
            }
    }

    @SuppressLint("MissingPermission")
    override fun createSocket(address: String): BluetoothPrinterSocket {
        requirePermission()
        val currentAdapter = adapter
            ?: throw IllegalStateException("Perangkat ini tidak mendukung Bluetooth.")
        val device = currentAdapter.getRemoteDevice(address)
        return AndroidBluetoothPrinterSocket(
            device.createRfcommSocketToServiceRecord(SERIAL_PORT_PROFILE_UUID)
        )
    }

    private fun requirePermission() {
        check(hasConnectPermission()) {
            "Izin Bluetooth diperlukan untuk memilih dan menggunakan printer."
        }
    }

    private companion object {
        val SERIAL_PORT_PROFILE_UUID: UUID =
            UUID.fromString("00001101-0000-1000-8000-00805F9B34FB")
    }
}

@SuppressLint("MissingPermission")
private class AndroidBluetoothPrinterSocket(
    private val socket: BluetoothSocket
) : BluetoothPrinterSocket {
    override val isConnected: Boolean
        get() = socket.isConnected
    override val outputStream: OutputStream
        get() = socket.outputStream

    override fun connect() = socket.connect()

    override fun close() {
        socket.close()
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
