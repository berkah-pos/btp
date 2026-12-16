package id.berkahtigaputeri.basicpos

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import id.berkahtigaputeri.basicpos.data.preferences.AppearancePreferencesRepository
import id.berkahtigaputeri.basicpos.data.preferences.UserPreferencesRepository
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class BerkahPosInstrumentationStorageTest {
    @Test
    fun instrumentationUsesUniqueProductionDemoAndAppearanceStores() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val application = context.applicationContext as BerkahPosTestApplication

        assertEquals(
            "berkah-pos-instrumentation.db",
            application.instrumentationDatabase.openHelper.databaseName
        )
        assertEquals(
            "berkah-pos-instrumentation-demo.db",
            application.instrumentationDemoDatabase.openHelper.databaseName
        )

        val names = application.instrumentationStorageNames
        assertEquals(5, names.size)
        assertTrue(names.contains("berkah-pos-instrumentation.db"))
        assertTrue(names.contains("berkah-pos-instrumentation-demo.db"))
        assertTrue(names.contains("berkah_pos_settings_instrumentation"))
        assertTrue(names.contains("berkah_pos_demo_settings_instrumentation"))
        assertTrue(names.contains("berkah_pos_appearance_instrumentation"))

        assertNotEquals(BerkahPosApplication.PRODUCTION_DATABASE_NAME, "berkah-pos-instrumentation.db")
        assertNotEquals(BerkahPosApplication.DEMO_DATABASE_NAME, "berkah-pos-instrumentation-demo.db")
        assertNotEquals(UserPreferencesRepository.DEFAULT_DATASTORE_NAME, "berkah_pos_settings_instrumentation")
        assertNotEquals(BerkahPosApplication.DEMO_PREFERENCES_NAME, "berkah_pos_demo_settings_instrumentation")
        assertNotEquals(AppearancePreferencesRepository.DEFAULT_DATASTORE_NAME, "berkah_pos_appearance_instrumentation")
    }
}
