@file:OptIn(ExperimentalMaterial3Api::class, ExperimentalMaterial3ExpressiveApi::class)

package com.bhuvan.dox.ui.reader

import android.graphics.Bitmap
import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.AnimationState
import androidx.compose.animation.core.animateDecay
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.rememberSplineBasedDecay
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.MergeType
import androidx.compose.material.icons.automirrored.filled.NoteAdd
import androidx.compose.material.icons.automirrored.filled.Redo
import androidx.compose.material.icons.automirrored.filled.RotateRight
import androidx.compose.material.icons.automirrored.filled.TextSnippet
import androidx.compose.material.icons.automirrored.filled.Undo
import androidx.compose.material.icons.filled.ArrowDownward
import androidx.compose.material.icons.filled.ArrowUpward
import androidx.compose.material.icons.filled.AutoFixHigh
import androidx.compose.material.icons.filled.BorderColor
import androidx.compose.material.icons.filled.Contrast
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Draw
import androidx.compose.material.icons.filled.Layers
import androidx.compose.material.icons.filled.PanTool
import androidx.compose.material.icons.filled.SaveAs
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.TextFields
import androidx.compose.material.icons.filled.UnfoldMore
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.bhuvan.dox.ui.settings.SettingsViewModel
import com.bhuvan.dox.ui.theme.surfaceRowColor
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.roundToInt

private sealed interface PendingTextDialog {
    data class AddNew(val pageIndex: Int, val normX: Float, val normY: Float) : PendingTextDialog
    data class EditExisting(val block: PdfTextBlock, val existingEdit: PdfAnnotation.TextEdit?) : PendingTextDialog
}

private val INK_COLORS = listOf(
    Color(0xFF1A1C1E),
    Color(0xFF3B5BA9),
    Color(0xFFC62828),
    Color(0xFF2E7D32),
    Color(0xFF6A1B9A),
)

private val HIGHLIGHT_COLORS = listOf(
    Color(0xFFFFEB3B),
    Color(0xFF80DEEA),
    Color(0xFFA5D6A7),
    Color(0xFFF48FB1),
)

private val INVERT_MATRIX = ColorMatrix(
    floatArrayOf(
        -1f, 0f, 0f, 0f, 255f,
        0f, -1f, 0f, 0f, 255f,
        0f, 0f, -1f, 0f, 255f,
        0f, 0f, 0f, 1f, 0f,
    ),
)

