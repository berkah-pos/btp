package id.berkahtigaputeri.basicpos.domain.multiterminal

import java.util.ArrayList
import java.util.Collections

enum class DeviceCapability {
    READ_CATALOG,
    READ_STOCK_PROJECTION,
    SUBMIT_STOCK_COMMAND,
    WRITE_CANONICAL_STOCK,
    ACCEPT_STOCK_COMMANDS
}

data class DeviceCapabilityGrant(
    val grantEventId: EventId,
    val merchantId: MerchantId,
    val storeId: StoreId,
    val deviceId: DeviceId,
    val capability: DeviceCapability,
    val grantedAtEpochMillis: Long,
    val revokedAtEpochMillis: Long? = null,
    val revocationEventId: EventId? = null
) {
    init {
        require(grantedAtEpochMillis > 0L) { "Waktu pemberian capability tidak valid." }
        require((revokedAtEpochMillis == null) == (revocationEventId == null)) {
            "Waktu dan event pencabutan capability harus tersedia bersamaan."
        }
        revokedAtEpochMillis?.let {
            require(it >= grantedAtEpochMillis) {
                "Waktu pencabutan capability tidak boleh mendahului pemberian."
            }
        }
    }

    val isActive: Boolean
        get() = revokedAtEpochMillis == null

    fun revoke(eventId: EventId, revokedAtEpochMillis: Long): DeviceCapabilityGrant {
        require(isActive) { "Capability sudah dicabut." }
        require(revokedAtEpochMillis >= grantedAtEpochMillis && revokedAtEpochMillis > 0L) {
            "Waktu pencabutan capability tidak valid."
        }
        require(eventId != grantEventId) { "Event pencabutan harus berbeda dari event pemberian." }
        return copy(
            revokedAtEpochMillis = revokedAtEpochMillis,
            revocationEventId = eventId
        )
    }
}

object DeviceCapabilityPolicy {
    private val authorityCapabilities = setOf(
        DeviceCapability.READ_CATALOG,
        DeviceCapability.READ_STOCK_PROJECTION,
        DeviceCapability.WRITE_CANONICAL_STOCK,
        DeviceCapability.ACCEPT_STOCK_COMMANDS
    )
    private val replicaCapabilities = setOf(
        DeviceCapability.READ_CATALOG,
        DeviceCapability.READ_STOCK_PROJECTION,
        DeviceCapability.SUBMIT_STOCK_COMMAND
    )

    fun requiredCapabilities(role: TerminalRole): Set<DeviceCapability> =
        when (role) {
            TerminalRole.INVENTORY_AUTHORITY -> authorityCapabilities
            TerminalRole.POS_REPLICA -> replicaCapabilities
        }

    fun isAllowed(role: TerminalRole, capability: DeviceCapability): Boolean =
        capability in requiredCapabilities(role)

    fun canPerform(
        identity: TerminalIdentity,
        grants: Collection<DeviceCapabilityGrant>,
        capability: DeviceCapability
    ): Boolean {
        if (identity.enrollmentStatus != EnrollmentStatus.APPROVED) return false
        if (!isAllowed(identity.role, capability)) return false
        return grants.any {
            it.isActive &&
                it.merchantId == identity.merchantId &&
                it.storeId == identity.storeId &&
                it.deviceId == identity.deviceId &&
                it.capability == capability
        }
    }
}

/**
 * Immutable validated snapshot of devices registered to one active store.
 * Exactly one approved authority is mandatory; replicas remain read-only for canonical stock.
 */
