@file:OptIn(ExperimentalMaterial3Api::class, ExperimentalMaterial3ExpressiveApi::class)

package com.bhuvan.dox.ui.reader

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.FormatAlignLeft
import androidx.compose.material.icons.automirrored.filled.FormatAlignRight
import androidx.compose.material.icons.automirrored.filled.FormatIndentDecrease
import androidx.compose.material.icons.automirrored.filled.FormatIndentIncrease
import androidx.compose.material.icons.automirrored.filled.FormatListBulleted
import androidx.compose.material.icons.automirrored.filled.Redo
import androidx.compose.material.icons.automirrored.filled.Toc
import androidx.compose.material.icons.automirrored.filled.Undo
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Analytics
import androidx.compose.material.icons.filled.BorderColor
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Checklist
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Contrast
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.FormatAlignCenter
import androidx.compose.material.icons.filled.FormatAlignJustify
import androidx.compose.material.icons.filled.FormatBold
import androidx.compose.material.icons.filled.FormatClear
import androidx.compose.material.icons.filled.FormatColorText
import androidx.compose.material.icons.filled.FormatItalic
import androidx.compose.material.icons.filled.FormatListNumbered
import androidx.compose.material.icons.filled.FormatStrikethrough
import androidx.compose.material.icons.filled.FormatUnderlined
import androidx.compose.material.icons.filled.HorizontalRule
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.InsertPageBreak
import androidx.compose.material.icons.filled.Link
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Remove
import androidx.compose.material.icons.filled.Save
import androidx.compose.material.icons.filled.SaveAs
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Subscript
import androidx.compose.material.icons.filled.Superscript
import androidx.compose.material.icons.filled.TableChart
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.bhuvan.dox.ui.theme.surfaceRowColor

/**
 * Exact Google Docs Android Editing Top Bar:
 * [✓ Done]  [↶ Undo]  [↷ Redo]   Title   [A̲ Format]  [+ Insert]  [Save?]  [⋮ More]
 */
@Composable
fun GoogleDocsEditTopBar(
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
    onOpenOutline: () -> Unit,
    onOpenWordCount: () -> Unit,
    printLayout: Boolean,
    onTogglePrintLayout: () -> Unit,
    darkPaper: Boolean,
    onToggleDarkPaper: () -> Unit,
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
                Icon(
                    imageVector = Icons.Filled.Check,
                    contentDescription = "Finish editing",
                    tint = MaterialTheme.colorScheme.primary,
                )
            }
        },
        title = {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                IconButton(
                    onClick = onUndo,
                    enabled = canUndo,
                    modifier = Modifier.size(36.dp),
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Filled.Undo,
                        contentDescription = "Undo",
                        modifier = Modifier.size(20.dp),
                    )
                }
                IconButton(
                    onClick = onRedo,
                    enabled = canRedo,
                    modifier = Modifier.size(36.dp),
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Filled.Redo,
                        contentDescription = "Redo",
                        modifier = Modifier.size(20.dp),
                    )
                }
                Spacer(Modifier.width(4.dp))
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false),
                )
                if (hasUnsavedChanges) {
                    Spacer(Modifier.width(5.dp))
                    Box(
                        modifier = Modifier
                            .size(7.dp)
                            .clip(CircleShape)
                            .background(MaterialTheme.colorScheme.primary),
                    )
                }
            }
        },
        actions = {
            FilledTonalIconToggleButton(
                checked = formatPanelOpen,
                onCheckedChange = { onToggleFormatPanel() },
                modifier = Modifier.size(38.dp),
            ) {
                Icon(
                    imageVector = Icons.Filled.FormatColorText,
                    contentDescription = "Text and paragraph formatting",
                    modifier = Modifier.size(20.dp),
                )
            }
            IconButton(
                onClick = onOpenInsertSheet,
                modifier = Modifier.size(38.dp),
            ) {
                Icon(
                    imageVector = Icons.Filled.Add,
                    contentDescription = "Insert",
                )
            }
            if (hasUnsavedChanges || isSaving) {
                IconButton(
                    onClick = onSaveClick,
                    enabled = !isSaving,
                    modifier = Modifier.size(38.dp),
                ) {
                    if (isSaving) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(18.dp),
                            strokeWidth = 2.dp,
                        )
                    } else {
                        Icon(
                            imageVector = Icons.Filled.Save,
                            contentDescription = "Save",
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(20.dp),
                        )
                    }
                }
            }
            Box {
                IconButton(
                    onClick = { menuExpanded = true },
                    modifier = Modifier.size(36.dp),
                ) {
                    Icon(Icons.Filled.MoreVert, contentDescription = "More options")
                }
                DocxOverflowMenu(
                    expanded = menuExpanded,
                    onDismiss = { menuExpanded = false },
                    printLayout = printLayout,
                    darkPaper = darkPaper,
                    onFindInFile = onOpenFind,
                    onOpenOutline = onOpenOutline,
                    onOpenWordCount = onOpenWordCount,
                    onTogglePrintLayout = onTogglePrintLayout,
                    onToggleDarkPaper = onToggleDarkPaper,
                    onSaveAs = onSaveAs,
                    onShare = onShare,
                )
            }
        },
    )
}

