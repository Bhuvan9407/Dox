package com.bhuvan.dox.ui.reader

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class XlsxReaderAndFormatTests {

    private fun corpusFile(name: String): File {
        val url = requireNotNull(javaClass.classLoader?.getResource("xlsx-corpus/$name")) {
            "Missing test resource xlsx-corpus/$name"
        }
        return File(url.toURI())
    }

    @Test
    fun parsesBasicExcelStyleAndThemeColors() {
        val wb = XlsxDocumentEngine.openSync(corpusFile("01_basic_excel_style.xlsx"))
        assertEquals(1, wb.sheets.size)
        assertEquals("Summary", wb.sheets[0].name)
        assertFalse(wb.date1904)
        assertEquals(4, wb.sharedStrings.size)

        val sheet = XlsxDocumentEngine.loadSheetSync(wb, 0)
        assertEquals("Item", sheet.getCell(0, 0, wb.sharedStrings)?.textValue)
        assertEquals("Total", sheet.getCell(3, 0, wb.sharedStrings)?.textValue)
        assertEquals(850.5, sheet.getCell(3, 1, wb.sharedStrings)!!.numberValue, 1e-9)
        assertEquals("SUM(B2:B3)", sheet.getCell(3, 1, wb.sharedStrings)?.formula)
        assertEquals(0.1775, sheet.getCell(3, 2, wb.sharedStrings)!!.numberValue, 1e-9)

        val headerStyle = wb.styles.get(sheet.getCell(0, 0, wb.sharedStrings)!!.styleIndex)
        assertTrue(headerStyle.bold)
        assertNotNull(headerStyle.fillColorArgb)
        assertEquals(XlsxBorderStyle.MEDIUM, headerStyle.borders.top.style)
        assertEquals(XlsxBorderStyle.DOUBLE, headerStyle.borders.bottom.style)
        assertEquals(XlsxHAlign.CENTER, headerStyle.hAlign)
        assertEquals(XlsxVAlign.CENTER, headerStyle.vAlign)
        // Theme accent1 (#4472C4) tinted -0.25 should be darker than #4472C4
        assertTrue(headerStyle.fillColorArgb != 0xFF4472C4.toInt())

        val numStyle = wb.styles.get(sheet.getCell(1, 1, wb.sharedStrings)!!.styleIndex)
        val nf = NumberFormat()
        assertEquals("$1,250.50", nf.formatNumber(1250.5, numStyle.formatCode).text)
        val negFmt = nf.formatNumber(-400.0, numStyle.formatCode)
        assertEquals("($400.00)", negFmt.text)
        assertEquals(0xFFFF0000.toInt(), negFmt.colorOverrideArgb)
        assertEquals("-", nf.formatNumber(0.0, numStyle.formatCode).text)
    }

    @Test
    fun parsesOpenpyxlWithoutCachedValues() {
        val wb = XlsxDocumentEngine.openSync(corpusFile("02_openpyxl_no_cache.xlsx"))
        assertEquals(2, wb.sheets.size)
        val s0 = XlsxDocumentEngine.loadSheetSync(wb, 0)
        assertEquals(1, s0.frozenRows)
        val subtotal = s0.getCell(1, 3, wb.sharedStrings)
        assertNotNull(subtotal)
        assertEquals("B2*C2", subtotal?.formula)
        val s1 = XlsxDocumentEngine.loadSheetSync(wb, 1)
        assertEquals("1+2+3", s1.getCell(1, 0, wb.sharedStrings)?.formula)
    }

    @Test
    fun resolvesNonSequentialSheetRelsAndHiddenTabs() {
        val wb = XlsxDocumentEngine.openSync(corpusFile("03_sheets_export_style.xlsx"))
        assertEquals(listOf("FirstTab", "HiddenTab", "ThirdTab"), wb.sheets.map { it.name })
        assertEquals("xl/worksheets/sheet3.xml", wb.sheets[0].xmlPath)
        assertEquals("xl/worksheets/sheet1.xml", wb.sheets[1].xmlPath)
        assertEquals(SheetVisibility.HIDDEN, wb.sheets[1].visibility)
        assertEquals(0xFF0F9D58.toInt(), wb.sheets[0].tabColorArgb)

        val s0 = XlsxDocumentEngine.loadSheetSync(wb, 0)
        assertEquals("Mapped via rId3 -> sheet3.xml", s0.getCell(0, 0, wb.sharedStrings)?.textValue)
    }

    @Test
    fun handlesBoolErrorStrAndStaleDimension() {
        val wb = XlsxDocumentEngine.openSync(corpusFile("04_libreoffice_style.xlsx"))
        val s = XlsxDocumentEngine.loadSheetSync(wb, 0)
        assertFalse(s.showGridLines)
        assertEquals(XlsxCellType.BOOLEAN, s.getCell(0, 0, wb.sharedStrings)?.type)
        assertEquals(1.0, s.getCell(0, 0, wb.sharedStrings)!!.numberValue, 0.0)
        assertEquals(0.0, s.getCell(0, 1, wb.sharedStrings)!!.numberValue, 0.0)
        assertEquals(XlsxCellType.ERROR, s.getCell(1, 0, wb.sharedStrings)?.type)
        assertEquals("#DIV/0!", s.getCell(1, 0, wb.sharedStrings)?.textValue)
        assertEquals("#N/A", s.getCell(1, 1, wb.sharedStrings)?.textValue)
        assertEquals("Hi LO", s.getCell(2, 0, wb.sharedStrings)?.textValue)
        assertEquals(42.5, s.getCell(3, 0, wb.sharedStrings)!!.numberValue, 1e-9)
        // Must grow beyond stale A1:A1 dimension
        assertTrue(s.maxCol >= 3 && s.maxRow >= 3)
        assertEquals("Beyond stale dimension", s.getCell(3, 3, wb.sharedStrings)?.textValue)
    }

    @Test
    fun parsesMergesAndBorderStyles() {
        val wb = XlsxDocumentEngine.openSync(corpusFile("05_merges_and_borders.xlsx"))
        val s = XlsxDocumentEngine.loadSheetSync(wb, 0)
        assertEquals(3, s.mergedRanges.size)
        assertEquals(CellRange(0, 0, 1, 2), s.findMerge(1, 1))
        assertEquals(CellRange(0, 3, 3, 3), s.findMerge(2, 3))
        assertNull(s.findMerge(2, 0))

        val b3 = wb.styles.get(s.getCell(2, 0, wb.sharedStrings)!!.styleIndex).borders
        assertEquals(XlsxBorderStyle.DASHED, b3.left.style)
        assertEquals(XlsxBorderStyle.DOTTED, b3.right.style)
        assertEquals(XlsxBorderStyle.DOUBLE, b3.top.style)
        assertEquals(XlsxBorderStyle.THICK, b3.bottom.style)
    }

    @Test
    fun parsesFrozenPanesAndHiddenRowsCols() {
        val wb = XlsxDocumentEngine.openSync(corpusFile("06_frozen_panes.xlsx"))
        val s0 = XlsxDocumentEngine.loadSheetSync(wb, 0)
        assertEquals(1, s0.frozenRows)
        assertEquals(2, s0.frozenCols)
        val s1 = XlsxDocumentEngine.loadSheetSync(wb, 1)
        assertEquals(2, s1.frozenRows)
        assertEquals(0, s1.frozenCols)

        val wbH = XlsxDocumentEngine.openSync(corpusFile("09_hidden_rows_cols.xlsx"))
        val sH = XlsxDocumentEngine.loadSheetSync(wbH, 0)
        assertTrue(sH.isColHidden(1))
        assertFalse(sH.isColHidden(2))
        assertEquals(32f, sH.colWidthChars(2), 0.01f)
        assertTrue(sH.isRowHidden(1))
        assertEquals(30f, sH.rowHeightPt(0), 0.01f)
    }

    @Test
    fun parsesDate1904RtlRichTextAndSkipsPhoneticRuns() {
        val wb1904 = XlsxDocumentEngine.openSync(corpusFile("08_date1904.xlsx"))
        assertTrue(wb1904.date1904)
        val nf = NumberFormat()
        assertEquals("1/1/1904", nf.formatNumber(0.0, "m/d/yyyy", date1904 = true).text)

        val wbRtl = XlsxDocumentEngine.openSync(corpusFile("10_rtl_and_richtext.xlsx"))
        val s = XlsxDocumentEngine.loadSheetSync(wbRtl, 0)
        assertTrue(s.rightToLeft)
        assertEquals("Bold Red", s.getCell(0, 0, wbRtl.sharedStrings)?.textValue)
        val runs = wbRtl.sharedStrings.getRuns(0)
        assertNotNull(runs)
        assertEquals(2, runs!!.size)
        assertTrue(runs[1].bold)
        assertEquals(0xFFFF0000.toInt(), runs[1].colorArgb)
        // Phonetic <rPh> MUST be skipped so katakana isn't appended
        assertEquals("東京", s.getCell(1, 0, wbRtl.sharedStrings)?.textValue)
        assertEquals("مرحبا بالعالم", s.getCell(2, 0, wbRtl.sharedStrings)?.textValue)
    }

    @Test
    fun expandsSharedFormulasWithAnchorsAndStringLiterals() {
        val wb = XlsxDocumentEngine.openSync(corpusFile("11_shared_formulas.xlsx"))
        val s = XlsxDocumentEngine.loadSheetSync(wb, 0)
        assertEquals("A2*B2+\$D\$1", s.getCell(1, 2, wb.sharedStrings)?.formula)
        assertEquals("A3*B3+\$D\$1", s.getCell(2, 2, wb.sharedStrings)?.formula)
        assertEquals("A15*B15+\$D\$1", s.getCell(14, 2, wb.sharedStrings)?.formula)
        // Literal "A1" inside quotes and cross-sheet Summary!$A$1 MUST remain unshifted
        assertEquals("IF(A5>3,\"A1\",Summary!\$A\$1)", s.getCell(4, 4, wb.sharedStrings)?.formula)
    }

    @Test
    fun numberFormatTableOf80Cases() {
        val nf = NumberFormat()
        data class Case(val value: Double, val code: String, val expected: String, val date1904: Boolean = false, val color: Int? = null)

        val cases = listOf(
            // General
            Case(0.0, "General", "0"),
            Case(42.0, "General", "42"),
            Case(-15.5, "General", "-15.5"),
            Case(1234.56, "General", "1234.56"),
            Case(0.0001, "General", "0.0001"),
            // Built-in integers & decimals
            Case(3.7, "0", "4"),
            Case(3.7, "000", "004"),
            Case(3.14159, "0.00", "3.14"),
            Case(1234567.89, "#,##0", "1,234,568"),
            Case(1234567.89, "#,##0.00", "1,234,567.89"),
            Case(-1234.5, "#,##0.00", "-1,234.50"),
            Case(0.5, "0.##", "0.5"),
            Case(1.234, "0.##", "1.23"),
            Case(5.0, "#,##0.00", "5.00"),
            Case(0.0, "#,##0.00", "0.00"),
            // Scaling trailing commas
            Case(5_000_000.0, "#,##0,\"K\"", "5,000K"),
            Case(2_500_000.0, "0.0,,\"M\"", "2.5M"),
            Case(1_200_000_000.0, "0.00,,,\"B\"", "1.20B"),
            // Currency & multi-section
            Case(1234.5, "\"$\"#,##0.00", "$1,234.50"),
            Case(-1234.5, "\"$\"#,##0.00", "-$1,234.50"),
            Case(1234.5, "\$#,##0.00;[Red](\$#,##0.00);\"-\"", "$1,234.50"),
            Case(-1234.5, "\$#,##0.00;[Red](\$#,##0.00);\"-\"", "($1,234.50)", color = 0xFFFF0000.toInt()),
            Case(0.0, "\$#,##0.00;[Red](\$#,##0.00);\"-\"", "-"),
            Case(99.9, "[\$€-407]#,##0.00", "€99.90"),
            Case(50.0, "#,##0;[Blue]-#,##0;\"ZERO\"", "50"),
            Case(-50.0, "#,##0;[Blue]-#,##0;\"ZERO\"", "-50", color = 0xFF0000FF.toInt()),
            Case(0.0, "#,##0;[Blue]-#,##0;\"ZERO\"", "ZERO"),
            // Conditions
            Case(5.0, "[<10][Red]0;[Green]0", "5", color = 0xFFFF0000.toInt()),
            Case(15.0, "[<10][Red]0;[Green]0", "15", color = 0xFF008000.toInt()),
            Case(100.0, "[>=100]\"PASS\";\"FAIL\"", "PASS"),
            Case(99.0, "[>=100]\"PASS\";\"FAIL\"", "FAIL"),
            Case(0.0, "[=0]\"None\";0", "None"),
            Case(7.0, "[<>0]0.0;\"Zero\"", "7.0"),
            // Percentages
            Case(0.25, "0%", "25%"),
            Case(0.2345, "0.0%", "23.5%"),
            Case(0.2345, "0.00%", "23.45%"),
            Case(1.5, "0%", "150%"),
            Case(-0.125, "0.0%", "-12.5%"),
            Case(0.0, "0.00%", "0.00%"),
            // Scientific
            Case(1234.5, "0.00E+00", "1.23E+03"),
            Case(0.00456, "0.00E+00", "4.56E-03"),
            Case(0.0, "0.00E+00", "0.00E+00"),
            Case(-9876.0, "0.0E+00", "-9.9E+03"),
            Case(123.0, "0.0E+0", "1.2E+2"),
            // Fractions
            Case(0.5, "# ?/?", "1/2"),
            Case(3.25, "# ?/?", "3 1/4"),
            Case(2.0, "# ?/?", "2"),
            Case(-1.75, "# ?/?", "-1 3/4"),
            Case(0.3333, "# ??/??", "1/3"),
            Case(0.125, "# ?/8", "1/8"),
            // Dates (1900 system including serial 60 leap-year bug)
            Case(1.0, "yyyy-mm-dd", "1900-01-01"),
            Case(59.0, "yyyy-mm-dd", "1900-02-28"),
            Case(60.0, "yyyy-mm-dd", "1900-02-29"),
            Case(61.0, "yyyy-mm-dd", "1900-03-01"),
            Case(45645.0, "yyyy-mm-dd", "2024-12-19"),
            Case(45645.0, "m/d/yyyy", "12/19/2024"),
            Case(45645.0, "dd/mm/yy", "19/12/24"),
            Case(45645.0, "d-mmm-yy", "19-Dec-24"),
            Case(45645.0, "d-mmm", "19-Dec"),
            Case(45645.0, "mmm-yy", "Dec-24"),
            Case(45645.0, "mmmm d, yyyy", "December 19, 2024"),
            Case(45645.0, "ddd, mmm d", "Thu, Dec 19"),
            Case(45645.0, "dddd", "Thursday"),
            // 1904 date system
            Case(0.0, "yyyy-mm-dd", "1904-01-01", date1904 = true),
            Case(1462.0, "yyyy-mm-dd", "1908-01-02", date1904 = true),
            // Times & elapsed durations
            Case(0.5, "h:mm AM/PM", "12:00 PM"),
            Case(0.0, "h:mm AM/PM", "12:00 AM"),
            Case(0.75, "h:mm:ss AM/PM", "6:00:00 PM"),
            Case(0.75, "hh:mm", "18:00"),
            Case(0.7534722222, "h:mm:ss", "18:05:00"),
            Case(45645.5, "m/d/yyyy h:mm", "12/19/2024 12:00"),
            Case(1.5, "[h]:mm:ss", "36:00:00"),
            Case(2.25, "[h]:mm", "54:00"),
            Case(1.0 / 16.0, "[m]:ss", "90:00"),
            Case(0.001, "mm:ss", "01:26"),
            // Escapes & quoted literals
            Case(99.9, "\"USD \"#,##0.00", "USD 99.90"),
            Case(5.0, "0\" pcs\"", "5 pcs"),
            Case(12.0, "\\#0", "#12"),
            // Built-in IDs check
            Case(0.5, NumberFormat.builtInFormatCode(9)!!, "50%"),
            Case(0.1234, NumberFormat.builtInFormatCode(10)!!, "12.34%"),
            Case(1234.5, NumberFormat.builtInFormatCode(3)!!, "1,235"),
            Case(1234.5, NumberFormat.builtInFormatCode(4)!!, "1,234.50"),
            Case(42.0, NumberFormat.builtInFormatCode(49)!!, "42"),
        )

        assertTrue("Expected at least 80 format test cases, got ${cases.size}", cases.size >= 80)
        for ((idx, c) in cases.withIndex()) {
            val actual = nf.formatNumber(c.value, c.code, c.date1904)
            assertEquals("Case #$idx (${c.value}, '${c.code}') text", c.expected, actual.text)
            if (c.color != null) {
                assertEquals("Case #$idx (${c.value}, '${c.code}') color", c.color, actual.colorOverrideArgb)
            }
        }
        assertEquals("hello", nf.formatText("hello", "@").text)
        assertEquals("val: abc", nf.formatText("abc", "0;0;0;\"val: \"@").text)
    }

    @Test
    fun parsesAllCorpusFilesAndFontMapper() {
        val dir = corpusFile("01_basic_excel_style.xlsx").parentFile!!
        val files = dir.listFiles { f -> f.extension == "xlsx" }!!.sortedBy { it.name }
        assertEquals(11, files.size)
        for (f in files) {
            val wb = XlsxDocumentEngine.openSync(f)
            assertTrue("${f.name} should have >=1 sheet", wb.sheets.isNotEmpty())
            for (i in wb.sheets.indices) {
                val sheet = XlsxDocumentEngine.loadSheetSync(wb, i)
                assertTrue("${f.name}#${i} parsed", sheet.populatedRowCount >= 0)
            }
        }

        assertEquals("Carlito-Regular.ttf", XlsxFontMapper.assetFileName("Calibri", false, false))
        assertEquals("Carlito-BoldItalic.ttf", XlsxFontMapper.assetFileName("Aptos Narrow", true, true))
        assertEquals("Caladea-Bold.ttf", XlsxFontMapper.assetFileName("Cambria", true, false))
        assertEquals("LiberationSans-Italic.ttf", XlsxFontMapper.assetFileName("Arial", false, true))
        assertEquals("LiberationMono-Regular.ttf", XlsxFontMapper.assetFileName("Consolas", false, false))
        assertEquals("LiberationSerif-Bold.ttf", XlsxFontMapper.assetFileName("Times New Roman", true, false))
    }

    @Test
    fun parses200kRowsIfGenerated() {
        val f = File("build/xlsx-corpus/12_large_200k_rows.xlsx")
            .takeIf { it.exists() }
            ?: File("../build/xlsx-corpus/12_large_200k_rows.xlsx").takeIf { it.exists() }
            ?: return
        val t0 = System.nanoTime()
        val wb = XlsxDocumentEngine.openSync(f)
        val s = XlsxDocumentEngine.loadSheetSync(wb, 0)
        val elapsedMs = (System.nanoTime() - t0) / 1_000_000
        assertEquals(200_000, s.populatedRowCount)
        assertEquals(1_000_000, s.cellCount)
        assertEquals("Row 200000", s.getCell(199_999, 3, wb.sharedStrings)?.textValue)
        println("200k-row sheet (1M cells) opened in ${elapsedMs}ms")
    }
}
