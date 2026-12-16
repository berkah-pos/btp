package id.berkahtigaputeri.basicpos.data.preferences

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
 * Stores app-wide appearance separately from merchant/demo settings so the selected theme
 * remains consistent when the user switches between the production and demo databases.
 */
class AppearancePreferencesRepository(
    context: Context,
    dataStoreName: String = DEFAULT_DATASTORE_NAME
) {
    private val appContext = context.applicationContext
    private val dataStore: DataStore<Preferences> = PreferenceDataStoreFactory.create(
        produceFile = { appContext.preferencesDataStoreFile(dataStoreName) }
    )

    private val darkThemeKey = booleanPreferencesKey(KEY_DARK_THEME)

    val isDarkTheme: Flow<Boolean> = dataStore.data.map { preferences ->
        preferences[darkThemeKey] ?: false
    }

    suspend fun setDarkTheme(enabled: Boolean) {
        dataStore.edit { preferences ->
            preferences[darkThemeKey] = enabled
        }
    }

    companion object {
        const val DEFAULT_DATASTORE_NAME = "berkah_pos_appearance"
    }

    private companion object {
        const val KEY_DARK_THEME = "dark_theme_enabled"
    }
}
