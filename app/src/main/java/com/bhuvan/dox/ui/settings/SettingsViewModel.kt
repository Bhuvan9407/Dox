package com.bhuvan.dox.ui.settings

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.bhuvan.dox.data.AppSettings
import com.bhuvan.dox.data.SettingsRepository
import com.bhuvan.dox.ui.theme.AppFont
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
    fun setFont(font: AppFont) { viewModelScope.launch { repository.setFont(font) } }
}