@Composable
fun DocxOverflowMenu(
    expanded: Boolean,
    onDismiss: () -> Unit,
    printLayout: Boolean,
    darkPaper: Boolean,
    onFindInFile: () -> Unit,
    onOpenOutline: () -> Unit,
    onOpenWordCount: () -> Unit,
    onTogglePrintLayout: () -> Unit,
    onToggleDarkPaper: () -> Unit,
    onSaveAs: () -> Unit,
    onShare: () -> Unit,
) {
    DropdownMenu(
        expanded = expanded,
        onDismissRequest = onDismiss,
    ) {
        DropdownMenuItem(
            leadingIcon = { Icon(Icons.Filled.Search, contentDescription = null) },
            text = { Text("Find in file") },
            onClick = { onDismiss(); onFindInFile() },
        )
        DropdownMenuItem(
            leadingIcon = { Icon(Icons.AutoMirrored.Filled.Toc, contentDescription = null) },
            text = { Text("Document outline") },
            onClick = { onDismiss(); onOpenOutline() },
        )
        DropdownMenuItem(
            leadingIcon = { Icon(Icons.Filled.Analytics, contentDescription = null) },
            text = { Text("Word count") },
            onClick = { onDismiss(); onOpenWordCount() },
        )
        HorizontalDivider(modifier = Modifier.padding(vertical = 4.dp))
        DropdownMenuItem(
            leadingIcon = { Icon(Icons.Filled.Description, contentDescription = null) },
            text = { Text("Print layout") },
            trailingIcon = {
                if (printLayout) Icon(Icons.Filled.Check, contentDescription = "Enabled")
            },
            onClick = { onDismiss(); onTogglePrintLayout() },
        )
        DropdownMenuItem(
            leadingIcon = { Icon(Icons.Filled.Contrast, contentDescription = null) },
            text = { Text(if (darkPaper) "View in light theme" else "View in dark theme") },
            onClick = { onDismiss(); onToggleDarkPaper() },
        )
        HorizontalDivider(modifier = Modifier.padding(vertical = 4.dp))
        DropdownMenuItem(
            leadingIcon = { Icon(Icons.Filled.SaveAs, contentDescription = null) },
            text = { Text("Save a copy") },
            onClick = { onDismiss(); onSaveAs() },
        )
        DropdownMenuItem(
            leadingIcon = { Icon(Icons.Filled.Share, contentDescription = null) },
            text = { Text("Share") },
            onClick = { onDismiss(); onShare() },
        )
    }
}

/**
 * Google Docs Android sticky formatting bar above the keyboard + optional expandable
 * two-tab `Text` / `Paragraph` rich formatting drawer.
 */
