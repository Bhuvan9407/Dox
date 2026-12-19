@file:OptIn(ExperimentalMaterial3Api::class, ExperimentalMaterial3ExpressiveApi::class)

package com.bhuvan.dox.ui.reader

import android.content.Context
import android.graphics.Bitmap
import android.graphics.pdf.PdfDocument
import android.util.LruCache
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.automirrored.filled.FormatAlignLeft
import androidx.compose.material.icons.automirrored.filled.FormatAlignRight
import androidx.compose.material.icons.automirrored.filled.FormatListBulleted
import androidx.compose.material.icons.automirrored.filled.Redo
import androidx.compose.material.icons.automirrored.filled.Undo
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Circle
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.FormatAlignCenter
import androidx.compose.material.icons.filled.FormatBold
import androidx.compose.material.icons.filled.FormatColorFill
import androidx.compose.material.icons.filled.FormatColorText
import androidx.compose.material.icons.filled.FormatItalic
import androidx.compose.material.icons.filled.FormatUnderlined
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Palette
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Rectangle
import androidx.compose.material.icons.filled.Remove
import androidx.compose.material.icons.filled.Save
import androidx.compose.material.icons.filled.SaveAs
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.TableChart
import androidx.compose.material.icons.filled.TextFields
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.PrimaryTabRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.bhuvan.dox.ui.theme.surfaceRowColor
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

private val PPTX_SWATCH_COLORS = listOf(
    0xFF0F172A.toInt(),
    0xFFFFFFFF.toInt(),
    0xFF475569.toInt(),
    0xFF2563EB.toInt(),
    0xFF0891B2.toInt(),
    0xFF16A34A.toInt(),
    0xFFCA8A04.toInt(),
    0xFFEA580C.toInt(),
    0xFFDC2626.toInt(),
    0xFF7C3AED.toInt(),
    0xFFDBEAFE.toInt(),
    0xFFFEF3C7.toInt(),
    0xFFFEE2E2.toInt(),
    0xFFDCFCE7.toInt(),
    0xFFF1F5F9.toInt(),
)

/** Export helpers sharing the exact same [SlideRenderer] path used on screen. */
object PptxExporter {

    suspend fun exportToPdf(
        context: Context,
        pres: PptxPresentation,
        typefaceCache: OfficeTypefaceCache,
        mediaCache: PptxMediaCache,
        destFile: File,
        session: PptxEditorSession? = null,
    ): Result<File> = withContext(Dispatchers.IO) {
        runCatching {
            val pageW = 960
            val pageH = (pageW / pres.aspectRatio).toInt().coerceAtLeast(1)
            val pdf = PdfDocument()
            try {
                for (i in pres.slides.indices) {
                    val slide = PptxDocumentEngine.loadSlideSync(pres, i, session)
                    val info = PdfDocument.PageInfo.Builder(pageW, pageH, i + 1).create()
                    val page = pdf.startPage(info)
                    SlideRenderer.renderSlide(page.canvas, pres, slide, pageW.toFloat(), pageH.toFloat(), typefaceCache, mediaCache)
                    pdf.finishPage(page)
                }
                destFile.outputStream().buffered().use { pdf.writeTo(it) }
            } finally {
                pdf.close()
            }
            destFile
        }
    }

    suspend fun exportSlideToPng(
        pres: PptxPresentation,
        slideIndex: Int,
        typefaceCache: OfficeTypefaceCache,
        mediaCache: PptxMediaCache,
        destFile: File,
        widthPx: Int = 1920,
        session: PptxEditorSession? = null,
    ): Result<File> = withContext(Dispatchers.IO) {
        runCatching {
            val slide = PptxDocumentEngine.loadSlideSync(pres, slideIndex, session)
            val heightPx = (widthPx / pres.aspectRatio).toInt().coerceAtLeast(1)
            val bmp = SlideRenderer.renderSlideToBitmap(pres, slide, widthPx, heightPx, typefaceCache, mediaCache)
            try {
                destFile.outputStream().buffered().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
            } finally {
                bmp.recycle()
            }
            destFile
        }
    }
}

/**
 * Editing top bar matching `GoogleDocsEditTopBar`:
 * `[✓ Done] [↶ Undo] [↷ Redo] Title [A Format] [+ Insert] [Save] [⋮ More]`
 */
