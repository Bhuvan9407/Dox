package com.bhuvan.dox.ui.reader

import android.net.Uri
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.bhuvan.dox.data.DocType
import com.bhuvan.dox.data.DoxFile
import com.bhuvan.dox.data.FileRepository
import com.bhuvan.dox.ui.components.DoxScaffold
import com.bhuvan.dox.ui.components.FileTypeIcon
import com.bhuvan.dox.ui.home.FilesViewModel
import com.bhuvan.dox.ui.settings.SettingsViewModel
import com.bhuvan.dox.ui.theme.surfaceRowColor

/** Routes a document URI to the format-specific reader/editor screen. */
@Composable
fun ReaderScreen(
    uri: String,
    writeMode: Boolean,
    mimeHint: String? = null,
    viewModel: FilesViewModel,
    settingsViewModel: SettingsViewModel,
    onBackClick: () -> Unit,
) {
    val context = LocalContext.current
    val files by viewModel.files.collectAsStateWithLifecycle()
    val trackedFile = files.firstOrNull { it.uri == uri }
    var resolvedFile by remember(uri) { mutableStateOf<DoxFile?>(null) }
    var resolveFailed by remember(uri) { mutableStateOf(false) }
    var retryKey by remember(uri) { mutableStateOf(0) }

    LaunchedEffect(uri, trackedFile, mimeHint, retryKey) {
        if (trackedFile == null && uri.isNotBlank()) {
            resolveFailed = false
            val found = FileRepository(context).resolve(Uri.parse(uri), fallbackMime = mimeHint)
            resolvedFile = found
            if (found == null) resolveFailed = true
        }
    }

    val file = trackedFile ?: resolvedFile
    if (file == null) {
        DoxScaffold(title = "Document", onBackClick = onBackClick, collapsing = false) {
            if (resolveFailed) {
                ReaderErrorBox(
                    message = "This file format isn't supported or couldn't be opened.",
                    onRetry = { retryKey++ },
                    modifier = Modifier.height(360.dp),
                )
            } else {
                ReaderLoadingBox("Loading document...", modifier = Modifier.height(360.dp))
            }
        }
        return
    }

    when (file.type) {
        DocType.TXT -> TextReaderScreen(
            uriString = file.uri,
            fileName = file.name,
            initialWriteMode = writeMode,
            isFavourite = file.isFavourite,
            onToggleFavourite = { viewModel.setFavourite(file, !file.isFavourite) },
            settingsViewModel = settingsViewModel,
            onSavedMetadataRefresh = { viewModel.refreshMetadata(file.uri) },
            onBackClick = onBackClick,
        )

        DocType.PDF -> PdfReaderScreen(
            uriString = file.uri,
            fileName = file.name,
            initialWriteMode = writeMode,
            isFavourite = file.isFavourite,
            onToggleFavourite = { viewModel.setFavourite(file, !file.isFavourite) },
            settingsViewModel = settingsViewModel,
            onSavedMetadataRefresh = { viewModel.refreshMetadata(file.uri) },
            onBackClick = onBackClick,
        )

        DocType.DOCX -> DocxReaderScreen(
            uriString = file.uri,
            fileName = file.name,
            initialWriteMode = writeMode,
            isFavourite = file.isFavourite,
            onToggleFavourite = { viewModel.setFavourite(file, !file.isFavourite) },
            settingsViewModel = settingsViewModel,
            onSavedMetadataRefresh = { viewModel.refreshMetadata(file.uri) },
            onBackClick = onBackClick,
        )

        DocType.XLSX -> XlsxReaderScreen(
            uriString = file.uri,
            fileName = file.name,
            initialWriteMode = writeMode,
            isFavourite = file.isFavourite,
            onToggleFavourite = { viewModel.setFavourite(file, !file.isFavourite) },
            settingsViewModel = settingsViewModel,
            onSavedMetadataRefresh = { viewModel.refreshMetadata(file.uri) },
            onBackClick = onBackClick,
        )

        DocType.PPTX -> PptxReaderScreen(
            uriString = file.uri,
            fileName = file.name,
            initialWriteMode = writeMode,
            isFavourite = file.isFavourite,
            onToggleFavourite = { viewModel.setFavourite(file, !file.isFavourite) },
            settingsViewModel = settingsViewModel,
            onSavedMetadataRefresh = { viewModel.refreshMetadata(file.uri) },
            onBackClick = onBackClick,
        )
    }
}

@Composable
private fun OfficePlaceholderScreen(
    file: DoxFile,
    writeMode: Boolean,
    onBackClick: () -> Unit,
) {
    val context = LocalContext.current
    DoxScaffold(title = file.name, onBackClick = onBackClick, collapsing = false) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(24.dp),
            contentAlignment = Alignment.Center,
        ) {
            Surface(
                shape = MaterialTheme.shapes.extraLarge,
                color = MaterialTheme.colorScheme.surfaceRowColor(),
            ) {
                Column(
                    modifier = Modifier.padding(24.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    FileTypeIcon(file.type, size = 56.dp)
                    Text(
                        text = "${file.type.label} ${if (writeMode) "editor" else "viewer"} coming next",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Text(
                        text = "TXT and PDF are live now. ${file.type.ext.uppercase()} support is next up.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Spacer(Modifier.height(4.dp))
                    FilledTonalButton(
                        onClick = {
                            DocumentIo.openWithExternalApp(context, Uri.parse(file.uri), file.type.mime)
                        },
                    ) {
                        Text("Open with another app")
                    }
                }
            }
        }
    }
}
