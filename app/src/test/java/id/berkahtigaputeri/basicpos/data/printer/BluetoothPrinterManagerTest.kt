package id.berkahtigaputeri.basicpos.data.printer

import id.berkahtigaputeri.basicpos.domain.printer.BluetoothPrinterDevice
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.OutputStream
import java.net.SocketTimeoutException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

class BluetoothPrinterManagerTest {
    private val address = "AA:BB:CC:DD:EE:FF"
    private val pairedDevice = BluetoothPrinterDevice("Printer uji", address)

    @Test
    fun permissionDeniedFailsBeforeCreatingSocket() = runBlocking {
        val platform = FakePlatform(permissionGranted = false)
        val manager = BluetoothPrinterManager(platform)

        try {
            val result = runCatching { manager.connect(address) }

            assertTrue(result.isFailure)
            assertTrue(result.exceptionOrNull()?.message.orEmpty().contains("Izin Bluetooth"))
            assertEquals(0, platform.createdSockets.size)
        } finally {
            manager.close()
        }
    }

    @Test
    fun unsupportedAdapterAndUnpairedDeviceFailBeforeConnection() = runBlocking {
        val unsupported = FakePlatform(supported = false)
        val unsupportedManager = BluetoothPrinterManager(unsupported)
        try {
            assertFalse(unsupportedManager.isSupported())
            assertTrue(runCatching { unsupportedManager.connect(address) }.isFailure)
            assertEquals(0, unsupported.createdSockets.size)
        } finally {
            unsupportedManager.close()
        }

        val unpaired = FakePlatform(pairedPrinters = emptyList())
        val unpairedManager = BluetoothPrinterManager(unpaired)
        try {
            val result = runCatching { unpairedManager.connect(address) }
            assertTrue(result.isFailure)
            assertTrue(result.exceptionOrNull()?.message.orEmpty().contains("sudah dipasangkan"))
            assertEquals(0, unpaired.createdSockets.size)
        } finally {
            unpairedManager.close()
        }
    }

    @Test
    fun disabledBluetoothFailsBeforeSocketCreation() = runBlocking {
        val platform = FakePlatform(bluetoothEnabled = false)
        val manager = BluetoothPrinterManager(platform)
        try {
            val result = runCatching { manager.connect(address) }
            assertTrue(result.isFailure)
            assertTrue(result.exceptionOrNull()?.message.orEmpty().contains("Aktifkan Bluetooth"))
            assertEquals(0, platform.createdSockets.size)
        } finally {
            manager.close()
        }
    }

    @Test
    fun successfulConnectionSendsOnlyEncodedTestPageAndDisconnectsSafely() = runBlocking {
        val socket = FakeSocket()
        val platform = FakePlatform(socketFactory = { socket })
        val manager = BluetoothPrinterManager(platform)

        try {
            assertEquals(pairedDevice, manager.connect(address))
            assertEquals(pairedDevice, manager.connectedPrinter())

            manager.printTestReceipt()

            assertArrayEquals(EscPosTestReceiptEncoder.encode(), socket.output.toByteArray())
            manager.disconnect()
            assertNull(manager.connectedPrinter())
            assertTrue(socket.closed.get())
            manager.disconnect()
            assertNull(manager.connectedPrinter())
        } finally {
            manager.close()
        }
    }

    @Test
    fun connectionFailureClosesPendingSocketAndLeavesNoActiveDevice() = runBlocking {
        val socket = FakeSocket(connectFailure = IOException("RFCOMM connect failed"))
        val manager = BluetoothPrinterManager(FakePlatform(socketFactory = { socket }))
        try {
            val result = runCatching { manager.connect(address) }

            assertTrue(result.isFailure)
            assertTrue(socket.closed.get())
            assertNull(manager.connectedPrinter())
        } finally {
            manager.close()
        }
    }

    @Test
    fun connectionTimeoutClosesSocketAndDoesNotPublishDevice() = runBlocking {
        val socket = FakeSocket(blockUntilClosed = true)
        val manager = BluetoothPrinterManager(
            FakePlatform(socketFactory = { socket }),
            connectionTimeoutMillis = 75L
        )
        try {
            val result = runCatching { manager.connect(address) }

            assertTrue(result.exceptionOrNull() is SocketTimeoutException)
            assertTrue(socket.closed.get())
            assertNull(manager.connectedPrinter())
        } finally {
            manager.close()
        }
    }

    @Test
    fun coroutineCancellationDuringBlockingConnectClosesPendingSocket() = runBlocking {
        val socket = FakeSocket(blockUntilClosed = true)
        val manager = BluetoothPrinterManager(
            FakePlatform(socketFactory = { socket }),
            connectionTimeoutMillis = 10_000L
        )
        try {
            val attempt = async(Dispatchers.IO) { manager.connect(address) }
            assertTrue(socket.connectStarted.await(5, TimeUnit.SECONDS))

            attempt.cancelAndJoin()

            assertTrue(socket.closed.get())
            assertNull(manager.connectedPrinter())
        } finally {
            manager.close()
        }
    }

    @Test
    fun disconnectDuringConnectPreventsLateSocketFromBecomingActive() = runBlocking {
        val socket = FakeSocket(
            blockUntilClosed = true,
            allowSuccessfulConnectAfterClose = true
        )
        val manager = BluetoothPrinterManager(
            FakePlatform(socketFactory = { socket }),
            connectionTimeoutMillis = 10_000L
        )
        try {
            val attempt = async(Dispatchers.IO) {
                runCatching { manager.connect(address) }
            }
            assertTrue(socket.connectStarted.await(5, TimeUnit.SECONDS))

            manager.disconnect()
            val result = attempt.await()

            assertTrue(result.isFailure)
            assertTrue(socket.closed.get())
            assertNull(manager.connectedPrinter())
        } finally {
            manager.close()
        }
    }

