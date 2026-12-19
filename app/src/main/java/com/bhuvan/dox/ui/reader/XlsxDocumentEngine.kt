package com.bhuvan.dox.ui.reader

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.xmlpull.v1.XmlPullParser
import org.xmlpull.v1.XmlPullParserFactory
import java.io.File
import java.io.InputStream
import java.util.BitSet
import java.util.zip.ZipFile
import kotlin.math.max

/**
 * Streaming OOXML (`.xlsx`) reader built on [XmlPullParser].
 *
 * Parses `workbook.xml`, `workbook.xml.rels`, `theme1.xml`, `styles.xml`, and
 * `sharedStrings.xml` up front; each worksheet XML is streamed lazily into compact
 * CSR primitive arrays when its tab is opened.
 */
object XlsxDocumentEngine {

    private val OLE_MAGIC = byteArrayOf(0xD0.toByte(), 0xCF.toByte(), 0x11.toByte(), 0xE0.toByte(), 0xA1.toByte(), 0xB1.toByte(), 0x1A.toByte(), 0xE1.toByte())

    private fun newParser(): XmlPullParser =
        XmlPullParserFactory.newInstance().apply { isNamespaceAware = false }.newPullParser()

    suspend fun open(file: File): Result<XlsxWorkbook> = withContext(Dispatchers.IO) {
        runCatching { openSync(file) }
    }

    fun openSync(file: File, parserFactory: () -> XmlPullParser = ::newParser): XlsxWorkbook {
        if (!file.exists() || file.length() < 4L) {
            throw XlsxOpenException.InvalidArchive("File is empty or unreadable.")
        }

        // Detect OLE compound files (encrypted .xlsx or legacy binary .xls).
        val header = ByteArray(8)
        file.inputStream().use { it.read(header) }
        if (header.contentEquals(OLE_MAGIC)) {
            val bytesSample = file.inputStream().use { inp ->
                val cap = minOf(file.length(), 131_072L).toInt()
                ByteArray(cap).also { buf -> inp.read(buf) }
            }
            val textUtf16 = String(bytesSample, Charsets.UTF_16LE)
            if (textUtf16.contains("EncryptedPackage", ignoreCase = true) ||
                textUtf16.contains("EncryptionInfo", ignoreCase = true)
            ) {
                throw XlsxOpenException.EncryptedFile()
            }
            throw XlsxOpenException.LegacyXls()
        }

        try {
            ZipFile(file).use { zip ->
                val wbEntry = zip.getEntry("xl/workbook.xml")
                    ?: throw XlsxOpenException.InvalidArchive("Missing xl/workbook.xml — not a valid .xlsx file.")

                val rels = zip.getEntry("xl/_rels/workbook.xml.rels")?.let {
                    zip.getInputStream(it).use { stream -> parseRels(stream, parserFactory) }
                } ?: emptyMap()

                val (date1904, rawSheets) = zip.getInputStream(wbEntry).use { stream ->
                    parseWorkbook(stream, parserFactory)
                }

                val themeColors = zip.getEntry("xl/theme/theme1.xml")?.let {
                    zip.getInputStream(it).use { stream -> XlsxStyles.parseTheme(stream, parserFactory) }
                } ?: XlsxStyles.DEFAULT_THEME_COLORS.copyOf()

                val sheets = rawSheets.map { raw ->
                    val target = rels[raw.rId] ?: "worksheets/sheet${raw.sheetId}.xml"
                    val normalizedPath = normalizeZipPath(target)
                    val tabColor = peekTabColor(zip, normalizedPath, themeColors, parserFactory)
                    SheetMeta(
                        name = raw.name,
                        sheetId = raw.sheetId,
                        xmlPath = normalizedPath,
                        visibility = raw.visibility,
                        tabColorArgb = tabColor,
                    )
                }

                val styles = zip.getEntry("xl/styles.xml")?.let {
                    zip.getInputStream(it).use { stream -> XlsxStyles.parseStyles(stream, themeColors, parserFactory) }
                } ?: StyleTable()

                val sharedStrings = zip.getEntry("xl/sharedStrings.xml")?.let {
                    zip.getInputStream(it).use { stream -> parseSharedStrings(stream, themeColors, parserFactory) }
                } ?: SharedStrings()

                return XlsxWorkbook(
                    sourcePath = file.absolutePath,
                    sheets = sheets,
                    date1904 = date1904,
                    styles = styles,
                    sharedStrings = sharedStrings,
                    themeColors = themeColors,
                )
            }
        } catch (e: XlsxOpenException) {
            throw e
        } catch (e: Exception) {
            throw XlsxOpenException.InvalidArchive("Unable to read Excel archive: ${e.message}", e)
        }
    }

