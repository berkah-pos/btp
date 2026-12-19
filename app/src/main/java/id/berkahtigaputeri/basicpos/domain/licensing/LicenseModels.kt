package id.berkahtigaputeri.basicpos.domain.licensing

import kotlinx.coroutines.flow.StateFlow

enum class LicenseStatus {
    NOT_FOUND,
    NOT_ACTIVATED,
    TRIAL_ACTIVE,
    ACTIVE,
    EXPIRED_GRACE,
    EXPIRED,
    INVALID,
    HWID_MISMATCH,
    SIGNATURE_INVALID,
    INVALID_PAYLOAD,
    CLOCK_TAMPERED,
    CLOCK_ROLLBACK,
    CLOCK_STATE_UNAVAILABLE,
    PUBLIC_KEY_NOT_CONFIGURED,
    HWID_UNAVAILABLE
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

data class LicenseEntitlement(
    val status: LicenseStatus,
    val payload: LicensePayload? = null,
    /** Customer-facing date: exp minus one UTC calendar day. */
    val activeUntilUtc: String? = null,
    /** Technical boundary: the first UTC date on which restricted writes are locked. */
    val firstLockedDateUtc: String? = null,
    val message: String = "",
    val clockWarning: String? = null
)

data class LicenseValidationResult(
    val valid: Boolean,
    val status: LicenseStatus,
    val payload: LicensePayload? = null,
    val message: String,
    val clockWarning: String? = null
)

enum class LicenseActivationOutcome {
    ACTIVATED,
    EXISTING_ENTITLEMENT_PRESERVED,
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
    CLOCK_TAMPERED,
    CLOCK_ROLLBACK,
    UNAVAILABLE
}

data class LicenseClockState(
    val status: LicenseClockStatus,
    val storedDateUtc: String? = null,
    val message: String = "",
    val effectiveDateUtc: String? = null,
    val lastServerTimeUtc: String? = null,
    val lastCheckElapsedRealtime: Long? = null,
    val clockWarning: String? = null
)

interface LicenseRepository {
    val entitlement: StateFlow<LicenseEntitlement>
    suspend fun refresh(): LicenseEntitlement

    /** Refresh using an authoritative server time and cached public grace configuration. */
    suspend fun refresh(serverTimeUtc: String?, graceDays: Int): LicenseEntitlement = refresh()

    suspend fun activate(licenseContent: String): LicenseActivationResult
    suspend fun requireAccess(feature: LicenseFeature)
}

class LicenseAccessDeniedException(message: String) : IllegalStateException(message)
