@file:OptIn(ExperimentalMaterial3Api::class, ExperimentalMaterial3ExpressiveApi::class)

package com.bhuvan.dox.ui.reader

import android.annotation.SuppressLint
import android.content.Context
import kotlin.math.roundToInt
import androidx.compose.animation.scaleOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.fadeIn
import androidx.compose.animation.AnimatedVisibility
import android.content.pm.ApplicationInfo
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.util.Base64
import android.view.ViewGroup
import android.webkit.JavascriptInterface
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Toc
import androidx.compose.material.icons.filled.Analytics
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Contrast
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.SaveAs
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.bhuvan.dox.ui.settings.SettingsViewModel
import com.bhuvan.dox.ui.theme.surfaceRowColor
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference

private const val DOCX_MIME =
    "application/vnd.openxmlformats-officedocument.wordprocessingml.document"
private const val ASSET_HOST = "appassets.androidplatform.net"

private data class SuperDocUiSnapshot(
    val dirty: Boolean = false,
    val canUndo: Boolean = false,
    val canRedo: Boolean = false,
    val bold: Boolean = false,
    val italic: Boolean = false,
    val underline: Boolean = false,
    val strikethrough: Boolean = false,
    val bulletList: Boolean = false,
    val numberedList: Boolean = false,
    val textAlign: DocTextAlign = DocTextAlign.LEFT,
    val fontSizeSp: Float? = null,
    val style: DocParagraphStyle = DocParagraphStyle.NORMAL,
    val inTable: Boolean = false,
    val pageCount: Int = 1,
)

private data class WebOutlineItem(
    val id: String,
    val title: String,
    val styleLabel: String,
)

