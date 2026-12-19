package com.bhuvan.dox.ui.reader

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import com.bhuvan.dox.ui.reader.formula.FormulaCellProvider
import com.bhuvan.dox.ui.reader.formula.FormulaEngine
import com.bhuvan.dox.ui.reader.formula.FormulaError
import com.bhuvan.dox.ui.reader.formula.FormulaValue
import com.bhuvan.dox.ui.reader.formula.SheetCellKey
import java.util.TreeMap
import kotlin.math.abs
import kotlin.math.max

/** Parsed result of user text entered into a spreadsheet cell. */
sealed interface ParsedCellInput {
    data object Empty : ParsedCellInput
    data class NumberInput(val value: Double, val suggestedFormat: String? = null) : ParsedCellInput
    data class TextInput(val value: String) : ParsedCellInput
    data class BoolInput(val value: Boolean) : ParsedCellInput
    data class FormulaInput(val formula: String) : ParsedCellInput
}

/** Parses raw editor input into Excel-typed cell values (leading `'` forces text). */
object CellInputParser {
    private val ISO_DATE = Regex("^(\\d{4})-(\\d{1,2})-(\\d{1,2})$")
    private val US_DATE = Regex("^(\\d{1,2})/(\\d{1,2})/(\\d{4})$")

    fun parse(raw: String, date1904: Boolean = false): ParsedCellInput {
        if (raw.isEmpty()) return ParsedCellInput.Empty
        if (raw.startsWith("'")) return ParsedCellInput.TextInput(raw.substring(1))
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) return ParsedCellInput.TextInput(raw)
        if (trimmed.startsWith("=")) return ParsedCellInput.FormulaInput(trimmed.substring(1).trim())

        if (trimmed.equals("TRUE", ignoreCase = true)) return ParsedCellInput.BoolInput(true)
        if (trimmed.equals("FALSE", ignoreCase = true)) return ParsedCellInput.BoolInput(false)

        // Percentage e.g. 12.5% -> 0.125
        if (trimmed.endsWith("%")) {
            val inner = trimmed.dropLast(1).replace(",", "").trim()
            val num = inner.toDoubleOrNull()
            if (num != null && !num.isNaN() && !num.isInfinite()) {
                val fmt = if (inner.contains('.')) "0.00%" else "0%"
                return ParsedCellInput.NumberInput(num / 100.0, fmt)
            }
        }

        // Dates: yyyy-MM-dd or M/d/yyyy
        ISO_DATE.matchEntire(trimmed)?.let { m ->
            val y = m.groupValues[1].toInt()
            val mo = m.groupValues[2].toInt()
            val d = m.groupValues[3].toInt()
            if (mo in 1..12 && d in 1..31) {
                return ParsedCellInput.NumberInput(ymdToExcelSerial(y, mo, d, date1904).toDouble(), "yyyy-mm-dd")
            }
        }
        US_DATE.matchEntire(trimmed)?.let { m ->
            val mo = m.groupValues[1].toInt()
            val d = m.groupValues[2].toInt()
            val y = m.groupValues[3].toInt()
            if (mo in 1..12 && d in 1..31) {
                return ParsedCellInput.NumberInput(ymdToExcelSerial(y, mo, d, date1904).toDouble(), "m/d/yyyy")
            }
        }

        // Currency or comma-separated number
        val looksCurrency = trimmed.startsWith("$") || trimmed.startsWith("€") || trimmed.startsWith("₹") || trimmed.startsWith("£")
        val cleaned = trimmed.replace(",", "").let { if (looksCurrency) it.drop(1).trim() else it }
        val num = cleaned.toDoubleOrNull()
        if (num != null && !num.isNaN() && !num.isInfinite()) {
            val fmt = if (looksCurrency) "\"${trimmed.first()}\"#,##0.00" else null
            return ParsedCellInput.NumberInput(num, fmt)
        }

        return ParsedCellInput.TextInput(raw)
    }

    private fun ymdToExcelSerial(year: Int, month: Int, day: Int, date1904: Boolean): Long {
        val y = if (month <= 2) year - 1 else year
        val era = (if (y >= 0) y else y - 399) / 400
        val yoe = y - era * 400
        val mp = month + (if (month > 2) -3 else 9)
        val doy = (153 * mp + 2) / 5 + day - 1
        val doe = yoe * 365 + yoe / 4 - yoe / 100 + doy
        val epochDay = era.toLong() * 146097L + doe.toLong() - 719468L
        if (date1904) return epochDay + 24107L
        val s1900 = epochDay + 25568L
        return if (s1900 >= 60L) s1900 + 1L else s1900
    }
}

/** Sparse mutation overlay applied on top of an immutable CSR [SheetData]. */
class SheetEditOverlay(
    val sheetIndex: Int,
) {
    /** Row index -> sorted col index -> override snapshot (`type == EMPTY` means cleared). */
    val rowOverrides: HashMap<Int, TreeMap<Int, CellSnapshot>> = HashMap()
    val dirtyRows: HashSet<Int> = HashSet()
    val colWidthOverrides: HashMap<Int, Float> = HashMap()
    val rowHeightOverrides: HashMap<Int, Float> = HashMap()
    var frozenRowsOverride: Int? = null
    var frozenColsOverride: Int? = null
    var mergesOverride: List<CellRange>? = null
    var formulasModified: Boolean = false

    val hasChanges: Boolean
        get() = dirtyRows.isNotEmpty() ||
            colWidthOverrides.isNotEmpty() ||
            rowHeightOverrides.isNotEmpty() ||
            frozenRowsOverride != null ||
            frozenColsOverride != null ||
            mergesOverride != null

    fun getOverride(row: Int, col: Int): CellSnapshot? = rowOverrides[row]?.get(col)

    fun putCell(snapshot: CellSnapshot, isFormulaChange: Boolean = false) {
        rowOverrides.getOrPut(snapshot.row) { TreeMap() }[snapshot.col] = snapshot
        dirtyRows.add(snapshot.row)
        if (isFormulaChange) formulasModified = true
    }

    fun maxModifiedRow(): Int = rowOverrides.keys.maxOrNull() ?: 0
    fun maxModifiedCol(): Int = rowOverrides.values.maxOfOrNull { it.keys.maxOrNull() ?: 0 } ?: 0
}

