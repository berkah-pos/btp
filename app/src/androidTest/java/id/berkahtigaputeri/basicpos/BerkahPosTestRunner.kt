package id.berkahtigaputeri.basicpos

import android.app.Application
import android.content.Context
import androidx.test.runner.AndroidJUnitRunner
import id.berkahtigaputeri.basicpos.data.local.BerkahPosDatabase
import id.berkahtigaputeri.basicpos.domain.licensing.LicenseAccessDeniedException
import id.berkahtigaputeri.basicpos.domain.licensing.LicenseActivationOutcome
import id.berkahtigaputeri.basicpos.domain.licensing.LicenseActivationResult
import id.berkahtigaputeri.basicpos.domain.licensing.LicenseEntitlement
import id.berkahtigaputeri.basicpos.domain.licensing.LicenseFeature
import id.berkahtigaputeri.basicpos.domain.licensing.LicenseFeatureGate
import id.berkahtigaputeri.basicpos.domain.licensing.LicenseRepository
import id.berkahtigaputeri.basicpos.domain.licensing.LicenseStatus
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.File

class BerkahPosTestRunner : AndroidJUnitRunner() {
    override fun newApplication(
        cl: ClassLoader?,
        className: String?,
        context: Context?
    ): Application = super.newApplication(
        cl,
        BerkahPosTestApplication::class.java.name,
        context
    )
}

/**
 * Instrumentation uses separate Room and DataStore files so UI tests never read or mutate
 * a real installation's POS records or preferences.
 */
class BerkahPosTestApplication : BerkahPosApplication() {
    override val databaseName: String = "berkah-pos-instrumentation.db"
    override val preferencesName: String = "berkah_pos_settings_instrumentation"
    override val demoDatabaseName: String = "berkah-pos-instrumentation-demo.db"
    override val demoPreferencesName: String = "berkah_pos_demo_settings_instrumentation"
    override val appearancePreferencesName: String = "berkah_pos_appearance_instrumentation"

    val instrumentationDatabase: BerkahPosDatabase
        get() = database
    val instrumentationDemoDatabase: BerkahPosDatabase
        get() = demoDatabase
    val instrumentationStorageNames: Set<String>
        get() = setOf(
            databaseName,
            preferencesName,
            demoDatabaseName,
            demoPreferencesName,
            appearancePreferencesName
        )

    override fun createLicenseRepository(): LicenseRepository =
        InstrumentationLicenseRepository()

    override fun onCreate() {
        // These names are unique to the instrumentation application. Never delete the
        // production or normal demo database/preferences as part of test setup.
        deleteDatabase(databaseName)
        deleteDatabase(demoDatabaseName)
        listOf(preferencesName, demoPreferencesName, appearancePreferencesName).forEach { name ->
            File(File(filesDir, "datastore"), "$name.preferences_pb").delete()
        }
        super.onCreate()
    }
}


/**
 * Test-only entitlement for isolated emulator instrumentation.
 * Production continues to use LicenseManager and its signed HWID-bound validation.
 */
private class InstrumentationLicenseRepository : LicenseRepository {
    private val activeEntitlement = LicenseEntitlement(
        status = LicenseStatus.ACTIVE,
        message = "Lisensi aktif khusus tes instrumentasi.",
        clockWriteReady = true
    )
    private val mutableEntitlement = MutableStateFlow(activeEntitlement)

    override val entitlement: StateFlow<LicenseEntitlement> =
        mutableEntitlement.asStateFlow()

    override suspend fun refresh(): LicenseEntitlement = mutableEntitlement.value

    override suspend fun activate(licenseContent: String): LicenseActivationResult =
        LicenseActivationResult(
            outcome = LicenseActivationOutcome.ACTIVATED,
            entitlement = mutableEntitlement.value,
            message = mutableEntitlement.value.message
        )

    override suspend fun requireAccess(feature: LicenseFeature) {
        val current = mutableEntitlement.value
        if (!LicenseFeatureGate.isAllowed(current.status, feature, current.clockWriteReady)) {
            throw LicenseAccessDeniedException(LicenseFeatureGate.denialMessage(current.status))
        }
    }
}