    suspend fun loadSheet(workbook: XlsxWorkbook, sheetIndex: Int): Result<SheetData> =
        withContext(Dispatchers.IO) {
            runCatching { loadSheetSync(workbook, sheetIndex) }
        }

    fun loadSheetSync(
        workbook: XlsxWorkbook,
        sheetIndex: Int,
        parserFactory: () -> XmlPullParser = ::newParser,
    ): SheetData {
        workbook.getCachedSheet(sheetIndex)?.let { return it }
        val meta = workbook.sheets.getOrNull(sheetIndex)
            ?: throw XlsxOpenException.InvalidArchive("Sheet index $sheetIndex out of range.")
        val file = File(workbook.sourcePath)
        ZipFile(file).use { zip ->
            val entry = zip.getEntry(meta.xmlPath)
                ?: throw XlsxOpenException.InvalidArchive("Missing worksheet entry: ${meta.xmlPath}")
            val relsPath = sheetRelsPath(meta.xmlPath)
            val sheetRels = zip.getEntry(relsPath)?.let { relEntry ->
                zip.getInputStream(relEntry).use { parseRels(it, parserFactory) }
            } ?: emptyMap()
            val comments = parseSheetComments(zip, meta.xmlPath, sheetRels, parserFactory)
            val data = zip.getInputStream(entry).use { stream ->
                parseSheet(stream, meta, sheetRels, comments, workbook.themeColors, parserFactory)
            }
            workbook.putCachedSheet(sheetIndex, data)
            return data
        }
    }

    private fun sheetRelsPath(xmlPath: String): String {
        val slash = xmlPath.lastIndexOf('/')
        return if (slash >= 0) {
            xmlPath.substring(0, slash) + "/_rels/" + xmlPath.substring(slash + 1) + ".rels"
        } else {
            "_rels/$xmlPath.rels"
        }
    }

    private fun parseSheetComments(
        zip: ZipFile,
        sheetXmlPath: String,
        sheetRels: Map<String, String>,
        parserFactory: () -> XmlPullParser,
    ): Map<Long, String> {
        val commentTarget = sheetRels.values.firstOrNull {
            it.contains("comments", ignoreCase = true) && it.endsWith(".xml", ignoreCase = true)
        } ?: return emptyMap()
        val sheetDir = sheetXmlPath.substringBeforeLast('/', "")
        val resolvedPath = when {
            commentTarget.startsWith("/") -> commentTarget.removePrefix("/")
            commentTarget.startsWith("../") -> {
                val parent = sheetDir.substringBeforeLast('/', "")
                val rest = commentTarget.removePrefix("../")
                if (parent.isEmpty()) rest else "$parent/$rest"
            }
            sheetDir.isEmpty() -> commentTarget
            else -> "$sheetDir/$commentTarget"
        }
        val entry = zip.getEntry(resolvedPath) ?: return emptyMap()
        val out = HashMap<Long, String>()
        runCatching {
            zip.getInputStream(entry).use { stream ->
                val parser = parserFactory()
                parser.setInput(stream, "UTF-8")
                var curRef: CellRef? = null
                var inText = false
                val buf = StringBuilder()
                var event = parser.eventType
                while (event != XmlPullParser.END_DOCUMENT) {
                    when (event) {
                        XmlPullParser.START_TAG -> when (parser.localNameOrRaw()) {
                            "comment" -> {
                                curRef = parser.getAttributeValue(null, "ref")?.let { CellRef.parse(it) }
                                buf.setLength(0)
                            }
                            "t" -> if (curRef != null) inText = true
                        }
                        XmlPullParser.TEXT -> if (inText) parser.text?.let { buf.append(it) }
                        XmlPullParser.END_TAG -> when (parser.localNameOrRaw()) {
                            "t" -> inText = false
                            "comment" -> {
                                val r = curRef
                                val txt = buf.toString().trim()
                                if (r != null && txt.isNotEmpty()) {
                                    out[packCellKey(r.row, r.col)] = txt
                                }
                                curRef = null
                            }
                        }
                    }
                    event = parser.next()
                }
            }
        }
        return out
    }

    private data class RawSheet(
        val name: String,
        val sheetId: Int,
        val rId: String,
        val visibility: SheetVisibility,
    )

    private fun parseRels(input: InputStream, parserFactory: () -> XmlPullParser): Map<String, String> {
        val out = HashMap<String, String>()
        val parser = parserFactory()
        parser.setInput(input, "UTF-8")
        var event = parser.eventType
        while (event != XmlPullParser.END_DOCUMENT) {
            if (event == XmlPullParser.START_TAG && parser.localNameOrRaw() == "Relationship") {
                val id = parser.getAttributeValue(null, "Id")
                val target = parser.getAttributeValue(null, "Target")
                if (!id.isNullOrBlank() && !target.isNullOrBlank()) {
                    out[id] = target
                }
            }
            event = parser.next()
        }
        return out
    }