/** Reversible editing command for the Undo/Redo stack. */
sealed interface XlsxCommand {
    data class BatchCells(
        val sheetIndex: Int,
        val before: List<CellSnapshot>,
        val after: List<CellSnapshot>,
        val touchedFormula: Boolean,
    ) : XlsxCommand

    data class SetFrozen(
        val sheetIndex: Int,
        val oldRows: Int?,
        val oldCols: Int?,
        val newRows: Int,
        val newCols: Int,
    ) : XlsxCommand

    data class SetMerges(
        val sheetIndex: Int,
        val oldMerges: List<CellRange>?,
        val newMerges: List<CellRange>,
    ) : XlsxCommand

    data class ResizeCol(
        val sheetIndex: Int,
        val col: Int,
        val oldWidth: Float?,
        val newWidth: Float,
    ) : XlsxCommand

    data class ResizeRow(
        val sheetIndex: Int,
        val row: Int,
        val oldHeight: Float?,
        val newHeight: Float,
    ) : XlsxCommand
}

/** Clipboard buffer supporting cut, copy, paste values, and paste format. */
data class SheetClipboard(
    val sourceSheetIndex: Int,
    val sourceRange: CellRange,
    val cells: List<CellSnapshot>,
    val isCut: Boolean,
)

/** Quick summary stats displayed for multi-cell numeric selections. */
data class SelectionStats(
    val count: Int,
    val sum: Double,
    val average: Double,
)

/**
 * Coordinates sparse cell edits, appended `cellXfs` styles, undo/redo commands,
 * live formula recomputation, merges, freeze panes, sorting, and clipboard operations.
 */
