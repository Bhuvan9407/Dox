@file:OptIn(ExperimentalMaterial3Api::class, ExperimentalMaterial3ExpressiveApi::class)

package com.bhuvan.dox.ui.reader

import android.graphics.Bitmap
import android.net.Uri
import android.util.LruCache
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.automirrored.filled.Toc
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.OpenInFull
import androidx.compose.material.icons.filled.PictureAsPdf
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.bhuvan.dox.data.DocType
import com.bhuvan.dox.ui.settings.SettingsViewModel
import com.bhuvan.dox.ui.theme.surfaceRowColor
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.math.roundToInt

/**
 * Native Compose PowerPoint (`.pptx`) reader, DOM editor (P6–P8), and fullscreen
 * slideshow presenter with basic click-step animations (P9).
 */
@Composable
fun PptxReaderScreen(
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
    val settings by settingsViewModel.settings.collectAsStateWithLifecycle()

    val uri = remember(uriString) { Uri.parse(uriString) }
    val chrome = rememberChromeVisibility()
    val listState = rememberLazyListState()
    val typefaceCache = remember(context) { OfficeTypefaceCache(context) }

    val bitmapCache = remember(uriString) {
        object : LruCache<String, Bitmap>(32 * 1024) {
            override fun sizeOf(key: String, value: Bitmap): Int = value.byteCount / 1024
        }
    }

    var presentation by remember(uriString) { mutableStateOf<PptxPresentation?>(null) }
    var editorSession by remember(uriString) { mutableStateOf<PptxEditorSession?>(null) }
    var mediaCache by remember(uriString) { mutableStateOf<PptxMediaCache?>(null) }
    var isLoading by remember(uriString) { mutableStateOf(true) }
    var errorMessage by remember(uriString) { mutableStateOf<String?>(null) }
    var isUnsupportedFile by remember(uriString) { mutableStateOf(false) }
    var retryKey by remember(uriString) { mutableIntStateOf(0) }

    var isEditing by remember(uriString) { mutableStateOf(initialWriteMode) }
    var editRevision by remember(uriString) { mutableIntStateOf(0) }
    var editSlideIndex by remember(uriString) { mutableIntStateOf(0) }
    var selectedShapeId by remember(uriString) { mutableStateOf<String?>(null) }
    var loadedEditSlide by remember(uriString) { mutableStateOf<PptxSlide?>(null) }
    var formatPanelOpen by remember { mutableStateOf(true) }
    var isSaving by remember { mutableStateOf(false) }

    var presenting by remember { mutableStateOf(false) }
    var showOutline by remember { mutableStateOf(false) }
    var showNotes by remember { mutableStateOf(false) }
    var notesText by remember { mutableStateOf("") }
    var showInsertSheet by remember { mutableStateOf(false) }
    var showBackgroundDialog by remember { mutableStateOf(false) }
    var showTextEditDialog by remember { mutableStateOf(false) }
    var showAltTextDialog by remember { mutableStateOf(false) }
    var showUnsavedDialog by remember { mutableStateOf(false) }

    var findVisible by remember { mutableStateOf(false) }
    var findQuery by remember { mutableStateOf("") }
    var findCaseSensitive by remember { mutableStateOf(false) }
    var findMatches by remember { mutableStateOf<List<Int>>(emptyList()) }
    var findIndex by remember { mutableIntStateOf(0) }

    val slideCount = presentation?.slides?.size ?: 0
    val visibleSlideRange by remember(slideCount) {
        derivedStateOf { visibleHalfOrMoreRange(listState.layoutInfo, slideCount) }
    }
    val currentSlideIndex = if (isEditing) editSlideIndex.coerceIn(0, (slideCount - 1).coerceAtLeast(0))
    else (visibleSlideRange?.first ?: 0).coerceIn(0, (slideCount - 1).coerceAtLeast(0))

    val hasUnsavedChanges = remember(editRevision, editorSession) { editorSession?.isDirty == true }

    val selectedShape = remember(loadedEditSlide, selectedShapeId) {
        selectedShapeId?.let { id -> loadedEditSlide?.shapes?.firstOrNull { it.id == id } }
    }

    fun toast(msg: String) = Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()

    fun saveDeck(destUri: Uri = uri, silent: Boolean = false, onDone: () -> Unit = {}) {
        val pres = presentation ?: return
        val session = editorSession ?: return
        if (isSaving) return
        scope.launch {
            isSaving = true
            val src = File(pres.sourcePath)
            val tmp = File(context.cacheDir, "pptx_save_${System.currentTimeMillis()}.pptx")
            val saveRes = PptxXml.saveToFile(src, tmp, session)
            val ok = saveRes.isSuccess && DocumentIo.copyFileToUri(context, tmp, destUri).isSuccess
            if (ok && destUri == uri) {
                tmp.copyTo(src, overwrite = true)
                session.markSaved()
                editRevision++
                onSavedMetadataRefresh()
                if (!silent) toast("Presentation saved")
                onDone()
            } else if (ok) {
                if (!silent) toast("Saved copy")
                onDone()
            } else {
                toast("Save failed. File may be read-only.")
            }
            tmp.delete()
            isSaving = false
        }
    }

    // Debounced auto-save when enabled
    LaunchedEffect(editRevision, settings.autoSave) {
        if (settings.autoSave && editorSession?.isDirty == true) {
            delay(2500L)
            if (editorSession?.isDirty == true) saveDeck(silent = true)
        }
    }

    val saveAsLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument(DocType.PPTX.mime),
    ) { destUri -> if (destUri != null) saveDeck(destUri = destUri) }

    val pickImageLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.GetContent(),
    ) { imgUri ->
        val session = editorSession ?: return@rememberLauncherForActivityResult
        if (imgUri == null) return@rememberLauncherForActivityResult
        scope.launch {
            val bytes = withContext(Dispatchers.IO) {
                context.contentResolver.openInputStream(imgUri)?.use { it.readBytes() }
            } ?: return@launch
            val mime = context.contentResolver.getType(imgUri).orEmpty()
            val ext = when {
                mime.contains("jpeg") || mime.contains("jpg") -> "jpg"
                mime.contains("webp") -> "webp"
                else -> "png"
            }
            val id = withContext(Dispatchers.IO) { session.insertImage(editSlideIndex, bytes, ext) }
            selectedShapeId = id
            editRevision++
        }
    }

    val exportPdfLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/pdf"),
    ) { destUri ->
        val pres = presentation ?: return@rememberLauncherForActivityResult
        val mc = mediaCache ?: return@rememberLauncherForActivityResult
        if (destUri == null) return@rememberLauncherForActivityResult
        scope.launch {
            val tmp = File(context.cacheDir, "pptx_export_${System.currentTimeMillis()}.pdf")
            val exp = PptxExporter.exportToPdf(context, pres, typefaceCache, mc, tmp, editorSession)
            val ok = exp.isSuccess && DocumentIo.copyFileToUri(context, tmp, destUri).isSuccess
            tmp.delete()
            toast(if (ok) "Exported PDF" else "PDF export failed")
        }
    }

    val exportPngLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("image/png"),
    ) { destUri ->
        val pres = presentation ?: return@rememberLauncherForActivityResult
        val mc = mediaCache ?: return@rememberLauncherForActivityResult
        if (destUri == null) return@rememberLauncherForActivityResult
        scope.launch {
            val tmp = File(context.cacheDir, "pptx_slide_${System.currentTimeMillis()}.png")
            val exp = PptxExporter.exportSlideToPng(pres, currentSlideIndex, typefaceCache, mc, tmp, session = editorSession)
            val ok = exp.isSuccess && DocumentIo.copyFileToUri(context, tmp, destUri).isSuccess
            tmp.delete()
            toast(if (ok) "Exported slide PNG" else "PNG export failed")
        }
    }

    DisposableEffect(settings.keepScreenOn, view) {
        val prev = view.keepScreenOn
        view.keepScreenOn = settings.keepScreenOn
        onDispose { view.keepScreenOn = prev }
    }

    DisposableEffect(uriString) {
        onDispose {
            bitmapCache.evictAll()
            mediaCache?.evictAll()
        }
    }

    LaunchedEffect(uriString, retryKey) {
        isLoading = true
        errorMessage = null
        isUnsupportedFile = false
        presentation = null
        editorSession = null
        bitmapCache.evictAll()

        val cacheFile = File(context.cacheDir, "pptx_${uriString.hashCode().toUInt()}.pptx")
        DocumentIo.copyUriToFile(context, uri, cacheFile).getOrElse { err ->
            errorMessage = err.message ?: "Unable to read presentation."
            isLoading = false
            return@LaunchedEffect
        }

        val pres = PptxDocumentEngine.open(cacheFile).getOrElse { err ->
            isUnsupportedFile = err is PptxOpenException.EncryptedFile || err is PptxOpenException.LegacyPpt
            errorMessage = err.message ?: "Unable to open PowerPoint file."
            isLoading = false
            return@LaunchedEffect
        }

        val session = PptxEditorSession(pres)
        val mc = PptxMediaCache(pres.sourcePath).apply { sessionProvider = { session } }
        mediaCache = mc
        presentation = pres
        editorSession = session
        isLoading = false
    }

    // Keep the currently edited slide's parsed scene graph fresh for hit-testing & format controls
    LaunchedEffect(isEditing, editSlideIndex, editRevision, presentation) {
        val pres = presentation ?: return@LaunchedEffect
        if (!isEditing) return@LaunchedEffect
        val safeIdx = editSlideIndex.coerceIn(0, pres.slides.lastIndex)
        editSlideIndex = safeIdx
        loadedEditSlide = withContext(Dispatchers.IO) {
            PptxDocumentEngine.loadSlideSync(pres, safeIdx, editorSession)
        }
    }

    // Search across slides
    LaunchedEffect(findQuery, findCaseSensitive, presentation, editRevision) {
        val pres = presentation ?: return@LaunchedEffect
        val q = findQuery.trim()
        if (q.isEmpty()) {
            findMatches = emptyList()
            findIndex = 0
            return@LaunchedEffect
        }
        val hits = withContext(Dispatchers.Default) {
            pres.slides.indices.filter { idx ->
                val s = PptxDocumentEngine.loadSlideSync(pres, idx, editorSession)
                s.searchableText.contains(q, ignoreCase = !findCaseSensitive)
            }
        }
        findMatches = hits
        findIndex = 0
        hits.firstOrNull()?.let { hit ->
            if (isEditing) editSlideIndex = hit else listState.animateScrollToItem(hit)
        }
    }

    if (presenting && presentation != null && mediaCache != null) {
        PresentModeScreen(
            pres = presentation!!,
            initialSlideIndex = currentSlideIndex,
            typefaceCache = typefaceCache,
            mediaCache = mediaCache!!,
            bitmapCache = bitmapCache,
            session = editorSession,
            revision = editRevision,
            onExit = { presenting = false },
        )
        return
    }

    fun handleBack() {
        when {
            findVisible -> { findVisible = false; findQuery = "" }
            isEditing -> {
                isEditing = false
                selectedShapeId = null
                scope.launch { listState.scrollToItem(editSlideIndex) }
            }
            hasUnsavedChanges -> {
                if (settings.autoSave) saveDeck(silent = true, onDone = onBackClick)
                else showUnsavedDialog = true
            }
            else -> onBackClick()
        }
    }

    BackHandler(enabled = findVisible || isEditing || hasUnsavedChanges, onBack = ::handleBack)

    val nestedScroll = remember(chrome, listState) {
        chrome.nestedScrollConnection(
            enabled = { !findVisible && !isEditing },
            atTop = { listState.firstVisibleItemIndex == 0 && listState.firstVisibleItemScrollOffset == 0 },
        )
    }

    val subtitle = presentation?.slides?.size?.let { n ->
        if (n == 1) "1 slide"
        else {
            val r = visibleSlideRange
            val posLabel = if (isEditing) "${editSlideIndex + 1}"
            else if (r == null || r.first == r.last) "${(r?.first ?: 0) + 1}"
            else "${r.first + 1}–${r.last + 1}"
            buildString {
                if (hasUnsavedChanges) append("Unsaved · ")
                append("$posLabel / $n slides")
            }
        }
    }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.surfaceContainerLowest,
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        topBar = {
            Column {
                if (isEditing && presentation != null && editorSession != null) {
                    val session = editorSession!!
                    PptxEditTopBar(
                        title = fileName,
                        hasUnsavedChanges = hasUnsavedChanges,
                        isSaving = isSaving,
                        canUndo = session.canUndo,
                        canRedo = session.canRedo,
                        formatPanelOpen = formatPanelOpen,
                        onDoneEditing = {
                            isEditing = false
                            selectedShapeId = null
                            scope.launch { listState.scrollToItem(editSlideIndex) }
                        },
                        onUndo = { if (session.undo()) { editRevision++; selectedShapeId = null } },
                        onRedo = { if (session.redo()) { editRevision++; selectedShapeId = null } },
                        onToggleFormatPanel = { formatPanelOpen = !formatPanelOpen },
                        onOpenInsertSheet = { showInsertSheet = true },
                        onSaveClick = { saveDeck() },
                        onOpenFind = { findVisible = true },
                        onOpenBackground = { showBackgroundDialog = true },
                        onOpenNotes = {
                            scope.launch {
                                val s = withContext(Dispatchers.IO) {
                                    PptxDocumentEngine.loadSlideSync(presentation!!, editSlideIndex, session)
                                }
                                notesText = s.notesText
                                showNotes = true
                            }
                        },
                        onPresent = { presenting = true },
                        onSaveAs = { saveAsLauncher.launch(fileName) },
                        onShare = { DocumentIo.shareDocument(context, uri, DocType.PPTX.mime, fileName) },
                    )
                } else {
                    HideOnScrollTopBar(visible = chrome.visible || findVisible, resizeLayout = true) {
                        ReaderTopBar(
                            title = fileName,
                            subtitle = subtitle,
                            onBackClick = ::handleBack,
                            isFavourite = isFavourite,
                            onToggleFavourite = onToggleFavourite,
                            windowInsets = WindowInsets(0, 0, 0, 0),
                            hasUnsavedChanges = hasUnsavedChanges,
                            isSaving = isSaving,
                            onSaveClick = { saveDeck() },
                            extraActions = {
                                if (presentation != null) {
                                    IconButton(onClick = { presenting = true }) {
                                        Icon(Icons.Filled.PlayArrow, contentDescription = "Present slideshow")
                                    }
                                }
                            },
                            overflowMenuItems = { dismiss ->
                                DropdownMenuItem(
                                    text = { Text("Slide outline") },
                                    leadingIcon = { Icon(Icons.AutoMirrored.Filled.Toc, contentDescription = null) },
                                    onClick = { dismiss(); showOutline = true },
                                )
                                DropdownMenuItem(
                                    text = { Text("Speaker notes") },
                                    leadingIcon = { Icon(Icons.Filled.Description, contentDescription = null) },
                                    onClick = {
                                        dismiss()
                                        val pres = presentation ?: return@DropdownMenuItem
                                        scope.launch {
                                            val s = withContext(Dispatchers.IO) {
                                                PptxDocumentEngine.loadSlideSync(pres, currentSlideIndex, editorSession)
                                            }
                                            notesText = s.notesText
                                            showNotes = true
                                        }
                                    },
                                )
                                DropdownMenuItem(
                                    text = { Text("Find in deck") },
                                    leadingIcon = { Icon(Icons.Filled.Search, contentDescription = null) },
                                    onClick = { dismiss(); findVisible = true; chrome.show() },
                                )
                                DropdownMenuItem(
                                    text = { Text("Export as PDF") },
                                    leadingIcon = { Icon(Icons.Filled.PictureAsPdf, contentDescription = null) },
                                    onClick = {
                                        dismiss()
                                        exportPdfLauncher.launch("${fileName.substringBeforeLast('.')}.pdf")
                                    },
                                )
                                DropdownMenuItem(
                                    text = { Text("Export slide as PNG") },
                                    leadingIcon = { Icon(Icons.Filled.Image, contentDescription = null) },
                                    onClick = {
                                        dismiss()
                                        exportPngLauncher.launch("${fileName.substringBeforeLast('.')}_slide${currentSlideIndex + 1}.png")
                                    },
                                )
                                DropdownMenuItem(
                                    text = { Text("Share") },
                                    leadingIcon = { Icon(Icons.Filled.Share, contentDescription = null) },
                                    onClick = {
                                        dismiss()
                                        DocumentIo.shareDocument(context, uri, DocType.PPTX.mime, fileName)
                                    },
                                )
                                DropdownMenuItem(
                                    text = { Text("Open with another app") },
                                    leadingIcon = { Icon(Icons.AutoMirrored.Filled.OpenInNew, contentDescription = null) },
                                    onClick = {
                                        dismiss()
                                        DocumentIo.openWithExternalApp(context, uri, DocType.PPTX.mime)
                                    },
                                )
                            },
                        )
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
                            val hit = findMatches[findIndex]
                            if (isEditing) editSlideIndex = hit else scope.launch { listState.animateScrollToItem(hit) }
                        }
                    },
                    onNextMatch = {
                        if (findMatches.isNotEmpty()) {
                            findIndex = (findIndex + 1) % findMatches.size
                            val hit = findMatches[findIndex]
                            if (isEditing) editSlideIndex = hit else scope.launch { listState.animateScrollToItem(hit) }
                        }
                    },
                    onClose = { findVisible = false; findQuery = "" },
                )
            }
        },
        bottomBar = {
            if (isEditing && presentation != null && editorSession != null && mediaCache != null) {
                val session = editorSession!!
                val pres = presentation!!
                val auto = selectedShape as? PptxShape.AutoShape
                val run = auto?.textBody?.paragraphs?.firstOrNull()?.runs?.firstOrNull()
                val para = auto?.textBody?.paragraphs?.firstOrNull()
                PptxBottomEditorChrome(
                    pres = pres,
                    session = session,
                    revision = editRevision,
                    currentSlideIndex = editSlideIndex,
                    selectedShape = selectedShape,
                    formatPanelOpen = formatPanelOpen,
                    typefaceCache = typefaceCache,
                    mediaCache = mediaCache!!,
                    bitmapCache = bitmapCache,
                    onSelectSlide = { idx -> editSlideIndex = idx; selectedShapeId = null },
                    onAddSlide = {
                        val idx = session.addBlankSlide(editSlideIndex)
                        editSlideIndex = idx
                        selectedShapeId = null
                        editRevision++
                    },
                    onDuplicateSlide = { idx ->
                        val newIdx = session.duplicateSlide(idx)
                        editSlideIndex = newIdx
                        selectedShapeId = null
                        editRevision++
                    },
                    onDeleteSlide = { idx ->
                        if (session.deleteSlide(idx)) {
                            editSlideIndex = idx.coerceAtMost(pres.slides.lastIndex)
                            selectedShapeId = null
                            editRevision++
                        }
                    },
                    onMoveSlide = { from, to ->
                        if (session.moveSlide(from, to)) {
                            editSlideIndex = to
                            editRevision++
                        }
                    },
                    onToggleHideSlide = { idx ->
                        val curHidden = pres.slides[idx].isHidden
                        session.setSlideHidden(idx, !curHidden)
                        editRevision++
                    },
                    onToggleBold = {
                        val sh = auto ?: return@PptxBottomEditorChrome
                        session.updateShapeText(editSlideIndex, sh.id, sh.textBody?.plainText.orEmpty(), bold = !(run?.bold ?: false))
                        editRevision++
                    },
                    onToggleItalic = {
                        val sh = auto ?: return@PptxBottomEditorChrome
                        session.updateShapeText(editSlideIndex, sh.id, sh.textBody?.plainText.orEmpty(), italic = !(run?.italic ?: false))
                        editRevision++
                    },
                    onToggleUnderline = {
                        val sh = auto ?: return@PptxBottomEditorChrome
                        session.updateShapeText(editSlideIndex, sh.id, sh.textBody?.plainText.orEmpty(), underline = !(run?.underline ?: false))
                        editRevision++
                    },
                    onToggleBullets = {
                        val sh = auto ?: return@PptxBottomEditorChrome
                        val hasBu = para?.bullet != null && para.bullet !is PptxBullet.None
                        session.updateShapeText(editSlideIndex, sh.id, sh.textBody?.plainText.orEmpty(), bullets = !hasBu)
                        editRevision++
                    },
                    onFontSizeDelta = { delta ->
                        val sh = auto ?: return@PptxBottomEditorChrome
                        val cur = run?.fontSizePt ?: 18f
                        session.updateShapeText(editSlideIndex, sh.id, sh.textBody?.plainText.orEmpty(), fontSizePt = (cur + delta).coerceIn(8f, 96f))
                        editRevision++
                    },
                    onAlign = { algn ->
                        val sh = auto ?: return@PptxBottomEditorChrome
                        session.updateShapeText(editSlideIndex, sh.id, sh.textBody?.plainText.orEmpty(), align = algn)
                        editRevision++
                    },
                    onTextColor = { argb ->
                        val sh = auto ?: return@PptxBottomEditorChrome
                        session.updateShapeText(editSlideIndex, sh.id, sh.textBody?.plainText.orEmpty(), colorArgb = argb)
                        editRevision++
                    },
                    onShapeFill = { argb ->
                        val id = selectedShape?.id ?: return@PptxBottomEditorChrome
                        session.updateShapeColors(editSlideIndex, id, fillArgb = argb, lineArgb = null)
                        editRevision++
                    },
                    onShapeLine = { argb ->
                        val id = selectedShape?.id ?: return@PptxBottomEditorChrome
                        session.updateShapeColors(editSlideIndex, id, fillArgb = null, lineArgb = argb)
                        editRevision++
                    },
                    onEditText = { if (auto != null) showTextEditDialog = true },
                    onEditAltText = { if (selectedShape != null) showAltTextDialog = true },
                    onDeleteShape = {
                        val id = selectedShape?.id ?: return@PptxBottomEditorChrome
                        if (session.deleteShape(editSlideIndex, id)) {
                            selectedShapeId = null
                            editRevision++
                        }
                    },
                )
            }
        },
        floatingActionButton = {
            AnimatedVisibility(
                visible = !isEditing && chrome.visible && presentation != null && errorMessage == null,
                enter = scaleIn() + fadeIn(),
                exit = scaleOut() + fadeOut(),
            ) {
                FloatingActionButton(
                    onClick = {
                        editSlideIndex = currentSlideIndex
                        selectedShapeId = null
                        isEditing = true
                    },
                    shape = RoundedCornerShape(16.dp),
                    containerColor = MaterialTheme.colorScheme.primaryContainer,
                    contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                ) {
                    Icon(Icons.Filled.Edit, contentDescription = "Edit presentation")
                }
            }
        },
    ) { innerPadding ->
        BoxWithConstraints(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding),
        ) {
            val density = LocalDensity.current
            val spacingPx = with(density) { 5.dp.toPx() }
            val cardWidthPx = with(density) { (maxWidth - 10.dp).toPx().toInt() }.coerceIn(480, 1440)

            when {
                isLoading -> ReaderLoadingBox("Opening presentation...")
                errorMessage != null && isUnsupportedFile -> {
                    Box(
                        modifier = Modifier.fillMaxSize().padding(24.dp),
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
                                Text("Unsupported PowerPoint file", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                                Text(errorMessage.orEmpty(), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                Spacer(Modifier.height(4.dp))
                                FilledTonalButton(onClick = { DocumentIo.openWithExternalApp(context, uri, DocType.PPTX.mime) }) {
                                    Text("Open with another app")
                                }
                            }
                        }
                    }
                }
                errorMessage != null -> ReaderErrorBox(message = errorMessage.orEmpty(), onRetry = { retryKey++ })
                isEditing && presentation != null && editorSession != null && mediaCache != null -> {
                    // Single-slide interactive editor canvas with selection, move, resize & double-tap text edit
                    SlideEditorCanvas(
                        pres = presentation!!,
                        session = editorSession!!,
                        slideIndex = editSlideIndex,
                        slide = loadedEditSlide,
                        revision = editRevision,
                        selectedShapeId = selectedShapeId,
                        targetWidthPx = cardWidthPx,
                        typefaceCache = typefaceCache,
                        mediaCache = mediaCache!!,
                        bitmapCache = bitmapCache,
                        onSelectShape = { selectedShapeId = it },
                        onDoubleTapShape = { shape ->
                            selectedShapeId = shape.id
                            if (shape is PptxShape.AutoShape) showTextEditDialog = true
                        },
                        onCommitTransform = { shapeId, x, y, cx, cy ->
                            editorSession!!.moveOrResizeShape(editSlideIndex, shapeId, x, y, cx, cy)
                            editRevision++
                        },
                    )
                }
                presentation != null && mediaCache != null -> {
                    val pres = presentation!!
                    LazyColumn(
                        state = listState,
                        contentPadding = PaddingValues(horizontal = 5.dp, vertical = 6.dp),
                        verticalArrangement = Arrangement.spacedBy(5.dp),
                        modifier = Modifier
                            .fillMaxSize()
                            .nestedScroll(nestedScroll)
                            .windowInsetsPadding(WindowInsets.navigationBars),
                    ) {
                        items(pres.slides.size, key = { pres.slides[it].slideId }) { index ->
                            val meta = pres.slides[index]
                            ElevatedCard(
                                shape = RoundedCornerShape(4.dp),
                                elevation = CardDefaults.elevatedCardElevation(defaultElevation = 1.dp),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable {
                                        scope.launch {
                                            val s = withContext(Dispatchers.IO) {
                                                PptxDocumentEngine.loadSlideSync(pres, index, editorSession)
                                            }
                                            notesText = s.notesText
                                            if (notesText.isNotBlank()) showNotes = true
                                        }
                                    },
                            ) {
                                Box {
                                    SlideCanvasView(
                                        pres = pres,
                                        slideIndex = index,
                                        targetWidthPx = cardWidthPx,
                                        typefaceCache = typefaceCache,
                                        mediaCache = mediaCache!!,
                                        bitmapCache = bitmapCache,
                                        session = editorSession,
                                        revision = editRevision,
                                        modifier = Modifier.fillMaxWidth(),
                                    )
                                    Surface(
                                        shape = RoundedCornerShape(4.dp),
                                        color = MaterialTheme.colorScheme.surface.copy(alpha = 0.85f),
                                        modifier = Modifier
                                            .align(Alignment.BottomEnd)
                                            .padding(4.dp),
                                    ) {
                                        Text(
                                            text = if (meta.isHidden) "${index + 1} · Hidden" else "${index + 1}",
                                            style = MaterialTheme.typography.labelSmall,
                                            fontWeight = FontWeight.Medium,
                                            modifier = Modifier.padding(horizontal = 5.dp, vertical = 1.dp),
                                        )
                                    }
                                }
                            }
                        }
                    }

                    if (pres.slides.size > 1) {
                        val scrollFraction by remember(pres.slides.size, spacingPx) {
                            derivedStateOf { lazyListScrollFraction(listState, pres.slides.size, spacingPx) }
                        }
                        ReaderArrowScroller(
                            fraction = scrollFraction,
                            label = formatCompactRangeLabel(visibleSlideRange, pres.slides.size, scrollFraction),
                            onScrub = { frac -> listState.scrubToFraction(frac, pres.slides.size, spacingPx) },
                            modifier = Modifier
                                .align(Alignment.CenterEnd)
                                .fillMaxHeight()
                                .padding(vertical = 24.dp, horizontal = 4.dp),
                        )
                    }
                }
            }
        }
    }

    if (showOutline && presentation != null) {
        SlideOutlineSheet(
            slides = presentation!!.slides,
            currentIndex = currentSlideIndex,
            onSelectSlide = { idx ->
                if (isEditing) editSlideIndex = idx
                else scope.launch { listState.animateScrollToItem(idx) }
            },
            onDismiss = { showOutline = false },
        )
    }

    if (showNotes) {
        SpeakerNotesSheet(
            slideNumber = currentSlideIndex + 1,
            notesText = notesText,
            editable = isEditing && editorSession != null,
            onSaveNotes = { updated ->
                editorSession?.updateNotes(editSlideIndex, updated)
                notesText = updated
                editRevision++
            },
            onDismiss = { showNotes = false },
        )
    }

    if (showInsertSheet && editorSession != null) {
        PptxInsertSheet(
            onInsertTextBox = {
                selectedShapeId = editorSession!!.insertTextBox(editSlideIndex)
                editRevision++
            },
            onInsertShape = { prst ->
                selectedShapeId = editorSession!!.insertShape(editSlideIndex, prst)
                editRevision++
            },
            onInsertTable = {
                selectedShapeId = editorSession!!.insertTable(editSlideIndex)
                editRevision++
            },
            onInsertImage = { pickImageLauncher.launch("image/*") },
            onDismiss = { showInsertSheet = false },
        )
    }

    if (showBackgroundDialog && editorSession != null) {
        PptxBackgroundDialog(
            onPickColor = { argb ->
                editorSession!!.setSlideBackground(editSlideIndex, argb)
                editRevision++
            },
            onDismiss = { showBackgroundDialog = false },
        )
    }

    if (showTextEditDialog && editorSession != null) {
        val sh = selectedShape as? PptxShape.AutoShape
        if (sh != null) {
            PptxTextEditDialog(
                initialText = sh.textBody?.plainText.orEmpty(),
                onConfirm = { newText ->
                    editorSession!!.updateShapeText(editSlideIndex, sh.id, newText)
                    editRevision++
                    showTextEditDialog = false
                },
                onDismiss = { showTextEditDialog = false },
            )
        } else {
            showTextEditDialog = false
        }
    }

    if (showAltTextDialog && editorSession != null && selectedShape != null) {
        PptxAltTextDialog(
            initialAltText = selectedShape.altText,
            onConfirm = { newAlt ->
                editorSession!!.updateShapeAltText(editSlideIndex, selectedShape.id, newAlt)
                editRevision++
                showAltTextDialog = false
            },
            onDismiss = { showAltTextDialog = false },
        )
    }

    if (showUnsavedDialog) {
        UnsavedChangesDialog(
            fileName = fileName,
            onSave = { showUnsavedDialog = false; saveDeck(onDone = onBackClick) },
            onDiscard = { showUnsavedDialog = false; onBackClick() },
            onDismiss = { showUnsavedDialog = false },
        )
    }
}

