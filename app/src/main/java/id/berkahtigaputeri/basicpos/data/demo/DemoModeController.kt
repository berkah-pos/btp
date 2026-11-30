package id.berkahtigaputeri.basicpos.data.demo

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.preferencesDataStoreFile
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

/**
 * Stores only which local database the UI should open. Demo data is managed by DemoDataSeeder
 * in a separate Room database; the production database is never modified by this controller.
 */
class DemoModeController(
    context: Context,
    private val seeder: DemoDataSeeder,
    dataStoreName: String = DATA_STORE_NAME
) {
    private val dataStore: DataStore<Preferences> = PreferenceDataStoreFactory.create(
        produceFile = { context.applicationContext.preferencesDataStoreFile(dataStoreName) }
    )

    val isDemoMode: Flow<Boolean> = dataStore.data.map { it[DEMO_MODE_KEY] ?: false }

    suspend fun enterDemoMode() {
        seeder.seedIfEmpty()
        dataStore.edit { preferences -> preferences[DEMO_MODE_KEY] = true }
    }

    suspend fun exitDemoMode() {
        dataStore.edit { preferences -> preferences[DEMO_MODE_KEY] = false }
    }

    suspend fun resetDemoData() {
        seeder.resetAndSeed()
    }

    private companion object {
        const val DATA_STORE_NAME = "berkah_pos_demo_mode"
        val DEMO_MODE_KEY = booleanPreferencesKey("enabled")
    }
}
