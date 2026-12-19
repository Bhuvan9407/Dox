package com.bhuvan.dox.ui.reader

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb

/** Built-in Google Docs / Word paragraph styles supported in the editor & OOXML serializer. */
enum class DocParagraphStyle(
    val label: String,
    val shortLabel: String,
    val fontSizeSp: Float,
    val isBoldDefault: Boolean,
    val isMutedDefault: Boolean,
    val wordStyleId: String,
) {
    NORMAL("Normal text", "Normal", 15f, false, false, "Normal"),
    TITLE("Title", "Title", 28f, true, false, "Title"),
    SUBTITLE("Subtitle", "Subtitle", 17f, false, true, "Subtitle"),
    HEADING_1("Heading 1", "H1", 23f, true, false, "Heading1"),
    HEADING_2("Heading 2", "H2", 19f, true, false, "Heading2"),
    HEADING_3("Heading 3", "H3", 16.5f, true, false, "Heading3"),
    HEADING_4("Heading 4", "H4", 15.5f, true, false, "Heading4"),
    ;

    val isHeading: Boolean
        get() = this != NORMAL

    companion object {
        fun fromWordStyleId(styleId: String?): DocParagraphStyle {
            val norm = styleId?.trim()?.lowercase() ?: return NORMAL
            return when {
                norm == "title" -> TITLE
                norm == "subtitle" -> SUBTITLE
                norm == "heading1" || norm == "heading 1" || norm == "h1" -> HEADING_1
                norm == "heading2" || norm == "heading 2" || norm == "h2" -> HEADING_2
                norm == "heading3" || norm == "heading 3" || norm == "h3" -> HEADING_3
                norm == "heading4" || norm == "heading 4" || norm == "h4" -> HEADING_4
                else -> NORMAL
            }
        }
    }
}

enum class DocTextAlign(val wordVal: String) {
    LEFT("left"),
    CENTER("center"),
    RIGHT("right"),
    JUSTIFY("both"),
    ;

    companion object {
        fun fromWordVal(v: String?): DocTextAlign = when (v?.trim()?.lowercase()) {
            "center" -> CENTER
            "right", "end" -> RIGHT
            "both", "distribute" -> JUSTIFY
            else -> LEFT
        }
    }
}

enum class DocListType {
    NONE,
    BULLET,
    NUMBER,
    CHECKLIST,
}

/** Character-level formatting attached to a text span or the current typing cursor. */
data class DocCharFormatting(
    val bold: Boolean = false,
    val italic: Boolean = false,
    val underline: Boolean = false,
    val strikethrough: Boolean = false,
    val subscript: Boolean = false,
    val superscript: Boolean = false,
    val colorArgb: Int? = null,
    val highlightArgb: Int? = null,
    val fontSizeSp: Float? = null,
    val linkUrl: String? = null,
) {
    fun isDefault(): Boolean =
        !bold &&
            !italic &&
            !underline &&
            !strikethrough &&
            !subscript &&
            !superscript &&
            colorArgb == null &&
            highlightArgb == null &&
            fontSizeSp == null &&
            linkUrl == null
}

data class DocTextSpan(
    val start: Int,
    val endExclusive: Int,
    val format: DocCharFormatting,
)

data class DocParagraph(
    val id: Long,
    val text: String = "",
    val spans: List<DocTextSpan> = emptyList(),
    val style: DocParagraphStyle = DocParagraphStyle.NORMAL,
    val align: DocTextAlign = DocTextAlign.LEFT,
    val listType: DocListType = DocListType.NONE,
    val checked: Boolean = false,
    val indentLevel: Int = 0,
    val lineSpacing: Float = 1.15f,
)

data class DocTableCell(
    val id: Long,
    val text: String = "",
    val bold: Boolean = false,
    val isHeader: Boolean = false,
)

data class DocImageAsset(
    val mediaPath: String,
    val mimeType: String,
    val bytes: ByteArray,
    val widthEmu: Long = DEFAULT_WIDTH_EMU,
    val heightEmu: Long = DEFAULT_HEIGHT_EMU,
) {
    companion object {
        // 5.5 inches x 3.6 inches fallback in OOXML EMU (914,400 EMU per inch)
        const val DEFAULT_WIDTH_EMU = 5_029_200L
        const val DEFAULT_HEIGHT_EMU = 3_291_840L
    }

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is DocImageAsset) return false
        return mediaPath == other.mediaPath &&
            mimeType == other.mimeType &&
            widthEmu == other.widthEmu &&
            heightEmu == other.heightEmu &&
            bytes.contentEquals(other.bytes)
    }

    override fun hashCode(): Int {
        var result = mediaPath.hashCode()
        result = 31 * result + mimeType.hashCode()
        result = 31 * result + bytes.contentHashCode()
        return result
    }
}

sealed interface DocxBlock {
    val id: Long

    data class TextSection(
        override val id: Long,
        val paragraphs: List<DocParagraph>,
    ) : DocxBlock {
        val combinedText: String
            get() = paragraphs.joinToString("\n") { it.text }
    }

    data class TableBlock(
        override val id: Long,
        val rows: List<List<DocTableCell>>,
    ) : DocxBlock

    data class ImageBlock(
        override val id: Long,
        val asset: DocImageAsset,
    ) : DocxBlock

    data class HorizontalRule(
        override val id: Long,
    ) : DocxBlock

    data class PageBreak(
        override val id: Long,
    ) : DocxBlock
}

data class DocxDocument(
    val blocks: List<DocxBlock>,
) {
    companion object {
        fun empty(idGen: () -> Long): DocxDocument = DocxDocument(
            blocks = listOf(
                DocxBlock.TextSection(
                    id = idGen(),
                    paragraphs = listOf(DocParagraph(id = idGen())),
                ),
            ),
        )
    }
}

data class DocOutlineEntry(
    val blockId: Long,
    val paragraphId: Long,
    val title: String,
    val style: DocParagraphStyle,
)

data class DocSearchMatch(
    val blockId: Long,
    val startInSection: Int,
    val endInSection: Int,
    val tableRow: Int = -1,
    val tableCol: Int = -1,
)

data class DocStats(
    val words: Int,
    val characters: Int,
    val charactersNoSpaces: Int,
    val paragraphs: Int,
    val sections: Int,
)

/** Google Docs curated palette swatches used in Text Color and Highlight Color pickers. */
val DOC_TEXT_COLORS: List<Int?> = listOf(
    null, // Auto
    Color(0xFF1F1F1F).toArgb(),
    Color(0xFF5F6368).toArgb(),
    Color(0xFFC5221F).toArgb(),
    Color(0xFFE37400).toArgb(),
    Color(0xFF137333).toArgb(),
    Color(0xFF1A73E8).toArgb(),
    Color(0xFF8430CE).toArgb(),
)

val DOC_HIGHLIGHT_COLORS: List<Int?> = listOf(
    null, // None
    Color(0xFFFFF176).toArgb(),
    Color(0xFF80DEEA).toArgb(),
    Color(0xFFA5D6A7).toArgb(),
    Color(0xFFF48FB1).toArgb(),
    Color(0xFFFFCC80).toArgb(),
    Color(0xFFCE93D8).toArgb(),
)
