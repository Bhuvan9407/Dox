package com.bhuvan.dox.ui.reader

import java.util.BitSet
import kotlin.math.max
import kotlin.math.min

/** Zero-based cell coordinate. */
data class CellRef(val row: Int, val col: Int) {
    fun toA1(): String = "${colToLetters(col)}${row + 1}"

    companion object {
        fun parse(ref: String): CellRef? {
            var i = 0
            val len = ref.length
            var col = 0
            var hasCol = false
            while (i < len) {
                val c = ref[i]
                if (c in 'A'..'Z') {
                    col = col * 26 + (c - 'A' + 1)
                    hasCol = true
                    i++
                } else if (c in 'a'..'z') {
                    col = col * 26 + (c - 'a' + 1)
                    hasCol = true
                    i++
                } else {
                    break
                }
            }
            if (!hasCol || i >= len) return null
            var row = 0
            var hasRow = false
            while (i < len) {
                val c = ref[i]
                if (c in '0'..'9') {
                    row = row * 10 + (c - '0')
                    hasRow = true
                    i++
                } else {
                    break
                }
            }
            if (!hasRow || row <= 0 || col <= 0) return null
            return CellRef(row - 1, col - 1)
        }

        fun colToLetters(colIndex: Int): String {
            var n = colIndex + 1
            val sb = StringBuilder(3)
            while (n > 0) {
                val rem = (n - 1) % 26
                sb.append(('A'.code + rem).toChar())
                n = (n - 1) / 26
            }
            return sb.reverse().toString()
        }

        fun lettersToCol(letters: String): Int {
            var col = 0
            for (c in letters) {
                col = when (c) {
                    in 'A'..'Z' -> col * 26 + (c - 'A' + 1)
                    in 'a'..'z' -> col * 26 + (c - 'a' + 1)
                    else -> return -1
                }
            }
            return col - 1
        }
    }
}

/** Zero-based inclusive rectangular range. */
data class CellRange(
    val startRow: Int,
    val startCol: Int,
    val endRow: Int,
    val endCol: Int,
) {
    val normalized: CellRange
        get() = CellRange(
            min(startRow, endRow),
            min(startCol, endCol),
            max(startRow, endRow),
            max(startCol, endCol),
        )

    fun contains(row: Int, col: Int): Boolean =
        row in startRow..endRow && col in startCol..endCol

    fun isSingleCell(): Boolean = startRow == endRow && startCol == endCol

    fun toA1(): String =
        if (isSingleCell()) CellRef(startRow, startCol).toA1()
        else "${CellRef(startRow, startCol).toA1()}:${CellRef(endRow, endCol).toA1()}"

    companion object {
        fun parse(ref: String): CellRange? {
            val clean = ref.trim()
            val colon = clean.indexOf(':')
            return if (colon < 0) {
                val single = CellRef.parse(clean) ?: return null
                CellRange(single.row, single.col, single.row, single.col)
            } else {
                val a = CellRef.parse(clean.substring(0, colon)) ?: return null
                val b = CellRef.parse(clean.substring(colon + 1)) ?: return null
                CellRange(
                    min(a.row, b.row),
                    min(a.col, b.col),
                    max(a.row, b.row),
                    max(a.col, b.col),
                )
            }
        }
    }
}

/** Rich text run inside a shared string `<si>`. */
data class RichTextRun(
    val text: String,
    val bold: Boolean = false,
    val italic: Boolean = false,
    val underline: Boolean = false,
    val strike: Boolean = false,
    val colorArgb: Int? = null,
    val fontSizePt: Float? = null,
)

/** Shared strings table keeping plain strings flat and rich runs sparse. */
class SharedStrings(
    val strings: List<String> = emptyList(),
    val richRuns: Map<Int, List<RichTextRun>> = emptyMap(),
) {
    val size: Int get() = strings.size
    fun get(index: Int): String = if (index in strings.indices) strings[index] else ""
    fun getRuns(index: Int): List<RichTextRun>? = richRuns[index]
}

enum class SheetVisibility { VISIBLE, HIDDEN, VERY_HIDDEN }

data class SheetMeta(
    val name: String,
    val sheetId: Int,
    val xmlPath: String,
    val visibility: SheetVisibility = SheetVisibility.VISIBLE,
    val tabColorArgb: Int? = null,
)

