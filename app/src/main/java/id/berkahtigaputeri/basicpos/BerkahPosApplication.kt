package id.berkahtigaputeri.basicpos

import android.app.Application
import androidx.room.Room
import id.berkahtigaputeri.basicpos.data.backup.PosBackupService
import id.berkahtigaputeri.basicpos.data.demo.DemoDataSeeder
import id.berkahtigaputeri.basicpos.data.demo.DemoModeController
import id.berkahtigaputeri.basicpos.data.files.GeneratedPdfReportCacheCleanup
import id.berkahtigaputeri.basicpos.data.local.BerkahPosDatabase
import id.berkahtigaputeri.basicpos.data.preferences.AppearancePreferencesRepository
import id.berkahtigaputeri.basicpos.data.preferences.UserPreferencesRepository
import id.berkahtigaputeri.basicpos.data.repository.PosRepositoryImpl
import id.berkahtigaputeri.basicpos.data.repository.LicenseEnforcingPosRepository
import id.berkahtigaputeri.basicpos.data.licensing.AndroidHwidSource
import id.berkahtigaputeri.basicpos.data.licensing.AndroidKeystoreEncryptedClockStore
import id.berkahtigaputeri.basicpos.data.licensing.Ed25519LicenseSignatureVerifier
import id.berkahtigaputeri.basicpos.data.licensing.HwidProvider
import id.berkahtigaputeri.basicpos.data.licensing.LicenseDataStore
import id.berkahtigaputeri.basicpos.data.licensing.LicenseManager
import id.berkahtigaputeri.basicpos.data.licensing.HttpLicenseClockApi
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import id.berkahtigaputeri.basicpos.data.repository.ProfitIntelligenceRepositoryImpl
import id.berkahtigaputeri.basicpos.domain.profit.usecase.ProfitIntelligenceUseCases
import id.berkahtigaputeri.basicpos.domain.repository.PosRepository
import id.berkahtigaputeri.basicpos.domain.licensing.LicenseRepository

open class BerkahPosApplication : Application() {
    private val applicationScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    protected open val databaseName: String = PRODUCTION_DATABASE_NAME
    protected open val preferencesName: String = UserPreferencesRepository.DEFAULT_DATASTORE_NAME
    protected open val demoDatabaseName: String = DEMO_DATABASE_NAME
    protected open val demoPreferencesName: String = DEMO_PREFERENCES_NAME
    protected open val appearancePreferencesName: String = AppearancePreferencesRepository.DEFAULT_DATASTORE_NAME
    protected lateinit var database: BerkahPosDatabase
    protected lateinit var demoDatabase: BerkahPosDatabase

    lateinit var container: AppContainer
        private set

    lateinit var appearancePreferences: AppearancePreferencesRepository
        private set

    lateinit var licenseManager: LicenseRepository
        private set

    lateinit var hwidProvider: HwidProvider
        private set

    protected open fun createHwidProvider(): HwidProvider =
        HwidProvider(AndroidHwidSource(applicationContext))

    /**
     * Production always uses the signed, device-bound licence manager.
     * Instrumentation can supply an isolated test entitlement without weakening production gates.
     */
    protected open fun createLicenseRepository(): LicenseRepository {
        val licenseDataStore = LicenseDataStore(applicationContext)
        return LicenseManager(
            hwidProvider = hwidProvider,
            signatureVerifier = Ed25519LicenseSignatureVerifier(),
            persistence = licenseDataStore,
            clockStore = AndroidKeystoreEncryptedClockStore(licenseDataStore, context = applicationContext),
            clockApi = HttpLicenseClockApi()
        )
    }

    override fun onCreate() {
        super.onCreate()
        // Cache cleanup runs only at process start, away from an active Sharesheet handoff.
        GeneratedPdfReportCacheCleanup(applicationContext.cacheDir).cleanExpiredReports()
        appearancePreferences = AppearancePreferencesRepository(
            applicationContext,
            appearancePreferencesName
        )

        // Production uses the signed, device-bound licence manager. Test builds may inject
        // an isolated in-memory entitlement from their instrumentation Application subclass.
        hwidProvider = createHwidProvider()
        licenseManager = createLicenseRepository()
        applicationScope.launch { licenseManager.refresh() }

        database = Room.databaseBuilder(
            applicationContext,
            BerkahPosDatabase::class.java,
            databaseName
        )
            .addMigrations(
                BerkahPosDatabase.MIGRATION_1_2,
                BerkahPosDatabase.MIGRATION_2_3,
                BerkahPosDatabase.MIGRATION_3_4,
                BerkahPosDatabase.MIGRATION_4_5,
                BerkahPosDatabase.MIGRATION_5_6,
                BerkahPosDatabase.MIGRATION_6_7,
                BerkahPosDatabase.MIGRATION_7_8
            )
            .build()

        // The demo database has a distinct filename, independent Room instance, preferences,
        // repository and backup service. Switching modes cannot mix demo and merchant records.
        demoDatabase = Room.databaseBuilder(
            applicationContext,
            BerkahPosDatabase::class.java,
            demoDatabaseName
        )
            .addMigrations(
                BerkahPosDatabase.MIGRATION_1_2,
                BerkahPosDatabase.MIGRATION_2_3,
                BerkahPosDatabase.MIGRATION_3_4,
                BerkahPosDatabase.MIGRATION_4_5,
                BerkahPosDatabase.MIGRATION_5_6,
                BerkahPosDatabase.MIGRATION_6_7,
                BerkahPosDatabase.MIGRATION_7_8
            )
            .build()

        val productionPreferences = UserPreferencesRepository(applicationContext, preferencesName)
        val demoPreferences = UserPreferencesRepository(
            applicationContext,
            demoPreferencesName
        )
        val demoSeeder = DemoDataSeeder(demoDatabase)

        container = AppContainer(
            production = PosRuntime(
                posRepository = LicenseEnforcingPosRepository(PosRepositoryImpl(database), licenseManager),
                profitIntelligence = ProfitIntelligenceUseCases(
                    ProfitIntelligenceRepositoryImpl(database)
                ),
                preferencesRepository = productionPreferences,
                backupService = PosBackupService(
                    database = database,
                    contentResolver = contentResolver,
                    preferencesRepository = productionPreferences
                )
            ),
            demo = PosRuntime(
                posRepository = LicenseEnforcingPosRepository(PosRepositoryImpl(demoDatabase), licenseManager),
                profitIntelligence = ProfitIntelligenceUseCases(
                    ProfitIntelligenceRepositoryImpl(demoDatabase)
                ),
                preferencesRepository = demoPreferences,
                backupService = PosBackupService(
                    database = demoDatabase,
                    contentResolver = contentResolver,
                    preferencesRepository = demoPreferences
                )
            ),
            demoModeController = DemoModeController(applicationContext, demoSeeder),
            licenseManager = licenseManager
        )
    }

    companion object {
        const val PRODUCTION_DATABASE_NAME = "berkah-pos.db"
        const val DEMO_DATABASE_NAME = "berkah-pos-demo.db"
        const val DEMO_PREFERENCES_NAME = "berkah_pos_demo_settings"
    }
}

class PosRuntime(
    val posRepository: PosRepository,
    val profitIntelligence: ProfitIntelligenceUseCases,
    val backupService: PosBackupService,
    val preferencesRepository: UserPreferencesRepository
)

class AppContainer(
    val production: PosRuntime,
    val demo: PosRuntime,
    val demoModeController: DemoModeController,
    val licenseManager: LicenseRepository
) {
    fun runtime(isDemoMode: Boolean): PosRuntime = if (isDemoMode) demo else production
}
