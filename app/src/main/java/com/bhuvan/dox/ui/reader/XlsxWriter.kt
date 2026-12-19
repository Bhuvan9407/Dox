package com.bhuvan.dox.ui.reader

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.util.TreeMap
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream

/**
 * In-place row-splice `.xlsx` writer.
 *
 * Copies untouched zip entries byte-for-byte (preserving charts, pivots, images,
 * drawings, conditional formatting, comments, and themes). Only modified `<row>`
 * elements, appended `cellXfs` styles, and `calcChain` invalidation are patched.
 */
object XlsxWriter {

    suspend fun save(editor: WorkbookEditor, destFile: File): Result<File> = withContext(Dispatchers.IO) {
        runCatching { saveSync(editor, destFile) }
    }

    fun saveSync(editor: WorkbookEditor, destFile: File): File {
        val wb = editor.workbook
        val sourceFile = File(wb.sourcePath)
        val allSheets = editor.allSheets
        val addedSheets = editor.getAddedSheets()
        val overlaysByPath = HashMap<String, SheetEditOverlay>()
        editor.getAllOverlays().forEach { (idx, ov) ->
            if (ov.hasChanges) {
                allSheets.getOrNull(idx)?.let { meta ->
                    overlaysByPath[meta.xmlPath] = ov
                }
            }
        }
        val appendedStyles = editor.getAppendedStyles()
        val dropCalcChain = editor.formulasDirty

        val tempOut = File(destFile.parentFile ?: sourceFile.parentFile, "${destFile.name}.tmp")
        tempOut.parentFile?.mkdirs()

        ZipFile(sourceFile).use { inZip ->
            val newSheetRids = if (addedSheets.isEmpty()) emptyList() else {
                val relsXml = inZip.getEntry("xl/_rels/workbook.xml.rels")?.let {
                    inZip.getInputStream(it).bufferedReader(Charsets.UTF_8).readText()
                }.orEmpty()
                var maxRid = Regex("""\bId="rId(\d+)"""").findAll(relsXml)
                    .mapNotNull { it.groupValues[1].toIntOrNull() }
                    .maxOrNull() ?: 0
                addedSheets.map { meta ->
                    maxRid++
                    meta to "rId$maxRid"
                }
            }

            ZipOutputStream(tempOut.outputStream().buffered()).use { outZip ->
                val entries = inZip.entries()
                while (entries.hasMoreElements()) {
                    val entry = entries.nextElement()
                    val name = entry.name

                    if (dropCalcChain && name == "xl/calcChain.xml") {
                        continue
                    }

                    val outEntry = ZipEntry(name)
                    outZip.putNextEntry(outEntry)
                    when {
                        name == "[Content_Types].xml" && (dropCalcChain || newSheetRids.isNotEmpty()) -> {
                            var xml = inZip.getInputStream(entry).bufferedReader(Charsets.UTF_8).readText()
                            if (dropCalcChain) xml = stripCalcChainContentType(xml)
                            if (newSheetRids.isNotEmpty()) xml = addSheetsToContentTypes(xml, newSheetRids.map { it.first })
                            outZip.write(xml.toByteArray(Charsets.UTF_8))
                        }
                        name == "xl/_rels/workbook.xml.rels" && (dropCalcChain || newSheetRids.isNotEmpty()) -> {
                            var xml = inZip.getInputStream(entry).bufferedReader(Charsets.UTF_8).readText()
                            if (dropCalcChain) xml = stripCalcChainRel(xml)
                            if (newSheetRids.isNotEmpty()) xml = addSheetsToWorkbookRels(xml, newSheetRids)
                            outZip.write(xml.toByteArray(Charsets.UTF_8))
                        }
                        name == "xl/workbook.xml" && (dropCalcChain || newSheetRids.isNotEmpty()) -> {
                            var xml = inZip.getInputStream(entry).bufferedReader(Charsets.UTF_8).readText()
                            if (dropCalcChain) xml = ensureFullCalcOnLoad(xml)
                            if (newSheetRids.isNotEmpty()) xml = addSheetsToWorkbookXml(xml, newSheetRids)
                            outZip.write(xml.toByteArray(Charsets.UTF_8))
                        }
                        name == "xl/styles.xml" && appendedStyles.isNotEmpty() -> {
                            val xml = inZip.getInputStream(entry).bufferedReader(Charsets.UTF_8).readText()
                            outZip.write(appendStylesXml(xml, appendedStyles).toByteArray(Charsets.UTF_8))
                        }
                        name in overlaysByPath -> {
                            val ov = overlaysByPath.getValue(name)
                            val xml = inZip.getInputStream(entry).bufferedReader(Charsets.UTF_8).readText()
                            val patched = patchWorksheetXml(xml, ov)
                            outZip.write(patched.toByteArray(Charsets.UTF_8))
                        }
                        else -> {
                            inZip.getInputStream(entry).use { it.copyTo(outZip) }
                        }
                    }
                    outZip.closeEntry()
                }

                // Append XML entries for newly added worksheet tabs
                for ((meta, _) in newSheetRids) {
                    val baseXml = """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<worksheet xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main">
  <sheetViews><sheetView workbookViewId="0"/></sheetViews>
  <sheetData/>
</worksheet>"""
                    val ov = overlaysByPath[meta.xmlPath]
                    val finalXml = if (ov != null) patchWorksheetXml(baseXml, ov) else baseXml
                    outZip.putNextEntry(ZipEntry(meta.xmlPath))
                    outZip.write(finalXml.toByteArray(Charsets.UTF_8))
                    outZip.closeEntry()
                }
            }
        }

        if (destFile.exists() && destFile.absolutePath != tempOut.absolutePath) {
            destFile.delete()
        }
        if (!tempOut.renameTo(destFile)) {
            tempOut.copyTo(destFile, overwrite = true)
            tempOut.delete()
        }
        return destFile
    }

    /** Creates a minimal, valid blank `.xlsx` workbook compatible with Excel, Sheets, and LibreOffice. */
    fun createBlankXlsx(dest: File): File {
        dest.parentFile?.mkdirs()
        val parts = linkedMapOf(
            "[Content_Types].xml" to """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<Types xmlns="http://schemas.openxmlformats.org/package/2006/content-types">
  <Default Extension="rels" ContentType="application/vnd.openxmlformats-package.relationships+xml"/>
  <Default Extension="xml" ContentType="application/xml"/>
  <Override PartName="/xl/workbook.xml" ContentType="application/vnd.openxmlformats-officedocument.spreadsheetml.sheet.main+xml"/>
  <Override PartName="/xl/worksheets/sheet1.xml" ContentType="application/vnd.openxmlformats-officedocument.spreadsheetml.worksheet+xml"/>
  <Override PartName="/xl/styles.xml" ContentType="application/vnd.openxmlformats-officedocument.spreadsheetml.styles+xml"/>
  <Override PartName="/xl/theme/theme1.xml" ContentType="application/vnd.openxmlformats-officedocument.theme+xml"/>
</Types>""",
            "_rels/.rels" to """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">
  <Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/officeDocument" Target="xl/workbook.xml"/>
</Relationships>""",
            "xl/workbook.xml" to """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<workbook xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main" xmlns:r="http://schemas.openxmlformats.org/officeDocument/2006/relationships">
  <sheets><sheet name="Sheet1" sheetId="1" r:id="rId1"/></sheets>
</workbook>""",
            "xl/_rels/workbook.xml.rels" to """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">
  <Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/worksheet" Target="worksheets/sheet1.xml"/>
  <Relationship Id="rId2" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/styles" Target="styles.xml"/>
  <Relationship Id="rId3" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/theme" Target="theme/theme1.xml"/>
</Relationships>""",
            "xl/theme/theme1.xml" to """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<a:theme xmlns:a="http://schemas.openxmlformats.org/drawingml/2006/main" name="Office Theme">
  <a:themeElements>
    <a:clrScheme name="Office">
      <a:dk1><a:sysClr val="windowText" lastClr="000000"/></a:dk1>
      <a:lt1><a:sysClr val="window" lastClr="FFFFFF"/></a:lt1>
      <a:dk2><a:srgbClr val="44546A"/></a:dk2>
      <a:lt2><a:srgbClr val="E7E6E6"/></a:lt2>
      <a:accent1><a:srgbClr val="4472C4"/></a:accent1>
      <a:accent2><a:srgbClr val="ED7D31"/></a:accent2>
      <a:accent3><a:srgbClr val="A5A5A5"/></a:accent3>
      <a:accent4><a:srgbClr val="FFC000"/></a:accent4>
      <a:accent5><a:srgbClr val="5B9BD5"/></a:accent5>
      <a:accent6><a:srgbClr val="70AD47"/></a:accent6>
      <a:hlink><a:srgbClr val="0563C1"/></a:hlink>
      <a:folHlink><a:srgbClr val="954F72"/></a:folHlink>
    </a:clrScheme>
  </a:themeElements>
</a:theme>""",
            "xl/styles.xml" to """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<styleSheet xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main">
  <fonts count="1"><font><sz val="11"/><name val="Calibri"/></font></fonts>
  <fills count="2"><fill><patternFill patternType="none"/></fill><fill><patternFill patternType="gray125"/></fill></fills>
  <borders count="1"><border><left/><right/><top/><bottom/><diagonal/></border></borders>
  <cellStyleXfs count="1"><xf numFmtId="0" fontId="0" fillId="0" borderId="0"/></cellStyleXfs>
  <cellXfs count="1"><xf numFmtId="0" fontId="0" fillId="0" borderId="0" xfId="0"/></cellXfs>
</styleSheet>""",
            "xl/worksheets/sheet1.xml" to """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<worksheet xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main">
  <sheetViews><sheetView tabSelected="1" workbookViewId="0"/></sheetViews>
  <sheetData/>
</worksheet>""",
        )

        ZipOutputStream(dest.outputStream().buffered()).use { out ->
            for ((name, xml) in parts) {
                out.putNextEntry(ZipEntry(name))
                out.write(xml.toByteArray(Charsets.UTF_8))
                out.closeEntry()
            }
        }
        return dest
    }

    private fun addSheetsToContentTypes(xml: String, sheets: List<SheetMeta>): String {
        val overrides = sheets.joinToString("") { meta ->
            """<Override PartName="/${meta.xmlPath}" ContentType="application/vnd.openxmlformats-officedocument.spreadsheetml.worksheet+xml"/>"""
        }
        return xml.replace("</Types>", "$overrides</Types>")
    }

    private fun addSheetsToWorkbookRels(xml: String, sheetsWithRids: List<Pair<SheetMeta, String>>): String {
        val rels = sheetsWithRids.joinToString("") { (meta, rId) ->
            val target = meta.xmlPath.removePrefix("xl/")
            """<Relationship Id="$rId" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/worksheet" Target="$target"/>"""
        }
        return xml.replace("</Relationships>", "$rels</Relationships>")
    }

    private fun addSheetsToWorkbookXml(xml: String, sheetsWithRids: List<Pair<SheetMeta, String>>): String {
        val tags = sheetsWithRids.joinToString("") { (meta, rId) ->
            """<sheet name="${xmlEscapeAttr(meta.name)}" sheetId="${meta.sheetId}" r:id="$rId"/>"""
        }
        return xml.replace("</sheets>", "$tags</sheets>")
    }

    private fun stripCalcChainContentType(xml: String): String =
        xml.replace(Regex("<Override[^>]*calcChain[^>]*/>\\s*"), "")

    private fun stripCalcChainRel(xml: String): String =
        xml.replace(Regex("<Relationship[^>]*calcChain[^>]*/>\\s*"), "")

    private fun ensureFullCalcOnLoad(xml: String): String {
        val calcPrRegex = Regex("<calcPr([^>]*)/?>")
        val match = calcPrRegex.find(xml)
        return if (match != null) {
            val attrs = match.groupValues[1]
            val patched = if (attrs.contains("fullCalcOnLoad=")) {
                attrs.replace(Regex("fullCalcOnLoad=\"[^\"]*\""), "fullCalcOnLoad=\"1\"")
            } else {
                "$attrs fullCalcOnLoad=\"1\""
            }
            xml.replaceRange(match.range, "<calcPr$patched/>")
        } else {
            xml.replace("</workbook>", "<calcPr fullCalcOnLoad=\"1\"/></workbook>")
        }
    }

    /**
     * Appends new `<numFmt>`, `<font>`, `<fill>`, `<border>`, and `<xf>` elements
     * to the end of `xl/styles.xml` without altering any existing indices.
     */
    private fun appendStylesXml(xml: String, newStyles: List<CellStyle>): String {
        var out = xml

        // Helper to count existing children inside a container tag and append new fragments.
        fun appendToSection(sectionTag: String, childTag: String, newFragments: List<String>): Pair<String, Int> {
            if (newFragments.isEmpty()) {
                val m = Regex("<$sectionTag\\b[^>]*\\bcount=\"(\\d+)\"").find(out)
                return out to (m?.groupValues?.get(1)?.toIntOrNull() ?: 0)
            }
            val selfCloseMatch = Regex("<$sectionTag\\b([^>]*)/>").find(out)
            if (selfCloseMatch != null) {
                out = out.replaceRange(
                    selfCloseMatch.range,
                    "<$sectionTag count=\"${newFragments.size}\">${newFragments.joinToString("")}</$sectionTag>",
                )
                return out to 0
            }
            val openMatch = Regex("<$sectionTag\\b([^>]*)>").find(out)
            if (openMatch != null) {
                val closeTag = "</$sectionTag>"
                val closeIdx = out.indexOf(closeTag, openMatch.range.last)
                if (closeIdx >= 0) {
                    val existingInner = out.substring(openMatch.range.last + 1, closeIdx)
                    val existingCount = Regex("<$childTag\\b").findAll(existingInner).count()
                    val newCount = existingCount + newFragments.size
                    val attrs = openMatch.groupValues[1]
                    val newAttrs = if (attrs.contains("count=")) {
                        attrs.replace(Regex("count=\"\\d+\""), "count=\"$newCount\"")
                    } else {
                        "$attrs count=\"$newCount\""
                    }
                    out = out.substring(0, openMatch.range.first) +
                        "<$sectionTag$newAttrs>" +
                        existingInner +
                        newFragments.joinToString("") +
                        out.substring(closeIdx)
                    return out to existingCount
                }
            }
            // Section missing (e.g. <numFmts>) — insert right after <styleSheet ...>
            val rootOpen = Regex("<styleSheet\\b[^>]*>").find(out) ?: return out to 0
            val block = "<$sectionTag count=\"${newFragments.size}\">${newFragments.joinToString("")}</$sectionTag>"
            out = out.substring(0, rootOpen.range.last + 1) + block + out.substring(rootOpen.range.last + 1)
            return out to 0
        }

        val fontXmls = ArrayList<String>()
        val fillXmls = ArrayList<String>()
        val borderXmls = ArrayList<String>()
        val numFmtXmls = ArrayList<String>()
        val existingNumFmtIds = Regex("numFmtId=\"(\\d+)\"").findAll(out).mapNotNull { it.groupValues[1].toIntOrNull() }.toMutableSet()
        var nextCustomFmtId = (existingNumFmtIds.filter { it >= 164 }.maxOrNull() ?: 163) + 1

        // Map each new style to its appended font/fill/border/numFmt offsets
        data class StyleRefs(val numFmtId: Int, val fontOff: Int, val fillOff: Int, val borderOff: Int, val s: CellStyle)
        val styleRefs = ArrayList<StyleRefs>(newStyles.size)

        for (s in newStyles) {
            val fmtId = if (s.numFmtId in 0..49) {
                s.numFmtId
            } else if (s.numFmtId in existingNumFmtIds) {
                s.numFmtId
            } else {
                val assigned = nextCustomFmtId++
                existingNumFmtIds.add(assigned)
                numFmtXmls.add("""<numFmt numFmtId="$assigned" formatCode="${xmlEscapeAttr(s.formatCode)}"/>""")
                assigned
            }

            val fontOff = fontXmls.size
            fontXmls.add(buildFontXml(s))
            val fillOff = if (s.fillColorArgb != null) {
                val off = fillXmls.size
                fillXmls.add("""<fill><patternFill patternType="solid"><fgColor rgb="${toHexArgb(s.fillColorArgb)}"/></patternFill></fill>""")
                off
            } else -1
            val borderOff = if (s.borders.left.isVisible || s.borders.right.isVisible || s.borders.top.isVisible || s.borders.bottom.isVisible) {
                val off = borderXmls.size
                borderXmls.add(buildBorderXml(s.borders))
                off
            } else -1
            styleRefs.add(StyleRefs(fmtId, fontOff, fillOff, borderOff, s))
        }

        if (numFmtXmls.isNotEmpty()) {
            val (updated, _) = appendToSection("numFmts", "numFmt", numFmtXmls)
            out = updated
        }
        val (outFonts, fontBase) = appendToSection("fonts", "font", fontXmls)
        out = outFonts
        val (outFills, fillBase) = appendToSection("fills", "fill", fillXmls)
        out = outFills
        val (outBorders, borderBase) = appendToSection("borders", "border", borderXmls)
        out = outBorders

        val xfXmls = styleRefs.map { ref ->
            val fId = fontBase + ref.fontOff
            val flId = if (ref.fillOff >= 0) fillBase + ref.fillOff else 0
            val bId = if (ref.borderOff >= 0) borderBase + ref.borderOff else 0
            val h = when (ref.s.hAlign) {
                XlsxHAlign.LEFT -> "left"
                XlsxHAlign.CENTER -> "center"
                XlsxHAlign.RIGHT -> "right"
                XlsxHAlign.FILL -> "fill"
                XlsxHAlign.JUSTIFY -> "justify"
                XlsxHAlign.CENTER_CONTINUOUS -> "centerContinuous"
                XlsxHAlign.DISTRIBUTED -> "distributed"
                XlsxHAlign.GENERAL -> null
            }
            val v = when (ref.s.vAlign) {
                XlsxVAlign.TOP -> "top"
                XlsxVAlign.CENTER -> "center"
                XlsxVAlign.JUSTIFY -> "justify"
                XlsxVAlign.DISTRIBUTED -> "distributed"
                XlsxVAlign.BOTTOM -> null
            }
            val alignAttrs = buildString {
                if (h != null) append(""" horizontal="$h"""")
                if (v != null) append(""" vertical="$v"""")
                if (ref.s.wrapText) append(""" wrapText="1"""")
                if (ref.s.indent > 0) append(""" indent="${ref.s.indent}"""")
                if (ref.s.rotation != 0) append(""" textRotation="${ref.s.rotation}"""")
            }
            val alignElem = if (alignAttrs.isNotEmpty()) "<alignment$alignAttrs/>" else ""
            """<xf numFmtId="${ref.numFmtId}" fontId="$fId" fillId="$flId" borderId="$bId" xfId="0" applyNumberFormat="1" applyFont="1" applyFill="${if (flId > 0) 1 else 0}" applyBorder="${if (bId > 0) 1 else 0}" applyAlignment="${if (alignElem.isNotEmpty()) 1 else 0}">$alignElem</xf>"""
        }

        val (outXfs, _) = appendToSection("cellXfs", "xf", xfXmls)
        return outXfs
    }

    private fun buildFontXml(s: CellStyle): String = buildString {
        append("<font>")
        if (s.bold) append("<b/>")
        if (s.italic) append("<i/>")
        if (s.underline) append("<u/>")
        if (s.strike) append("<strike/>")
        append("""<sz val="${formatFloatTrim(s.fontSizePt)}"/>""")
        if (s.hasExplicitFontColor) append("""<color rgb="${toHexArgb(s.fontColorArgb)}"/>""")
        append("""<name val="${xmlEscapeAttr(s.fontName)}"/>""")
        append("</font>")
    }

    private fun buildBorderXml(b: XlsxBorders): String {
        fun sideXml(tag: String, side: XlsxBorderSide): String =
            if (!side.isVisible) "<$tag/>"
            else {
                val styleName = when (side.style) {
                    XlsxBorderStyle.HAIR -> "hair"
                    XlsxBorderStyle.DOTTED -> "dotted"
                    XlsxBorderStyle.DASH_DOT_DOT -> "dashDotDot"
                    XlsxBorderStyle.DASH_DOT -> "dashDot"
                    XlsxBorderStyle.DASHED -> "dashed"
                    XlsxBorderStyle.THIN -> "thin"
                    XlsxBorderStyle.MEDIUM_DASH_DOT_DOT -> "mediumDashDotDot"
                    XlsxBorderStyle.SLANT_DASH_DOT -> "slantDashDot"
                    XlsxBorderStyle.MEDIUM_DASH_DOT -> "mediumDashDot"
                    XlsxBorderStyle.MEDIUM_DASHED -> "mediumDashed"
                    XlsxBorderStyle.MEDIUM -> "medium"
                    XlsxBorderStyle.THICK -> "thick"
                    XlsxBorderStyle.DOUBLE -> "double"
                    XlsxBorderStyle.NONE -> "none"
                }
                """<$tag style="$styleName"><color rgb="${toHexArgb(side.colorArgb)}"/></$tag>"""
            }
        return "<border>${sideXml("left", b.left)}${sideXml("right", b.right)}${sideXml("top", b.top)}${sideXml("bottom", b.bottom)}<diagonal/></border>"
    }

    /**
     * Splices only changed `<row>` ranges inside `<sheetData>...</sheetData>`
     * and optionally updates `<pane>`, `<mergeCells>`, and `<cols>`.
     */
    internal fun patchWorksheetXml(xml: String, ov: SheetEditOverlay): String {
        var out = xml

        // 1. Splice dirty rows inside <sheetData>...</sheetData>
        if (ov.dirtyRows.isNotEmpty() || ov.rowHeightOverrides.isNotEmpty()) {
            val allTouchedRows = TreeMap<Int, Map<Int, CellSnapshot>>()
            for (r in ov.dirtyRows) {
                allTouchedRows[r] = ov.rowOverrides[r] ?: emptyMap()
            }
            for (r in ov.rowHeightOverrides.keys) {
                allTouchedRows.putIfAbsent(r, emptyMap())
            }
            out = spliceSheetDataRows(out, allTouchedRows, ov.rowHeightOverrides)
        }

        // 2. Update frozen panes if modified
        if (ov.frozenRowsOverride != null || ov.frozenColsOverride != null) {
            out = patchFrozenPane(out, ov.frozenRowsOverride ?: 0, ov.frozenColsOverride ?: 0)
        }

        // 3. Update <mergeCells> if modified
        ov.mergesOverride?.let { merges ->
            out = patchMergeCells(out, merges)
        }

        // 4. Patch column widths if resized
        if (ov.colWidthOverrides.isNotEmpty()) {
            out = patchColWidths(out, ov.colWidthOverrides)
        }

        return out
    }

    private fun spliceSheetDataRows(
        xml: String,
        touchedRows: TreeMap<Int, Map<Int, CellSnapshot>>,
        rowHeights: Map<Int, Float>,
    ): String {
        val selfClosingMatch = Regex("<sheetData\\s*/>").find(xml)
        if (selfClosingMatch != null) {
            val newRows = touchedRows.entries.joinToString("") { (r, cells) ->
                buildRowXml(r, existingOpenAttrs = null, existingCells = emptyMap(), overrides = cells, heightOverride = rowHeights[r])
            }
            return xml.replaceRange(selfClosingMatch.range, "<sheetData>$newRows</sheetData>")
        }

        val openIdx = xml.indexOf("<sheetData")
        if (openIdx < 0) return xml
        val openEnd = xml.indexOf('>', openIdx)
        val closeIdx = xml.indexOf("</sheetData>", openEnd)
        if (openEnd < 0 || closeIdx < 0) return xml

        val inner = xml.substring(openEnd + 1, closeIdx)
        val pending = TreeMap(touchedRows)
        val sb = StringBuilder(inner.length + pending.size * 128)

        val rowRegex = Regex("<row\\b([^>]*?)(?:/>|>(.*?)</row>)", RegexOption.DOT_MATCHES_ALL)
        var cursor = 0
        for (m in rowRegex.findAll(inner)) {
            sb.append(inner, cursor, m.range.first)
            val attrs = m.groupValues[1]
            val body = m.groupValues[2]
            val rNum = Regex("\\br=\"(\\d+)\"").find(attrs)?.groupValues?.get(1)?.toIntOrNull()?.minus(1)

            // Emit any brand-new rows that sort strictly BEFORE this existing row
            if (rNum != null) {
                while (pending.isNotEmpty() && pending.firstKey() < rNum) {
                    val newR = pending.firstKey()
                    val ovCells = pending.remove(newR)!!
                    sb.append(buildRowXml(newR, null, emptyMap(), ovCells, rowHeights[newR]))
                }
            }

            if (rNum != null && pending.containsKey(rNum)) {
                val ovCells = pending.remove(rNum)!!
                val existingCells = extractCellsByCol(body)
                sb.append(buildRowXml(rNum, attrs, existingCells, ovCells, rowHeights[rNum]))
            } else {
                sb.append(m.value)
            }
            cursor = m.range.last + 1
        }
        sb.append(inner, cursor, inner.length)

        // Emit remaining new rows strictly at the end
        for ((newR, ovCells) in pending) {
            sb.append(buildRowXml(newR, null, emptyMap(), ovCells, rowHeights[newR]))
        }

        return xml.substring(0, openEnd + 1) + sb.toString() + xml.substring(closeIdx)
    }

    private fun extractCellsByCol(rowBody: String): Map<Int, String> {
        if (rowBody.isEmpty()) return emptyMap()
        val map = TreeMap<Int, String>()
        val cellRegex = Regex("<c\\b([^>]*?)(?:/>|>(.*?)</c>)", RegexOption.DOT_MATCHES_ALL)
        for (m in cellRegex.findAll(rowBody)) {
            val rAttr = Regex("\\br=\"([A-Za-z]+\\d+)\"").find(m.groupValues[1])?.groupValues?.get(1) ?: continue
            val ref = CellRef.parse(rAttr) ?: continue
            map[ref.col] = m.value
        }
        return map
    }

    private fun buildRowXml(
        rowIndex: Int,
        existingOpenAttrs: String?,
        existingCells: Map<Int, String>,
        overrides: Map<Int, CellSnapshot>,
        heightOverride: Float?,
    ): String {
        val mergedCols = TreeMap<Int, String>()
        mergedCols.putAll(existingCells)
        for ((col, snap) in overrides) {
            if (snap.type == XlsxCellType.EMPTY && snap.formula == null && snap.styleIndex == 0) {
                mergedCols.remove(col)
            } else {
                mergedCols[col] = serializeCell(snap)
            }
        }

        var attrs = existingOpenAttrs ?: """ r="${rowIndex + 1}""""
        if (heightOverride != null) {
            val htStr = formatFloatTrim(heightOverride)
            attrs = if (attrs.contains(Regex("\\bht=\""))) {
                attrs.replace(Regex("\\bht=\"[^\"]*\""), """ht="$htStr"""")
            } else {
                """$attrs ht="$htStr""""
            }
            if (!attrs.contains("customHeight=")) {
                attrs = """$attrs customHeight="1""""
            }
        }
        if (mergedCols.isEmpty()) return "<row$attrs/>"
        return "<row$attrs>${mergedCols.values.joinToString("")}</row>"
    }

    private fun serializeCell(snap: CellSnapshot): String {
        val ref = CellRef(snap.row, snap.col).toA1()
        val sAttr = if (snap.styleIndex > 0) """ s="${snap.styleIndex}"""" else ""
        val formulaXml = snap.formula?.let { "<f>${xmlEscapeText(it)}</f>" } ?: ""

        return when (snap.type) {
            XlsxCellType.EMPTY -> {
                if (formulaXml.isNotEmpty()) """<c r="$ref"$sAttr>$formulaXml</c>"""
                else """<c r="$ref"$sAttr/>"""
            }
            XlsxCellType.NUMBER -> {
                val numStr = NumberFormat.formatGeneral(snap.numberValue)
                """<c r="$ref"$sAttr>$formulaXml<v>$numStr</v></c>"""
            }
            XlsxCellType.BOOLEAN -> {
                val bStr = if (snap.numberValue != 0.0) "1" else "0"
                """<c r="$ref"$sAttr t="b">$formulaXml<v>$bStr</v></c>"""
            }
            XlsxCellType.ERROR -> {
                val err = xmlEscapeText(snap.textValue ?: "#ERROR!")
                """<c r="$ref"$sAttr t="e">$formulaXml<v>$err</v></c>"""
            }
            XlsxCellType.SHARED_STRING, XlsxCellType.LOCAL_STRING -> {
                val txt = xmlEscapeText(snap.textValue.orEmpty())
                if (formulaXml.isNotEmpty()) {
                    """<c r="$ref"$sAttr t="str">$formulaXml<v>$txt</v></c>"""
                } else {
                    """<c r="$ref"$sAttr t="inlineStr"><is><t xml:space="preserve">$txt</t></is></c>"""
                }
            }
            else -> """<c r="$ref"$sAttr/>"""
        }
    }

    private fun patchFrozenPane(xml: String, frozenRows: Int, frozenCols: Int): String {
        val paneXml = if (frozenRows <= 0 && frozenCols <= 0) {
            ""
        } else {
            val topLeft = CellRef(frozenRows, frozenCols).toA1()
            val xAttr = if (frozenCols > 0) """ xSplit="$frozenCols"""" else ""
            val yAttr = if (frozenRows > 0) """ ySplit="$frozenRows"""" else ""
            val active = when {
                frozenRows > 0 && frozenCols > 0 -> "bottomRight"
                frozenRows > 0 -> "bottomLeft"
                else -> "topRight"
            }
            """<pane$xAttr$yAttr topLeftCell="$topLeft" activePane="$active" state="frozen"/>"""
        }

        val cleaned = xml.replace(Regex("<pane\\b[^>]*/>\\s*"), "")
        if (paneXml.isEmpty()) return cleaned

        val svOpen = Regex("<sheetView\\b([^>]*)(/>|>)").find(cleaned)
        return if (svOpen != null) {
            if (svOpen.groupValues[2] == "/>") {
                cleaned.replaceRange(svOpen.range, "<sheetView${svOpen.groupValues[1]}>$paneXml</sheetView>")
            } else {
                cleaned.substring(0, svOpen.range.last + 1) + paneXml + cleaned.substring(svOpen.range.last + 1)
            }
        } else {
            val block = "<sheetViews><sheetView workbookViewId=\"0\">$paneXml</sheetView></sheetViews>"
            // OOXML order: sheetPr -> dimension -> sheetViews -> sheetFormatPr -> cols -> sheetData
            val anchor = Regex("(<dimension\\b[^>]*/>|<sheetPr\\b[^>]*?(?:/>|>.*?</sheetPr>))", RegexOption.DOT_MATCHES_ALL)
                .findAll(cleaned)
                .lastOrNull()
            if (anchor != null) {
                cleaned.substring(0, anchor.range.last + 1) + block + cleaned.substring(anchor.range.last + 1)
            } else {
                val rootOpen = Regex("<worksheet\\b[^>]*>").find(cleaned)
                if (rootOpen != null) {
                    cleaned.substring(0, rootOpen.range.last + 1) + block + cleaned.substring(rootOpen.range.last + 1)
                } else {
                    cleaned.replace("<sheetData", "$block<sheetData")
                }
            }
        }
    }

    private fun patchMergeCells(xml: String, merges: List<CellRange>): String {
        val cleaned = xml.replace(Regex("<mergeCells\\b[^>]*>.*?</mergeCells>\\s*", RegexOption.DOT_MATCHES_ALL), "")
            .replace(Regex("<mergeCells\\s*/>\\s*"), "")
        if (merges.isEmpty()) return cleaned
        val block = buildString {
            append("""<mergeCells count="${merges.size}">""")
            for (m in merges) {
                append("""<mergeCell ref="${m.toA1()}"/>""")
            }
            append("</mergeCells>")
        }
        val sdClose = cleaned.indexOf("</sheetData>")
        return if (sdClose >= 0) {
            cleaned.substring(0, sdClose + "</sheetData>".length) + block + cleaned.substring(sdClose + "</sheetData>".length)
        } else {
            cleaned.replace("</worksheet>", "$block</worksheet>")
        }
    }

    private fun patchColWidths(xml: String, overrides: Map<Int, Float>): String {
        val existingCols = TreeMap<Int, String>()
        val colsRegex = Regex("<cols\\b[^>]*>(.*?)</cols>", RegexOption.DOT_MATCHES_ALL)
        val match = colsRegex.find(xml)
        if (match != null) {
            val colTag = Regex("<col\\b[^>]*/>")
            for (cm in colTag.findAll(match.groupValues[1])) {
                val minC = (Regex("\\bmin=\"(\\d+)\"").find(cm.value)?.groupValues?.get(1)?.toIntOrNull() ?: continue) - 1
                val maxC = (Regex("\\bmax=\"(\\d+)\"").find(cm.value)?.groupValues?.get(1)?.toIntOrNull() ?: (minC + 1)) - 1
                if (minC == maxC) {
                    existingCols[minC] = cm.value
                } else {
                    // Split range only if an override falls inside it
                    val overlaps = overrides.keys.any { it in minC..maxC }
                    if (!overlaps) {
                        existingCols[minC] = cm.value
                    } else {
                        val splitLimit = maxC.coerceAtMost(minC + 128)
                        for (c in minC..splitLimit) {
                            existingCols[c] = cm.value
                                .replace(Regex("\\bmin=\"\\d+\""), """min="${c + 1}"""")
                                .replace(Regex("\\bmax=\"\\d+\""), """max="${c + 1}"""")
                        }
                        if (maxC > splitLimit) {
                            existingCols[splitLimit + 1] = cm.value
                                .replace(Regex("\\bmin=\"\\d+\""), """min="${splitLimit + 2}"""")
                                .replace(Regex("\\bmax=\"\\d+\""), """max="${maxC + 1}"""")
                        }
                    }
                }
            }
        }
        for ((col, width) in overrides) {
            val wStr = formatFloatTrim(width)
            existingCols[col] = """<col min="${col + 1}" max="${col + 1}" width="$wStr" customWidth="1"/>"""
        }
        val block = "<cols>${existingCols.values.joinToString("")}</cols>"
        return if (match != null) {
            xml.replaceRange(match.range, block)
        } else {
            xml.replace("<sheetData", "$block<sheetData")
        }
    }

    private fun toHexArgb(argb: Int): String = String.format("%08X", argb)
    private fun formatFloatTrim(v: Float): String {
        val s = String.format(java.util.Locale.US, "%.2f", v)
        return s.trimEnd('0').trimEnd('.')
    }

    private fun xmlEscapeText(raw: String): String =
        raw.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")

    private fun xmlEscapeAttr(raw: String): String =
        xmlEscapeText(raw).replace("\"", "&quot;")
}