enum class XlsxBorderStyle(val rank: Int) {
    NONE(0),
    HAIR(1),
    DOTTED(2),
    DASH_DOT_DOT(3),
    DASH_DOT(4),
    DASHED(5),
    THIN(6),
    MEDIUM_DASH_DOT_DOT(7),
    SLANT_DASH_DOT(8),
    MEDIUM_DASH_DOT(9),
    MEDIUM_DASHED(10),
    MEDIUM(11),
    THICK(12),
    DOUBLE(13);

    companion object {
        fun fromXml(value: String?): XlsxBorderStyle = when (value) {
            "hair" -> HAIR
            "dotted" -> DOTTED
            "dashDotDot" -> DASH_DOT_DOT
            "dashDot" -> DASH_DOT
            "dashed" -> DASHED
            "thin" -> THIN
            "mediumDashDotDot" -> MEDIUM_DASH_DOT_DOT
            "slantDashDot" -> SLANT_DASH_DOT
            "mediumDashDot" -> MEDIUM_DASH_DOT
            "mediumDashed" -> MEDIUM_DASHED
            "medium" -> MEDIUM
            "thick" -> THICK
            "double" -> DOUBLE
            else -> NONE
        }
    }
}

data class XlsxBorderSide(
    val style: XlsxBorderStyle = XlsxBorderStyle.NONE,
    val colorArgb: Int = 0xFF000000.toInt(),
) {
    val isVisible: Boolean get() = style != XlsxBorderStyle.NONE
}

data class XlsxBorders(
    val left: XlsxBorderSide = XlsxBorderSide(),
    val right: XlsxBorderSide = XlsxBorderSide(),
    val top: XlsxBorderSide = XlsxBorderSide(),
    val bottom: XlsxBorderSide = XlsxBorderSide(),
)

enum class XlsxHAlign { GENERAL, LEFT, CENTER, RIGHT, FILL, JUSTIFY, CENTER_CONTINUOUS, DISTRIBUTED }
enum class XlsxVAlign { TOP, CENTER, BOTTOM, JUSTIFY, DISTRIBUTED }

/** Fully resolved cell style corresponding to one `cellXfs` entry. */
data class CellStyle(
    val numFmtId: Int = 0,
    val formatCode: String = "General",
    val fontName: String = "Calibri",
    val fontSizePt: Float = 11f,
    val fontColorArgb: Int = 0xFF000000.toInt(),
    val hasExplicitFontColor: Boolean = false,
    val bold: Boolean = false,
    val italic: Boolean = false,
    val underline: Boolean = false,
    val strike: Boolean = false,
    val fillColorArgb: Int? = null,
    val borders: XlsxBorders = XlsxBorders(),
    val hAlign: XlsxHAlign = XlsxHAlign.GENERAL,
    val vAlign: XlsxVAlign = XlsxVAlign.BOTTOM,
    val wrapText: Boolean = false,
    val indent: Int = 0,
    val rotation: Int = 0,
) {
    companion object {
        val DEFAULT = CellStyle()
    }
}

/** Differential style from `styles.xml <dxfs>` used by conditional formatting. */
data class DxfStyle(
    val fillColorArgb: Int? = null,
    val fontColorArgb: Int? = null,
    val bold: Boolean? = null,
    val italic: Boolean? = null,
)

enum class CfOperator {
    LESS_THAN, LESS_THAN_OR_EQUAL, GREATER_THAN, GREATER_THAN_OR_EQUAL,
    EQUAL, NOT_EQUAL, BETWEEN, NOT_BETWEEN;

    companion object {
        fun fromXml(op: String?): CfOperator? = when (op) {
            "lessThan" -> LESS_THAN
            "lessThanOrEqual" -> LESS_THAN_OR_EQUAL
            "greaterThan" -> GREATER_THAN
            "greaterThanOrEqual" -> GREATER_THAN_OR_EQUAL
            "equal" -> EQUAL
            "notEqual" -> NOT_EQUAL
            "between" -> BETWEEN
            "notBetween" -> NOT_BETWEEN
            else -> null
        }
    }
}

sealed interface ConditionalFormatRule {
    val ranges: List<CellRange>

    data class CellIs(
        override val ranges: List<CellRange>,
        val operator: CfOperator,
        val formula1: Double,
        val formula2: Double?,
        val dxfId: Int,
    ) : ConditionalFormatRule