    private fun normalizeZipPath(target: String): String {
        val clean = target.replace('\\', '/')
        return when {
            clean.startsWith("/") -> clean.removePrefix("/")
            clean.startsWith("xl/") -> clean
            clean.startsWith("../") -> clean.removePrefix("../")
            else -> "xl/$clean"
        }
    }

    private fun parseWorkbook(input: InputStream, parserFactory: () -> XmlPullParser): Pair<Boolean, List<RawSheet>> {
        var date1904 = false
        val sheets = ArrayList<RawSheet>()
        val parser = parserFactory()
        parser.setInput(input, "UTF-8")
        var event = parser.eventType
        while (event != XmlPullParser.END_DOCUMENT) {
            if (event == XmlPullParser.START_TAG) {
                when (parser.localNameOrRaw()) {
                    "workbookPr" -> {
                        val v = parser.getAttributeValue(null, "date1904")
                        date1904 = v == "1" || v == "true"
                    }
                    "sheet" -> {
                        val name = parser.getAttributeValue(null, "name") ?: "Sheet"
                        val id = parser.getAttributeValue(null, "sheetId")?.toIntOrNull() ?: (sheets.size + 1)
                        val rId = parser.getAttributeValue(null, "r:id")
                            ?: findAttrByLocalName(parser, "id")
                            ?: ""
                        val state = when (parser.getAttributeValue(null, "state")) {
                            "hidden" -> SheetVisibility.HIDDEN
                            "veryHidden" -> SheetVisibility.VERY_HIDDEN
                            else -> SheetVisibility.VISIBLE
                        }
                        sheets.add(RawSheet(name, id, rId, state))
                    }
                }
            }
            event = parser.next()
        }
        return date1904 to sheets
    }

    private fun peekTabColor(
        zip: ZipFile,
        xmlPath: String,
        themeColors: IntArray,
        parserFactory: () -> XmlPullParser,
    ): Int? {
        val entry = zip.getEntry(xmlPath) ?: return null
        return runCatching {
            zip.getInputStream(entry).use { stream ->
                val parser = parserFactory()
                parser.setInput(stream, "UTF-8")
                var event = parser.eventType
                while (event != XmlPullParser.END_DOCUMENT) {
                    if (event == XmlPullParser.START_TAG) {
                        val name = parser.localNameOrRaw()
                        if (name == "tabColor") {
                            return@use XlsxStyles.resolveColor(parser, themeColors)
                        }
                        if (name == "sheetData" || name == "cols" || name == "sheetViews") {
                            return@use null
                        }
                    }
                    event = parser.next()
                }
                null
            }
        }.getOrNull()
    }

    private fun parseSharedStrings(
        input: InputStream,
        themeColors: IntArray,
        parserFactory: () -> XmlPullParser,
    ): SharedStrings {
        val strings = ArrayList<String>()
        val richRuns = HashMap<Int, List<RichTextRun>>()
        val parser = parserFactory()
        parser.setInput(input, "UTF-8")

        val siText = StringBuilder()
        var inSi = false
        var inPhonetic = false
        var inRun = false
        var inRunPr = false
        var inText = false
        var curRunText = StringBuilder()
        var curBold = false
        var curItalic = false
        var curUnderline = false
        var curStrike = false
        var curColor: Int? = null
        var curSize: Float? = null
        val curRuns = ArrayList<RichTextRun>()
        var hasFormatting = false

        var event = parser.eventType
        while (event != XmlPullParser.END_DOCUMENT) {
            when (event) {
                XmlPullParser.START_TAG -> {
                    val name = parser.localNameOrRaw()
                    when (name) {
                        "si" -> {
                            inSi = true
                            siText.setLength(0)
                            curRuns.clear()
                            hasFormatting = false
                        }
                        "rPh" -> if (inSi) inPhonetic = true
                        "r" -> if (inSi && !inPhonetic) {
                            inRun = true
                            curRunText.setLength(0)
                            curBold = false; curItalic = false; curUnderline = false; curStrike = false
                            curColor = null; curSize = null
                        }
                        "rPr" -> if (inRun) { inRunPr = true; hasFormatting = true }
                        "b" -> if (inRunPr) curBold = parser.getAttributeValue(null, "val").let { it != "0" && it != "false" }
                        "i" -> if (inRunPr) curItalic = parser.getAttributeValue(null, "val").let { it != "0" && it != "false" }
                        "u" -> if (inRunPr) curUnderline = parser.getAttributeValue(null, "val").let { it != "none" && it != "0" && it != "false" }
                        "strike" -> if (inRunPr) curStrike = parser.getAttributeValue(null, "val").let { it != "0" && it != "false" }
                        "color" -> if (inRunPr) curColor = XlsxStyles.resolveColor(parser, themeColors)
                        "sz" -> if (inRunPr) curSize = parser.getAttributeValue(null, "val")?.toFloatOrNull()
                        "t" -> if (inSi && !inPhonetic) inText = true
                    }
                }
                XmlPullParser.TEXT -> {
                    if (inText && !inPhonetic) {
                        val txt = parser.text
                        if (txt != null) {
                            siText.append(txt)
                            if (inRun) curRunText.append(txt)
                        }
                    }
                }
                XmlPullParser.END_TAG -> {
                    when (parser.localNameOrRaw()) {
                        "t" -> inText = false
                        "rPr" -> inRunPr = false
                        "r" -> if (inRun) {
                            if (curRunText.isNotEmpty()) {
                                curRuns.add(
                                    RichTextRun(
                                        text = curRunText.toString(),
                                        bold = curBold,
                                        italic = curItalic,
                                        underline = curUnderline,
                                        strike = curStrike,
                                        colorArgb = curColor,
                                        fontSizePt = curSize,
                                    ),
                                )
                            }
                            inRun = false
                        }
                        "rPh" -> inPhonetic = false
                        "si" -> if (inSi) {
                            val idx = strings.size
                            strings.add(siText.toString())
                            if (hasFormatting && curRuns.isNotEmpty()) {
                                richRuns[idx] = curRuns.toList()
                            }
                            inSi = false
                        }
                    }
                }
            }
            event = parser.next()
        }
        return SharedStrings(strings, richRuns)
    }