@Composable
fun PptxEditTopBar(
    title: String,
    hasUnsavedChanges: Boolean,
    isSaving: Boolean,
    canUndo: Boolean,
    canRedo: Boolean,
    formatPanelOpen: Boolean,
    onDoneEditing: () -> Unit,
    onUndo: () -> Unit,
    onRedo: () -> Unit,
    onToggleFormatPanel: () -> Unit,
    onOpenInsertSheet: () -> Unit,
    onSaveClick: () -> Unit,
    onOpenFind: () -> Unit,
    onOpenBackground: () -> Unit,
    onOpenNotes: () -> Unit,
    onPresent: () -> Unit,
    onSaveAs: () -> Unit,
    onShare: () -> Unit,
) {
    var menuExpanded by remember { mutableStateOf(false) }

    TopAppBar(
        colors = TopAppBarDefaults.topAppBarColors(
            containerColor = MaterialTheme.colorScheme.surface,
            scrolledContainerColor = MaterialTheme.colorScheme.surfaceRowColor(),
        ),
        navigationIcon = {
            IconButton(onClick = onDoneEditing) {
                Icon(Icons.Filled.Check, contentDescription = "Done editing", tint = MaterialTheme.colorScheme.primary)
            }
        },
        title = {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                IconButton(onClick = onUndo, enabled = canUndo) {
                    Icon(Icons.AutoMirrored.Filled.Undo, contentDescription = "Undo")
                }
                IconButton(onClick = onRedo, enabled = canRedo) {
                    Icon(Icons.AutoMirrored.Filled.Redo, contentDescription = "Redo")
                }
                Text(
                    text = if (hasUnsavedChanges) "• $title" else title,
                    style = MaterialTheme.typography.titleSmall,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false).padding(start = 4.dp),
                )
            }
        },
        actions = {
            IconButton(onClick = onToggleFormatPanel) {
                Icon(
                    Icons.Filled.FormatColorText,
                    contentDescription = "Format",
                    tint = if (formatPanelOpen) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            IconButton(onClick = onOpenInsertSheet) {
                Icon(Icons.Filled.Add, contentDescription = "Insert")
            }
            if (hasUnsavedChanges || isSaving) {
                IconButton(onClick = onSaveClick, enabled = !isSaving) {
                    Icon(Icons.Filled.Save, contentDescription = "Save", tint = MaterialTheme.colorScheme.primary)
                }
            }
            Box {
                IconButton(onClick = { menuExpanded = true }) {
                    Icon(Icons.Filled.MoreVert, contentDescription = "More options")
                }
                DropdownMenu(expanded = menuExpanded, onDismissRequest = { menuExpanded = false }) {
                    DropdownMenuItem(
                        text = { Text("Present") },
                        leadingIcon = { Icon(Icons.Filled.PlayArrow, null) },
                        onClick = { menuExpanded = false; onPresent() },
                    )
                    DropdownMenuItem(
                        text = { Text("Find in deck") },
                        leadingIcon = { Icon(Icons.Filled.Search, null) },
                        onClick = { menuExpanded = false; onOpenFind() },
                    )
                    DropdownMenuItem(
                        text = { Text("Slide background") },
                        leadingIcon = { Icon(Icons.Filled.Palette, null) },
                        onClick = { menuExpanded = false; onOpenBackground() },
                    )
                    DropdownMenuItem(
                        text = { Text("Speaker notes") },
                        leadingIcon = { Icon(Icons.Filled.Description, null) },
                        onClick = { menuExpanded = false; onOpenNotes() },
                    )
                    DropdownMenuItem(
                        text = { Text("Save as…") },
                        leadingIcon = { Icon(Icons.Filled.SaveAs, null) },
                        onClick = { menuExpanded = false; onSaveAs() },
                    )
                    DropdownMenuItem(
                        text = { Text("Share") },
                        leadingIcon = { Icon(Icons.Filled.Share, null) },
                        onClick = { menuExpanded = false; onShare() },
                    )
                }
            }
        },
    )
}

/**
 * Bottom editing stack: expandable format drawer (Text & Shape tabs, reusing Word's
 * internal format button helpers) directly above the slide filmstrip + `"+"` card.
 */
