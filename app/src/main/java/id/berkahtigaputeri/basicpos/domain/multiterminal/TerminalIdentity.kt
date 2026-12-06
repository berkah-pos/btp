package id.berkahtigaputeri.basicpos.domain.multiterminal

private val OPAQUE_ID_PATTERN = Regex("[A-Za-z0-9_-]{8,128}")

@JvmInline
value class MerchantId(val value: String) {
    init { require(OPAQUE_ID_PATTERN.matches(value)) { "Merchant ID tidak valid." } }
}

@JvmInline
value class StoreId(val value: String) {
    init { require(OPAQUE_ID_PATTERN.matches(value)) { "Store ID tidak valid." } }
}

@JvmInline
value class DeviceId(val value: String) {
    init { require(OPAQUE_ID_PATTERN.matches(value)) { "Device ID tidak valid." } }
}

@JvmInline
value class InstallationId(val value: String) {
    init { require(OPAQUE_ID_PATTERN.matches(value)) { "Installation ID tidak valid." } }
}

enum class TerminalRole {
    INVENTORY_AUTHORITY,
    POS_REPLICA
}

enum class EnrollmentStatus {
    UNENROLLED,
    PENDING_APPROVAL,
    APPROVED,
    DENIED,
    REVOKED,
    EXPIRED
}

enum class TerminalSyncState {
    UNENROLLED,
    ONLINE_SYNCED,
    ONLINE_STALE,
    AUTHORITY_UNAVAILABLE,
    PENDING_MOVEMENTS,
    CONFLICT_REQUIRES_REVIEW,
    REVOKED
}

/**
 * Public, non-secret identity for one physical application installation.
 *
 * IDs are opaque identifiers generated with a cryptographically secure random source.
 * Display labels such as "Terminal A" are intentionally not identity credentials.
 */
data class TerminalIdentity(
    val merchantId: MerchantId,
    val storeId: StoreId,
    val deviceId: DeviceId,
    val installationId: InstallationId,
    val displayLabel: String,
    val role: TerminalRole,
    val enrollmentStatus: EnrollmentStatus
) {
    init {
        require(displayLabel.isNotBlank() && displayLabel.length <= 64) {
            "Nama terminal wajib diisi dan maksimal 64 karakter."
        }
    }
}

/**
 * Owner-approved assignment for the single canonical stock authority of a store.
 * A new authority must use a strictly higher epoch after an explicit owner handover.
 */
data class StoreAuthorityAssignment(
    val merchantId: MerchantId,
    val storeId: StoreId,
    val authorityDeviceId: DeviceId,
    val authorityEpoch: Long
) {
    init {
        require(authorityEpoch >= 1L) { "Authority epoch harus dimulai dari 1." }
    }
}
