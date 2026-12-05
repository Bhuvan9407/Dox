package com.bhuvan.dox.data.settings

import android.content.Context
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.bhuvan.dox.ui.theme.ThemeMode
import java.io.IOException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.map

private val Context.settingsDataStore by preferencesDataStore(name = "dox_settings")

/**
 * Persists [DoxSettings] in a DataStore Preferences file.
 */
class SettingsRepository(private val context: Context) {

    val settings: Flow<DoxSettings> = context.settingsDataStore.data
        .catch { exception ->
            if (exception is IOException) {
                emit(emptyPreferences())
            } else {
                throw exception
            }
        }
        .map { preferences -> preferences.toDoxSettings() }

    suspend fun setThemeMode(themeMode: ThemeMode) {
        context.settingsDataStore.edit { preferences ->
            preferences[Keys.ThemeMode] = themeMode.name
        }
    }

    suspend fun setMaterialYou(enabled: Boolean) {
        context.settingsDataStore.edit { preferences ->
            preferences[Keys.MaterialYou] = enabled
        }
    }

    suspend fun setPaletteStyle(paletteStyle: PaletteStyle) {
        context.settingsDataStore.edit { preferences ->
            preferences[Keys.PaletteStyle] = paletteStyle.name
        }
    }

    suspend fun setAppFont(appFont: AppFont) {
        context.settingsDataStore.edit { preferences ->
            preferences[Keys.AppFont] = appFont.name
        }
    }

    private fun Preferences.toDoxSettings(): DoxSettings = DoxSettings(
        themeMode = this[Keys.ThemeMode].toEnumOrDefault(ThemeMode.SYSTEM),
        materialYou = this[Keys.MaterialYou] ?: true,
        paletteStyle = this[Keys.PaletteStyle].toEnumOrDefault(PaletteStyle.TONAL_SPOT),
        appFont = this[Keys.AppFont].toEnumOrDefault(AppFont.DEFAULT),
    )

    private inline fun <reified T : Enum<T>> String?.toEnumOrDefault(default: T): T =
        this?.let { storedName -> enumValues<T>().firstOrNull { it.name == storedName } } ?: default

    private object Keys {
        val ThemeMode = stringPreferencesKey("theme_mode")
        val MaterialYou = booleanPreferencesKey("material_you")
        val PaletteStyle = stringPreferencesKey("palette_style")
        val AppFont = stringPreferencesKey("app_font")
    }
}
