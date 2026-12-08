package com.bhuvan.dox.ui.settings

import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.CloudDownload
import androidx.compose.material.icons.filled.FontDownload
import androidx.compose.material.icons.filled.RestartAlt
import androidx.compose.material.icons.filled.UploadFile
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.bhuvan.dox.ui.components.ActionPreference
import com.bhuvan.dox.ui.components.SectionHeader
import com.bhuvan.dox.ui.components.SettingsGroup
import com.bhuvan.dox.ui.components.SettingsScaffold
import com.bhuvan.dox.ui.theme.AppFontManager
import com.bhuvan.dox.ui.theme.QuickFontManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Fonts screen cloned from Metrolist: reset to system default, import a `.ttf`/`.otf` font file,
 * or download & activate Google Fonts directly into app storage.
 */
@Composable
fun FontsScreen(
    onBackClick: () -> Unit,
    viewModel: SettingsViewModel = viewModel(),
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val settings by viewModel.settings.collectAsStateWithLifecycle()

    val hasCustomFont = AppFontManager.hasImportedFont(context, settings.customFontFile)
    var downloadingFontId by remember { mutableStateOf<String?>(null) }
    var installedFontIds by remember { mutableStateOf<Set<String>?>(null) }
    var fontImportJob by remember { mutableStateOf<Job?>(null) }
    var confirmResetOpen by remember { mutableStateOf(false) }

    LaunchedEffect(downloadingFontId) {
        installedFontIds = QuickFontManager.downloadedFontIds(context)
    }

    val fontPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            fontImportJob?.cancel()
            fontImportJob = scope.launch {
                val previousFile = settings.customFontFile
                val result = withContext(Dispatchers.IO) { AppFontManager.prepareFont(context, uri) }
                result
                    .onSuccess { imported ->
                        viewModel.setCustomFont(imported.fileName, imported.displayName)
                        if (previousFile.isNotBlank() && previousFile != imported.fileName) {
                            withContext(Dispatchers.IO) {
                                AppFontManager.removeImportedFile(context, previousFile)
                            }
                        }
                        Toast.makeText(context, "Applied ${imported.displayName}", Toast.LENGTH_SHORT).show()
                    }
                    .onFailure {
                        Toast.makeText(
                            context,
                            it.message ?: "Unsupported font file. Select a valid TTF or OTF font.",
                            Toast.LENGTH_LONG,
                        ).show()
                    }
            }
        }
    }

    fun performReset() {
        fontImportJob?.cancel()
        val previousFile = settings.customFontFile
        viewModel.resetFont()
        if (previousFile.isNotBlank()) {
            scope.launch(Dispatchers.IO) {
                AppFontManager.removeImportedFile(context, previousFile)
            }
        }
    }

    val canReset = hasCustomFont || settings.activeFontId != QuickFontManager.SYSTEM_ID

    SettingsScaffold(title = "Fonts", onBackClick = onBackClick) {
        SectionHeader("System & Custom")
        SettingsGroup {
            item { shape ->
                ActionPreference(
                    title = "Reset to default font",
                    subtitle = if (settings.activeFontId == QuickFontManager.SYSTEM_ID && !hasCustomFont) {
                        "Using system default font"
                    } else {
                        "Restore the system default typeface"
                    },
                    icon = Icons.Filled.RestartAlt,
                    onClick = {
                        if (!canReset) return@ActionPreference
                        if (hasCustomFont) confirmResetOpen = true else performReset()
                    },
                    shape = shape,
                )
            }
            item { shape ->
                ActionPreference(
                    title = "Choose custom font",
                    subtitle = if (hasCustomFont) settings.customFontName else "Import a TTF or OTF font from your device",
                    icon = if (settings.activeFontId == QuickFontManager.CUSTOM_ID && hasCustomFont) {
                        Icons.Filled.Check
                    } else {
                        Icons.Filled.UploadFile
                    },
                    onClick = {
                        runCatching { fontPicker.launch(arrayOf("*/*")) }
                    },
                    shape = shape,
                )
            }
        }

        SectionHeader("Downloadable Fonts")
        SettingsGroup {
            QuickFontManager.fonts.forEach { font ->
                val isDownloaded = font.id in installedFontIds.orEmpty()
                val isActive = settings.activeFontId == font.id && isDownloaded
                val subtitle = when {
                    downloadingFontId == font.id -> "Downloading ${font.label}..."
                    installedFontIds == null -> "Checking..."
                    isActive -> "Active"
                    isDownloaded -> "Installed"
                    else -> "Download & use"
                }
                val icon = when {
                    isActive -> Icons.Filled.Check
                    isDownloaded -> Icons.Filled.FontDownload
                    else -> Icons.Filled.CloudDownload
                }

                item { shape ->
                    ActionPreference(
                        title = font.label,
                        subtitle = subtitle,
                        icon = icon,
                        onClick = {
                            if (installedFontIds == null || downloadingFontId != null) return@ActionPreference
                            if (isDownloaded) {
                                viewModel.setActiveFontId(font.id)
                            } else {
                                downloadingFontId = font.id
                                scope.launch {
                                    QuickFontManager.downloadFonts(context, font.id)
                                        .onSuccess {
                                            viewModel.setActiveFontId(font.id)
                                        }
                                        .onFailure {
                                            Toast.makeText(
                                                context,
                                                "Couldn't download ${font.label}. Check your internet connection.",
                                                Toast.LENGTH_LONG,
                                            ).show()
                                        }
                                    downloadingFontId = null
                                }
                            }
                        },
                        shape = shape,
                    )
                }
            }
        }
    }

    if (confirmResetOpen) {
        AlertDialog(
            onDismissRequest = { confirmResetOpen = false },
            title = { Text("Reset font?") },
            text = { Text("This will remove the imported custom font and switch back to the system default.") },
            confirmButton = {
                Button(
                    onClick = {
                        confirmResetOpen = false
                        performReset()
                    },
                ) { Text("Reset") }
            },
            dismissButton = {
                TextButton(onClick = { confirmResetOpen = false }) { Text("Cancel") }
            },
        )
    }
}
