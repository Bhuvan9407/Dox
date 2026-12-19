package com.bhuvan.dox.ui.reader

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.FormatAlignLeft
import androidx.compose.material.icons.automirrored.filled.FormatAlignRight
import androidx.compose.material.icons.automirrored.filled.Redo
import androidx.compose.material.icons.automirrored.filled.Undo
import androidx.compose.material.icons.automirrored.filled.WrapText
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.BorderAll
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.FormatAlignCenter
import androidx.compose.material.icons.filled.FormatBold
import androidx.compose.material.icons.filled.FormatColorFill
import androidx.compose.material.icons.filled.FormatColorText
import androidx.compose.material.icons.filled.FormatItalic
import androidx.compose.material.icons.filled.FormatUnderlined
import androidx.compose.material.icons.filled.GridView
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Save
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.ui.focus.focusRequester
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.bhuvan.dox.ui.theme.surfaceRowColor

/** Slim read-only cell content bar sitting below the top bar (Google Sheets style). */
@Composable
fun SheetCellPreviewBar(
    cellRef: CellRef,
    selectionRange: CellRange,
    displayContent: String,
    isFormula: Boolean,
    modifier: Modifier = Modifier,
) {
    Surface(
        modifier = modifier.fillMaxWidth(),
        color = MaterialTheme.colorScheme.surfaceRowColor(),
    ) {
        Column {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(38.dp)
                    .padding(horizontal = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Surface(
                    shape = RoundedCornerShape(6.dp),
                    color = MaterialTheme.colorScheme.secondaryContainer,
                ) {
                    Text(
                        text = if (selectionRange.isSingleCell()) cellRef.toA1() else selectionRange.toA1(),
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSecondaryContainer,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                    )
                }
                if (isFormula) {
                    Text(
                        text = "fx",
                        style = MaterialTheme.typography.labelMedium,
                        fontFamily = FontFamily.Serif,
                        fontStyle = FontStyle.Italic,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.primary,
                    )
                }
                Text(
                    text = displayContent.ifEmpty { " " },
                    style = MaterialTheme.typography.bodySmall,
                    color = if (displayContent.isEmpty()) {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    } else {
                        MaterialTheme.colorScheme.onSurface
                    },
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
            }
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f))
        }
    }
}

