package id.berkahtigaputeri.basicpos.domain.multiterminal

/**
 * Versioned primitive-only records are the serialization boundary for the merchant/device
 * domain. They intentionally avoid Android, Room and transport dependencies. A later wire
 * protocol layer owns JSON framing, canonical bytes, signatures and network size limits.
 */
data class TerminalIdentityRecord(
    val schemaVersion: Int = 1,
    val merchantId: String,
    val storeId: String,
    val deviceId: String,
    val installationId: String,
    val displayLabel: String,
    val role: String,
    val enrollmentStatus: String,
    val certificateId: String?
)

data class StoreAuthorityAssignmentRecord(
    val schemaVersion: Int = 1,
    val merchantId: String,
    val storeId: String,
    val authorityDeviceId: String,
    val authorityEpoch: Long
)

data class DeviceCapabilityGrantRecord(
    val schemaVersion: Int = 1,
    val grantEventId: String,
    val merchantId: String,
    val storeId: String,
    val deviceId: String,
    val capability: String,
    val grantedAtEpochMillis: Long,
    val revokedAtEpochMillis: Long?,
    val revocationEventId: String?
)

data class DeviceLifecycleAuditEventRecord(
    val eventId: String,
    val deviceId: String,
    val fromStatus: String?,
    val toStatus: String,
    val actor: String,
    val reason: String,
    val occurredAtEpochMillis: Long
)

data class DeviceLifecycleStateRecord(
    val schemaVersion: Int = 1,
    val deviceId: String,
    val status: String,
    val history: List<DeviceLifecycleAuditEventRecord>
)

data class StoreDeviceRosterRecord(
    val schemaVersion: Int = 1,
    val merchantId: String,
    val storeId: String,
    val authorityAssignment: StoreAuthorityAssignmentRecord,
    val devices: List<TerminalIdentityRecord>,
    val lifecycleStates: List<DeviceLifecycleStateRecord>,
    val capabilityGrants: List<DeviceCapabilityGrantRecord>
)

object DeviceDomainCodec {
    const val CURRENT_SCHEMA_VERSION = 1

    fun toRecord(identity: TerminalIdentity) = TerminalIdentityRecord(
        merchantId = identity.merchantId.value,
        storeId = identity.storeId.value,
        deviceId = identity.deviceId.value,
        installationId = identity.installationId.value,
        displayLabel = identity.displayLabel,
        role = identity.role.name,
        enrollmentStatus = identity.enrollmentStatus.name,
        certificateId = identity.certificateId?.value
    )

    fun fromRecord(record: TerminalIdentityRecord): TerminalIdentity {
        requireVersion(record.schemaVersion)
        return TerminalIdentity(
            merchantId = MerchantId(record.merchantId),
            storeId = StoreId(record.storeId),
            deviceId = DeviceId(record.deviceId),
            installationId = InstallationId(record.installationId),
            displayLabel = record.displayLabel,
            role = decodeEnum(record.role, "terminal role"),
            enrollmentStatus = decodeEnum(record.enrollmentStatus, "enrollment status"),
            certificateId = record.certificateId?.let(::CertificateId)
        )
    }

    fun toRecord(assignment: StoreAuthorityAssignment) = StoreAuthorityAssignmentRecord(
        merchantId = assignment.merchantId.value,
        storeId = assignment.storeId.value,
        authorityDeviceId = assignment.authorityDeviceId.value,
        authorityEpoch = assignment.authorityEpoch.value
    )

    fun fromRecord(record: StoreAuthorityAssignmentRecord): StoreAuthorityAssignment {
        requireVersion(record.schemaVersion)
        return StoreAuthorityAssignment(
            merchantId = MerchantId(record.merchantId),
            storeId = StoreId(record.storeId),
            authorityDeviceId = DeviceId(record.authorityDeviceId),
            authorityEpoch = AuthorityEpoch(record.authorityEpoch)
        )
    }

