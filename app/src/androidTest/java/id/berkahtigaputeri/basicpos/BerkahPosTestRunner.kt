package id.berkahtigaputeri.basicpos

import android.app.Application
import android.content.Context
import androidx.test.runner.AndroidJUnitRunner
import id.berkahtigaputeri.basicpos.data.local.BerkahPosDatabase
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
