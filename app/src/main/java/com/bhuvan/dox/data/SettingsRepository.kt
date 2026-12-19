package com.bhuvan.dox.data

import android.content.Context
import androidx.compose.ui.graphics.toArgb
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.bhuvan.dox.ui.theme.DefaultThemeColor
import com.bhuvan.dox.ui.theme.QuickFontManager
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
    val activeFontId: String = QuickFontManager.SYSTEM_ID,
    val customFontFile: String = "",
    val customFontName: String = "",
    val autoCheckUpdates: Boolean = true,
    // General reader/editor settings
    val autoSave: Boolean = false,
    val keepScreenOn: Boolean = false,
    val openInEditMode: Boolean = false,
    // Text files
    val textWordWrap: Boolean = true,
    val textLineNumbers: Boolean = false,
    val textMonospace: Boolean = false,
    val textFontSizeSp: Int = 16,
    // PDF files
    val pdfDarkPageView: Boolean = false,
    // Word (.docx) files
    val docxPrintLayout: Boolean = true,
    val docxDarkPaper: Boolean = false,
    val docxFontScalePercent: Int = 100,
    // Excel (.xlsx) files
    val xlsxDarkGrid: Boolean = true,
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
            activeFontId = prefs[ACTIVE_FONT_ID] ?: defaults.activeFontId,
            customFontFile = prefs[CUSTOM_FONT_FILE] ?: defaults.customFontFile,
            customFontName = prefs[CUSTOM_FONT_NAME] ?: defaults.customFontName,
            autoCheckUpdates = prefs[AUTO_CHECK_UPDATES] ?: defaults.autoCheckUpdates,
            autoSave = prefs[AUTO_SAVE] ?: defaults.autoSave,
            keepScreenOn = prefs[KEEP_SCREEN_ON] ?: defaults.keepScreenOn,
            openInEditMode = prefs[OPEN_IN_EDIT_MODE] ?: defaults.openInEditMode,
            textWordWrap = prefs[TEXT_WORD_WRAP] ?: defaults.textWordWrap,
            textLineNumbers = prefs[TEXT_LINE_NUMBERS] ?: defaults.textLineNumbers,
            textMonospace = prefs[TEXT_MONOSPACE] ?: defaults.textMonospace,
            textFontSizeSp = (prefs[TEXT_FONT_SIZE_SP] ?: defaults.textFontSizeSp).coerceIn(12, 28),
            pdfDarkPageView = prefs[PDF_DARK_PAGE_VIEW] ?: defaults.pdfDarkPageView,
            docxPrintLayout = prefs[DOCX_PRINT_LAYOUT] ?: defaults.docxPrintLayout,
            docxDarkPaper = prefs[DOCX_DARK_PAPER] ?: defaults.docxDarkPaper,
            docxFontScalePercent = (prefs[DOCX_FONT_SCALE_PERCENT] ?: defaults.docxFontScalePercent)
                .coerceIn(75, 160),
            xlsxDarkGrid = prefs[XLSX_DARK_GRID] ?: defaults.xlsxDarkGrid,
        )
    }

    suspend fun setThemeMode(mode: ThemeMode) { store.edit { it[THEME_MODE] = mode.name } }
    suspend fun setPureBlack(enabled: Boolean) { store.edit { it[PURE_BLACK] = enabled } }
    suspend fun setDynamicColor(enabled: Boolean) { store.edit { it[DYNAMIC_COLOR] = enabled } }
    suspend fun setThemeColor(argb: Int) { store.edit { it[THEME_COLOR] = argb } }
    suspend fun setPaletteStyle(style: PaletteStyle) { store.edit { it[PALETTE_STYLE] = style.name } }
    suspend fun setActiveFontId(id: String) { store.edit { it[ACTIVE_FONT_ID] = id } }
    suspend fun setCustomFont(fileName: String, displayName: String) {
        store.edit {
            it[CUSTOM_FONT_FILE] = fileName
            it[CUSTOM_FONT_NAME] = displayName
            if (fileName.isNotEmpty()) it[ACTIVE_FONT_ID] = QuickFontManager.CUSTOM_ID
        }
    }
    suspend fun resetFont() {
        store.edit {
            it[ACTIVE_FONT_ID] = QuickFontManager.SYSTEM_ID
            it[CUSTOM_FONT_FILE] = ""
            it[CUSTOM_FONT_NAME] = ""
        }
    }
    suspend fun setAutoCheckUpdates(enabled: Boolean) { store.edit { it[AUTO_CHECK_UPDATES] = enabled } }
    suspend fun setAutoSave(enabled: Boolean) { store.edit { it[AUTO_SAVE] = enabled } }
    suspend fun setKeepScreenOn(enabled: Boolean) { store.edit { it[KEEP_SCREEN_ON] = enabled } }
    suspend fun setOpenInEditMode(enabled: Boolean) { store.edit { it[OPEN_IN_EDIT_MODE] = enabled } }
    suspend fun setTextWordWrap(enabled: Boolean) { store.edit { it[TEXT_WORD_WRAP] = enabled } }
    suspend fun setTextLineNumbers(enabled: Boolean) { store.edit { it[TEXT_LINE_NUMBERS] = enabled } }
    suspend fun setTextMonospace(enabled: Boolean) { store.edit { it[TEXT_MONOSPACE] = enabled } }
    suspend fun setTextFontSizeSp(sizeSp: Int) { store.edit { it[TEXT_FONT_SIZE_SP] = sizeSp.coerceIn(12, 28) } }
    suspend fun setPdfDarkPageView(enabled: Boolean) { store.edit { it[PDF_DARK_PAGE_VIEW] = enabled } }
    suspend fun setDocxPrintLayout(enabled: Boolean) { store.edit { it[DOCX_PRINT_LAYOUT] = enabled } }
    suspend fun setDocxDarkPaper(enabled: Boolean) { store.edit { it[DOCX_DARK_PAPER] = enabled } }
    suspend fun setDocxFontScalePercent(percent: Int) {
        store.edit { it[DOCX_FONT_SCALE_PERCENT] = percent.coerceIn(75, 160) }
    }
    suspend fun setXlsxDarkGrid(enabled: Boolean) { store.edit { it[XLSX_DARK_GRID] = enabled } }

    private companion object {
        val THEME_MODE = stringPreferencesKey("theme_mode")
        val PURE_BLACK = booleanPreferencesKey("pure_black")
        val DYNAMIC_COLOR = booleanPreferencesKey("dynamic_color")
        val THEME_COLOR = intPreferencesKey("theme_color")
        val PALETTE_STYLE = stringPreferencesKey("palette_style")
        val ACTIVE_FONT_ID = stringPreferencesKey("active_font_id")
        val CUSTOM_FONT_FILE = stringPreferencesKey("custom_font_file")
        val CUSTOM_FONT_NAME = stringPreferencesKey("custom_font_name")
        val AUTO_CHECK_UPDATES = booleanPreferencesKey("auto_check_updates")
        val AUTO_SAVE = booleanPreferencesKey("auto_save")
        val KEEP_SCREEN_ON = booleanPreferencesKey("keep_screen_on")
        val OPEN_IN_EDIT_MODE = booleanPreferencesKey("open_in_edit_mode")
        val TEXT_WORD_WRAP = booleanPreferencesKey("text_word_wrap")
        val TEXT_LINE_NUMBERS = booleanPreferencesKey("text_line_numbers")
        val TEXT_MONOSPACE = booleanPreferencesKey("text_monospace")
        val TEXT_FONT_SIZE_SP = intPreferencesKey("text_font_size_sp")
        val PDF_DARK_PAGE_VIEW = booleanPreferencesKey("pdf_dark_page_view")
        val DOCX_PRINT_LAYOUT = booleanPreferencesKey("docx_print_layout")
        val DOCX_DARK_PAPER = booleanPreferencesKey("docx_dark_paper")
        val DOCX_FONT_SCALE_PERCENT = intPreferencesKey("docx_font_scale_percent")
        val XLSX_DARK_GRID = booleanPreferencesKey("xlsx_dark_grid")
    }
}