@Composable
fun GoogleDocsBottomEditorChrome(
    activeFormat: DocCharFormatting,
    activeParagraph: DocParagraph,
    formatPanelOpen: Boolean,
    onCloseFormatPanel: () -> Unit,
    onOpenFormatPanel: () -> Unit,
    onToggleBold: () -> Unit,
    onToggleItalic: () -> Unit,
    onToggleUnderline: () -> Unit,
    onToggleStrikethrough: () -> Unit,
    onToggleSubscript: () -> Unit,
    onToggleSuperscript: () -> Unit,
    onSelectTextColor: (Int?) -> Unit,
    onSelectHighlightColor: (Int?) -> Unit,
    onChangeFontSizeDelta: (Float) -> Unit,
    onClearFormatting: () -> Unit,
    onSelectStyle: (DocParagraphStyle) -> Unit,
    onSelectAlign: (DocTextAlign) -> Unit,
    onToggleListType: (DocListType) -> Unit,
    onChangeIndent: (Int) -> Unit,
    onSelectLineSpacing: (Float) -> Unit,
) {
    var selectedTab by remember { mutableIntStateOf(0) } // 0 = Text, 1 = Paragraph

    Surface(
        color = MaterialTheme.colorScheme.surfaceRowColor(),
        tonalElevation = 4.dp,
        shadowElevation = 6.dp,
        modifier = Modifier
            .fillMaxWidth()
            .navigationBarsPadding()
            .imePadding(),
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))

            // Always-accessible quick formatting strip above the keyboard
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
                    .padding(horizontal = 8.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                DocsFormatToggleButton(
                    checked = activeFormat.bold,
                    onClick = onToggleBold,
                    icon = Icons.Filled.FormatBold,
                    contentDescription = "Bold",
                )
                DocsFormatToggleButton(
                    checked = activeFormat.italic,
                    onClick = onToggleItalic,
                    icon = Icons.Filled.FormatItalic,
                    contentDescription = "Italic",
                )
                DocsFormatToggleButton(
                    checked = activeFormat.underline,
                    onClick = onToggleUnderline,
                    icon = Icons.Filled.FormatUnderlined,
                    contentDescription = "Underline",
                )
                DocsFormatToggleButton(
                    checked = activeFormat.strikethrough,
                    onClick = onToggleStrikethrough,
                    icon = Icons.Filled.FormatStrikethrough,
                    contentDescription = "Strikethrough",
                )

                // Color & highlight indicator pills
                ColorBarIconButton(
                    icon = Icons.Filled.FormatColorText,
                    indicatorColor = activeFormat.colorArgb?.let(::Color) ?: MaterialTheme.colorScheme.onSurface,
                    contentDescription = "Text color",
                    onClick = {
                        selectedTab = 0
                        onOpenFormatPanel()
                    },
                )
                ColorBarIconButton(
                    icon = Icons.Filled.BorderColor,
                    indicatorColor = activeFormat.highlightArgb?.let(::Color) ?: Color.Transparent,
                    contentDescription = "Highlight color",
                    onClick = {
                        selectedTab = 0
                        onOpenFormatPanel()
                    },
                )

                VerticalDivider(
                    modifier = Modifier
                        .height(22.dp)
                        .padding(horizontal = 4.dp),
                )

                DocsFormatToggleButton(
                    checked = activeParagraph.listType == DocListType.BULLET,
                    onClick = { onToggleListType(DocListType.BULLET) },
                    icon = Icons.AutoMirrored.Filled.FormatListBulleted,
                    contentDescription = "Bulleted list",
                )
                DocsFormatToggleButton(
                    checked = activeParagraph.listType == DocListType.NUMBER,
                    onClick = { onToggleListType(DocListType.NUMBER) },
                    icon = Icons.Filled.FormatListNumbered,
                    contentDescription = "Numbered list",
                )
                DocsFormatToggleButton(
                    checked = activeParagraph.listType == DocListType.CHECKLIST,
                    onClick = { onToggleListType(DocListType.CHECKLIST) },
                    icon = Icons.Filled.Checklist,
                    contentDescription = "Checklist",
                )

                VerticalDivider(
                    modifier = Modifier
                        .height(22.dp)
                        .padding(horizontal = 4.dp),
                )

                IconButton(
                    onClick = { onChangeIndent(-1) },
                    enabled = activeParagraph.indentLevel > 0,
                    modifier = Modifier.size(36.dp),
                ) {
                    Icon(
                        Icons.AutoMirrored.Filled.FormatIndentDecrease,
                        contentDescription = "Decrease indent",
                        modifier = Modifier.size(20.dp),
                    )
                }
                IconButton(
                    onClick = { onChangeIndent(+1) },
                    enabled = activeParagraph.indentLevel < 6,
                    modifier = Modifier.size(36.dp),
                ) {
                    Icon(
                        Icons.AutoMirrored.Filled.FormatIndentIncrease,
                        contentDescription = "Increase indent",
                        modifier = Modifier.size(20.dp),
                    )
                }

                IconButton(
                    onClick = {
                        val next = DocTextAlign.entries[(activeParagraph.align.ordinal + 1) % DocTextAlign.entries.size]
                        onSelectAlign(next)
                    },
                    modifier = Modifier.size(36.dp),
                ) {
                    Icon(
                        imageVector = when (activeParagraph.align) {
                            DocTextAlign.LEFT -> Icons.AutoMirrored.Filled.FormatAlignLeft
                            DocTextAlign.CENTER -> Icons.Filled.FormatAlignCenter
                            DocTextAlign.RIGHT -> Icons.AutoMirrored.Filled.FormatAlignRight
                            DocTextAlign.JUSTIFY -> Icons.Filled.FormatAlignJustify
                        },
                        contentDescription = "Cycle alignment",
                        modifier = Modifier.size(20.dp),
                    )
                }

                FilledTonalButton(
                    onClick = {
                        selectedTab = 0
                        onOpenFormatPanel()
                    },
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 0.dp),
                    modifier = Modifier
                        .padding(start = 4.dp)
                        .height(30.dp),
                ) {
                    Text(
                        text = activeParagraph.style.shortLabel,
                        style = MaterialTheme.typography.labelMedium,
                    )
                }
            }

            // Expandable Google Docs Text / Paragraph Format Sheet
            AnimatedVisibility(
                visible = formatPanelOpen,
                enter = expandVertically() + fadeIn(),
                exit = shrinkVertically() + fadeOut(),
            ) {
                Column(modifier = Modifier.fillMaxWidth()) {
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f))

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        SecondaryTabRow(
                            selectedTabIndex = selectedTab,
                            containerColor = Color.Transparent,
                            modifier = Modifier.weight(1f),
                        ) {
                            Tab(
                                selected = selectedTab == 0,
                                onClick = { selectedTab = 0 },
                                text = { Text("Text") },
                            )
                            Tab(
                                selected = selectedTab == 1,
                                onClick = { selectedTab = 1 },
                                text = { Text("Paragraph") },
                            )
                        }
                        IconButton(onClick = onCloseFormatPanel) {
                            Icon(Icons.Filled.Close, contentDescription = "Close formatting")
                        }
                    }

                    if (selectedTab == 0) {
                        TextFormatTabContent(
                            activeFormat = activeFormat,
                            activeStyle = activeParagraph.style,
                            onToggleBold = onToggleBold,
                            onToggleItalic = onToggleItalic,
                            onToggleUnderline = onToggleUnderline,
                            onToggleStrikethrough = onToggleStrikethrough,
                            onToggleSubscript = onToggleSubscript,
                            onToggleSuperscript = onToggleSuperscript,
                            onSelectStyle = onSelectStyle,
                            onChangeFontSizeDelta = onChangeFontSizeDelta,
                            onSelectTextColor = onSelectTextColor,
                            onSelectHighlightColor = onSelectHighlightColor,
                            onClearFormatting = onClearFormatting,
                        )
                    } else {
                        ParagraphFormatTabContent(
                            activeParagraph = activeParagraph,
                            onSelectAlign = onSelectAlign,
                            onToggleListType = onToggleListType,
                            onChangeIndent = onChangeIndent,
                            onSelectLineSpacing = onSelectLineSpacing,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun TextFormatTabContent(
    activeFormat: DocCharFormatting,
    activeStyle: DocParagraphStyle,
    onToggleBold: () -> Unit,
    onToggleItalic: () -> Unit,
    onToggleUnderline: () -> Unit,
    onToggleStrikethrough: () -> Unit,
    onToggleSubscript: () -> Unit,
    onToggleSuperscript: () -> Unit,
    onSelectStyle: (DocParagraphStyle) -> Unit,
    onChangeFontSizeDelta: (Float) -> Unit,
    onSelectTextColor: (Int?) -> Unit,
    onSelectHighlightColor: (Int?) -> Unit,
    onClearFormatting: () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        // Inline char toggles + Size stepper
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Row(horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                DocsFormatToggleButton(activeFormat.bold, onToggleBold, Icons.Filled.FormatBold, "Bold")
                DocsFormatToggleButton(activeFormat.italic, onToggleItalic, Icons.Filled.FormatItalic, "Italic")
                DocsFormatToggleButton(activeFormat.underline, onToggleUnderline, Icons.Filled.FormatUnderlined, "Underline")
                DocsFormatToggleButton(activeFormat.strikethrough, onToggleStrikethrough, Icons.Filled.FormatStrikethrough, "Strike")
                DocsFormatToggleButton(activeFormat.subscript, onToggleSubscript, Icons.Filled.Subscript, "Subscript")
                DocsFormatToggleButton(activeFormat.superscript, onToggleSuperscript, Icons.Filled.Superscript, "Superscript")
            }

            val currentSp = (activeFormat.fontSizeSp ?: activeStyle.fontSizeSp).toInt()
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconButton(
                    onClick = { onChangeFontSizeDelta(-1f) },
                    modifier = Modifier.size(32.dp),
                ) {
                    Icon(Icons.Filled.Remove, contentDescription = "Decrease size", modifier = Modifier.size(18.dp))
                }
                Text(
                    text = "$currentSp",
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.padding(horizontal = 4.dp),
                )
                IconButton(
                    onClick = { onChangeFontSizeDelta(+1f) },
                    modifier = Modifier.size(32.dp),
                ) {
                    Icon(Icons.Filled.Add, contentDescription = "Increase size", modifier = Modifier.size(18.dp))
                }
            }
        }

        // Google Docs Style selector strip
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            DocParagraphStyle.entries.forEach { style ->
                FilterChip(
                    selected = activeStyle == style,
                    onClick = { onSelectStyle(style) },
                    label = { Text(style.label, style = MaterialTheme.typography.labelMedium) },
                )
            }
        }

        // Text color swatches
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text(
                text = "Text",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.width(56.dp),
            )
            DOC_TEXT_COLORS.forEach { argb ->
                ColorSwatchCircle(
                    argb = argb,
                    autoColor = MaterialTheme.colorScheme.onSurface,
                    isNone = false,
                    selected = activeFormat.colorArgb == argb,
                    onClick = { onSelectTextColor(argb) },
                )
            }
        }

        // Highlight swatches + Clear formatting
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Row(
                modifier = Modifier
                    .weight(1f)
                    .horizontalScroll(rememberScrollState()),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Text(
                    text = "Highlight",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.width(56.dp),
                )
                DOC_HIGHLIGHT_COLORS.forEach { argb ->
                    ColorSwatchCircle(
                        argb = argb,
                        autoColor = Color.Transparent,
                        isNone = argb == null,
                        selected = activeFormat.highlightArgb == argb,
                        onClick = { onSelectHighlightColor(argb) },
                    )
                }
            }
            FilledTonalIconButton(
                onClick = onClearFormatting,
                modifier = Modifier.size(34.dp),
            ) {
                Icon(
                    Icons.Filled.FormatClear,
                    contentDescription = "Clear formatting",
                    modifier = Modifier.size(18.dp),
                )
            }
        }
    }
}