    private data class SharedFormulaMaster(
        val masterRow: Int,
        val masterCol: Int,
        val formula: String,
    )

    private fun parseSheet(
        input: InputStream,
        meta: SheetMeta,
        sheetRels: Map<String, String>,
        comments: Map<Long, String>,
        themeColors: IntArray,
        parserFactory: () -> XmlPullParser,
    ): SheetData {
        val parser = parserFactory()
        parser.setInput(input, "UTF-8")

        var maxRow = 0
        var maxCol = 0
        var defaultColWidth = 8.43f
        var defaultRowHeight = 15f
        var showGridLines = true
        var rightToLeft = false
        var frozenRows = 0
        var frozenCols = 0

        val colWidths = HashMap<Int, Float>()
        val hiddenCols = BitSet()
        val rowHeights = HashMap<Int, Float>()
        val hiddenRows = BitSet()
        val merges = ArrayList<CellRange>()
        val hyperlinks = HashMap<Long, String>()
        val conditionalFormats = ArrayList<ConditionalFormatRule>()

        var curCfRanges: List<CellRange> = emptyList()
        var curCfType: String? = null
        var curCfOp: CfOperator? = null
        var curCfDxfId = -1
        val curCfFormulas = ArrayList<String>(2)
        var inCfFormula = false
        val curColorScaleColors = ArrayList<Int>(3)
        var inColorScale = false

        // Growable primitive CSR buffers (doubles on overflow; zero per-cell objects).
        var rowCap = 256
        var rowCount = 0
        var rowIndices = IntArray(rowCap)
        var rowOffsets = IntArray(rowCap + 1)

        var cellCap = 1024
        var cellCount = 0
        var cellCols = IntArray(cellCap)
        var cellTypes = ByteArray(cellCap)
        var cellStyles = IntArray(cellCap)
        var cellNumbers = DoubleArray(cellCap)
        var cellStringRefs = IntArray(cellCap)
        var cellFormulaRefs = IntArray(cellCap)

        val localStrings = ArrayList<String>()
        val formulas = ArrayList<String>()
        val sharedMasters = HashMap<Int, SharedFormulaMaster>()

        var inRow = false
        var currentRow = 0
        var currentRowStartOffset = 0
        var lastCellCol = -1
        var rowNeedsSort = false

        var inCell = false
        var cellRow = 0
        var cellCol = 0
        var cellTypeAttr: String? = null
        var cellStyleIdx = 0
        var inValue = false
        var inInlineStr = false
        var inFormula = false
        var formulaIsShared = false
        var formulaSharedIdx = -1
        val textBuf = StringBuilder()
        var cellValueText: String? = null
        var cellFormulaText: String? = null

        fun ensureRowCap() {
            if (rowCount >= rowCap) {
                rowCap = rowCap shl 1
                rowIndices = rowIndices.copyOf(rowCap)
                rowOffsets = rowOffsets.copyOf(rowCap + 1)
            }
        }

        fun ensureCellCap() {
            if (cellCount >= cellCap) {
                cellCap = cellCap shl 1
                cellCols = cellCols.copyOf(cellCap)
                cellTypes = cellTypes.copyOf(cellCap)
                cellStyles = cellStyles.copyOf(cellCap)
                cellNumbers = cellNumbers.copyOf(cellCap)
                cellStringRefs = cellStringRefs.copyOf(cellCap)
                cellFormulaRefs = cellFormulaRefs.copyOf(cellCap)
            }
        }

        var event = parser.eventType
        while (event != XmlPullParser.END_DOCUMENT) {
            when (event) {
                XmlPullParser.START_TAG -> {
                    val name = parser.localNameOrRaw()
                    when (name) {
                        "sheetView" -> {
                            parser.getAttributeValue(null, "showGridLines")?.let {
                                showGridLines = it != "0" && it != "false"
                            }
                            parser.getAttributeValue(null, "rightToLeft")?.let {
                                rightToLeft = it == "1" || it == "true"
                            }
                        }
                        "pane" -> {
                            val state = parser.getAttributeValue(null, "state")
                            if (state == "frozen" || state == "frozenSplit") {
                                val x = parser.getAttributeValue(null, "xSplit")?.toDoubleOrNull()?.toInt() ?: 0
                                val y = parser.getAttributeValue(null, "ySplit")?.toDoubleOrNull()?.toInt() ?: 0
                                if (x > 0) frozenCols = x
                                if (y > 0) frozenRows = y
                            }
                        }
                        "sheetFormatPr" -> {
                            parser.getAttributeValue(null, "defaultColWidth")?.toFloatOrNull()?.let {
                                if (it > 0f) defaultColWidth = it
                            }
                            parser.getAttributeValue(null, "defaultRowHeight")?.toFloatOrNull()?.let {
                                if (it > 0f) defaultRowHeight = it
                            }
                        }
                        "dimension" -> {
                            val ref = parser.getAttributeValue(null, "ref")
                            if (!ref.isNullOrBlank()) {
                                CellRange.parse(ref)?.let { r ->
                                    maxRow = max(maxRow, r.endRow)
                                    maxCol = max(maxCol, r.endCol)
                                }
                            }
                        }
                        "col" -> {
                            val minC = (parser.getAttributeValue(null, "min")?.toIntOrNull() ?: 1) - 1
                            val maxC = (parser.getAttributeValue(null, "max")?.toIntOrNull() ?: (minC + 1)) - 1
                            val width = parser.getAttributeValue(null, "width")?.toFloatOrNull()
                            val hidden = parser.getAttributeValue(null, "hidden").let { it == "1" || it == "true" }
                            // Guard against Excel emitting <col min="1" max="16384"/>
                            val cappedMax = minOf(maxC, minC + 1024)
                            if (width != null && width > 0f) {
                                for (c in minC..cappedMax) colWidths[c] = width
                            }
                            if (hidden) {
                                hiddenCols.set(minC, cappedMax + 1)
                            }
                        }
                        "row" -> {
                            val rIdx = (parser.getAttributeValue(null, "r")?.toIntOrNull() ?: (currentRow + 1)) - 1
                            currentRow = rIdx
                            if (rIdx > maxRow) maxRow = rIdx
                            parser.getAttributeValue(null, "ht")?.toFloatOrNull()?.let { ht ->
                                if (ht >= 0f) rowHeights[rIdx] = ht
                            }
                            val hidden = parser.getAttributeValue(null, "hidden").let { it == "1" || it == "true" }
                            if (hidden) hiddenRows.set(rIdx)
                            inRow = true
                            currentRowStartOffset = cellCount
                            lastCellCol = -1
                            rowNeedsSort = false
                        }
                        "c" -> if (inRow) {
                            inCell = true
                            val rAttr = parser.getAttributeValue(null, "r")
                            if (rAttr != null) {
                                val parsedRef = CellRef.parse(rAttr)
                                if (parsedRef != null) {
                                    cellRow = parsedRef.row
                                    cellCol = parsedRef.col
                                } else {
                                    cellRow = currentRow
                                    cellCol = lastCellCol + 1
                                }
                            } else {
                                cellRow = currentRow
                                cellCol = lastCellCol + 1
                            }
                            if (cellCol < lastCellCol) rowNeedsSort = true
                            lastCellCol = cellCol
                            if (cellCol > maxCol) maxCol = cellCol
                            if (cellRow > maxRow) maxRow = cellRow
                            cellTypeAttr = parser.getAttributeValue(null, "t")
                            cellStyleIdx = parser.getAttributeValue(null, "s")?.toIntOrNull() ?: 0
                            cellValueText = null
                            cellFormulaText = null
                            formulaIsShared = false
                            formulaSharedIdx = -1
                        }
                        "f" -> if (inCell) {
                            inFormula = true
                            textBuf.setLength(0)
                            formulaIsShared = parser.getAttributeValue(null, "t") == "shared"
                            formulaSharedIdx = parser.getAttributeValue(null, "si")?.toIntOrNull() ?: -1
                        }
                        "v" -> if (inCell) {
                            inValue = true
                            textBuf.setLength(0)
                        }
                        "t" -> if (inCell && cellTypeAttr == "inlineStr") {
                            inInlineStr = true
                            textBuf.setLength(0)
                        }
                        "mergeCell" -> {
                            parser.getAttributeValue(null, "ref")?.let { ref ->
                                CellRange.parse(ref)?.let { merges.add(it) }
                            }
                        }
                        "hyperlink" -> {
                            val ref = parser.getAttributeValue(null, "ref")
                            val rId = parser.getAttributeValue(null, "r:id") ?: findAttrByLocalName(parser, "id")
                            val loc = parser.getAttributeValue(null, "location")
                            val target = when {
                                rId != null && rId in sheetRels -> sheetRels[rId]
                                !loc.isNullOrBlank() -> "#$loc"
                                else -> null
                            }
                            if (ref != null && target != null) {
                                CellRange.parse(ref)?.let { rng ->
                                    for (rr in rng.startRow..rng.endRow.coerceAtMost(rng.startRow + 20)) {
                                        for (cc in rng.startCol..rng.endCol.coerceAtMost(rng.startCol + 10)) {
                                            hyperlinks[packCellKey(rr, cc)] = target
                                        }
                                    }
                                }
                            }
                        }
                        "conditionalFormatting" -> {
                            val sqref = parser.getAttributeValue(null, "sqref").orEmpty()
                            curCfRanges = sqref.split(' ').mapNotNull { CellRange.parse(it) }
                        }
                        "cfRule" -> if (curCfRanges.isNotEmpty()) {
                            curCfType = parser.getAttributeValue(null, "type")
                            curCfOp = CfOperator.fromXml(parser.getAttributeValue(null, "operator"))
                            curCfDxfId = parser.getAttributeValue(null, "dxfId")?.toIntOrNull() ?: -1
                            curCfFormulas.clear()
                            curColorScaleColors.clear()
                        }
                        "formula" -> if (curCfType == "cellIs") {
                            inCfFormula = true
                            textBuf.setLength(0)
                        }
                        "colorScale" -> if (curCfType == "colorScale") {
                            inColorScale = true
                            curColorScaleColors.clear()
                        }
                        "color" -> if (inColorScale) {
                            XlsxStyles.resolveColor(parser, themeColors)?.let { curColorScaleColors.add(it) }
                        }
                    }
                }
                XmlPullParser.TEXT -> {
                    if (inFormula || inValue || inInlineStr || inCfFormula) {
                        parser.text?.let { textBuf.append(it) }
                    }
                }
                XmlPullParser.END_TAG -> {
                    when (parser.localNameOrRaw()) {
                        "formula" -> if (inCfFormula) {
                            curCfFormulas.add(textBuf.toString().trim())
                            inCfFormula = false
                        }
                        "colorScale" -> inColorScale = false
                        "cfRule" -> {
                            if (curCfRanges.isNotEmpty()) {
                                when (curCfType) {
                                    "cellIs" -> {
                                        val op = curCfOp
                                        val f1 = curCfFormulas.getOrNull(0)?.toDoubleOrNull()
                                        val f2 = curCfFormulas.getOrNull(1)?.toDoubleOrNull()
                                        if (op != null && f1 != null && curCfDxfId >= 0) {
                                            conditionalFormats.add(
                                                ConditionalFormatRule.CellIs(curCfRanges, op, f1, f2, curCfDxfId),
                                            )
                                        }
                                    }
                                    "colorScale" -> if (curColorScaleColors.size >= 2) {
                                        conditionalFormats.add(
                                            ConditionalFormatRule.ColorScale(curCfRanges, curColorScaleColors.toList()),
                                        )
                                    }
                                }
                            }
                            curCfType = null
                            curCfOp = null
                            curCfDxfId = -1
                        }
                        "conditionalFormatting" -> curCfRanges = emptyList()
                        "f" -> if (inFormula) {
                            val raw = textBuf.toString()
                            if (formulaIsShared && formulaSharedIdx >= 0) {
                                if (raw.isNotEmpty()) {
                                    sharedMasters[formulaSharedIdx] = SharedFormulaMaster(cellRow, cellCol, raw)
                                    cellFormulaText = raw
                                } else {
                                    val master = sharedMasters[formulaSharedIdx]
                                    if (master != null) {
                                        cellFormulaText = shiftFormulaReferences(
                                            formula = master.formula,
                                            dRow = cellRow - master.masterRow,
                                            dCol = cellCol - master.masterCol,
                                        )
                                    }
                                }
                            } else if (raw.isNotEmpty()) {
                                cellFormulaText = raw
                            }
                            inFormula = false
                        }
                        "v" -> if (inValue) {
                            cellValueText = textBuf.toString()
                            inValue = false
                        }
                        "t" -> if (inInlineStr) {
                            cellValueText = (cellValueText ?: "") + textBuf.toString()
                            inInlineStr = false
                        }
                        "c" -> if (inCell) {
                            val hasContent = cellValueText != null || cellFormulaText != null || cellStyleIdx != 0
                            if (hasContent) {
                                ensureCellCap()
                                cellCols[cellCount] = cellCol
                                cellStyles[cellCount] = cellStyleIdx
                                if (cellFormulaText != null) {
                                    cellFormulaRefs[cellCount] = formulas.size
                                    formulas.add(cellFormulaText!!)
                                } else {
                                    cellFormulaRefs[cellCount] = -1
                                }

                                val v = cellValueText
                                when (cellTypeAttr) {
                                    "s" -> {
                                        val sIdx = v?.trim()?.toIntOrNull() ?: -1
                                        if (sIdx >= 0) {
                                            cellTypes[cellCount] = XlsxCellType.SHARED_STRING
                                            cellStringRefs[cellCount] = sIdx
                                        } else {
                                            cellTypes[cellCount] = XlsxCellType.EMPTY
                                            cellStringRefs[cellCount] = -1
                                        }
                                        cellNumbers[cellCount] = 0.0
                                    }
                                    "inlineStr", "str" -> {
                                        cellTypes[cellCount] = XlsxCellType.LOCAL_STRING
                                        cellStringRefs[cellCount] = localStrings.size
                                        localStrings.add(v ?: "")
                                        cellNumbers[cellCount] = 0.0
                                    }
                                    "b" -> {
                                        cellTypes[cellCount] = XlsxCellType.BOOLEAN
                                        cellNumbers[cellCount] = if (v == "1" || v.equals("true", ignoreCase = true)) 1.0 else 0.0
                                        cellStringRefs[cellCount] = -1
                                    }
                                    "e" -> {
                                        cellTypes[cellCount] = XlsxCellType.ERROR
                                        cellStringRefs[cellCount] = localStrings.size
                                        localStrings.add(v ?: "#ERROR!")
                                        cellNumbers[cellCount] = 0.0
                                    }
                                    else -> {
                                        val num = v?.trim()?.toDoubleOrNull()
                                        if (num != null) {
                                            cellTypes[cellCount] = XlsxCellType.NUMBER
                                            cellNumbers[cellCount] = num
                                            cellStringRefs[cellCount] = -1
                                        } else if (v != null && v.isNotEmpty()) {
                                            cellTypes[cellCount] = XlsxCellType.LOCAL_STRING
                                            cellStringRefs[cellCount] = localStrings.size
                                            localStrings.add(v)
                                            cellNumbers[cellCount] = 0.0
                                        } else {
                                            cellTypes[cellCount] = XlsxCellType.EMPTY
                                            cellNumbers[cellCount] = 0.0
                                            cellStringRefs[cellCount] = -1
                                        }
                                    }
                                }
                                cellCount++
                            }
                            inCell = false
                        }
                        "row" -> if (inRow) {
                            if (cellCount > currentRowStartOffset) {
                                if (rowNeedsSort) {
                                    sortRowSlice(
                                        currentRowStartOffset,
                                        cellCount,
                                        cellCols,
                                        cellTypes,
                                        cellStyles,
                                        cellNumbers,
                                        cellStringRefs,
                                        cellFormulaRefs,
                                    )
                                }
                                ensureRowCap()
                                rowIndices[rowCount] = currentRow
                                rowOffsets[rowCount] = currentRowStartOffset
                                rowCount++
                            }
                            inRow = false
                        }
                    }
                }
            }
            event = parser.next()
        }

        rowOffsets[rowCount] = cellCount

        return SheetData(
            meta = meta,
            maxRow = maxRow,
            maxCol = maxCol,
            rowIndices = rowIndices.copyOf(rowCount),
            rowOffsets = rowOffsets.copyOf(rowCount + 1),
            cellCols = cellCols.copyOf(cellCount),
            cellTypes = cellTypes.copyOf(cellCount),
            cellStyles = cellStyles.copyOf(cellCount),
            cellNumbers = cellNumbers.copyOf(cellCount),
            cellStringRefs = cellStringRefs.copyOf(cellCount),
            cellFormulaRefs = cellFormulaRefs.copyOf(cellCount),
            localStrings = localStrings.toTypedArray(),
            formulas = formulas.toTypedArray(),
            colWidthsChars = colWidths,
            hiddenCols = hiddenCols,
            rowHeightsPt = rowHeights,
            hiddenRows = hiddenRows,
            defaultColWidthChars = defaultColWidth,
            defaultRowHeightPt = defaultRowHeight,
            mergedRanges = merges,
            frozenRows = frozenRows,
            frozenCols = frozenCols,
            showGridLines = showGridLines,
            rightToLeft = rightToLeft,
            hyperlinks = hyperlinks,
            comments = comments,
            conditionalFormats = conditionalFormats,
        )
    }