@Stable
class WorkbookEditor(
    val workbook: XlsxWorkbook,
    val numberFormat: NumberFormat,
) {
    private val overlays = HashMap<Int, SheetEditOverlay>()
    private val appendedStyles = ArrayList<CellStyle>()
    private val addedSheets = ArrayList<SheetMeta>()
    private val baseStyleCount = workbook.styles.cellStyles.size
    private val allocatedCustomFmtIds = HashMap<String, Int>().apply {
        workbook.styles.customNumFmts.forEach { (id, code) -> put(code, id) }
    }
    private var nextCustomFmtId = (workbook.styles.customNumFmts.keys.filter { it >= 164 }.maxOrNull() ?: 163) + 1

    private val undoStack = ArrayList<XlsxCommand>()
    private val redoStack = ArrayList<XlsxCommand>()
    private val formulaEngine = FormulaEngine(numberFormat)
    private val formulaIndexedSheets = HashSet<Int>()

    var clipboard: SheetClipboard? = null
        private set

    /** Incremented on every mutation so Compose `Canvas` redraws immediately. */
    var revision by mutableIntStateOf(0)
        private set

    private var savedRevision by mutableIntStateOf(0)

    val allSheets: List<SheetMeta>
        get() = if (addedSheets.isEmpty()) workbook.sheets else workbook.sheets + addedSheets

    val canUndo: Boolean get() = undoStack.isNotEmpty()
    val canRedo: Boolean get() = redoStack.isNotEmpty()
    val hasUnsavedChanges: Boolean get() = revision != savedRevision
    val formulasDirty: Boolean get() = overlays.values.any { it.formulasModified }

    /** Added styles appended after [baseStyleCount] for `styles.xml` write-back. */
    fun getAppendedStyles(): List<CellStyle> = appendedStyles.toList()
    fun getAddedSheets(): List<SheetMeta> = addedSheets.toList()
    fun getBaseStyleCount(): Int = baseStyleCount
    fun getOverlay(sheetIndex: Int): SheetEditOverlay? = overlays[sheetIndex]
    fun getAllOverlays(): Map<Int, SheetEditOverlay> = overlays

    private fun overlayFor(sheetIndex: Int): SheetEditOverlay =
        overlays.getOrPut(sheetIndex) { SheetEditOverlay(sheetIndex) }

    fun markClean() {
        savedRevision = revision
    }

    /** Adds a blank worksheet tab backed by an empty CSR [SheetData] and schedules XML creation on save. */
    fun addSheet(requestedName: String): Pair<Int, SheetData> {
        val existingNames = allSheets.map { it.name.lowercase() }.toSet()
        var candidate = requestedName.trim().ifEmpty { "Sheet${allSheets.size + 1}" }
            .replace(Regex("[\\\\/?*\\[\\]:]"), " ")
            .take(31)
            .trim()
            .ifEmpty { "Sheet" }
        var suffix = 2
        val base = candidate
        while (candidate.lowercase() in existingNames) {
            val tag = " $suffix"
            candidate = base.take(31 - tag.length) + tag
            suffix++
        }

        val maxId = allSheets.maxOfOrNull { it.sheetId } ?: 0
        val newId = maxId + 1
        val existingNums = allSheets.mapNotNull {
            Regex("sheet(\\d+)\\.xml$", RegexOption.IGNORE_CASE).find(it.xmlPath)?.groupValues?.get(1)?.toIntOrNull()
        }.toSet()
        var fileNum = allSheets.size + 1
        while (fileNum in existingNums) fileNum++

        val meta = SheetMeta(
            name = candidate,
            sheetId = newId,
            xmlPath = "xl/worksheets/sheet$fileNum.xml",
            visibility = SheetVisibility.VISIBLE,
        )
        val newIndex = allSheets.size
        addedSheets.add(meta)
        val emptySheet = SheetData(
            meta = meta,
            maxRow = 0,
            maxCol = 0,
            rowIndices = IntArray(0),
            rowOffsets = IntArray(1),
            cellCols = IntArray(0),
            cellTypes = ByteArray(0),
            cellStyles = IntArray(0),
            cellNumbers = DoubleArray(0),
            cellStringRefs = IntArray(0),
            cellFormulaRefs = IntArray(0),
            localStrings = emptyArray(),
            formulas = emptyArray(),
            colWidthsChars = emptyMap(),
            hiddenCols = java.util.BitSet(),
            rowHeightsPt = emptyMap(),
            hiddenRows = java.util.BitSet(),
        )
        workbook.putCachedSheet(newIndex, emptySheet)
        revision++
        return newIndex to emptySheet
    }

    /** Applies a border preset where `"outer"` only borders perimeter edges of [range]. */
    fun applyBorderPreset(sheetIndex: Int, sheet: SheetData, range: CellRange, preset: String) {
        val norm = range.normalized
        val thin = XlsxBorderSide(XlsxBorderStyle.THIN, 0xFF000000.toInt())
        val thick = XlsxBorderSide(XlsxBorderStyle.MEDIUM, 0xFF000000.toInt())
        val none = XlsxBorderSide()
        val capRows = (norm.endRow - norm.startRow + 1).coerceAtMost(500)
        val capCols = (norm.endCol - norm.startCol + 1).coerceAtMost(100)
        val rLast = norm.startRow + capRows - 1
        val cLast = norm.startCol + capCols - 1
        val beforeList = ArrayList<CellSnapshot>()
        val afterList = ArrayList<CellSnapshot>()
        val ov = overlayFor(sheetIndex)

        for (r in norm.startRow..rLast) {
            for (c in norm.startCol..cLast) {
                val before = effectiveCell(sheet, sheetIndex, r, c) ?: emptySnapshot(r, c)
                val cur = styleAt(before.styleIndex)
                val newBorders = when (preset) {
                    "all" -> XlsxBorders(thin, thin, thin, thin)
                    "thick" -> XlsxBorders(thick, thick, thick, thick)
                    "bottom" -> if (r == rLast) cur.borders.copy(bottom = thin) else cur.borders
                    "outer" -> XlsxBorders(
                        left = if (c == norm.startCol) thin else cur.borders.left,
                        right = if (c == cLast) thin else cur.borders.right,
                        top = if (r == norm.startRow) thin else cur.borders.top,
                        bottom = if (r == rLast) thin else cur.borders.bottom,
                    )
                    else -> XlsxBorders(none, none, none, none)
                }
                val newStyleIdx = internStyle(cur.copy(borders = newBorders))
                if (newStyleIdx != before.styleIndex) {
                    val after = before.copy(styleIndex = newStyleIdx)
                    beforeList.add(before)
                    afterList.add(after)
                    ov.putCell(after)
                }
            }
        }
        if (afterList.isNotEmpty()) {
            pushCommand(XlsxCommand.BatchCells(sheetIndex, beforeList, afterList, touchedFormula = false))
        }
    }

    /** Exports [sheetIndex] to RFC 4180 CSV using formatted cell display values. */
    fun exportSheetCsv(sheetIndex: Int, sheet: SheetData): String {
        val ov = overlays[sheetIndex]
        val maxR = max(sheet.maxRow, ov?.maxModifiedRow() ?: 0)
        val maxC = max(sheet.maxCol, ov?.maxModifiedCol() ?: 0)
        val sb = StringBuilder()
        for (r in 0..maxR) {
            val rowHasAny = sheet.findRowSlot(r) >= 0 || (ov?.rowOverrides?.containsKey(r) == true)
            if (!rowHasAny) {
                sb.append('\n')
                continue
            }
            for (c in 0..maxC) {
                if (c > 0) sb.append(',')
                val cell = effectiveCell(sheet, sheetIndex, r, c)
                val value = when {
                    cell == null || cell.type == XlsxCellType.EMPTY -> ""
                    cell.type == XlsxCellType.NUMBER -> {
                        val st = styleAt(cell.styleIndex)
                        numberFormat.formatNumber(cell.numberValue, st.formatCode, workbook.date1904).text
                    }
                    cell.type == XlsxCellType.BOOLEAN -> if (cell.numberValue != 0.0) "TRUE" else "FALSE"
                    cell.type == XlsxCellType.SHARED_STRING -> workbook.sharedStrings.get(cell.sharedStringIndex)
                    else -> cell.textValue.orEmpty()
                }
                if (value.contains(',') || value.contains('"') || value.contains('\n') || value.contains('\r')) {
                    sb.append('"').append(value.replace("\"", "\"\"")).append('"')
                } else {
                    sb.append(value)
                }
            }
            sb.append('\n')
        }
        return sb.toString()
    }

    /** Returns the effective style at [styleIndex], checking appended edit styles too. */
    fun styleAt(styleIndex: Int): CellStyle = when {
        styleIndex < baseStyleCount -> workbook.styles.get(styleIndex)
        else -> appendedStyles.getOrNull(styleIndex - baseStyleCount) ?: CellStyle.DEFAULT
    }

    /** Registers or reuses an exact matching [CellStyle], appending only if new. */
    fun internStyle(style: CellStyle): Int {
        workbook.styles.cellStyles.forEachIndexed { idx, existing ->
            if (existing == style) return idx
        }
        appendedStyles.forEachIndexed { idx, existing ->
            if (existing == style) return baseStyleCount + idx
        }
        appendedStyles.add(style)
        return baseStyleCount + appendedStyles.lastIndex
    }

    /** Returns the effective cell snapshot merging overlay edits on top of base [SheetData]. */
    fun effectiveCell(sheet: SheetData, sheetIndex: Int, row: Int, col: Int): CellSnapshot? {
        val ov = overlays[sheetIndex]?.getOverride(row, col)
        if (ov != null) return ov
        return sheet.getCell(row, col, workbook.sharedStrings)
    }

    /** Effective column width in chars considering resize overrides. */
    fun effectiveColWidth(sheet: SheetData, sheetIndex: Int, col: Int): Float =
        overlays[sheetIndex]?.colWidthOverrides?.get(col) ?: sheet.colWidthChars(col)

    /** Effective row height in pt considering resize overrides. */
    fun effectiveRowHeight(sheet: SheetData, sheetIndex: Int, row: Int): Float =
        overlays[sheetIndex]?.rowHeightOverrides?.get(row) ?: sheet.rowHeightPt(row)

    fun effectiveFrozenRows(sheet: SheetData, sheetIndex: Int): Int =
        overlays[sheetIndex]?.frozenRowsOverride ?: sheet.frozenRows

    fun effectiveFrozenCols(sheet: SheetData, sheetIndex: Int): Int =
        overlays[sheetIndex]?.frozenColsOverride ?: sheet.frozenCols

    fun effectiveMerges(sheet: SheetData, sheetIndex: Int): List<CellRange> =
        overlays[sheetIndex]?.mergesOverride ?: sheet.mergedRanges

    /** Computes editable raw string (`=SUM(...)` for formulas, `'text` when ambiguous). */
    fun editableText(sheet: SheetData, sheetIndex: Int, row: Int, col: Int): String {
        val cell = effectiveCell(sheet, sheetIndex, row, col) ?: return ""
        if (cell.type == XlsxCellType.EMPTY && cell.formula == null) return ""
        if (cell.formula != null) return "=${cell.formula}"
        return when (cell.type) {
            XlsxCellType.NUMBER -> NumberFormat.formatGeneral(cell.numberValue)
            XlsxCellType.BOOLEAN -> if (cell.numberValue != 0.0) "TRUE" else "FALSE"
            else -> cell.textValue.orEmpty()
        }
    }

    /** Ensures all formula cells on [sheetIndex] are indexed in the dependency graph. */
    fun ensureFormulaIndex(sheetIndex: Int, sheet: SheetData) {
        if (sheetIndex in formulaIndexedSheets) return
        formulaIndexedSheets.add(sheetIndex)
        val provider = cellProvider(sheetIndex, sheet)
        for (rSlot in sheet.rowIndices.indices) {
            val r = sheet.rowIndices[rSlot]
            val start = sheet.rowOffsets[rSlot]
            val end = sheet.rowOffsets[rSlot + 1]
            for (idx in start until end) {
                val f = sheet.formulaAt(idx) ?: continue
                formulaEngine.registerFormula(sheetIndex, r, sheet.cellCols[idx], f, provider)
            }
        }
    }

    private fun cellProvider(activeSheetIndex: Int, activeSheet: SheetData): FormulaCellProvider =
        object : FormulaCellProvider {
            override fun sheetIndexByName(name: String): Int? =
                workbook.sheets.indexOfFirst { it.name.equals(name, ignoreCase = true) }.takeIf { it >= 0 }

            override fun getCellValue(sheetIndex: Int, row: Int, col: Int): FormulaValue {
                val sheet = if (sheetIndex == activeSheetIndex) activeSheet else workbook.getCachedSheet(sheetIndex)
                    ?: return FormulaValue.Empty
                val cell = effectiveCell(sheet, sheetIndex, row, col) ?: return FormulaValue.Empty
                return when (cell.type) {
                    XlsxCellType.NUMBER -> FormulaValue.Num(cell.numberValue)
                    XlsxCellType.SHARED_STRING, XlsxCellType.LOCAL_STRING -> FormulaValue.Str(cell.textValue.orEmpty())
                    XlsxCellType.BOOLEAN -> FormulaValue.Bool(cell.numberValue != 0.0)
                    XlsxCellType.ERROR -> FormulaValue.Err(FormulaError.fromCode(cell.textValue.orEmpty()) ?: FormulaError.ERROR)
                    else -> FormulaValue.Empty
                }
            }

            override fun getFormula(sheetIndex: Int, row: Int, col: Int): String? {
                val sheet = if (sheetIndex == activeSheetIndex) activeSheet else workbook.getCachedSheet(sheetIndex)
                    ?: return null
                return effectiveCell(sheet, sheetIndex, row, col)?.formula
            }

            override fun sheetMaxRow(sheetIndex: Int): Int {
                val s = if (sheetIndex == activeSheetIndex) activeSheet else workbook.getCachedSheet(sheetIndex) ?: return 0
                return max(s.maxRow, overlays[sheetIndex]?.maxModifiedRow() ?: 0)
            }

            override fun sheetMaxCol(sheetIndex: Int): Int {
                val s = if (sheetIndex == activeSheetIndex) activeSheet else workbook.getCachedSheet(sheetIndex) ?: return 0
                return max(s.maxCol, overlays[sheetIndex]?.maxModifiedCol() ?: 0)
            }

            override val date1904: Boolean get() = workbook.date1904
        }

    /** Parses user text and commits a cell edit + recomputes affected formulas. */
    fun setCellInput(sheetIndex: Int, sheet: SheetData, row: Int, col: Int, rawInput: String) {
        ensureFormulaIndex(sheetIndex, sheet)
        val before = effectiveCell(sheet, sheetIndex, row, col) ?: emptySnapshot(row, col)
        val parsed = CellInputParser.parse(rawInput, workbook.date1904)
        var styleIdx = before.styleIndex
        val after = when (parsed) {
            is ParsedCellInput.Empty -> CellSnapshot(row, col, XlsxCellType.EMPTY, styleIdx, 0.0, null, null)
            is ParsedCellInput.NumberInput -> {
                if (parsed.suggestedFormat != null && styleAt(styleIdx).numFmtId == 0 && styleAt(styleIdx).formatCode == "General") {
                    styleIdx = internStyle(styleAt(styleIdx).copy(numFmtId = customFmtIdFor(parsed.suggestedFormat), formatCode = parsed.suggestedFormat))
                }
                CellSnapshot(row, col, XlsxCellType.NUMBER, styleIdx, parsed.value, null, null)
            }
            is ParsedCellInput.BoolInput -> CellSnapshot(row, col, XlsxCellType.BOOLEAN, styleIdx, if (parsed.value) 1.0 else 0.0, null, null)
            is ParsedCellInput.TextInput -> CellSnapshot(row, col, XlsxCellType.LOCAL_STRING, styleIdx, 0.0, parsed.value, null)
            is ParsedCellInput.FormulaInput -> {
                val prov = cellProvider(sheetIndex, sheet)
                val valResult = runCatching { formulaEngine.evaluate(sheetIndex, parsed.formula, prov) }.getOrNull()
                snapshotFromFormula(row, col, styleIdx, parsed.formula, valResult)
            }
        }

        val isFormula = parsed is ParsedCellInput.FormulaInput || before.formula != null
        val beforeList = ArrayList<CellSnapshot>()
        val afterList = ArrayList<CellSnapshot>()
        beforeList.add(before)
        afterList.add(after)

        val ov = overlayFor(sheetIndex)
        ov.putCell(after, isFormulaChange = isFormula)
        val key = SheetCellKey(sheetIndex, row, col)
        if (after.formula != null) {
            formulaEngine.registerFormula(sheetIndex, row, col, after.formula, cellProvider(sheetIndex, sheet))
        } else {
            formulaEngine.unregisterFormula(key)
        }

        // Recompute affected formula cells in topological order
        val updated = formulaEngine.recomputeFrom(listOf(key), cellProvider(sheetIndex, sheet))
        for ((depKey, newVal) in updated) {
            if (depKey == key) continue
            val depSheet = if (depKey.sheetIndex == sheetIndex) sheet else workbook.getCachedSheet(depKey.sheetIndex) ?: continue
            val depBefore = effectiveCell(depSheet, depKey.sheetIndex, depKey.row, depKey.col) ?: continue
            val f = depBefore.formula ?: continue
            val depAfter = snapshotFromFormula(depKey.row, depKey.col, depBefore.styleIndex, f, newVal)
            if (depKey.sheetIndex == sheetIndex) {
                beforeList.add(depBefore)
                afterList.add(depAfter)
            }
            overlayFor(depKey.sheetIndex).putCell(depAfter, isFormulaChange = true)
        }

        pushCommand(XlsxCommand.BatchCells(sheetIndex, beforeList, afterList, isFormula))
    }

    /** Transforms the [CellStyle] on every cell in [range] using [transform]. */
    fun applyStyle(sheetIndex: Int, sheet: SheetData, range: CellRange, transform: (CellStyle) -> CellStyle) {
        val norm = range.normalized
        val capRows = (norm.endRow - norm.startRow + 1).coerceAtMost(500)
        val capCols = (norm.endCol - norm.startCol + 1).coerceAtMost(100)
        val beforeList = ArrayList<CellSnapshot>(capRows * capCols)
        val afterList = ArrayList<CellSnapshot>(capRows * capCols)
        val ov = overlayFor(sheetIndex)

        for (r in norm.startRow until norm.startRow + capRows) {
            for (c in norm.startCol until norm.startCol + capCols) {
                val before = effectiveCell(sheet, sheetIndex, r, c) ?: emptySnapshot(r, c)
                val newStyle = transform(styleAt(before.styleIndex))
                val newStyleIdx = internStyle(newStyle)
                if (newStyleIdx != before.styleIndex) {
                    val after = before.copy(styleIndex = newStyleIdx)
                    beforeList.add(before)
                    afterList.add(after)
                    ov.putCell(after)
                }
            }
        }
        if (afterList.isNotEmpty()) {
            pushCommand(XlsxCommand.BatchCells(sheetIndex, beforeList, afterList, touchedFormula = false))
        }
    }

    fun clearRange(sheetIndex: Int, sheet: SheetData, range: CellRange) {
        val norm = range.normalized
        val capRows = (norm.endRow - norm.startRow + 1).coerceAtMost(500)
        val capCols = (norm.endCol - norm.startCol + 1).coerceAtMost(100)
        val beforeList = ArrayList<CellSnapshot>()
        val afterList = ArrayList<CellSnapshot>()
        val ov = overlayFor(sheetIndex)
        var touchedFormula = false
        for (r in norm.startRow until norm.startRow + capRows) {
            for (c in norm.startCol until norm.startCol + capCols) {
                val before = effectiveCell(sheet, sheetIndex, r, c) ?: continue
                if (before.type == XlsxCellType.EMPTY && before.formula == null) continue
                val after = CellSnapshot(r, c, XlsxCellType.EMPTY, before.styleIndex, 0.0, null, null)
                beforeList.add(before)
                afterList.add(after)
                if (before.formula != null) touchedFormula = true
                ov.putCell(after, isFormulaChange = before.formula != null)
                formulaEngine.unregisterFormula(SheetCellKey(sheetIndex, r, c))
            }
        }
        if (afterList.isNotEmpty()) {
            pushCommand(XlsxCommand.BatchCells(sheetIndex, beforeList, afterList, touchedFormula))
        }
    }

    fun toggleMerge(sheetIndex: Int, sheet: SheetData, range: CellRange): Boolean {
        val norm = range.normalized
        val cur = effectiveMerges(sheet, sheetIndex)
        val ov = overlayFor(sheetIndex)
        val existing = cur.firstOrNull { it == norm || (norm.isSingleCell() && it.contains(norm.startRow, norm.startCol)) }
        val next = if (existing != null) {
            cur.filterNot { it == existing }
        } else if (!norm.isSingleCell()) {
            cur.filterNot {
                it.startRow <= norm.endRow && it.endRow >= norm.startRow &&
                    it.startCol <= norm.endCol && it.endCol >= norm.startCol
            } + norm
        } else {
            return false
        }
        val oldOverride = ov.mergesOverride
        ov.mergesOverride = next
        pushCommand(XlsxCommand.SetMerges(sheetIndex, oldOverride, next))
        return existing == null
    }

    fun setFrozen(sheetIndex: Int, frozenRows: Int, frozenCols: Int) {
        val ov = overlayFor(sheetIndex)
        val oldR = ov.frozenRowsOverride
        val oldC = ov.frozenColsOverride
        ov.frozenRowsOverride = frozenRows.coerceAtLeast(0)
        ov.frozenColsOverride = frozenCols.coerceAtLeast(0)
        pushCommand(XlsxCommand.SetFrozen(sheetIndex, oldR, oldC, frozenRows, frozenCols))
    }

    fun resizeCol(sheetIndex: Int, col: Int, widthChars: Float) {
        val ov = overlayFor(sheetIndex)
        val clamped = widthChars.coerceIn(3f, 80f)
        val old = ov.colWidthOverrides[col]
        ov.colWidthOverrides[col] = clamped
        pushCommand(XlsxCommand.ResizeCol(sheetIndex, col, old, clamped))
    }

    fun resizeRow(sheetIndex: Int, row: Int, heightPt: Float) {
        val ov = overlayFor(sheetIndex)
        val clamped = heightPt.coerceIn(10f, 300f)
        val old = ov.rowHeightOverrides[row]
        ov.rowHeightOverrides[row] = clamped
        pushCommand(XlsxCommand.ResizeRow(sheetIndex, row, old, clamped))
    }

    fun copy(sheetIndex: Int, sheet: SheetData, range: CellRange, isCut: Boolean) {
        val norm = range.normalized
        val capR = (norm.endRow - norm.startRow + 1).coerceAtMost(200)
        val capC = (norm.endCol - norm.startCol + 1).coerceAtMost(50)
        val list = ArrayList<CellSnapshot>()
        for (r in norm.startRow until norm.startRow + capR) {
            for (c in norm.startCol until norm.startCol + capC) {
                effectiveCell(sheet, sheetIndex, r, c)?.let { list.add(it) }
            }
        }
        clipboard = SheetClipboard(sheetIndex, CellRange(norm.startRow, norm.startCol, norm.startRow + capR - 1, norm.startCol + capC - 1), list, isCut)
    }

    fun paste(sheetIndex: Int, sheet: SheetData, dest: CellRef, valuesOnly: Boolean = false, formatOnly: Boolean = false) {
        val cb = clipboard ?: return
        val ov = overlayFor(sheetIndex)
        val beforeList = ArrayList<CellSnapshot>()
        val afterList = ArrayList<CellSnapshot>()
        var touchedFormula = false
        for (src in cb.cells) {
            val tr = dest.row + (src.row - cb.sourceRange.startRow)
            val tc = dest.col + (src.col - cb.sourceRange.startCol)
            if (tr < 0 || tc < 0) continue
            val before = effectiveCell(sheet, sheetIndex, tr, tc) ?: emptySnapshot(tr, tc)
            val after = when {
                formatOnly -> before.copy(styleIndex = src.styleIndex)
                valuesOnly -> {
                    val vType = if (src.type == XlsxCellType.SHARED_STRING) XlsxCellType.LOCAL_STRING else src.type
                    val vText = if (src.type == XlsxCellType.SHARED_STRING) workbook.sharedStrings.get(src.sharedStringIndex) else src.textValue
                    CellSnapshot(tr, tc, vType, before.styleIndex, src.numberValue, vText, null)
                }
                else -> {
                    val shifted = src.formula?.let {
                        XlsxDocumentEngine.shiftFormulaReferences(it, tr - src.row, tc - src.col)
                    }
                    if (shifted != null) touchedFormula = true
                    val vType = if (src.type == XlsxCellType.SHARED_STRING) XlsxCellType.LOCAL_STRING else src.type
                    val vText = if (src.type == XlsxCellType.SHARED_STRING) workbook.sharedStrings.get(src.sharedStringIndex) else src.textValue
                    CellSnapshot(tr, tc, vType, src.styleIndex, src.numberValue, vText, shifted)
                }
            }
            beforeList.add(before)
            afterList.add(after)
            ov.putCell(after, isFormulaChange = after.formula != null)
        }
        if (cb.isCut && !formatOnly && cb.sourceSheetIndex == sheetIndex) {
            for (src in cb.cells) {
                val cleared = CellSnapshot(src.row, src.col, XlsxCellType.EMPTY, src.styleIndex, 0.0, null, null)
                beforeList.add(src)
                afterList.add(cleared)
                ov.putCell(cleared, isFormulaChange = src.formula != null)
            }
            clipboard = null
        }
        if (afterList.isNotEmpty()) {
            pushCommand(XlsxCommand.BatchCells(sheetIndex, beforeList, afterList, touchedFormula))
        }
    }

    /** Sorts populated rows inside [range] (or contiguous data block) by [sortCol]. */
    fun sortByColumn(sheetIndex: Int, sheet: SheetData, range: CellRange, sortCol: Int, ascending: Boolean) {
        val norm = range.normalized
        val rStart = norm.startRow
        val rEnd = norm.endRow.coerceAtMost(max(sheet.maxRow, overlays[sheetIndex]?.maxModifiedRow() ?: 0))
        val cStart = norm.startCol
        val cEnd = norm.endCol
        if (rEnd <= rStart) return

        val beforeList = ArrayList<CellSnapshot>()
        val rowsData = (rStart..rEnd).map { r ->
            val cells = (cStart..cEnd).map { c ->
                effectiveCell(sheet, sheetIndex, r, c) ?: emptySnapshot(r, c)
            }
            beforeList.addAll(cells)
            val keyCell = effectiveCell(sheet, sheetIndex, r, sortCol)
            keyCell to cells
        }

        val sorted = rowsData.sortedWith { a, b ->
            val cmp = compareSortCells(a.first, b.first)
            if (ascending) cmp else -cmp
        }

        val ov = overlayFor(sheetIndex)
        val afterList = ArrayList<CellSnapshot>()
        var touchedFormula = false
        sorted.forEachIndexed { offset, (_, cells) ->
            val destRow = rStart + offset
            cells.forEach { src ->
                val dRow = destRow - src.row
                val shiftedFormula = src.formula?.let {
                    if (dRow != 0) XlsxDocumentEngine.shiftFormulaReferences(it, dRow, 0) else it
                }
                if (src.formula != null) touchedFormula = true
                val moved = src.copy(row = destRow, formula = shiftedFormula)
                afterList.add(moved)
                ov.putCell(moved, isFormulaChange = src.formula != null)
            }
        }
        if (touchedFormula) formulaIndexedSheets.remove(sheetIndex)
        pushCommand(XlsxCommand.BatchCells(sheetIndex, beforeList, afterList, touchedFormula = touchedFormula))
    }

    private fun compareSortCells(a: CellSnapshot?, b: CellSnapshot?): Int {
        val aEmpty = a == null || a.type == XlsxCellType.EMPTY
        val bEmpty = b == null || b.type == XlsxCellType.EMPTY
        if (aEmpty && bEmpty) return 0
        if (aEmpty) return 1 // blanks always sort last
        if (bEmpty) return -1
        if (a!!.type == XlsxCellType.NUMBER && b!!.type == XlsxCellType.NUMBER) {
            return a.numberValue.compareTo(b.numberValue)
        }
        val at = when (a.type) {
            XlsxCellType.SHARED_STRING -> workbook.sharedStrings.get(a.sharedStringIndex)
            XlsxCellType.NUMBER -> a.numberValue.toString()
            else -> a.textValue.orEmpty()
        }
        val bt = when (b!!.type) {
            XlsxCellType.SHARED_STRING -> workbook.sharedStrings.get(b.sharedStringIndex)
            XlsxCellType.NUMBER -> b.numberValue.toString()
            else -> b.textValue.orEmpty()
        }
        return at.compareTo(bt, ignoreCase = true)
    }

    fun replaceAll(sheetIndex: Int, sheet: SheetData, find: String, replacement: String, caseSensitive: Boolean): Int {
        if (find.isEmpty()) return 0
        val beforeList = ArrayList<CellSnapshot>()
        val afterList = ArrayList<CellSnapshot>()
        val ov = overlayFor(sheetIndex)
        var count = 0
        val maxR = max(sheet.maxRow, ov.maxModifiedRow())
        val maxC = max(sheet.maxCol, ov.maxModifiedCol())
        for (r in 0..maxR) {
            for (c in 0..maxC) {
                val cell = effectiveCell(sheet, sheetIndex, r, c) ?: continue
                if (cell.formula != null) continue
                val text = when (cell.type) {
                    XlsxCellType.SHARED_STRING, XlsxCellType.LOCAL_STRING -> cell.textValue ?: continue
                    else -> continue
                }
                if (text.contains(find, ignoreCase = !caseSensitive)) {
                    val replaced = text.replace(find, replacement, ignoreCase = !caseSensitive)
                    val after = CellSnapshot(r, c, XlsxCellType.LOCAL_STRING, cell.styleIndex, 0.0, replaced, null)
                    beforeList.add(cell)
                    afterList.add(after)
                    ov.putCell(after)
                    count++
                }
            }
        }
        if (afterList.isNotEmpty()) {
            pushCommand(XlsxCommand.BatchCells(sheetIndex, beforeList, afterList, touchedFormula = false))
        }
        return count
    }

    fun computeSelectionStats(sheetIndex: Int, sheet: SheetData, range: CellRange): SelectionStats? {
        val norm = range.normalized
        if (norm.isSingleCell()) return null
        var count = 0
        var sum = 0.0
        val rEnd = norm.endRow.coerceAtMost(max(sheet.maxRow, overlays[sheetIndex]?.maxModifiedRow() ?: 0))
        val cEnd = norm.endCol.coerceAtMost(max(sheet.maxCol, overlays[sheetIndex]?.maxModifiedCol() ?: 0))
        if ((rEnd - norm.startRow + 1L) * (cEnd - norm.startCol + 1L) > 50_000L) return null
        for (r in norm.startRow..rEnd) {
            for (c in norm.startCol..cEnd) {
                val cell = effectiveCell(sheet, sheetIndex, r, c) ?: continue
                if (cell.type == XlsxCellType.NUMBER && !cell.numberValue.isNaN()) {
                    count++
                    sum += cell.numberValue
                }
            }
        }
        return if (count > 0) SelectionStats(count, sum, sum / count) else null
    }

    fun undo(): Boolean {
        val cmd = undoStack.removeLastOrNull() ?: return false
        applyCommand(cmd, forward = false)
        redoStack.add(cmd)
        revision++
        return true
    }

    fun redo(): Boolean {
        val cmd = redoStack.removeLastOrNull() ?: return false
        applyCommand(cmd, forward = true)
        undoStack.add(cmd)
        revision++
        return true
    }

    private fun pushCommand(cmd: XlsxCommand) {
        undoStack.add(cmd)
        if (undoStack.size > 150) undoStack.removeAt(0)
        redoStack.clear()
        revision++
    }

    private fun applyCommand(cmd: XlsxCommand, forward: Boolean) {
        when (cmd) {
            is XlsxCommand.BatchCells -> {
                val ov = overlayFor(cmd.sheetIndex)
                val list = if (forward) cmd.after else cmd.before
                for (c in list) ov.putCell(c, isFormulaChange = cmd.touchedFormula)
                if (cmd.touchedFormula) formulaIndexedSheets.remove(cmd.sheetIndex)
            }
            is XlsxCommand.SetFrozen -> {
                val ov = overlayFor(cmd.sheetIndex)
                if (forward) {
                    ov.frozenRowsOverride = cmd.newRows
                    ov.frozenColsOverride = cmd.newCols
                } else {
                    ov.frozenRowsOverride = cmd.oldRows
                    ov.frozenColsOverride = cmd.oldCols
                }
            }
            is XlsxCommand.SetMerges -> {
                val ov = overlayFor(cmd.sheetIndex)
                ov.mergesOverride = if (forward) cmd.newMerges else cmd.oldMerges
            }
            is XlsxCommand.ResizeCol -> {
                val ov = overlayFor(cmd.sheetIndex)
                val v = if (forward) cmd.newWidth else cmd.oldWidth
                if (v == null) ov.colWidthOverrides.remove(cmd.col) else ov.colWidthOverrides[cmd.col] = v
            }
            is XlsxCommand.ResizeRow -> {
                val ov = overlayFor(cmd.sheetIndex)
                val v = if (forward) cmd.newHeight else cmd.oldHeight
                if (v == null) ov.rowHeightOverrides.remove(cmd.row) else ov.rowHeightOverrides[cmd.row] = v
            }
        }
    }

    private fun snapshotFromFormula(
        row: Int,
        col: Int,
        styleIdx: Int,
        formula: String,
        value: FormulaValue?,
    ): CellSnapshot = when (value) {
        is FormulaValue.Num -> CellSnapshot(row, col, XlsxCellType.NUMBER, styleIdx, value.value, null, formula)
        is FormulaValue.Str -> CellSnapshot(row, col, XlsxCellType.LOCAL_STRING, styleIdx, 0.0, value.value, formula)
        is FormulaValue.Bool -> CellSnapshot(row, col, XlsxCellType.BOOLEAN, styleIdx, if (value.value) 1.0 else 0.0, null, formula)
        is FormulaValue.Err -> CellSnapshot(row, col, XlsxCellType.ERROR, styleIdx, 0.0, value.error.code, formula)
        else -> CellSnapshot(row, col, XlsxCellType.EMPTY, styleIdx, 0.0, null, formula)
    }

    private fun emptySnapshot(row: Int, col: Int) =
        CellSnapshot(row, col, XlsxCellType.EMPTY, 0, 0.0, null, null)

    private fun customFmtIdFor(code: String): Int = when (code) {
        "0%" -> 9
        "0.00%" -> 10
        "m/d/yyyy" -> 14
        else -> allocatedCustomFmtIds.getOrPut(code) { nextCustomFmtId++ }
    }
}