/** Bottom worksheet tab bar with tab color indicators, hidden-tab hint, and `+` button. */
@Composable
fun SheetTabsBar(
    sheets: List<SheetMeta>,
    selectedIndex: Int,
    onSelectSheet: (Int) -> Unit,
    onAddSheetClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Surface(
        modifier = modifier.fillMaxWidth(),
        color = MaterialTheme.colorScheme.surfaceRowColor(),
        tonalElevation = 2.dp,
    ) {
        Column(modifier = Modifier.windowInsetsPadding(WindowInsets.navigationBars)) {
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.7f))
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(48.dp)
                    .padding(horizontal = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                IconButton(
                    onClick = onAddSheetClick,
                    modifier = Modifier.size(40.dp),
                ) {
                    Icon(
                        imageVector = Icons.Filled.Add,
                        contentDescription = "Add sheet",
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Row(
                    modifier = Modifier
                        .weight(1f)
                        .horizontalScroll(rememberScrollState()),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    sheets.forEachIndexed { index, meta ->
                        val isSelected = index == selectedIndex
                        val isHidden = meta.visibility != SheetVisibility.VISIBLE
                        val bg = if (isSelected) {
                            MaterialTheme.colorScheme.primaryContainer
                        } else {
                            Color.Transparent
                        }
                        val fg = when {
                            isSelected -> MaterialTheme.colorScheme.onPrimaryContainer
                            isHidden -> MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.65f)
                            else -> MaterialTheme.colorScheme.onSurfaceVariant
                        }

                        Box(
                            modifier = Modifier
                                .height(38.dp)
                                .clip(RoundedCornerShape(10.dp))
                                .background(bg)
                                .clickable { onSelectSheet(index) }
                                .padding(horizontal = 14.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                if (isHidden) {
                                    Icon(
                                        imageVector = Icons.Filled.VisibilityOff,
                                        contentDescription = "Hidden sheet",
                                        tint = fg,
                                        modifier = Modifier.size(14.dp),
                                    )
                                }
                                Text(
                                    text = meta.name,
                                    style = MaterialTheme.typography.labelLarge,
                                    fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Medium,
                                    fontStyle = if (isHidden) FontStyle.Italic else FontStyle.Normal,
                                    color = fg,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                            meta.tabColorArgb?.let { argb ->
                                Box(
                                    modifier = Modifier
                                        .align(Alignment.BottomCenter)
                                        .width(28.dp)
                                        .height(3.dp)
                                        .clip(RoundedCornerShape(2.dp))
                                        .background(Color(argb)),
                                )
                            }
                        }
                    }
                    Spacer(Modifier.width(8.dp))
                }
            }
        }
    }
}

// ==================== M5 / M6 Edit & Format Components ====================

private val SHEET_PALETTE_COLORS = listOf(
    null, // Auto / None
    0xFF000000.toInt(),
    0xFF434343.toInt(),
    0xFF666666.toInt(),
    0xFF999999.toInt(),
    0xFFFFFFFF.toInt(),
    0xFFCC0000.toInt(),
    0xFFE69138.toInt(),
    0xFFF1C232.toInt(),
    0xFF38761D.toInt(),
    0xFF1155CC.toInt(),
    0xFF674EA7.toInt(),
    0xFFA64D79.toInt(),
    0xFFF4CCCC.toInt(),
    0xFFFCE5CD.toInt(),
    0xFFFFF2CC.toInt(),
    0xFFD9EAD3.toInt(),
    0xFFC9DAF8.toInt(),
    0xFFD9D2E9.toInt(),
)

private val QUICK_NUM_FORMATS = listOf(
    "General" to (0 to "General"),
    "Number" to (4 to "#,##0.00"),
    "Currency" to (7 to "\"$\"#,##0.00_);(\"$\"#,##0.00)"),
    "Percent" to (10 to "0.00%"),
    "Date" to (14 to "m/d/yyyy"),
    "Text" to (49 to "@"),
)

/** Edit-mode top bar matching Google Docs / Sheets UX. */
@androidx.compose.material3.ExperimentalMaterial3Api
@Composable
fun SheetsEditTopBar(
    title: String,
    hasUnsavedChanges: Boolean,
    isSaving: Boolean,
    canUndo: Boolean,
    canRedo: Boolean,
    formatPanelOpen: Boolean,
    onDoneClick: () -> Unit,
    onUndoClick: () -> Unit,
    onRedoClick: () -> Unit,
    onToggleFormatPanel: () -> Unit,
    onSaveClick: () -> Unit,
    overflowMenuItems: @Composable androidx.compose.foundation.layout.ColumnScope.(dismiss: () -> Unit) -> Unit,
) {
    var menuExpanded by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf(false) }

    androidx.compose.material3.TopAppBar(
        windowInsets = WindowInsets(0, 0, 0, 0),
        colors = androidx.compose.material3.TopAppBarDefaults.topAppBarColors(
            containerColor = MaterialTheme.colorScheme.surface,
        ),
        navigationIcon = {
            IconButton(onClick = onDoneClick) {
                Icon(
                    imageVector = androidx.compose.material.icons.Icons.Filled.Check,
                    contentDescription = "Done editing",
                    tint = MaterialTheme.colorScheme.primary,
                )
            }
        },
        title = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false),
                )
                if (hasUnsavedChanges) {
                    Spacer(Modifier.width(6.dp))
                    Box(
                        modifier = Modifier
                            .size(8.dp)
                            .clip(androidx.compose.foundation.shape.CircleShape)
                            .background(MaterialTheme.colorScheme.primary),
                    )
                }
            }
        },
        actions = {
            IconButton(onClick = onUndoClick, enabled = canUndo) {
                Icon(
                    androidx.compose.material.icons.Icons.AutoMirrored.Filled.Undo,
                    contentDescription = "Undo",
                )
            }
            IconButton(onClick = onRedoClick, enabled = canRedo) {
                Icon(
                    androidx.compose.material.icons.Icons.AutoMirrored.Filled.Redo,
                    contentDescription = "Redo",
                )
            }
            androidx.compose.material3.IconToggleButton(
                checked = formatPanelOpen,
                onCheckedChange = { onToggleFormatPanel() },
            ) {
                Icon(
                    androidx.compose.material.icons.Icons.Filled.FormatColorText,
                    contentDescription = "Format",
                )
            }
            IconButton(onClick = onSaveClick, enabled = !isSaving && hasUnsavedChanges) {
                if (isSaving) {
                    androidx.compose.material3.CircularProgressIndicator(
                        modifier = Modifier.size(18.dp),
                        strokeWidth = 2.dp,
                    )
                } else {
                    Icon(
                        androidx.compose.material.icons.Icons.Filled.Save,
                        contentDescription = "Save",
                    )
                }
            }
            Box {
                IconButton(onClick = { menuExpanded = true }) {
                    Icon(
                        androidx.compose.material.icons.Icons.Filled.MoreVert,
                        contentDescription = "More options",
                    )
                }
                androidx.compose.material3.DropdownMenu(
                    expanded = menuExpanded,
                    onDismissRequest = { menuExpanded = false },
                ) {
                    overflowMenuItems { menuExpanded = false }
                }
            }
        },
    )
}

