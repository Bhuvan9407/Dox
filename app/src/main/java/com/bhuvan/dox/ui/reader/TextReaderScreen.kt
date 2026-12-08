@file:OptIn(ExperimentalMaterial3Api::class, ExperimentalMaterial3ExpressiveApi::class)

package com.bhuvan.dox.ui.reader

import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Redo
import androidx.compose.material.icons.automirrored.filled.Undo
import androidx.compose.material.icons.automirrored.filled.WrapText
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.FormatListNumbered
import androidx.compose.material.icons.filled.FormatSize
import androidx.compose.material.icons.filled.SaveAs
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.bhuvan.dox.ui.settings.SettingsViewModel
import com.bhuvan.dox.ui.theme.surfaceRowColor
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

private data class TextMatch(val start: Int, val endExclusive: Int)

private class TextUndoStack {
    private val undoStack = ArrayDeque<String>()
    private val redoStack = ArrayDeque<String>()

    val canUndo: Boolean get() = undoStack.isNotEmpty()
    val canRedo: Boolean get() = redoStack.isNotEmpty()

    fun push(previous: String) {
        if (undoStack.lastOrNull() == previous) return
        undoStack.addLast(previous)
        if (undoStack.size > MAX_HISTORY) undoStack.removeFirst()
        redoStack.clear()
    }

    fun undo(current: String): String? {
        if (undoStack.isEmpty()) return null
        val prev = undoStack.removeLast()
        redoStack.addLast(current)
        return prev
    }

    fun redo(current: String): String? {
        if (redoStack.isEmpty()) return null
        val next = redoStack.removeLast()
        undoStack.addLast(current)
        return next
    }

    fun clear() {
        undoStack.clear()
        redoStack.clear()
    }

    private companion object {
        const val MAX_HISTORY = 100
    }
}

