package com.bhuvan.dox.ui.reader

import android.content.Context
import android.net.Uri
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.w3c.dom.Document
import org.w3c.dom.Element
import org.w3c.dom.Node
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.util.Locale
import java.util.concurrent.atomic.AtomicLong
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream
import javax.xml.parsers.DocumentBuilderFactory
import javax.xml.transform.OutputKeys
import javax.xml.transform.TransformerFactory
import javax.xml.transform.dom.DOMSource
import javax.xml.transform.stream.StreamResult

private const val W_NS = "http://schemas.openxmlformats.org/wordprocessingml/2006/main"
private const val R_NS = "http://schemas.openxmlformats.org/officeDocument/2006/relationships"
private const val PKG_REL_NS = "http://schemas.openxmlformats.org/package/2006/relationships"
private const val CT_NS = "http://schemas.openxmlformats.org/package/2006/content-types"
private const val WP_NS = "http://schemas.openxmlformats.org/drawingml/2006/wordprocessingDrawing"
private const val A_NS = "http://schemas.openxmlformats.org/drawingml/2006/main"
private const val PIC_NS = "http://schemas.openxmlformats.org/drawingml/2006/picture"
private const val REL_HYPERLINK =
    "http://schemas.openxmlformats.org/officeDocument/2006/relationships/hyperlink"
private const val REL_IMAGE =
    "http://schemas.openxmlformats.org/officeDocument/2006/relationships/image"
private const val REL_STYLES =
    "http://schemas.openxmlformats.org/officeDocument/2006/relationships/styles"
private const val REL_NUMBERING =
    "http://schemas.openxmlformats.org/officeDocument/2006/relationships/numbering"
private const val REL_OFFICE_DOC =
    "http://schemas.openxmlformats.org/officeDocument/2006/relationships/officeDocument"

/**
 * Pure Android-native OOXML `.docx` parser and writer built on `java.util.zip` and DOM XML.
 * Preserves existing ZIP entries (themes, settings, headers/footers) when editing existing docs
 * and emits valid Microsoft Word / Google Docs / LibreOffice archives from empty 0-byte files.
 */
class DocxDocumentEngine(private val appContext: Context? = null) {

    private val idCounter = AtomicLong(1L)
    private val archiveEntries = LinkedHashMap<String, ByteArray>()

    fun nextId(): Long = idCounter.getAndIncrement()

    suspend fun open(uri: Uri): Result<DocxDocument> = withContext(Dispatchers.IO) {
        val ctx = appContext ?: return@withContext Result.failure(IllegalStateException("Missing context"))
        runCatching {
            val bytes = ctx.contentResolver.openInputStream(uri)?.use { it.readBytes() }
                ?: error("Unable to open Word file.")
            parseBytes(bytes).getOrThrow()
        }
    }

    suspend fun saveToUri(uri: Uri, document: DocxDocument): Result<Unit> = withContext(Dispatchers.IO) {
        val ctx = appContext ?: return@withContext Result.failure(IllegalStateException("Missing context"))
        runCatching {
            val bytes = serializeToBytes(document)
            val resolver = ctx.contentResolver
            val out = try {
                resolver.openOutputStream(uri, "wt")
                    ?: resolver.openOutputStream(uri, "w")
                    ?: error("Storage provider refused write access.")
            } catch (_: IllegalArgumentException) {
                resolver.openOutputStream(uri, "w")
                    ?: error("Storage provider refused write access.")
            }
            out.use {
                it.write(bytes)
                it.flush()
            }
        }
    }

    fun parseBytes(bytes: ByteArray): Result<DocxDocument> = runCatching {
        archiveEntries.clear()
        idCounter.set(1L)

        if (bytes.isEmpty()) {
            return@runCatching DocxDocument.empty(::nextId)
        }

        // Check ZIP magic header ("PK") to diagnose legacy binary .doc or encrypted docs cleanly
        if (bytes.size < 4 || bytes[0] != 0x50.toByte() || bytes[1] != 0x4B.toByte()) {
            error("Legacy binary .doc or encrypted Word files aren't supported. Use a .docx file.")
        }

        ZipInputStream(ByteArrayInputStream(bytes)).use { zis ->
            var entry = zis.nextEntry
            while (entry != null) {
                if (!entry.isDirectory) {
                    val normalizedName = entry.name.trimStart('/')
                    archiveEntries[normalizedName] = zis.readBytes()
                }
                entry = zis.nextEntry
            }
        }

        val documentXmlBytes = archiveEntries["word/document.xml"]
            ?: error("Invalid .docx archive (missing word/document.xml).")

        val rels = parseRelationships(archiveEntries["word/_rels/document.xml.rels"])
        val numberingMap = parseNumberingTypes(archiveEntries["word/numbering.xml"])
        val styleNames = parseStyleAliases(archiveEntries["word/styles.xml"])

        val xmlDoc = parseXml(documentXmlBytes)
        val body = xmlDoc.getElementsByTagNameNS("*", "body").item(0) as? Element
            ?: error("Malformed word/document.xml (missing body).")

        val blocks = mutableListOf<DocxBlock>()
        val pendingParagraphs = mutableListOf<DocParagraph>()

        fun flushParagraphs() {
            if (pendingParagraphs.isNotEmpty()) {
                blocks += DocxBlock.TextSection(
                    id = nextId(),
                    paragraphs = pendingParagraphs.toList(),
                )
                pendingParagraphs.clear()
            }
        }

        var child = body.firstChild
        while (child != null) {
            if (child.nodeType == Node.ELEMENT_NODE) {
                val el = child as Element
                when (el.localName) {
                    "p" -> parseParagraphElement(
                        pEl = el,
                        rels = rels,
                        numberingMap = numberingMap,
                        styleNames = styleNames,
                        onParagraph = { pendingParagraphs += it },
                        onBlock = { block ->
                            flushParagraphs()
                            blocks += block
                        },
                    )
                    "tbl" -> {
                        flushParagraphs()
                        blocks += parseTableElement(el)
                    }
                    "sdt" -> {
                        // Structured document tag (common in TOC / modern Word blocks) -> flatten inner body
                        val sdtContent = findFirstChild(el, "sdtContent")
                        if (sdtContent != null) {
                            var sChild = sdtContent.firstChild
                            while (sChild != null) {
                                if (sChild.nodeType == Node.ELEMENT_NODE) {
                                    val sEl = sChild as Element
                                    when (sEl.localName) {
                                        "p" -> parseParagraphElement(
                                            pEl = sEl,
                                            rels = rels,
                                            numberingMap = numberingMap,
                                            styleNames = styleNames,
                                            onParagraph = { pendingParagraphs += it },
                                            onBlock = { blk ->
                                                flushParagraphs()
                                                blocks += blk
                                            },
                                        )
                                        "tbl" -> {
                                            flushParagraphs()
                                            blocks += parseTableElement(sEl)
                                        }
                                    }
                                }
                                sChild = sChild.nextSibling
                            }
                        }
                    }
                }
            }
            child = child.nextSibling
        }
        flushParagraphs()

        if (blocks.isEmpty()) {
            DocxDocument.empty(::nextId)
        } else {
            DocxDocument(blocks)
        }
    }

