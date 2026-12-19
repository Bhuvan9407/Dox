package com.bhuvan.dox.ui.reader

import com.bhuvan.dox.ui.reader.formula.FormulaCellProvider
import com.bhuvan.dox.ui.reader.formula.FormulaEngine
import com.bhuvan.dox.ui.reader.formula.FormulaError
import com.bhuvan.dox.ui.reader.formula.FormulaValue
import com.bhuvan.dox.ui.reader.formula.SheetCellKey
import com.bhuvan.dox.ui.reader.formula.UnknownFunctionException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.util.zip.ZipFile

class XlsxEditSaveAndFormulaTests {

    private fun corpusFile(name: String): File {
        val url = requireNotNull(javaClass.classLoader?.getResource("xlsx-corpus/$name"))
        return File(url.toURI())
    }

    @Test
    fun inputParserClassifiesAllTypes() {
        assertEquals(ParsedCellInput.Empty, CellInputParser.parse(""))
        assertEquals(ParsedCellInput.TextInput("123"), CellInputParser.parse("'123"))
        assertEquals(ParsedCellInput.TextInput("=SUM(A1)"), CellInputParser.parse("'=SUM(A1)"))
        assertEquals(ParsedCellInput.BoolInput(true), CellInputParser.parse("true"))
        assertEquals(ParsedCellInput.BoolInput(false), CellInputParser.parse("FALSE"))
        assertEquals(ParsedCellInput.FormulaInput("SUM(A1:A5)"), CellInputParser.parse("=SUM(A1:A5)"))

        val pct = CellInputParser.parse("12.5%") as ParsedCellInput.NumberInput
        assertEquals(0.125, pct.value, 1e-12)
        assertEquals("0.00%", pct.suggestedFormat)

        val curr = CellInputParser.parse("$1,250.50") as ParsedCellInput.NumberInput
        assertEquals(1250.5, curr.value, 1e-12)
        assertNotNull(curr.suggestedFormat)

        val dt = CellInputParser.parse("2024-12-19") as ParsedCellInput.NumberInput
        assertEquals(45645.0, dt.value, 0.0)
        assertEquals("yyyy-mm-dd", dt.suggestedFormat)

        val txt = CellInputParser.parse("Hello Dox") as ParsedCellInput.TextInput
        assertEquals("Hello Dox", txt.value)
    }