@Composable
fun TextReaderScreen(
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
    val scope = rememberCoroutineScope()
    val uri = remember(uriString) { Uri.parse(uriString) }
    val settings by settingsViewModel.settings.collectAsStateWithLifecycle()

    // Keep screen on if enabled in General settings
    DisposableEffect(view, settings.keepScreenOn) {
        val prev = view.keepScreenOn
        if (settings.keepScreenOn) view.keepScreenOn = true
        onDispose { view.keepScreenOn = prev }
    }

    var isLoading by remember { mutableStateOf(true) }
    var loadError by remember { mutableStateOf<String?>(null) }
    var reloadKey by remember { mutableIntStateOf(0) }

    var savedText by remember { mutableStateOf("") }
    var fieldValue by remember { mutableStateOf(TextFieldValue("")) }
    var isEditing by remember { mutableStateOf(initialWriteMode) }
    var appliedDefaultEditMode by remember { mutableStateOf(false) }
    LaunchedEffect(settings.openInEditMode) {
        if (!appliedDefaultEditMode && !initialWriteMode && settings.openInEditMode) {
            isEditing = true
            appliedDefaultEditMode = true
        }
    }

    var isSaving by remember { mutableStateOf(false) }
    var showUnsavedDialog by remember { mutableStateOf(false) }

    val undoStack = remember { TextUndoStack() }
    var undoVersion by remember { mutableIntStateOf(0) }

    // Reading & display options synced with Settings
    val fontSizeSp = settings.textFontSizeSp
    val useMonospace = settings.textMonospace
    val showLineNumbers = settings.textLineNumbers
    val wordWrap = settings.textWordWrap
    var showDisplaySheet by remember { mutableStateOf(false) }

    // Find & Replace state
    var findVisible by remember { mutableStateOf(false) }
    var findQuery by remember { mutableStateOf("") }
    var replaceQuery by remember { mutableStateOf("") }
    var caseSensitive by remember { mutableStateOf(false) }
    var currentMatchIndex by remember { mutableIntStateOf(0) }

    val scrollState = rememberScrollState()
    var textLayoutResult by remember { mutableStateOf<TextLayoutResult?>(null) }

    val currentText = fieldValue.text
    val hasUnsavedChanges = currentText != savedText

    // Compute search matches whenever text/query/case sensitivity changes
    val matches = remember(currentText, findQuery, caseSensitive) {
        findAllMatches(currentText, findQuery, caseSensitive)
    }
    LaunchedEffect(matches.size) {
        currentMatchIndex = if (matches.isEmpty()) 0 else currentMatchIndex.coerceIn(0, matches.lastIndex)
    }

    // Load file contents
    LaunchedEffect(uriString, reloadKey) {
        isLoading = true
        loadError = null
        DocumentIo.readText(context, uri)
            .onSuccess { loaded ->
                savedText = loaded
                fieldValue = TextFieldValue(loaded)
                undoStack.clear()
                undoVersion++
                isLoading = false
            }
            .onFailure { err ->
                loadError = err.message ?: "Unable to read text file."
                isLoading = false
            }
    }

    fun toast(msg: String) = Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()

    fun performSave(silent: Boolean = false, onSuccess: () -> Unit = {}) {
        if (isSaving) return
        scope.launch {
            isSaving = true
            val snapshot = fieldValue.text
            DocumentIo.writeText(context, uri, snapshot)
                .onSuccess {
                    savedText = snapshot
                    onSavedMetadataRefresh()
                    if (!silent) toast("Saved")
                    onSuccess()
                }
                .onFailure { err ->
                    toast(err.message ?: "Save failed. File may be read-only.")
                }
            isSaving = false
        }
    }

    // Auto-save debounced when enabled in General settings
    LaunchedEffect(currentText, savedText, settings.autoSave, isLoading) {
        if (!isLoading && settings.autoSave && currentText != savedText) {
            delay(1_200L)
            if (fieldValue.text != savedText) {
                performSave(silent = true)
            }
        }
    }

    val saveAsLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("text/plain"),
    ) { destUri ->
        if (destUri != null) {
            scope.launch {
                DocumentIo.writeText(context, destUri, fieldValue.text)
                    .onSuccess { toast("Saved a copy") }
                    .onFailure { toast(it.message ?: "Couldn't save copy") }
            }
        }
    }

    fun handleBack() {
        if (findVisible) {
            findVisible = false
            return
        }
        if (hasUnsavedChanges) {
            if (settings.autoSave) {
                performSave(silent = true, onSuccess = onBackClick)
            } else {
                showUnsavedDialog = true
            }
        } else {
            onBackClick()
        }
    }

    BackHandler(enabled = findVisible || hasUnsavedChanges) { handleBack() }

    fun scrollToMatch(index: Int) {
        val match = matches.getOrNull(index) ?: return
        val layout = textLayoutResult ?: return
        if (match.start <= layout.layoutInput.text.length) {
            val rect = layout.getBoundingBox(
                match.start.coerceAtMost((layout.layoutInput.text.length - 1).coerceAtLeast(0)),
            )
            scope.launch {
                scrollState.animateScrollTo((rect.top - 140f).roundToInt().coerceAtLeast(0))
            }
        }
        if (isEditing) {
            fieldValue = fieldValue.copy(selection = TextRange(match.start, match.endExclusive))
        }
    }

    fun stepMatch(delta: Int) {
        if (matches.isEmpty()) return
        val next = (currentMatchIndex + delta + matches.size) % matches.size
        currentMatchIndex = next
        scrollToMatch(next)
    }

    val logicalLineStarts = remember(currentText) { computeLogicalLineStarts(currentText) }
    val lineCount = logicalLineStarts.size
    val wordCount = remember(currentText) {
        currentText.trim().takeIf { it.isNotEmpty() }?.split(Regex("\\s+"))?.size ?: 0
    }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.surface,
        topBar = {
            ReaderTopBar(
                title = fileName,
                subtitle = when {
                    isSaving -> "Saving... · $lineCount lines · $wordCount words"
                    hasUnsavedChanges -> "Unsaved · $lineCount lines · $wordCount words"
                    isEditing -> "Editing · $lineCount lines · $wordCount words"
                    else -> "$lineCount lines · $wordCount words"
                },
                onBackClick = ::handleBack,
                isFavourite = isFavourite,
                onToggleFavourite = onToggleFavourite,
                isEditing = isEditing,
                canEdit = !isLoading && loadError == null,
                onToggleEdit = { isEditing = !isEditing },
                hasUnsavedChanges = hasUnsavedChanges,
                isSaving = isSaving,
                onSaveClick = { performSave() },
                overflowMenuItems = { dismiss ->
                    DropdownMenuItem(
                        leadingIcon = { Icon(Icons.Filled.Search, contentDescription = null) },
                        text = { Text("Find in file") },
                        onClick = { dismiss(); findVisible = true },
                    )
                    DropdownMenuItem(
                        leadingIcon = { Icon(Icons.AutoMirrored.Filled.WrapText, contentDescription = null) },
                        text = { Text("Word wrap") },
                        trailingIcon = {
                            if (wordWrap) Icon(Icons.Filled.Check, contentDescription = "Enabled")
                        },
                        onClick = {
                            dismiss()
                            settingsViewModel.setTextWordWrap(!wordWrap)
                        },
                    )
                    DropdownMenuItem(
                        leadingIcon = { Icon(Icons.Filled.FormatListNumbered, contentDescription = null) },
                        text = { Text("Line numbers") },
                        trailingIcon = {
                            if (showLineNumbers) Icon(Icons.Filled.Check, contentDescription = "Enabled")
                        },
                        onClick = {
                            dismiss()
                            settingsViewModel.setTextLineNumbers(!showLineNumbers)
                        },
                    )
                    DropdownMenuItem(
                        leadingIcon = { Icon(Icons.Filled.FormatSize, contentDescription = null) },
                        text = { Text("Display options") },
                        onClick = { dismiss(); showDisplaySheet = true },
                    )
                    HorizontalDivider()
                    DropdownMenuItem(
                        leadingIcon = { Icon(Icons.Filled.SaveAs, contentDescription = null) },
                        text = { Text("Save a copy") },
                        onClick = { dismiss(); saveAsLauncher.launch(fileName) },
                    )
                    DropdownMenuItem(
                        leadingIcon = { Icon(Icons.Filled.Share, contentDescription = null) },
                        text = { Text("Share") },
                        onClick = { dismiss(); DocumentIo.shareDocument(context, uri, "text/plain", fileName) },
                    )
                },
            )
        },
        bottomBar = {
            if (!isLoading && loadError == null) {
                TextBottomToolbar(
                    isEditing = isEditing,
                    canUndo = remember(undoVersion, fieldValue.text) { undoStack.canUndo },
                    canRedo = remember(undoVersion, fieldValue.text) { undoStack.canRedo },
                    wordWrap = wordWrap,
                    showLineNumbers = showLineNumbers,
                    fontSizeSp = fontSizeSp,
                    onUndo = {
                        undoStack.undo(fieldValue.text)?.let { prev ->
                            fieldValue = TextFieldValue(prev, TextRange(prev.length))
                            undoVersion++
                        }
                    },
                    onRedo = {
                        undoStack.redo(fieldValue.text)?.let { next ->
                            fieldValue = TextFieldValue(next, TextRange(next.length))
                            undoVersion++
                        }
                    },
                    onToggleWordWrap = { settingsViewModel.setTextWordWrap(!wordWrap) },
                    onToggleLineNumbers = { settingsViewModel.setTextLineNumbers(!showLineNumbers) },
                    onOpenDisplay = { showDisplaySheet = true },
                    modifier = Modifier.imePadding(),
                )
            }
        },
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding),
        ) {
            FindInFileBar(
                visible = findVisible,
                query = findQuery,
                onQueryChange = {
                    findQuery = it
                    currentMatchIndex = 0
                },
                currentMatchIndex = currentMatchIndex,
                totalMatches = matches.size,
                caseSensitive = caseSensitive,
                onToggleCaseSensitive = { caseSensitive = !caseSensitive },
                onPrevMatch = { stepMatch(-1) },
                onNextMatch = { stepMatch(1) },
                onClose = { findVisible = false },
                allowReplace = isEditing,
                replaceQuery = replaceQuery,
                onReplaceQueryChange = { replaceQuery = it },
                onReplaceCurrent = {
                    val m = matches.getOrNull(currentMatchIndex) ?: return@FindInFileBar
                    undoStack.push(fieldValue.text)
                    val replaced = fieldValue.text.replaceRange(m.start, m.endExclusive, replaceQuery)
                    fieldValue = TextFieldValue(
                        replaced,
                        TextRange(m.start + replaceQuery.length),
                    )
                    undoVersion++
                },
                onReplaceAll = {
                    if (matches.isEmpty() || findQuery.isEmpty()) return@FindInFileBar
                    undoStack.push(fieldValue.text)
                    val sb = StringBuilder()
                    var cursor = 0
                    matches.forEach { m ->
                        sb.append(fieldValue.text, cursor, m.start)
                        sb.append(replaceQuery)
                        cursor = m.endExclusive
                    }
                    sb.append(fieldValue.text, cursor, fieldValue.text.length)
                    val updated = sb.toString()
                    fieldValue = TextFieldValue(updated, TextRange(updated.length))
                    undoVersion++
                    toast("Replaced ${matches.size} occurrences")
                },
            )

            when {
                isLoading -> ReaderLoadingBox("Opening $fileName...")
                loadError != null -> ReaderErrorBox(
                    message = loadError!!,
                    onRetry = { reloadKey++ },
                )
                else -> {
                    val fontFamily = if (useMonospace) FontFamily.Monospace else FontFamily.Default
                    val textStyle = MaterialTheme.typography.bodyLarge.copy(
                        fontSize = fontSizeSp.sp,
                        lineHeight = (fontSizeSp * 1.5f).sp,
                        fontFamily = fontFamily,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    TextDocumentBody(
                        fieldValue = fieldValue,
                        onValueChange = { next ->
                            if (next.text != fieldValue.text) {
                                undoStack.push(fieldValue.text)
                                undoVersion++
                            }
                            fieldValue = next
                        },
                        isEditing = isEditing,
                        wordWrap = wordWrap,
                        showLineNumbers = showLineNumbers,
                        logicalLineStarts = logicalLineStarts,
                        textStyle = textStyle,
                        scrollState = scrollState,
                        textLayoutResult = textLayoutResult,
                        matches = if (findVisible) matches else emptyList(),
                        activeMatchIndex = currentMatchIndex,
                        onTextLayout = { textLayoutResult = it },
                    )
                }
            }
        }
    }

    if (showDisplaySheet) {
        ModalBottomSheet(onDismissRequest = { showDisplaySheet = false }) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 24.dp)
                    .padding(bottom = 28.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                Text(
                    "Display options",
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.SemiBold,
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text("Font size ($fontSizeSp sp)", style = MaterialTheme.typography.bodyLarge)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        FilledTonalButton(
                            onClick = { settingsViewModel.setTextFontSizeSp(fontSizeSp - 2) },
                            enabled = fontSizeSp > 12,
                        ) { Text("A-") }
                        FilledTonalButton(
                            onClick = { settingsViewModel.setTextFontSizeSp(fontSizeSp + 2) },
                            enabled = fontSizeSp < 28,
                        ) { Text("A+") }
                    }
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text("Word wrap", style = MaterialTheme.typography.bodyLarge)
                    Switch(
                        checked = wordWrap,
                        onCheckedChange = settingsViewModel::setTextWordWrap,
                    )
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text("Monospace font", style = MaterialTheme.typography.bodyLarge)
                    Switch(
                        checked = useMonospace,
                        onCheckedChange = settingsViewModel::setTextMonospace,
                    )
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text("Show line numbers", style = MaterialTheme.typography.bodyLarge)
                    Switch(
                        checked = showLineNumbers,
                        onCheckedChange = settingsViewModel::setTextLineNumbers,
                    )
                }
            }
        }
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