@Composable
private fun ParagraphFormatTabContent(
    activeParagraph: DocParagraph,
    onSelectAlign: (DocTextAlign) -> Unit,
    onToggleListType: (DocListType) -> Unit,
    onChangeIndent: (Int) -> Unit,
    onSelectLineSpacing: (Float) -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        // Alignment 4-way segmented selector
        SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
            val aligns = DocTextAlign.entries
            aligns.forEachIndexed { idx, align ->
                SegmentedButton(
                    selected = activeParagraph.align == align,
                    onClick = { onSelectAlign(align) },
                    shape = SegmentedButtonDefaults.itemShape(index = idx, count = aligns.size),
                    icon = {},
                    label = {
                        Icon(
                            imageVector = when (align) {
                                DocTextAlign.LEFT -> Icons.AutoMirrored.Filled.FormatAlignLeft
                                DocTextAlign.CENTER -> Icons.Filled.FormatAlignCenter
                                DocTextAlign.RIGHT -> Icons.AutoMirrored.Filled.FormatAlignRight
                                DocTextAlign.JUSTIFY -> Icons.Filled.FormatAlignJustify
                            },
                            contentDescription = align.name,
                            modifier = Modifier.size(18.dp),
                        )
                    },
                )
            }
        }

        // Lists + Indentation
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                DocsFormatToggleButton(
                    checked = activeParagraph.listType == DocListType.BULLET,
                    onClick = { onToggleListType(DocListType.BULLET) },
                    icon = Icons.AutoMirrored.Filled.FormatListBulleted,
                    contentDescription = "Bulleted list",
                )
                DocsFormatToggleButton(
                    checked = activeParagraph.listType == DocListType.NUMBER,
                    onClick = { onToggleListType(DocListType.NUMBER) },
                    icon = Icons.Filled.FormatListNumbered,
                    contentDescription = "Numbered list",
                )
                DocsFormatToggleButton(
                    checked = activeParagraph.listType == DocListType.CHECKLIST,
                    onClick = { onToggleListType(DocListType.CHECKLIST) },
                    icon = Icons.Filled.Checklist,
                    contentDescription = "Checklist",
                )
            }

            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                FilledTonalIconButton(
                    onClick = { onChangeIndent(-1) },
                    enabled = activeParagraph.indentLevel > 0,
                    modifier = Modifier.size(34.dp),
                ) {
                    Icon(Icons.AutoMirrored.Filled.FormatIndentDecrease, contentDescription = "Outdent", modifier = Modifier.size(18.dp))
                }
                Text(
                    text = "Indent ${activeParagraph.indentLevel}",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                FilledTonalIconButton(
                    onClick = { onChangeIndent(+1) },
                    enabled = activeParagraph.indentLevel < 6,
                    modifier = Modifier.size(34.dp),
                ) {
                    Icon(Icons.AutoMirrored.Filled.FormatIndentIncrease, contentDescription = "Indent", modifier = Modifier.size(18.dp))
                }
            }
        }

        // Line spacing chips
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                text = "Spacing",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            listOf(1.0f, 1.15f, 1.5f, 2.0f).forEach { spacing ->
                val selected = kotlin.math.abs(activeParagraph.lineSpacing - spacing) < 0.08f
                FilterChip(
                    selected = selected,
                    onClick = { onSelectLineSpacing(spacing) },
                    label = { Text(spacing.toString()) },
                )
            }
        }
    }
}

