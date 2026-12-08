@file:OptIn(ExperimentalMaterial3ExpressiveApi::class)

package com.bhuvan.dox.ui.theme

import android.content.Context
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.Typography
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private val BaseTypography = Typography(
    displayLarge = TextStyle(fontWeight = FontWeight.Bold, fontSize = 57.sp, lineHeight = 64.sp, letterSpacing = (-0.25).sp),
    displayMedium = TextStyle(fontWeight = FontWeight.Bold, fontSize = 45.sp, lineHeight = 52.sp, letterSpacing = 0.sp),
    displaySmall = TextStyle(fontWeight = FontWeight.Bold, fontSize = 36.sp, lineHeight = 44.sp, letterSpacing = 0.sp),
    headlineLarge = TextStyle(fontWeight = FontWeight.Bold, fontSize = 32.sp, lineHeight = 40.sp, letterSpacing = 0.sp),
    headlineMedium = TextStyle(fontWeight = FontWeight.Bold, fontSize = 28.sp, lineHeight = 36.sp, letterSpacing = 0.sp),
    headlineSmall = TextStyle(fontWeight = FontWeight.Bold, fontSize = 24.sp, lineHeight = 32.sp, letterSpacing = 0.sp),
    titleLarge = TextStyle(fontWeight = FontWeight.SemiBold, fontSize = 22.sp, lineHeight = 28.sp, letterSpacing = 0.sp),
    titleMedium = TextStyle(fontWeight = FontWeight.SemiBold, fontSize = 16.sp, lineHeight = 24.sp, letterSpacing = 0.15.sp),
    titleSmall = TextStyle(fontWeight = FontWeight.SemiBold, fontSize = 14.sp, lineHeight = 20.sp, letterSpacing = 0.1.sp),
    bodyLarge = TextStyle(fontWeight = FontWeight.Normal, fontSize = 16.sp, lineHeight = 24.sp, letterSpacing = 0.5.sp),
    bodyMedium = TextStyle(fontWeight = FontWeight.Normal, fontSize = 14.sp, lineHeight = 20.sp, letterSpacing = 0.25.sp),
    bodySmall = TextStyle(fontWeight = FontWeight.Normal, fontSize = 12.sp, lineHeight = 16.sp, letterSpacing = 0.4.sp),
    labelLarge = TextStyle(fontWeight = FontWeight.Medium, fontSize = 14.sp, lineHeight = 20.sp, letterSpacing = 0.1.sp),
    labelMedium = TextStyle(fontWeight = FontWeight.Medium, fontSize = 12.sp, lineHeight = 16.sp, letterSpacing = 0.5.sp),
    labelSmall = TextStyle(fontWeight = FontWeight.Medium, fontSize = 11.sp, lineHeight = 16.sp, letterSpacing = 0.5.sp),
)

@Composable
fun rememberAppTypography(
    activeFontId: String,
    customFontFile: String,
): Typography {
    val context = LocalContext.current
    val family by produceState<FontFamily>(FontFamily.Default, activeFontId, customFontFile) {
        value = withContext(Dispatchers.IO) {
            resolveFontFamily(context, activeFontId, customFontFile)
        }
    }
    return typographyWithFamily(family)
}

private fun resolveFontFamily(
    context: Context,
    activeFontId: String,
    customFontFile: String,
): FontFamily = when {
    activeFontId == QuickFontManager.SYSTEM_ID -> FontFamily.Default
    activeFontId == QuickFontManager.CUSTOM_ID -> AppFontManager.loadFontFamily(context, customFontFile)
    QuickFontManager.isSupportedId(activeFontId) -> QuickFontManager.loadFontFamily(context, activeFontId)
    else -> FontFamily.Default
}

private fun typographyWithFamily(family: FontFamily): Typography {
    fun TextStyle.withFamily() = copy(fontFamily = family)
    return BaseTypography.copy(
        displayLarge = BaseTypography.displayLarge.withFamily(),
        displayMedium = BaseTypography.displayMedium.withFamily(),
        displaySmall = BaseTypography.displaySmall.withFamily(),
        headlineLarge = BaseTypography.headlineLarge.withFamily(),
        headlineMedium = BaseTypography.headlineMedium.withFamily(),
        headlineSmall = BaseTypography.headlineSmall.withFamily(),
        titleLarge = BaseTypography.titleLarge.withFamily(),
        titleMedium = BaseTypography.titleMedium.withFamily(),
        titleSmall = BaseTypography.titleSmall.withFamily(),
        bodyLarge = BaseTypography.bodyLarge.withFamily(),
        bodyMedium = BaseTypography.bodyMedium.withFamily(),
        bodySmall = BaseTypography.bodySmall.withFamily(),
        labelLarge = BaseTypography.labelLarge.withFamily(),
        labelMedium = BaseTypography.labelMedium.withFamily(),
        labelSmall = BaseTypography.labelSmall.withFamily(),
        displayLargeEmphasized = BaseTypography.displayLargeEmphasized.withFamily(),
        displayMediumEmphasized = BaseTypography.displayMediumEmphasized.withFamily(),
        displaySmallEmphasized = BaseTypography.displaySmallEmphasized.withFamily(),
        headlineLargeEmphasized = BaseTypography.headlineLargeEmphasized.withFamily(),
        headlineMediumEmphasized = BaseTypography.headlineMediumEmphasized.withFamily(),
        headlineSmallEmphasized = BaseTypography.headlineSmallEmphasized.withFamily(),
        titleLargeEmphasized = BaseTypography.titleLargeEmphasized.withFamily(),
        titleMediumEmphasized = BaseTypography.titleMediumEmphasized.withFamily(),
        titleSmallEmphasized = BaseTypography.titleSmallEmphasized.withFamily(),
        bodyLargeEmphasized = BaseTypography.bodyLargeEmphasized.withFamily(),
        bodyMediumEmphasized = BaseTypography.bodyMediumEmphasized.withFamily(),
        bodySmallEmphasized = BaseTypography.bodySmallEmphasized.withFamily(),
        labelLargeEmphasized = BaseTypography.labelLargeEmphasized.withFamily(),
        labelMediumEmphasized = BaseTypography.labelMediumEmphasized.withFamily(),
        labelSmallEmphasized = BaseTypography.labelSmallEmphasized.withFamily(),
    )
}
