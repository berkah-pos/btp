package id.berkahtigaputeri.basicpos.data.multiterminal

import java.util.UUID
import id.berkahtigaputeri.basicpos.domain.multiterminal.DeviceId
import id.berkahtigaputeri.basicpos.domain.multiterminal.InstallationId
import id.berkahtigaputeri.basicpos.domain.multiterminal.MerchantId
import id.berkahtigaputeri.basicpos.domain.multiterminal.StoreId

/**
 * Generates opaque, random identities. These IDs scope records but are not authentication
 * credentials; device authentication must still use the Keystore key and signed credential.
 */
object OpaqueIdentityGenerator {
    fun newMerchantId() = MerchantId(newValue())
    fun newStoreId() = StoreId(newValue())
    fun newDeviceId() = DeviceId(newValue())
    fun newInstallationId() = InstallationId(newValue())

    private fun newValue(): String = UUID.randomUUID().toString().replace("-", "")
}