@Composable
internal fun DocsFormatToggleButton(
    checked: Boolean,
    onClick: () -> Unit,
    icon: ImageVector,
    contentDescription: String,
) {
    IconToggleButton(
        checked = checked,
        onCheckedChange = { onClick() },
        colors = IconButtonDefaults.iconToggleButtonColors(
            checkedContainerColor = MaterialTheme.colorScheme.primaryContainer,
            checkedContentColor = MaterialTheme.colorScheme.onPrimaryContainer,
        ),
        modifier = Modifier.size(36.dp),
    ) {
        Icon(icon, contentDescription = contentDescription, modifier = Modifier.size(20.dp))
    }
}

@Composable
internal fun ColorBarIconButton(
    icon: ImageVector,
    indicatorColor: Color,
    contentDescription: String,
    onClick: () -> Unit,
) {
    IconButton(onClick = onClick, modifier = Modifier.size(36.dp)) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Icon(icon, contentDescription = contentDescription, modifier = Modifier.size(18.dp))
            Spacer(Modifier.height(1.dp))
            Box(
                modifier = Modifier
                    .width(16.dp)
                    .height(3.dp)
                    .clip(CircleShape)
                    .background(
                        if (indicatorColor == Color.Transparent) {
                            MaterialTheme.colorScheme.outlineVariant
                        } else {
                            indicatorColor
                        },
                    ),
            )
        }
    }
}