class StoreDeviceRoster private constructor(
    val merchantId: MerchantId,
    val storeId: StoreId,
    val authorityAssignment: StoreAuthorityAssignment,
    devices: Collection<TerminalIdentity>,
    lifecycleStates: Collection<DeviceLifecycleState>,
    capabilityGrants: Collection<DeviceCapabilityGrant>
) {
    val devices: List<TerminalIdentity> =
        Collections.unmodifiableList(ArrayList(devices))
    val lifecycleStates: List<DeviceLifecycleState> =
        Collections.unmodifiableList(ArrayList(lifecycleStates))
    val capabilityGrants: List<DeviceCapabilityGrant> =
        Collections.unmodifiableList(ArrayList(capabilityGrants))

    fun capabilitiesFor(deviceId: DeviceId): Set<DeviceCapability> {
        val identity = devices.firstOrNull { it.deviceId == deviceId } ?: return emptySet()
        val values = capabilityGrants.asSequence()
            .filter { it.deviceId == identity.deviceId && it.isActive }
            .map { it.capability }
            .toCollection(LinkedHashSet())
        return Collections.unmodifiableSet(values)
    }

    fun canPerform(deviceId: DeviceId, capability: DeviceCapability): Boolean {
        val identity = devices.firstOrNull { it.deviceId == deviceId } ?: return false
        return DeviceCapabilityPolicy.canPerform(identity, capabilityGrants, capability)
    }

    companion object {
        fun create(
            merchantId: MerchantId,
            storeId: StoreId,
            authorityAssignment: StoreAuthorityAssignment,
            devices: Collection<TerminalIdentity>,
            lifecycleStates: Collection<DeviceLifecycleState>,
            capabilityGrants: Collection<DeviceCapabilityGrant>
        ): StoreDeviceRoster {
            val result = StoreDeviceRoster(
                merchantId, storeId, authorityAssignment,
                devices, lifecycleStates, capabilityGrants
            )
            result.validate()
            return result
        }
    }

    private fun validate() {
        require(devices.isNotEmpty()) { "Store wajib memiliki minimal satu terminal." }
        require(authorityAssignment.merchantId == merchantId) {
            "Authority assignment berasal dari merchant lain."
        }
        require(authorityAssignment.storeId == storeId) {
            "Authority assignment berasal dari store lain."
        }
        require(devices.all { it.merchantId == merchantId && it.storeId == storeId }) {
            "Terminal dari merchant/store lain tidak boleh masuk ke roster."
        }
        require(devices.map { it.deviceId }.distinct().size == devices.size) {
            "Device ID dalam store harus unik."
        }
        require(devices.map { it.installationId }.distinct().size == devices.size) {
            "Satu installation ID tidak boleh digunakan beberapa device."
        }
        val certificateIds = devices.mapNotNull { it.certificateId }
        require(certificateIds.distinct().size == certificateIds.size) {
            "Certificate ID harus unik per device."
        }

        val activeAuthorities = devices.filter {
            it.role == TerminalRole.INVENTORY_AUTHORITY &&
                it.enrollmentStatus == EnrollmentStatus.APPROVED
        }
        require(activeAuthorities.size == 1) {
            "Store aktif wajib memiliki tepat satu Inventory Authority yang approved."
        }
        require(activeAuthorities.single().deviceId == authorityAssignment.authorityDeviceId) {
            "Authority assignment tidak menunjuk Inventory Authority aktif."
        }

        require(lifecycleStates.map { it.deviceId }.distinct().size == lifecycleStates.size) {
            "Riwayat lifecycle per device harus unik."
        }
        require(lifecycleStates.size == devices.size) {
            "Setiap terminal wajib memiliki satu aggregate lifecycle."
        }
        val lifecycleByDevice = lifecycleStates.associateBy { it.deviceId }
        devices.forEach { identity ->
            val state = lifecycleByDevice[identity.deviceId]
                ?: throw IllegalArgumentException("Riwayat lifecycle terminal tidak ditemukan.")
            require(state.status == identity.enrollmentStatus) {
                "Status terminal tidak cocok dengan aggregate lifecycle."
            }
        }

        val devicesById = devices.associateBy { it.deviceId }
        require(capabilityGrants.all { it.merchantId == merchantId && it.storeId == storeId }) {
            "Capability grant lintas merchant/store ditolak."
        }
        require(capabilityGrants.all { it.deviceId in devicesById }) {
            "Capability grant menunjuk device yang tidak terdaftar."
        }

        val eventIds = capabilityGrants.flatMap { grant ->
            listOfNotNull(grant.grantEventId, grant.revocationEventId)
        }
        require(eventIds.distinct().size == eventIds.size) {
            "Event ID capability grant/revocation harus unik."
        }

        capabilityGrants.forEach { grant ->
            val identity = devicesById.getValue(grant.deviceId)
            require(DeviceCapabilityPolicy.isAllowed(identity.role, grant.capability)) {
                "Role " + identity.role + " tidak boleh menerima capability " + grant.capability + "."
            }
            if (grant.isActive) {
                require(identity.enrollmentStatus == EnrollmentStatus.APPROVED) {
                    "Terminal non-approved tidak boleh memiliki capability aktif."
                }
            }
        }

        devices.forEach { identity ->
            val active = capabilityGrants.filter {
                it.deviceId == identity.deviceId && it.isActive
            }
            require(active.map { it.capability }.distinct().size == active.size) {
                "Capability aktif tidak boleh digandakan untuk satu terminal."
            }
            if (identity.enrollmentStatus == EnrollmentStatus.APPROVED) {
                require(active.map { it.capability }.toSet()
                    .containsAll(DeviceCapabilityPolicy.requiredCapabilities(identity.role))) {
                    "Terminal approved belum memiliki capability minimum untuk role-nya."
                }
            } else {
                require(active.isEmpty()) {
                    "Capability harus dicabut saat terminal tidak lagi approved."
                }
            }
        }
    }
}
