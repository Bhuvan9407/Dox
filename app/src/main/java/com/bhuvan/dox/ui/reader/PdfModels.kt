package com.bhuvan.dox.ui.reader

import androidx.compose.runtime.Immutable

@Immutable
data class PdfNormPoint(val x: Float, val y: Float)

@Immutable
data class PdfNormRect(
    val left: Float,
    val top: Float,
    val right: Float,
    val bottom: Float,
)

@Immutable
data class PdfTextBlock(
    val id: Long,
    val pageIndex: Int,
    val text: String,
    val bounds: PdfNormRect,
    val fontSizePt: Float,
)

@Immutable
data class PdfPageTextIndex(
    val pageIndex: Int,
    val text: String,
    val charBounds: List<PdfNormRect?>,
    val textBlocks: List<PdfTextBlock> = emptyList(),
)

@Immutable
data class PdfSearchMatch(
    val pageIndex: Int,
    val rects: List<PdfNormRect>,
    val snippet: String,
)

enum class PdfEditTool {
    PAN,
    DRAW,
    HIGHLIGHT,
    TEXT,
    ERASE,
}

sealed interface PdfAnnotation {
    val id: Long
    val pageIndex: Int

    @Immutable
    data class InkStroke(
        override val id: Long,
        override val pageIndex: Int,
        val points: List<PdfNormPoint>,
        val colorArgb: Int,
        val widthNorm: Float,
        val isHighlight: Boolean,
    ) : PdfAnnotation

    @Immutable
    data class TextNote(
        override val id: Long,
        override val pageIndex: Int,
        val x: Float,
        val y: Float,
        val text: String,
        val colorArgb: Int,
        val fontSizeNorm: Float,
    ) : PdfAnnotation

    /** Covers an existing PDF text block and replaces it with [newText]. */
    @Immutable
    data class TextEdit(
        override val id: Long,
        override val pageIndex: Int,
        val bounds: PdfNormRect,
        val originalText: String,
        val newText: String,
        val colorArgb: Int,
        val fontSizePt: Float,
    ) : PdfAnnotation
}

@Immutable
data class PdfPageMeta(
    val index: Int,
    val widthPx: Int,
    val heightPx: Int,
) {
    val aspectRatio: Float
        get() = if (heightPx > 0) widthPx.toFloat() / heightPx.toFloat() else 0.707f
}