/** Interactive `fx` formula bar sitting in the bottom chrome above the sheet tabs/keyboard. */
@Composable
fun SheetsFormulaEditorBar(
    cellRef: CellRef,
    text: String,
    isFocused: Boolean,
    focusRequester: androidx.compose.ui.focus.FocusRequester,
    onTextChange: (String) -> Unit,
    onCommit: () -> Unit,
    onCancel: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Surface(
        modifier = modifier.fillMaxWidth(),
        color = MaterialTheme.colorScheme.surfaceRowColor(),
        tonalElevation = 2.dp,
    ) {
        Column {
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.7f))
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 8.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Surface(
                    shape = RoundedCornerShape(6.dp),
                    color = MaterialTheme.colorScheme.secondaryContainer,
                ) {
                    Text(
                        text = cellRef.toA1(),
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSecondaryContainer,
                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 4.dp),
                    )
                }
                Text(
                    text = "fx",
                    style = MaterialTheme.typography.labelLarge,
                    fontFamily = FontFamily.Serif,
                    fontStyle = FontStyle.Italic,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.primary,
                )
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .clip(RoundedCornerShape(8.dp))
                        .background(MaterialTheme.colorScheme.surface)
                        .padding(horizontal = 10.dp, vertical = 8.dp),
                ) {
                    if (text.isEmpty()) {
                        Text(
                            text = "Enter text or =formula",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f),
                        )
                    }
                    androidx.compose.foundation.text.BasicTextField(
                        value = text,
                        onValueChange = onTextChange,
                        singleLine = true,
                        textStyle = MaterialTheme.typography.bodyMedium.copy(
                            color = MaterialTheme.colorScheme.onSurface,
                        ),
                        cursorBrush = androidx.compose.ui.graphics.SolidColor(MaterialTheme.colorScheme.primary),
                        keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(
                            imeAction = androidx.compose.ui.text.input.ImeAction.Done,
                        ),
                        keyboardActions = androidx.compose.foundation.text.KeyboardActions(
                            onDone = { onCommit() },
                        ),
                        modifier = Modifier
                            .fillMaxWidth()
                            .focusRequester(focusRequester),
                    )
                }
                if (isFocused) {
                    IconButton(onClick = onCancel, modifier = Modifier.size(34.dp)) {
                        Icon(
                            androidx.compose.material.icons.Icons.Filled.Close,
                            contentDescription = "Cancel edit",
                            tint = MaterialTheme.colorScheme.error,
                            modifier = Modifier.size(20.dp),
                        )
                    }
                    IconButton(onClick = onCommit, modifier = Modifier.size(34.dp)) {
                        Icon(
                            androidx.compose.material.icons.Icons.Filled.Check,
                            contentDescription = "Apply edit",
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(20.dp),
                        )
                    }
                }
            }
        }
    }
}

