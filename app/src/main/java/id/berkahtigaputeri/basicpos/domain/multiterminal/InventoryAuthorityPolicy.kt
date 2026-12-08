package id.berkahtigaputeri.basicpos.domain.multiterminal

enum class StockCommandType {
    RESERVE_STOCK,
    COMMIT_STOCK,
    CANCEL_RESERVATION,
    APPLY_STOCK_MOVEMENT,
    REQUEST_STOCK_SNAPSHOT,
    REQUEST_STOCK_DELTA
}

data class AuthorityStockCommand(
    val messageId: String,
    val merchantId: MerchantId,
    val storeId: StoreId,
    val senderDeviceId: DeviceId,
    val targetAuthorityDeviceId: DeviceId,
    val authorityEpoch: Long,
    val type: StockCommandType,
    val issuedAtEpochMillis: Long,
    val expiresAtEpochMillis: Long,
    val nonce: String
)

enum class AuthorityRejection {
    LOCAL_DEVICE_NOT_AUTHORITY,
    LOCAL_DEVICE_NOT_APPROVED,
    SENDER_NOT_APPROVED,
    SENDER_IS_NOT_REPLICA,
    MERCHANT_MISMATCH,
    STORE_MISMATCH,
    SENDER_IDENTITY_MISMATCH,
    AUTHORITY_TARGET_MISMATCH,
    STALE_AUTHORITY_EPOCH,
    INVALID_MESSAGE_ID,
    INVALID_NONCE,
    INVALID_TIME_WINDOW,
    MESSAGE_EXPIRED,
    MESSAGE_FROM_FUTURE
}

/**
 * Deterministic authorization policy. This policy is only one layer: callers must
 * authenticate the sender's key/certificate and verify the message signature first.
 */
object InventoryAuthorityPolicy {
    const val DEFAULT_CLOCK_SKEW_MILLIS = 120_000L
    const val MAX_MESSAGE_LIFETIME_MILLIS = 300_000L

    fun authorize(
        localAuthority: TerminalIdentity,
        sender: TerminalIdentity,
        assignment: StoreAuthorityAssignment,
        command: AuthorityStockCommand,
        nowEpochMillis: Long,
        allowedClockSkewMillis: Long = DEFAULT_CLOCK_SKEW_MILLIS
    ): AuthorityRejection? {
        if (localAuthority.enrollmentStatus != EnrollmentStatus.APPROVED) {
            return AuthorityRejection.LOCAL_DEVICE_NOT_APPROVED
        }
        if (
            localAuthority.role != TerminalRole.INVENTORY_AUTHORITY ||
            localAuthority.deviceId != assignment.authorityDeviceId
        ) {
            return AuthorityRejection.LOCAL_DEVICE_NOT_AUTHORITY
        }
        if (
            localAuthority.merchantId != assignment.merchantId ||
            localAuthority.storeId != assignment.storeId
        ) {
            return if (localAuthority.merchantId != assignment.merchantId) {
                AuthorityRejection.MERCHANT_MISMATCH
            } else {
                AuthorityRejection.STORE_MISMATCH
            }
        }
        if (sender.enrollmentStatus != EnrollmentStatus.APPROVED) {
            return AuthorityRejection.SENDER_NOT_APPROVED
        }
        if (sender.role != TerminalRole.POS_REPLICA) {
            return AuthorityRejection.SENDER_IS_NOT_REPLICA
        }
        if (sender.merchantId != assignment.merchantId ||
            command.merchantId != assignment.merchantId
        ) {
            return AuthorityRejection.MERCHANT_MISMATCH
        }
        if (sender.storeId != assignment.storeId ||
            command.storeId != assignment.storeId
        ) {
            return AuthorityRejection.STORE_MISMATCH
        }
        if (command.senderDeviceId != sender.deviceId) {
            return AuthorityRejection.SENDER_IDENTITY_MISMATCH
        }
        if (command.targetAuthorityDeviceId != assignment.authorityDeviceId) {
            return AuthorityRejection.AUTHORITY_TARGET_MISMATCH
        }
        if (command.authorityEpoch != assignment.authorityEpoch) {
            return AuthorityRejection.STALE_AUTHORITY_EPOCH
        }
        if (command.messageId.isBlank() || command.messageId.length > 128) {
            return AuthorityRejection.INVALID_MESSAGE_ID
        }
        if (command.nonce.length !in 16..128) {
            return AuthorityRejection.INVALID_NONCE
        }
        if (
            command.issuedAtEpochMillis <= 0L ||
            command.expiresAtEpochMillis <= command.issuedAtEpochMillis ||
            command.expiresAtEpochMillis - command.issuedAtEpochMillis >
                MAX_MESSAGE_LIFETIME_MILLIS ||
            allowedClockSkewMillis < 0L
        ) {
            return AuthorityRejection.INVALID_TIME_WINDOW
        }
        if (command.issuedAtEpochMillis > nowEpochMillis + allowedClockSkewMillis) {
            return AuthorityRejection.MESSAGE_FROM_FUTURE
        }
        if (command.expiresAtEpochMillis < nowEpochMillis) {
            return AuthorityRejection.MESSAGE_EXPIRED
        }
        return null
    }
}
