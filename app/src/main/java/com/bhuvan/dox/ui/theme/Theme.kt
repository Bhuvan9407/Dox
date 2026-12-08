@file:OptIn(
    ExperimentalMaterial3Api::class,
    ExperimentalMaterial3ExpressiveApi::class,
)

package com.bhuvan.dox.ui.theme

import android.annotation.SuppressLint
import android.app.Activity
import android.app.UiModeManager
import android.content.Context
import android.content.ContextWrapper
import android.os.Build
import androidx.annotation.RequiresApi
import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.MaterialExpressiveTheme
import androidx.compose.material3.MotionScheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.surfaceColorAtElevation
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.colorResource
import androidx.compose.ui.unit.dp
import androidx.core.view.WindowCompat
import com.materialkolor.PaletteStyle
import com.materialkolor.dynamiccolor.ColorSpec
import com.materialkolor.dynamicColorScheme

enum class ThemeMode {
    SYSTEM,
    LIGHT,
    DARK,
}

/** Dox's default deep blue seed color. */
val DefaultThemeColor = Color(0xFF3B5BA9)

/** Expressive shape scale matching Metrolist's MetrolistShapes. */
val DoxShapes = Shapes(
    extraSmall = RoundedCornerShape(16.dp),
    small = RoundedCornerShape(20.dp),
    medium = RoundedCornerShape(24.dp),
    large = RoundedCornerShape(28.dp),
    extraLarge = RoundedCornerShape(32.dp),
)

/**
 * Applies the Dox Material 3 Expressive theme, using Metrolist's Android 14+ system dynamic
 * color role lookup, Material 3 SPEC_2025 palette generation, and animated color transitions.
 */
@Composable
fun DoxTheme(
    themeMode: ThemeMode = ThemeMode.SYSTEM,
    pureBlack: Boolean = false,
    dynamicColor: Boolean = true,
    themeColor: Color = DefaultThemeColor,
    paletteStyle: PaletteStyle = PaletteStyle.TonalSpot,
    activeFontId: String = QuickFontManager.SYSTEM_ID,
    customFontFile: String = "",
    content: @Composable () -> Unit,
) {
    val darkTheme = when (themeMode) {
        ThemeMode.DARK -> true
        ThemeMode.LIGHT -> false
        ThemeMode.SYSTEM -> isSystemInDarkTheme()
    }

    val context = LocalContext.current
    val view = LocalView.current
    SideEffect {
        context.findActivity()?.window?.let { window ->
            WindowCompat.getInsetsController(window, view).apply {
                isAppearanceLightStatusBars = !darkTheme
                isAppearanceLightNavigationBars = !darkTheme
            }
        }
    }

    val useSystemColors = dynamicColor && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S
    val contrast = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
        rememberSystemContrast(context)
    } else {
        0f
    }

    val baseColorScheme: ColorScheme = if (useSystemColors) {
        val configuration = LocalConfiguration.current
        val wallpaperSeed = colorResource(android.R.color.system_accent1_500)
        remember(context, configuration, darkTheme, contrast, paletteStyle, wallpaperSeed) {
            if (paletteStyle == PaletteStyle.TonalSpot) {
                systemDynamicColorScheme(context, darkTheme)
            } else {
                dynamicColorScheme(
                    seedColor = wallpaperSeed,
                    isDark = darkTheme,
                    style = paletteStyle,
                    contrastLevel = contrast.toDouble(),
                    specVersion = ColorSpec.SpecVersion.SPEC_2025,
                )
            }
        }
    } else {
        remember(themeColor, darkTheme, paletteStyle, contrast) {
            dynamicColorScheme(
                seedColor = themeColor,
                isDark = darkTheme,
                style = paletteStyle,
                contrastLevel = contrast.toDouble(),
                specVersion = ColorSpec.SpecVersion.SPEC_2025,
            )
        }
    }

    val colorScheme = remember(baseColorScheme, pureBlack, darkTheme) {
        if (darkTheme && pureBlack) baseColorScheme.pureBlack() else baseColorScheme
    }

    val motionScheme = remember { MotionScheme.expressive() }
    val animatedColorScheme = animateColorScheme(colorScheme, motionScheme)
    val typography = rememberAppTypography(activeFontId = activeFontId, customFontFile = customFontFile)

    MaterialExpressiveTheme(
        colorScheme = animatedColorScheme,
        motionScheme = motionScheme,
        shapes = DoxShapes,
        typography = typography,
        content = content,
    )
}

