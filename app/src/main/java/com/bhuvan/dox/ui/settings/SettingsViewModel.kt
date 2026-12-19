package com.bhuvan.dox.ui.settings

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.bhuvan.dox.data.AppSettings
import com.bhuvan.dox.data.SettingsRepository
import com.bhuvan.dox.ui.theme.ThemeMode
import com.materialkolor.PaletteStyle
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

class SettingsViewModel(application: Application) : AndroidViewModel(application) {

    private val repository = SettingsRepository(application)

    val settings: StateFlow<AppSettings> = repository.settings.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = AppSettings(),
    )

    fun setThemeMode(mode: ThemeMode) { viewModelScope.launch { repository.setThemeMode(mode) } }
    fun setPureBlack(enabled: Boolean) { viewModelScope.launch { repository.setPureBlack(enabled) } }
    fun setDynamicColor(enabled: Boolean) { viewModelScope.launch { repository.setDynamicColor(enabled) } }
    fun setThemeColor(argb: Int) { viewModelScope.launch { repository.setThemeColor(argb) } }
    fun setPaletteStyle(style: PaletteStyle) { viewModelScope.launch { repository.setPaletteStyle(style) } }
    fun setActiveFontId(id: String) { viewModelScope.launch { repository.setActiveFontId(id) } }
    fun setCustomFont(fileName: String, displayName: String) {
        viewModelScope.launch { repository.setCustomFont(fileName, displayName) }
    }
    fun resetFont() { viewModelScope.launch { repository.resetFont() } }
    fun setAutoSave(enabled: Boolean) { viewModelScope.launch { repository.setAutoSave(enabled) } }
    fun setKeepScreenOn(enabled: Boolean) { viewModelScope.launch { repository.setKeepScreenOn(enabled) } }
    fun setOpenInEditMode(enabled: Boolean) { viewModelScope.launch { repository.setOpenInEditMode(enabled) } }
    fun setTextWordWrap(enabled: Boolean) { viewModelScope.launch { repository.setTextWordWrap(enabled) } }
    fun setTextLineNumbers(enabled: Boolean) { viewModelScope.launch { repository.setTextLineNumbers(enabled) } }
    fun setTextMonospace(enabled: Boolean) { viewModelScope.launch { repository.setTextMonospace(enabled) } }
    fun setTextFontSizeSp(sizeSp: Int) { viewModelScope.launch { repository.setTextFontSizeSp(sizeSp) } }
    fun setPdfDarkPageView(enabled: Boolean) { viewModelScope.launch { repository.setPdfDarkPageView(enabled) } }
    fun setDocxPrintLayout(enabled: Boolean) { viewModelScope.launch { repository.setDocxPrintLayout(enabled) } }
    fun setDocxDarkPaper(enabled: Boolean) { viewModelScope.launch { repository.setDocxDarkPaper(enabled) } }
    fun setDocxFontScalePercent(percent: Int) { viewModelScope.launch { repository.setDocxFontScalePercent(percent) } }
    fun setXlsxDarkGrid(enabled: Boolean) { viewModelScope.launch { repository.setXlsxDarkGrid(enabled) } }
}
