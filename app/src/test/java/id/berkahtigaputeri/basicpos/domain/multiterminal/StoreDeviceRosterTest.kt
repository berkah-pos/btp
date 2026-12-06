package id.berkahtigaputeri.basicpos.domain.multiterminal

import org.junit.Assert.assertFalse
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.assertThrows
import org.junit.Test

class StoreDeviceRosterTest {
    private val merchant = MerchantId("merchant-x-0001")
    private val store = StoreId("store-x-0001")

    private data class Fixture(
        val identity: TerminalIdentity,
        val lifecycle: DeviceLifecycleState
    )

    private fun lifecycle(deviceId: DeviceId, target: EnrollmentStatus): DeviceLifecycleState {
        var state = DeviceLifecycleState.start(
            deviceId, EventId("init-" + deviceId.value), 100L
        )
        if (target == EnrollmentStatus.UNENROLLED) return state
        state = state.transition(
            EnrollmentStatus.PENDING_APPROVAL,
            EventId("pending-" + deviceId.value),
            DeviceLifecycleActor.DEVICE,
            DeviceLifecycleReason.ENROLLMENT_REQUESTED,
            200L
        )
        if (target == EnrollmentStatus.PENDING_APPROVAL) return state
        state = state.transition(
            EnrollmentStatus.APPROVED,
            EventId("approved-" + deviceId.value),
            DeviceLifecycleActor.OWNER,
            DeviceLifecycleReason.OWNER_APPROVED,
            300L
        )
        if (target == EnrollmentStatus.APPROVED) return state
        state = state.transition(
            EnrollmentStatus.SUSPENDED,
            EventId("suspended-" + deviceId.value),
            DeviceLifecycleActor.OWNER,
            DeviceLifecycleReason.OWNER_SUSPENDED,
            400L
        )
        if (target == EnrollmentStatus.SUSPENDED) return state
        throw IllegalArgumentException("Fixture status tidak didukung.")
    }

    private fun device(
        suffix: String,
        role: TerminalRole,
        status: EnrollmentStatus = EnrollmentStatus.APPROVED
    ): Fixture {
        val id = DeviceId("device-x-" + suffix)
        return Fixture(
            identity = TerminalIdentity(
                merchant, store, id, InstallationId("install-x-" + suffix),
                "Terminal " + suffix, role, status,
                CertificateId("cert-x-" + suffix)
            ),
            lifecycle = lifecycle(id, status)
        )
    }

    private fun grants(device: Fixture): List<DeviceCapabilityGrant> =
        DeviceCapabilityPolicy.requiredCapabilities(device.identity.role).mapIndexed { index, capability ->
            DeviceCapabilityGrant(
                grantEventId = EventId(
                    "grant-" + device.identity.deviceId.value + "-" + index
                ),
                merchantId = device.identity.merchantId,
                storeId = device.identity.storeId,
                deviceId = device.identity.deviceId,
                capability = capability,
                grantedAtEpochMillis = 350L
            )
        }

    private fun roster(
        devices: List<Fixture>,
        grants: List<DeviceCapabilityGrant> = devices.flatMap(::grants),
        authority: DeviceId = DeviceId("device-x-authority")
    ) = StoreDeviceRoster.create(
        merchant, store,
        StoreAuthorityAssignment(merchant, store, authority, AuthorityEpoch(1L)),
        devices.map { it.identity },
        devices.map { it.lifecycle },
        grants
    )

    @Test
    fun allowsExactlyOneAuthorityAndMultipleReadOnlyReplicas() {
        val authority = device("authority", TerminalRole.INVENTORY_AUTHORITY)
        val replicaB = device("replica-b", TerminalRole.POS_REPLICA)
        val replicaC = device("replica-c", TerminalRole.POS_REPLICA)
        val result = roster(
            listOf(authority, replicaB, replicaC),
            authority = authority.identity.deviceId
        )

        assertEquals(3, result.devices.size)
        assertTrue(result.canPerform(replicaB.identity.deviceId, DeviceCapability.READ_CATALOG))
        assertTrue(result.canPerform(replicaB.identity.deviceId, DeviceCapability.READ_STOCK_PROJECTION))
        assertTrue(result.canPerform(replicaB.identity.deviceId, DeviceCapability.SUBMIT_STOCK_COMMAND))
        assertFalse(result.canPerform(replicaB.identity.deviceId, DeviceCapability.WRITE_CANONICAL_STOCK))
        assertTrue(result.canPerform(authority.identity.deviceId, DeviceCapability.WRITE_CANONICAL_STOCK))
    }

    @Test
    fun rejectsZeroOrMultipleApprovedAuthorities() {
        val authority = device("authority", TerminalRole.INVENTORY_AUTHORITY)
        val replica = device("replica-b", TerminalRole.POS_REPLICA)
        assertThrows(IllegalArgumentException::class.java) {
            roster(listOf(replica), authority = authority.identity.deviceId)
        }
        val second = device("authority-2", TerminalRole.INVENTORY_AUTHORITY)
        assertThrows(IllegalArgumentException::class.java) {
            roster(listOf(authority, second), authority = authority.identity.deviceId)
        }
    }