@Composable
fun PptxBottomEditorChrome(
    pres: PptxPresentation,
    session: PptxEditorSession,
    revision: Int,
    currentSlideIndex: Int,
    selectedShape: PptxShape?,
    formatPanelOpen: Boolean,
    typefaceCache: OfficeTypefaceCache,
    mediaCache: PptxMediaCache,
    bitmapCache: LruCache<String, Bitmap>,
    onSelectSlide: (Int) -> Unit,
    onAddSlide: () -> Unit,
    onDuplicateSlide: (Int) -> Unit,
    onDeleteSlide: (Int) -> Unit,
    onMoveSlide: (Int, Int) -> Unit,
    onToggleHideSlide: (Int) -> Unit,
    onToggleBold: () -> Unit,
    onToggleItalic: () -> Unit,
    onToggleUnderline: () -> Unit,
    onToggleBullets: () -> Unit,
    onFontSizeDelta: (Float) -> Unit,
    onAlign: (PptxTextAlign) -> Unit,
    onTextColor: (Int) -> Unit,
    onShapeFill: (Int) -> Unit,
    onShapeLine: (Int) -> Unit,
    onEditText: () -> Unit,
    onEditAltText: () -> Unit = {},
    onDeleteShape: () -> Unit,
) {
    var formatTab by remember { mutableIntStateOf(0) } // 0 = Text, 1 = Shape
    var showTextColors by remember { mutableStateOf(false) }
    var showFillColors by remember { mutableStateOf(false) }
    var showLineColors by remember { mutableStateOf(false) }
    var slideMenuIndex by remember { mutableIntStateOf(-1) }

    val firstRun = (selectedShape as? PptxShape.AutoShape)?.textBody?.paragraphs?.firstOrNull()?.runs?.firstOrNull()
    val firstPara = (selectedShape as? PptxShape.AutoShape)?.textBody?.paragraphs?.firstOrNull()

    Surface(
        color = MaterialTheme.colorScheme.surfaceRowColor(),
        tonalElevation = 3.dp,
        shadowElevation = 4.dp,
        modifier = Modifier
            .fillMaxWidth()
            .imePadding()
            .windowInsetsPadding(WindowInsets.navigationBars),
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            // Expandable Text/Shape formatting drawer
            AnimatedVisibility(
                visible = formatPanelOpen,
                enter = expandVertically() + fadeIn(),
                exit = shrinkVertically() + fadeOut(),
            ) {
                Column(modifier = Modifier.fillMaxWidth()) {
                    PrimaryTabRow(selectedTabIndex = formatTab, containerColor = Color.Transparent) {
                        Tab(selected = formatTab == 0, onClick = { formatTab = 0 }, text = { Text("Text") })
                        Tab(selected = formatTab == 1, onClick = { formatTab = 1 }, text = { Text("Shape") })
                    }
                    if (selectedShape == null) {
                        Text(
                            text = "Tap a shape or text box on the slide to format it.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
                        )
                    } else if (formatTab == 0) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .horizontalScroll(rememberScrollState())
                                .padding(horizontal = 8.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            DocsFormatToggleButton(
                                icon = Icons.Filled.TextFields,
                                contentDescription = "Edit text",
                                checked = false,
                                onClick = { if (selectedShape is PptxShape.AutoShape) onEditText() },
                            )
                            DocsFormatToggleButton(
                                icon = Icons.Filled.FormatBold,
                                contentDescription = "Bold",
                                checked = firstRun?.bold == true,
                                onClick = onToggleBold,
                            )
                            DocsFormatToggleButton(
                                icon = Icons.Filled.FormatItalic,
                                contentDescription = "Italic",
                                checked = firstRun?.italic == true,
                                onClick = onToggleItalic,
                            )
                            DocsFormatToggleButton(
                                icon = Icons.Filled.FormatUnderlined,
                                contentDescription = "Underline",
                                checked = firstRun?.underline == true,
                                onClick = onToggleUnderline,
                            )
                            IconButton(onClick = { onFontSizeDelta(-2f) }) {
                                Icon(Icons.Filled.Remove, contentDescription = "Smaller text")
                            }
                            Text(
                                text = "${(firstRun?.fontSizePt ?: 18f).toInt()}pt",
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.SemiBold,
                            )
                            IconButton(onClick = { onFontSizeDelta(2f) }) {
                                Icon(Icons.Filled.Add, contentDescription = "Larger text")
                            }
                            ColorBarIconButton(
                                icon = Icons.Filled.FormatColorText,
                                contentDescription = "Text color",
                                indicatorColor = firstRun?.colorArgb?.let { Color(it) } ?: MaterialTheme.colorScheme.onSurface,
                                onClick = { showTextColors = !showTextColors },
                            )
                            DocsFormatToggleButton(
                                icon = Icons.AutoMirrored.Filled.FormatAlignLeft,
                                contentDescription = "Align left",
                                checked = firstPara?.align == PptxTextAlign.LEFT,
                                onClick = { onAlign(PptxTextAlign.LEFT) },
                            )
                            DocsFormatToggleButton(
                                icon = Icons.Filled.FormatAlignCenter,
                                contentDescription = "Align center",
                                checked = firstPara?.align == PptxTextAlign.CENTER,
                                onClick = { onAlign(PptxTextAlign.CENTER) },
                            )
                            DocsFormatToggleButton(
                                icon = Icons.AutoMirrored.Filled.FormatAlignRight,
                                contentDescription = "Align right",
                                checked = firstPara?.align == PptxTextAlign.RIGHT,
                                onClick = { onAlign(PptxTextAlign.RIGHT) },
                            )
                            DocsFormatToggleButton(
                                icon = Icons.AutoMirrored.Filled.FormatListBulleted,
                                contentDescription = "Bullets",
                                checked = firstPara?.bullet !is PptxBullet.None && firstPara?.bullet != null,
                                onClick = onToggleBullets,
                            )
                        }
                        if (showTextColors) {
                            SwatchRow(colors = PPTX_SWATCH_COLORS, onPick = { onTextColor(it); showTextColors = false })
                        }
                    } else {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .horizontalScroll(rememberScrollState())
                                .padding(horizontal = 8.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            ColorBarIconButton(
                                icon = Icons.Filled.FormatColorFill,
                                contentDescription = "Fill color",
                                indicatorColor = ((selectedShape as? PptxShape.AutoShape)?.fill as? PptxFill.Solid)?.colorArgb?.let { Color(it) }
                                    ?: Color.Transparent,
                                onClick = { showFillColors = !showFillColors; showLineColors = false },
                            )
                            ColorBarIconButton(
                                icon = Icons.Filled.Palette,
                                contentDescription = "Border color",
                                indicatorColor = ((selectedShape as? PptxShape.AutoShape)?.line?.fill as? PptxFill.Solid)?.colorArgb?.let { Color(it) }
                                    ?: MaterialTheme.colorScheme.onSurfaceVariant,
                                onClick = { showLineColors = !showLineColors; showFillColors = false },
                            )
                            Spacer(Modifier.width(8.dp))
                            TextButton(onClick = onEditAltText) {
                                Text("Alt text")
                            }
                            TextButton(onClick = onDeleteShape) {
                                Icon(Icons.Filled.Delete, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(4.dp))
                                Text("Delete")
                            }
                        }
                        if (showFillColors) {
                            SwatchRow(colors = listOf(0) + PPTX_SWATCH_COLORS, onPick = { onShapeFill(it); showFillColors = false })
                        }
                        if (showLineColors) {
                            SwatchRow(colors = listOf(0) + PPTX_SWATCH_COLORS, onPick = { onShapeLine(it); showLineColors = false })
                        }
                    }
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
                }
            }

            // Slide filmstrip with selected primary border, hide badge, options menu & "+" card
            LazyRow(
                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.fillMaxWidth(),
            ) {
                itemsIndexed(pres.slides, key = { _, meta -> meta.slideId }) { idx, meta ->
                    val selected = idx == currentSlideIndex
                    Box {
                        Surface(
                            shape = RoundedCornerShape(6.dp),
                            shadowElevation = if (selected) 2.dp else 0.dp,
                            modifier = Modifier
                                .height(54.dp)
                                .aspectRatio(pres.aspectRatio)
                                .clip(RoundedCornerShape(6.dp))
                                .border(
                                    width = if (selected) 2.dp else 1.dp,
                                    color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant,
                                    shape = RoundedCornerShape(6.dp),
                                )
                                .clickable {
                                    if (selected) slideMenuIndex = idx else onSelectSlide(idx)
                                },
                        ) {
                            Box {
                                SlideCanvasView(
                                    pres = pres,
                                    slideIndex = idx,
                                    targetWidthPx = 220,
                                    typefaceCache = typefaceCache,
                                    mediaCache = mediaCache,
                                    bitmapCache = bitmapCache,
                                    session = session,
                                    revision = revision,
                                    modifier = Modifier.fillMaxWidth(),
                                )
                                Box(
                                    modifier = Modifier
                                        .align(Alignment.BottomStart)
                                        .background(Color.Black.copy(alpha = 0.6f), RoundedCornerShape(topEnd = 4.dp))
                                        .padding(horizontal = 4.dp, vertical = 1.dp),
                                ) {
                                    Text(
                                        text = "${idx + 1}",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = Color.White,
                                    )
                                }
                                if (meta.isHidden) {
                                    Icon(
                                        Icons.Filled.VisibilityOff,
                                        contentDescription = "Hidden",
                                        tint = Color.White,
                                        modifier = Modifier
                                            .align(Alignment.TopEnd)
                                            .padding(2.dp)
                                            .size(14.dp)
                                            .background(Color.Black.copy(alpha = 0.55f), RoundedCornerShape(3.dp))
                                            .padding(1.dp),
                                    )
                                }
                            }
                        }

                        DropdownMenu(
                            expanded = slideMenuIndex == idx,
                            onDismissRequest = { slideMenuIndex = -1 },
                        ) {
                            DropdownMenuItem(
                                text = { Text("Duplicate") },
                                leadingIcon = { Icon(Icons.Filled.ContentCopy, null) },
                                onClick = { slideMenuIndex = -1; onDuplicateSlide(idx) },
                            )
                            DropdownMenuItem(
                                text = { Text(if (meta.isHidden) "Unhide slide" else "Hide slide") },
                                leadingIcon = { Icon(if (meta.isHidden) Icons.Filled.Visibility else Icons.Filled.VisibilityOff, null) },
                                onClick = { slideMenuIndex = -1; onToggleHideSlide(idx) },
                            )
                            DropdownMenuItem(
                                text = { Text("Move left") },
                                leadingIcon = { Icon(Icons.AutoMirrored.Filled.ArrowBack, null) },
                                enabled = idx > 0,
                                onClick = { slideMenuIndex = -1; onMoveSlide(idx, idx - 1) },
                            )
                            DropdownMenuItem(
                                text = { Text("Move right") },
                                leadingIcon = { Icon(Icons.AutoMirrored.Filled.ArrowForward, null) },
                                enabled = idx < pres.slides.lastIndex,
                                onClick = { slideMenuIndex = -1; onMoveSlide(idx, idx + 1) },
                            )
                            DropdownMenuItem(
                                text = { Text("Delete slide") },
                                leadingIcon = { Icon(Icons.Filled.Delete, null) },
                                enabled = pres.slides.size > 1,
                                onClick = { slideMenuIndex = -1; onDeleteSlide(idx) },
                            )
                        }
                    }
                }

                // "+" Add blank slide card
                item(key = "add_slide_btn") {
                    Surface(
                        shape = RoundedCornerShape(6.dp),
                        color = MaterialTheme.colorScheme.primaryContainer,
                        contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                        modifier = Modifier
                            .height(54.dp)
                            .width(44.dp)
                            .clip(RoundedCornerShape(6.dp))
                            .clickable(onClick = onAddSlide),
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(Icons.Filled.Add, contentDescription = "Add slide")
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SwatchRow(colors: List<Int>, onPick: (Int) -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState())
            .padding(horizontal = 12.dp, vertical = 6.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        colors.forEach { argb ->
            if (argb == 0) {
                Surface(
                    shape = RoundedCornerShape(6.dp),
                    color = MaterialTheme.colorScheme.surface,
                    modifier = Modifier
                        .size(28.dp)
                        .border(1.dp, MaterialTheme.colorScheme.outline, RoundedCornerShape(6.dp))
                        .clickable { onPick(0) },
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Text("∅", style = MaterialTheme.typography.labelSmall)
                    }
                }
            } else {
                ColorSwatchCircle(
                    argb = argb,
                    autoColor = MaterialTheme.colorScheme.onSurface,
                    isNone = false,
                    selected = false,
                    onClick = { onPick(argb) },
                )
            }
        }
    }
}

/** Insert sheet for Text box, Shapes, Table, and Image (P8). */
@Composable
fun PptxInsertSheet(
    onInsertTextBox: () -> Unit,
    onInsertShape: (String) -> Unit,
    onInsertTable: () -> Unit,
    onInsertImage: () -> Unit,
    onDismiss: () -> Unit,
) {
    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 8.dp)
                .padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Text("Insert", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(bottom = 6.dp))
            InsertRow(Icons.Filled.TextFields, "Text box") { onDismiss(); onInsertTextBox() }
            InsertRow(Icons.Filled.Image, "Image from device") { onDismiss(); onInsertImage() }
            InsertRow(Icons.Filled.TableChart, "Table (3 × 3)") { onDismiss(); onInsertTable() }
            HorizontalDivider(Modifier.padding(vertical = 4.dp))
            InsertRow(Icons.Filled.Rectangle, "Rectangle") { onDismiss(); onInsertShape("rect") }
            InsertRow(Icons.Filled.Rectangle, "Rounded rectangle") { onDismiss(); onInsertShape("roundRect") }
            InsertRow(Icons.Filled.Circle, "Circle / Oval") { onDismiss(); onInsertShape("ellipse") }
            InsertRow(Icons.AutoMirrored.Filled.ArrowForward, "Arrow") { onDismiss(); onInsertShape("rightArrow") }
        }
    }
}

