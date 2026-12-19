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
import androidx.compose.ui.tooling.preview.Preview
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.bhuvan.dox.ui.components.ColorPreference
import com.bhuvan.dox.ui.components.DropdownPreference
import com.bhuvan.dox.ui.components.NavigationPreference
import com.bhuvan.dox.ui.components.SectionHeader
import com.bhuvan.dox.ui.components.SettingsGroup
import com.bhuvan.dox.ui.components.SettingsScaffold
import com.bhuvan.dox.ui.components.SwitchPreference
import com.bhuvan.dox.ui.theme.QuickFontManager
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
    onFontsClick: () -> Unit,
    onUpdatesClick: () -> Unit,
    onAboutClick: () -> Unit,
    viewModel: SettingsViewModel = viewModel(),
) {
    val settings by viewModel.settings.collectAsStateWithLifecycle()
    var showColorDialog by remember { mutableStateOf(false) }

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
                val fontSubtitle = when (settings.activeFontId) {
                    QuickFontManager.SYSTEM_ID -> "System default"
                    QuickFontManager.CUSTOM_ID -> settings.customFontName.ifBlank { "Custom font" }
                    else -> QuickFontManager.find(settings.activeFontId)?.label ?: "System default"
                }
                NavigationPreference(
                    title = "Fonts",
                    subtitle = fontSubtitle,
                    onClick = onFontsClick,
                    shape = shape,
                )
            }
        }

        SectionHeader("General")
        SettingsGroup {
            item { shape ->
                SwitchPreference(
                    title = "Auto-save",
                    subtitle = "Automatically save edits to documents while working",
                    checked = settings.autoSave,
                    onCheckedChange = viewModel::setAutoSave,
                    shape = shape,
                )
            }
            item { shape ->
                SwitchPreference(
                    title = "Keep screen on",
                    subtitle = "Prevent the screen from turning off while reading",
                    checked = settings.keepScreenOn,
                    onCheckedChange = viewModel::setKeepScreenOn,
                    shape = shape,
                )
            }
            item { shape ->
                SwitchPreference(
                    title = "Open in edit mode",
                    subtitle = "Start editable documents directly in edit mode",
                    checked = settings.openInEditMode,
                    onCheckedChange = viewModel::setOpenInEditMode,
                    shape = shape,
                )
            }
        }

        SectionHeader("Text Files")
        SettingsGroup {
            item { shape ->
                SwitchPreference(
                    title = "Word wrap",
                    subtitle = "Wrap long lines to fit the screen width",
                    checked = settings.textWordWrap,
                    onCheckedChange = viewModel::setTextWordWrap,
                    shape = shape,
                )
            }
            item { shape ->
                SwitchPreference(
                    title = "Show line numbers",
                    subtitle = "Display logical line numbers beside the text",
                    checked = settings.textLineNumbers,
                    onCheckedChange = viewModel::setTextLineNumbers,
                    shape = shape,
                )
            }
            item { shape ->
                SwitchPreference(
                    title = "Monospace font",
                    subtitle = "Use a fixed-width typeface for plain text files",
                    checked = settings.textMonospace,
                    onCheckedChange = viewModel::setTextMonospace,
                    shape = shape,
                )
            }
            item { shape ->
                DropdownPreference(
                    title = "Text size",
                    subtitle = "Default reading and editing font size",
                    selected = settings.textFontSizeSp,
                    options = listOf(12, 14, 16, 18, 20, 22, 24, 28),
                    optionLabel = { "$it sp" },
                    onSelect = viewModel::setTextFontSizeSp,
                    shape = shape,
                )
            }
        }

        SectionHeader("PDF Files")
        SettingsGroup {
            item { shape ->
                SwitchPreference(
                    title = "Dark page view",
                    subtitle = "Invert PDF page colors for comfortable night reading",
                    checked = settings.pdfDarkPageView,
                    onCheckedChange = viewModel::setPdfDarkPageView,
                    shape = shape,
                )
            }
        }

        SectionHeader("Word Documents")
        SettingsGroup {
            item { shape ->
                SwitchPreference(
                    title = "Print layout",
                    subtitle = "Show paginated document sheets instead of flowing mobile text",
                    checked = settings.docxPrintLayout,
                    onCheckedChange = viewModel::setDocxPrintLayout,
                    shape = shape,
                )
            }
            item { shape ->
                SwitchPreference(
                    title = "Dark paper in dark mode",
                    subtitle = "Use dark paper surface when reading Word documents",
                    checked = settings.docxDarkPaper,
                    onCheckedChange = viewModel::setDocxDarkPaper,
                    shape = shape,
                )
            }
            item { shape ->
                DropdownPreference(
                    title = "Text scale",
                    subtitle = "Default document text zoom percentage",
                    selected = settings.docxFontScalePercent,
                    options = listOf(85, 100, 115, 130, 150),
                    optionLabel = { "$it%" },
                    onSelect = viewModel::setDocxFontScalePercent,
                    shape = shape,
                )
            }
        }

        SectionHeader("Spreadsheets")
        SettingsGroup {
            item { shape ->
                SwitchPreference(
                    title = "Dark grid in dark mode",
                    subtitle = "Darken default white cells while keeping explicit fills untouched",
                    checked = settings.xlsxDarkGrid,
                    onCheckedChange = viewModel::setXlsxDarkGrid,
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
}

@Preview
@Composable
private fun settingscreen(){
    SettingsScreen(onBackClick = {}, onFontsClick = {}, onAboutClick = {}, onUpdatesClick = {})
}