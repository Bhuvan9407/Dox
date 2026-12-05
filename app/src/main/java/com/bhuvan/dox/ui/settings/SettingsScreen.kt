@file:OptIn(
    ExperimentalMaterial3Api::class,
    ExperimentalMaterial3ExpressiveApi::class,
)

package com.bhuvan.dox.ui.settings

import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import com.bhuvan.dox.R
import com.bhuvan.dox.data.settings.AppFont
import com.bhuvan.dox.data.settings.DoxSettings
import com.bhuvan.dox.data.settings.PaletteStyle
import com.bhuvan.dox.ui.components.DropdownPreference
import com.bhuvan.dox.ui.components.PreferenceCategory
import com.bhuvan.dox.ui.components.PreferenceGroup
import com.bhuvan.dox.ui.components.PreferencePosition
import com.bhuvan.dox.ui.components.SettingsScaffold
import com.bhuvan.dox.ui.components.SwitchPreference
import com.bhuvan.dox.ui.theme.ThemeMode

/**
 * The Dox settings screen. All state is hoisted so every control writes through the ViewModel and
 * the current [DoxSettings] are rendered immediately.
 */
@Composable
fun SettingsScreen(
    settings: DoxSettings,
    onThemeModeChange: (ThemeMode) -> Unit,
    onMaterialYouChange: (Boolean) -> Unit,
    onPaletteStyleChange: (PaletteStyle) -> Unit,
    onAppFontChange: (AppFont) -> Unit,
    modifier: Modifier = Modifier,
) {
    SettingsScaffold(
        title = stringResource(R.string.settings_title),
        modifier = modifier,
    ) {
        PreferenceCategory(title = stringResource(R.string.settings_interface))
        PreferenceGroup {
            EnumDropdownPreference(
                title = stringResource(R.string.settings_theme_mode),
                selected = settings.themeMode,
                values = ThemeMode.entries,
                position = PreferencePosition.TOP,
                label = { themeModeLabel(it) },
                onSelected = onThemeModeChange,
            )
            SwitchPreference(
                title = stringResource(R.string.settings_material_you),
                checked = settings.materialYou,
                position = PreferencePosition.MIDDLE,
                onCheckedChange = onMaterialYouChange,
            )
            EnumDropdownPreference(
                title = stringResource(R.string.settings_palette_style),
                selected = settings.paletteStyle,
                values = PaletteStyle.entries,
                position = PreferencePosition.MIDDLE,
                label = { paletteStyleLabel(it) },
                onSelected = onPaletteStyleChange,
            )
            EnumDropdownPreference(
                title = stringResource(R.string.settings_font),
                selected = settings.appFont,
                values = AppFont.entries,
                position = PreferencePosition.BOTTOM,
                label = { appFontLabel(it) },
                onSelected = onAppFontChange,
            )
        }

        PreferenceCategory(title = stringResource(R.string.settings_application))
        PreferenceCategory(title = stringResource(R.string.settings_about))
    }
}

@Composable
private fun <T> EnumDropdownPreference(
    title: String,
    selected: T,
    values: List<T>,
    position: PreferencePosition,
    label: @Composable (T) -> String,
    onSelected: (T) -> Unit,
) {
    val labels = values.map { value -> label(value) }
    DropdownPreference(
        title = title,
        value = label(selected),
        options = labels,
        position = position,
        onValueSelected = { selectedLabel ->
            val index = labels.indexOf(selectedLabel)
            if (index >= 0) {
                onSelected(values[index])
            }
        },
    )
}

@Composable
private fun themeModeLabel(themeMode: ThemeMode): String = stringResource(
    when (themeMode) {
        ThemeMode.SYSTEM -> R.string.settings_theme_system
        ThemeMode.LIGHT -> R.string.settings_theme_light
        ThemeMode.DARK -> R.string.settings_theme_dark
    },
)

@Composable
private fun paletteStyleLabel(paletteStyle: PaletteStyle): String = stringResource(
    when (paletteStyle) {
        PaletteStyle.TONAL_SPOT -> R.string.settings_palette_tonal_spot
        PaletteStyle.VIBRANT -> R.string.settings_palette_vibrant
        PaletteStyle.EXPRESSIVE -> R.string.settings_palette_expressive
        PaletteStyle.MONOCHROME -> R.string.settings_palette_monochrome
        PaletteStyle.NEUTRAL -> R.string.settings_palette_neutral
    },
)

@Composable
private fun appFontLabel(appFont: AppFont): String = stringResource(
    when (appFont) {
        AppFont.DEFAULT -> R.string.settings_font_default
        AppFont.INTER -> R.string.settings_font_inter
        AppFont.MANROPE -> R.string.settings_font_manrope
        AppFont.SPACE_GROTESK -> R.string.settings_font_space_grotesk
    },
)