    fun serializeToBytes(document: DocxDocument): ByteArray {
        val outEntries = LinkedHashMap<String, ByteArray>(archiveEntries)

        // Collect all embedded images and hyperlinks across the document
        val mediaAssets = LinkedHashMap<String, DocImageAsset>()
        val hyperlinks = LinkedHashMap<String, String>() // url -> rId
        val imageRelIds = LinkedHashMap<String, String>() // mediaPath -> rId
        var nextRelCounter = 1
        fun allocRelId(): String = "rId${nextRelCounter++}"

        // Preserve any non-image/non-hyperlink relationships (styles, numbering, theme, fontTable...)
        val preservedRels = parseRelationships(outEntries["word/_rels/document.xml.rels"]).values
            .filter {
                it.type != REL_HYPERLINK &&
                    it.type != REL_IMAGE &&
                    it.type != REL_STYLES &&
                    it.type != REL_NUMBERING
            }

        val usedRelIds = preservedRels.map { it.id }.toMutableSet()
        fun uniqueRelId(): String {
            var candidate: String
            do {
                candidate = allocRelId()
            } while (!usedRelIds.add(candidate))
            return candidate
        }

        val stylesRelId = uniqueRelId()
        val numberingRelId = uniqueRelId()

        for (block in document.blocks) {
            when (block) {
                is DocxBlock.ImageBlock -> {
                    val asset = block.asset
                    val cleanPath = if (asset.mediaPath.startsWith("word/")) {
                        asset.mediaPath
                    } else {
                        "word/${asset.mediaPath.trimStart('/')}"
                    }
                    mediaAssets[cleanPath] = asset.copy(mediaPath = cleanPath)
                    if (!imageRelIds.containsKey(cleanPath)) {
                        imageRelIds[cleanPath] = uniqueRelId()
                    }
                }
                is DocxBlock.TextSection -> {
                    for (p in block.paragraphs) {
                        for (s in p.spans) {
                            val url = s.format.linkUrl
                            if (!url.isNullOrBlank() && !hyperlinks.containsKey(url)) {
                                hyperlinks[url] = uniqueRelId()
                            }
                        }
                    }
                }
                else -> Unit
            }
        }

        // Remove stale unreferenced word/media/* entries while keeping current assets
        outEntries.keys.removeAll { it.startsWith("word/media/") && !mediaAssets.containsKey(it) }
        mediaAssets.forEach { (path, asset) ->
            outEntries[path] = asset.bytes
        }

        outEntries["_rels/.rels"] = outEntries["_rels/.rels"] ?: defaultPackageRelsXml()
        outEntries["word/styles.xml"] = mergeOrCreateStylesXml(outEntries["word/styles.xml"])
        outEntries["word/numbering.xml"] = defaultNumberingXml()
        outEntries["word/_rels/document.xml.rels"] = buildDocumentRelsXml(
            preserved = preservedRels,
            stylesRelId = stylesRelId,
            numberingRelId = numberingRelId,
            hyperlinks = hyperlinks,
            imageRelIds = imageRelIds,
        )
        outEntries["word/document.xml"] = buildDocumentXml(
            document = document,
            hyperlinks = hyperlinks,
            imageRelIds = imageRelIds,
            existingDocumentXml = outEntries["word/document.xml"],
        )
        outEntries["[Content_Types].xml"] = buildContentTypesXml(
            outEntries["[Content_Types].xml"],
            mediaAssets.values,
        )

        val baos = ByteArrayOutputStream()
        ZipOutputStream(baos).use { zos ->
            for ((name, data) in outEntries) {
                zos.putNextEntry(ZipEntry(name))
                zos.write(data)
                zos.closeEntry()
            }
        }
        return baos.toByteArray()
    }

    // -------------------------------------------------------------------------
    // Parsing helpers
    // -------------------------------------------------------------------------

    private data class OoxmlRel(
        val id: String,
        val type: String,
        val target: String,
        val isExternal: Boolean,
    )

    private fun parseRelationships(bytes: ByteArray?): Map<String, OoxmlRel> {
        if (bytes == null) return emptyMap()
        val map = LinkedHashMap<String, OoxmlRel>()
        runCatching {
            val doc = parseXml(bytes)
            val nodes = doc.getElementsByTagNameNS("*", "Relationship")
            for (i in 0 until nodes.length) {
                val el = nodes.item(i) as? Element ?: continue
                val id = el.getAttribute("Id")
                val type = el.getAttribute("Type")
                val target = el.getAttribute("Target")
                val mode = el.getAttribute("TargetMode")
                if (id.isNotBlank()) {
                    map[id] = OoxmlRel(
                        id = id,
                        type = type,
                        target = target,
                        isExternal = mode.equals("External", ignoreCase = true),
                    )
                }
            }
        }
        return map
    }

    private fun parseNumberingTypes(bytes: ByteArray?): Map<String, DocListType> {
        if (bytes == null) return emptyMap()
        val numIdToType = HashMap<String, DocListType>()
        runCatching {
            val doc = parseXml(bytes)
            val abstractFormats = HashMap<String, DocListType>()
            val absNodes = doc.getElementsByTagNameNS("*", "abstractNum")
            for (i in 0 until absNodes.length) {
                val absEl = absNodes.item(i) as? Element ?: continue
                val absId = absEl.getAttributeNS(W_NS, "abstractNumId").ifBlank { absEl.getAttribute("w:abstractNumId") }
                val lvlEl = findFirstDescendant(absEl, "lvl")
                val fmtEl = lvlEl?.let { findFirstChild(it, "numFmt") }
                val fmtVal = fmtEl?.let { getWordAttr(it, "val") }?.lowercase()
                val type = if (fmtVal == "bullet") DocListType.BULLET else DocListType.NUMBER
                if (absId.isNotBlank()) abstractFormats[absId] = type
            }

            val numNodes = doc.getElementsByTagNameNS("*", "num")
            for (i in 0 until numNodes.length) {
                val numEl = numNodes.item(i) as? Element ?: continue
                val numId = numEl.getAttributeNS(W_NS, "numId").ifBlank { numEl.getAttribute("w:numId") }
                val absRef = findFirstChild(numEl, "abstractNumId")?.let { getWordAttr(it, "val") }
                if (numId.isNotBlank() && absRef != null) {
                    numIdToType[numId] = abstractFormats[absRef] ?: DocListType.BULLET
                }
            }
        }
        return numIdToType
    }

    private fun parseStyleAliases(bytes: ByteArray?): Map<String, String> {
        if (bytes == null) return emptyMap()
        val aliases = HashMap<String, String>()
        runCatching {
            val doc = parseXml(bytes)
            val styleNodes = doc.getElementsByTagNameNS("*", "style")
            for (i in 0 until styleNodes.length) {
                val st = styleNodes.item(i) as? Element ?: continue
                val styleId = getWordAttr(st, "styleId")
                val name = findFirstChild(st, "name")?.let { getWordAttr(it, "val") }
                if (!styleId.isNullOrBlank() && !name.isNullOrBlank()) {
                    aliases[styleId] = name
                }
            }
        }
        return aliases
    }

