@file:OptIn(ExperimentalMaterial3Api::class, ExperimentalMaterial3ExpressiveApi::class)

package com.bhuvan.dox.ui.home

import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.NoteAdd
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.NoteAdd
import androidx.compose.material3.*
import androidx.compose.runtime.*
import kotlinx.coroutines.launch
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.bhuvan.dox.data.DocType
import com.bhuvan.dox.data.DoxFile
import com.bhuvan.dox.ui.components.FileTypeIcon
import com.bhuvan.dox.ui.theme.DoxTheme

/** How many recent files the home page shows before "Recent files >" takes over. */
private const val HOME_RECENTS_LIMIT = 5

@Composable
fun HomeScreen(
    viewModel: FilesViewModel,
    onSettingsClick: () -> Unit,
    onOpenReader: (uri: String, writeMode: Boolean) -> Unit,
    onSeeAllRecents: () -> Unit,
) {
    val context = LocalContext.current
    val allFiles by viewModel.files.collectAsStateWithLifecycle()
    val recents by viewModel.recents.collectAsStateWithLifecycle()
    val favourites by viewModel.favourites.collectAsStateWithLifecycle()

    var searching by rememberSaveable { mutableStateOf(false) }
    var query by rememberSaveable { mutableStateOf("") }
    var createMenuOpen by remember { mutableStateOf(false) }
    var dialogFile by remember { mutableStateOf<DoxFile?>(null) }
    var dialogFromFavourites by remember { mutableStateOf(false) }

    fun toast(text: String) = Toast.makeText(context, text, Toast.LENGTH_SHORT).show()

    fun openFile(file: DoxFile) = viewModel.openExisting(file) { uri ->
        if (uri == null) toast("Can't open this file. It may have been moved or deleted.")
        else onOpenReader(uri, false)
    }

    // ---- system pickers ----
    val openLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { picked ->
        if (picked != null) viewModel.open(picked) { uri ->
            if (uri == null) toast("Unsupported or unreadable file") else onOpenReader(uri, false)
        }
    }
    // CreateDocument bakes the mime type into the launcher, so one launcher per type.
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    val createLaunchers = DocType.entries.associateWith { type ->
        rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument(type.mime)) { created ->
            if (created != null) {
                if (type == DocType.XLSX || type == DocType.PPTX) {
                    scope.launch {
                        val ext = if (type == DocType.XLSX) "xlsx" else "pptx"
                        val tmp = java.io.File(context.cacheDir, "blank_${System.currentTimeMillis()}.$ext")
                        val written = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                            runCatching {
                                if (type == DocType.XLSX) {
                                    com.bhuvan.dox.ui.reader.XlsxWriter.createBlankXlsx(tmp)
                                } else {
                                    com.bhuvan.dox.ui.reader.PptxXml.createBlankPptx(tmp)
                                }
                            }
                        }
                        val ok = written.isSuccess &&
                            com.bhuvan.dox.ui.reader.DocumentIo.copyFileToUri(context, tmp, created).isSuccess
                        tmp.delete()
                        if (ok) {
                            viewModel.open(created) { uri ->
                                if (uri == null) toast("Couldn't create the file") else onOpenReader(uri, true)
                            }
                        } else {
                            toast(if (type == DocType.XLSX) "Couldn't initialize spreadsheet" else "Couldn't initialize presentation")
                        }
                    }
                } else {
                    viewModel.open(created) { uri ->
                        if (uri == null) toast("Couldn't create the file") else onOpenReader(uri, true)
                    }
                }
            }
        }
    }

    BackHandler(enabled = searching) { searching = false; query = "" }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.surface,
        topBar = {
            HomeTopBar(
                title = "Dox",
                searching = searching,
                query = query,
                onQueryChange = { query = it },
                onSearchClick = { searching = true },
                onSearchClose = { searching = false; query = "" },
                onSettingsClick = onSettingsClick,
            )
        },
    ) { padding ->
        if (searching) {
            SearchResults(
                query = query,
                files = allFiles,
                onOpen = ::openFile,
                onLongClick = { dialogFile = it; dialogFromFavourites = false },
                modifier = Modifier.padding(padding),
            )
        } else {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(padding)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                // --- Open / Create ---
                Row(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    ActionCard(
                        icon = Icons.Filled.FolderOpen,
                        title = "Open a document",
                        containerColor = MaterialTheme.colorScheme.primaryContainer,
                        contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                        onClick = { openLauncher.launch(DocType.pickerMimeTypes) },
                        modifier = Modifier.weight(1f),
                    )
                    Box(Modifier.weight(1f)) {
                        ActionCard(
                            icon = Icons.AutoMirrored.Filled.NoteAdd,
                            title = "Create a document",
                            containerColor = MaterialTheme.colorScheme.secondaryContainer,
                            contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
                            onClick = { createMenuOpen = true },
                            modifier = Modifier.fillMaxWidth(),
                        )
                        DropdownMenu(expanded = createMenuOpen, onDismissRequest = { createMenuOpen = false }) {
                            DocType.entries.forEach { type ->
                                DropdownMenuItem(
                                    leadingIcon = { FileTypeIcon(type, size = 32.dp) },
                                    text = {
                                        Column {
                                            Text(".${type.ext}", style = MaterialTheme.typography.bodyLarge)
                                            Text(
                                                type.label,
                                                style = MaterialTheme.typography.bodySmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            )
                                        }
                                    },
                                    onClick = {
                                        createMenuOpen = false
                                        createLaunchers.getValue(type).launch("Untitled.${type.ext}")
                                    },
                                )
                            }
                        }
                    }
                }

                // --- Favourites (horizontal) ---
                SectionHeader("Favourites")
                if (favourites.isEmpty()) {
                    EmptyHint("Tap the heart on a file to pin it here.")
                } else {
                    LazyRow(
                        contentPadding = PaddingValues(horizontal = 16.dp),
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        items(favourites, key = { it.uri }) { file ->
                            FavouriteCard(
                                file = file,
                                onClick = { openFile(file) },
                                onLongClick = { dialogFile = file; dialogFromFavourites = true },
                                onUnfavourite = { viewModel.setFavourite(file, false) },
                            )
                        }
                    }
                }

                // --- Recent files (short list, arrow -> full screen) ---
                Spacer(Modifier.height(8.dp))
                SectionHeader("Recent files", onClick = onSeeAllRecents)
                if (recents.isEmpty()) {
                    EmptyHint("Files you open will show up here.")
                } else {
                    recents.take(HOME_RECENTS_LIMIT).forEach { file ->
                        FileListItem(
                            file = file,
                            onClick = { openFile(file) },
                            onLongClick = { dialogFile = file; dialogFromFavourites = false },
                            trailing = { RemoveFromRecentsButton { viewModel.removeFromRecents(file) } },
                        )
                    }
                }
                Spacer(Modifier.height(16.dp))
            }
        }
    }

    dialogFile?.let { file ->
        FileInfoDialog(
            file = file,
            showRemoveFromRecents = !dialogFromFavourites && file.isRecent,
            onSetFavourite = { viewModel.setFavourite(file, it) },
            onRemoveFromRecents = { viewModel.removeFromRecents(file); dialogFile = null },
            onSave = { newBase ->
                viewModel.rename(file, "$newBase.${file.extension}") { ok ->
                    if (!ok) toast("Couldn't rename. This location doesn't allow it.")
                }
                dialogFile = null
            },
            onDismiss = { dialogFile = null },
        )
    }
}

