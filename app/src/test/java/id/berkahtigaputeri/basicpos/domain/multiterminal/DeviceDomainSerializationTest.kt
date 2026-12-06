package id.berkahtigaputeri.basicpos.domain.multiterminal

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class DeviceDomainSerializationTest {
    private val merchant = MerchantId("merchant-x-0001")
    private val store = StoreId("store-x-0001")

    private fun lifecycle(deviceId: DeviceId) =
        DeviceLifecycleState.start(
            deviceId, EventId("init-" + deviceId.value), 100L
        ).transition(
            EnrollmentStatus.PENDING_APPROVAL,
            EventId("pending-" + deviceId.value),
            DeviceLifecycleActor.DEVICE,
            DeviceLifecycleReason.ENROLLMENT_REQUESTED,
            200L
        ).transition(
            EnrollmentStatus.APPROVED,
            EventId("approved-" + deviceId.value),
            DeviceLifecycleActor.OWNER,
            DeviceLifecycleReason.OWNER_APPROVED,
            300L
        )

    @Test
    fun typedIdentityLifecycleAndRosterRoundTrip() {
        val authorityId = DeviceId("device-x-a-0001")
        val replicaId = DeviceId("device-x-b-0001")
        val authority = TerminalIdentity(
            merchant, store, authorityId, InstallationId("install-x-a-0001"),
            "Terminal A", TerminalRole.INVENTORY_AUTHORITY, EnrollmentStatus.APPROVED,
            CertificateId("certificate-x-a-01")
        )
        val replica = TerminalIdentity(
            merchant, store, replicaId, InstallationId("install-x-b-0001"),
            "Terminal B", TerminalRole.POS_REPLICA, EnrollmentStatus.APPROVED,
            CertificateId("certificate-x-b-01")
        )
        val assignments = StoreAuthorityAssignment(
            merchant, store, authorityId, AuthorityEpoch(8L)
        )
        val grants = (listOf(authority, replica)).flatMap { identity ->
            DeviceCapabilityPolicy.requiredCapabilities(identity.role).mapIndexed { index, capability ->
                DeviceCapabilityGrant(
                    EventId("grant-" + identity.deviceId.value + "-" + index),
                    merchant, store, identity.deviceId, capability, 350L
                )
            }
        }
        val roster = StoreDeviceRoster.create(
            merchant, store, assignments, listOf(authority, replica),
            listOf(lifecycle(authorityId), lifecycle(replicaId)), grants
        )

        assertEquals(authority, DeviceDomainCodec.fromRecord(DeviceDomainCodec.toRecord(authority)))
        assertEquals(
            assignments,
            DeviceDomainCodec.fromRecord(DeviceDomainCodec.toRecord(assignments))
        )
        assertEquals(
            roster.devices,
            DeviceDomainCodec.fromRecord(DeviceDomainCodec.toRecord(roster)).devices
        )
        assertEquals(
            roster.capabilityGrants,
            DeviceDomainCodec.fromRecord(DeviceDomainCodec.toRecord(roster)).capabilityGrants
        )
    }

    @Test
    fun rejectsUnsupportedSchemaAndUnknownEnumValues() {
        val identityRecord = TerminalIdentityRecord(
            schemaVersion = 7,
            merchantId = merchant.value,
            storeId = store.value,
            deviceId = "device-x-a-0001",
            installationId = "install-x-a-0001",
            displayLabel = "Terminal A",
            role = TerminalRole.INVENTORY_AUTHORITY.name,
            enrollmentStatus = EnrollmentStatus.APPROVED.name,
            certificateId = "certificate-x-a-01"
        )
        assertThrows(IllegalArgumentException::class.java) {
            DeviceDomainCodec.fromRecord(identityRecord)
        }
        assertThrows(IllegalArgumentException::class.java) {
            DeviceDomainCodec.fromRecord(identityRecord.copy(
                schemaVersion = 1,
                role = "ROOT_ADMIN"
            ))
        }
    }

    @Test
    fun rejectsCorruptLifecycleAuditDuringDeserialization() {
        val state = lifecycle(DeviceId("device-x-a-0001"))
        val valid = DeviceDomainCodec.toRecord(state)
        val corrupt = valid.copy(
            history = valid.history.mapIndexed { index, event ->
                if (index == 1) event.copy(toStatus = EnrollmentStatus.RETIRED.name) else event
            }
        )
        assertThrows(IllegalArgumentException::class.java) {
            DeviceDomainCodec.fromRecord(corrupt)
        }
    }
}
