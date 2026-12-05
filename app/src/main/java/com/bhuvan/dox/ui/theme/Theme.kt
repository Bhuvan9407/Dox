@file:OptIn(
    ExperimentalMaterial3Api::class,
    ExperimentalMaterial3ExpressiveApi::class,
)

package com.bhuvan.dox.ui.theme

import android.app.WallpaperManager
import android.os.Build
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.MaterialExpressiveTheme
import androidx.compose.material3.MotionScheme
import androidx.compose.material3.Typography as Material3Typography
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import com.bhuvan.dox.R
import com.bhuvan.dox.data.settings.AppFont
import com.bhuvan.dox.data.settings.PaletteStyle
import com.materialkolor.PaletteStyle as MaterialKolorPaletteStyle
import com.materialkolor.dynamicColorScheme

/**
 * Controls which system setting [DoxTheme] follows when picking a light or dark color scheme.
 */
enum class ThemeMode {
    SYSTEM,
    LIGHT,
    DARK,
}

/**
 * Fallback seed used when Material You is disabled or the wallpaper has no usable color.
 */
private val DoxBlueSeed = Color(0xFF3B5BA9)

/**
 * Applies the Dox Material 3 Expressive theme.
 *
 * @param themeMode whether to follow the system, force light, or force dark.
 * @param materialYou derive the seed color from the current wallpaper on Android 12+.
 * @param paletteStyle the MaterialKolor palette generation strategy.
 * @param appFont the font family used by every text style.
 * @param pureBlack when dark, use a true black background and surface (OLED friendly).
 */
@Composable
fun DoxTheme(
    themeMode: ThemeMode = ThemeMode.SYSTEM,
    materialYou: Boolean = true,
    paletteStyle: PaletteStyle = PaletteStyle.TONAL_SPOT,
    appFont: AppFont = AppFont.DEFAULT,
    pureBlack: Boolean = false,
    content: @Composable () -> Unit,
) {
    val darkTheme = when (themeMode) {
        ThemeMode.DARK -> true
        ThemeMode.LIGHT -> false
        ThemeMode.SYSTEM -> isSystemInDarkTheme()
    }

    val context = LocalContext.current
    val seedColor = remember(materialYou, context) {
        if (materialYou && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            wallpaperSeedColor(context) ?: DoxBlueSeed
        } else {
            DoxBlueSeed
        }
    }

    val baseColorScheme = remember(seedColor, darkTheme, paletteStyle) {
        dynamicColorScheme(
            seedColor = seedColor,
            isDark = darkTheme,
            style = paletteStyle.toMaterialKolorStyle(),
        )
    }

    val colorScheme: ColorScheme = if (pureBlack && darkTheme) {
        baseColorScheme.copy(
            background = Color.Black,
            surface = Color.Black,
        )
    } else {
        baseColorScheme
    }

    val fontFamily = remember(appFont) { appFont.toFontFamily() }

    MaterialExpressiveTheme(
        colorScheme = colorScheme,
        motionScheme = MotionScheme.expressive(),
        typography = Typography.withFontFamily(fontFamily),
        content = content,
    )
}

/**
 * Reads the primary wallpaper color on Android 12+, returning null on older versions or when the
 * wallpaper colors are unavailable.
 */
private fun wallpaperSeedColor(context: android.content.Context): Color? {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return null
    return runCatching {
        WallpaperManager.getInstance(context)
            .getWallpaperColors(WallpaperManager.FLAG_SYSTEM)
            ?.primaryColor
            ?.toArgb()
            ?.let { Color(it) }
    }.getOrNull()
}

private fun PaletteStyle.toMaterialKolorStyle(): MaterialKolorPaletteStyle = when (this) {
    PaletteStyle.TONAL_SPOT -> MaterialKolorPaletteStyle.TonalSpot
    PaletteStyle.VIBRANT -> MaterialKolorPaletteStyle.Vibrant
    PaletteStyle.EXPRESSIVE -> MaterialKolorPaletteStyle.Expressive
    PaletteStyle.MONOCHROME -> MaterialKolorPaletteStyle.Monochrome
    PaletteStyle.NEUTRAL -> MaterialKolorPaletteStyle.Neutral
}

private fun AppFont.toFontFamily(): FontFamily = when (this) {
    AppFont.DEFAULT -> FontFamily.Default
    AppFont.INTER -> FontFamily(Font(R.font.inter))
    AppFont.MANROPE -> FontFamily(Font(R.font.manrope))
    AppFont.SPACE_GROTESK -> FontFamily(Font(R.font.space_grotesk))
}

/**
 * Applies [fontFamily] to every Material 3 text style.
 */
private fun Material3Typography.withFontFamily(fontFamily: FontFamily): Material3Typography = copy(
    displayLarge = displayLarge.copy(fontFamily = fontFamily),
    displayMedium = displayMedium.copy(fontFamily = fontFamily),
    displaySmall = displaySmall.copy(fontFamily = fontFamily),
    headlineLarge = headlineLarge.copy(fontFamily = fontFamily),
    headlineMedium = headlineMedium.copy(fontFamily = fontFamily),
    headlineSmall = headlineSmall.copy(fontFamily = fontFamily),
    titleLarge = titleLarge.copy(fontFamily = fontFamily),
    titleMedium = titleMedium.copy(fontFamily = fontFamily),
    titleSmall = titleSmall.copy(fontFamily = fontFamily),
    bodyLarge = bodyLarge.copy(fontFamily = fontFamily),
    bodyMedium = bodyMedium.copy(fontFamily = fontFamily),
    bodySmall = bodySmall.copy(fontFamily = fontFamily),
    labelLarge = labelLarge.copy(fontFamily = fontFamily),
    labelMedium = labelMedium.copy(fontFamily = fontFamily),
    labelSmall = labelSmall.copy(fontFamily = fontFamily),
)