    @Test
    fun rowSpliceSaveDropsCalcChainAppendsStylesAndRoundTrips() {
        val tmpDir = kotlin.io.path.createTempDirectory("dox-xlsx-save").toFile()
        try {
            val src = File(tmpDir, "src.xlsx")
            corpusFile("01_basic_excel_style.xlsx").copyTo(src, overwrite = true)

            val wb = XlsxDocumentEngine.openSync(src)
            val sheet = XlsxDocumentEngine.loadSheetSync(wb, 0)
            val editor = WorkbookEditor(wb, NumberFormat())

            // Verify initial calcChain exists
            ZipFile(src).use { assertNotNull(it.getEntry("xl/calcChain.xml")) }

            // Edit numeric cell, text cell, formula cell, and style
            editor.setCellInput(0, sheet, 1, 1, "2000") // B2: 1250.5 -> 2000 (triggers B4 SUM recompute!)
            editor.setCellInput(0, sheet, 1, 0, "Gamma") // A2: Alpha -> Gamma
            editor.setCellInput(0, sheet, 4, 0, "Extra row") // A5 brand-new row
            editor.setCellInput(0, sheet, 4, 1, "=B2+B3") // B5 formula -> 1600
            editor.applyStyle(0, sheet, CellRange(4, 0, 4, 0)) {
                it.copy(bold = true, fillColorArgb = 0xFFFFFF00.toInt())
            }
            editor.setFrozen(0, 1, 0)
            editor.toggleMerge(0, sheet, CellRange(5, 0, 5, 2))
            editor.resizeCol(0, 0, 28f)

            // Verify live formula recompute of B4 = SUM(B2:B3) = 2000 + (-400) = 1600
            assertEquals(1600.0, editor.effectiveCell(sheet, 0, 3, 1)!!.numberValue, 1e-9)

            // Add a brand-new sheet tab & outer border preset & verify markClean() clears dirty flag
            val (newSheetIdx, newSheet) = editor.addSheet("Q2 Data")
            editor.setCellInput(newSheetIdx, newSheet, 0, 0, "Hello, \"World\"")
            editor.applyBorderPreset(0, sheet, CellRange(6, 0, 8, 2), "outer")
            assertTrue(editor.hasUnsavedChanges)

            // Save to new file via row-splice writer
            val saved = File(tmpDir, "saved.xlsx")
            XlsxWriter.saveSync(editor, saved)
            editor.markClean()
            assertFalse("markClean() must clear hasUnsavedChanges", editor.hasUnsavedChanges)
            editor.setCellInput(0, sheet, 0, 0, "Header")
            assertTrue("New edit after save must restore hasUnsavedChanges", editor.hasUnsavedChanges)

            // Check CSV export quoting
            val csv = editor.exportSheetCsv(newSheetIdx, newSheet)
            assertTrue(csv.contains("\"Hello, \"\"World\"\"\""))

            // Check calcChain completely removed from zip, Content_Types, and rels; fullCalcOnLoad=1 set
            ZipFile(saved).use { zf ->
                assertNull("calcChain.xml must be dropped when formulas change", zf.getEntry("xl/calcChain.xml"))
                val ct = zf.getInputStream(zf.getEntry("[Content_Types].xml")).bufferedReader().readText()
                assertFalse(ct.contains("calcChain"))
                val rels = zf.getInputStream(zf.getEntry("xl/_rels/workbook.xml.rels")).bufferedReader().readText()
                assertFalse(rels.contains("calcChain"))
                val wbXml = zf.getInputStream(zf.getEntry("xl/workbook.xml")).bufferedReader().readText()
                assertTrue(wbXml.contains("""fullCalcOnLoad="1""""))
                // Theme untouched
                assertNotNull(zf.getEntry("xl/theme/theme1.xml"))
            }

            // Re-open saved file and verify every edit + new sheet + outer borders survived round-trip
            val reopened = XlsxDocumentEngine.openSync(saved)
            assertEquals(2, reopened.sheets.size)
            assertEquals("Q2 Data", reopened.sheets[1].name)
            val reQ2 = XlsxDocumentEngine.loadSheetSync(reopened, 1)
            assertEquals("Hello, \"World\"", reQ2.getCell(0, 0, reopened.sharedStrings)?.textValue)

            val reSheet = XlsxDocumentEngine.loadSheetSync(reopened, 0)
            // Outer border preset: (6,0) has top+left only, interior (7,1) has NO borders
            val topLeftBorders = reopened.styles.get(reSheet.getCell(6, 0, reopened.sharedStrings)!!.styleIndex).borders
            assertTrue(topLeftBorders.top.isVisible && topLeftBorders.left.isVisible)
            assertFalse(topLeftBorders.bottom.isVisible || topLeftBorders.right.isVisible)
            val interiorCell = reSheet.getCell(7, 1, reopened.sharedStrings)
            if (interiorCell != null) {
                val ib = reopened.styles.get(interiorCell.styleIndex).borders
                assertFalse(ib.top.isVisible || ib.bottom.isVisible || ib.left.isVisible || ib.right.isVisible)
            }
            assertEquals("Gamma", reSheet.getCell(1, 0, reopened.sharedStrings)?.textValue)
            assertEquals(2000.0, reSheet.getCell(1, 1, reopened.sharedStrings)!!.numberValue, 1e-9)
            assertEquals(1600.0, reSheet.getCell(3, 1, reopened.sharedStrings)!!.numberValue, 1e-9)
            assertEquals("Extra row", reSheet.getCell(4, 0, reopened.sharedStrings)?.textValue)
            assertEquals("B2+B3", reSheet.getCell(4, 1, reopened.sharedStrings)?.formula)
            assertEquals(1600.0, reSheet.getCell(4, 1, reopened.sharedStrings)!!.numberValue, 1e-9)
            assertEquals(1, reSheet.frozenRows)
            assertEquals(listOf(CellRange(5, 0, 5, 2)), reSheet.mergedRanges)
            assertEquals(28f, reSheet.colWidthChars(0), 0.01f)

            val styled = reopened.styles.get(reSheet.getCell(4, 0, reopened.sharedStrings)!!.styleIndex)
            assertTrue(styled.bold)
            assertEquals(0xFFFFFF00.toInt(), styled.fillColorArgb)
        } finally {
            tmpDir.deleteRecursively()
        }
    }

    @Test
    fun undoRedoSortClipboardAndBlankTemplateWork() {
        val tmpDir = kotlin.io.path.createTempDirectory("dox-xlsx-blank").toFile()
        try {
            val blank = XlsxWriter.createBlankXlsx(File(tmpDir, "blank.xlsx"))
            val wb = XlsxDocumentEngine.openSync(blank)
            assertEquals(1, wb.sheets.size)
            assertEquals("Sheet1", wb.sheets[0].name)

            val sheet = XlsxDocumentEngine.loadSheetSync(wb, 0)
            val editor = WorkbookEditor(wb, NumberFormat())
            editor.setCellInput(0, sheet, 0, 0, "Charlie")
            editor.setCellInput(0, sheet, 1, 0, "Alpha")
            editor.setCellInput(0, sheet, 2, 0, "Bravo")
            editor.setCellInput(0, sheet, 0, 1, "30")
            editor.setCellInput(0, sheet, 1, 1, "10")
            editor.setCellInput(0, sheet, 2, 1, "20")

            // Quick stats
            val stats = editor.computeSelectionStats(0, sheet, CellRange(0, 1, 2, 1))!!
            assertEquals(3, stats.count)
            assertEquals(60.0, stats.sum, 1e-9)
            assertEquals(20.0, stats.average, 1e-9)

            // Sort A -> Z
            editor.sortByColumn(0, sheet, CellRange(0, 0, 2, 1), 0, ascending = true)
            assertEquals("Alpha", editor.effectiveCell(sheet, 0, 0, 0)?.textValue)
            assertEquals(10.0, editor.effectiveCell(sheet, 0, 0, 1)!!.numberValue, 1e-9)

            // Undo restores original order
            assertTrue(editor.undo())
            assertEquals("Charlie", editor.effectiveCell(sheet, 0, 0, 0)?.textValue)
            assertTrue(editor.redo())
            assertEquals("Alpha", editor.effectiveCell(sheet, 0, 0, 0)?.textValue)

            // Copy/Paste values
            editor.copy(0, sheet, CellRange(0, 0, 0, 1), isCut = false)
            editor.paste(0, sheet, CellRef(4, 0), valuesOnly = true)
            assertEquals("Alpha", editor.effectiveCell(sheet, 0, 4, 0)?.textValue)
            assertEquals(10.0, editor.effectiveCell(sheet, 0, 4, 1)!!.numberValue, 1e-9)
        } finally {
            tmpDir.deleteRecursively()
        }
    }

    @Test
    fun formulaEngineFunctionsDepGraphAndCycles() {
        val cells = HashMap<SheetCellKey, FormulaValue>()
        val formulas = HashMap<SheetCellKey, String>()
        val provider = object : FormulaCellProvider {
            override fun sheetIndexByName(name: String): Int? = if (name.equals("Sheet1", true)) 0 else null
            override fun getCellValue(sheetIndex: Int, row: Int, col: Int): FormulaValue =
                cells[SheetCellKey(sheetIndex, row, col)] ?: FormulaValue.Empty
            override fun getFormula(sheetIndex: Int, row: Int, col: Int): String? =
                formulas[SheetCellKey(sheetIndex, row, col)]
            override fun sheetMaxRow(sheetIndex: Int): Int = 10
            override fun sheetMaxCol(sheetIndex: Int): Int = 5
            override val date1904: Boolean = false
        }

        // A1:A4 = 10, 20, 30, 40; B1:B4 = "apple", "banana", "apple", "cherry"
        val nums = listOf(10.0, 20.0, 30.0, 40.0)
        val names = listOf("apple", "banana", "apple", "cherry")
        nums.forEachIndexed { i, v -> cells[SheetCellKey(0, i, 0)] = FormulaValue.Num(v) }
        names.forEachIndexed { i, v -> cells[SheetCellKey(0, i, 1)] = FormulaValue.Str(v) }

        val engine = FormulaEngine()
        fun ev(f: String) = engine.evaluate(0, f, provider)

        assertEquals(100.0, (ev("SUM(A1:A4)") as FormulaValue.Num).value, 1e-9)
        assertEquals(100.0, (ev("SUM(A:A)") as FormulaValue.Num).value, 1e-9)
        assertEquals(25.0, (ev("AVERAGE(A1:A4)") as FormulaValue.Num).value, 1e-9)
        assertEquals(10.0, (ev("MIN(A1:A4)") as FormulaValue.Num).value, 1e-9)
        assertEquals(40.0, (ev("MAX(A1:A4)") as FormulaValue.Num).value, 1e-9)
        assertEquals(4.0, (ev("COUNT(A1:A4)") as FormulaValue.Num).value, 1e-9)
        assertEquals(4.0, (ev("COUNTA(B1:B4)") as FormulaValue.Num).value, 1e-9)
        assertEquals(3.14, (ev("ROUND(3.14159, 2)") as FormulaValue.Num).value, 1e-9)
        assertEquals(5.0, (ev("ABS(-5)") as FormulaValue.Num).value, 1e-9)
        assertEquals(40.0, (ev("SUMIF(B1:B4,\"apple\",A1:A4)") as FormulaValue.Num).value, 1e-9)
        assertEquals(2.0, (ev("COUNTIF(B1:B4,\"apple\")") as FormulaValue.Num).value, 1e-9)
        assertEquals(70.0, (ev("SUMIF(A1:A4,\">20\")") as FormulaValue.Num).value, 1e-9)
        assertEquals(30.0, (ev("SUMIFS(A1:A4,B1:B4,\"apple\",A1:A4,\">15\")") as FormulaValue.Num).value, 1e-9)

        assertEquals("big", (ev("IF(A4>30,\"big\",\"small\")") as FormulaValue.Str).value)
        assertEquals("B", (ev("IFS(A1>50,\"A\",A2>15,\"B\",TRUE,\"C\")") as FormulaValue.Str).value)
        assertEquals(true, (ev("AND(A1=10,A2=20)") as FormulaValue.Bool).value)
        assertEquals(true, (ev("OR(A1=99,A2=20)") as FormulaValue.Bool).value)
        assertEquals(false, (ev("NOT(TRUE)") as FormulaValue.Bool).value)
        assertEquals("safe", (ev("IFERROR(1/0,\"safe\")") as FormulaValue.Str).value)
        assertEquals(FormulaError.DIV_ZERO, (ev("1/0") as FormulaValue.Err).error)

        assertEquals("banana", (ev("VLOOKUP(20,A1:B4,2,FALSE)") as FormulaValue.Str).value)
        assertEquals("cherry", (ev("XLOOKUP(40,A1:A4,B1:B4,\"miss\")") as FormulaValue.Str).value)
        assertEquals("miss", (ev("XLOOKUP(999,A1:A4,B1:B4,\"miss\")") as FormulaValue.Str).value)
        assertEquals("banana", (ev("INDEX(B1:B4,MATCH(20,A1:A4,0))") as FormulaValue.Str).value)

        assertEquals("HELLO WORLD", (ev("UPPER(TRIM(CONCAT(\"  hello \",\"world  \")))") as FormulaValue.Str).value)
        assertEquals("he", (ev("LEFT(\"hello\",2)") as FormulaValue.Str).value)
        assertEquals("lo", (ev("RIGHT(\"hello\",2)") as FormulaValue.Str).value)
        assertEquals("ell", (ev("MID(\"hello\",2,3)") as FormulaValue.Str).value)
        assertEquals(5.0, (ev("LEN(\"hello\")") as FormulaValue.Num).value, 1e-9)
        assertEquals("2024-12-19", (ev("TEXT(DATE(2024,12,19),\"yyyy-mm-dd\")") as FormulaValue.Str).value)
        assertEquals(2024.0, (ev("YEAR(DATE(2024,12,19))") as FormulaValue.Num).value, 1e-9)
        assertEquals(12.0, (ev("MONTH(DATE(2024,12,19))") as FormulaValue.Num).value, 1e-9)
        assertEquals(19.0, (ev("DAY(DATE(2024,12,19))") as FormulaValue.Num).value, 1e-9)

        // Unknown function must throw so caller preserves cached <v>
        var threwUnknown = false
        try {
            ev("SOME_WEIRD_EXCEL_FUNC(1,2)")
        } catch (_: UnknownFunctionException) {
            threwUnknown = true
        }
        assertTrue(threwUnknown)

        // Topological recompute across dependent cells
        val sumKey = SheetCellKey(0, 4, 0)
        val dblKey = SheetCellKey(0, 5, 0)
        formulas[sumKey] = "SUM(A1:A4)"
        formulas[dblKey] = "A5*2"
        engine.registerFormula(0, 4, 0, "SUM(A1:A4)", provider)
        engine.registerFormula(0, 5, 0, "A5*2", provider)
        cells[SheetCellKey(0, 0, 0)] = FormulaValue.Num(50.0) // A1: 10 -> 50
        val recomputed = engine.recomputeFrom(listOf(SheetCellKey(0, 0, 0)), provider)
        assertEquals(140.0, (recomputed[sumKey] as FormulaValue.Num).value, 1e-9)
        assertEquals(280.0, (recomputed[dblKey] as FormulaValue.Num).value, 1e-9)

        // Circular reference detection
        val c1 = SheetCellKey(0, 8, 0)
        val c2 = SheetCellKey(0, 8, 1)
        formulas[c1] = "B9+1"
        formulas[c2] = "A9+1"
        engine.registerFormula(0, 8, 0, "B9+1", provider)
        engine.registerFormula(0, 8, 1, "A9+1", provider)
        val circ = engine.recomputeFrom(listOf(c1), provider)
        assertEquals(FormulaError.CIRC, (circ[c1] as FormulaValue.Err).error)
    }
}