@Composable
internal fun ColorSwatchCircle(
    argb: Int?,
    autoColor: Color,
    isNone: Boolean,
    selected: Boolean,
    onClick: () -> Unit,
) {
    val fill = argb?.let(::Color) ?: autoColor
    Box(
        modifier = Modifier
            .size(28.dp)
            .clip(CircleShape)
            .background(if (isNone) MaterialTheme.colorScheme.surface else fill)
            .border(
                width = if (selected) 2.5.dp else 1.dp,
                color = if (selected) {
                    MaterialTheme.colorScheme.primary
                } else {
                    MaterialTheme.colorScheme.outlineVariant
                },
                shape = CircleShape,
            )
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        if (isNone) {
            Icon(
                Icons.Filled.Close,
                contentDescription = "None",
                modifier = Modifier.size(14.dp),
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        } else if (selected) {
            val checkTint = if (argb == null || argb == 0xFF1F1F1F.toInt() || argb == 0xFF1A73E8.toInt()) {
                Color.White
            } else {
                Color.Black
            }
            Icon(
                Icons.Filled.Check,
                contentDescription = "Selected",
                modifier = Modifier.size(15.dp),
                tint = checkTint,
            )
        }
    }
}

/** Google Docs `+` Insert Bottom Sheet (Link, Image, Table, Horizontal line, Page break). */
@Composable
fun GoogleDocsInsertSheet(
    onInsertLink: () -> Unit,
    onInsertImage: () -> Unit,
    onInsertTable: () -> Unit,
    onInsertHorizontalRule: () -> Unit,
    onInsertPageBreak: () -> Unit,
    onDismiss: () -> Unit,
) {
    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp)
                .padding(bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Text(
                text = "Insert",
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp),
            )
            InsertSheetRow(Icons.Filled.Link, "Link", "Attach a clickable web URL") {
                onDismiss(); onInsertLink()
            }
            InsertSheetRow(Icons.Filled.Image, "Image", "Insert a photo from your device") {
                onDismiss(); onInsertImage()
            }
            InsertSheetRow(Icons.Filled.TableChart, "Table", "Insert an editable grid of rows and columns") {
                onDismiss(); onInsertTable()
            }
            InsertSheetRow(Icons.Filled.HorizontalRule, "Horizontal line", "Separate sections visually") {
                onDismiss(); onInsertHorizontalRule()
            }
            InsertSheetRow(Icons.Filled.InsertPageBreak, "Page break", "Start the next section on a new page") {
                onDismiss(); onInsertPageBreak()
            }
        }
    }
}