    data class ColorScale(
        override val ranges: List<CellRange>,
        val colorsArgb: List<Int>,
    ) : ConditionalFormatRule
}

/** Resolved styles table parsed from `styles.xml` and `theme1.xml`. */
class StyleTable(
    val cellStyles: List<CellStyle> = listOf(CellStyle.DEFAULT),
    val customNumFmts: Map<Int, String> = emptyMap(),
    val dxfStyles: List<DxfStyle> = emptyList(),
) {
    fun get(styleIndex: Int): CellStyle =
        if (styleIndex in cellStyles.indices) cellStyles[styleIndex] else CellStyle.DEFAULT
    fun getDxf(dxfId: Int): DxfStyle? = dxfStyles.getOrNull(dxfId)
}

/**
 * Cell type codes stored inside [SheetData.types].
 */
object XlsxCellType {
    const val EMPTY: Byte = 0
    const val NUMBER: Byte = 1
    const val SHARED_STRING: Byte = 2
    const val LOCAL_STRING: Byte = 3   // inlineStr or cached formula string (t="str")
    const val BOOLEAN: Byte = 4
    const val ERROR: Byte = 5
}

/** Read-only view of a cell lookup returned without allocating during bulk draws. */
data class CellSnapshot(
    val row: Int,
    val col: Int,
    val type: Byte,
    val styleIndex: Int,
    val numberValue: Double,
    val textValue: String?,
    val formula: String?,
    val sharedStringIndex: Int = -1,
)

/**
 * Compact CSR (Compressed Sparse Row) primitive-array storage for one worksheet.
 *
 * A 200,000-row x 5-column sheet (1,000,000 cells) lives in ~10 primitive arrays (~27 MB)
 * with zero per-cell or per-row wrapper objects.
 */
class SheetData(
    val meta: SheetMeta,
    val maxRow: Int,
    val maxCol: Int,
    val rowIndices: IntArray,
    val rowOffsets: IntArray,
    val cellCols: IntArray,
    val cellTypes: ByteArray,
    val cellStyles: IntArray,
    val cellNumbers: DoubleArray,
    val cellStringRefs: IntArray,
    val cellFormulaRefs: IntArray,
    val localStrings: Array<String>,
    val formulas: Array<String>,
    val colWidthsChars: Map<Int, Float>,
    val hiddenCols: BitSet,
    val rowHeightsPt: Map<Int, Float>,
    val hiddenRows: BitSet,
    val defaultColWidthChars: Float = 8.43f,
    val defaultRowHeightPt: Float = 15f,
    val mergedRanges: List<CellRange> = emptyList(),
    val frozenRows: Int = 0,
    val frozenCols: Int = 0,
    val showGridLines: Boolean = true,
    val rightToLeft: Boolean = false,
    val hyperlinks: Map<Long, String> = emptyMap(),
    val comments: Map<Long, String> = emptyMap(),
    val conditionalFormats: List<ConditionalFormatRule> = emptyList(),
) {
    /** Index of populated row [row] inside [rowIndices], or negative insertion point if absent. */
    fun findRowSlot(row: Int): Int = rowIndices.binarySearch(row)

    /** Index of populated cell `(row, col)` inside flat cell arrays, or `-1` if empty. */
    fun findCellIndex(row: Int, col: Int): Int {
        val rowSlot = findRowSlot(row)
        if (rowSlot < 0) return -1
        val start = rowOffsets[rowSlot]
        val end = rowOffsets[rowSlot + 1]
        val found = cellCols.binarySearch(col, fromIndex = start, toIndex = end)
        return if (found >= 0) found else -1
    }

    /** Returns the [CellRange] covering `(row, col)`, or null if unmerged. */
    fun findMerge(row: Int, col: Int): CellRange? {
        for (i in mergedRanges.indices) {
            val r = mergedRanges[i]
            if (r.contains(row, col)) return r
        }
        return null
    }

    /** Returns raw display string (unformatted) for a cell index inside [localStrings] / [sharedStrings]. */
    fun rawTextAt(cellIndex: Int, sharedStrings: SharedStrings): String = when (cellTypes[cellIndex]) {
        XlsxCellType.SHARED_STRING -> sharedStrings.get(cellStringRefs[cellIndex])
        XlsxCellType.LOCAL_STRING, XlsxCellType.ERROR -> {
            val idx = cellStringRefs[cellIndex]
            if (idx in localStrings.indices) localStrings[idx] else ""
        }
        XlsxCellType.BOOLEAN -> if (cellNumbers[cellIndex] != 0.0) "TRUE" else "FALSE"
        XlsxCellType.NUMBER -> cellNumbers[cellIndex].toString()
        else -> ""
    }

    fun formulaAt(cellIndex: Int): String? {
        val idx = cellFormulaRefs[cellIndex]
        return if (idx in formulas.indices) formulas[idx] else null
    }

    fun getCell(row: Int, col: Int, sharedStrings: SharedStrings): CellSnapshot? {
        val idx = findCellIndex(row, col)
        if (idx < 0) return null
        val type = cellTypes[idx]
        val sIdx = if (type == XlsxCellType.SHARED_STRING) cellStringRefs[idx] else -1
        val text = when (type) {
            XlsxCellType.SHARED_STRING -> sharedStrings.get(sIdx)
            XlsxCellType.LOCAL_STRING, XlsxCellType.ERROR -> {
                val lIdx = cellStringRefs[idx]
                if (lIdx in localStrings.indices) localStrings[lIdx] else ""
            }
            else -> null
        }
        return CellSnapshot(
            row = row,
            col = col,
            type = type,
            styleIndex = cellStyles[idx],
            numberValue = cellNumbers[idx],
            textValue = text,
            formula = formulaAt(idx),
            sharedStringIndex = sIdx,
        )
    }

    fun colWidthChars(col: Int): Float = colWidthsChars[col] ?: defaultColWidthChars
    fun rowHeightPt(row: Int): Float = rowHeightsPt[row] ?: defaultRowHeightPt
    fun isColHidden(col: Int): Boolean = hiddenCols.get(col)
    fun isRowHidden(row: Int): Boolean = hiddenRows.get(row)

    val cellCount: Int get() = cellCols.size
    val populatedRowCount: Int get() = rowIndices.size
}

