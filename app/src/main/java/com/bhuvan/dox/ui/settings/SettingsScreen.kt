package com.bhuvan.dox.ui.settings

import android.os.Build
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.bhuvan.dox.ui.components.ColorPreference
import com.bhuvan.dox.ui.components.DropdownPreference
import com.bhuvan.dox.ui.components.NavigationPreference
import com.bhuvan.dox.ui.components.SectionHeader
import com.bhuvan.dox.ui.components.SettingsGroup
import com.bhuvan.dox.ui.components.SettingsScaffold
import com.bhuvan.dox.ui.components.SwitchPreference
import com.bhuvan.dox.ui.theme.ThemeMode
import com.materialkolor.PaletteStyle

private fun ThemeMode.label(): String = when (this) {
    ThemeMode.SYSTEM -> "Auto"
    ThemeMode.LIGHT -> "Light"
    ThemeMode.DARK -> "Dark"
}

/** "TonalSpot" -> "Tonal spot", "FruitSalad" -> "Fruit salad" */
private fun PaletteStyle.label(): String =
    name.replace(Regex("(?<=[a-z])(?=[A-Z])"), " ")
        .lowercase()
        .replaceFirstChar { it.uppercase() }

@Composable
fun SettingsScreen(
    onBackClick: () -> Unit,
    onUpdatesClick: () -> Unit,
    onAboutClick: () -> Unit,
    viewModel: SettingsViewModel = viewModel(),
) {
    val settings by viewModel.settings.collectAsStateWithLifecycle()
    var showColorDialog by remember { mutableStateOf(false) }
    var showFontDialog by remember { mutableStateOf(false) }

    // Pure black only makes sense when the app is actually dark right now.
    val systemDark = isSystemInDarkTheme()
    val darkActive = settings.themeMode == ThemeMode.DARK ||
        (settings.themeMode == ThemeMode.SYSTEM && systemDark)

    // Material You needs Android 12+. Without it (or when it's off) the user picks the color.
    val materialYouSupported = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S
    val showThemeColor = !(materialYouSupported && settings.dynamicColor)

    SettingsScaffold(title = "Settings", onBackClick = onBackClick) {
        SectionHeader("Interface")
        SettingsGroup {
            item { shape ->
                DropdownPreference(
                    title = "Theme mode",
                    selected = settings.themeMode,
                    options = ThemeMode.entries,
                    optionLabel = { it.label() },
                    onSelect = viewModel::setThemeMode,
                    shape = shape,
                )
            }
            if (darkActive) {
                item { shape ->
                    SwitchPreference(
                        title = "Pure black",
                        subtitle = "Use a true black background in dark mode",
                        checked = settings.pureBlack,
                        onCheckedChange = viewModel::setPureBlack,
                        shape = shape,
                    )
                }
            }
            if (materialYouSupported) {
                item { shape ->
                    SwitchPreference(
                        title = "Material You",
                        subtitle = "Use a generated Material color scheme",
                        checked = settings.dynamicColor,
                        onCheckedChange = viewModel::setDynamicColor,
                        shape = shape,
                    )
                }
            }
            if (showThemeColor) {
                item { shape ->
                    ColorPreference(
                        title = "Theme color",
                        subtitle = "Pick the color the app's palette is built from",
                        color = Color(settings.themeColor),
                        onClick = { showColorDialog = true },
                        shape = shape,
                    )
                }
            }
            item { shape ->
                DropdownPreference(
                    title = "Palette style",
                    subtitle = "Change how the app combines generated theme colors",
                    selected = settings.paletteStyle,
                    options = PaletteStyle.entries,
                    optionLabel = { it.label() },
                    onSelect = viewModel::setPaletteStyle,
                    shape = shape,
                )
            }
            item { shape ->
                NavigationPreference(
                    title = "Fonts",
                    subtitle = settings.font.label,
                    onClick = { showFontDialog = true },
                    shape = shape,
                )
            }
        }

        SectionHeader("Application & About")
        SettingsGroup {
            item { shape ->
                NavigationPreference(
                    title = "Updates",
                    subtitle = "Check for new versions and read the changelog",
                    onClick = onUpdatesClick,
                    shape = shape,
                )
            }
            item { shape ->
                NavigationPreference(
                    title = "About Dox",
                    onClick = onAboutClick,
                    shape = shape,
                )
            }
        }
    }

    if (showColorDialog) {
        ThemeColorDialog(
            selected = Color(settings.themeColor),
            onSelect = { viewModel.setThemeColor(it.toArgb()) },
            onDismiss = { showColorDialog = false },
        )
    }
    if (showFontDialog) {
        FontDialog(
            selected = settings.font,
            onSelect = viewModel::setFont,
            onDismiss = { showFontDialog = false },
        )
    }
}
