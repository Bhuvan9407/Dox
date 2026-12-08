package com.bhuvan.dox.ui.theme

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.bhuvan.dox.data.AppSettings
import com.bhuvan.dox.data.SettingsRepository

/**
 * [DoxTheme] driven by the saved settings.
 * Use this once at the root of the app so a change made in Settings shows up everywhere.
 */
@Composable
fun SettingsAwareDoxTheme(content: @Composable () -> Unit) {
    val context = LocalContext.current
    val repository = remember(context) { SettingsRepository(context) }
    val settings by repository.settings.collectAsStateWithLifecycle(initialValue = AppSettings())

    DoxTheme(
        themeMode = settings.themeMode,
        pureBlack = settings.pureBlack,
        dynamicColor = settings.dynamicColor,
        themeColor = Color(settings.themeColor),
        paletteStyle = settings.paletteStyle,
        activeFontId = settings.activeFontId,
        customFontFile = settings.customFontFile,
        content = content,
    )
}
