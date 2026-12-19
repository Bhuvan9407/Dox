@file:OptIn(ExperimentalMaterial3Api::class, ExperimentalMaterial3ExpressiveApi::class)

package com.bhuvan.dox.ui.reader

import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.filled.CenterFocusStrong
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Contrast
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.SaveAs
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Share
import com.bhuvan.dox.util.openUrl
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.bhuvan.dox.data.DocType
import com.bhuvan.dox.ui.settings.SettingsViewModel
import com.bhuvan.dox.ui.theme.surfaceRowColor
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/**
 * Native Compose `Canvas` Excel (`.xlsx`) viewer & editor matching Dox's Word/PDF chrome.
 *
 * Uses the same parameter list as [DocxReaderScreen] so [ReaderScreen] routes cleanly.
 */
@Composable
fun XlsxReaderScreen(
    uriString: String,
    fileName: String,
    initialWriteMode: Boolean,
    isFavourite: Boolean,
    onToggleFavourite: () -> Unit,
    settingsViewModel: SettingsViewModel,
    onSavedMetadataRefresh: () -> Unit,
    onBackClick: () -> Unit,
) {
    val context = LocalContext.current
    val view = LocalView.current
    val density = LocalDensity.current
    val focusManager = LocalFocusManager.current
    val scope = rememberCoroutineScope()
    val settings by settingsViewModel.settings.collectAsStateWithLifecycle()
    val isDarkTheme = MaterialTheme.colorScheme.surface.luminance() < 0.5f
    val darkGrid = settings.xlsxDarkGrid && isDarkTheme

    val imeVisible = WindowInsets.ime.getBottom(density) > 0

    val uri = remember(uriString) { Uri.parse(uriString) }
    val numberFormat = remember { NumberFormat() }
    val chrome = rememberChromeVisibility()
    val viewportState = remember { SheetViewportState() }
    val fxFocusRequester = remember { FocusRequester() }

    var workbook by remember(uriString) { mutableStateOf<XlsxWorkbook?>(null) }
    var editor by remember(uriString) { mutableStateOf<WorkbookEditor?>(null) }
    var activeSheetIndex by remember(uriString) { mutableIntStateOf(0) }
    var activeSheet by remember(uriString) { mutableStateOf<SheetData?>(null) }
    var isLoading by remember(uriString) { mutableStateOf(true) }
    var isSheetLoading by remember(uriString) { mutableStateOf(false) }
    var isSaving by remember(uriString) { mutableStateOf(false) }
    var errorMessage by remember(uriString) { mutableStateOf<String?>(null) }
    var isUnsupportedFile by remember(uriString) { mutableStateOf(false) }
    var retryKey by remember(uriString) { mutableIntStateOf(0) }

    // Editing chrome state
    var isEditing by remember(uriString) { mutableStateOf(initialWriteMode) }
    var formatPanelOpen by remember { mutableStateOf(false) }
    var showUnsavedDialog by remember { mutableStateOf(false) }
    var showAddSheetDialog by remember { mutableStateOf(false) }
    var contextMenuCell by remember { mutableStateOf<CellRef?>(null) }
    var fxDraft by remember { mutableStateOf("") }
    var fxDirty by remember { mutableStateOf(false) }

    // Find & replace state
    var findVisible by remember { mutableStateOf(false) }
    var findQuery by remember { mutableStateOf("") }
    var replaceQuery by remember { mutableStateOf("") }
    var findCaseSensitive by remember { mutableStateOf(false) }
    var findMatches by remember { mutableStateOf<List<CellRef>>(emptyList()) }
    var findIndex by remember { mutableIntStateOf(0) }

    // Save As & CSV export launchers
    var saveAsAction by remember { mutableStateOf<((Uri) -> Unit)?>(null) }
    val saveAsLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument(DocType.XLSX.mime),
    ) { destUri ->
        if (destUri != null) saveAsAction?.invoke(destUri)
        saveAsAction = null
    }
    val exportCsvLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("text/csv"),
    ) { destUri ->
        val ed = editor ?: return@rememberLauncherForActivityResult
        val s = activeSheet ?: return@rememberLauncherForActivityResult
        if (destUri == null) return@rememberLauncherForActivityResult
        scope.launch {
            val csv = withContext(Dispatchers.Default) { ed.exportSheetCsv(activeSheetIndex, s) }
            val res = DocumentIo.writeText(context, destUri, csv)
            Toast.makeText(
                context,
                if (res.isSuccess) "Exported CSV" else res.exceptionOrNull()?.message ?: "Export failed",
                Toast.LENGTH_SHORT,
            ).show()
        }
    }

    // Respect keepScreenOn setting
    DisposableEffect(settings.keepScreenOn, view) {
        val prev = view.keepScreenOn
        view.keepScreenOn = settings.keepScreenOn
        onDispose { view.keepScreenOn = prev }
    }

    // Copy SAF URI into cacheDir and open workbook metadata lazily
    LaunchedEffect(uriString, retryKey) {
        isLoading = true
        errorMessage = null
        isUnsupportedFile = false
        workbook = null
        editor = null
        activeSheet = null
        viewportState.reset()

        val cacheFile = File(context.cacheDir, "xlsx_${uriString.hashCode().toUInt()}.xlsx")
        val copyRes = DocumentIo.copyUriToFile(context, uri, cacheFile)
        val copied = copyRes.getOrElse { err ->
            errorMessage = err.message ?: "Unable to read spreadsheet."
            isLoading = false
            return@LaunchedEffect
        }

        val openRes = XlsxDocumentEngine.open(copied)
        val wb = openRes.getOrElse { err ->
            isUnsupportedFile = err is XlsxOpenException.EncryptedFile || err is XlsxOpenException.LegacyXls
            errorMessage = err.message ?: "Unable to open Excel file."
            isLoading = false
            return@LaunchedEffect
        }

        workbook = wb
        editor = WorkbookEditor(wb, numberFormat)
        val initialIdx = wb.sheets.indexOfFirst { it.visibility == SheetVisibility.VISIBLE }.takeIf { it >= 0 } ?: 0
        activeSheetIndex = initialIdx
        val sheetRes = XlsxDocumentEngine.loadSheet(wb, initialIdx)
        activeSheet = sheetRes.getOrNull()
        if (sheetRes.isFailure) {
            errorMessage = sheetRes.exceptionOrNull()?.message ?: "Unable to load worksheet."
        }
        if (initialWriteMode || settings.openInEditMode) {
            isEditing = true
        }
        isLoading = false
    }

    val editRevision = editor?.revision ?: 0
    val hasUnsavedChanges = editor?.hasUnsavedChanges ?: false

    // Keep fxDraft synced with activeCell whenever user isn't mid-typing
    LaunchedEffect(viewportState.activeCell, activeSheet, activeSheetIndex, editRevision) {
        val ed = editor ?: return@LaunchedEffect
        val sheet = activeSheet ?: return@LaunchedEffect
        if (!fxDirty) {
            fxDraft = ed.editableText(sheet, activeSheetIndex, viewportState.activeCell.row, viewportState.activeCell.col)
        }
    }

    fun commitFxEdit() {
        val ed = editor ?: return
        val sheet = activeSheet ?: return
        if (!fxDirty) return
        ed.setCellInput(activeSheetIndex, sheet, viewportState.activeCell.row, viewportState.activeCell.col, fxDraft)
        fxDirty = false
        focusManager.clearFocus()
    }

    fun cancelFxEdit() {
        val ed = editor ?: return
        val sheet = activeSheet ?: return
        fxDirty = false
        fxDraft = ed.editableText(sheet, activeSheetIndex, viewportState.activeCell.row, viewportState.activeCell.col)
        focusManager.clearFocus()
    }

    fun performSave(targetUri: Uri = uri, isCopy: Boolean = false, silent: Boolean = false, onSuccess: (() -> Unit)? = null) {
        val ed = editor ?: return
        if (fxDirty) commitFxEdit()
        if (isSaving) return
        scope.launch {
            isSaving = true
            val tempOut = File(context.cacheDir, "xlsx_save_${System.currentTimeMillis()}.xlsx")
            val writeRes = XlsxWriter.save(ed, tempOut)
            val savedFile = writeRes.getOrElse { err ->
                isSaving = false
                if (!silent) Toast.makeText(context, err.message ?: "Failed to save", Toast.LENGTH_SHORT).show()
                return@launch
            }
            val commitRes = DocumentIo.copyFileToUri(context, savedFile, targetUri)
            savedFile.delete()
            isSaving = false
            if (commitRes.isSuccess) {
                if (!isCopy) {
                    ed.markClean()
                    onSavedMetadataRefresh()
                }
                if (!silent) Toast.makeText(context, if (isCopy) "Saved copy" else "Saved", Toast.LENGTH_SHORT).show()
                onSuccess?.invoke()
            } else if (!silent) {
                Toast.makeText(context, commitRes.exceptionOrNull()?.message ?: "Write refused by provider", Toast.LENGTH_SHORT).show()
            }
        }
    }

    fun handleBack() {
        when {
            fxDirty -> cancelFxEdit()
            formatPanelOpen -> formatPanelOpen = false
            findVisible -> { findVisible = false; findQuery = "" }
            hasUnsavedChanges -> {
                if (settings.autoSave) {
                    performSave(silent = true, onSuccess = onBackClick)
                } else {
                    showUnsavedDialog = true
                }
            }
            else -> onBackClick()
        }
    }

    BackHandler(enabled = fxDirty || formatPanelOpen || findVisible || hasUnsavedChanges) { handleBack() }

    // Load newly selected sheet lazily
    fun selectSheet(index: Int) {
        val wb = workbook ?: return
        if (fxDirty) commitFxEdit()
        if (index == activeSheetIndex && activeSheet != null) return
        activeSheetIndex = index
        viewportState.reset()
        chrome.show()
        findMatches = emptyList()
        findIndex = 0
        val cached = wb.getCachedSheet(index)
        if (cached != null) {
            activeSheet = cached
            return
        }
        scope.launch {
            isSheetLoading = true
            val res = XlsxDocumentEngine.loadSheet(wb, index)
            if (activeSheetIndex == index) {
                activeSheet = res.getOrNull()
                if (res.isFailure) {
                    Toast.makeText(
                        context,
                        res.exceptionOrNull()?.message ?: "Failed to load sheet",
                        Toast.LENGTH_SHORT,
                    ).show()
                }
            }
            isSheetLoading = false
        }
    }

    // Search active sheet cells (including edited overlay cells) in background
    LaunchedEffect(findQuery, findCaseSensitive, activeSheet, editRevision) {
        val wb = workbook ?: return@LaunchedEffect
        val ed = editor ?: return@LaunchedEffect
        val sheet = activeSheet ?: return@LaunchedEffect
        val q = findQuery.trim()
        if (q.isEmpty()) {
            findMatches = emptyList()
            findIndex = 0
            return@LaunchedEffect
        }
        val ignoreCase = !findCaseSensitive
        val hits = withContext(Dispatchers.Default) {
            val out = ArrayList<CellRef>(64)
            val seen = HashSet<Long>()
            val ov = ed.getOverlay(activeSheetIndex)
            for (rSlot in sheet.rowIndices.indices) {
                val r = sheet.rowIndices[rSlot]
                val start = sheet.rowOffsets[rSlot]
                val end = sheet.rowOffsets[rSlot + 1]
                for (idx in start until end) {
                    val c = sheet.cellCols[idx]
                    val snap = ov?.getOverride(r, c)
                    val raw = if (snap != null) {
                        seen.add((r.toLong() shl 32) or (c.toLong() and 0xFFFFFFFFL))
                        if (snap.type == XlsxCellType.SHARED_STRING) wb.sharedStrings.get(snap.sharedStringIndex) else snap.textValue.orEmpty()
                    } else {
                        sheet.rawTextAt(idx, wb.sharedStrings)
                    }
                    val formula = snap?.formula ?: sheet.formulaAt(idx)
                    if (raw.contains(q, ignoreCase = ignoreCase) ||
                        (formula != null && formula.contains(q, ignoreCase = ignoreCase))
                    ) {
                        out.add(CellRef(r, c))
                        if (out.size >= 1000) return@withContext out
                    }
                }
            }
            if (ov != null) {
                for ((r, rowMap) in ov.rowOverrides) {
                    for ((c, snap) in rowMap) {
                        val key = (r.toLong() shl 32) or (c.toLong() and 0xFFFFFFFFL)
                        if (key in seen) continue
                        val raw = snap.textValue.orEmpty()
                        val formula = snap.formula
                        if (raw.contains(q, ignoreCase = ignoreCase) ||
                            (formula != null && formula.contains(q, ignoreCase = ignoreCase))
                        ) {
                            out.add(CellRef(r, c))
                            if (out.size >= 1000) return@withContext out
                        }
                    }
                }
            }
            out
        }
        findMatches = hits
        findIndex = 0
        hits.firstOrNull()?.let { target ->
            viewportState.scrollToCell(target.row, target.col)
        }
    }

    // Active cell style & merge state for format toolbar
    val activeStyle = remember(editor, activeSheet, activeSheetIndex, viewportState.activeCell, editRevision) {
        val ed = editor ?: return@remember CellStyle.DEFAULT
        val sheet = activeSheet ?: return@remember CellStyle.DEFAULT
        val cell = ed.effectiveCell(sheet, activeSheetIndex, viewportState.activeCell.row, viewportState.activeCell.col)
        if (cell != null) ed.styleAt(cell.styleIndex) else CellStyle.DEFAULT
    }

    val isSelectionMerged = remember(editor, activeSheet, activeSheetIndex, viewportState.selection, editRevision) {
        val ed = editor ?: return@remember false
        val sheet = activeSheet ?: return@remember false
        val norm = viewportState.selection.normalized
        ed.effectiveMerges(sheet, activeSheetIndex).any {
            it == norm || (norm.isSingleCell() && it.contains(norm.startRow, norm.startCol))
        }
    }

    val selectionStats = remember(editor, activeSheet, activeSheetIndex, viewportState.selection, editRevision) {
        val ed = editor ?: return@remember null
        val sheet = activeSheet ?: return@remember null
        ed.computeSelectionStats(activeSheetIndex, sheet, viewportState.selection)
    }

    // Selected cell preview for view mode
    val selectedPreview = remember(workbook, editor, activeSheet, activeSheetIndex, viewportState.activeCell, editRevision) {
        val wb = workbook ?: return@remember "" to false
        val ed = editor ?: return@remember "" to false
        val sheet = activeSheet ?: return@remember "" to false
        val cell = ed.effectiveCell(sheet, activeSheetIndex, viewportState.activeCell.row, viewportState.activeCell.col)
            ?: return@remember "" to false
        if (cell.formula != null) {
            "=${cell.formula}" to true
        } else {
            val style = ed.styleAt(cell.styleIndex)
            val text = when (cell.type) {
                XlsxCellType.NUMBER -> numberFormat.formatNumber(cell.numberValue, style.formatCode, wb.date1904).text
                XlsxCellType.BOOLEAN -> if (cell.numberValue != 0.0) "TRUE" else "FALSE"
                else -> cell.textValue.orEmpty()
            }
            text to false
        }
    }

    val sheetCountText = remember(workbook, editor, editRevision, viewportState.zoom) {
        val n = editor?.allSheets?.size ?: workbook?.sheets?.size ?: return@remember null
        val zoomPct = (viewportState.zoom * 100f).toInt()
        if (n == 1) "1 sheet · $zoomPct%" else "$n sheets · $zoomPct%"
    }

    fun applyBorderPreset(preset: String) {
        val ed = editor ?: return
        val sheet = activeSheet ?: return
        ed.applyBorderPreset(activeSheetIndex, sheet, viewportState.selection, preset)
    }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.surface,
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        topBar = {
            Column {
                if (isEditing && editor != null && activeSheet != null) {
                    HideOnScrollTopBar(visible = true, resizeLayout = true) {
                        SheetsEditTopBar(
                            title = fileName,
                            hasUnsavedChanges = hasUnsavedChanges,
                            isSaving = isSaving,
                            canUndo = editor!!.canUndo,
                            canRedo = editor!!.canRedo,
                            formatPanelOpen = formatPanelOpen,
                            onDoneClick = {
                                if (fxDirty) commitFxEdit()
                                formatPanelOpen = false
                                isEditing = false
                            },
                            onUndoClick = { editor?.undo() },
                            onRedoClick = { editor?.redo() },
                            onToggleFormatPanel = { formatPanelOpen = !formatPanelOpen },
                            onSaveClick = { performSave() },
                            overflowMenuItems = { dismiss ->
                                DropdownMenuItem(
                                    text = { Text("Find and replace") },
                                    leadingIcon = { Icon(Icons.Filled.Search, contentDescription = null) },
                                    onClick = { dismiss(); findVisible = true },
                                )
                                DropdownMenuItem(
                                    text = { Text("Freeze up to ${viewportState.activeCell.toA1()}") },
                                    onClick = {
                                        dismiss()
                                        editor?.setFrozen(activeSheetIndex, viewportState.activeCell.row, viewportState.activeCell.col)
                                    },
                                )
                                DropdownMenuItem(
                                    text = { Text("Unfreeze panes") },
                                    onClick = { dismiss(); editor?.setFrozen(activeSheetIndex, 0, 0) },
                                )
                                DropdownMenuItem(
                                    text = { Text("Sort column A → Z") },
                                    onClick = {
                                        dismiss()
                                        val s = activeSheet ?: return@DropdownMenuItem
                                        editor?.sortByColumn(activeSheetIndex, s, viewportState.selection, viewportState.activeCell.col, ascending = true)
                                    },
                                )
                                DropdownMenuItem(
                                    text = { Text("Sort column Z → A") },
                                    onClick = {
                                        dismiss()
                                        val s = activeSheet ?: return@DropdownMenuItem
                                        editor?.sortByColumn(activeSheetIndex, s, viewportState.selection, viewportState.activeCell.col, ascending = false)
                                    },
                                )
                                DropdownMenuItem(
                                    text = { Text("Export sheet as CSV") },
                                    onClick = {
                                        dismiss()
                                        val tabName = editor?.allSheets?.getOrNull(activeSheetIndex)?.name ?: "sheet"
                                        exportCsvLauncher.launch("${fileName.substringBeforeLast('.')}_$tabName.csv")
                                    },
                                )
                                DropdownMenuItem(
                                    text = { Text("Save as copy") },
                                    leadingIcon = { Icon(Icons.Filled.SaveAs, contentDescription = null) },
                                    onClick = {
                                        dismiss()
                                        saveAsAction = { dest -> performSave(targetUri = dest, isCopy = true) }
                                        saveAsLauncher.launch(fileName)
                                    },
                                )
                                DropdownMenuItem(
                                    text = { Text("Share") },
                                    leadingIcon = { Icon(Icons.Filled.Share, contentDescription = null) },
                                    onClick = {
                                        dismiss()
                                        DocumentIo.shareDocument(context, uri, DocType.XLSX.mime, fileName)
                                    },
                                )
                            },
                        )
                    }
                } else {
                    HideOnScrollTopBar(
                        visible = chrome.visible || findVisible,
                        resizeLayout = true,
                    ) {
                        Column {
                            ReaderTopBar(
                                title = fileName,
                                subtitle = sheetCountText,
                                onBackClick = ::handleBack,
                                isFavourite = isFavourite,
                                onToggleFavourite = onToggleFavourite,
                                hasUnsavedChanges = hasUnsavedChanges,
                                windowInsets = WindowInsets(0, 0, 0, 0),
                                overflowMenuItems = { dismiss ->
                                    DropdownMenuItem(
                                        text = { Text("Find in sheet") },
                                        leadingIcon = { Icon(Icons.Filled.Search, contentDescription = null) },
                                        onClick = {
                                            dismiss()
                                            findVisible = true
                                            chrome.show()
                                        },
                                    )
                                    DropdownMenuItem(
                                        text = { Text("Reset zoom (100%)") },
                                        leadingIcon = { Icon(Icons.Filled.CenterFocusStrong, contentDescription = null) },
                                        onClick = {
                                            dismiss()
                                            viewportState.zoom = 1f
                                        },
                                    )
                                    DropdownMenuItem(
                                        text = { Text("Dark grid in dark mode") },
                                        leadingIcon = { Icon(Icons.Filled.Contrast, contentDescription = null) },
                                        trailingIcon = if (settings.xlsxDarkGrid) {
                                            { Icon(Icons.Filled.Check, contentDescription = null) }
                                        } else {
                                            null
                                        },
                                        onClick = {
                                            dismiss()
                                            settingsViewModel.setXlsxDarkGrid(!settings.xlsxDarkGrid)
                                        },
                                    )
                                    DropdownMenuItem(
                                        text = { Text("Export sheet as CSV") },
                                        onClick = {
                                            dismiss()
                                            val tabName = editor?.allSheets?.getOrNull(activeSheetIndex)?.name ?: "sheet"
                                            exportCsvLauncher.launch("${fileName.substringBeforeLast('.')}_$tabName.csv")
                                        },
                                    )
                                    DropdownMenuItem(
                                        text = { Text("Share") },
                                        leadingIcon = { Icon(Icons.Filled.Share, contentDescription = null) },
                                        onClick = {
                                            dismiss()
                                            DocumentIo.shareDocument(context, uri, DocType.XLSX.mime, fileName)
                                        },
                                    )
                                    DropdownMenuItem(
                                        text = { Text("Open with another app") },
                                        leadingIcon = { Icon(Icons.AutoMirrored.Filled.OpenInNew, contentDescription = null) },
                                        onClick = {
                                            dismiss()
                                            DocumentIo.openWithExternalApp(context, uri, DocType.XLSX.mime)
                                        },
                                    )
                                },
                            )
                            if (activeSheet != null) {
                                SheetCellPreviewBar(
                                    cellRef = viewportState.activeCell,
                                    selectionRange = viewportState.selection,
                                    displayContent = selectedPreview.first,
                                    isFormula = selectedPreview.second,
                                )
                            }
                        }
                    }
                }
                FindInFileBar(
                    visible = findVisible,
                    query = findQuery,
                    onQueryChange = { findQuery = it },
                    currentMatchIndex = if (findMatches.isEmpty()) -1 else findIndex,
                    totalMatches = findMatches.size,
                    caseSensitive = findCaseSensitive,
                    onToggleCaseSensitive = { findCaseSensitive = !findCaseSensitive },
                    onPrevMatch = {
                        if (findMatches.isNotEmpty()) {
                            findIndex = (findIndex - 1 + findMatches.size) % findMatches.size
                            val target = findMatches[findIndex]
                            viewportState.scrollToCell(target.row, target.col)
                        }
                    },
                    onNextMatch = {
                        if (findMatches.isNotEmpty()) {
                            findIndex = (findIndex + 1) % findMatches.size
                            val target = findMatches[findIndex]
                            viewportState.scrollToCell(target.row, target.col)
                        }
                    },
                    onClose = {
                        findVisible = false
                        findQuery = ""
                    },
                    allowReplace = isEditing,
                    replaceQuery = replaceQuery,
                    onReplaceQueryChange = { replaceQuery = it },
                    onReplaceCurrent = {
                        val s = activeSheet ?: return@FindInFileBar
                        val ed = editor ?: return@FindInFileBar
                        val wb = workbook ?: return@FindInFileBar
                        val target = findMatches.getOrNull(findIndex) ?: return@FindInFileBar
                        val cell = ed.effectiveCell(s, activeSheetIndex, target.row, target.col) ?: return@FindInFileBar
                        if (cell.formula != null) {
                            Toast.makeText(context, "Can't text-replace inside a formula cell", Toast.LENGTH_SHORT).show()
                            return@FindInFileBar
                        }
                        val curText = when (cell.type) {
                            XlsxCellType.SHARED_STRING -> wb.sharedStrings.get(cell.sharedStringIndex)
                            XlsxCellType.LOCAL_STRING -> cell.textValue ?: return@FindInFileBar
                            else -> return@FindInFileBar
                        }
                        ed.setCellInput(
                            activeSheetIndex,
                            s,
                            target.row,
                            target.col,
                            "'" + curText.replace(findQuery, replaceQuery, ignoreCase = !findCaseSensitive),
                        )
                    },
                    onReplaceAll = {
                        val s = activeSheet ?: return@FindInFileBar
                        val ed = editor ?: return@FindInFileBar
                        val count = ed.replaceAll(activeSheetIndex, s, findQuery, replaceQuery, findCaseSensitive)
                        Toast.makeText(context, "Replaced $count cell(s)", Toast.LENGTH_SHORT).show()
                    },
                )
            }
        },
        bottomBar = {
            if (workbook != null && !isLoading && errorMessage == null) {
                Column(modifier = Modifier.imePadding()) {
                    if (isEditing && editor != null && activeSheet != null) {
                        SheetsFormatChrome(
                            activeStyle = activeStyle,
                            isMerged = isSelectionMerged,
                            drawerOpen = formatPanelOpen,
                            onToggleDrawer = { formatPanelOpen = !formatPanelOpen },
                            onToggleBold = { editor?.applyStyle(activeSheetIndex, activeSheet!!, viewportState.selection) { it.copy(bold = !it.bold) } },
                            onToggleItalic = { editor?.applyStyle(activeSheetIndex, activeSheet!!, viewportState.selection) { it.copy(italic = !it.italic) } },
                            onToggleUnderline = { editor?.applyStyle(activeSheetIndex, activeSheet!!, viewportState.selection) { it.copy(underline = !it.underline) } },
                            onToggleWrap = { editor?.applyStyle(activeSheetIndex, activeSheet!!, viewportState.selection) { it.copy(wrapText = !it.wrapText) } },
                            onToggleMerge = { editor?.toggleMerge(activeSheetIndex, activeSheet!!, viewportState.selection) },
                            onSetHAlign = { align -> editor?.applyStyle(activeSheetIndex, activeSheet!!, viewportState.selection) { it.copy(hAlign = align) } },
                            onSetTextColor = { argb ->
                                editor?.applyStyle(activeSheetIndex, activeSheet!!, viewportState.selection) {
                                    if (argb == null) it.copy(hasExplicitFontColor = false, fontColorArgb = 0xFF000000.toInt())
                                    else it.copy(hasExplicitFontColor = true, fontColorArgb = argb)
                                }
                            },
                            onSetFillColor = { argb ->
                                editor?.applyStyle(activeSheetIndex, activeSheet!!, viewportState.selection) {
                                    it.copy(fillColorArgb = argb)
                                }
                            },
                            onSetBorderPreset = ::applyBorderPreset,
                            onSetNumberFormat = { fmtId, code ->
                                editor?.applyStyle(activeSheetIndex, activeSheet!!, viewportState.selection) {
                                    it.copy(numFmtId = fmtId, formatCode = code)
                                }
                            },
                            onSetFontSize = { sz ->
                                editor?.applyStyle(activeSheetIndex, activeSheet!!, viewportState.selection) {
                                    it.copy(fontSizePt = sz)
                                }
                            },
                        )
                        SheetsFormulaEditorBar(
                            cellRef = viewportState.activeCell,
                            text = fxDraft,
                            isFocused = fxDirty || imeVisible,
                            focusRequester = fxFocusRequester,
                            onTextChange = {
                                fxDraft = it
                                fxDirty = true
                            },
                            onCommit = ::commitFxEdit,
                            onCancel = ::cancelFxEdit,
                        )
                    }
                    // Hide sheet tabs while the software keyboard is open (matching Google Sheets)
                    val tabs = editor?.allSheets ?: workbook!!.sheets
                    if (!imeVisible && tabs.isNotEmpty()) {
                        SheetTabsBar(
                            sheets = tabs,
                            selectedIndex = activeSheetIndex,
                            onSelectSheet = ::selectSheet,
                            onAddSheetClick = { showAddSheetDialog = true },
                        )
                    }
                }
            }
        },
        floatingActionButton = {
            AnimatedVisibility(
                visible = !isEditing && chrome.visible && activeSheet != null && errorMessage == null,
                enter = scaleIn() + fadeIn(),
                exit = scaleOut() + fadeOut(),
            ) {
                FloatingActionButton(
                    onClick = { isEditing = true },
                    shape = RoundedCornerShape(16.dp),
                    containerColor = MaterialTheme.colorScheme.primaryContainer,
                    contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                ) {
                    Icon(Icons.Filled.Edit, contentDescription = "Edit spreadsheet")
                }
            }
        },
    ) { innerPadding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding),
        ) {
            when {
                isLoading -> ReaderLoadingBox("Opening spreadsheet...")
                errorMessage != null && isUnsupportedFile -> {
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
                                Text(
                                    text = "Unsupported Excel file",
                                    style = MaterialTheme.typography.titleMedium,
                                    fontWeight = FontWeight.SemiBold,
                                )
                                Text(
                                    text = errorMessage.orEmpty(),
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                                Spacer(Modifier.height(4.dp))
                                FilledTonalButton(
                                    onClick = {
                                        DocumentIo.openWithExternalApp(context, uri, DocType.XLSX.mime)
                                    },
                                ) {
                                    Text("Open with another app")
                                }
                            }
                        }
                    }
                }
                errorMessage != null -> ReaderErrorBox(
                    message = errorMessage.orEmpty(),
                    onRetry = { retryKey++ },
                )
                isSheetLoading -> ReaderLoadingBox("Loading sheet...")
                workbook != null && activeSheet != null -> {
                    SheetGrid(
                        workbook = workbook!!,
                        sheet = activeSheet!!,
                        numberFormat = numberFormat,
                        viewportState = viewportState,
                        darkGrid = darkGrid,
                        editor = editor,
                        sheetIndex = activeSheetIndex,
                        editRevision = editRevision,
                        onVerticalScroll = { dy, atTop ->
                            if (!findVisible && !isEditing) chrome.onScroll(dy, atTop)
                        },
                        onCellDoubleTap = { cell ->
                            if (fxDirty) commitFxEdit()
                            isEditing = true
                            viewportState.selectCell(cell.row, cell.col)
                            fxDraft = editor?.editableText(activeSheet!!, activeSheetIndex, cell.row, cell.col).orEmpty()
                            scope.launch {
                                kotlinx.coroutines.delay(80)
                                runCatching { fxFocusRequester.requestFocus() }
                            }
                        },
                        onCellLongPress = { cell ->
                            val key = packCellKey(cell.row, cell.col)
                            val s = activeSheet
                            if (isEditing || (s != null && (s.comments.containsKey(key) || s.hyperlinks.containsKey(key)))) {
                                contextMenuCell = cell
                            }
                        },
                    )
                    selectionStats?.let { stats ->
                        SelectionStatsStrip(
                            stats = stats,
                            modifier = Modifier
                                .align(Alignment.BottomCenter)
                                .padding(bottom = 12.dp),
                        )
                    }
                }
            }
        }
    }

    contextMenuCell?.let { cell ->
        val s = activeSheet
        val ed = editor
        if (s != null && ed != null) {
            val cellKey = packCellKey(cell.row, cell.col)
            val commentText = s.comments[cellKey]
            val hyperlinkUrl = s.hyperlinks[cellKey]
            SheetsCellActionsDialog(
                cellLabel = viewportState.selection.toA1(),
                canPaste = ed.clipboard != null,
                commentText = commentText,
                hyperlinkUrl = hyperlinkUrl,
                onOpenHyperlink = { link ->
                    if (link.startsWith("#")) {
                        val targetRef = link.removePrefix("#").substringAfterLast('!')
                        CellRef.parse(targetRef)?.let { viewportState.scrollToCell(it.row, it.col) }
                    } else {
                        context.openUrl(link)
                    }
                },
                onDismiss = { contextMenuCell = null },
                onCut = { ed.copy(activeSheetIndex, s, viewportState.selection, isCut = true) },
                onCopy = { ed.copy(activeSheetIndex, s, viewportState.selection, isCut = false) },
                onPaste = { ed.paste(activeSheetIndex, s, cell) },
                onPasteValues = { ed.paste(activeSheetIndex, s, cell, valuesOnly = true) },
                onPasteFormat = { ed.paste(activeSheetIndex, s, cell, formatOnly = true) },
                onClear = { ed.clearRange(activeSheetIndex, s, viewportState.selection) },
                onSortAsc = { ed.sortByColumn(activeSheetIndex, s, viewportState.selection, cell.col, ascending = true) },
                onSortDesc = { ed.sortByColumn(activeSheetIndex, s, viewportState.selection, cell.col, ascending = false) },
                onFreezeHere = { ed.setFrozen(activeSheetIndex, cell.row, cell.col) },
            )
        }
    }

    if (showAddSheetDialog && editor != null) {
        val nextNum = editor!!.allSheets.size + 1
        AddSheetDialog(
            defaultName = "Sheet$nextNum",
            onDismiss = { showAddSheetDialog = false },
            onConfirm = { newName ->
                if (fxDirty) commitFxEdit()
                val (newIdx, newSheet) = editor!!.addSheet(newName)
                activeSheetIndex = newIdx
                activeSheet = newSheet
                viewportState.reset()
                isEditing = true
            },
        )
    }

    if (showUnsavedDialog) {
        UnsavedChangesDialog(
            fileName = fileName,
            onSave = {
                showUnsavedDialog = false
                performSave(onSuccess = onBackClick)
            },
            onDiscard = {
                showUnsavedDialog = false
                onBackClick()
            },
            onDismiss = { showUnsavedDialog = false },
        )
    }
}
