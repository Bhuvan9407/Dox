@file:OptIn(ExperimentalMaterial3ExpressiveApi::class)

package com.bhuvan.dox.ui.theme

import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.Typography
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp

// Set of Material typography styles to start with
val Typography = Typography(
    bodyLarge = TextStyle(
        fontFamily = FontFamily.Default,
        fontWeight = FontWeight.Normal,
        fontSize = 16.sp,
        lineHeight = 24.sp,
        letterSpacing = 0.5.sp
    )
)

/** Fonts the user can pick in Settings. These ship with Android, so nothing extra to bundle. */
enum class AppFont(val label: String, val family: FontFamily) {
    DEFAULT("System default", FontFamily.Default),
    SANS_SERIF("Sans serif", FontFamily.SansSerif),
    SERIF("Serif", FontFamily.Serif),
    MONOSPACE("Monospace", FontFamily.Monospace),
    CURSIVE("Cursive", FontFamily.Cursive),
}

/** Same sizes and weights as [Typography], with every style switched to the chosen font. */
fun typographyFor(font: AppFont): Typography {
    if (font == AppFont.DEFAULT) return Typography
    val base = Typography
    val family = font.family
    fun TextStyle.withFamily() = copy(fontFamily = family)
    return base.copy(
        displayLarge = base.displayLarge.withFamily(),
        displayMedium = base.displayMedium.withFamily(),
        displaySmall = base.displaySmall.withFamily(),
        headlineLarge = base.headlineLarge.withFamily(),
        headlineMedium = base.headlineMedium.withFamily(),
        headlineSmall = base.headlineSmall.withFamily(),
        titleLarge = base.titleLarge.withFamily(),
        titleMedium = base.titleMedium.withFamily(),
        titleSmall = base.titleSmall.withFamily(),
        bodyLarge = base.bodyLarge.withFamily(),
        bodyMedium = base.bodyMedium.withFamily(),
        bodySmall = base.bodySmall.withFamily(),
        labelLarge = base.labelLarge.withFamily(),
        labelMedium = base.labelMedium.withFamily(),
        labelSmall = base.labelSmall.withFamily(),
        displayLargeEmphasized = base.displayLargeEmphasized.withFamily(),
        displayMediumEmphasized = base.displayMediumEmphasized.withFamily(),
        displaySmallEmphasized = base.displaySmallEmphasized.withFamily(),
        headlineLargeEmphasized = base.headlineLargeEmphasized.withFamily(),
        headlineMediumEmphasized = base.headlineMediumEmphasized.withFamily(),
        headlineSmallEmphasized = base.headlineSmallEmphasized.withFamily(),
        titleLargeEmphasized = base.titleLargeEmphasized.withFamily(),
        titleMediumEmphasized = base.titleMediumEmphasized.withFamily(),
        titleSmallEmphasized = base.titleSmallEmphasized.withFamily(),
        bodyLargeEmphasized = base.bodyLargeEmphasized.withFamily(),
        bodyMediumEmphasized = base.bodyMediumEmphasized.withFamily(),
        bodySmallEmphasized = base.bodySmallEmphasized.withFamily(),
        labelLargeEmphasized = base.labelLargeEmphasized.withFamily(),
        labelMediumEmphasized = base.labelMediumEmphasized.withFamily(),
        labelSmallEmphasized = base.labelSmallEmphasized.withFamily(),
    )
}
