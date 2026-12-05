package com.bhuvan.dox.data.settings

import com.bhuvan.dox.ui.theme.ThemeMode

/**
 * The user's persisted settings.
 */
data class DoxSettings(
    val themeMode: ThemeMode = ThemeMode.SYSTEM,
    val materialYou: Boolean = true,
    val paletteStyle: PaletteStyle = PaletteStyle.TONAL_SPOT,
    val appFont: AppFont = AppFont.DEFAULT,
)

/**
 * Palette generation strategies offered by the settings screen.
 */
enum class PaletteStyle {
    TONAL_SPOT,
    VIBRANT,
    EXPRESSIVE,
    MONOCHROME,
    NEUTRAL,
}

/**
 * Font families offered by the settings screen.
 */
enum class AppFont {
    DEFAULT,
    INTER,
    MANROPE,
    SPACE_GROTESK,
}
