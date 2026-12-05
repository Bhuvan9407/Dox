package com.bhuvan.dox.data.settings

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.bhuvan.dox.ui.theme.ThemeMode
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/**
 * Exposes the persisted settings as a hot [StateFlow] and writes changes back to DataStore.
 */
class SettingsViewModel(application: Application) : AndroidViewModel(application) {

    private val repository = SettingsRepository(application)

    val settings: StateFlow<DoxSettings> = repository.settings.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = DoxSettings(),
    )

    fun setThemeMode(themeMode: ThemeMode) {
        viewModelScope.launch {
            repository.setThemeMode(themeMode)
        }
    }

    fun setMaterialYou(enabled: Boolean) {
        viewModelScope.launch {
            repository.setMaterialYou(enabled)
        }
    }

    fun setPaletteStyle(paletteStyle: PaletteStyle) {
        viewModelScope.launch {
            repository.setPaletteStyle(paletteStyle)
        }
    }

    fun setAppFont(appFont: AppFont) {
        viewModelScope.launch {
            repository.setAppFont(appFont)
        }
    }
}