@RequiresApi(Build.VERSION_CODES.S)
private fun systemDynamicColorScheme(
    context: Context,
    darkTheme: Boolean,
): ColorScheme {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE &&
        Build.MANUFACTURER.equals("samsung", ignoreCase = true)
    ) {
        val primary = Color(context.getColor(android.R.color.system_accent1_500))
        return dynamicColorScheme(
            seedColor = primary,
            primary = primary,
            secondary = Color(context.getColor(android.R.color.system_accent2_500)),
            tertiary = Color(context.getColor(android.R.color.system_accent3_500)),
            neutral = Color(context.getColor(android.R.color.system_neutral1_500)),
            neutralVariant = Color(context.getColor(android.R.color.system_neutral2_500)),
            isDark = darkTheme,
            contrastLevel = context.getSystemService(UiModeManager::class.java).contrast.toDouble(),
            specVersion = ColorSpec.SpecVersion.SPEC_2025,
        )
    }

    val base = if (darkTheme) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.UPSIDE_DOWN_CAKE) return base

    val suffix = if (darkTheme) "dark" else "light"

    @SuppressLint("DiscouragedApi")
    fun role(name: String, fallback: Color): Color {
        val id = context.resources.getIdentifier("system_${name}_$suffix", "color", "android")
        return if (id == 0) fallback else Color(context.resources.getColor(id, context.theme))
    }

    val primary = role("primary", base.primary)
    return base.copy(
        primary = primary,
        onPrimary = role("on_primary", base.onPrimary),
        primaryContainer = role("primary_container", base.primaryContainer),
        onPrimaryContainer = role("on_primary_container", base.onPrimaryContainer),
        secondary = role("secondary", base.secondary),
        onSecondary = role("on_secondary", base.onSecondary),
        secondaryContainer = role("secondary_container", base.secondaryContainer),
        onSecondaryContainer = role("on_secondary_container", base.onSecondaryContainer),
        tertiary = role("tertiary", base.tertiary),
        onTertiary = role("on_tertiary", base.onTertiary),
        tertiaryContainer = role("tertiary_container", base.tertiaryContainer),
        onTertiaryContainer = role("on_tertiary_container", base.onTertiaryContainer),
        background = role("background", base.background),
        onBackground = role("on_background", base.onBackground),
        surface = role("surface", base.surface),
        onSurface = role("on_surface", base.onSurface),
        surfaceVariant = role("surface_variant", base.surfaceVariant),
        onSurfaceVariant = role("on_surface_variant", base.onSurfaceVariant),
        surfaceTint = primary,
        outline = role("outline", base.outline),
        outlineVariant = role("outline_variant", base.outlineVariant),
        error = role("error", base.error),
        onError = role("on_error", base.onError),
        errorContainer = role("error_container", base.errorContainer),
        onErrorContainer = role("on_error_container", base.onErrorContainer),
        surfaceBright = role("surface_bright", base.surfaceBright),
        surfaceDim = role("surface_dim", base.surfaceDim),
        surfaceContainerLowest = role("surface_container_lowest", base.surfaceContainerLowest),
        surfaceContainerLow = role("surface_container_low", base.surfaceContainerLow),
        surfaceContainer = role("surface_container", base.surfaceContainer),
        surfaceContainerHigh = role("surface_container_high", base.surfaceContainerHigh),
        surfaceContainerHighest = role("surface_container_highest", base.surfaceContainerHighest),
    )
}

@RequiresApi(Build.VERSION_CODES.UPSIDE_DOWN_CAKE)
@Composable
private fun rememberSystemContrast(context: Context): Float {
    val modeManager = remember(context) { context.getSystemService(UiModeManager::class.java) }
    var contrast by remember(modeManager) { mutableFloatStateOf(modeManager.contrast) }
    DisposableEffect(modeManager) {
        val listener = UiModeManager.ContrastChangeListener { contrast = it }
        modeManager.addContrastChangeListener(context.mainExecutor, listener)
        contrast = modeManager.contrast
        onDispose { modeManager.removeContrastChangeListener(listener) }
    }
    return contrast
}

private fun ColorScheme.pureBlack(): ColorScheme = copy(
    surface = Color.Black,
    background = Color.Black,
    surfaceDim = Color.Black,
    surfaceBright = Color.Black,
    surfaceContainerLowest = Color.Black,
    surfaceContainerLow = Color.Black,
    surfaceContainer = Color.Black,
    surfaceContainerHigh = Color.Black,
    surfaceContainerHighest = Color.Black,
    surfaceVariant = Color.Black,
)

/**
 * Matches Metrolist's `settingsRowContainerColor`: uses `surfaceContainerHigh` (brighter than
 * `surfaceContainer`), and in Pure Black mode falls back to `surfaceColorAtElevation` so cards
 * and list items retain a subtle tinted separation instead of turning pitch black.
 */
fun ColorScheme.surfaceRowColor(pressed: Boolean = false): Color {
    val container = if (pressed) surfaceContainerHighest else surfaceContainerHigh
    return if (container == background) surfaceColorAtElevation(if (pressed) 12.dp else 6.dp) else container
}

@Composable
private fun animateColorScheme(
    colorScheme: ColorScheme,
    motionScheme: MotionScheme,
): ColorScheme {
    val progress = remember { Animatable(1f) }
    var start by remember { mutableStateOf(colorScheme) }
    var end by remember { mutableStateOf(colorScheme) }
    val displayed = interpolateColorScheme(start, end, progress.value)
    val current by rememberUpdatedState(displayed)
    LaunchedEffect(colorScheme, motionScheme) {
        start = current
        end = colorScheme
        if (start !== end) {
            progress.snapTo(0f)
            progress.animateTo(1f, motionScheme.defaultEffectsSpec())
        }
    }
    return displayed
}