@Composable
private fun TextDocumentBody(
    fieldValue: TextFieldValue,
    onValueChange: (TextFieldValue) -> Unit,
    isEditing: Boolean,
    wordWrap: Boolean,
    showLineNumbers: Boolean,
    logicalLineStarts: List<Int>,
    textStyle: TextStyle,
    scrollState: ScrollState,
    textLayoutResult: TextLayoutResult?,
    matches: List<TextMatch>,
    activeMatchIndex: Int,
    onTextLayout: (TextLayoutResult) -> Unit,
) {
    val highlightOther = MaterialTheme.colorScheme.secondaryContainer
    val highlightOtherText = MaterialTheme.colorScheme.onSecondaryContainer
    val highlightActive = MaterialTheme.colorScheme.primary
    val highlightActiveText = MaterialTheme.colorScheme.onPrimary
    val hScrollState = rememberScrollState()
    val density = LocalDensity.current

    val highlightedText: AnnotatedString = remember(
        fieldValue.text, matches, activeMatchIndex,
        highlightOther, highlightOtherText, highlightActive, highlightActiveText,
    ) {
        buildAnnotatedString {
            append(fieldValue.text)
            matches.forEachIndexed { idx, match ->
                if (match.start in 0..fieldValue.text.length &&
                    match.endExclusive in match.start..fieldValue.text.length
                ) {
                    val isCurrent = idx == activeMatchIndex
                    addStyle(
                        style = SpanStyle(
                            background = if (isCurrent) highlightActive else highlightOther,
                            color = if (isCurrent) highlightActiveText else highlightOtherText,
                            fontWeight = if (isCurrent) FontWeight.Bold else null,
                        ),
                        start = match.start,
                        end = match.endExclusive,
                    )
                }
            }
        }
    }

    val lineCount = logicalLineStarts.size
    val digits = lineCount.toString().length.coerceAtLeast(2)
    val gutterWidth: Dp = (digits * 11 + 12).dp

    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        val viewportWidth = maxWidth
        val minEditorHeight = (maxHeight - 24.dp).coerceAtLeast(360.dp)
        val editorMinWidth = if (showLineNumbers) {
            (viewportWidth - gutterWidth - 44.dp).coerceAtLeast(120.dp)
        } else {
            viewportWidth
        }

        Row(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(scrollState)
                .padding(vertical = 12.dp)
                .then(if (showLineNumbers) Modifier.padding(start = 16.dp) else Modifier),
        ) {
            if (showLineNumbers) {
                LogicalLineNumberGutter(
                    logicalLineStarts = logicalLineStarts,
                    textLayoutResult = textLayoutResult,
                    textStyle = textStyle,
                    gutterWidth = gutterWidth,
                    showNumbers = isEditing || fieldValue.text.isNotEmpty(),
                )
                VerticalDivider(
                    modifier = Modifier
                        .height(
                            with(density) {
                                (textLayoutResult?.size?.height ?: 0).toDp().coerceAtLeast(minEditorHeight)
                            },
                        )
                        .padding(end = 12.dp),
                    color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f),
                )
            }

            val innerHorizontalPadding = if (showLineNumbers) {
                Modifier.padding(end = 16.dp)
            } else {
                Modifier.padding(horizontal = 16.dp)
            }

            val textAreaModifier = if (wordWrap) {
                Modifier.weight(1f).heightIn(min = minEditorHeight)
            } else {
                Modifier
                    .weight(1f)
                    .heightIn(min = minEditorHeight)
                    .horizontalScroll(hScrollState)
            }

            Box(modifier = textAreaModifier.then(innerHorizontalPadding)) {
                val contentModifier = if (wordWrap) {
                    Modifier.fillMaxWidth().defaultMinSize(minHeight = minEditorHeight)
                } else {
                    Modifier.widthIn(min = editorMinWidth).defaultMinSize(minHeight = minEditorHeight)
                }

                if (isEditing) {
                    BasicTextField(
                        value = fieldValue,
                        onValueChange = onValueChange,
                        textStyle = textStyle,
                        cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                        onTextLayout = onTextLayout,
                        modifier = contentModifier,
                        decorationBox = { inner ->
                            Box {
                                if (fieldValue.text.isEmpty()) {
                                    Text(
                                        text = "Start typing...",
                                        style = textStyle.copy(
                                            color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f),
                                        ),
                                    )
                                }
                                inner()
                            }
                        },
                    )
                } else {
                    SelectionContainer(modifier = contentModifier) {
                        Text(
                            text = if (fieldValue.text.isEmpty()) {
                                AnnotatedString("(Empty text file — tap the Edit icon to write)")
                            } else {
                                highlightedText
                            },
                            style = if (fieldValue.text.isEmpty()) {
                                textStyle.copy(color = MaterialTheme.colorScheme.onSurfaceVariant)
                            } else {
                                textStyle
                            },
                            softWrap = wordWrap,
                            onTextLayout = onTextLayout,
                            modifier = contentModifier,
                        )
                    }
                }
            }
        }
    }
}

