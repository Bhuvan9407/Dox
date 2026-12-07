@file:OptIn(
    ExperimentalMaterial3Api::class,
    ExperimentalMaterial3ExpressiveApi::class,
)

package com.bhuvan.dox.ui.theme

import android.os.Build
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.MaterialExpressiveTheme
import androidx.compose.material3.MotionScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import com.materialkolor.PaletteStyle
import com.materialkolor.dynamicColorScheme

/**
 * Controls which system setting [DoxTheme] follows when picking a light or dark color scheme.
 */
enum class ThemeMode {
    SYSTEM,
    LIGHT,
    DARK,
}

/** Dox's default deep blue seed color. */
val DefaultThemeColor = Color(0xFF3B5BA9)

/**
 * Applies the Dox Material 3 Expressive theme.
 *
 * @param themeMode whether to follow the system, force light, or force dark.
 * @param pureBlack when dark, use a true black background and surface (OLED friendly).
 * @param dynamicColor use the wallpaper-derived palette on Android 12 and above (Material You).
 * @param themeColor seed color used to generate the palette when Material You is off.
 * @param paletteStyle how the palette is generated from the seed color.
 * @param font font family applied to every text style.
 */
@Composable
fun DoxTheme(
    themeMode: ThemeMode = ThemeMode.SYSTEM,
    pureBlack: Boolean = false,
    dynamicColor: Boolean = true,
    themeColor: Color = DefaultThemeColor,
    paletteStyle: PaletteStyle = PaletteStyle.TonalSpot,
    font: AppFont = AppFont.DEFAULT,
    content: @Composable () -> Unit,
) {
    val darkTheme = when (themeMode) {
        ThemeMode.DARK -> true
        ThemeMode.LIGHT -> false
        ThemeMode.SYSTEM -> isSystemInDarkTheme()
    }

    val context = LocalContext.current
    val useSystemColors = dynamicColor && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S

    val colorScheme: ColorScheme = remember(
        darkTheme, useSystemColors, themeColor, paletteStyle, pureBlack, context,
    ) {
        val base = when {
            // Material You with the default style: use the system colors exactly as Android made them.
            useSystemColors && paletteStyle == PaletteStyle.TonalSpot -> {
                if (darkTheme) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
            }

            // Otherwise generate our own scheme. The seed is the wallpaper color (Material You on)
            // or the color picked in Settings (Material You off).
            else -> {
                val seed = if (useSystemColors) dynamicLightColorScheme(context).primary else themeColor
                dynamicColorScheme(
                    seedColor = seed,
                    isDark = darkTheme,
                    style = paletteStyle,
                )
            }
        }
        if (pureBlack && darkTheme) base.copy(background = Color.Black, surface = Color.Black) else base
    }

    val typography = remember(font) { typographyFor(font) }

    MaterialExpressiveTheme(
        colorScheme = colorScheme,
        motionScheme = MotionScheme.expressive(),
        typography = typography,
        content = content,
    )
}
