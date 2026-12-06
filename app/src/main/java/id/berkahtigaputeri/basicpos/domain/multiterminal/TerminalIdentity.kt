package id.berkahtigaputeri.basicpos.domain.multiterminal

private val OPAQUE_ID_PATTERN = Regex("[A-Za-z0-9_-]{8,128}")

private fun requireOpaqueId(value: String, label: String) {
    require(OPAQUE_ID_PATTERN.matches(value)) { "$label tidak valid." }
}

@JvmInline
value class MerchantId(val value: String) {
    init { requireOpaqueId(value, "Merchant ID") }
}

@JvmInline
value class StoreId(val value: String) {
    init { requireOpaqueId(value, "Store ID") }
}

@JvmInline
value class DeviceId(val value: String) {
    init { requireOpaqueId(value, "Device ID") }
}

@JvmInline
value class InstallationId(val value: String) {
    init { requireOpaqueId(value, "Installation ID") }
}

/** Public opaque reference to a device credential, never certificate/private-key material. */
@JvmInline
value class CertificateId(val value: String) {
    init { requireOpaqueId(value, "Certificate ID") }
}

@JvmInline
value class EventId(val value: String) {
    init { requireOpaqueId(value, "Event ID") }
}

@JvmInline
value class RequestId(val value: String) {
    init { requireOpaqueId(value, "Request ID") }
}

/** Ordered store generation. It is a counter, not a random identifier. */
@JvmInline
value class AuthorityEpoch(val value: Long) : Comparable<AuthorityEpoch> {
    init { require(value >= 1L) { "Authority epoch harus dimulai dari 1." } }

    fun next(): AuthorityEpoch = AuthorityEpoch(Math.addExact(value, 1L))

    override fun compareTo(other: AuthorityEpoch): Int = value.compareTo(other.value)
}

enum class TerminalRole {
    INVENTORY_AUTHORITY,
    POS_REPLICA
}

enum class EnrollmentStatus {
    UNENROLLED,
    PENDING_APPROVAL,
    APPROVED,
    SUSPENDED,
    REVOKED,
    RETIRED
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
 * Public, non-secret installation identity. Labels are presentation only.
 * Authentication must use the installation's Keystore key and an owner-issued credential;
 * never use IMEI, Android serial, MAC/IP/SSID, advertising ID or phone number as identity.
 */
data class TerminalIdentity(
    val merchantId: MerchantId,
    val storeId: StoreId,
    val deviceId: DeviceId,
    val installationId: InstallationId,
    val displayLabel: String,
    val role: TerminalRole,
    val enrollmentStatus: EnrollmentStatus,
    val certificateId: CertificateId? = null
) {
    init {
        require(displayLabel.isNotBlank() && displayLabel.length <= 64) {
            "Nama terminal wajib diisi dan maksimal 64 karakter."
        }
        require(!displayLabel.any { java.lang.Character.isISOControl(it) }) {
            "Nama terminal tidak boleh berisi karakter kontrol."
        }
        if (enrollmentStatus == EnrollmentStatus.APPROVED ||
            enrollmentStatus == EnrollmentStatus.SUSPENDED
        ) {
            require(certificateId != null) {
                "Terminal approved/suspended wajib memiliki referensi credential."
            }
        }
    }
}

/** Owner-approved assignment for one canonical stock authority per store. */
data class StoreAuthorityAssignment(
    val merchantId: MerchantId,
    val storeId: StoreId,
    val authorityDeviceId: DeviceId,
    val authorityEpoch: AuthorityEpoch
)
