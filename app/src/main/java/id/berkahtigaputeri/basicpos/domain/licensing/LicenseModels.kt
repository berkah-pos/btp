package id.berkahtigaputeri.basicpos.domain.licensing

import kotlinx.coroutines.flow.StateFlow

/**
 * The licensing state machine. Activation-flow and device conditions are deliberately
 * modelled separately; they are never values in this enum.
 */
enum class LicenseState {
    NOT_FOUND,
    TRIAL_ACTIVE,
    ACTIVE,
    EXPIRED_GRACE,
    EXPIRED,
    INVALID,
    CLOCK_TAMPERED;

    companion object {
        // Source compatibility for the pre-P0 UI and test seam. These are aliases only:
        // the persisted/API state machine remains the seven values above.
        val NOT_ACTIVATED: LicenseState get() = NOT_FOUND
        val HWID_MISMATCH: LicenseState get() = INVALID
        val SIGNATURE_INVALID: LicenseState get() = INVALID
        val INVALID_PAYLOAD: LicenseState get() = INVALID
        val CLOCK_ROLLBACK: LicenseState get() = CLOCK_TAMPERED
        val CLOCK_STATE_UNAVAILABLE: LicenseState get() = INVALID
        val PUBLIC_KEY_NOT_CONFIGURED: LicenseState get() = INVALID
        val HWID_UNAVAILABLE: LicenseState get() = INVALID
    }
}

typealias LicenseStatus = LicenseState

enum class ActivationFlowState {
    PENDING_VERIFICATION,
    TRIAL_ALREADY_USED
}

enum class DeviceCondition {
    HWID_UNAVAILABLE
}

enum class LicenseErrorCode {
    INVALID_SIGNATURE,
    UNKNOWN_KEY_VERSION,
    HWID_MISMATCH,
    INVALID_FORMAT,
    INVALID_HWID,
    HWID_UNAVAILABLE,
    CLOCK_TAMPERED,
    TRIAL_ALREADY_USED,
    TRIAL_DISABLED,
    EMAIL_NOT_VERIFIED,
    INVALID_CONFIG,
    ORDER_NOT_FOUND,
    INVALID_SIGNATURE_MIDTRANS,
    MIDTRANS_STATUS_UNVERIFIED,
    UNAUTHORIZED,
    RATE_LIMITED,
    TOKEN_INVALID,
    TOKEN_EXPIRED,
    TOKEN_ALREADY_USED,
    IDEMPOTENCY_CONFLICT,
    ENROLLMENT_CLOSED,
    RECOVERY_TOKEN_INVALID,
    PUBLIC_KEY_NOT_CONFIGURED,
    CLOCK_CHECK_REQUIRED,
    STORAGE_UNAVAILABLE
}

enum class LicenseFeature {
    VIEW_PRODUCTS,
    VIEW_TRANSACTIONS,
    VIEW_REPORTS,
    EXPORT_DATA,
    CREATE_BACKUP,
    RESTORE_BACKUP,
    VIEW_LICENSE,
    OPEN_ACTIVATION,
    IMPORT_LICENSE,
    RENEW_LICENSE,
    PRODUCT_WRITE,
    STORE_PROFILE_WRITE,
    INVENTORY_WRITE,
    CHECKOUT,
    PAYMENT_RECONCILIATION_WRITE,
    FINANCE_WRITE
}

data class LicensePayload(
    val version: Int,
    val email: String,
    val hwid: String,
    val plan: String,
    val modules: List<String>,
    val exp: String,
    val issued: String
) {
    val termDays: Long
        get() = LicenseUtcDate.daysBetween(issued, exp) ?: 0L
}

data class ArchivedLicense(
    val content: String,
    val status: LicenseState,
    val archivedAtUtc: String
)

data class LicensePersistenceSnapshot(
    val currentLicenseContent: String? = null,
    val archivedLicenses: List<ArchivedLicense> = emptyList()
)

data class LicenseEntitlement(
    /** Kept as "status" for the current Compose UI; its type is the SSOT LicenseState. */
    val status: LicenseState,
    val payload: LicensePayload? = null,
    /** Customer-facing date: exp minus one UTC calendar day. */
    val activeUntilUtc: String? = null,
    /** Technical boundary: the first UTC date on which restricted writes are locked. */
    val firstLockedDateUtc: String? = null,
    val message: String = "",
    val activationFlowState: ActivationFlowState? = null,
    val deviceCondition: DeviceCondition? = null,
    val errorCode: LicenseErrorCode? = null,
    /** A valid license is still write-locked until the first trusted online time check. */
    val clockWriteReady: Boolean = false,
    val graceDays: Int = 3
) {
    val state: LicenseState get() = status
}

data class LicenseValidationResult(
    val valid: Boolean,
    val status: LicenseState,
    val payload: LicensePayload? = null,
    val message: String,
    val errorCode: LicenseErrorCode? = null,
    val deviceCondition: DeviceCondition? = null,
    val clockWriteReady: Boolean = false
)

enum class LicenseActivationOutcome {
    ACTIVATED,
    EXISTING_ENTITLEMENT_PRESERVED,
    ARCHIVED_EXPIRED,
    REJECTED
}

data class LicenseActivationResult(
    val outcome: LicenseActivationOutcome,
    val entitlement: LicenseEntitlement,
    val message: String
)

enum class LicenseClockStatus {
    INITIALIZED,
    UNCHANGED,
    ADVANCED,
    SYNCHRONIZED,
    NEEDS_ONLINE_CHECK,
    CLOCK_TAMPERED,
    HIGH_WATER_CONFLICT,
    CLOCK_ROLLBACK,
    UNAVAILABLE
}

data class LicenseClockState(
    val status: LicenseClockStatus,
    val storedDateUtc: String? = null,
    val message: String = "",
    val effectiveTodayUtc: String? = storedDateUtc,
    val clockWriteReady: Boolean = status in setOf(
        LicenseClockStatus.INITIALIZED,
        LicenseClockStatus.UNCHANGED,
        LicenseClockStatus.ADVANCED,
        LicenseClockStatus.SYNCHRONIZED
    ),
    val clockTamperedLatched: Boolean = status in setOf(
        LicenseClockStatus.CLOCK_TAMPERED,
        LicenseClockStatus.HIGH_WATER_CONFLICT,
        LicenseClockStatus.CLOCK_ROLLBACK
    )
)

interface LicenseRepository {
    val entitlement: StateFlow<LicenseEntitlement>
    suspend fun refresh(): LicenseEntitlement
    suspend fun activate(licenseContent: String): LicenseActivationResult
    suspend fun requireAccess(feature: LicenseFeature)
    suspend fun redeemClockRecovery(token: String, email: String, hwid: String): LicenseEntitlement =
        refresh()
}

class LicenseAccessDeniedException(message: String) : IllegalStateException(message)
