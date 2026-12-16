package id.berkahtigaputeri.basicpos.ui.settings

import id.berkahtigaputeri.basicpos.domain.printer.BluetoothPrinterDevice
import id.berkahtigaputeri.basicpos.domain.printer.BluetoothPrinterGateway
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BluetoothPrinterViewModelTest {

    @Test
    fun viewModelCanBeConstructedWithDomainPrinterPort() {
        val gateway = FakeBluetoothPrinterGateway(
            supported = false,
            permissionGranted = false
        )

        val viewModel = BluetoothPrinterViewModel(gateway)

        assertFalse(viewModel.uiState.value.bluetoothSupported)
        assertNull(viewModel.uiState.value.selectedPrinter)
        assertFalse(viewModel.uiState.value.isConnected)
    }

    @Test
    fun missingPermissionStopsRefreshWithoutRetryingBluetoothOperations() {
        val gateway = FakeBluetoothPrinterGateway(
            supported = true,
            permissionGranted = false
        )
        val viewModel = BluetoothPrinterViewModel(gateway)

        viewModel.refreshPairedPrinters()

        assertTrue(viewModel.uiState.value.permissionRequired)
        assertEquals(0, gateway.pairedPrinterReads)
        assertEquals(0, gateway.bluetoothStateReads)
    }

    private class FakeBluetoothPrinterGateway(
        private val supported: Boolean,
        private val permissionGranted: Boolean
    ) : BluetoothPrinterGateway {
        var pairedPrinterReads = 0
        var bluetoothStateReads = 0

        override fun isSupported(): Boolean = supported
        override fun hasConnectPermission(): Boolean = permissionGranted
        override fun connectedPrinter(): BluetoothPrinterDevice? = null
        override fun isBluetoothEnabled(): Boolean {
            bluetoothStateReads += 1
            return true
        }
        override suspend fun getPairedPrinters(): List<BluetoothPrinterDevice> {
            pairedPrinterReads += 1
            return emptyList()
        }
        override suspend fun connect(address: String): BluetoothPrinterDevice =
            BluetoothPrinterDevice(name = "Test printer", address = address)
        override suspend fun disconnect() = Unit
        override suspend fun printTestReceipt() = Unit
        override fun close() = Unit
    }
}