    private fun parseParagraphElement(
        pEl: Element,
        rels: Map<String, OoxmlRel>,
        numberingMap: Map<String, DocListType>,
        styleNames: Map<String, String>,
        onParagraph: (DocParagraph) -> Unit,
        onBlock: (DocxBlock) -> Unit,
    ) {
        val pPr = findFirstChild(pEl, "pPr")
        val rawStyleId = pPr?.let { findFirstChild(it, "pStyle") }?.let { getWordAttr(it, "val") }
        val resolvedStyle = DocParagraphStyle.fromWordStyleId(
            styleNames[rawStyleId] ?: rawStyleId,
        )
        val align = DocTextAlign.fromWordVal(
            pPr?.let { findFirstChild(it, "jc") }?.let { getWordAttr(it, "val") },
        )

        var listType = DocListType.NONE
        var indentLevel = 0
        val numPr = pPr?.let { findFirstChild(it, "numPr") }
        if (numPr != null) {
            val numId = findFirstChild(numPr, "numId")?.let { getWordAttr(it, "val") }
            val ilvl = findFirstChild(numPr, "ilvl")?.let { getWordAttr(it, "val") }?.toIntOrNull() ?: 0
            if (!numId.isNullOrBlank() && numId != "0") {
                listType = numberingMap[numId] ?: DocListType.BULLET
                indentLevel = ilvl.coerceIn(0, 6)
            }
        }
        if (listType == DocListType.NONE) {
            val leftTwips = pPr?.let { findFirstChild(it, "ind") }
                ?.let { getWordAttr(it, "left") }
                ?.toIntOrNull() ?: 0
            if (leftTwips > 300) {
                indentLevel = (leftTwips / 720).coerceIn(0, 6)
            }
        }

        val lineSpacing = pPr?.let { findFirstChild(it, "spacing") }
            ?.let { getWordAttr(it, "line") }
            ?.toIntOrNull()
            ?.let { (it / 240f).coerceIn(1.0f, 2.5f) } ?: 1.15f

        val hasBottomRule = pPr?.let { findFirstChild(it, "pBdr") }
            ?.let { findFirstChild(it, "bottom") } != null

        val sb = StringBuilder()
        val spans = mutableListOf<DocTextSpan>()
        var sawBlockElement = false

        fun flushRunParagraphIfNonEmpty() {
            if (sb.isNotEmpty()) {
                val p = buildParsedParagraph(
                    rawText = sb.toString(),
                    rawSpans = spans,
                    style = resolvedStyle,
                    align = align,
                    listType = listType,
                    indentLevel = indentLevel,
                    lineSpacing = lineSpacing,
                )
                onParagraph(p)
                sb.clear()
                spans.clear()
            }
        }

        fun consumeRun(rEl: Element, linkUrl: String?) {
            val rPr = findFirstChild(rEl, "rPr")
            val format = parseRunFormatting(rPr, linkUrl)

            var rChild = rEl.firstChild
            while (rChild != null) {
                if (rChild.nodeType == Node.ELEMENT_NODE) {
                    val item = rChild as Element
                    when (item.localName) {
                        "t", "delText" -> {
                            val txt = item.textContent ?: ""
                            if (txt.isNotEmpty()) {
                                val start = sb.length
                                sb.append(txt)
                                val end = sb.length
                                if (!format.isDefault()) {
                                    spans += DocTextSpan(start, end, format)
                                }
                            }
                        }
                        "tab" -> {
                            val start = sb.length
                            sb.append("    ")
                            if (!format.isDefault()) {
                                spans += DocTextSpan(start, sb.length, format)
                            }
                        }
                        "br" -> {
                            val brType = getWordAttr(item, "type")
                            if (brType.equals("page", ignoreCase = true)) {
                                flushRunParagraphIfNonEmpty()
                                onBlock(DocxBlock.PageBreak(id = nextId()))
                                sawBlockElement = true
                            } else {
                                // Soft line break inside paragraph -> split cleanly into next paragraph
                                flushRunParagraphIfNonEmpty()
                            }
                        }
                        "drawing", "pict" -> {
                            val imageBlock = extractImageBlock(item, rels)
                            if (imageBlock != null) {
                                flushRunParagraphIfNonEmpty()
                                onBlock(imageBlock)
                                sawBlockElement = true
                            }
                        }
                    }
                }
                rChild = rChild.nextSibling
            }
        }

        var child = pEl.firstChild
        while (child != null) {
            if (child.nodeType == Node.ELEMENT_NODE) {
                val el = child as Element
                when (el.localName) {
                    "r" -> consumeRun(el, linkUrl = null)
                    "hyperlink" -> {
                        val rId = el.getAttributeNS(R_NS, "id").ifBlank { el.getAttribute("r:id") }
                        val anchor = getWordAttr(el, "anchor")
                        val url = rels[rId]?.target ?: anchor?.let { "#$it" }
                        var hChild = el.firstChild
                        while (hChild != null) {
                            if (hChild.nodeType == Node.ELEMENT_NODE && hChild.localName == "r") {
                                consumeRun(hChild as Element, linkUrl = url)
                            }
                            hChild = hChild.nextSibling
                        }
                    }
                    "fldSimple" -> {
                        var fChild = el.firstChild
                        while (fChild != null) {
                            if (fChild.nodeType == Node.ELEMENT_NODE && fChild.localName == "r") {
                                consumeRun(fChild as Element, linkUrl = null)
                            }
                            fChild = fChild.nextSibling
                        }
                    }
                }
            }
            child = child.nextSibling
        }

        if (sb.isEmpty() && hasBottomRule && !sawBlockElement) {
            onBlock(DocxBlock.HorizontalRule(id = nextId()))
        } else if (!sawBlockElement || sb.isNotEmpty()) {
            onParagraph(
                buildParsedParagraph(
                    rawText = sb.toString(),
                    rawSpans = spans,
                    style = resolvedStyle,
                    align = align,
                    listType = listType,
                    indentLevel = indentLevel,
                    lineSpacing = lineSpacing,
                ),
            )
        }
    }

