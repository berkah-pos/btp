package id.berkahtigaputeri.basicpos.domain.multiterminal

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class InventoryAuthorityPolicyTest {
    private val merchantX = MerchantId("merchant-x-0001")
    private val storeX = StoreId("store-x-0001")
    private val authorityX = TerminalIdentity(
        merchantId = merchantX,
        storeId = storeX,
        deviceId = DeviceId("device-x-a-0001"),
        installationId = InstallationId("install-x-a-0001"),
        displayLabel = "Terminal A",
        role = TerminalRole.INVENTORY_AUTHORITY,
        enrollmentStatus = EnrollmentStatus.APPROVED
    )
    private val replicaX = TerminalIdentity(
        merchantId = merchantX,
        storeId = storeX,
        deviceId = DeviceId("device-x-b-0001"),
        installationId = InstallationId("install-x-b-0001"),
        displayLabel = "Terminal B",
        role = TerminalRole.POS_REPLICA,
        enrollmentStatus = EnrollmentStatus.APPROVED
    )
    private val assignmentX = StoreAuthorityAssignment(
        merchantId = merchantX,
        storeId = storeX,
        authorityDeviceId = authorityX.deviceId,
        authorityEpoch = 4L
    )

    private fun command(
        merchantId: MerchantId = merchantX,
        storeId: StoreId = storeX,
        senderDeviceId: DeviceId = replicaX.deviceId,
        authorityDeviceId: DeviceId = authorityX.deviceId,
        epoch: Long = 4L,
        issued: Long = 900_000L,
        expires: Long = 1_020_000L,
        nonce: String = "0123456789abcdef0123456789abcdef"
    ) = AuthorityStockCommand(
        messageId = "message-0001",
        merchantId = merchantId,
        storeId = storeId,
        senderDeviceId = senderDeviceId,
        targetAuthorityDeviceId = authorityDeviceId,
        authorityEpoch = epoch,
        type = StockCommandType.APPLY_STOCK_MOVEMENT,
        issuedAtEpochMillis = issued,
        expiresAtEpochMillis = expires,
        nonce = nonce
    )

    @Test
    fun approvesOnlyAnEnrolledReplicaInTheMatchingStoreAndAuthorityEpoch() {
        assertNull(
            InventoryAuthorityPolicy.authorize(
                localAuthority = authorityX,
                sender = replicaX,
                assignment = assignmentX,
                command = command(),
                nowEpochMillis = 950_000L
            )
        )
    }

    @Test
    fun rejectsAnotherMerchantEvenWhenTheCommandTargetsThisAuthority() {
        val merchantY = MerchantId("merchant-y-0001")
        assertEquals(
            AuthorityRejection.MERCHANT_MISMATCH,
            InventoryAuthorityPolicy.authorize(
                authorityX,
                replicaX,
                assignmentX,
                command(merchantId = merchantY),
                nowEpochMillis = 950_000L
            )
        )
    }

    @Test
    fun rejectsAnotherStore() {
        assertEquals(
            AuthorityRejection.STORE_MISMATCH,
            InventoryAuthorityPolicy.authorize(
                authorityX,
                replicaX,
                assignmentX,
                command(storeId = StoreId("store-x-other")),
                nowEpochMillis = 950_000L
            )
        )
    }

    @Test
    fun rejectsAuthorityWithDifferentMerchantOrStoreScope() {
        val wrongStoreAuthority = authorityX.copy(storeId = StoreId("store-x-other"))
        val wrongMerchantAuthority = authorityX.copy(merchantId = MerchantId("merchant-y-0001"))
        assertEquals(
            AuthorityRejection.STORE_MISMATCH,
            InventoryAuthorityPolicy.authorize(
                wrongStoreAuthority, replicaX, assignmentX, command(), nowEpochMillis = 950_000L
            )
        )
        assertEquals(
            AuthorityRejection.MERCHANT_MISMATCH,
            InventoryAuthorityPolicy.authorize(
                wrongMerchantAuthority, replicaX, assignmentX, command(), nowEpochMillis = 950_000L
            )
        )
    }

    @Test
    fun rejectsUnapprovedOrRevokedTerminal() {
        val revokedReplica = replicaX.copy(enrollmentStatus = EnrollmentStatus.REVOKED)
        assertEquals(
            AuthorityRejection.SENDER_NOT_APPROVED,
            InventoryAuthorityPolicy.authorize(
                authorityX,
                revokedReplica,
                assignmentX,
                command(),
                nowEpochMillis = 950_000L
            )
        )
    }

    @Test
    fun rejectsAReplicaPretendingToBeTheAuthority() {
        val wrongLocal = replicaX.copy(role = TerminalRole.POS_REPLICA)
        assertEquals(
            AuthorityRejection.LOCAL_DEVICE_NOT_AUTHORITY,
            InventoryAuthorityPolicy.authorize(
                wrongLocal,
                replicaX.copy(deviceId = DeviceId("device-x-c-0001")),
                assignmentX,
                command(senderDeviceId = DeviceId("device-x-c-0001")),
                nowEpochMillis = 950_000L
            )
        )
    }

    @Test
    fun rejectsAnotherAuthorityTargetAndOldEpoch() {
        assertEquals(
            AuthorityRejection.AUTHORITY_TARGET_MISMATCH,
            InventoryAuthorityPolicy.authorize(
                authorityX,
                replicaX,
                assignmentX,
                command(authorityDeviceId = DeviceId("device-x-old-1")),
                nowEpochMillis = 950_000L
            )
        )
        assertEquals(
            AuthorityRejection.STALE_AUTHORITY_EPOCH,
            InventoryAuthorityPolicy.authorize(
                authorityX,
                replicaX,
                assignmentX,
                command(epoch = 3L),
                nowEpochMillis = 950_000L
            )
        )
    }

    @Test
    fun rejectsExpiredAndFutureMessages() {
        assertEquals(
            AuthorityRejection.MESSAGE_EXPIRED,
            InventoryAuthorityPolicy.authorize(
                authorityX,
                replicaX,
                assignmentX,
                command(issued = 100_000L, expires = 200_000L),
                nowEpochMillis = 300_000L
            )
        )
        assertEquals(
            AuthorityRejection.MESSAGE_FROM_FUTURE,
            InventoryAuthorityPolicy.authorize(
                authorityX,
                replicaX,
                assignmentX,
                command(issued = 1_000_000L, expires = 1_120_000L),
                nowEpochMillis = 800_000L
            )
        )
    }

    @Test
    fun rejectsMalformedMessageAndNonce() {
        assertEquals(
            AuthorityRejection.INVALID_NONCE,
            InventoryAuthorityPolicy.authorize(
                authorityX,
                replicaX,
                assignmentX,
                command(nonce = "short"),
                nowEpochMillis = 950_000L
            )
        )
    }
}