@Composable
fun PdfReaderScreen(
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
    val engine = remember(uriString) { PdfDocumentEngine(context) }
    val settings by settingsViewModel.settings.collectAsStateWithLifecycle()

    // Keep screen on if enabled in General settings
    DisposableEffect(view, settings.keepScreenOn) {
        val prev = view.keepScreenOn
        if (settings.keepScreenOn) view.keepScreenOn = true
        onDispose { view.keepScreenOn = prev }
    }

    DisposableEffect(engine) {
        onDispose { engine.close() }
    }

    var isLoading by remember { mutableStateOf(true) }
    var loadError by remember { mutableStateOf<String?>(null) }
    var reloadKey by remember { mutableIntStateOf(0) }

    var pages by remember { mutableStateOf<List<PdfPageMeta>>(emptyList()) }
    var textIndex by remember { mutableStateOf<List<PdfPageTextIndex>>(emptyList()) }
    var isIndexingText by remember { mutableStateOf(false) }

    // Viewing & zoom state
    val listState = rememberLazyListState()
    val density = LocalDensity.current
    var zoomScale by remember { mutableFloatStateOf(1f) }
    var panX by remember { mutableFloatStateOf(0f) }
    var isPinching by remember { mutableStateOf(false) }
    val decaySpec = rememberSplineBasedDecay<Float>()
    var horizontalFlingJob by remember { mutableStateOf<Job?>(null) }
    var invertPages by remember(settings.pdfDarkPageView) { mutableStateOf(settings.pdfDarkPageView) }

    // Editing state
    var isEditing by remember { mutableStateOf(initialWriteMode) }
    var appliedDefaultEditMode by remember { mutableStateOf(false) }
    LaunchedEffect(settings.openInEditMode) {
        if (!appliedDefaultEditMode && !initialWriteMode && settings.openInEditMode) {
            isEditing = true
            appliedDefaultEditMode = true
        }
    }

    var activeTool by remember {
        mutableStateOf(if (initialWriteMode) PdfEditTool.DRAW else PdfEditTool.PAN)
    }
    LaunchedEffect(isEditing) {
        if (isEditing && activeTool == PdfEditTool.PAN) {
            activeTool = PdfEditTool.DRAW
        } else if (!isEditing) {
            activeTool = PdfEditTool.PAN
        }
    }

    var selectedInkColor by remember { mutableStateOf(INK_COLORS.first()) }
    var selectedHighlightColor by remember { mutableStateOf(HIGHLIGHT_COLORS.first()) }
    var strokeSizeTier by remember { mutableIntStateOf(1) } // 0 = S, 1 = M, 2 = L

    var annotations by remember { mutableStateOf<List<PdfAnnotation>>(emptyList()) }
    var redoAnnotations by remember { mutableStateOf<List<PdfAnnotation>>(emptyList()) }
    var hasStructuralChanges by remember { mutableStateOf(false) }
    var isSaving by remember { mutableStateOf(false) }
    var isMutatingPages by remember { mutableStateOf(false) }
    var nextAnnotationId by remember { mutableLongStateOf(1L) }

    // Active drag stroke while drawing & pending text modal
    var draftStroke by remember { mutableStateOf<PdfAnnotation.InkStroke?>(null) }
    var pendingTextDialog by remember { mutableStateOf<PendingTextDialog?>(null) }

    // Dialogs & sheets
    var showUnsavedDialog by remember { mutableStateOf(false) }
    var showPageManager by remember { mutableStateOf(false) }
    var showPageTextSheet by remember { mutableStateOf(false) }
    var showJumpToPageDialog by remember { mutableStateOf(false) }

    // Find in file state
    var findVisible by remember { mutableStateOf(false) }
    var findQuery by remember { mutableStateOf("") }
    var caseSensitive by remember { mutableStateOf(false) }
    var currentMatchIndex by remember { mutableIntStateOf(0) }

    val hasUnsavedChanges = annotations.isNotEmpty() || hasStructuralChanges

    // Range of pages currently visible on screen (e.g., 1..1 or 2..3)
    val visiblePageRange by remember {
        derivedStateOf {
            val indices = listState.layoutInfo.visibleItemsInfo
                .map { it.index }
                .filter { it in pages.indices }
            if (indices.isEmpty()) {
                if (pages.isEmpty()) null else 0..0
            } else {
                indices.first()..indices.last()
            }
        }
    }
    val currentVisiblePage = visiblePageRange?.first ?: 0

    val pageRangeShortLabel = remember(visiblePageRange, pages.size) {
        val range = visiblePageRange
        when {
            pages.isEmpty() || range == null -> ""
            range.first == range.last -> "${range.first + 1} / ${pages.size}"
            else -> "${range.first + 1}–${range.last + 1} / ${pages.size}"
        }
    }
    val pageRangeFullLabel = remember(visiblePageRange, pages.size) {
        val range = visiblePageRange
        when {
            pages.isEmpty() || range == null -> ""
            range.first == range.last -> "Page ${range.first + 1} of ${pages.size}"
            else -> "Pages ${range.first + 1}–${range.last + 1} of ${pages.size}"
        }
    }

    val searchMatches = remember(textIndex, findQuery, caseSensitive) {
        searchPdfPages(textIndex, findQuery, caseSensitive)
    }
    LaunchedEffect(searchMatches.size) {
        currentMatchIndex = if (searchMatches.isEmpty()) 0 else currentMatchIndex.coerceIn(0, searchMatches.lastIndex)
    }

    fun refreshTextIndex() {
        scope.launch {
            isIndexingText = true
            textIndex = engine.extractTextIndex()
            isIndexingText = false
        }
    }

    // Open PDF on load / retry
    LaunchedEffect(uriString, reloadKey) {
        isLoading = true
        loadError = null
        annotations = emptyList()
        redoAnnotations = emptyList()
        hasStructuralChanges = false
        engine.open(uri)
            .onSuccess { loadedPages ->
                pages = loadedPages
                isLoading = false
                refreshTextIndex()
            }
            .onFailure { err ->
                loadError = err.message ?: "Unable to open PDF."
                isLoading = false
            }
    }

    fun toast(msg: String) = Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()

    fun performSave(silent: Boolean = false, onSuccess: () -> Unit = {}) {
        if (isSaving) return
        scope.launch {
            isSaving = true
            engine.saveToUri(uri, annotations)
                .onSuccess { refreshedPages ->
                    pages = refreshedPages
                    annotations = emptyList()
                    redoAnnotations = emptyList()
                    hasStructuralChanges = false
                    onSavedMetadataRefresh()
                    refreshTextIndex()
                    if (!silent) toast("PDF saved")
                    onSuccess()
                }
                .onFailure { err ->
                    toast(err.message ?: "Save failed. File may be read-only.")
                }
            isSaving = false
        }
    }

    // Auto-save debounced when enabled in General settings
    LaunchedEffect(annotations, hasStructuralChanges, settings.autoSave) {
        if (settings.autoSave && (annotations.isNotEmpty() || hasStructuralChanges) && draftStroke == null) {
            delay(2_200L)
            if (annotations.isNotEmpty() || hasStructuralChanges) {
                performSave(silent = true)
            }
        }
    }

    val saveAsLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/pdf"),
    ) { destUri ->
        if (destUri != null) {
            scope.launch {
                isSaving = true
                engine.saveToUri(destUri, annotations)
                    .onSuccess { refreshedPages ->
                        pages = refreshedPages
                        annotations = emptyList()
                        redoAnnotations = emptyList()
                        hasStructuralChanges = false
                        refreshTextIndex()
                        toast("Saved a copy")
                    }
                    .onFailure { err ->
                        toast(err.message ?: "Couldn't save copy")
                    }
                isSaving = false
            }
        }
    }

    val mergeLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument(),
    ) { otherUri ->
        if (otherUri != null) {
            scope.launch {
                isMutatingPages = true
                if (annotations.isNotEmpty()) {
                    engine.flattenAnnotations(annotations)
                    annotations = emptyList()
                    redoAnnotations = emptyList()
                }
                engine.mergePdf(otherUri)
                    .onSuccess { updated ->
                        pages = updated
                        hasStructuralChanges = true
                        refreshTextIndex()
                        toast("Merged PDF (${updated.size} pages)")
                    }
                    .onFailure { err ->
                        toast(err.message ?: "Couldn't merge PDF")
                    }
                isMutatingPages = false
            }
        }
    }

    fun stepMatch(delta: Int) {
        if (searchMatches.isEmpty()) return
        val next = (currentMatchIndex + delta + searchMatches.size) % searchMatches.size
        currentMatchIndex = next
        val targetPage = searchMatches[next].pageIndex
        scope.launch { listState.animateScrollToItem(targetPage) }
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

    // Top bar hides while reading down the pages and returns when you scroll back up (like Google Docs)
    val chrome = rememberChromeVisibility()
    val chromeScrollConnection = remember(chrome, listState) {
        chrome.nestedScrollConnection(
            enabled = { !isEditing },
            atTop = { !listState.canScrollBackward },
        )
    }
    val topBarVisible = chrome.visible || findVisible || isLoading || loadError != null || isEditing

    Scaffold(
        modifier = Modifier.nestedScroll(chromeScrollConnection),
        containerColor = MaterialTheme.colorScheme.surfaceContainerLowest,
        topBar = {
            HideOnScrollTopBar(visible = topBarVisible, resizeLayout = true) {
            ReaderTopBar(
                windowInsets = WindowInsets(0, 0, 0, 0),
                title = fileName,
                subtitle = buildString {
                    if (isSaving) append("Saving... · ")
                    else if (hasUnsavedChanges) append("Unsaved · ")
                    append(pageRangeFullLabel)
                    if (isIndexingText && findVisible) append(" · Indexing...")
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
                extraActions = {
                    if (!isLoading && loadError == null) {
                        IconButton(onClick = { showPageManager = true }) {
                            Icon(Icons.Filled.Layers, contentDescription = "Manage pages")
                        }
                    }
                },
                overflowMenuItems = { dismiss ->
                    DropdownMenuItem(
                        leadingIcon = { Icon(Icons.Filled.Search, contentDescription = null) },
                        text = { Text("Find in file") },
                        onClick = { dismiss(); findVisible = !findVisible },
                    )
                    DropdownMenuItem(
                        leadingIcon = { Icon(Icons.Filled.Contrast, contentDescription = null) },
                        text = { Text(if (invertPages) "Light page view" else "Dark page view") },
                        onClick = {
                            dismiss()
                            val next = !invertPages
                            invertPages = next
                            settingsViewModel.setPdfDarkPageView(next)
                        },
                    )
                    DropdownMenuItem(
                        leadingIcon = { Icon(Icons.AutoMirrored.Filled.TextSnippet, contentDescription = null) },
                        text = { Text("Extract page text") },
                        onClick = { dismiss(); showPageTextSheet = true },
                    )
                    DropdownMenuItem(
                        leadingIcon = { Icon(Icons.Filled.SaveAs, contentDescription = null) },
                        text = { Text("Save a copy") },
                        onClick = { dismiss(); saveAsLauncher.launch(fileName) },
                    )
                    DropdownMenuItem(
                        leadingIcon = { Icon(Icons.Filled.Share, contentDescription = null) },
                        text = { Text("Share") },
                        onClick = { dismiss(); DocumentIo.shareDocument(context, uri, "application/pdf", fileName) },
                    )
                },
            )
            }
        },
        bottomBar = {
            if (!isLoading && loadError == null && isEditing) {
                PdfEditorToolbar(
                    activeTool = activeTool,
                    onSelectTool = { activeTool = it },
                    selectedColor = if (activeTool == PdfEditTool.HIGHLIGHT) {
                        selectedHighlightColor
                    } else {
                        selectedInkColor
                    },
                    colors = if (activeTool == PdfEditTool.HIGHLIGHT) HIGHLIGHT_COLORS else INK_COLORS,
                    onSelectColor = { c ->
                        if (activeTool == PdfEditTool.HIGHLIGHT) selectedHighlightColor = c
                        else selectedInkColor = c
                    },
                    strokeSizeTier = strokeSizeTier,
                    onCycleStrokeSize = { strokeSizeTier = (strokeSizeTier + 1) % 3 },
                    canUndo = annotations.isNotEmpty(),
                    canRedo = redoAnnotations.isNotEmpty(),
                    onUndo = {
                        if (annotations.isNotEmpty()) {
                            val last = annotations.last()
                            annotations = annotations.dropLast(1)
                            redoAnnotations = redoAnnotations + last
                        }
                    },
                    onRedo = {
                        if (redoAnnotations.isNotEmpty()) {
                            val restored = redoAnnotations.last()
                            redoAnnotations = redoAnnotations.dropLast(1)
                            annotations = annotations + restored
                        }
                    },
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
                    val first = searchPdfPages(textIndex, it, caseSensitive).firstOrNull()
                    if (first != null) {
                        scope.launch { listState.animateScrollToItem(first.pageIndex) }
                    }
                },
                currentMatchIndex = currentMatchIndex,
                totalMatches = searchMatches.size,
                caseSensitive = caseSensitive,
                onToggleCaseSensitive = { caseSensitive = !caseSensitive },
                onPrevMatch = { stepMatch(-1) },
                onNextMatch = { stepMatch(1) },
                onClose = { findVisible = false },
            )

            when {
                isLoading -> ReaderLoadingBox("Rendering $fileName...")
                loadError != null -> ReaderErrorBox(
                    message = loadError!!,
                    onRetry = { reloadKey++ },
                )
                else -> {
                    val scrollEnabled = !isEditing || activeTool == PdfEditTool.PAN
                    val activeMatch = if (findVisible) searchMatches.getOrNull(currentMatchIndex) else null

                    BoxWithConstraints(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxWidth(),
                    ) {
                        val viewportWidth = maxWidth
                        val viewportWidthPx = with(density) { viewportWidth.toPx() }
                        val horizontalPaddingPx = with(density) { 24.dp.toPx() }
                        val spacingPx = with(density) { 12.dp.toPx() }

                        fun computeScrollForAnchor(
                            anchorIdx: Int,
                            anchorFracY: Float,
                            targetScreenY: Float,
                            scale: Float,
                        ): Pair<Int, Int> {
                            if (pages.isEmpty()) return 0 to 0
                            val cardWidthPx = (viewportWidthPx - horizontalPaddingPx).coerceAtLeast(120f) * scale
                            fun pageHeightPx(idx: Int): Float = cardWidthPx / pages[idx].aspectRatio

                            val beforePad = listState.layoutInfo.beforeContentPadding.toFloat()
                            var targetIdx = anchorIdx.coerceIn(0, pages.lastIndex)
                            val desiredTopY = targetScreenY - anchorFracY * pageHeightPx(targetIdx)
                            var scrollOffset = (beforePad - desiredTopY).roundToInt()

                            while (scrollOffset < 0 && targetIdx > 0) {
                                targetIdx--
                                scrollOffset += (pageHeightPx(targetIdx) + spacingPx).roundToInt()
                            }
                            while (targetIdx < pages.lastIndex) {
                                val step = (pageHeightPx(targetIdx) + spacingPx).roundToInt()
                                if (scrollOffset < step) break
                                scrollOffset -= step
                                targetIdx++
                            }
                            return targetIdx to scrollOffset.coerceAtLeast(0)
                        }

                        val contentWidth = viewportWidth * zoomScale
                        val pageCardWidth = ((viewportWidth - 24.dp) * zoomScale).coerceAtLeast(120.dp)
                        val maxPanX = (viewportWidthPx * (zoomScale - 1f)).coerceAtLeast(0f)
                        val clampedPanX = panX.coerceIn(0f, maxPanX)

                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .clipToBounds()
                                .pointerInput(isEditing, activeTool, pages, viewportWidthPx) {
                                    if (!isEditing || activeTool == PdfEditTool.PAN) {
                                        awaitEachGesture {
                                            awaitFirstDown(
                                                requireUnconsumed = false,
                                                pass = PointerEventPass.Initial,
                                            )
                                            var pinchingActive = false
                                            var hadPinch = false
                                            var anchorPageIdx = 0
                                            var anchorLocalFracY = 0f
                                            var anchorContentFracX = 0.5f

                                            do {
                                                val event = awaitPointerEvent(pass = PointerEventPass.Initial)
                                                val pressedCount = event.changes.count { it.pressed }
                                                if (pressedCount >= 2) {
                                                    if (!pinchingActive) {
                                                        horizontalFlingJob?.cancel()
                                                        pinchingActive = true
                                                        hadPinch = true
                                                        isPinching = true
                                                        val centroid = event.calculateCentroid(useCurrent = true)
                                                        val curMaxPan = (viewportWidthPx * (zoomScale - 1f)).coerceAtLeast(0f)
                                                        val curPanX = panX.coerceIn(0f, curMaxPan)
                                                        anchorContentFracX = if (viewportWidthPx > 0f) {
                                                            ((curPanX + centroid.x) / (viewportWidthPx * zoomScale)).coerceIn(0f, 1f)
                                                        } else {
                                                            0.5f
                                                        }
                                                        val layoutInfo = listState.layoutInfo
                                                        val viewStart = layoutInfo.viewportStartOffset.toFloat()
                                                        val hit = layoutInfo.visibleItemsInfo.firstOrNull { item ->
                                                            val top = item.offset - viewStart
                                                            centroid.y in top..(top + item.size)
                                                        } ?: layoutInfo.visibleItemsInfo.firstOrNull()
                                                        anchorPageIdx = hit?.index ?: 0
                                                        anchorLocalFracY = if (hit != null && hit.size > 0) {
                                                            val top = hit.offset - viewStart
                                                            ((centroid.y - top) / hit.size.toFloat()).coerceIn(-0.5f, 1.5f)
                                                        } else {
                                                            0f
                                                        }
                                                    } else {
                                                        val zoomDelta = event.calculateZoom()
                                                        val panDelta = event.calculatePan()
                                                        val centroid = event.calculateCentroid(useCurrent = true)
                                                        if (zoomDelta != 1f || panDelta != Offset.Zero) {
                                                            val nextScale = (zoomScale * zoomDelta).coerceIn(1f, 4f)
                                                            zoomScale = nextScale

                                                            val newContentW = (viewportWidthPx * nextScale).coerceAtLeast(1f)
                                                            val newMaxPanX = (newContentW - viewportWidthPx).coerceAtLeast(0f)
                                                            val nextPanX = (anchorContentFracX * newContentW - centroid.x)
                                                                .coerceIn(0f, newMaxPanX)
                                                            panX = nextPanX
                                                            anchorContentFracX = ((nextPanX + centroid.x) / newContentW).coerceIn(0f, 1f)

                                                            val (targetIdx, targetOffset) = computeScrollForAnchor(
                                                                anchorIdx = anchorPageIdx,
                                                                anchorFracY = anchorLocalFracY,
                                                                targetScreenY = centroid.y,
                                                                scale = nextScale,
                                                            )
                                                            listState.requestScrollToItem(targetIdx, targetOffset)
                                                        }
                                                    }
                                                    event.changes.forEach {
                                                        if (it.positionChanged()) it.consume()
                                                    }
                                                } else {
                                                    pinchingActive = false
                                                }
                                            } while (event.changes.any { it.pressed })

                                            if (hadPinch) {
                                                isPinching = false
                                            }
                                        }
                                    }
                                }
                                .draggable(
                                    orientation = Orientation.Horizontal,
                                    enabled = scrollEnabled && !isPinching && zoomScale > 1.01f,
                                    onDragStarted = { horizontalFlingJob?.cancel() },
                                    state = rememberDraggableState { delta ->
                                        val curMaxPan = (viewportWidthPx * (zoomScale - 1f)).coerceAtLeast(0f)
                                        panX = (panX - delta).coerceIn(0f, curMaxPan)
                                    },
                                    onDragStopped = { velocity ->
                                        val curMaxPan = (viewportWidthPx * (zoomScale - 1f)).coerceAtLeast(0f)
                                        if (curMaxPan > 0f && abs(velocity) > 50f) {
                                            horizontalFlingJob?.cancel()
                                            horizontalFlingJob = scope.launch {
                                                AnimationState(
                                                    initialValue = panX,
                                                    initialVelocity = -velocity,
                                                ).animateDecay(decaySpec) {
                                                    val next = value.coerceIn(0f, curMaxPan)
                                                    panX = next
                                                    if (next == 0f || next == curMaxPan) {
                                                        cancelAnimation()
                                                    }
                                                }
                                            }
                                        }
                                    },
                                ),
                        ) {
                            LazyColumn(
                                state = listState,
                                userScrollEnabled = scrollEnabled && !isPinching,
                                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 14.dp),
                                verticalArrangement = Arrangement.spacedBy(12.dp),
                                horizontalAlignment = Alignment.CenterHorizontally,
                                modifier = Modifier
                                    .wrapContentWidth(align = Alignment.Start, unbounded = true)
                                    .width(contentWidth)
                                    .fillMaxHeight()
                                    .graphicsLayer { translationX = -clampedPanX },
                            ) {
                                items(
                                    pages,
                                    key = { "${reloadKey}_${it.index}_${it.widthPx}x${it.heightPx}" },
                                ) { page ->
                                    val pageMatches = remember(searchMatches, page.index, findVisible) {
                                        if (!findVisible) emptyList()
                                        else searchMatches.filter { it.pageIndex == page.index }
                                    }
                                    val pageAnnotations = remember(annotations, page.index) {
                                        annotations.filter { it.pageIndex == page.index }
                                    }
                                    val pageBlocks = remember(textIndex, page.index) {
                                        textIndex.getOrNull(page.index)?.textBlocks ?: emptyList()
                                    }
                                    val activeDraft = draftStroke?.takeIf { it.pageIndex == page.index }

                                    PdfPageCard(
                                        page = page,
                                        pageWidth = pageCardWidth,
                                        engine = engine,
                                        zoomScale = zoomScale,
                                        isPinching = isPinching,
                                        invertColors = invertPages,
                                        isEditing = isEditing,
                                        activeTool = activeTool,
                                        textBlocks = pageBlocks,
                                        annotations = pageAnnotations,
                                        draftStroke = activeDraft,
                                        pageMatches = pageMatches,
                                        activeMatch = activeMatch?.takeIf { it.pageIndex == page.index },
                                        onDoubleTapToggleZoom = { tapOffset ->
                                            horizontalFlingJob?.cancel()
                                            val layoutInfo = listState.layoutInfo
                                            val itemInfo = layoutInfo.visibleItemsInfo.firstOrNull { it.index == page.index }
                                            val itemTopInViewport = itemInfo?.let {
                                                it.offset - layoutInfo.viewportStartOffset.toFloat()
                                            } ?: 0f
                                            val curCardW = (viewportWidthPx - horizontalPaddingPx).coerceAtLeast(120f) * zoomScale
                                            val cardLeftInContent = (viewportWidthPx * zoomScale - curCardW) / 2f
                                            val screenX = (cardLeftInContent + tapOffset.x - clampedPanX)
                                                .coerceIn(0f, viewportWidthPx)
                                            val screenY = (itemTopInViewport + tapOffset.y).coerceAtLeast(0f)
                                            val fracY = if (itemInfo != null && itemInfo.size > 0) {
                                                (tapOffset.y / itemInfo.size.toFloat()).coerceIn(0f, 1f)
                                            } else {
                                                0f
                                            }
                                            val targetScale = if (zoomScale > 1.15f) 1f else 2.2f
                                            val anchorXFrac = if (viewportWidthPx > 0f) {
                                                ((clampedPanX + screenX) / (viewportWidthPx * zoomScale)).coerceIn(0f, 1f)
                                            } else {
                                                0.5f
                                            }
                                            zoomScale = targetScale
                                            val newContentW = viewportWidthPx * targetScale
                                            panX = (anchorXFrac * newContentW - screenX)
                                                .coerceIn(0f, (newContentW - viewportWidthPx).coerceAtLeast(0f))
                                            val (targetIdx, targetOffset) = computeScrollForAnchor(
                                                anchorIdx = page.index,
                                                anchorFracY = fracY,
                                                targetScreenY = screenY,
                                                scale = targetScale,
                                            )
                                            scope.launch {
                                                listState.scrollToItem(targetIdx, targetOffset)
                                            }
                                        },
                                        onStartStroke = { pt ->
                                            val widthNorm = when (activeTool) {
                                                PdfEditTool.HIGHLIGHT -> when (strokeSizeTier) {
                                                    0 -> 0.018f
                                                    1 -> 0.030f
                                                    else -> 0.045f
                                                }
                                                else -> when (strokeSizeTier) {
                                                    0 -> 0.0025f
                                                    1 -> 0.0050f
                                                    else -> 0.0090f
                                                }
                                            }
                                            val color = if (activeTool == PdfEditTool.HIGHLIGHT) {
                                                selectedHighlightColor
                                            } else {
                                                selectedInkColor
                                            }
                                            draftStroke = PdfAnnotation.InkStroke(
                                                id = nextAnnotationId++,
                                                pageIndex = page.index,
                                                points = listOf(pt),
                                                colorArgb = color.toArgb(),
                                                widthNorm = widthNorm,
                                                isHighlight = activeTool == PdfEditTool.HIGHLIGHT,
                                            )
                                        },
                                        onAppendStroke = { pt ->
                                            draftStroke = draftStroke?.let { current ->
                                                current.copy(points = current.points + pt)
                                            }
                                        },
                                        onFinishStroke = {
                                            draftStroke?.let { finished ->
                                                if (finished.points.size >= 2) {
                                                    annotations = annotations + finished
                                                    redoAnnotations = emptyList()
                                                }
                                            }
                                            draftStroke = null
                                        },
                                        onTapTextTool = { pt ->
                                            val existingEdit = pageAnnotations
                                                .filterIsInstance<PdfAnnotation.TextEdit>()
                                                .lastOrNull { isPointInRect(pt, it.bounds, margin = 0.015f) }
                                            val hitBlock = pageBlocks.firstOrNull {
                                                isPointInRect(pt, it.bounds, margin = 0.015f)
                                            }
                                            pendingTextDialog = when {
                                                existingEdit != null -> PendingTextDialog.EditExisting(
                                                    block = PdfTextBlock(
                                                        id = existingEdit.id,
                                                        pageIndex = page.index,
                                                        text = existingEdit.newText,
                                                        bounds = existingEdit.bounds,
                                                        fontSizePt = existingEdit.fontSizePt,
                                                    ),
                                                    existingEdit = existingEdit,
                                                )
                                                hitBlock != null -> PendingTextDialog.EditExisting(
                                                    block = hitBlock,
                                                    existingEdit = null,
                                                )
                                                else -> PendingTextDialog.AddNew(
                                                    pageIndex = page.index,
                                                    normX = pt.x,
                                                    normY = pt.y,
                                                )
                                            }
                                        },
                                        onTapErase = { pt ->
                                            val hit = findClosestAnnotation(pageAnnotations, pt)
                                            if (hit != null) {
                                                annotations = annotations.filterNot { it.id == hit.id }
                                                redoAnnotations = emptyList()
                                            }
                                        },
                                    )
                                }
                            }
                        }

                        // Right-edge draggable arrow scroller (when scrolling is active and >1 page)
                        if (pages.size > 1 && scrollEnabled) {
                            PdfArrowScroller(
                                listState = listState,
                                pageCount = pages.size,
                                visiblePageRange = visiblePageRange,
                                spacingPx = spacingPx,
                                modifier = Modifier
                                    .align(Alignment.CenterEnd)
                                    .fillMaxHeight()
                                    .padding(vertical = 24.dp, horizontal = 4.dp),
                            )
                        }

                        // Floating page-range pill when not editing
                        if (!isEditing && pages.isNotEmpty()) {
                            Surface(
                                shape = CircleShape,
                                color = MaterialTheme.colorScheme.surfaceRowColor().copy(alpha = 0.94f),
                                tonalElevation = 4.dp,
                                shadowElevation = 2.dp,
                                modifier = Modifier
                                    .align(Alignment.BottomCenter)
                                    .navigationBarsPadding()
                                    .padding(bottom = 16.dp)
                                    .clip(CircleShape)
                                    .clickable { showJumpToPageDialog = true },
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                ) {
                                    Text(
                                        text = pageRangeShortLabel,
                                        style = MaterialTheme.typography.labelLarge,
                                        fontWeight = FontWeight.SemiBold,
                                    )
                                    if (zoomScale > 1.05f) {
                                        Text(
                                            text = "· ${(zoomScale * 100).roundToInt()}%",
                                            style = MaterialTheme.typography.labelMedium,
                                            color = MaterialTheme.colorScheme.primary,
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    // Add or edit existing PDF text block dialog
    when (val dialog = pendingTextDialog) {
        is PendingTextDialog.AddNew -> {
            PdfTextInputDialog(
                title = "Add text",
                initialText = "",
                confirmLabel = "Place",
                allowEmptyConfirm = false,
                onConfirm = { text ->
                    if (text.isNotBlank()) {
                        val fontSizeNorm = when (strokeSizeTier) {
                            0 -> 0.018f
                            1 -> 0.025f
                            else -> 0.036f
                        }
                        annotations = annotations + PdfAnnotation.TextNote(
                            id = nextAnnotationId++,
                            pageIndex = dialog.pageIndex,
                            x = dialog.normX,
                            y = dialog.normY,
                            text = text.trim(),
                            colorArgb = selectedInkColor.toArgb(),
                            fontSizeNorm = fontSizeNorm,
                        )
                        redoAnnotations = emptyList()
                    }
                    pendingTextDialog = null
                },
                onDismiss = { pendingTextDialog = null },
            )
        }

        is PendingTextDialog.EditExisting -> {
            PdfTextInputDialog(
                title = "Edit PDF text",
                initialText = dialog.block.text,
                confirmLabel = "Apply",
                allowEmptyConfirm = true,
                helperNote = "Leave blank to clear this text block.",
                onConfirm = { updatedText ->
                    val cleaned = updatedText.trim()
                    val existing = dialog.existingEdit
                    val filtered = if (existing != null) {
                        annotations.filterNot { it.id == existing.id }
                    } else {
                        annotations
                    }
                    annotations = filtered + PdfAnnotation.TextEdit(
                        id = existing?.id ?: nextAnnotationId++,
                        pageIndex = dialog.block.pageIndex,
                        bounds = dialog.block.bounds,
                        originalText = existing?.originalText ?: dialog.block.text,
                        newText = cleaned,
                        colorArgb = selectedInkColor.toArgb(),
                        fontSizePt = dialog.block.fontSizePt,
                    )
                    redoAnnotations = emptyList()
                    pendingTextDialog = null
                },
                onDismiss = { pendingTextDialog = null },
            )
        }

        null -> Unit
    }

    // Page manager bottom sheet (Rotate, Reorder, Delete, Add Blank, Merge)
    if (showPageManager) {
        PdfPageManagerSheet(
            pages = pages,
            engine = engine,
            isBusy = isMutatingPages,
            onJumpToPage = { idx ->
                showPageManager = false
                scope.launch { listState.scrollToItem(idx) }
            },
            onRotatePage = { idx ->
                scope.launch {
                    isMutatingPages = true
                    if (annotations.isNotEmpty()) {
                        engine.flattenAnnotations(annotations)
                        annotations = emptyList()
                        redoAnnotations = emptyList()
                    }
                    engine.rotatePage(idx)
                        .onSuccess {
                            pages = it
                            hasStructuralChanges = true
                            refreshTextIndex()
                        }
                        .onFailure { toast(it.message ?: "Rotate failed") }
                    isMutatingPages = false
                }
            },
            onMovePage = { from, to ->
                scope.launch {
                    isMutatingPages = true
                    if (annotations.isNotEmpty()) {
                        engine.flattenAnnotations(annotations)
                        annotations = emptyList()
                        redoAnnotations = emptyList()
                    }
                    engine.movePage(from, to)
                        .onSuccess {
                            pages = it
                            hasStructuralChanges = true
                            refreshTextIndex()
                        }
                        .onFailure { toast(it.message ?: "Reorder failed") }
                    isMutatingPages = false
                }
            },
            onDeletePage = { idx ->
                scope.launch {
                    isMutatingPages = true
                    if (annotations.isNotEmpty()) {
                        engine.flattenAnnotations(annotations)
                        annotations = emptyList()
                        redoAnnotations = emptyList()
                    }
                    engine.deletePage(idx)
                        .onSuccess {
                            pages = it
                            hasStructuralChanges = true
                            refreshTextIndex()
                        }
                        .onFailure { toast(it.message ?: "Delete failed") }
                    isMutatingPages = false
                }
            },
            onAddBlankPage = {
                scope.launch {
                    isMutatingPages = true
                    engine.addBlankPage()
                        .onSuccess {
                            pages = it
                            hasStructuralChanges = true
                            refreshTextIndex()
                            listState.scrollToItem(it.lastIndex)
                        }
                        .onFailure { toast(it.message ?: "Couldn't add page") }
                    isMutatingPages = false
                }
            },
            onMergePdf = { mergeLauncher.launch(arrayOf("application/pdf")) },
            onDismiss = { showPageManager = false },
        )
    }

    // Extracted page text bottom sheet
    if (showPageTextSheet) {
        val pageText = textIndex.getOrNull(currentVisiblePage)?.text.orEmpty()
        ModalBottomSheet(onDismissRequest = { showPageTextSheet = false }) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp)
                    .padding(bottom = 28.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text(
                    text = "Page ${currentVisiblePage + 1} text",
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.SemiBold,
                )
                SelectionContainer(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 120.dp, max = 380.dp)
                        .verticalScroll(rememberScrollState()),
                ) {
                    Text(
                        text = pageText.ifBlank { "(No selectable text found on this page)" },
                        style = MaterialTheme.typography.bodyMedium,
                        color = if (pageText.isBlank()) {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        } else {
                            MaterialTheme.colorScheme.onSurface
                        },
                    )
                }
            }
        }
    }

    if (showJumpToPageDialog && pages.isNotEmpty()) {
        JumpToPageDialog(
            currentPage = currentVisiblePage + 1,
            totalPages = pages.size,
            onJump = { pageOneBased ->
                showJumpToPageDialog = false
                scope.launch { listState.scrollToItem((pageOneBased - 1).coerceIn(0, pages.lastIndex)) }
            },
            onDismiss = { showJumpToPageDialog = false },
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

@Composable
private fun PdfArrowScroller(
    listState: LazyListState,
    pageCount: Int,
    visiblePageRange: IntRange?,
    spacingPx: Float,
    modifier: Modifier = Modifier,
) {
    var trackHeightPx by remember { mutableIntStateOf(0) }
    var isDragging by remember { mutableStateOf(false) }

    val scrollFraction by remember(pageCount, spacingPx) {
        derivedStateOf {
            val info = listState.layoutInfo
            if (pageCount <= 1 || info.visibleItemsInfo.isEmpty()) {
                0f
            } else if (!listState.canScrollForward) {
                1f
            } else if (!listState.canScrollBackward) {
                0f
            } else {
                val first = info.visibleItemsInfo.first()
                val avgItemSize = info.visibleItemsInfo.sumOf { it.size }.toFloat() / info.visibleItemsInfo.size
                val itemSpan = (avgItemSize + spacingPx).coerceAtLeast(1f)
                val totalContentHeight = info.beforeContentPadding +
                    pageCount * avgItemSize +
                    (pageCount - 1) * spacingPx +
                    info.afterContentPadding
                val maxScrollPx = (totalContentHeight - info.viewportSize.height).coerceAtLeast(1f)
                val firstOffsetFromContentTop = first.offset - info.viewportStartOffset - info.beforeContentPadding
                val scrolledPx = (first.index * itemSpan - firstOffsetFromContentTop).coerceAtLeast(0f)
                (scrolledPx / maxScrollPx).coerceIn(0f, 1f)
            }
        }
    }

    fun scrubToFraction(f: Float) {
        val info = listState.layoutInfo
        if (pageCount <= 1 || info.visibleItemsInfo.isEmpty()) return
        val avgItemSize = info.visibleItemsInfo.sumOf { it.size }.toFloat() / info.visibleItemsInfo.size
        val itemSpan = (avgItemSize + spacingPx).coerceAtLeast(1f)
        val totalContentHeight = info.beforeContentPadding +
            pageCount * avgItemSize +
            (pageCount - 1) * spacingPx +
            info.afterContentPadding
        val maxScrollPx = (totalContentHeight - info.viewportSize.height).coerceAtLeast(1f)
        val targetScrolledPx = f.coerceIn(0f, 1f) * maxScrollPx
        val idx = (targetScrolledPx / itemSpan).toInt().coerceIn(0, pageCount - 1)
        val offset = (targetScrolledPx - idx * itemSpan).roundToInt().coerceAtLeast(0)
        listState.requestScrollToItem(idx, offset)
    }

    val rangeLabel = remember(visiblePageRange, pageCount, scrollFraction) {
        val r = visiblePageRange
        when {
            r == null -> "${((scrollFraction * (pageCount - 1)).roundToInt() + 1).coerceIn(1, pageCount)}"
            r.first == r.last -> "${r.first + 1}"
            else -> "${r.first + 1}–${r.last + 1}"
        }
    }

    val thumbSizePx = with(LocalDensity.current) { 44.dp.toPx() }
    val usableTrackPx = (trackHeightPx - thumbSizePx).coerceAtLeast(1f)
    val thumbOffsetY = (scrollFraction * usableTrackPx).roundToInt()

    Box(
        modifier = modifier
            .width(44.dp)
            .onSizeChanged { trackHeightPx = it.height }
            .pointerInput(pageCount, trackHeightPx, spacingPx) {
                if (trackHeightPx <= 0 || pageCount <= 1) return@pointerInput
                detectVerticalDragGestures(
                    onDragStart = { offset ->
                        isDragging = true
                        val f = ((offset.y - thumbSizePx / 2f) / usableTrackPx).coerceIn(0f, 1f)
                        scrubToFraction(f)
                    },
                    onVerticalDrag = { change, _ ->
                        change.consume()
                        val f = ((change.position.y - thumbSizePx / 2f) / usableTrackPx).coerceIn(0f, 1f)
                        scrubToFraction(f)
                    },
                    onDragEnd = { isDragging = false },
                    onDragCancel = { isDragging = false },
                )
            },
    ) {
        AnimatedVisibility(
            visible = isDragging,
            enter = fadeIn(),
            exit = fadeOut(),
            modifier = Modifier
                .align(Alignment.TopEnd)
                .offset { IntOffset(x = -130, y = thumbOffsetY) },
        ) {
            Surface(
                shape = CircleShape,
                color = MaterialTheme.colorScheme.primaryContainer,
                contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                shadowElevation = 4.dp,
            ) {
                Text(
                    text = rangeLabel,
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp),
                )
            }
        }

        Surface(
            shape = CircleShape,
            color = if (isDragging) {
                MaterialTheme.colorScheme.primary
            } else {
                MaterialTheme.colorScheme.surfaceRowColor().copy(alpha = 0.94f)
            },
            contentColor = if (isDragging) {
                MaterialTheme.colorScheme.onPrimary
            } else {
                MaterialTheme.colorScheme.onSurfaceVariant
            },
            tonalElevation = 4.dp,
            shadowElevation = 3.dp,
            modifier = Modifier
                .align(Alignment.TopEnd)
                .offset { IntOffset(x = 0, y = thumbOffsetY) }
                .size(width = 32.dp, height = 44.dp),
        ) {
            Box(contentAlignment = Alignment.Center) {
                Icon(
                    imageVector = Icons.Filled.UnfoldMore,
                    contentDescription = "Scroll pages",
                    modifier = Modifier.size(20.dp),
                )
            }
        }
    }
}

@Composable
private fun PdfPageCard(
    page: PdfPageMeta,
    pageWidth: androidx.compose.ui.unit.Dp,
    engine: PdfDocumentEngine,
    zoomScale: Float,
    isPinching: Boolean,
    invertColors: Boolean,
    isEditing: Boolean,
    activeTool: PdfEditTool,
    textBlocks: List<PdfTextBlock>,
    annotations: List<PdfAnnotation>,
    draftStroke: PdfAnnotation.InkStroke?,
    pageMatches: List<PdfSearchMatch>,
    activeMatch: PdfSearchMatch?,
    onDoubleTapToggleZoom: (Offset) -> Unit,
    onStartStroke: (PdfNormPoint) -> Unit,
    onAppendStroke: (PdfNormPoint) -> Unit,
    onFinishStroke: () -> Unit,
    onTapTextTool: (PdfNormPoint) -> Unit,
    onTapErase: (PdfNormPoint) -> Unit,
) {
    var boxSize by remember { mutableStateOf(IntSize.Zero) }
    var bitmap by remember(page.index) { mutableStateOf<Bitmap?>(null) }
    var renderWidth by remember(page.index) { mutableIntStateOf(0) }

    val desiredRenderWidth = remember(boxSize.width, zoomScale) {
        if (boxSize.width <= 0) 0 else boxSize.width.coerceIn(240, 2400)
    }

    LaunchedEffect(desiredRenderWidth, isPinching) {
        if (desiredRenderWidth <= 0) return@LaunchedEffect
        if (renderWidth == 0) {
            renderWidth = desiredRenderWidth
        } else if (!isPinching && desiredRenderWidth != renderWidth) {
            delay(65L)
            renderWidth = desiredRenderWidth
        }
    }

    LaunchedEffect(page.index, page.widthPx, page.heightPx, renderWidth) {
        if (renderWidth > 0) {
            bitmap = engine.renderPage(page.index, renderWidth)
        }
    }

    val density = LocalDensity.current
    val highlightOtherColor = MaterialTheme.colorScheme.secondary.copy(alpha = 0.32f)
    val highlightActiveColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.45f)
    val editableBlockOutline = MaterialTheme.colorScheme.primary.copy(alpha = 0.92f)
    val editableBlockFill = MaterialTheme.colorScheme.primary.copy(alpha = 0.10f)
    val editableOutlineWidthPx = with(density) { 1.5.dp.toPx() }

    Surface(
        shape = MaterialTheme.shapes.medium,
        shadowElevation = 3.dp,
        color = Color.White,
        modifier = Modifier
            .width(pageWidth)
            .aspectRatio(page.aspectRatio)
            .onSizeChanged { boxSize = it }
            .pointerInput(isEditing, activeTool, boxSize) {
                if (!isEditing || activeTool == PdfEditTool.PAN) {
                    detectTapGestures(
                        onDoubleTap = { offset -> onDoubleTapToggleZoom(offset) },
                    )
                } else {
                    when (activeTool) {
                        PdfEditTool.DRAW, PdfEditTool.HIGHLIGHT -> {
                            detectDragGestures(
                                onDragStart = { offset ->
                                    normPoint(offset, boxSize)?.let(onStartStroke)
                                },
                                onDrag = { change, _ ->
                                    change.consume()
                                    normPoint(change.position, boxSize)?.let(onAppendStroke)
                                },
                                onDragEnd = { onFinishStroke() },
                                onDragCancel = { onFinishStroke() },
                            )
                        }
                        PdfEditTool.TEXT -> {
                            detectTapGestures { offset ->
                                normPoint(offset, boxSize)?.let(onTapTextTool)
                            }
                        }
                        PdfEditTool.ERASE -> {
                            detectTapGestures { offset ->
                                normPoint(offset, boxSize)?.let(onTapErase)
                            }
                        }
                        PdfEditTool.PAN -> Unit
                    }
                }
            },
    ) {
        Box(Modifier.fillMaxSize()) {
            val bmp = bitmap
            if (bmp != null) {
                Image(
                    bitmap = bmp.asImageBitmap(),
                    contentDescription = "Page ${page.index + 1}",
                    contentScale = ContentScale.FillBounds,
                    colorFilter = if (invertColors) ColorFilter.colorMatrix(INVERT_MATRIX) else null,
                    modifier = Modifier.fillMaxSize(),
                )
            } else {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator(modifier = Modifier.size(28.dp), strokeWidth = 2.dp)
                }
            }

            // Live TextEdit whiteouts + Search highlights + Ink strokes + Editable block hints
            Canvas(Modifier.fillMaxSize()) {
                val w = size.width
                val h = size.height

                // Visual hint outlines around editable text blocks when Text tool is active
                if (isEditing && activeTool == PdfEditTool.TEXT) {
                    val dashEffect = PathEffect.dashPathEffect(floatArrayOf(12f, 8f), 0f)
                    textBlocks.forEach { block ->
                        val r = block.bounds
                        val topLeft = Offset(r.left * w, r.top * h)
                        val rectSize = Size(
                            ((r.right - r.left) * w).coerceAtLeast(10f),
                            ((r.bottom - r.top) * h).coerceAtLeast(10f),
                        )
                        drawRoundRect(
                            color = editableBlockFill,
                            topLeft = topLeft,
                            size = rectSize,
                            cornerRadius = CornerRadius(6f, 6f),
                        )
                        drawRoundRect(
                            color = editableBlockOutline,
                            topLeft = topLeft,
                            size = rectSize,
                            cornerRadius = CornerRadius(6f, 6f),
                            style = Stroke(width = editableOutlineWidthPx, pathEffect = dashEffect),
                        )
                    }
                }

                // Cover replaced text blocks cleanly with white paper patch
                annotations.filterIsInstance<PdfAnnotation.TextEdit>().forEach { edit ->
                    val r = edit.bounds
                    val padX = 2.5f
                    val padY = 2.5f
                    drawRect(
                        color = if (invertColors) Color(0xFF121212) else Color.White,
                        topLeft = Offset((r.left * w - padX).coerceAtLeast(0f), (r.top * h - padY).coerceAtLeast(0f)),
                        size = Size(
                            (r.right - r.left) * w + padX * 2f,
                            (r.bottom - r.top) * h + padY * 2f,
                        ),
                    )
                }

                // Search match boxes
                pageMatches.forEach { match ->
                    val isCurrent = match == activeMatch
                    val fillColor = if (isCurrent) highlightActiveColor else highlightOtherColor
                    match.rects.forEach { r ->
                        drawRect(
                            color = fillColor,
                            topLeft = Offset(r.left * w, r.top * h),
                            size = Size((r.right - r.left) * w, (r.bottom - r.top) * h),
                        )
                    }
                }

                // Committed ink / highlight strokes
                val allStrokes = buildList {
                    annotations.filterIsInstance<PdfAnnotation.InkStroke>().forEach(::add)
                    if (draftStroke != null) add(draftStroke)
                }
                allStrokes.forEach { stroke ->
                    if (stroke.points.size >= 2) {
                        val path = Path().apply {
                            val first = stroke.points.first()
                            moveTo(first.x * w, first.y * h)
                            for (i in 1 until stroke.points.size) {
                                val pt = stroke.points[i]
                                lineTo(pt.x * w, pt.y * h)
                            }
                        }
                        val base = Color(stroke.colorArgb)
                        drawPath(
                            path = path,
                            color = if (stroke.isHighlight) base.copy(alpha = 0.36f) else base,
                            style = Stroke(
                                width = (stroke.widthNorm * w).coerceAtLeast(2f),
                                cap = StrokeCap.Round,
                                join = StrokeJoin.Round,
                            ),
                        )
                    }
                }
            }

            // Live TextEdit + TextNote overlay
            if (boxSize.width > 0 && boxSize.height > 0) {
                annotations.filterIsInstance<PdfAnnotation.TextEdit>().forEach { edit ->
                    if (edit.newText.isNotEmpty()) {
                        val xDp = with(density) { (edit.bounds.left * boxSize.width).toDp() }
                        val yDp = with(density) { (edit.bounds.top * boxSize.height).toDp() }
                        val blockHeightPx = ((edit.bounds.bottom - edit.bounds.top) * boxSize.height)
                            .coerceAtLeast(14f)
                        val fontSp = with(density) { (blockHeightPx * 0.78f).toSp() }
                        Text(
                            text = edit.newText,
                            color = Color(edit.colorArgb),
                            fontSize = fontSp,
                            lineHeight = fontSp * 1.15f,
                            modifier = Modifier
                                .offset(x = xDp, y = yDp)
                                .padding(end = 8.dp),
                        )
                    }
                }

                annotations.filterIsInstance<PdfAnnotation.TextNote>().forEach { note ->
                    val xDp = with(density) { (note.x * boxSize.width).toDp() }
                    val yDp = with(density) { (note.y * boxSize.height).toDp() }
                    val fontSp = with(density) { (note.fontSizeNorm * boxSize.height).toSp() }
                    Text(
                        text = note.text,
                        color = Color(note.colorArgb),
                        fontSize = fontSp,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier
                            .offset(x = xDp, y = yDp)
                            .padding(end = 8.dp),
                    )
                }
            }
        }
    }
}

@Composable
private fun PdfEditorToolbar(
    activeTool: PdfEditTool,
    onSelectTool: (PdfEditTool) -> Unit,
    selectedColor: Color,
    colors: List<Color>,
    onSelectColor: (Color) -> Unit,
    strokeSizeTier: Int,
    onCycleStrokeSize: () -> Unit,
    canUndo: Boolean,
    canRedo: Boolean,
    onUndo: () -> Unit,
    onRedo: () -> Unit,
) {
    Surface(
        color = MaterialTheme.colorScheme.surfaceRowColor(),
        tonalElevation = 4.dp,
        shadowElevation = 4.dp,
        shape = MaterialTheme.shapes.extraLarge,
        modifier = Modifier
            .fillMaxWidth()
            .navigationBarsPadding()
            .padding(horizontal = 12.dp, vertical = 10.dp),
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Row(horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                    ToolToggleIcon(
                        selected = activeTool == PdfEditTool.PAN,
                        onClick = { onSelectTool(PdfEditTool.PAN) },
                        icon = Icons.Filled.PanTool,
                        contentDescription = "Pan and scroll",
                    )
                    ToolToggleIcon(
                        selected = activeTool == PdfEditTool.DRAW,
                        onClick = { onSelectTool(PdfEditTool.DRAW) },
                        icon = Icons.Filled.Draw,
                        contentDescription = "Draw",
                    )
                    ToolToggleIcon(
                        selected = activeTool == PdfEditTool.HIGHLIGHT,
                        onClick = { onSelectTool(PdfEditTool.HIGHLIGHT) },
                        icon = Icons.Filled.BorderColor,
                        contentDescription = "Highlight",
                    )
                    ToolToggleIcon(
                        selected = activeTool == PdfEditTool.TEXT,
                        onClick = { onSelectTool(PdfEditTool.TEXT) },
                        icon = Icons.Filled.TextFields,
                        contentDescription = "Add or edit text",
                    )
                    ToolToggleIcon(
                        selected = activeTool == PdfEditTool.ERASE,
                        onClick = { onSelectTool(PdfEditTool.ERASE) },
                        icon = Icons.Filled.AutoFixHigh,
                        contentDescription = "Erase annotation",
                    )
                }

                Row {
                    IconButton(onClick = onUndo, enabled = canUndo, modifier = Modifier.size(36.dp)) {
                        Icon(Icons.AutoMirrored.Filled.Undo, contentDescription = "Undo")
                    }
                    IconButton(onClick = onRedo, enabled = canRedo, modifier = Modifier.size(36.dp)) {
                        Icon(Icons.AutoMirrored.Filled.Redo, contentDescription = "Redo")
                    }
                }
            }

            if (activeTool == PdfEditTool.DRAW ||
                activeTool == PdfEditTool.HIGHLIGHT ||
                activeTool == PdfEditTool.TEXT
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        colors.forEach { c ->
                            val isSelected = c == selectedColor
                            Box(
                                modifier = Modifier
                                    .size(26.dp)
                                    .clip(CircleShape)
                                    .background(c)
                                    .then(
                                        if (isSelected) {
                                            Modifier.border(
                                                width = 2.5.dp,
                                                color = MaterialTheme.colorScheme.onSurface,
                                                shape = CircleShape,
                                            )
                                        } else {
                                            Modifier
                                        },
                                    )
                                    .clickable { onSelectColor(c) },
                            )
                        }
                    }

                    if (activeTool == PdfEditTool.TEXT) {
                        Text(
                            text = "Tap text to edit, or empty space to add",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.padding(start = 10.dp),
                        )
                    } else {
                        val sizeLabel = when (strokeSizeTier) {
                            0 -> "Thin"
                            1 -> "Medium"
                            else -> "Thick"
                        }
                        FilledTonalButton(
                            onClick = onCycleStrokeSize,
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 0.dp),
                            modifier = Modifier.height(30.dp),
                        ) {
                            Text(sizeLabel, style = MaterialTheme.typography.labelMedium)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ToolToggleIcon(
    selected: Boolean,
    onClick: () -> Unit,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    contentDescription: String,
) {
    FilledIconToggleButton(
        checked = selected,
        onCheckedChange = { onClick() },
        modifier = Modifier.size(38.dp),
    ) {
        Icon(icon, contentDescription = contentDescription, modifier = Modifier.size(20.dp))
    }
}

@Composable
private fun PdfTextInputDialog(
    title: String,
    initialText: String,
    confirmLabel: String,
    allowEmptyConfirm: Boolean,
    helperNote: String? = null,
    onConfirm: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    var text by remember(initialText) { mutableStateOf(initialText) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = text,
                    onValueChange = { text = it },
                    label = { Text("Text") },
                    maxLines = 5,
                    modifier = Modifier.fillMaxWidth(),
                )
                if (helperNote != null) {
                    Text(
                        text = helperNote,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        },
        confirmButton = {
            Button(
                onClick = { onConfirm(text) },
                enabled = allowEmptyConfirm || text.isNotBlank(),
            ) {
                Text(confirmLabel)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel") }
        },
    )
}

@Composable
private fun JumpToPageDialog(
    currentPage: Int,
    totalPages: Int,
    onJump: (Int) -> Unit,
    onDismiss: () -> Unit,
) {
    var input by remember { mutableStateOf(currentPage.toString()) }
    val parsed = input.toIntOrNull()
    val valid = parsed != null && parsed in 1..totalPages

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Go to page") },
        text = {
            OutlinedTextField(
                value = input,
                onValueChange = { input = it.filter(Char::isDigit) },
                label = { Text("Page (1–$totalPages)") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
        },
        confirmButton = {
            Button(onClick = { parsed?.let(onJump) }, enabled = valid) {
                Text("Go")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel") }
        },
    )
}

@Composable
private fun PdfPageManagerSheet(
    pages: List<PdfPageMeta>,
    engine: PdfDocumentEngine,
    isBusy: Boolean,
    onJumpToPage: (Int) -> Unit,
    onRotatePage: (Int) -> Unit,
    onMovePage: (Int, Int) -> Unit,
    onDeletePage: (Int) -> Unit,
    onAddBlankPage: () -> Unit,
    onMergePdf: () -> Unit,
    onDismiss: () -> Unit,
) {
    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp)
                .padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    "Pages (${pages.size})",
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.SemiBold,
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilledTonalButton(onClick = onAddBlankPage, enabled = !isBusy) {
                        Icon(Icons.AutoMirrored.Filled.NoteAdd, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Blank")
                    }
                    FilledTonalButton(onClick = onMergePdf, enabled = !isBusy) {
                        Icon(Icons.AutoMirrored.Filled.MergeType, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Merge")
                    }
                }
            }

            if (isBusy) {
                LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
            }

            LazyColumn(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 420.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                items(pages, key = { "mgr_${it.index}_${it.widthPx}x${it.heightPx}" }) { page ->
                    var thumb by remember(page.index, page.widthPx, page.heightPx) {
                        mutableStateOf<Bitmap?>(null)
                    }
                    LaunchedEffect(page.index, page.widthPx, page.heightPx) {
                        thumb = engine.renderPage(page.index, 220)
                    }

                    Surface(
                        shape = MaterialTheme.shapes.large,
                        color = MaterialTheme.colorScheme.surfaceRowColor(),
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(MaterialTheme.shapes.large)
                            .clickable(enabled = !isBusy) { onJumpToPage(page.index) },
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            Box(
                                modifier = Modifier
                                    .width(42.dp)
                                    .height(56.dp)
                                    .clip(MaterialTheme.shapes.small)
                                    .background(Color.White),
                                contentAlignment = Alignment.Center,
                            ) {
                                val t = thumb
                                if (t != null) {
                                    Image(
                                        bitmap = t.asImageBitmap(),
                                        contentDescription = null,
                                        contentScale = ContentScale.Fit,
                                        modifier = Modifier.fillMaxSize(),
                                    )
                                }
                            }
                            Text(
                                text = "Page ${page.index + 1}",
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Medium,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f),
                            )
                            Row(horizontalArrangement = Arrangement.spacedBy(0.dp)) {
                                IconButton(
                                    onClick = { onMovePage(page.index, page.index - 1) },
                                    enabled = !isBusy && page.index > 0,
                                    modifier = Modifier.size(34.dp),
                                ) {
                                    Icon(
                                        Icons.Filled.ArrowUpward,
                                        contentDescription = "Move up",
                                        modifier = Modifier.size(19.dp),
                                    )
                                }
                                IconButton(
                                    onClick = { onMovePage(page.index, page.index + 1) },
                                    enabled = !isBusy && page.index < pages.lastIndex,
                                    modifier = Modifier.size(34.dp),
                                ) {
                                    Icon(
                                        Icons.Filled.ArrowDownward,
                                        contentDescription = "Move down",
                                        modifier = Modifier.size(19.dp),
                                    )
                                }
                                IconButton(
                                    onClick = { onRotatePage(page.index) },
                                    enabled = !isBusy,
                                    modifier = Modifier.size(34.dp),
                                ) {
                                    Icon(
                                        Icons.AutoMirrored.Filled.RotateRight,
                                        contentDescription = "Rotate 90°",
                                        modifier = Modifier.size(19.dp),
                                    )
                                }
                                IconButton(
                                    onClick = { onDeletePage(page.index) },
                                    enabled = !isBusy && pages.size > 1,
                                    modifier = Modifier.size(34.dp),
                                ) {
                                    Icon(
                                        Icons.Filled.Delete,
                                        contentDescription = "Delete page",
                                        modifier = Modifier.size(19.dp),
                                        tint = if (pages.size > 1) {
                                            MaterialTheme.colorScheme.error
                                        } else {
                                            MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.38f)
                                        },
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

private fun normPoint(offset: Offset, size: IntSize): PdfNormPoint? {
    if (size.width <= 0 || size.height <= 0) return null
    return PdfNormPoint(
        x = (offset.x / size.width).coerceIn(0f, 1f),
        y = (offset.y / size.height).coerceIn(0f, 1f),
    )
}

private fun isPointInRect(pt: PdfNormPoint, rect: PdfNormRect, margin: Float): Boolean =
    pt.x in (rect.left - margin)..(rect.right + margin) &&
        pt.y in (rect.top - margin)..(rect.bottom + margin)

private fun findClosestAnnotation(
    annotations: List<PdfAnnotation>,
    tap: PdfNormPoint,
): PdfAnnotation? {
    val threshold = 0.055f
    var best: PdfAnnotation? = null
    var bestDist = threshold
    for (ann in annotations) {
        val dist = when (ann) {
            is PdfAnnotation.TextNote -> hypot(ann.x - tap.x, ann.y - tap.y)
            is PdfAnnotation.TextEdit -> {
                val cx = (ann.bounds.left + ann.bounds.right) / 2f
                val cy = (ann.bounds.top + ann.bounds.bottom) / 2f
                if (isPointInRect(tap, ann.bounds, 0.015f)) 0f else hypot(cx - tap.x, cy - tap.y)
            }
            is PdfAnnotation.InkStroke -> ann.points.minOfOrNull { pt ->
                hypot(pt.x - tap.x, pt.y - tap.y)
            } ?: Float.MAX_VALUE
        }
        if (dist < bestDist) {
            bestDist = dist
            best = ann
        }
    }
    return best
}