/** Packs `(row, col)` into a primitive `Long` key with zero heap allocation. */
fun packCellKey(row: Int, col: Int): Long = (row.toLong() shl 32) or (col.toLong() and 0xFFFFFFFFL)

/** Loaded workbook metadata plus lazily-parsed sheet cache. */
class XlsxWorkbook(
    val sourcePath: String,
    val sheets: List<SheetMeta>,
    val date1904: Boolean,
    val styles: StyleTable,
    val sharedStrings: SharedStrings,
    val themeColors: IntArray = XlsxStyles.DEFAULT_THEME_COLORS,
    private val sheetCache: MutableMap<Int, SheetData> = HashMap(),
) {
    fun getCachedSheet(index: Int): SheetData? = sheetCache[index]
    fun putCachedSheet(index: Int, data: SheetData) {
        sheetCache[index] = data
    }
    fun clearSheetCache() {
        sheetCache.clear()
    }
}

/** Categorized error thrown when opening unsupported or malformed Excel files. */
sealed class XlsxOpenException(message: String, cause: Throwable? = null) : Exception(message, cause) {
    class EncryptedFile : XlsxOpenException("This Excel file is password-protected or encrypted.")
    class LegacyXls : XlsxOpenException("Legacy binary .xls files aren't supported yet. Open it with another app or save as .xlsx.")
    class InvalidArchive(message: String, cause: Throwable? = null) : XlsxOpenException(message, cause)
}

/** Maps Excel font family names to Dox's bundled metric-compatible TTF files under `assets/fonts/`. */
object XlsxFontMapper {
    fun assetFileName(excelFont: String, bold: Boolean, italic: Boolean): String {
        val base = when (excelFont.trim().lowercase()) {
            "calibri", "calibri light", "aptos", "aptos narrow", "aptos display", "carlito" -> "Carlito"
            "cambria", "georgia", "caladea" -> "Caladea"
            "arial narrow", "liberation sans narrow" -> "LiberationSansNarrow"
            "times new roman", "times", "garamond", "palatino", "liberation serif" -> "LiberationSerif"
            "courier new", "courier", "consolas", "lucida console", "liberation mono" -> "LiberationMono"
            else -> "LiberationSans" // Arial, Helvetica, Segoe UI, Verdana, Tahoma, Roboto, fallback
        }
        val suffix = when {
            bold && italic -> "BoldItalic"
            bold -> "Bold"
            italic -> "Italic"
            else -> "Regular"
        }
        return "$base-$suffix.ttf"
    }
}
