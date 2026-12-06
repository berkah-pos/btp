package id.berkahtigaputeri.basicpos.domain.multiterminal

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class InventoryAuthorityPolicyTest {
    private val merchantX = MerchantId("merchant-x-0001")
    private val storeX = StoreId("store-x-0001")
    private val authorityX = TerminalIdentity(
        merchantX, storeX, DeviceId("device-x-a-0001"),
        InstallationId("install-x-a-0001"), "Terminal A",
        TerminalRole.INVENTORY_AUTHORITY, EnrollmentStatus.APPROVED,
        CertificateId("certificate-x-a-01")
    )
    private val replicaX = TerminalIdentity(
        merchantX, storeX, DeviceId("device-x-b-0001"),
        InstallationId("install-x-b-0001"), "Terminal B",
        TerminalRole.POS_REPLICA, EnrollmentStatus.APPROVED,
        CertificateId("certificate-x-b-01")
    )
    private val assignmentX = StoreAuthorityAssignment(
        merchantX, storeX, authorityX.deviceId, AuthorityEpoch(4L)
    )

    private fun command(
        merchantId: MerchantId = merchantX,
        storeId: StoreId = storeX,
        senderDeviceId: DeviceId = replicaX.deviceId,
        authorityDeviceId: DeviceId = authorityX.deviceId,
        epoch: AuthorityEpoch = AuthorityEpoch(4L),
        issued: Long = 900_000L,
        expires: Long = 1_020_000L,
        nonce: String = "0123456789abcdef0123456789abcdef"
    ) = AuthorityStockCommand(
        RequestId("message-0001"), merchantId, storeId, senderDeviceId,
        authorityDeviceId, epoch, StockCommandType.APPLY_STOCK_MOVEMENT,
        issued, expires, nonce
    )

    @Test
    fun approvesOnlyAnEnrolledReplicaInMatchingStoreAndEpoch() {
        assertNull(
            InventoryAuthorityPolicy.authorize(
                authorityX, replicaX, assignmentX, command(), nowEpochMillis = 950_000L
            )
        )
    }

    @Test
    fun rejectsAnotherMerchantAndAnotherStore() {
        assertEquals(
            AuthorityRejection.MERCHANT_MISMATCH,
            InventoryAuthorityPolicy.authorize(
                authorityX, replicaX, assignmentX,
                command(merchantId = MerchantId("merchant-y-0001")), 950_000L
            )
        )
        assertEquals(
            AuthorityRejection.STORE_MISMATCH,
            InventoryAuthorityPolicy.authorize(
                authorityX, replicaX, assignmentX,
                command(storeId = StoreId("store-x-other")), 950_000L
            )
        )
    }

    @Test
    fun rejectsAuthorityScopeAndSenderIdentityMismatch() {
        assertEquals(
            AuthorityRejection.STORE_MISMATCH,
            InventoryAuthorityPolicy.authorize(
                authorityX.copy(storeId = StoreId("store-x-other")),
                replicaX, assignmentX, command(), 950_000L
            )
        )
        assertEquals(
            AuthorityRejection.SENDER_IDENTITY_MISMATCH,
            InventoryAuthorityPolicy.authorize(
                authorityX, replicaX, assignmentX,
                command(senderDeviceId = DeviceId("device-x-c-0001")), 950_000L
            )
        )
    }

    @Test
    fun rejectsUnapprovedOrRevokedSenderAndReplicaImpersonation() {
        assertEquals(
            AuthorityRejection.SENDER_NOT_APPROVED,
            InventoryAuthorityPolicy.authorize(
                authorityX,
                replicaX.copy(enrollmentStatus = EnrollmentStatus.SUSPENDED),
                assignmentX, command(), 950_000L
            )
        )
        assertEquals(
            AuthorityRejection.SENDER_IS_NOT_REPLICA,
            InventoryAuthorityPolicy.authorize(
                authorityX,
                authorityX.copy(deviceId = DeviceId("device-x-c-0001")),
                assignmentX,
                command(senderDeviceId = DeviceId("device-x-c-0001")),
                950_000L
            )
        )
    }

    @Test
    fun rejectsWrongAuthorityTargetAndStaleEpoch() {
        assertEquals(
            AuthorityRejection.AUTHORITY_TARGET_MISMATCH,
            InventoryAuthorityPolicy.authorize(
                authorityX, replicaX, assignmentX,
                command(authorityDeviceId = DeviceId("device-x-old-1")), 950_000L
            )
        )
        assertEquals(
            AuthorityRejection.STALE_AUTHORITY_EPOCH,
            InventoryAuthorityPolicy.authorize(
                authorityX, replicaX, assignmentX,
                command(epoch = AuthorityEpoch(3L)), 950_000L
            )
        )
    }

    @Test
    fun rejectsExpiredFutureAndMalformedMessages() {
        assertEquals(
            AuthorityRejection.MESSAGE_EXPIRED,
            InventoryAuthorityPolicy.authorize(
                authorityX, replicaX, assignmentX,
                command(issued = 100_000L, expires = 200_000L), 300_000L
            )
        )
        assertEquals(
            AuthorityRejection.MESSAGE_FROM_FUTURE,
            InventoryAuthorityPolicy.authorize(
                authorityX, replicaX, assignmentX,
                command(issued = 1_000_000L, expires = 1_120_000L), 800_000L
            )
        )
        assertEquals(
            AuthorityRejection.INVALID_NONCE,
            InventoryAuthorityPolicy.authorize(
                authorityX, replicaX, assignmentX, command(nonce = "short"), 950_000L
            )
        )
    }
}