@Composable
private fun InsertSheetRow(
    icon: ImageVector,
    title: String,
    subtitle: String,
    onClick: () -> Unit,
) {
    Surface(
        shape = MaterialTheme.shapes.large,
        color = MaterialTheme.colorScheme.surfaceRowColor(),
        modifier = Modifier
            .fillMaxWidth()
            .clip(MaterialTheme.shapes.large)
            .clickable(onClick = onClick),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
            )
            Column(modifier = Modifier.weight(1f)) {
                Text(title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Medium)
                Text(
                    subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
fun InsertLinkDialog(
    initialText: String,
    initialUrl: String,
    onConfirm: (text: String, url: String) -> Unit,
    onDismiss: () -> Unit,
) {
    var linkText by remember(initialText) { mutableStateOf(initialText) }
    var url by remember(initialUrl) { mutableStateOf(initialUrl.ifBlank { "https://" }) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Insert link") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(
                    value = linkText,
                    onValueChange = { linkText = it },
                    label = { Text("Text") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = url,
                    onValueChange = { url = it },
                    label = { Text("Link URL") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        },
        confirmButton = {
            Button(
                onClick = { onConfirm(linkText.ifBlank { url }.trim(), url.trim()) },
                enabled = url.trim().isNotEmpty(),
            ) {
                Text("Apply")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel") }
        },
    )
}

@Composable
fun InsertTableDialog(
    onConfirm: (rows: Int, cols: Int) -> Unit,
    onDismiss: () -> Unit,
) {
    var rows by remember { mutableIntStateOf(3) }
    var cols by remember { mutableIntStateOf(3) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Insert table") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
                TableDimensionStepper("Columns", cols, 1..6) { cols = it }
                TableDimensionStepper("Rows", rows, 1..10) { rows = it }
            }
        },
        confirmButton = {
            Button(onClick = { onConfirm(rows, cols) }) { Text("Insert table") }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel") }
        },
    )
}

@Composable
private fun TableDimensionStepper(
    label: String,
    value: Int,
    range: IntRange,
    onChange: (Int) -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Text(label, style = MaterialTheme.typography.titleSmall)
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            FilledTonalIconButton(
                onClick = { if (value > range.first) onChange(value - 1) },
                enabled = value > range.first,
                modifier = Modifier.size(34.dp),
            ) {
                Icon(Icons.Filled.Remove, contentDescription = "Decrease $label", modifier = Modifier.size(18.dp))
            }
            Text(
                text = value.toString(),
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.width(28.dp),
                textAlign = androidx.compose.ui.text.style.TextAlign.Center,
            )
            FilledTonalIconButton(
                onClick = { if (value < range.last) onChange(value + 1) },
                enabled = value < range.last,
                modifier = Modifier.size(34.dp),
            ) {
                Icon(Icons.Filled.Add, contentDescription = "Increase $label", modifier = Modifier.size(18.dp))
            }
        }
    }
}

@Composable
fun WordCountDialog(
    stats: DocStats,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Word count") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                StatRow("Words", stats.words.toString())
                StatRow("Characters", stats.characters.toString())
                StatRow("Characters excluding spaces", stats.charactersNoSpaces.toString())
                StatRow("Paragraphs", stats.paragraphs.toString())
                StatRow("Pages / sections", stats.sections.toString())
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text("Close") }
        },
    )
}