private fun interpolateColorScheme(
    start: ColorScheme,
    end: ColorScheme,
    fraction: Float,
): ColorScheme = if (start === end) {
    end
} else {
    start.copy(
        primary = lerp(start.primary, end.primary, fraction),
        onPrimary = lerp(start.onPrimary, end.onPrimary, fraction),
        primaryContainer = lerp(start.primaryContainer, end.primaryContainer, fraction),
        onPrimaryContainer = lerp(start.onPrimaryContainer, end.onPrimaryContainer, fraction),
        inversePrimary = lerp(start.inversePrimary, end.inversePrimary, fraction),
        secondary = lerp(start.secondary, end.secondary, fraction),
        onSecondary = lerp(start.onSecondary, end.onSecondary, fraction),
        secondaryContainer = lerp(start.secondaryContainer, end.secondaryContainer, fraction),
        onSecondaryContainer = lerp(start.onSecondaryContainer, end.onSecondaryContainer, fraction),
        tertiary = lerp(start.tertiary, end.tertiary, fraction),
        onTertiary = lerp(start.onTertiary, end.onTertiary, fraction),
        tertiaryContainer = lerp(start.tertiaryContainer, end.tertiaryContainer, fraction),
        onTertiaryContainer = lerp(start.onTertiaryContainer, end.onTertiaryContainer, fraction),
        background = lerp(start.background, end.background, fraction),
        onBackground = lerp(start.onBackground, end.onBackground, fraction),
        surface = lerp(start.surface, end.surface, fraction),
        onSurface = lerp(start.onSurface, end.onSurface, fraction),
        surfaceVariant = lerp(start.surfaceVariant, end.surfaceVariant, fraction),
        onSurfaceVariant = lerp(start.onSurfaceVariant, end.onSurfaceVariant, fraction),
        surfaceTint = lerp(start.surfaceTint, end.surfaceTint, fraction),
        inverseSurface = lerp(start.inverseSurface, end.inverseSurface, fraction),
        inverseOnSurface = lerp(start.inverseOnSurface, end.inverseOnSurface, fraction),
        error = lerp(start.error, end.error, fraction),
        onError = lerp(start.onError, end.onError, fraction),
        errorContainer = lerp(start.errorContainer, end.errorContainer, fraction),
        onErrorContainer = lerp(start.onErrorContainer, end.onErrorContainer, fraction),
        outline = lerp(start.outline, end.outline, fraction),
        outlineVariant = lerp(start.outlineVariant, end.outlineVariant, fraction),
        scrim = lerp(start.scrim, end.scrim, fraction),
        surfaceBright = lerp(start.surfaceBright, end.surfaceBright, fraction),
        surfaceDim = lerp(start.surfaceDim, end.surfaceDim, fraction),
        surfaceContainer = lerp(start.surfaceContainer, end.surfaceContainer, fraction),
        surfaceContainerHigh = lerp(start.surfaceContainerHigh, end.surfaceContainerHigh, fraction),
        surfaceContainerHighest = lerp(start.surfaceContainerHighest, end.surfaceContainerHighest, fraction),
        surfaceContainerLow = lerp(start.surfaceContainerLow, end.surfaceContainerLow, fraction),
        surfaceContainerLowest = lerp(start.surfaceContainerLowest, end.surfaceContainerLowest, fraction),
        primaryFixed = lerp(start.primaryFixed, end.primaryFixed, fraction),
        primaryFixedDim = lerp(start.primaryFixedDim, end.primaryFixedDim, fraction),
        onPrimaryFixed = lerp(start.onPrimaryFixed, end.onPrimaryFixed, fraction),
        onPrimaryFixedVariant = lerp(start.onPrimaryFixedVariant, end.onPrimaryFixedVariant, fraction),
        secondaryFixed = lerp(start.secondaryFixed, end.secondaryFixed, fraction),
        secondaryFixedDim = lerp(start.secondaryFixedDim, end.secondaryFixedDim, fraction),
        onSecondaryFixed = lerp(start.onSecondaryFixed, end.onSecondaryFixed, fraction),
        onSecondaryFixedVariant = lerp(start.onSecondaryFixedVariant, end.onSecondaryFixedVariant, fraction),
        tertiaryFixed = lerp(start.tertiaryFixed, end.tertiaryFixed, fraction),
        tertiaryFixedDim = lerp(start.tertiaryFixedDim, end.tertiaryFixedDim, fraction),
        onTertiaryFixed = lerp(start.onTertiaryFixed, end.onTertiaryFixed, fraction),
        onTertiaryFixedVariant = lerp(start.onTertiaryFixedVariant, end.onTertiaryFixedVariant, fraction),
    )
}

private tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}