/**
 * Interactive single-slide editor canvas with hit-testing, selection outline,
 * drag-to-move, 44dp bottom-right resize handle, and double-tap text editing.
 */
@Composable
private fun SlideEditorCanvas(
    pres: PptxPresentation,
    session: PptxEditorSession,
    slideIndex: Int,
    slide: PptxSlide?,
    revision: Int,
    selectedShapeId: String?,
    targetWidthPx: Int,
    typefaceCache: OfficeTypefaceCache,
    mediaCache: PptxMediaCache,
    bitmapCache: LruCache<String, Bitmap>,
    onSelectShape: (String?) -> Unit,
    onDoubleTapShape: (PptxShape) -> Unit,
    onCommitTransform: (shapeId: String, x: Double, y: Double, cx: Double, cy: Double) -> Unit,
) {
    val primary = MaterialTheme.colorScheme.primary
    var dragDx by remember(selectedShapeId, revision) { mutableFloatStateOf(0f) }
    var dragDy by remember(selectedShapeId, revision) { mutableFloatStateOf(0f) }
    var resizeDw by remember(selectedShapeId, revision) { mutableFloatStateOf(0f) }
    var resizeDh by remember(selectedShapeId, revision) { mutableFloatStateOf(0f) }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 6.dp, vertical = 12.dp),
        contentAlignment = Alignment.Center,
    ) {
        BoxWithConstraints(
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(pres.aspectRatio),
        ) {
            val density = LocalDensity.current
            val boxW = with(density) { maxWidth.toPx() }.coerceAtLeast(1f)
            val boxH = with(density) { maxHeight.toPx() }.coerceAtLeast(1f)
            val emuPerPxX = pres.slideWidthEmu.toDouble() / boxW
            val emuPerPxY = pres.slideHeightEmu.toDouble() / boxH

            Surface(
                shape = RoundedCornerShape(4.dp),
                shadowElevation = 2.dp,
                modifier = Modifier
                    .fillMaxSize()
                    .pointerInput(slide, boxW, boxH) {
                        detectTapGestures(
                            onTap = { pos ->
                                val s = slide ?: return@detectTapGestures
                                val hit = SlideRenderer.hitTestShape(pres, s, pos.x / boxW, pos.y / boxH)
                                onSelectShape(hit?.id)
                            },
                            onDoubleTap = { pos ->
                                val s = slide ?: return@detectTapGestures
                                val hit = SlideRenderer.hitTestShape(pres, s, pos.x / boxW, pos.y / boxH)
                                if (hit != null) onDoubleTapShape(hit)
                            },
                        )
                    },
            ) {
                SlideCanvasView(
                    pres = pres,
                    slideIndex = slideIndex,
                    targetWidthPx = targetWidthPx,
                    typefaceCache = typefaceCache,
                    mediaCache = mediaCache,
                    bitmapCache = bitmapCache,
                    session = session,
                    revision = revision,
                    modifier = Modifier.fillMaxSize(),
                )
            }

            // Selection bounding box, move drag region, and 44dp resize handle
            val selected = selectedShapeId?.let { id -> slide?.shapes?.firstOrNull { it.id == id } }
            if (selected != null) {
                val t = selected.transform
                val rawX = (t.x / emuPerPxX).toFloat() + dragDx
                val rawY = (t.y / emuPerPxY).toFloat() + dragDy
                val selW = ((t.cx / emuPerPxX).toFloat() + resizeDw).coerceAtLeast(24f)
                val selH = ((t.cy / emuPerPxY).toFloat() + resizeDh).coerceAtLeast(24f)
                val snap = if (dragDx != 0f || dragDy != 0f) {
                    computeSnapGuides(rawX, rawY, selW, selH, boxW, boxH)
                } else {
                    SnapResult(rawX, rawY, null, null)
                }
                val selX = snap.x
                val selY = snap.y

                Canvas(modifier = Modifier.fillMaxSize()) {
                    snap.guideX?.let { gx ->
                        drawLine(
                            color = primary.copy(alpha = 0.85f),
                            start = Offset(gx, 0f),
                            end = Offset(gx, size.height),
                            strokeWidth = 1.5.dp.toPx(),
                            pathEffect = PathEffect.dashPathEffect(floatArrayOf(8f, 6f)),
                        )
                    }
                    snap.guideY?.let { gy ->
                        drawLine(
                            color = primary.copy(alpha = 0.85f),
                            start = Offset(0f, gy),
                            end = Offset(size.width, gy),
                            strokeWidth = 1.5.dp.toPx(),
                            pathEffect = PathEffect.dashPathEffect(floatArrayOf(8f, 6f)),
                        )
                    }
                    drawRect(
                        color = primary,
                        topLeft = Offset(selX, selY),
                        size = Size(selW, selH),
                        style = Stroke(
                            width = 2.dp.toPx(),
                            pathEffect = PathEffect.dashPathEffect(floatArrayOf(10f, 6f)),
                        ),
                    )
                }

                // Drag overlay to move the selected shape
                Box(
                    modifier = Modifier
                        .offset { IntOffset(selX.roundToInt(), selY.roundToInt()) }
                        .size(with(density) { selW.toDp() }, with(density) { selH.toDp() })
                        .pointerInput(selected.id, revision) {
                            detectDragGestures(
                                onDragEnd = {
                                    val finalSnap = computeSnapGuides(
                                        (t.x / emuPerPxX).toFloat() + dragDx,
                                        (t.y / emuPerPxY).toFloat() + dragDy,
                                        (t.cx / emuPerPxX).toFloat(),
                                        (t.cy / emuPerPxY).toFloat(),
                                        boxW,
                                        boxH,
                                    )
                                    val newX = finalSnap.x * emuPerPxX
                                    val newY = finalSnap.y * emuPerPxY
                                    dragDx = 0f; dragDy = 0f
                                    onCommitTransform(selected.id, newX, newY, t.cx, t.cy)
                                },
                                onDragCancel = { dragDx = 0f; dragDy = 0f },
                            ) { change, amt ->
                                change.consume()
                                dragDx += amt.x
                                dragDy += amt.y
                            }
                        },
                )

                // 44dp touch-target corner resize handle (bottom-right)
                val handleOffsetPx = with(density) { 22.dp.roundToPx() }
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .offset {
                            IntOffset(
                                x = (selX + selW).roundToInt() - handleOffsetPx,
                                y = (selY + selH).roundToInt() - handleOffsetPx,
                            )
                        }
                        .size(44.dp)
                        .pointerInput(selected.id, revision) {
                            detectDragGestures(
                                onDragEnd = {
                                    val newCx = (t.cx + resizeDw * emuPerPxX).coerceAtLeast(100_000.0)
                                    val newCy = (t.cy + resizeDh * emuPerPxY).coerceAtLeast(100_000.0)
                                    resizeDw = 0f; resizeDh = 0f
                                    onCommitTransform(selected.id, t.x, t.y, newCx, newCy)
                                },
                                onDragCancel = { resizeDw = 0f; resizeDh = 0f },
                            ) { change, amt ->
                                change.consume()
                                resizeDw += amt.x
                                resizeDh += amt.y
                            }
                        },
                ) {
                    Surface(
                        shape = CircleShape,
                        color = primary,
                        contentColor = MaterialTheme.colorScheme.onPrimary,
                        shadowElevation = 3.dp,
                        modifier = Modifier.size(22.dp),
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(Icons.Filled.OpenInFull, contentDescription = "Resize shape", modifier = Modifier.size(13.dp))
                        }
                    }
                }
            }
        }
    }
}

