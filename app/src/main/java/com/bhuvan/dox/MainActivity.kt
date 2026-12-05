package com.bhuvan.dox

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.bhuvan.dox.data.settings.SettingsViewModel
import com.bhuvan.dox.ui.settings.SettingsScreen
import com.bhuvan.dox.ui.theme.DoxTheme

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            val settingsViewModel: SettingsViewModel = viewModel()
            val settings by settingsViewModel.settings.collectAsStateWithLifecycle()

            DoxTheme(
                themeMode = settings.themeMode,
                materialYou = settings.materialYou,
                paletteStyle = settings.paletteStyle,
                appFont = settings.appFont,
            ) {
                SettingsScreen(
                    settings = settings,
                    onThemeModeChange = settingsViewModel::setThemeMode,
                    onMaterialYouChange = settingsViewModel::setMaterialYou,
                    onPaletteStyleChange = settingsViewModel::setPaletteStyle,
                    onAppFontChange = settingsViewModel::setAppFont,
                )
            }
        }
    }
}