@SuppressLint("SetJavaScriptEnabled")
@Composable
fun DocxReaderScreen(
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
    val systemDark = isSystemInDarkTheme()

    DisposableEffect(view, settings.keepScreenOn) {
        val prev = view.keepScreenOn
        if (settings.keepScreenOn) view.keepScreenOn = true
        onDispose { view.keepScreenOn = prev }
    }

    var isLoading by remember { mutableStateOf(true) }
    var loadError by remember { mutableStateOf<String?>(null) }
    var reloadKey by remember { mutableIntStateOf(0) }
    var htmlReady by remember { mutableStateOf(false) }

    var isEditing by remember { mutableStateOf(initialWriteMode) }
    var appliedDefaultEditMode by remember { mutableStateOf(false) }
    LaunchedEffect(settings.openInEditMode) {
        if (!appliedDefaultEditMode && !initialWriteMode && settings.openInEditMode) {
            isEditing = true
            appliedDefaultEditMode = true
        }
    }

    var printLayout by remember(settings.docxPrintLayout) { mutableStateOf(settings.docxPrintLayout) }
    var darkPaper by remember(settings.docxDarkPaper, systemDark) {
        mutableStateOf(settings.docxDarkPaper && systemDark)
    }
    val textScale = settings.docxFontScalePercent.coerceIn(75, 160)

    var uiSnapshot by remember { mutableStateOf(SuperDocUiSnapshot()) }
    var isSaving by remember { mutableStateOf(false) }

    var formatPanelOpen by remember { mutableStateOf(false) }
    var showInsertSheet by remember { mutableStateOf(false) }
    var showLinkDialog by remember { mutableStateOf(false) }
    var showTableDialog by remember { mutableStateOf(false) }
    var showUnsavedDialog by remember { mutableStateOf(false) }

    var wordCountStats by remember { mutableStateOf<DocStats?>(null) }
    var outlineItems by remember { mutableStateOf<List<WebOutlineItem>?>(null) }

    var findVisible by remember { mutableStateOf(false) }
    var findQuery by remember { mutableStateOf("") }
    var replaceQuery by remember { mutableStateOf("") }
    var caseSensitive by remember { mutableStateOf(false) }
    var searchTotal by remember { mutableIntStateOf(0) }
    var searchActiveIndex by remember { mutableIntStateOf(0) }

    val docBytesRef = remember(uriString) { AtomicReference(ByteArray(0)) }
    val pendingExports = remember { ConcurrentHashMap<Int, CompletableDeferred<Result<ByteArray>>>() }
    val exportBuffers = remember { ConcurrentHashMap<Int, ByteArrayOutputStream>() }
    val exportSeq = remember { AtomicInteger(1) }
    val mainHandler = remember { Handler(Looper.getMainLooper()) }

    val webViewRef = remember { mutableStateOf<WebView?>(null) }

    fun evalJs(script: String) {
        webViewRef.value?.evaluateJavascript(script, null)
    }

    fun execCmd(cmdId: String, argJson: String? = null) {
        val quotedId = JSONObject.quote(cmdId)
        if (argJson == null) {
            evalJs("window.dox && window.dox.exec($quotedId);")
        } else {
            val quotedArg = JSONObject.quote(argJson)
            evalJs("window.dox && window.dox.exec($quotedId, $quotedArg);")
        }
    }

    suspend fun exportDocxBytes(): Result<ByteArray> {
        val webView = webViewRef.value
            ?: return Result.failure(IllegalStateException("Editor is not ready."))
        val reqId = exportSeq.getAndIncrement()
        val deferred = CompletableDeferred<Result<ByteArray>>()
        pendingExports[reqId] = deferred
        withContext(Dispatchers.Main) {
            webView.evaluateJavascript("window.dox && window.dox.exportDocx($reqId);", null)
        }
        return deferred.await()
    }

    fun toast(msg: String) = Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()

    // Very old "Android System WebView" builds can't lay out SuperDoc pages accurately.
    LaunchedEffect(Unit) {
        val major = WebView.getCurrentWebViewPackage()?.versionName
            ?.substringBefore('.')?.toIntOrNull()
        if (major != null && major < 110) {
            toast("Android System WebView is outdated (v$major). Update it in the Play Store for accurate Word rendering.")
        }
    }

    fun performSave(silent: Boolean = false, onSuccess: () -> Unit = {}) {
        if (isSaving) return
        scope.launch {
            isSaving = true
            exportDocxBytes()
                .onSuccess { bytes ->
                    val writeRes = withContext(Dispatchers.IO) {
                        runCatching {
                            val resolver = context.contentResolver
                            val out = try {
                                resolver.openOutputStream(uri, "wt")
                                    ?: resolver.openOutputStream(uri, "w")
                                    ?: error("Storage provider refused write access.")
                            } catch (_: IllegalArgumentException) {
                                resolver.openOutputStream(uri, "w")
                                    ?: error("Storage provider refused write access.")
                            }
                            out.use {
                                it.write(bytes)
                                it.flush()
                            }
                        }
                    }
                    writeRes
                        .onSuccess {
                            docBytesRef.set(bytes)
                            evalJs("window.dox && window.dox.markSaved();")
                            onSavedMetadataRefresh()
                            if (!silent) toast("Saved")
                            onSuccess()
                        }
                        .onFailure { err ->
                            toast(err.message ?: "Save failed. File may be read-only.")
                        }
                }
                .onFailure { err ->
                    toast(err.message ?: "Failed to export document.")
                }
            isSaving = false
        }
    }

    // Auto-save debounced when enabled in General settings
    LaunchedEffect(uiSnapshot.dirty, settings.autoSave) {
        if (settings.autoSave && uiSnapshot.dirty) {
            delay(2_000L)
            if (uiSnapshot.dirty) {
                performSave(silent = true)
            }
        }
    }

    // Read file bytes on IO and initialize SuperDoc inside WebView once HTML is loaded
    LaunchedEffect(uriString, reloadKey, htmlReady) {
        if (!htmlReady) return@LaunchedEffect
        isLoading = true
        loadError = null
        val bytesRes = withContext(Dispatchers.IO) {
            runCatching {
                context.contentResolver.openInputStream(uri)?.use { it.readBytes() }
                    ?: error("Unable to open Word file.")
            }
        }
        bytesRes
            .onSuccess { bytes ->
                if (bytes.isNotEmpty() &&
                    (bytes.size < 4 || bytes[0] != 0x50.toByte() || bytes[1] != 0x4B.toByte())
                ) {
                    loadError = "Legacy binary .doc or encrypted files aren't supported. Use a .docx file."
                    isLoading = false
                    return@onSuccess
                }
                docBytesRef.set(bytes)
                val cfg = JSONObject().apply {
                    put("fileName", fileName)
                    put("isEmpty", bytes.isEmpty())
                    put("mode", if (isEditing) "editing" else "viewing")
                    put("layout", if (printLayout) "print" else "web")
                    put("darkPaper", darkPaper)
                    put("textScale", textScale)
                }
                evalJs("window.dox && window.dox.init($cfg);")
            }
            .onFailure { err ->
                loadError = err.message ?: "Unable to read Word file."
                isLoading = false
            }
    }

    // Sync runtime mode/layout/theme/scale toggles into SuperDoc
    LaunchedEffect(isEditing, htmlReady, isLoading) {
        if (htmlReady && !isLoading) {
            evalJs("window.dox && window.dox.setMode(${JSONObject.quote(if (isEditing) "editing" else "viewing")});")
        }
    }
    LaunchedEffect(printLayout, htmlReady, isLoading) {
        if (htmlReady && !isLoading) {
            evalJs("window.dox && window.dox.setLayout(${JSONObject.quote(if (printLayout) "print" else "web")});")
        }
    }
    LaunchedEffect(darkPaper, htmlReady) {
        if (htmlReady) {
            evalJs("window.dox && window.dox.setDarkPaper($darkPaper);")
        }
    }
    LaunchedEffect(textScale, htmlReady) {
        if (htmlReady) {
            evalJs("window.dox && window.dox.setTextScale($textScale);")
        }
    }

    val saveAsLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument(DOCX_MIME),
    ) { destUri ->
        if (destUri != null) {
            scope.launch {
                isSaving = true
                exportDocxBytes()
                    .onSuccess { bytes ->
                        val res = withContext(Dispatchers.IO) {
                            runCatching {
                                context.contentResolver.openOutputStream(destUri, "wt")
                                    ?: context.contentResolver.openOutputStream(destUri, "w")
                                    ?: error("Cannot write destination file.")
                            }.mapCatching { out ->
                                out.use {
                                    it.write(bytes)
                                    it.flush()
                                }
                            }
                        }
                        res.onSuccess { toast("Saved a copy") }
                            .onFailure { toast(it.message ?: "Couldn't save copy") }
                    }
                    .onFailure { toast(it.message ?: "Export failed") }
                isSaving = false
            }
        }
    }

    val insertImageLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument(),
    ) { imgUri ->
        if (imgUri != null) {
            scope.launch {
                val payload = withContext(Dispatchers.IO) {
                    runCatching {
                        val bytes = context.contentResolver.openInputStream(imgUri)?.use { it.readBytes() }
                            ?: error("Cannot read image")
                        val mime = context.contentResolver.getType(imgUri) ?: "image/png"
                        val b64 = Base64.encodeToString(bytes, Base64.NO_WRAP)
                        b64 to mime
                    }.getOrNull()
                }
                if (payload != null) {
                    evalJs(
                        "window.dox && window.dox.insertImageBase64(${JSONObject.quote(payload.first)}, ${JSONObject.quote(payload.second)});",
                    )
                } else {
                    toast("Unsupported or unreadable image")
                }
            }
        }
    }

    fun handleBack() {
        when {
            formatPanelOpen -> formatPanelOpen = false
            findVisible -> {
                findVisible = false
                evalJs("window.dox && window.dox.searchClear();")
            }
            uiSnapshot.dirty -> {
                if (settings.autoSave) {
                    performSave(silent = true, onSuccess = onBackClick)
                } else {
                    showUnsavedDialog = true
                }
            }
            else -> onBackClick()
        }
    }

    BackHandler(enabled = formatPanelOpen || findVisible || uiSnapshot.dirty) { handleBack() }

    val backdropColor = if (printLayout) {
        MaterialTheme.colorScheme.surfaceContainerLowest
    } else if (darkPaper) {
        Color(0xFF1E1F22)
    } else {
        Color.White
    }

    // The editing toolbar replaces the reading top bar once the document has loaded.
    val showEditBar = isEditing && !isLoading && loadError == null

    // Reading mode: the top bar and the edit button slide away while you scroll down the document
    // and come back when you scroll up (like Google Docs). Editing keeps everything on screen.
    val chrome = rememberChromeVisibility()
    val barVisible = chrome.visible || findVisible || isLoading || loadError != null || isEditing
    var docScrollFraction by remember { mutableFloatStateOf(0f) }
    LaunchedEffect(isEditing) { chrome.show() }

    // The reading top bar floats over the page instead of pushing it down, so the page needs
    // blank space at its top (64dp, the bar's height) until you scroll past it.
    LaunchedEffect(isLoading, showEditBar, htmlReady) {
        if (!isLoading) {
            evalJs("window.dox && window.dox.setTopInset(${if (showEditBar) 0 else 64});")
        }
    }

    Scaffold(
        containerColor = backdropColor,
        topBar = {
            if (showEditBar) {
                GoogleDocsEditTopBar(
                    title = fileName,
                    hasUnsavedChanges = uiSnapshot.dirty,
                    isSaving = isSaving,
                    canUndo = uiSnapshot.canUndo,
                    canRedo = uiSnapshot.canRedo,
                    formatPanelOpen = formatPanelOpen,
                    onDoneEditing = {
                        formatPanelOpen = false
                        isEditing = false
                        if (settings.autoSave && uiSnapshot.dirty) {
                            performSave(silent = true)
                        }
                    },
                    onUndo = { execCmd("undo") },
                    onRedo = { execCmd("redo") },
                    onToggleFormatPanel = { formatPanelOpen = !formatPanelOpen },
                    onOpenInsertSheet = { showInsertSheet = true },
                    onSaveClick = { performSave() },
                    onOpenFind = {
                        findVisible = !findVisible
                        if (!findVisible) evalJs("window.dox && window.dox.searchClear();")
                    },
                    onOpenOutline = { evalJs("window.dox && window.dox.requestOutline();") },
                    onOpenWordCount = { evalJs("window.dox && window.dox.requestWordCount();") },
                    printLayout = printLayout,
                    onTogglePrintLayout = {
                        val next = !printLayout
                        printLayout = next
                        settingsViewModel.setDocxPrintLayout(next)
                    },
                    darkPaper = darkPaper,
                    onToggleDarkPaper = {
                        val next = !darkPaper
                        darkPaper = next
                        settingsViewModel.setDocxDarkPaper(next)
                    },
                    onSaveAs = { saveAsLauncher.launch(fileName) },
                    onShare = { DocumentIo.shareDocument(context, uri, DOCX_MIME, fileName) },
                )
            }
        },
        floatingActionButton = {
            AnimatedVisibility(
                visible = !isLoading && loadError == null && !isEditing && barVisible,
                enter = scaleIn() + fadeIn(),
                exit = scaleOut() + fadeOut(),
            ) {
                FloatingActionButton(
                    onClick = { isEditing = true },
                    containerColor = MaterialTheme.colorScheme.primaryContainer,
                    contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                    shape = RoundedCornerShape(16.dp),
                    modifier = Modifier.navigationBarsPadding(),
                ) {
                    Icon(Icons.Filled.Edit, contentDescription = "Edit document")
                }
            }
        },
        bottomBar = {
            if (!isLoading && loadError == null && isEditing) {
                val activeFormat = DocCharFormatting(
                    bold = uiSnapshot.bold,
                    italic = uiSnapshot.italic,
                    underline = uiSnapshot.underline,
                    strikethrough = uiSnapshot.strikethrough,
                    fontSizeSp = uiSnapshot.fontSizeSp,
                )
                val activeParagraph = DocParagraph(
                    id = 0L,
                    style = uiSnapshot.style,
                    align = uiSnapshot.textAlign,
                    listType = when {
                        uiSnapshot.bulletList -> DocListType.BULLET
                        uiSnapshot.numberedList -> DocListType.NUMBER
                        else -> DocListType.NONE
                    },
                )
                GoogleDocsBottomEditorChrome(
                    activeFormat = activeFormat,
                    activeParagraph = activeParagraph,
                    formatPanelOpen = formatPanelOpen,
                    onCloseFormatPanel = { formatPanelOpen = false },
                    onOpenFormatPanel = { formatPanelOpen = true },
                    onToggleBold = { execCmd("bold") },
                    onToggleItalic = { execCmd("italic") },
                    onToggleUnderline = { execCmd("underline") },
                    onToggleStrikethrough = { execCmd("strikethrough") },
                    onToggleSubscript = {},
                    onToggleSuperscript = {},
                    onSelectTextColor = { argb ->
                        val hex = argb?.let { String.format("#%06X", it and 0xFFFFFF) }
                        execCmd("text-color", hex ?: "null")
                    },
                    onSelectHighlightColor = { argb ->
                        val hex = argb?.let { String.format("#%06X", it and 0xFFFFFF) }
                        execCmd("highlight-color", hex ?: "null")
                    },
                    onChangeFontSizeDelta = { delta ->
                        execCmd(if (delta > 0) "grow-font" else "shrink-font")
                    },
                    onClearFormatting = { execCmd("clear-formatting") },
                    onSelectStyle = { style -> execCmd("linked-style", style.wordStyleId) },
                    onSelectAlign = { align ->
                        val alignName = when (align) {
                            DocTextAlign.LEFT -> "left"
                            DocTextAlign.CENTER -> "center"
                            DocTextAlign.RIGHT -> "right"
                            DocTextAlign.JUSTIFY -> "justify"
                        }
                        execCmd("text-align", alignName)
                    },
                    onToggleListType = { listType ->
                        when (listType) {
                            DocListType.BULLET -> execCmd("bullet-list")
                            DocListType.NUMBER -> execCmd("numbered-list")
                            DocListType.CHECKLIST -> execCmd("bullet-list")
                            DocListType.NONE -> Unit
                        }
                    },
                    onChangeIndent = { delta ->
                        execCmd(if (delta > 0) "indent-increase" else "indent-decrease")
                    },
                    onSelectLineSpacing = { spacing ->
                        execCmd("line-height", spacing.toString())
                    },
                )
            }
        },
    ) { padding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(bottom = padding.calculateBottomPadding()),
        ) {
            // Layer 1: the document. It starts under the status bar (or the edit toolbar) and
            // never changes size when the top bar hides, so the page doesn't re-layout.
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(top = padding.calculateTopPadding()),
            ) {
                if (loadError != null) {
                    ReaderErrorBox(
                        message = loadError!!,
                        onRetry = {
                            htmlReady = false
                            reloadKey++
                            webViewRef.value?.loadUrl("https://$ASSET_HOST/assets/superdoc/editor.html")
                        },
                    )
                } else {
                    AndroidView(
                        modifier = Modifier.fillMaxSize(),
                        factory = { ctx ->
                            createSuperDocWebView(
                                context = ctx,
                                docBytesRef = docBytesRef,
                                onHtmlLoaded = {
                                    mainHandler.post { htmlReady = true }
                                },
                                onReady = {
                                    mainHandler.post { isLoading = false }
                                },
                                onError = { err ->
                                    mainHandler.post {
                                        loadError = err
                                        isLoading = false
                                    }
                                },
                                onStateChanged = { jsonStr ->
                                    mainHandler.post {
                                        uiSnapshot = parseSnapshot(jsonStr)
                                    }
                                },
                                onSearchChanged = { jsonStr ->
                                    mainHandler.post {
                                        runCatching {
                                            val obj = JSONObject(jsonStr)
                                            searchTotal = obj.optInt("total", 0)
                                            searchActiveIndex = obj.optInt("activeIndex", 0)
                                        }
                                    }
                                },
                                onWordCount = { jsonStr ->
                                    mainHandler.post {
                                        runCatching {
                                            val obj = JSONObject(jsonStr)
                                            wordCountStats = DocStats(
                                                words = obj.optInt("words", 0),
                                                characters = obj.optInt("characters", 0),
                                                charactersNoSpaces = obj.optInt("charactersNoSpaces", 0),
                                                paragraphs = obj.optInt("paragraphs", 0),
                                                sections = obj.optInt("sections", 1),
                                            )
                                        }
                                    }
                                },
                                onOutline = { jsonStr ->
                                    mainHandler.post {
                                        runCatching {
                                            val arr = JSONArray(jsonStr)
                                            outlineItems = List(arr.length()) { i ->
                                                val item = arr.getJSONObject(i)
                                                WebOutlineItem(
                                                    id = item.optString("id"),
                                                    title = item.optString("title"),
                                                    styleLabel = item.optString("style"),
                                                )
                                            }
                                        }
                                    }
                                },
                                onExportStart = { reqId ->
                                    exportBuffers[reqId] = ByteArrayOutputStream()
                                },
                                onExportChunk = { reqId, b64 ->
                                    val chunk = Base64.decode(b64, Base64.DEFAULT)
                                    exportBuffers[reqId]?.write(chunk)
                                },
                                onExportComplete = { reqId ->
                                    val bytes = exportBuffers.remove(reqId)?.toByteArray() ?: ByteArray(0)
                                    pendingExports.remove(reqId)?.complete(Result.success(bytes))
                                },
                                onExportError = { reqId, err ->
                                    exportBuffers.remove(reqId)
                                    pendingExports.remove(reqId)
                                        ?.complete(Result.failure(IllegalStateException(err)))
                                },
                            ).also { webView ->
                                webViewRef.value = webView
                                webView.setOnScrollChangeListener { v, _, scrollY, _, oldScrollY ->
                                    chrome.onScroll(
                                        dy = (scrollY - oldScrollY).toFloat(),
                                        atTop = scrollY < 12,
                                    )
                                    (v as? DoxWebView)?.let { docScrollFraction = it.scrollFraction() }
                                }
                                webView.loadUrl("https://$ASSET_HOST/assets/superdoc/editor.html")
                            }
                        },
                    )

                    if (!isEditing && uiSnapshot.pageCount > 1) {
                        val pageNow = ((docScrollFraction * (uiSnapshot.pageCount - 1)).roundToInt() + 1)
                            .coerceIn(1, uiSnapshot.pageCount)
                        ReaderArrowScroller(
                            fraction = docScrollFraction,
                            label = "$pageNow / ${uiSnapshot.pageCount}",
                            onScrub = { f -> (webViewRef.value as? DoxWebView)?.scrubTo(f) },
                            modifier = Modifier
                                .align(Alignment.CenterEnd)
                                .fillMaxHeight()
                                .padding(top = 76.dp, bottom = 104.dp, end = 4.dp),
                        )
                    }

                    if (isLoading) {
                        ReaderLoadingBox("Rendering $fileName...")
                    }
                }
            }

            // Layer 2: floating chrome. The reading top bar and the find bar sit over the page.
            Column(
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .padding(top = if (showEditBar) padding.calculateTopPadding() else 0.dp),
            ) {
                if (!showEditBar) {
                    HideOnScrollTopBar(visible = barVisible, resizeLayout = false) {
                    ReaderTopBar(
                        windowInsets = WindowInsets(0, 0, 0, 0),
                        title = fileName,
                        subtitle = buildString {
                            if (isSaving) append("Saving... · ")
                            else if (uiSnapshot.dirty) append("Unsaved · ")
                            append("${uiSnapshot.pageCount} ${if (uiSnapshot.pageCount == 1) "page" else "pages"}")
                        },
                        onBackClick = ::handleBack,
                        isFavourite = isFavourite,
                        onToggleFavourite = onToggleFavourite,
                        isEditing = false,
                        canEdit = false,
                        hasUnsavedChanges = uiSnapshot.dirty,
                        isSaving = isSaving,
                        onSaveClick = { performSave() },
                        overflowMenuItems = { dismiss ->
                            DropdownMenuItem(
                                leadingIcon = { Icon(Icons.Filled.Edit, contentDescription = null) },
                                text = { Text("Edit document") },
                                onClick = { dismiss(); isEditing = true },
                            )
                            DropdownMenuItem(
                                leadingIcon = { Icon(Icons.Filled.Search, contentDescription = null) },
                                text = { Text(if (findVisible) "Hide find bar" else "Find in file") },
                                onClick = {
                                    dismiss()
                                    findVisible = !findVisible
                                    if (!findVisible) evalJs("window.dox && window.dox.searchClear();")
                                },
                            )
                            DropdownMenuItem(
                                leadingIcon = { Icon(Icons.AutoMirrored.Filled.Toc, contentDescription = null) },
                                text = { Text("Document outline") },
                                onClick = {
                                    dismiss()
                                    evalJs("window.dox && window.dox.requestOutline();")
                                },
                            )
                            DropdownMenuItem(
                                leadingIcon = { Icon(Icons.Filled.Analytics, contentDescription = null) },
                                text = { Text("Word count") },
                                onClick = {
                                    dismiss()
                                    evalJs("window.dox && window.dox.requestWordCount();")
                                },
                            )
                            HorizontalDivider(modifier = Modifier.padding(vertical = 4.dp))
                            DropdownMenuItem(
                                leadingIcon = { Icon(Icons.Filled.Description, contentDescription = null) },
                                text = { Text("Print layout") },
                                trailingIcon = {
                                    if (printLayout) Icon(Icons.Filled.Check, contentDescription = null)
                                },
                                onClick = {
                                    dismiss()
                                    val next = !printLayout
                                    printLayout = next
                                    settingsViewModel.setDocxPrintLayout(next)
                                },
                            )
                            DropdownMenuItem(
                                leadingIcon = { Icon(Icons.Filled.Contrast, contentDescription = null) },
                                text = { Text(if (darkPaper) "View in light theme" else "View in dark theme") },
                                onClick = {
                                    dismiss()
                                    val next = !darkPaper
                                    darkPaper = next
                                    settingsViewModel.setDocxDarkPaper(next)
                                },
                            )
                            HorizontalDivider(modifier = Modifier.padding(vertical = 4.dp))
                            DropdownMenuItem(
                                leadingIcon = { Icon(Icons.Filled.SaveAs, contentDescription = null) },
                                text = { Text("Save a copy") },
                                onClick = { dismiss(); saveAsLauncher.launch(fileName) },
                            )
                            DropdownMenuItem(
                                leadingIcon = { Icon(Icons.Filled.Share, contentDescription = null) },
                                text = { Text("Share") },
                                onClick = {
                                    dismiss()
                                    DocumentIo.shareDocument(context, uri, DOCX_MIME, fileName)
                                },
                            )
                        },
                    )
                    }
                }
            FindInFileBar(
                visible = findVisible,
                query = findQuery,
                onQueryChange = { q ->
                    findQuery = q
                    evalJs("window.dox && window.dox.searchFind(${JSONObject.quote(q)}, $caseSensitive);")
                },
                currentMatchIndex = searchActiveIndex,
                totalMatches = searchTotal,
                caseSensitive = caseSensitive,
                onToggleCaseSensitive = {
                    val next = !caseSensitive
                    caseSensitive = next
                    evalJs("window.dox && window.dox.searchFind(${JSONObject.quote(findQuery)}, $next);")
                },
                onPrevMatch = { evalJs("window.dox && window.dox.searchPrev();") },
                onNextMatch = { evalJs("window.dox && window.dox.searchNext();") },
                onClose = {
                    findVisible = false
                    evalJs("window.dox && window.dox.searchClear();")
                },
                allowReplace = isEditing,
                replaceQuery = replaceQuery,
                onReplaceQueryChange = { replaceQuery = it },
                onReplaceCurrent = {
                    evalJs("window.dox && window.dox.searchReplace(${JSONObject.quote(replaceQuery)});")
                },
                onReplaceAll = {
                    evalJs("window.dox && window.dox.searchReplaceAll(${JSONObject.quote(replaceQuery)});")
                },
            )
            }
        }
    }

    DisposableEffect(Unit) {
        onDispose {
            webViewRef.value?.let { wv ->
                wv.removeJavascriptInterface("AndroidBridge")
                wv.destroy()
            }
            webViewRef.value = null
        }
    }

    if (showInsertSheet) {
        GoogleDocsInsertSheet(
            onInsertLink = { showLinkDialog = true },
            onInsertImage = { insertImageLauncher.launch(arrayOf("image/*")) },
            onInsertTable = { showTableDialog = true },
            onInsertHorizontalRule = { toast("Use Borders in desktop Word for horizontal rules") },
            onInsertPageBreak = { toast("Use Enter / Print layout spacing for page breaks") },
            onDismiss = { showInsertSheet = false },
        )
    }

    if (showLinkDialog) {
        InsertLinkDialog(
            initialText = "",
            initialUrl = "",
            onConfirm = { label, url ->
                val obj = JSONObject().apply {
                    put("href", url)
                    put("text", label)
                }
                execCmd("link", obj.toString())
                showLinkDialog = false
            },
            onDismiss = { showLinkDialog = false },
        )
    }

    if (showTableDialog) {
        InsertTableDialog(
            onConfirm = { rows, cols ->
                val obj = JSONObject().apply {
                    put("rows", rows)
                    put("columns", cols)
                }
                execCmd("table-insert", obj.toString())
                showTableDialog = false
            },
            onDismiss = { showTableDialog = false },
        )
    }

    wordCountStats?.let { stats ->
        WordCountDialog(
            stats = stats,
            onDismiss = { wordCountStats = null },
        )
    }

    outlineItems?.let { items ->
        ModalBottomSheet(onDismissRequest = { outlineItems = null }) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp)
                    .padding(bottom = 28.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Text(
                    text = "Document outline",
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp),
                )
                if (items.isEmpty()) {
                    Text(
                        text = "Headings and titles in this document will appear here for quick navigation.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 12.dp),
                    )
                } else {
                    items.forEach { entry ->
                        Surface(
                            shape = MaterialTheme.shapes.large,
                            color = MaterialTheme.colorScheme.surfaceRowColor(),
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(MaterialTheme.shapes.large)
                                .clickable {
                                    outlineItems = null
                                    evalJs("window.dox && window.dox.scrollToOutline(${JSONObject.quote(entry.id)});")
                                },
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                Text(
                                    text = entry.styleLabel.uppercase(),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.primary,
                                    fontWeight = FontWeight.Bold,
                                )
                                Text(
                                    text = entry.title,
                                    style = MaterialTheme.typography.bodyMedium,
                                    fontWeight = FontWeight.Medium,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                    }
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

private fun parseSnapshot(jsonStr: String): SuperDocUiSnapshot = runCatching {
    val obj = JSONObject(jsonStr)
    val align = when (obj.optString("textAlign", "left").lowercase()) {
        "center" -> DocTextAlign.CENTER
        "right", "end" -> DocTextAlign.RIGHT
        "justify", "both" -> DocTextAlign.JUSTIFY
        else -> DocTextAlign.LEFT
    }
    val style = DocParagraphStyle.fromWordStyleId(obj.optString("styleId", "Normal"))
    SuperDocUiSnapshot(
        dirty = obj.optBoolean("dirty", false),
        canUndo = obj.optBoolean("canUndo", false),
        canRedo = obj.optBoolean("canRedo", false),
        bold = obj.optBoolean("bold", false),
        italic = obj.optBoolean("italic", false),
        underline = obj.optBoolean("underline", false),
        strikethrough = obj.optBoolean("strikethrough", false),
        bulletList = obj.optBoolean("bulletList", false),
        numberedList = obj.optBoolean("numberedList", false),
        textAlign = align,
        fontSizeSp = if (obj.has("fontSize") && !obj.isNull("fontSize")) {
            obj.optDouble("fontSize").toFloat()
        } else {
            null
        },
        style = style,
        inTable = obj.optBoolean("inTable", false),
        pageCount = obj.optInt("pageCount", 1).coerceAtLeast(1),
    )
}.getOrDefault(SuperDocUiSnapshot())

@SuppressLint("SetJavaScriptEnabled")
private fun createSuperDocWebView(
    context: Context,
    docBytesRef: AtomicReference<ByteArray>,
    onHtmlLoaded: () -> Unit,
    onReady: () -> Unit,
    onError: (String) -> Unit,
    onStateChanged: (String) -> Unit,
    onSearchChanged: (String) -> Unit,
    onWordCount: (String) -> Unit,
    onOutline: (String) -> Unit,
    onExportStart: (Int) -> Unit,
    onExportChunk: (Int, String) -> Unit,
    onExportComplete: (Int) -> Unit,
    onExportError: (Int, String) -> Unit,
): WebView {
    val corsHeaders = mapOf(
        "Access-Control-Allow-Origin" to "*",
        "Cache-Control" to "no-store",
    )

    val bridge = object {
        @JavascriptInterface
        fun onHtmlLoaded() = onHtmlLoaded()

        @JavascriptInterface
        fun onReady() = onReady()

        @JavascriptInterface
        fun onError(msg: String) = onError(msg)

        @JavascriptInterface
        fun onStateChanged(json: String) = onStateChanged(json)

        @JavascriptInterface
        fun onSearchChanged(json: String) = onSearchChanged(json)

        @JavascriptInterface
        fun onWordCount(json: String) = onWordCount(json)

        @JavascriptInterface
        fun onOutline(json: String) = onOutline(json)

        @JavascriptInterface
        fun onExportStart(reqId: Int) = onExportStart(reqId)

        @JavascriptInterface
        fun onExportChunk(reqId: Int, b64: String) = onExportChunk(reqId, b64)

        @JavascriptInterface
        fun onExportComplete(reqId: Int) = onExportComplete(reqId)

        @JavascriptInterface
        fun onExportError(reqId: Int, err: String) = onExportError(reqId, err)
    }

    return DoxWebView(context).apply {
        layoutParams = ViewGroup.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.MATCH_PARENT,
        )
        setBackgroundColor(android.graphics.Color.TRANSPARENT)
        settings.javaScriptEnabled = true
        settings.domStorageEnabled = true
        settings.builtInZoomControls = true
        settings.displayZoomControls = false
        settings.useWideViewPort = true
        settings.loadWithOverviewMode = true
        settings.allowFileAccess = false
        settings.allowContentAccess = false
        // Ignore the phone's "Font size" setting. Otherwise text is scaled inside fixed-size pages,
        // which moves line breaks, page breaks and header/footer positions away from the real document.
        settings.textZoom = 100
        // In debug builds you can inspect the page from chrome://inspect on your PC.
        if (context.applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE != 0) {
            WebView.setWebContentsDebuggingEnabled(true)
        }

        addJavascriptInterface(bridge, "AndroidBridge")

        webViewClient = object : WebViewClient() {
            override fun shouldInterceptRequest(
                view: WebView?,
                request: WebResourceRequest?,
            ): WebResourceResponse? {
                val reqUri = request?.url ?: return null
                if (!reqUri.host.equals(ASSET_HOST, ignoreCase = true)) {
                    // Air-gap external requests cleanly
                    return WebResourceResponse("text/plain", "UTF-8", 404, "Blocked", emptyMap(), ByteArrayInputStream(ByteArray(0)))
                }
                val path = reqUri.encodedPath ?: return null
                if (path == "/__doc__/current.docx") {
                    return WebResourceResponse(
                        DOCX_MIME,
                        null,
                        200,
                        "OK",
                        corsHeaders,
                        ByteArrayInputStream(docBytesRef.get()),
                    )
                }
                if (path.startsWith("/assets/")) {
                    val assetRel = path.removePrefix("/assets/").trimStart('/')
                    return runCatching {
                        val stream = context.assets.open(assetRel)
                        val mime = when {
                            assetRel.endsWith(".js", true) || assetRel.endsWith(".mjs", true) ->
                                "application/javascript"
                            assetRel.endsWith(".css", true) -> "text/css"
                            assetRel.endsWith(".html", true) -> "text/html"
                            assetRel.endsWith(".json", true) -> "application/json"
                            assetRel.endsWith(".svg", true) -> "image/svg+xml"
                            assetRel.endsWith(".png", true) -> "image/png"
                            assetRel.endsWith(".woff2", true) -> "font/woff2"
                            assetRel.endsWith(".woff", true) -> "font/woff"
                            assetRel.endsWith(".ttf", true) -> "font/ttf"
                            else -> "application/octet-stream"
                        }
                        val enc = if (mime.startsWith("text/") || mime == "application/javascript" || mime == "application/json") {
                            "UTF-8"
                        } else {
                            null
                        }
                        WebResourceResponse(mime, enc, 200, "OK", corsHeaders, stream)
                    }.getOrNull()
                }
                return null
            }
        }
    }
}

/** WebView that can report and set how far through the page you are (for the page scroller). */
private class DoxWebView(context: Context) : WebView(context) {
    private fun maxScroll(): Int = (computeVerticalScrollRange() - computeVerticalScrollExtent()).coerceAtLeast(1)

    fun scrollFraction(): Float = (scrollY.toFloat() / maxScroll()).coerceIn(0f, 1f)

    fun scrubTo(fraction: Float) {
        scrollTo(scrollX, (fraction.coerceIn(0f, 1f) * maxScroll()).roundToInt())
    }
}