internal data class SnapResult(
    val x: Float,
    val y: Float,
    val guideX: Float?,
    val guideY: Float?,
)

/** Snaps a dragged shape to slide center or edges when within [thresholdRatio] of slide size. */
internal fun computeSnapGuides(
    x: Float,
    y: Float,
    w: Float,
    h: Float,
    slideW: Float,
    slideH: Float,
    thresholdRatio: Float = 0.02f,
): SnapResult {
    val tolX = slideW * thresholdRatio
    val tolY = slideH * thresholdRatio
    var outX = x
    var outY = y
    var gx: Float? = null
    var gy: Float? = null

    val centerX = x + w / 2f
    val slideMidX = slideW / 2f
    when {
        kotlin.math.abs(centerX - slideMidX) <= tolX -> { outX = slideMidX - w / 2f; gx = slideMidX }
        kotlin.math.abs(x) <= tolX -> { outX = 0f; gx = 0f }
        kotlin.math.abs((x + w) - slideW) <= tolX -> { outX = slideW - w; gx = slideW }
    }

    val centerY = y + h / 2f
    val slideMidY = slideH / 2f
    when {
        kotlin.math.abs(centerY - slideMidY) <= tolY -> { outY = slideMidY - h / 2f; gy = slideMidY }
        kotlin.math.abs(y) <= tolY -> { outY = 0f; gy = 0f }
        kotlin.math.abs((y + h) - slideH) <= tolY -> { outY = slideH - h; gy = slideH }
    }

    return SnapResult(outX, outY, gx, gy)
}