    @Test
    fun disconnectDuringSocketCreationInvalidatesTheUnregisteredSocket() = runBlocking {
        val creationStarted = CountDownLatch(1)
        val allowSocketCreationToFinish = CountDownLatch(1)
        val socket = FakeSocket()
        val manager = BluetoothPrinterManager(
            FakePlatform(
                socketFactory = {
                    creationStarted.countDown()
                    check(allowSocketCreationToFinish.await(5, TimeUnit.SECONDS))
                    socket
                }
            ),
            connectionTimeoutMillis = 10_000L
        )
        try {
            val attempt = async(Dispatchers.IO) {
                runCatching { manager.connect(address) }
            }
            assertTrue(creationStarted.await(5, TimeUnit.SECONDS))

            manager.disconnect()
            allowSocketCreationToFinish.countDown()

            assertTrue(attempt.await().isFailure)
            assertTrue(socket.closed.get())
            assertNull(manager.connectedPrinter())
        } finally {
            allowSocketCreationToFinish.countDown()
            manager.close()
        }
    }

    @Test
    fun secondConnectInvalidatesFirstPendingAttemptAndRepeatedCloseIsSafe() = runBlocking {
        val firstSocket = FakeSocket(
            blockUntilClosed = true,
            allowSuccessfulConnectAfterClose = true
        )
        val secondSocket = FakeSocket()
        val sockets = mutableListOf(firstSocket, secondSocket)
        val manager = BluetoothPrinterManager(
            FakePlatform(socketFactory = { sockets.removeAt(0) }),
            connectionTimeoutMillis = 10_000L
        )
        try {
            val firstAttempt = async(Dispatchers.IO) {
                runCatching { manager.connect(address) }
            }
            assertTrue(firstSocket.connectStarted.await(5, TimeUnit.SECONDS))

            assertEquals(pairedDevice, manager.connect(address))
            assertTrue(firstAttempt.await().isFailure)
            assertTrue(firstSocket.closed.get())
            assertEquals(pairedDevice, manager.connectedPrinter())

            manager.disconnect()
            manager.disconnect()
            manager.close()
            manager.close()
            assertNull(manager.connectedPrinter())
            assertTrue(secondSocket.closed.get())
        } finally {
            manager.close()
        }
    }

    @Test
    fun writeFailureClosesTheOwnedActiveSocket() = runBlocking {
        val socket = FakeSocket(writeFailure = true)
        val manager = BluetoothPrinterManager(FakePlatform(socketFactory = { socket }))
        try {
            manager.connect(address)
            val result = runCatching { manager.printTestReceipt() }

            assertTrue(result.isFailure)
            assertTrue(socket.closed.get())
            assertNull(manager.connectedPrinter())
        } finally {
            manager.close()
        }
    }

    private class FakePlatform(
        private val supported: Boolean = true,
        private val permissionGranted: Boolean = true,
        private val bluetoothEnabled: Boolean = true,
        private val pairedPrinters: List<BluetoothPrinterDevice> =
            listOf(BluetoothPrinterDevice("Printer uji", "AA:BB:CC:DD:EE:FF")),
        private val socketFactory: (String) -> FakeSocket = { FakeSocket() }
    ) : BluetoothPrinterPlatform {
        val createdSockets = mutableListOf<FakeSocket>()

        override fun isSupported(): Boolean = supported
        override fun hasConnectPermission(): Boolean = permissionGranted
        override fun isBluetoothEnabled(): Boolean = bluetoothEnabled
        override fun getPairedPrinters(): List<BluetoothPrinterDevice> = pairedPrinters

        override fun createSocket(address: String): BluetoothPrinterSocket =
            socketFactory(address).also(createdSockets::add)
    }

    private class FakeSocket(
        private val blockUntilClosed: Boolean = false,
        private val allowSuccessfulConnectAfterClose: Boolean = false,
        private val connectFailure: Exception? = null,
        writeFailure: Boolean = false
    ) : BluetoothPrinterSocket {
        val closed = AtomicBoolean(false)
        val connectStarted = CountDownLatch(1)
        private val connectRelease = CountDownLatch(if (blockUntilClosed) 1 else 0)
        val output = ByteArrayOutputStream()
        @Volatile private var connected = false
        private val stream: OutputStream = if (writeFailure) {
            object : OutputStream() {
                override fun write(value: Int) {
                    throw IOException("simulated printer write failure")
                }

                override fun write(bytes: ByteArray, offset: Int, length: Int) {
                    throw IOException("simulated printer write failure")
                }
            }
        } else {
            output
        }

        override val isConnected: Boolean
            get() = connected

        override val outputStream: OutputStream
            get() = stream

        override fun connect() {
            connectStarted.countDown()
            if (blockUntilClosed) {
                check(connectRelease.await(5, TimeUnit.SECONDS)) {
                    "Fake RFCOMM connect did not receive close."
                }
            }
            connectFailure?.let { throw it }
            if (!closed.get() || allowSuccessfulConnectAfterClose) {
                connected = true
            }
        }

        override fun close() {
            closed.set(true)
            connected = false
            connectRelease.countDown()
        }
    }
}
