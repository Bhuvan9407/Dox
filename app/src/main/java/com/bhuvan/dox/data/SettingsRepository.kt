package com.bhuvan.dox.data

import android.content.Context
import androidx.compose.ui.graphics.toArgb
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.bhuvan.dox.ui.theme.AppFont
import com.bhuvan.dox.ui.theme.DefaultThemeColor
import com.bhuvan.dox.ui.theme.ThemeMode
import com.materialkolor.PaletteStyle
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

private val Context.settingsDataStore by preferencesDataStore(name = "settings")

/** Every setting in the app, with its default value. */
data class AppSettings(
    val themeMode: ThemeMode = ThemeMode.SYSTEM,
    val pureBlack: Boolean = false,
    val dynamicColor: Boolean = true,
    /** ARGB color used as the theme seed when Material You is off. */
    val themeColor: Int = DefaultThemeColor.toArgb(),
    val paletteStyle: PaletteStyle = PaletteStyle.TonalSpot,
    val font: AppFont = AppFont.DEFAULT,
    val autoCheckUpdates: Boolean = true,
)

class SettingsRepository(context: Context) {

    private val store = context.applicationContext.settingsDataStore

    val settings: Flow<AppSettings> = store.data.map { prefs ->
        val defaults = AppSettings()
        AppSettings(
            themeMode = prefs[THEME_MODE]
                ?.let { name -> ThemeMode.entries.firstOrNull { it.name == name } }
                ?: defaults.themeMode,
            pureBlack = prefs[PURE_BLACK] ?: defaults.pureBlack,
            dynamicColor = prefs[DYNAMIC_COLOR] ?: defaults.dynamicColor,
            themeColor = prefs[THEME_COLOR] ?: defaults.themeColor,
            paletteStyle = prefs[PALETTE_STYLE]
                ?.let { name -> PaletteStyle.entries.firstOrNull { it.name == name } }
                ?: defaults.paletteStyle,
            font = prefs[FONT]
                ?.let { name -> AppFont.entries.firstOrNull { it.name == name } }
                ?: defaults.font,
            autoCheckUpdates = prefs[AUTO_CHECK_UPDATES] ?: defaults.autoCheckUpdates,
        )
    }

    suspend fun setThemeMode(mode: ThemeMode) { store.edit { it[THEME_MODE] = mode.name } }
    suspend fun setPureBlack(enabled: Boolean) { store.edit { it[PURE_BLACK] = enabled } }
    suspend fun setDynamicColor(enabled: Boolean) { store.edit { it[DYNAMIC_COLOR] = enabled } }
    suspend fun setThemeColor(argb: Int) { store.edit { it[THEME_COLOR] = argb } }
    suspend fun setPaletteStyle(style: PaletteStyle) { store.edit { it[PALETTE_STYLE] = style.name } }
    suspend fun setFont(font: AppFont) { store.edit { it[FONT] = font.name } }
    suspend fun setAutoCheckUpdates(enabled: Boolean) { store.edit { it[AUTO_CHECK_UPDATES] = enabled } }

    private companion object {
        val THEME_MODE = stringPreferencesKey("theme_mode")
        val PURE_BLACK = booleanPreferencesKey("pure_black")
        val DYNAMIC_COLOR = booleanPreferencesKey("dynamic_color")
        val THEME_COLOR = intPreferencesKey("theme_color")
        val PALETTE_STYLE = stringPreferencesKey("palette_style")
        val FONT = stringPreferencesKey("font")
        val AUTO_CHECK_UPDATES = booleanPreferencesKey("auto_check_updates")
    }
}