    fun toRecord(grant: DeviceCapabilityGrant) = DeviceCapabilityGrantRecord(
        grantEventId = grant.grantEventId.value,
        merchantId = grant.merchantId.value,
        storeId = grant.storeId.value,
        deviceId = grant.deviceId.value,
        capability = grant.capability.name,
        grantedAtEpochMillis = grant.grantedAtEpochMillis,
        revokedAtEpochMillis = grant.revokedAtEpochMillis,
        revocationEventId = grant.revocationEventId?.value
    )

    fun fromRecord(record: DeviceCapabilityGrantRecord): DeviceCapabilityGrant {
        requireVersion(record.schemaVersion)
        return DeviceCapabilityGrant(
            grantEventId = EventId(record.grantEventId),
            merchantId = MerchantId(record.merchantId),
            storeId = StoreId(record.storeId),
            deviceId = DeviceId(record.deviceId),
            capability = decodeEnum(record.capability, "device capability"),
            grantedAtEpochMillis = record.grantedAtEpochMillis,
            revokedAtEpochMillis = record.revokedAtEpochMillis,
            revocationEventId = record.revocationEventId?.let(::EventId)
        )
    }

    fun toRecord(state: DeviceLifecycleState) = DeviceLifecycleStateRecord(
        deviceId = state.deviceId.value,
        status = state.status.name,
        history = state.history.map { event ->
            DeviceLifecycleAuditEventRecord(
                eventId = event.eventId.value,
                deviceId = event.deviceId.value,
                fromStatus = event.fromStatus?.name,
                toStatus = event.toStatus.name,
                actor = event.actor.name,
                reason = event.reason.name,
                occurredAtEpochMillis = event.occurredAtEpochMillis
            )
        }
    )

    fun fromRecord(record: DeviceLifecycleStateRecord): DeviceLifecycleState {
        requireVersion(record.schemaVersion)
        val deviceId = DeviceId(record.deviceId)
        val events = record.history.map { event ->
            DeviceLifecycleAuditEvent(
                eventId = EventId(event.eventId),
                deviceId = DeviceId(event.deviceId),
                fromStatus = event.fromStatus?.let {
                    decodeEnum<EnrollmentStatus>(it, "lifecycle source status")
                },
                toStatus = decodeEnum(event.toStatus, "lifecycle target status"),
                actor = decodeEnum(event.actor, "lifecycle actor"),
                reason = decodeEnum(event.reason, "lifecycle reason"),
                occurredAtEpochMillis = event.occurredAtEpochMillis
            )
        }
        return DeviceLifecycleState.restore(
            deviceId = deviceId,
            currentStatus = decodeEnum(record.status, "current lifecycle status"),
            history = events
        )
    }

    fun toRecord(roster: StoreDeviceRoster) = StoreDeviceRosterRecord(
        merchantId = roster.merchantId.value,
        storeId = roster.storeId.value,
        authorityAssignment = toRecord(roster.authorityAssignment),
        devices = roster.devices.map(::toRecord),
        lifecycleStates = roster.lifecycleStates.map(::toRecord),
        capabilityGrants = roster.capabilityGrants.map(::toRecord)
    )

    fun fromRecord(record: StoreDeviceRosterRecord): StoreDeviceRoster {
        requireVersion(record.schemaVersion)
        return StoreDeviceRoster.create(
            merchantId = MerchantId(record.merchantId),
            storeId = StoreId(record.storeId),
            authorityAssignment = fromRecord(record.authorityAssignment),
            devices = record.devices.map(::fromRecord),
            lifecycleStates = record.lifecycleStates.map(::fromRecord),
            capabilityGrants = record.capabilityGrants.map(::fromRecord)
        )
    }

    private fun requireVersion(version: Int) {
        require(version == CURRENT_SCHEMA_VERSION) {
            "Versi record domain perangkat tidak didukung."
        }
    }

    private inline fun <reified T : Enum<T>> decodeEnum(value: String, field: String): T =
        runCatching { enumValueOf<T>(value) }.getOrElse {
            throw IllegalArgumentException("Nilai " + field + " tidak dikenal.")
        }
}
