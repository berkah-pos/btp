package id.berkahtigaputeri.basicpos.data.demo

import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import id.berkahtigaputeri.basicpos.data.local.BerkahPosDatabase
import id.berkahtigaputeri.basicpos.data.repository.PosRepositoryImpl
import id.berkahtigaputeri.basicpos.domain.model.ProductCoverageStatus
import id.berkahtigaputeri.basicpos.domain.model.SalesForecastStatus
import id.berkahtigaputeri.basicpos.domain.model.SalesPeriodType
import java.util.Calendar
import java.util.TimeZone
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class DemoDataSeederTest {
    private lateinit var database: BerkahPosDatabase
    private lateinit var previousTimeZone: TimeZone
    private val utc = TimeZone.getTimeZone("UTC")
    private val fixedNow = Calendar.getInstance(utc).apply {
        clear()
        set(2026, Calendar.NOVEMBER, 30, 12, 0, 0)
    }.timeInMillis

    @Before
    fun setUp() {
        previousTimeZone = TimeZone.getDefault()
        TimeZone.setDefault(utc)
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        database = Room.inMemoryDatabaseBuilder(context, BerkahPosDatabase::class.java)
            .addCallback(BerkahPosDatabase.INVENTORY_LEDGER_IMMUTABILITY_CALLBACK)
            .allowMainThreadQueries()
            .build()
    }

    @After
    fun tearDown() {
        database.close()
        TimeZone.setDefault(previousTimeZone)
    }

    @Test
    fun demoModeSeedsOnlyTheDemoDatabase() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val productionDatabase = Room.inMemoryDatabaseBuilder(
            context,
            BerkahPosDatabase::class.java
        ).allowMainThreadQueries().build()
        val demoDatabase = Room.inMemoryDatabaseBuilder(
            context,
            BerkahPosDatabase::class.java
        ).allowMainThreadQueries().build()

        try {
            val controller = DemoModeController(
                context = context,
                seeder = DemoDataSeeder(
                    database = demoDatabase,
                    nowProvider = { fixedNow },
                    timeZoneProvider = { utc }
                ),
                dataStoreName = "berkah_pos_demo_mode_instrumentation_test"
            )
            controller.exitDemoMode()
            controller.enterDemoMode()

            assertTrue(controller.isDemoMode.first())
            assertEquals(24L, demoDatabase.posDao().getProductCountOnce())
            assertEquals(
                "Entering demo mode must not write into the merchant database.",
                0L,
                productionDatabase.posDao().getProductCountOnce()
            )

            controller.exitDemoMode()
            assertTrue(!controller.isDemoMode.first())
        } finally {
            productionDatabase.close()
            demoDatabase.close()
        }
    }

    @Test
    fun seedProvidesCompletePredictiveHistoryAndIsIdempotent() = runBlocking {
        val dao = database.posDao()
        val seeder = DemoDataSeeder(
            database = database,
            nowProvider = { fixedNow },
            timeZoneProvider = { utc }
        )

        seeder.seedIfEmpty()
        val firstTransactionCount = dao.observeTransactionCount().first()
        assertEquals(24L, dao.getProductCountOnce())
        assertTrue("Expected a substantial synthetic transaction history.", firstTransactionCount >= 500L)

        seeder.seedIfEmpty()
        assertEquals(firstTransactionCount, dao.observeTransactionCount().first())

        val repository = PosRepositoryImpl(
            database = database,
            nowProvider = { fixedNow },
            timeZoneProvider = { utc }
        )
        val growth = repository.observeSalesGrowth(SalesPeriodType.DAILY).first()
        assertTrue("Level 1 needs recorded current and comparison-period sales.", growth.hasRecordedSales)
        assertTrue(
            "The daily comparison should contain current and previous-period transactions.",
            growth.candles.any { it.openTransactionCount > 0L && it.closeTransactionCount > 0L }
        )

        val intelligence = repository.observePredictiveIntelligence().first()
        assertEquals(SalesForecastStatus.AVAILABLE, intelligence.forecast.status)
        assertTrue(
            "Predictive history must expose at least 120 complete days.",
            intelligence.forecast.historyCoverageDays >= 120
        )
        assertEquals(7, intelligence.forecast.dailyForecasts.size)
        assertTrue(
            "A range of demo products should have eligible stock coverage.",
            intelligence.productVelocity.count {
                it.status == ProductCoverageStatus.ELIGIBLE
            } >= 15
        )
        assertTrue(
            "The controlled synthetic outlier should produce an anomaly candidate.",
            intelligence.anomalies.candidates.isNotEmpty()
        )

        seeder.resetAndSeed()
        assertEquals(24L, dao.getProductCountOnce())
        assertEquals(firstTransactionCount, dao.observeTransactionCount().first())
    }
}