    private fun buildParsedParagraph(
        rawText: String,
        rawSpans: List<DocTextSpan>,
        style: DocParagraphStyle,
        align: DocTextAlign,
        listType: DocListType,
        indentLevel: Int,
        lineSpacing: Float,
    ): DocParagraph {
        // Recognize Dox/Word Unicode checklist markers at line start cleanly
        var cleanText = rawText
        var finalListType = listType
        var checked = false
        var shift = 0
        when {
            rawText.startsWith("\u2610 ") -> {
                cleanText = rawText.removePrefix("\u2610 ")
                finalListType = DocListType.CHECKLIST
                checked = false
                shift = 2
            }
            rawText.startsWith("\u2611 ") -> {
                cleanText = rawText.removePrefix("\u2611 ")
                finalListType = DocListType.CHECKLIST
                checked = true
                shift = 2
            }
            rawText.startsWith("\u2610") -> {
                cleanText = rawText.removePrefix("\u2610")
                finalListType = DocListType.CHECKLIST
                checked = false
                shift = 1
            }
            rawText.startsWith("\u2611") -> {
                cleanText = rawText.removePrefix("\u2611")
                finalListType = DocListType.CHECKLIST
                checked = true
                shift = 1
            }
        }
        val shiftedSpans = if (shift == 0) {
            rawSpans
        } else {
            rawSpans.mapNotNull {
                val s = (it.start - shift).coerceAtLeast(0)
                val e = (it.endExclusive - shift).coerceIn(0, cleanText.length)
                if (e > s) it.copy(start = s, endExclusive = e) else null
            }
        }
        return DocParagraph(
            id = nextId(),
            text = cleanText,
            spans = DocxSpanOps.coalesceSpans(shiftedSpans, cleanText.length),
            style = style,
            align = align,
            listType = finalListType,
            checked = checked,
            indentLevel = indentLevel,
            lineSpacing = lineSpacing,
        )
    }

    private fun parseRunFormatting(rPr: Element?, linkUrl: String?): DocCharFormatting {
        if (rPr == null) {
            return if (linkUrl != null) {
                DocCharFormatting(underline = true, linkUrl = linkUrl)
            } else {
                DocCharFormatting()
            }
        }

        fun flagOn(name: String): Boolean {
            val el = findFirstChild(rPr, name) ?: return false
            val v = getWordAttr(el, "val")
            return v == null || (!v.equals("0", true) && !v.equals("false", true))
        }

        val bold = flagOn("b") || flagOn("bCs")
        val italic = flagOn("i") || flagOn("iCs")
        val underlineVal = findFirstChild(rPr, "u")?.let { getWordAttr(it, "val") }
        val underline = (findFirstChild(rPr, "u") != null && !underlineVal.equals("none", true)) || linkUrl != null
        val strike = flagOn("strike") || flagOn("dstrike")
        val vertAlign = findFirstChild(rPr, "vertAlign")?.let { getWordAttr(it, "val") }
        val subscript = vertAlign.equals("subscript", true)
        val superscript = vertAlign.equals("superscript", true)

        val rawColor = findFirstChild(rPr, "color")?.let { getWordAttr(it, "val") }
        val colorArgb = parseHexColor(rawColor)

        val hlName = findFirstChild(rPr, "highlight")?.let { getWordAttr(it, "val") }
        val shdFill = findFirstChild(rPr, "shd")?.let { getWordAttr(it, "fill") }
        val highlightArgb = wordHighlightNameToArgb(hlName) ?: parseHexColor(shdFill)

        val fontSizeSp = findFirstChild(rPr, "sz")
            ?.let { getWordAttr(it, "val") }
            ?.toFloatOrNull()
            ?.let { (it / 2f).coerceIn(8f, 48f) }

        return DocCharFormatting(
            bold = bold,
            italic = italic,
            underline = underline,
            strikethrough = strike,
            subscript = subscript,
            superscript = superscript,
            colorArgb = colorArgb,
            highlightArgb = highlightArgb,
            fontSizeSp = fontSizeSp,
            linkUrl = linkUrl,
        )
    }

    private fun extractImageBlock(container: Element, rels: Map<String, OoxmlRel>): DocxBlock.ImageBlock? {
        val blip = findFirstDescendant(container, "blip")
        val relId = when {
            blip != null -> blip.getAttributeNS(R_NS, "embed").ifBlank { blip.getAttribute("r:embed") }
            else -> findFirstDescendant(container, "imagedata")?.let {
                it.getAttributeNS(R_NS, "id").ifBlank { it.getAttribute("r:id") }
            }
        } ?: return null

        val rel = rels[relId] ?: return null
        val zipPath = if (rel.target.startsWith("/")) {
            rel.target.trimStart('/')
        } else if (rel.target.startsWith("word/")) {
            rel.target
        } else {
            "word/${rel.target}"
        }
        val bytes = archiveEntries[zipPath] ?: return null

        val extent = findFirstDescendant(container, "extent")
        val cx = extent?.getAttribute("cx")?.toLongOrNull() ?: DocImageAsset.DEFAULT_WIDTH_EMU
        val cy = extent?.getAttribute("cy")?.toLongOrNull() ?: DocImageAsset.DEFAULT_HEIGHT_EMU
        val mime = mimeFromPath(zipPath)
        return DocxBlock.ImageBlock(
            id = nextId(),
            asset = DocImageAsset(
                mediaPath = zipPath,
                mimeType = mime,
                bytes = bytes,
                widthEmu = cx,
                heightEmu = cy,
            ),
        )
    }

    private fun parseTableElement(tblEl: Element): DocxBlock.TableBlock {
        val rows = mutableListOf<List<DocTableCell>>()
        var rowIndex = 0
        var child = tblEl.firstChild
        while (child != null) {
            if (child.nodeType == Node.ELEMENT_NODE && child.localName == "tr") {
                val tr = child as Element
                val cells = mutableListOf<DocTableCell>()
                var cellChild = tr.firstChild
                while (cellChild != null) {
                    if (cellChild.nodeType == Node.ELEMENT_NODE && cellChild.localName == "tc") {
                        val tc = cellChild as Element
                        val cellText = collectCellPlainText(tc)
                        val hasBoldRun = findFirstDescendant(tc, "b") != null
                        cells += DocTableCell(
                            id = nextId(),
                            text = cellText,
                            bold = hasBoldRun,
                            isHeader = rowIndex == 0,
                        )
                    }
                    cellChild = cellChild.nextSibling
                }
                if (cells.isNotEmpty()) {
                    rows += cells
                    rowIndex++
                }
            }
            child = child.nextSibling
        }
        if (rows.isEmpty()) {
            rows += listOf(DocTableCell(id = nextId(), text = ""))
        }
        return DocxBlock.TableBlock(id = nextId(), rows = rows)
    }

    private fun collectCellPlainText(tc: Element): String {
        val parts = mutableListOf<String>()
        var child = tc.firstChild
        while (child != null) {
            if (child.nodeType == Node.ELEMENT_NODE && child.localName == "p") {
                val sb = StringBuilder()
                val tNodes = (child as Element).getElementsByTagNameNS("*", "t")
                for (i in 0 until tNodes.length) {
                    sb.append(tNodes.item(i).textContent ?: "")
                }
                parts += sb.toString()
            }
            child = child.nextSibling
        }
        return parts.joinToString("\n")
    }

    // -------------------------------------------------------------------------
    // Serialization helpers
    // -------------------------------------------------------------------------

