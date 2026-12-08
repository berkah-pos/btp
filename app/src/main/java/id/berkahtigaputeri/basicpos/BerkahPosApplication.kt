package id.berkahtigaputeri.basicpos

import android.app.Application
import androidx.room.Room
import id.berkahtigaputeri.basicpos.data.backup.PosBackupService
import id.berkahtigaputeri.basicpos.data.demo.DemoDataSeeder
import id.berkahtigaputeri.basicpos.data.demo.DemoModeController
import id.berkahtigaputeri.basicpos.data.local.BerkahPosDatabase
import id.berkahtigaputeri.basicpos.data.multiterminal.DeviceCommandReplayRepository
import id.berkahtigaputeri.basicpos.data.multiterminal.DeviceEnrollmentManager
import id.berkahtigaputeri.basicpos.data.multiterminal.LocalRevocationLanCoordinator
import id.berkahtigaputeri.basicpos.data.multiterminal.InventoryOutboxRepository
import id.berkahtigaputeri.basicpos.data.multiterminal.InventoryAuthoritySyncRepository
import id.berkahtigaputeri.basicpos.data.multiterminal.StockReservationRepository
import id.berkahtigaputeri.basicpos.data.multiterminal.ProductCatalogChangeRepository
import id.berkahtigaputeri.basicpos.data.preferences.AppearancePreferencesRepository
import id.berkahtigaputeri.basicpos.data.preferences.UserPreferencesRepository
import id.berkahtigaputeri.basicpos.data.repository.PosRepositoryImpl
import id.berkahtigaputeri.basicpos.data.repository.ProfitIntelligenceRepositoryImpl
import id.berkahtigaputeri.basicpos.domain.profit.usecase.ProfitIntelligenceUseCases
import id.berkahtigaputeri.basicpos.domain.repository.PosRepository

open class BerkahPosApplication : Application() {
    protected open val databaseName: String = "berkah-pos.db"
    protected open val preferencesName: String = UserPreferencesRepository.DEFAULT_DATASTORE_NAME
    protected lateinit var database: BerkahPosDatabase
    private lateinit var demoDatabase: BerkahPosDatabase

    lateinit var container: AppContainer
        private set

    lateinit var appearancePreferences: AppearancePreferencesRepository
        private set

    lateinit var deviceCommandReplayRepository: DeviceCommandReplayRepository
        private set

    lateinit var deviceEnrollmentManager: DeviceEnrollmentManager
        private set

    lateinit var localRevocationLanCoordinator: LocalRevocationLanCoordinator
        private set

    lateinit var inventoryOutboxRepository: InventoryOutboxRepository
        private set

    lateinit var inventoryAuthoritySyncRepository: InventoryAuthoritySyncRepository
        private set

    lateinit var stockReservationRepository: StockReservationRepository
        private set

    lateinit var productCatalogChangeRepository: ProductCatalogChangeRepository
        private set

    override fun onCreate() {
        super.onCreate()
        appearancePreferences = AppearancePreferencesRepository(applicationContext)

        database = Room.databaseBuilder(
            applicationContext,
            BerkahPosDatabase::class.java,
            databaseName
        )
            .addCallback(BerkahPosDatabase.INVENTORY_LEDGER_IMMUTABILITY_CALLBACK)
            .addMigrations(
                BerkahPosDatabase.MIGRATION_1_2,
                BerkahPosDatabase.MIGRATION_2_3,
                BerkahPosDatabase.MIGRATION_3_4,
                BerkahPosDatabase.MIGRATION_4_5,
                BerkahPosDatabase.MIGRATION_5_6,
                BerkahPosDatabase.MIGRATION_6_7,
                BerkahPosDatabase.MIGRATION_7_8,
                BerkahPosDatabase.MIGRATION_8_9,
                BerkahPosDatabase.MIGRATION_9_10,
                BerkahPosDatabase.MIGRATION_10_11,
                BerkahPosDatabase.MIGRATION_11_12,
                BerkahPosDatabase.MIGRATION_12_13,
            )
            .build()

        deviceCommandReplayRepository = DeviceCommandReplayRepository(database)
        deviceEnrollmentManager = DeviceEnrollmentManager(
            context = applicationContext,
            replayRepository = deviceCommandReplayRepository
        )
        inventoryOutboxRepository = InventoryOutboxRepository(database)
        inventoryAuthoritySyncRepository = InventoryAuthoritySyncRepository(database)
        stockReservationRepository = StockReservationRepository(database, inventoryAuthoritySyncRepository)
        productCatalogChangeRepository = ProductCatalogChangeRepository(database)
        localRevocationLanCoordinator = LocalRevocationLanCoordinator(
            context = applicationContext,
            enrollmentManager = deviceEnrollmentManager,
            replayRepository = deviceCommandReplayRepository,
            inventoryOutboxRepository = inventoryOutboxRepository,
            inventoryAuthoritySyncRepository = inventoryAuthoritySyncRepository,
            stockReservationRepository = stockReservationRepository,
            productCatalogChangeRepository = productCatalogChangeRepository
        )

        // The demo database has a distinct filename, independent Room instance, preferences,
        // repository and backup service. Switching modes cannot mix demo and merchant records.
        demoDatabase = Room.databaseBuilder(
            applicationContext,
            BerkahPosDatabase::class.java,
            DEMO_DATABASE_NAME
        )
            .addCallback(BerkahPosDatabase.INVENTORY_LEDGER_IMMUTABILITY_CALLBACK)
            .addMigrations(
                BerkahPosDatabase.MIGRATION_1_2,
                BerkahPosDatabase.MIGRATION_2_3,
                BerkahPosDatabase.MIGRATION_3_4,
                BerkahPosDatabase.MIGRATION_4_5,
                BerkahPosDatabase.MIGRATION_5_6,
                BerkahPosDatabase.MIGRATION_6_7,
                BerkahPosDatabase.MIGRATION_7_8,
                BerkahPosDatabase.MIGRATION_8_9,
                BerkahPosDatabase.MIGRATION_9_10,
                BerkahPosDatabase.MIGRATION_10_11,
                BerkahPosDatabase.MIGRATION_11_12,
                BerkahPosDatabase.MIGRATION_12_13,
            )
            .build()

        val productionPreferences = UserPreferencesRepository(applicationContext, preferencesName)
        val demoPreferences = UserPreferencesRepository(
            applicationContext,
            DEMO_PREFERENCES_NAME
        )
        val demoSeeder = DemoDataSeeder(demoDatabase)

        container = AppContainer(
            production = PosRuntime(
                posRepository = PosRepositoryImpl(
                    database = database,
                    localTransportIdentityProvider = deviceEnrollmentManager::localTransportIdentity,
                    stockReservationRepository = stockReservationRepository,
                    reservationCoordinator = localRevocationLanCoordinator,
                    productCatalogChangeRepository = productCatalogChangeRepository
                ),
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
                posRepository = PosRepositoryImpl(demoDatabase),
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
            demoModeController = DemoModeController(applicationContext, demoSeeder)
        )
    }

    companion object {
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
    val demoModeController: DemoModeController
) {
    fun runtime(isDemoMode: Boolean): PosRuntime = if (isDemoMode) demo else production
}