@Composable
private fun InsertRow(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    label: String,
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Icon(icon, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
        Text(label, style = MaterialTheme.typography.bodyLarge)
    }
}

@Composable
fun PptxTextEditDialog(
    initialText: String,
    onConfirm: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    var value by remember(initialText) { mutableStateOf(initialText) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Edit text") },
        text = {
            OutlinedTextField(
                value = value,
                onValueChange = { value = it },
                minLines = 3,
                maxLines = 8,
                modifier = Modifier.fillMaxWidth(),
            )
        },
        confirmButton = {
            Button(onClick = { onConfirm(value) }) { Text("Apply") }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel") }
        },
    )
}

@Composable
fun PptxAltTextDialog(
    initialAltText: String,
    onConfirm: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    var value by remember(initialAltText) { mutableStateOf(initialAltText) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Alt text") },
        text = {
            OutlinedTextField(
                value = value,
                onValueChange = { value = it },
                placeholder = { Text("Describe this object for screen readers") },
                minLines = 2,
                maxLines = 5,
                modifier = Modifier.fillMaxWidth(),
            )
        },
        confirmButton = {
            Button(onClick = { onConfirm(value) }) { Text("Save") }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel") }
        },
    )
}

@Composable
fun PptxBackgroundDialog(
    onPickColor: (Int) -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Slide background") },
        text = {
            SwatchRow(colors = PPTX_SWATCH_COLORS, onPick = { onPickColor(it); onDismiss() })
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text("Close") }
        },
    )
}