    private fun buildDocumentXml(
        document: DocxDocument,
        hyperlinks: Map<String, String>,
        imageRelIds: Map<String, String>,
        existingDocumentXml: ByteArray?,
    ): ByteArray {
        val factory = DocumentBuilderFactory.newInstance().apply { isNamespaceAware = true }
        val xmlDoc = factory.newDocumentBuilder().newDocument()
        val root = xmlDoc.createElementNS(W_NS, "w:document").apply {
            setAttribute("xmlns:w", W_NS)
            setAttribute("xmlns:r", R_NS)
            setAttribute("xmlns:wp", WP_NS)
            setAttribute("xmlns:a", A_NS)
            setAttribute("xmlns:pic", PIC_NS)
        }
        xmlDoc.appendChild(root)

        val body = xmlDoc.createElementNS(W_NS, "w:body")
        root.appendChild(body)

        var picIdCounter = 1
        for (block in document.blocks) {
            when (block) {
                is DocxBlock.TextSection -> {
                    for (p in block.paragraphs) {
                        body.appendChild(createParagraphXml(xmlDoc, p, hyperlinks))
                    }
                }
                is DocxBlock.TableBlock -> {
                    body.appendChild(createTableXml(xmlDoc, block))
                }
                is DocxBlock.ImageBlock -> {
                    val rId = imageRelIds[block.asset.mediaPath] ?: continue
                    body.appendChild(createImageParagraphXml(xmlDoc, block.asset, rId, picIdCounter++))
                }
                is DocxBlock.HorizontalRule -> {
                    val p = xmlDoc.createElementNS(W_NS, "w:p")
                    val pPr = xmlDoc.createElementNS(W_NS, "w:pPr")
                    val pBdr = xmlDoc.createElementNS(W_NS, "w:pBdr")
                    val bottom = xmlDoc.createElementNS(W_NS, "w:bottom").apply {
                        setAttribute("w:val", "single")
                        setAttribute("w:sz", "6")
                        setAttribute("w:space", "1")
                        setAttribute("w:color", "CCCCCC")
                    }
                    pBdr.appendChild(bottom)
                    pPr.appendChild(pBdr)
                    p.appendChild(pPr)
                    body.appendChild(p)
                }
                is DocxBlock.PageBreak -> {
                    val p = xmlDoc.createElementNS(W_NS, "w:p")
                    val r = xmlDoc.createElementNS(W_NS, "w:r")
                    val br = xmlDoc.createElementNS(W_NS, "w:br").apply {
                        setAttribute("w:type", "page")
                    }
                    r.appendChild(br)
                    p.appendChild(r)
                    body.appendChild(p)
                }
            }
        }

        // Preserve existing <w:sectPr> if present, else add clean US Letter defaults
        val preservedSectPr = existingDocumentXml?.let { bytes ->
            runCatching {
                val parsed = parseXml(bytes)
                val existingBody = parsed.getElementsByTagNameNS("*", "body").item(0) as? Element
                existingBody?.let { findFirstChild(it, "sectPr") }
            }.getOrNull()
        }
        if (preservedSectPr != null) {
            body.appendChild(xmlDoc.importNode(preservedSectPr, true))
        } else {
            val sectPr = xmlDoc.createElementNS(W_NS, "w:sectPr").apply {
                appendChild(
                    xmlDoc.createElementNS(W_NS, "w:pgSz").apply {
                        setAttribute("w:w", "12240")
                        setAttribute("w:h", "15840")
                    },
                )
                appendChild(
                    xmlDoc.createElementNS(W_NS, "w:pgMar").apply {
                        setAttribute("w:top", "1440")
                        setAttribute("w:right", "1440")
                        setAttribute("w:bottom", "1440")
                        setAttribute("w:left", "1440")
                    },
                )
            }
            body.appendChild(sectPr)
        }

        return serializeXml(xmlDoc)
    }

    private fun createParagraphXml(
        xmlDoc: Document,
        p: DocParagraph,
        hyperlinks: Map<String, String>,
    ): Element {
        val pEl = xmlDoc.createElementNS(W_NS, "w:p")
        val pPr = xmlDoc.createElementNS(W_NS, "w:pPr")

        if (p.style != DocParagraphStyle.NORMAL) {
            pPr.appendChild(
                xmlDoc.createElementNS(W_NS, "w:pStyle").apply {
                    setAttribute("w:val", p.style.wordStyleId)
                },
            )
        }

        if (p.listType == DocListType.BULLET || p.listType == DocListType.NUMBER) {
            val numIdVal = if (p.listType == DocListType.BULLET) "1" else "2"
            val numPr = xmlDoc.createElementNS(W_NS, "w:numPr").apply {
                appendChild(
                    xmlDoc.createElementNS(W_NS, "w:ilvl").apply {
                        setAttribute("w:val", p.indentLevel.coerceIn(0, 6).toString())
                    },
                )
                appendChild(
                    xmlDoc.createElementNS(W_NS, "w:numId").apply {
                        setAttribute("w:val", numIdVal)
                    },
                )
            }
            pPr.appendChild(numPr)
        } else if (p.indentLevel > 0) {
            pPr.appendChild(
                xmlDoc.createElementNS(W_NS, "w:ind").apply {
                    setAttribute("w:left", (p.indentLevel * 720).toString())
                },
            )
        }

        val lineTwips = (p.lineSpacing * 240f).toInt().coerceIn(240, 600)
        if (lineTwips != 276) {
            pPr.appendChild(
                xmlDoc.createElementNS(W_NS, "w:spacing").apply {
                    setAttribute("w:line", lineTwips.toString())
                    setAttribute("w:lineRule", "auto")
                },
            )
        }

        if (p.align != DocTextAlign.LEFT) {
            pPr.appendChild(
                xmlDoc.createElementNS(W_NS, "w:jc").apply {
                    setAttribute("w:val", p.align.wordVal)
                },
            )
        }

        if (pPr.hasChildNodes()) {
            pEl.appendChild(pPr)
        }

        // Prefix checklist symbol cleanly if paragraph is a checklist item
        if (p.listType == DocListType.CHECKLIST) {
            val sym = if (p.checked) "\u2611 " else "\u2610 "
            pEl.appendChild(createRunXml(xmlDoc, sym, DocCharFormatting()))
        }

        val text = p.text
        if (text.isEmpty()) return pEl

        // Partition text across normalized span intervals
        val pts = sortedSetOf(0, text.length)
        for (s in p.spans) {
            pts += s.start.coerceIn(0, text.length)
            pts += s.endExclusive.coerceIn(0, text.length)
        }
        val bounds = pts.toList()
        for (i in 0 until bounds.size - 1) {
            val a = bounds[i]
            val b = bounds[i + 1]
            if (b <= a) continue
            val segmentText = text.substring(a, b)
            val fmt = p.spans.lastOrNull { it.start <= a && it.endExclusive >= b }?.format
                ?: DocCharFormatting()
            val runEl = createRunXml(xmlDoc, segmentText, fmt)
            val linkUrl = fmt.linkUrl
            if (!linkUrl.isNullOrBlank()) {
                val rId = hyperlinks[linkUrl]
                if (rId != null) {
                    val hEl = xmlDoc.createElementNS(W_NS, "w:hyperlink").apply {
                        setAttribute("r:id", rId)
                    }
                    hEl.appendChild(runEl)
                    pEl.appendChild(hEl)
                } else {
                    pEl.appendChild(runEl)
                }
            } else {
                pEl.appendChild(runEl)
            }
        }
        return pEl
    }