    private fun sortRowSlice(
        from: Int,
        to: Int,
        cols: IntArray,
        types: ByteArray,
        styles: IntArray,
        numbers: DoubleArray,
        strRefs: IntArray,
        formRefs: IntArray,
    ) {
        // Simple insertion sort — rows rarely arrive out of order and are typically short.
        for (i in (from + 1) until to) {
            val c = cols[i]
            val t = types[i]
            val s = styles[i]
            val n = numbers[i]
            val sr = strRefs[i]
            val fr = formRefs[i]
            var j = i - 1
            while (j >= from && cols[j] > c) {
                cols[j + 1] = cols[j]
                types[j + 1] = types[j]
                styles[j + 1] = styles[j]
                numbers[j + 1] = numbers[j]
                strRefs[j + 1] = strRefs[j]
                formRefs[j + 1] = formRefs[j]
                j--
            }
            cols[j + 1] = c
            types[j + 1] = t
            styles[j + 1] = s
            numbers[j + 1] = n
            strRefs[j + 1] = sr
            formRefs[j + 1] = fr
        }
    }

    private fun findAttrByLocalName(parser: XmlPullParser, local: String): String? {
        for (i in 0 until parser.attributeCount) {
            val n = parser.getAttributeName(i)
            if (n == local || n.endsWith(":$local")) return parser.getAttributeValue(i)
        }
        return null
    }