/** Quick-sum / average / count pill shown when multiple numeric cells are selected. */
@Composable
fun SelectionStatsStrip(
    stats: SelectionStats,
    modifier: Modifier = Modifier,
) {
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.secondaryContainer,
        tonalElevation = 2.dp,
    ) {
        Text(
            text = "Sum: ${NumberFormat.formatGeneral(stats.sum)}  ·  Avg: ${NumberFormat.formatGeneral(stats.average)}  ·  Count: ${stats.count}",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSecondaryContainer,
            fontWeight = FontWeight.Medium,
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
        )
    }
}

/**
 * Formatting toolbar + expandable **Text** / **Cell** drawer reusing
 * [DocsFormatToggleButton], [ColorBarIconButton], and [ColorSwatchCircle].
 */
@Composable
fun SheetsFormatChrome(
    activeStyle: CellStyle,
    isMerged: Boolean,
    drawerOpen: Boolean,
    onToggleDrawer: () -> Unit,
    onToggleBold: () -> Unit,
    onToggleItalic: () -> Unit,
    onToggleUnderline: () -> Unit,
    onToggleWrap: () -> Unit,
    onToggleMerge: () -> Unit,
    onSetHAlign: (XlsxHAlign) -> Unit,
    onSetTextColor: (Int?) -> Unit,
    onSetFillColor: (Int?) -> Unit,
    onSetBorderPreset: (String) -> Unit,
    onSetNumberFormat: (Int, String) -> Unit,
    onSetFontSize: (Float) -> Unit,
    modifier: Modifier = Modifier,
) {
    var activeTab by androidx.compose.runtime.remember { androidx.compose.runtime.mutableIntStateOf(0) } // 0=Text, 1=Cell
    var colorMode by androidx.compose.runtime.remember { androidx.compose.runtime.mutableIntStateOf(0) } // 0=Text, 1=Fill

    Surface(
        modifier = modifier.fillMaxWidth(),
        color = MaterialTheme.colorScheme.surfaceRowColor(),
        tonalElevation = 2.dp,
    ) {
        Column {
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.7f))
            // Quick formatting strip
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
                    .padding(horizontal = 6.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                DocsFormatToggleButton(
                    checked = activeStyle.bold,
                    onClick = onToggleBold,
                    icon = androidx.compose.material.icons.Icons.Filled.FormatBold,
                    contentDescription = "Bold",
                )
                DocsFormatToggleButton(
                    checked = activeStyle.italic,
                    onClick = onToggleItalic,
                    icon = androidx.compose.material.icons.Icons.Filled.FormatItalic,
                    contentDescription = "Italic",
                )
                DocsFormatToggleButton(
                    checked = activeStyle.underline,
                    onClick = onToggleUnderline,
                    icon = androidx.compose.material.icons.Icons.Filled.FormatUnderlined,
                    contentDescription = "Underline",
                )
                ColorBarIconButton(
                    icon = androidx.compose.material.icons.Icons.Filled.FormatColorText,
                    indicatorColor = if (activeStyle.hasExplicitFontColor) Color(activeStyle.fontColorArgb) else MaterialTheme.colorScheme.onSurface,
                    contentDescription = "Text color",
                    onClick = {
                        activeTab = 0
                        colorMode = 0
                        if (!drawerOpen) onToggleDrawer()
                    },
                )
                ColorBarIconButton(
                    icon = androidx.compose.material.icons.Icons.Filled.FormatColorFill,
                    indicatorColor = activeStyle.fillColorArgb?.let(::Color) ?: Color.Transparent,
                    contentDescription = "Fill color",
                    onClick = {
                        activeTab = 1
                        colorMode = 1
                        if (!drawerOpen) onToggleDrawer()
                    },
                )
                DocsFormatToggleButton(
                    checked = activeStyle.hAlign == XlsxHAlign.LEFT,
                    onClick = { onSetHAlign(XlsxHAlign.LEFT) },
                    icon = androidx.compose.material.icons.Icons.AutoMirrored.Filled.FormatAlignLeft,
                    contentDescription = "Align left",
                )
                DocsFormatToggleButton(
                    checked = activeStyle.hAlign == XlsxHAlign.CENTER,
                    onClick = { onSetHAlign(XlsxHAlign.CENTER) },
                    icon = androidx.compose.material.icons.Icons.Filled.FormatAlignCenter,
                    contentDescription = "Align center",
                )
                DocsFormatToggleButton(
                    checked = activeStyle.hAlign == XlsxHAlign.RIGHT,
                    onClick = { onSetHAlign(XlsxHAlign.RIGHT) },
                    icon = androidx.compose.material.icons.Icons.AutoMirrored.Filled.FormatAlignRight,
                    contentDescription = "Align right",
                )
                DocsFormatToggleButton(
                    checked = activeStyle.wrapText,
                    onClick = onToggleWrap,
                    icon = androidx.compose.material.icons.Icons.AutoMirrored.Filled.WrapText,
                    contentDescription = "Wrap text",
                )
                DocsFormatToggleButton(
                    checked = isMerged,
                    onClick = onToggleMerge,
                    icon = androidx.compose.material.icons.Icons.Filled.GridView,
                    contentDescription = if (isMerged) "Unmerge cells" else "Merge cells",
                )
                DocsFormatToggleButton(
                    checked = drawerOpen,
                    onClick = onToggleDrawer,
                    icon = androidx.compose.material.icons.Icons.Filled.BorderAll,
                    contentDescription = "More formatting",
                )
            }

            androidx.compose.animation.AnimatedVisibility(visible = drawerOpen) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        androidx.compose.material3.FilterChip(
                            selected = activeTab == 0,
                            onClick = { activeTab = 0 },
                            label = { Text("Text") },
                        )
                        androidx.compose.material3.FilterChip(
                            selected = activeTab == 1,
                            onClick = { activeTab = 1 },
                            label = { Text("Cell") },
                        )
                    }

                    if (activeTab == 0) {
                        // Font size stepper
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Text("Size", style = MaterialTheme.typography.labelLarge)
                            androidx.compose.material3.OutlinedButton(
                                onClick = { onSetFontSize((activeStyle.fontSizePt - 1f).coerceAtLeast(6f)) },
                            ) { Text("−") }
                            Text("${activeStyle.fontSizePt.toInt()} pt", style = MaterialTheme.typography.bodyMedium)
                            androidx.compose.material3.OutlinedButton(
                                onClick = { onSetFontSize((activeStyle.fontSizePt + 1f).coerceAtMost(48f)) },
                            ) { Text("+") }
                        }
                        Text("Text color", style = MaterialTheme.typography.labelMedium)
                        Row(
                            modifier = Modifier.horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            SHEET_PALETTE_COLORS.forEach { argb ->
                                ColorSwatchCircle(
                                    argb = argb,
                                    autoColor = MaterialTheme.colorScheme.onSurface,
                                    isNone = false,
                                    selected = if (argb == null) !activeStyle.hasExplicitFontColor else activeStyle.fontColorArgb == argb,
                                    onClick = { onSetTextColor(argb) },
                                )
                            }
                        }
                    } else {
                        Text("Fill color", style = MaterialTheme.typography.labelMedium)
                        Row(
                            modifier = Modifier.horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            SHEET_PALETTE_COLORS.forEach { argb ->
                                ColorSwatchCircle(
                                    argb = argb,
                                    autoColor = Color.Transparent,
                                    isNone = argb == null,
                                    selected = activeStyle.fillColorArgb == argb,
                                    onClick = { onSetFillColor(argb) },
                                )
                            }
                        }
                        Text("Borders", style = MaterialTheme.typography.labelMedium)
                        Row(
                            modifier = Modifier.horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            listOf("all" to "All", "outer" to "Outer", "bottom" to "Bottom", "thick" to "Thick", "none" to "Clear").forEach { (id, label) ->
                                androidx.compose.material3.AssistChip(
                                    onClick = { onSetBorderPreset(id) },
                                    label = { Text(label) },
                                )
                            }
                        }
                        Text("Number format", style = MaterialTheme.typography.labelMedium)
                        Row(
                            modifier = Modifier.horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            QUICK_NUM_FORMATS.forEach { (label, pair) ->
                                androidx.compose.material3.FilterChip(
                                    selected = activeStyle.numFmtId == pair.first,
                                    onClick = { onSetNumberFormat(pair.first, pair.second) },
                                    label = { Text(label) },
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

/** Long-press cell context actions dialog with optional comment preview & hyperlink opener. */
@Composable
fun SheetsCellActionsDialog(
    cellLabel: String,
    canPaste: Boolean,
    commentText: String? = null,
    hyperlinkUrl: String? = null,
    onOpenHyperlink: ((String) -> Unit)? = null,
    onDismiss: () -> Unit,
    onCut: () -> Unit,
    onCopy: () -> Unit,
    onPaste: () -> Unit,
    onPasteValues: () -> Unit,
    onPasteFormat: () -> Unit,
    onClear: () -> Unit,
    onSortAsc: () -> Unit,
    onSortDesc: () -> Unit,
    onFreezeHere: () -> Unit,
) {
    androidx.compose.material3.AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Cell $cellLabel") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                if (!commentText.isNullOrBlank()) {
                    Surface(
                        shape = RoundedCornerShape(8.dp),
                        color = MaterialTheme.colorScheme.tertiaryContainer,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(bottom = 6.dp),
                    ) {
                        Column(modifier = Modifier.padding(10.dp)) {
                            Text(
                                text = "Comment",
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.SemiBold,
                                color = MaterialTheme.colorScheme.onTertiaryContainer,
                            )
                            Text(
                                text = commentText,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onTertiaryContainer,
                            )
                        }
                    }
                }
                @Composable
                fun actionRow(label: String, enabled: Boolean = true, onClick: () -> Unit) {
                    Text(
                        text = label,
                        style = MaterialTheme.typography.bodyLarge,
                        color = if (enabled) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.4f),
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(8.dp))
                            .clickable(enabled = enabled) {
                                onClick()
                                onDismiss()
                            }
                            .padding(horizontal = 8.dp, vertical = 10.dp),
                    )
                }
                if (!hyperlinkUrl.isNullOrBlank() && onOpenHyperlink != null) {
                    actionRow("Open link", onClick = { onOpenHyperlink(hyperlinkUrl) })
                    HorizontalDivider(modifier = Modifier.padding(vertical = 4.dp))
                }
                actionRow("Cut", onClick = onCut)
                actionRow("Copy", onClick = onCopy)
                actionRow("Paste", enabled = canPaste, onClick = onPaste)
                actionRow("Paste values only", enabled = canPaste, onClick = onPasteValues)
                actionRow("Paste format only", enabled = canPaste, onClick = onPasteFormat)
                HorizontalDivider(modifier = Modifier.padding(vertical = 4.dp))
                actionRow("Sort column A → Z", onClick = onSortAsc)
                actionRow("Sort column Z → A", onClick = onSortDesc)
                actionRow("Freeze rows/cols up to here", onClick = onFreezeHere)
                actionRow("Clear contents", onClick = onClear)
            }
        },
        confirmButton = {
            androidx.compose.material3.TextButton(onClick = onDismiss) { Text("Close") }
        },
    )
}

/** Simple dialog to name and append a new worksheet tab. */
@Composable
fun AddSheetDialog(
    defaultName: String,
    onDismiss: () -> Unit,
    onConfirm: (String) -> Unit,
) {
    var name by androidx.compose.runtime.remember(defaultName) { androidx.compose.runtime.mutableStateOf(defaultName) }
    androidx.compose.material3.AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("New sheet") },
        text = {
            androidx.compose.material3.OutlinedTextField(
                value = name,
                onValueChange = { name = it },
                singleLine = true,
                label = { Text("Sheet name") },
                modifier = Modifier.fillMaxWidth(),
            )
        },
        confirmButton = {
            androidx.compose.material3.TextButton(
                onClick = {
                    onConfirm(name.trim().ifEmpty { defaultName })
                    onDismiss()
                },
            ) { Text("Add") }
        },
        dismissButton = {
            androidx.compose.material3.TextButton(onClick = onDismiss) { Text("Cancel") }
        },
    )
}