    private fun createRunXml(
        xmlDoc: Document,
        text: String,
        fmt: DocCharFormatting,
    ): Element {
        val rEl = xmlDoc.createElementNS(W_NS, "w:r")
        if (!fmt.isDefault()) {
            val rPr = xmlDoc.createElementNS(W_NS, "w:rPr")
            if (fmt.bold) rPr.appendChild(xmlDoc.createElementNS(W_NS, "w:b"))
            if (fmt.italic) rPr.appendChild(xmlDoc.createElementNS(W_NS, "w:i"))
            if (fmt.underline || !fmt.linkUrl.isNullOrBlank()) {
                rPr.appendChild(
                    xmlDoc.createElementNS(W_NS, "w:u").apply {
                        setAttribute("w:val", "single")
                    },
                )
            }
            if (fmt.strikethrough) rPr.appendChild(xmlDoc.createElementNS(W_NS, "w:strike"))
            if (fmt.subscript || fmt.superscript) {
                rPr.appendChild(
                    xmlDoc.createElementNS(W_NS, "w:vertAlign").apply {
                        setAttribute("w:val", if (fmt.superscript) "superscript" else "subscript")
                    },
                )
            }
            fmt.colorArgb?.let { argb ->
                rPr.appendChild(
                    xmlDoc.createElementNS(W_NS, "w:color").apply {
                        setAttribute("w:val", argbToHex(argb))
                    },
                )
            } ?: run {
                if (!fmt.linkUrl.isNullOrBlank()) {
                    rPr.appendChild(
                        xmlDoc.createElementNS(W_NS, "w:color").apply {
                            setAttribute("w:val", "1A73E8")
                        },
                    )
                }
            }
            fmt.highlightArgb?.let { argb ->
                val named = argbToWordHighlightName(argb)
                if (named != null) {
                    rPr.appendChild(
                        xmlDoc.createElementNS(W_NS, "w:highlight").apply {
                            setAttribute("w:val", named)
                        },
                    )
                } else {
                    rPr.appendChild(
                        xmlDoc.createElementNS(W_NS, "w:shd").apply {
                            setAttribute("w:val", "clear")
                            setAttribute("w:color", "auto")
                            setAttribute("w:fill", argbToHex(argb))
                        },
                    )
                }
            }
            fmt.fontSizeSp?.let { sp ->
                val halfPts = (sp * 2f).toInt().coerceIn(16, 96)
                rPr.appendChild(
                    xmlDoc.createElementNS(W_NS, "w:sz").apply {
                        setAttribute("w:val", halfPts.toString())
                    },
                )
            }
            rEl.appendChild(rPr)
        }
        val tEl = xmlDoc.createElementNS(W_NS, "w:t").apply {
            setAttribute("xml:space", "preserve")
            textContent = text
        }
        rEl.appendChild(tEl)
        return rEl
    }

    private fun createTableXml(xmlDoc: Document, table: DocxBlock.TableBlock): Element {
        val tbl = xmlDoc.createElementNS(W_NS, "w:tbl")
        val tblPr = xmlDoc.createElementNS(W_NS, "w:tblPr").apply {
            appendChild(
                xmlDoc.createElementNS(W_NS, "w:tblW").apply {
                    setAttribute("w:w", "5000")
                    setAttribute("w:type", "pct")
                },
            )
            val borders = xmlDoc.createElementNS(W_NS, "w:tblBorders")
            for (side in listOf("top", "left", "bottom", "right", "insideH", "insideV")) {
                borders.appendChild(
                    xmlDoc.createElementNS(W_NS, "w:$side").apply {
                        setAttribute("w:val", "single")
                        setAttribute("w:sz", "4")
                        setAttribute("w:space", "0")
                        setAttribute("w:color", "BFBFBF")
                    },
                )
            }
            appendChild(borders)
        }
        tbl.appendChild(tblPr)

        for (row in table.rows) {
            val tr = xmlDoc.createElementNS(W_NS, "w:tr")
            for (cell in row) {
                val tc = xmlDoc.createElementNS(W_NS, "w:tc")
                val lines = cell.text.split("\n")
                for (line in lines) {
                    val fmt = DocCharFormatting(bold = cell.bold || cell.isHeader)
                    val p = xmlDoc.createElementNS(W_NS, "w:p")
                    if (line.isNotEmpty()) {
                        p.appendChild(createRunXml(xmlDoc, line, fmt))
                    }
                    tc.appendChild(p)
                }
                tr.appendChild(tc)
            }
            tbl.appendChild(tr)
        }
        return tbl
    }

    private fun createImageParagraphXml(
        xmlDoc: Document,
        asset: DocImageAsset,
        rId: String,
        picId: Int,
    ): Element {
        val p = xmlDoc.createElementNS(W_NS, "w:p")
        val r = xmlDoc.createElementNS(W_NS, "w:r")
        val drawing = xmlDoc.createElementNS(W_NS, "w:drawing")
        val inline = xmlDoc.createElementNS(WP_NS, "wp:inline").apply {
            setAttribute("distT", "0")
            setAttribute("distB", "0")
            setAttribute("distL", "0")
            setAttribute("distR", "0")
        }
        inline.appendChild(
            xmlDoc.createElementNS(WP_NS, "wp:extent").apply {
                setAttribute("cx", asset.widthEmu.toString())
                setAttribute("cy", asset.heightEmu.toString())
            },
        )
        inline.appendChild(
            xmlDoc.createElementNS(WP_NS, "wp:docPr").apply {
                setAttribute("id", picId.toString())
                setAttribute("name", "Picture $picId")
            },
        )
        val graphic = xmlDoc.createElementNS(A_NS, "a:graphic")
        val graphicData = xmlDoc.createElementNS(A_NS, "a:graphicData").apply {
            setAttribute("uri", PIC_NS)
        }
        val pic = xmlDoc.createElementNS(PIC_NS, "pic:pic")
        val nvPicPr = xmlDoc.createElementNS(PIC_NS, "pic:nvPicPr").apply {
            appendChild(
                xmlDoc.createElementNS(PIC_NS, "pic:cNvPr").apply {
                    setAttribute("id", picId.toString())
                    setAttribute("name", asset.mediaPath.substringAfterLast('/'))
                },
            )
            appendChild(xmlDoc.createElementNS(PIC_NS, "pic:cNvPicPr"))
        }
        val blipFill = xmlDoc.createElementNS(PIC_NS, "pic:blipFill").apply {
            appendChild(
                xmlDoc.createElementNS(A_NS, "a:blip").apply {
                    setAttribute("r:embed", rId)
                },
            )
            val stretch = xmlDoc.createElementNS(A_NS, "a:stretch").apply {
                appendChild(xmlDoc.createElementNS(A_NS, "a:fillRect"))
            }
            appendChild(stretch)
        }
        val spPr = xmlDoc.createElementNS(PIC_NS, "pic:spPr").apply {
            appendChild(
                xmlDoc.createElementNS(A_NS, "a:xfrm").apply {
                    appendChild(
                        xmlDoc.createElementNS(A_NS, "a:off").apply {
                            setAttribute("x", "0")
                            setAttribute("y", "0")
                        },
                    )
                    appendChild(
                        xmlDoc.createElementNS(A_NS, "a:ext").apply {
                            setAttribute("cx", asset.widthEmu.toString())
                            setAttribute("cy", asset.heightEmu.toString())
                        },
                    )
                },
            )
            appendChild(
                xmlDoc.createElementNS(A_NS, "a:prstGeom").apply {
                    setAttribute("prst", "rect")
                    appendChild(xmlDoc.createElementNS(A_NS, "a:avLst"))
                },
            )
        }
        pic.appendChild(nvPicPr)
        pic.appendChild(blipFill)
        pic.appendChild(spPr)
        graphicData.appendChild(pic)
        graphic.appendChild(graphicData)
        inline.appendChild(graphic)
        drawing.appendChild(inline)
        r.appendChild(drawing)
        p.appendChild(r)
        return p
    }

