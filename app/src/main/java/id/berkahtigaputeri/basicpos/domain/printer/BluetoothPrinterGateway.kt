package id.berkahtigaputeri.basicpos.domain.printer

data class BluetoothPrinterDevice(
    val name: String,
    val address: String
)

/**
 * Domain-facing contract for locally paired thermal printers.
 * Android Bluetooth transport and permission APIs stay in the data implementation.
 */
interface BluetoothPrinterGateway {
    fun isSupported(): Boolean
    fun hasConnectPermission(): Boolean
    fun connectedPrinter(): BluetoothPrinterDevice?
    fun isBluetoothEnabled(): Boolean
    suspend fun getPairedPrinters(): List<BluetoothPrinterDevice>
    suspend fun connect(address: String): BluetoothPrinterDevice
    suspend fun disconnect()
    suspend fun printTestReceipt()
    fun close()
}