@Composable
private fun SearchResults(
    query: String,
    files: List<DoxFile>,
    onOpen: (DoxFile) -> Unit,
    onLongClick: (DoxFile) -> Unit,
    modifier: Modifier = Modifier,
) {
    val q = query.trim()
    if (q.isEmpty()) {
        Box(modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            EmptyHint("Search your recent and favourite files")
        }
        return
    }
    val results = remember(q, files) { files.filter { it.name.contains(q, ignoreCase = true) } }
    if (results.isEmpty()) {
        Box(modifier.fillMaxSize(), contentAlignment = Alignment.Center) { EmptyHint("No files match \"$q\"") }
        return
    }
    LazyColumn(modifier.fillMaxSize()) {
        items(results, key = { it.uri }) { file ->
            FileListItem(
                file = file,
                onClick = { onOpen(file) },
                onLongClick = { onLongClick(file) },
                trailing = {
                    if (file.isFavourite) {
                        Icon(
                            Icons.Filled.Favorite,
                            contentDescription = "Favourite",
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.padding(end = 12.dp).size(20.dp),
                        )
                    }
                },
            )
        }
    }
}

@Preview
@Composable
private fun HomePreview() {
    DoxTheme { Text("Preview needs a FilesViewModel; run the app instead.") }
}