    /**
     * Shifts relative A1 cell references in a shared formula by `(dRow, dCol)`.
     * Preserves `$` anchors, sheet qualifiers (`Summary!$A$1`), and string literals (`"A1"`).
     */
    fun shiftFormulaReferences(formula: String, dRow: Int, dCol: Int): String {
        if (dRow == 0 && dCol == 0) return formula
        val sb = StringBuilder(formula.length + 8)
        var i = 0
        val n = formula.length
        while (i < n) {
            val ch = formula[i]
            // Skip quoted string literals verbatim.
            if (ch == '"') {
                sb.append(ch)
                i++
                while (i < n) {
                    val q = formula[i]
                    sb.append(q)
                    i++
                    if (q == '"') {
                        if (i < n && formula[i] == '"') {
                            sb.append(formula[i])
                            i++
                        } else {
                            break
                        }
                    }
                }
                continue
            }
            // Skip single-quoted sheet names like 'My Sheet'!A1.
            if (ch == '\'') {
                sb.append(ch)
                i++
                while (i < n) {
                    val q = formula[i]
                    sb.append(q)
                    i++
                    if (q == '\'') {
                        if (i < n && formula[i] == '\'') {
                            sb.append(formula[i])
                            i++
                        } else {
                            break
                        }
                    }
                }
                continue
            }

            // Potential cell reference starts at '$' or ASCII letter, not preceded by identifier char.
            val prev = if (i > 0) formula[i - 1] else '\u0000'
            val validStart = (ch == '$' || ch in 'A'..'Z' || ch in 'a'..'z') &&
                !(prev in 'A'..'Z' || prev in 'a'..'z' || prev in '0'..'9' || prev == '_')

            if (validStart) {
                var j = i
                var absCol = false
                if (j < n && formula[j] == '$') {
                    absCol = true
                    j++
                }
                val colStart = j
                while (j < n && (formula[j] in 'A'..'Z' || formula[j] in 'a'..'z')) j++
                val colLen = j - colStart

                var absRow = false
                if (j < n && formula[j] == '$') {
                    absRow = true
                    j++
                }
                val rowStart = j
                while (j < n && formula[j] in '0'..'9') j++
                val rowLen = j - rowStart

                val next = if (j < n) formula[j] else '\u0000'
                val isFuncOrIdent = next == '(' || next == '!' || next == '_' ||
                    next in 'A'..'Z' || next in 'a'..'z'

                if (colLen in 1..3 && rowLen in 1..7 && !isFuncOrIdent) {
                    val colLetters = formula.substring(colStart, colStart + colLen)
                    val colIdx = CellRef.lettersToCol(colLetters)
                    val rowIdx = formula.substring(rowStart, rowStart + rowLen).toIntOrNull()?.minus(1) ?: -1
                    if (colIdx in 0..16383 && rowIdx in 0..1048575) {
                        val newCol = if (absCol) colIdx else (colIdx + dCol).coerceIn(0, 16383)
                        val newRow = if (absRow) rowIdx else (rowIdx + dRow).coerceIn(0, 1048575)
                        if (absCol) sb.append('$')
                        sb.append(CellRef.colToLetters(newCol))
                        if (absRow) sb.append('$')
                        sb.append(newRow + 1)
                        i = j
                        continue
                    }
                }
            }

            sb.append(ch)
            i++
        }
        return sb.toString()
    }
}