    private fun defaultPackageRelsXml(): ByteArray {
        val xml = """
            <?xml version="1.0" encoding="UTF-8" standalone="yes"?>
            <Relationships xmlns="$PKG_REL_NS">
              <Relationship Id="rId1" Type="$REL_OFFICE_DOC" Target="word/document.xml"/>
            </Relationships>
        """.trimIndent()
        return xml.toByteArray(Charsets.UTF_8)
    }

    private fun buildDocumentRelsXml(
        preserved: List<OoxmlRel>,
        stylesRelId: String,
        numberingRelId: String,
        hyperlinks: Map<String, String>,
        imageRelIds: Map<String, String>,
    ): ByteArray {
        val sb = StringBuilder()
        sb.append("""<?xml version="1.0" encoding="UTF-8" standalone="yes"?>""").append('\n')
        sb.append("""<Relationships xmlns="$PKG_REL_NS">""").append('\n')
        for (rel in preserved) {
            val modeAttr = if (rel.isExternal) """ TargetMode="External"""" else ""
            sb.append(
                """  <Relationship Id="${escapeXml(rel.id)}" Type="${escapeXml(rel.type)}" Target="${escapeXml(rel.target)}"$modeAttr/>""",
            ).append('\n')
        }
        sb.append("""  <Relationship Id="$stylesRelId" Type="$REL_STYLES" Target="styles.xml"/>""").append('\n')
        sb.append("""  <Relationship Id="$numberingRelId" Type="$REL_NUMBERING" Target="numbering.xml"/>""").append('\n')
        hyperlinks.forEach { (url, rId) ->
            sb.append(
                """  <Relationship Id="$rId" Type="$REL_HYPERLINK" Target="${escapeXml(url)}" TargetMode="External"/>""",
            ).append('\n')
        }
        imageRelIds.forEach { (fullPath, rId) ->
            val target = fullPath.removePrefix("word/")
            sb.append(
                """  <Relationship Id="$rId" Type="$REL_IMAGE" Target="${escapeXml(target)}"/>""",
            ).append('\n')
        }
        sb.append("</Relationships>")
        return sb.toString().toByteArray(Charsets.UTF_8)
    }

    private fun mergeOrCreateStylesXml(existing: ByteArray?): ByteArray {
        if (existing != null) return existing
        val xml = """
            <?xml version="1.0" encoding="UTF-8" standalone="yes"?>
            <w:styles xmlns:w="$W_NS">
              <w:style w:type="paragraph" w:default="1" w:styleId="Normal">
                <w:name w:val="Normal"/>
                <w:rPr><w:sz w:val="22"/><w:szCs w:val="22"/></w:rPr>
              </w:style>
              <w:style w:type="paragraph" w:styleId="Title">
                <w:name w:val="Title"/>
                <w:basedOn w:val="Normal"/>
                <w:pPr><w:spacing w:after="120"/></w:pPr>
                <w:rPr><w:b/><w:sz w:val="52"/><w:szCs w:val="52"/></w:rPr>
              </w:style>
              <w:style w:type="paragraph" w:styleId="Subtitle">
                <w:name w:val="Subtitle"/>
                <w:basedOn w:val="Normal"/>
                <w:pPr><w:spacing w:after="160"/></w:pPr>
                <w:rPr><w:color w:val="5F6368"/><w:sz w:val="30"/><w:szCs w:val="30"/></w:rPr>
              </w:style>
              <w:style w:type="paragraph" w:styleId="Heading1">
                <w:name w:val="heading 1"/>
                <w:basedOn w:val="Normal"/>
                <w:pPr><w:spacing w:before="240" w:after="80"/></w:pPr>
                <w:rPr><w:b/><w:sz w:val="40"/><w:szCs w:val="40"/></w:rPr>
              </w:style>
              <w:style w:type="paragraph" w:styleId="Heading2">
                <w:name w:val="heading 2"/>
                <w:basedOn w:val="Normal"/>
                <w:pPr><w:spacing w:before="200" w:after="60"/></w:pPr>
                <w:rPr><w:b/><w:sz w:val="32"/><w:szCs w:val="32"/></w:rPr>
              </w:style>
              <w:style w:type="paragraph" w:styleId="Heading3">
                <w:name w:val="heading 3"/>
                <w:basedOn w:val="Normal"/>
                <w:pPr><w:spacing w:before="160" w:after="40"/></w:pPr>
                <w:rPr><w:b/><w:sz w:val="28"/><w:szCs w:val="28"/></w:rPr>
              </w:style>
              <w:style w:type="paragraph" w:styleId="Heading4">
                <w:name w:val="heading 4"/>
                <w:basedOn w:val="Normal"/>
                <w:pPr><w:spacing w:before="120" w:after="40"/></w:pPr>
                <w:rPr><w:b/><w:sz w:val="24"/><w:szCs w:val="24"/></w:rPr>
              </w:style>
            </w:styles>
        """.trimIndent()
        return xml.toByteArray(Charsets.UTF_8)
    }

    private fun defaultNumberingXml(): ByteArray {
        val sb = StringBuilder()
        sb.append("""<?xml version="1.0" encoding="UTF-8" standalone="yes"?>""").append('\n')
        sb.append("""<w:numbering xmlns:w="$W_NS">""").append('\n')
        sb.append("""  <w:abstractNum w:abstractNumId="1">""").append('\n')
        val bulletChars = listOf("\u2022", "\u25E6", "\u25AA")
        for (lvl in 0..6) {
            val ind = (lvl + 1) * 720
            sb.append("""    <w:lvl w:ilvl="$lvl">""").append('\n')
            sb.append("""      <w:start w:val="1"/>""").append('\n')
            sb.append("""      <w:numFmt w:val="bullet"/>""").append('\n')
            sb.append("""      <w:lvlText w:val="${bulletChars[lvl % bulletChars.size]}"/>""").append('\n')
            sb.append("""      <w:lvlJc w:val="left"/>""").append('\n')
            sb.append("""      <w:pPr><w:ind w:left="$ind" w:hanging="360"/></w:pPr>""").append('\n')
            sb.append("""    </w:lvl>""").append('\n')
        }
        sb.append("""  </w:abstractNum>""").append('\n')
        sb.append("""  <w:abstractNum w:abstractNumId="2">""").append('\n')
        for (lvl in 0..6) {
            val ind = (lvl + 1) * 720
            val lvlPlace = lvl + 1
            sb.append("""    <w:lvl w:ilvl="$lvl">""").append('\n')
            sb.append("""      <w:start w:val="1"/>""").append('\n')
            sb.append("""      <w:numFmt w:val="decimal"/>""").append('\n')
            sb.append("""      <w:lvlText w:val="%$lvlPlace."/>""").append('\n')
            sb.append("""      <w:lvlJc w:val="left"/>""").append('\n')
            sb.append("""      <w:pPr><w:ind w:left="$ind" w:hanging="360"/></w:pPr>""").append('\n')
            sb.append("""    </w:lvl>""").append('\n')
        }
        sb.append("""  </w:abstractNum>""").append('\n')
        sb.append("""  <w:num w:numId="1"><w:abstractNumId w:val="1"/></w:num>""").append('\n')
        sb.append("""  <w:num w:numId="2"><w:abstractNumId w:val="2"/></w:num>""").append('\n')
        sb.append("</w:numbering>")
        return sb.toString().toByteArray(Charsets.UTF_8)
    }