    @Test
    fun rejectsWrongScopeAndDuplicateDeviceOrInstallationIdentity() {
        val authority = device("authority", TerminalRole.INVENTORY_AUTHORITY)
        val replica = device("replica-b", TerminalRole.POS_REPLICA)
        assertThrows(IllegalArgumentException::class.java) {
            StoreDeviceRoster.create(
                merchant, store,
                StoreAuthorityAssignment(merchant, StoreId("store-x-other"), authority.identity.deviceId, AuthorityEpoch(1L)),
                listOf(authority.identity, replica.identity),
                listOf(authority.lifecycle, replica.lifecycle),
                grants(authority) + grants(replica)
            )
        }
        val crossMerchant = replica.identity.copy(merchantId = MerchantId("merchant-y-0001"))
        assertThrows(IllegalArgumentException::class.java) {
            StoreDeviceRoster.create(
                merchant, store,
                StoreAuthorityAssignment(merchant, store, authority.identity.deviceId, AuthorityEpoch(1L)),
                listOf(authority.identity, crossMerchant),
                listOf(authority.lifecycle, replica.lifecycle),
                grants(authority) + grants(replica)
            )
        }
        val duplicateInstall = replica.identity.copy(
            installationId = authority.identity.installationId
        )
        assertThrows(IllegalArgumentException::class.java) {
            StoreDeviceRoster.create(
                merchant, store,
                StoreAuthorityAssignment(merchant, store, authority.identity.deviceId, AuthorityEpoch(1L)),
                listOf(authority.identity, duplicateInstall),
                listOf(authority.lifecycle, replica.lifecycle),
                grants(authority) + grants(replica)
            )
        }
    }

    @Test
    fun rejectsReplicaCanonicalWriteAndMissingRequiredCapability() {
        val authority = device("authority", TerminalRole.INVENTORY_AUTHORITY)
        val replica = device("replica-b", TerminalRole.POS_REPLICA)
        val unsafe = DeviceCapabilityGrant(
            EventId("unsafe-replica-write"), merchant, store,
            replica.identity.deviceId, DeviceCapability.WRITE_CANONICAL_STOCK, 350L
        )
        assertThrows(IllegalArgumentException::class.java) {
            roster(
                listOf(authority, replica),
                grants(authority) + grants(replica) + unsafe,
                authority.identity.deviceId
            )
        }
        val incomplete = grants(replica).filterNot {
            it.capability == DeviceCapability.SUBMIT_STOCK_COMMAND
        }
        assertThrows(IllegalArgumentException::class.java) {
            roster(
                listOf(authority, replica),
                grants(authority) + incomplete,
                authority.identity.deviceId
            )
        }
    }

    @Test
    fun requiresSuspendedDevicesToHaveNoActiveCapabilityGrants() {
        val authority = device("authority", TerminalRole.INVENTORY_AUTHORITY)
        val approvedReplica = device("replica-b", TerminalRole.POS_REPLICA)
        val suspendedReplica = device(
            "replica-b", TerminalRole.POS_REPLICA, EnrollmentStatus.SUSPENDED
        )
        assertThrows(IllegalArgumentException::class.java) {
            roster(
                listOf(authority, suspendedReplica),
                grants(authority) + grants(approvedReplica),
                authority.identity.deviceId
            )
        }
        val revoked = grants(approvedReplica).mapIndexed { index, grant ->
            grant.revoke(
                EventId("revoke-replica-" + index), 400L
            )
        }
        val safe = roster(
            listOf(authority, suspendedReplica),
            grants(authority) + revoked,
            authority.identity.deviceId
        )
        assertTrue(safe.capabilitiesFor(suspendedReplica.identity.deviceId).isEmpty())
    }

    @Test
    fun rejectsLifecycleProjectionMismatch() {
        val authority = device("authority", TerminalRole.INVENTORY_AUTHORITY)
        val replica = device("replica-b", TerminalRole.POS_REPLICA)
        val suspendedLifecycle = replica.lifecycle.transition(
            EnrollmentStatus.SUSPENDED,
            EventId("event-suspend-b-01"),
            DeviceLifecycleActor.OWNER,
            DeviceLifecycleReason.OWNER_SUSPENDED,
            400L
        )
        assertThrows(IllegalArgumentException::class.java) {
            StoreDeviceRoster.create(
                merchant, store,
                StoreAuthorityAssignment(merchant, store, authority.identity.deviceId, AuthorityEpoch(1L)),
                listOf(authority.identity, replica.identity),
                listOf(authority.lifecycle, suspendedLifecycle),
                grants(authority) + grants(replica)
            )
        }
    }
}