/** Slide outline sheet jumping directly to any slide. */
@Composable
fun SlideOutlineSheet(
    slides: List<PptxSlideMeta>,
    currentIndex: Int,
    onSelectSlide: (Int) -> Unit,
    onDismiss: () -> Unit,
) {
    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 8.dp),
        ) {
            Text(
                text = "Slides (${slides.size})",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.padding(bottom = 8.dp),
            )
            LazyColumn(
                verticalArrangement = Arrangement.spacedBy(4.dp),
                modifier = Modifier.padding(bottom = 24.dp),
            ) {
                itemsIndexed(slides) { index, meta ->
                    val selected = index == currentIndex
                    Surface(
                        color = if (selected) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surface,
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(10.dp))
                            .clickable {
                                onSelectSlide(index)
                                onDismiss()
                            },
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            Text(
                                text = "${index + 1}",
                                style = MaterialTheme.typography.labelLarge,
                                fontWeight = FontWeight.Bold,
                                color = if (selected) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            Text(
                                text = meta.titleHint,
                                style = MaterialTheme.typography.bodyMedium,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                color = if (selected) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurface,
                                modifier = Modifier.weight(1f),
                            )
                            if (meta.isHidden) {
                                Icon(
                                    Icons.Filled.VisibilityOff,
                                    contentDescription = "Hidden slide",
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

/** Speaker notes sheet (read-only in view mode, editable with Save in edit mode). */
@Composable
fun SpeakerNotesSheet(
    slideNumber: Int,
    notesText: String,
    editable: Boolean = false,
    onSaveNotes: (String) -> Unit = {},
    onDismiss: () -> Unit,
) {
    var draft by remember(notesText) { mutableStateOf(notesText) }
    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp, vertical = 12.dp)
                .padding(bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text(
                text = "Speaker notes · Slide $slideNumber",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
            )
            if (editable) {
                OutlinedTextField(
                    value = draft,
                    onValueChange = { draft = it },
                    placeholder = { Text("Add speaker notes…") },
                    minLines = 3,
                    maxLines = 8,
                    modifier = Modifier.fillMaxWidth(),
                )
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                    TextButton(onClick = onDismiss) { Text("Cancel") }
                    Button(onClick = { onSaveNotes(draft); onDismiss() }) { Text("Save") }
                }
            } else {
                Text(
                    text = notesText.ifBlank { "No speaker notes on this slide." },
                    style = MaterialTheme.typography.bodyMedium,
                    color = if (notesText.isBlank()) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface,
                )
            }
        }
    }
}