    private fun buildContentTypesXml(
        existing: ByteArray?,
        assets: Collection<DocImageAsset>,
    ): ByteArray {
        val defaultExts = linkedMapOf(
            "rels" to "application/vnd.openxmlformats-package.relationships+xml",
            "xml" to "application/xml",
            "png" to "image/png",
            "jpg" to "image/jpeg",
            "jpeg" to "image/jpeg",
            "webp" to "image/webp",
            "gif" to "image/gif",
        )
        assets.forEach { asset ->
            val ext = asset.mediaPath.substringAfterLast('.', "").lowercase(Locale.US)
            if (ext.isNotBlank() && !defaultExts.containsKey(ext)) {
                defaultExts[ext] = asset.mimeType
            }
        }
        val extraOverrides = LinkedHashMap<String, String>()
        if (existing != null) {
            runCatching {
                val doc = parseXml(existing)
                val overrides = doc.getElementsByTagNameNS("*", "Override")
                for (i in 0 until overrides.length) {
                    val el = overrides.item(i) as? Element ?: continue
                    val part = el.getAttribute("PartName")
                    val type = el.getAttribute("ContentType")
                    if (part.isNotBlank() && type.isNotBlank()) {
                        extraOverrides[part] = type
                    }
                }
            }
        }
        extraOverrides["/word/document.xml"] =
            "application/vnd.openxmlformats-officedocument.wordprocessingml.document.main+xml"
        extraOverrides["/word/styles.xml"] =
            "application/vnd.openxmlformats-officedocument.wordprocessingml.styles+xml"
        extraOverrides["/word/numbering.xml"] =
            "application/vnd.openxmlformats-officedocument.wordprocessingml.numbering+xml"

        val sb = StringBuilder()
        sb.append("""<?xml version="1.0" encoding="UTF-8" standalone="yes"?>""").append('\n')
        sb.append("""<Types xmlns="$CT_NS">""").append('\n')
        defaultExts.forEach { (ext, ct) ->
            sb.append("""  <Default Extension="$ext" ContentType="$ct"/>""").append('\n')
        }
        extraOverrides.forEach { (part, ct) ->
            sb.append("""  <Override PartName="${escapeXml(part)}" ContentType="${escapeXml(ct)}"/>""").append('\n')
        }
        sb.append("</Types>")
        return sb.toString().toByteArray(Charsets.UTF_8)
    }

    // -------------------------------------------------------------------------
    // XML & color utilities
    // -------------------------------------------------------------------------

    private fun parseXml(bytes: ByteArray): Document {
        val factory = DocumentBuilderFactory.newInstance().apply {
            isNamespaceAware = true
        }
        return factory.newDocumentBuilder().parse(ByteArrayInputStream(bytes))
    }

    private fun serializeXml(doc: Document): ByteArray {
        val transformer = TransformerFactory.newInstance().newTransformer().apply {
            setOutputProperty(OutputKeys.ENCODING, "UTF-8")
            setOutputProperty(OutputKeys.STANDALONE, "yes")
        }
        val out = ByteArrayOutputStream()
        transformer.transform(DOMSource(doc), StreamResult(out))
        return out.toByteArray()
    }

    private fun findFirstChild(parent: Element, localName: String): Element? {
        var c = parent.firstChild
        while (c != null) {
            if (c.nodeType == Node.ELEMENT_NODE && c.localName == localName) {
                return c as Element
            }
            c = c.nextSibling
        }
        return null
    }

    private fun findFirstDescendant(parent: Element, localName: String): Element? {
        val list = parent.getElementsByTagNameNS("*", localName)
        if (list.length > 0) return list.item(0) as? Element
        return null
    }

    private fun getWordAttr(el: Element, localAttr: String): String? =
        el.getAttributeNS(W_NS, localAttr).takeIf { it.isNotEmpty() }
            ?: el.getAttribute("w:$localAttr").takeIf { it.isNotEmpty() }
            ?: el.getAttribute(localAttr).takeIf { it.isNotEmpty() }

    private fun parseHexColor(raw: String?): Int? {
        val clean = raw?.trim()?.removePrefix("#") ?: return null
        if (clean.equals("auto", true) || clean.equals("none", true) || clean.length != 6) return null
        val rgb = clean.toLongOrNull(16) ?: return null
        return (0xFF000000L or rgb).toInt()
    }

    private fun argbToHex(argb: Int): String = String.format(Locale.US, "%06X", argb and 0xFFFFFF)

    private fun wordHighlightNameToArgb(name: String?): Int? = when (name?.trim()?.lowercase(Locale.US)) {
        "yellow" -> 0xFFFFF176.toInt()
        "cyan" -> 0xFF80DEEA.toInt()
        "green" -> 0xFFA5D6A7.toInt()
        "magenta" -> 0xFFF48FB1.toInt()
        "red" -> 0xFFEF9A9A.toInt()
        "blue" -> 0xFF90CAF9.toInt()
        "darkyellow" -> 0xFFFFCC80.toInt()
        "lightgray", "lightgrey" -> 0xFFE0E0E0.toInt()
        else -> null
    }

    private fun argbToWordHighlightName(argb: Int): String? = when (argb) {
        0xFFFFF176.toInt() -> "yellow"
        0xFF80DEEA.toInt() -> "cyan"
        0xFFA5D6A7.toInt() -> "green"
        0xFFF48FB1.toInt() -> "magenta"
        else -> null
    }

    private fun mimeFromPath(path: String): String = when (path.substringAfterLast('.', "").lowercase(Locale.US)) {
        "png" -> "image/png"
        "webp" -> "image/webp"
        "gif" -> "image/gif"
        else -> "image/jpeg"
    }

    private fun escapeXml(s: String): String = buildString(s.length) {
        for (ch in s) {
            when (ch) {
                '&' -> append("&amp;")
                '<' -> append("&lt;")
                '>' -> append("&gt;")
                '"' -> append("&quot;")
                '\'' -> append("&apos;")
                else -> append(ch)
            }
        }
    }
}