/**
 * Renders one line number per logical newline (`\n`) aligned directly to the Y coordinate
 * reported by [TextLayoutResult], so soft-wrapped visual lines never shift or duplicate numbers.
 */
@Composable
private fun LogicalLineNumberGutter(
    logicalLineStarts: List<Int>,
    textLayoutResult: TextLayoutResult?,
    textStyle: TextStyle,
    gutterWidth: Dp,
    showNumbers: Boolean,
) {
    val density = LocalDensity.current
    val gutterStyle = textStyle.copy(
        fontFamily = FontFamily.Monospace,
        color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.65f),
        textAlign = TextAlign.End,
    )
    val layout = textLayoutResult
    val totalHeightDp = if (layout != null) {
        with(density) { layout.size.height.toDp() }
    } else {
        36.dp
    }

    Box(
        modifier = Modifier
            .width(gutterWidth)
            .heightIn(min = totalHeightDp)
            .padding(end = 12.dp),
    ) {
        if (showNumbers && layout != null) {
            val maxOffset = layout.layoutInput.text.length
            logicalLineStarts.forEachIndexed { index, startOffset ->
                val safeOffset = startOffset.coerceIn(0, maxOffset)
                val visualLine = layout.getLineForOffset(safeOffset)
                val topPx = layout.getLineTop(visualLine).roundToInt()
                Text(
                    text = (index + 1).toString(),
                    style = gutterStyle,
                    softWrap = false,
                    modifier = Modifier
                        .fillMaxWidth()
                        .offset { IntOffset(0, topPx) },
                )
            }
        } else if (showNumbers) {
            Text(
                text = "1",
                style = gutterStyle,
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
}

@Composable
private fun TextBottomToolbar(
    isEditing: Boolean,
    canUndo: Boolean,
    canRedo: Boolean,
    wordWrap: Boolean,
    showLineNumbers: Boolean,
    fontSizeSp: Int,
    onUndo: () -> Unit,
    onRedo: () -> Unit,
    onToggleWordWrap: () -> Unit,
    onToggleLineNumbers: () -> Unit,
    onOpenDisplay: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier = modifier
            .fillMaxWidth()
            .navigationBarsPadding()
            .padding(horizontal = 16.dp, vertical = 10.dp),
        contentAlignment = Alignment.Center,
    ) {
        Surface(
            shape = CircleShape,
            color = MaterialTheme.colorScheme.surfaceRowColor(),
            tonalElevation = 4.dp,
            shadowElevation = 2.dp,
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                if (isEditing) {
                    IconButton(onClick = onUndo, enabled = canUndo) {
                        Icon(Icons.AutoMirrored.Filled.Undo, contentDescription = "Undo")
                    }
                    IconButton(onClick = onRedo, enabled = canRedo) {
                        Icon(Icons.AutoMirrored.Filled.Redo, contentDescription = "Redo")
                    }
                    VerticalDivider(
                        modifier = Modifier
                            .height(22.dp)
                            .padding(horizontal = 4.dp),
                        color = MaterialTheme.colorScheme.outlineVariant,
                    )
                }
                IconToggleButton(checked = wordWrap, onCheckedChange = { onToggleWordWrap() }) {
                    Icon(Icons.AutoMirrored.Filled.WrapText, contentDescription = "Word wrap")
                }
                IconToggleButton(checked = showLineNumbers, onCheckedChange = { onToggleLineNumbers() }) {
                    Icon(Icons.Filled.FormatListNumbered, contentDescription = "Line numbers")
                }
                FilledTonalButton(
                    onClick = onOpenDisplay,
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 0.dp),
                    modifier = Modifier.height(36.dp),
                ) {
                    Text("${fontSizeSp}sp", style = MaterialTheme.typography.labelLarge)
                }
            }
        }
    }
}

private fun computeLogicalLineStarts(text: String): List<Int> {
    val starts = mutableListOf(0)
    for (i in text.indices) {
        if (text[i] == '\n') starts += (i + 1)
    }
    return starts
}

private fun findAllMatches(
    text: String,
    query: String,
    caseSensitive: Boolean,
): List<TextMatch> {
    if (query.isEmpty() || text.isEmpty()) return emptyList()
    val result = mutableListOf<TextMatch>()
    var index = 0
    while (index <= text.length - query.length) {
        val found = text.indexOf(query, startIndex = index, ignoreCase = !caseSensitive)
        if (found < 0) break
        result += TextMatch(found, found + query.length)
        index = found + query.length.coerceAtLeast(1)
    }
    return result
}