@Composable
private fun StatRow(label: String, value: String) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Text(
            text = value,
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.SemiBold,
        )
    }
}

@Composable
fun DocumentOutlineSheet(
    entries: List<DocOutlineEntry>,
    onSelectEntry: (DocOutlineEntry) -> Unit,
    onDismiss: () -> Unit,
) {
    ModalBottomSheet(onDismissRequest = onDismiss) {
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
            if (entries.isEmpty()) {
                Text(
                    text = "Headings and titles you apply to text will appear here for quick navigation.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 12.dp),
                )
            } else {
                entries.forEach { entry ->
                    val indentDp = when (entry.style) {
                        DocParagraphStyle.TITLE -> 0.dp
                        DocParagraphStyle.SUBTITLE, DocParagraphStyle.HEADING_1 -> 8.dp
                        DocParagraphStyle.HEADING_2 -> 20.dp
                        DocParagraphStyle.HEADING_3 -> 32.dp
                        DocParagraphStyle.HEADING_4 -> 44.dp
                        DocParagraphStyle.NORMAL -> 0.dp
                    }
                    Surface(
                        shape = MaterialTheme.shapes.large,
                        color = MaterialTheme.colorScheme.surfaceRowColor(),
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(MaterialTheme.shapes.large)
                            .clickable {
                                onDismiss()
                                onSelectEntry(entry)
                            },
                    ) {
                        Row(
                            modifier = Modifier.padding(
                                start = 16.dp + indentDp,
                                end = 16.dp,
                                top = 12.dp,
                                bottom = 12.dp,
                            ),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            Text(
                                text = entry.style.shortLabel,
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
