package com.bhuvan.dox.ui.reader

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.w3c.dom.Document
import org.w3c.dom.Element
import org.w3c.dom.Node
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream
import javax.xml.parsers.DocumentBuilderFactory
import javax.xml.transform.OutputKeys
import javax.xml.transform.TransformerFactory
import javax.xml.transform.dom.DOMSource
import javax.xml.transform.stream.StreamResult
import kotlin.math.roundToLong

private const val NS_A = "http://schemas.openxmlformats.org/drawingml/2006/main"
private const val NS_P = "http://schemas.openxmlformats.org/presentationml/2006/main"
private const val NS_R = "http://schemas.openxmlformats.org/officeDocument/2006/relationships"
private const val NS_REL_PKG = "http://schemas.openxmlformats.org/package/2006/relationships"
private const val NS_CT = "http://schemas.openxmlformats.org/package/2006/content-types"

private const val REL_TYPE_SLIDE = "http://schemas.openxmlformats.org/officeDocument/2006/relationships/slide"
private const val REL_TYPE_SLIDE_LAYOUT = "http://schemas.openxmlformats.org/officeDocument/2006/relationships/slideLayout"
private const val REL_TYPE_IMAGE = "http://schemas.openxmlformats.org/officeDocument/2006/relationships/image"
private const val REL_TYPE_NOTES = "http://schemas.openxmlformats.org/officeDocument/2006/relationships/notesSlide"

private const val CT_SLIDE = "application/vnd.openxmlformats-officedocument.presentationml.slide+xml"
private const val CT_NOTES = "application/vnd.openxmlformats-officedocument.presentationml.notesSlide+xml"

/**
 * Snapshot stored in the undo/redo stack for the entire editable state of a presentation.
 * Only changed slide/rels/notes XML byte arrays are kept in memory, so undo/redo is exact
 * and preserves every untouched OOXML part (charts, SmartArt, extensions, transitions, etc.).
 */
data class PptxSessionSnapshot(
    val slides: List<PptxSlideMeta>,
    val modifiedSlides: Map<String, ByteArray>,
    val modifiedRels: Map<String, ByteArray>,
    val modifiedNotes: Map<String, ByteArray>,
    val addedMedia: Map<String, ByteArray>,
    val structureChanged: Boolean,
)

/**
 * Stateful PowerPoint DOM editing session supporting:
 * - Shape move, resize, rotate, delete (including `p:timing` and `p:bldLst` reference cleanup)
 * - Text & paragraph formatting edits (`bold`, `italic`, `underline`, `size`, `color`, `align`, `bullets`)
 * - Shape fill/outline, slide background color, speaker notes editing
 * - Slide add, duplicate (copies full XML including `p:timing`), delete, reorder, hide/unhide
 * - Insert text box, preset shape, table, and image
 * - Full undo/redo snapshot stack and `savedRevision` dirty-flag tracking
 */
class PptxEditorSession(val pres: PptxPresentation) {
    private val modifiedSlides = LinkedHashMap<String, ByteArray>()
    private val modifiedRels = LinkedHashMap<String, ByteArray>()
    private val modifiedNotes = LinkedHashMap<String, ByteArray>()
    private val addedMedia = LinkedHashMap<String, ByteArray>()
    private val deletedEntries = HashSet<String>()
    private var structureChanged = false

    private val undoStack = ArrayDeque<PptxSessionSnapshot>()
    private val redoStack = ArrayDeque<PptxSessionSnapshot>()

    var revision: Int = 0
        private set
    private var savedRevision: Int = 0

    val isDirty: Boolean get() = revision != savedRevision
    val canUndo: Boolean get() = undoStack.isNotEmpty()
    val canRedo: Boolean get() = redoStack.isNotEmpty()

    private fun captureSnapshot(): PptxSessionSnapshot = PptxSessionSnapshot(
        slides = pres.slides.toList(),
        modifiedSlides = LinkedHashMap(modifiedSlides),
        modifiedRels = LinkedHashMap(modifiedRels),
        modifiedNotes = LinkedHashMap(modifiedNotes),
        addedMedia = LinkedHashMap(addedMedia),
        structureChanged = structureChanged,
    )

    private fun pushUndo() {
        undoStack.addLast(captureSnapshot())
        if (undoStack.size > 40) undoStack.removeFirst()
        redoStack.clear()
        revision++
    }

    private fun restoreSnapshot(snap: PptxSessionSnapshot) {
        modifiedSlides.clear()
        modifiedSlides.putAll(snap.modifiedSlides)
        modifiedRels.clear()
        modifiedRels.putAll(snap.modifiedRels)
        modifiedNotes.clear()
        modifiedNotes.putAll(snap.modifiedNotes)
        addedMedia.clear()
        addedMedia.putAll(snap.addedMedia)
        structureChanged = snap.structureChanged
        pres.replaceSlides(snap.slides)
        revision++
    }

    fun undo(): Boolean {
        if (undoStack.isEmpty()) return false
        redoStack.addLast(captureSnapshot())
        restoreSnapshot(undoStack.removeLast())
        return true
    }

    fun redo(): Boolean {
        if (redoStack.isEmpty()) return false
        undoStack.addLast(captureSnapshot())
        restoreSnapshot(redoStack.removeLast())
        return true
    }

    fun markSaved() {
        savedRevision = revision
    }

    fun getModifiedSlideBytes(xmlPath: String): ByteArray? = modifiedSlides[xmlPath]
    fun getModifiedRelsBytes(relsPath: String): ByteArray? = modifiedRels[relsPath]
    fun getModifiedNotesBytes(notesPath: String): ByteArray? = modifiedNotes[notesPath]
    fun getAddedMediaBytes(mediaPath: String): ByteArray? = addedMedia[mediaPath]
    fun getAllModifiedSlides(): Map<String, ByteArray> = modifiedSlides
    fun getAllModifiedRels(): Map<String, ByteArray> = modifiedRels
    fun getAllModifiedNotes(): Map<String, ByteArray> = modifiedNotes
    fun getAllAddedMedia(): Map<String, ByteArray> = addedMedia
    fun hasStructureChanges(): Boolean = structureChanged
    fun getDeletedEntries(): Set<String> = deletedEntries

    fun readSlideDom(slideIndex: Int): Document {
        val meta = pres.slides[slideIndex]
        val bytes = modifiedSlides[meta.xmlPath] ?: readZipEntryBytes(File(pres.sourcePath), meta.xmlPath)
            ?: error("Missing slide XML: ${meta.xmlPath}")
        return PptxXml.parseDom(bytes)
    }

    private fun readRelsBytes(partPath: String): ByteArray {
        val relsPath = OoxmlPackage.relsPathFor(partPath)
        return modifiedRels[relsPath]
            ?: readZipEntryBytes(File(pres.sourcePath), relsPath)
            ?: defaultRelsBytes()
    }

    private fun defaultRelsBytes(): ByteArray =
        """<?xml version="1.0" encoding="UTF-8" standalone="yes"?><Relationships xmlns="$NS_REL_PKG"/>""".toByteArray(Charsets.UTF_8)

    private fun nextSlideEntryNumber(): Int {
        val existing = HashSet<String>()
        ZipFile(File(pres.sourcePath)).use { zip ->
            val en = zip.entries()
            while (en.hasMoreElements()) existing.add(en.nextElement().name)
        }
        existing.addAll(modifiedSlides.keys)
        pres.slides.forEach { existing.add(it.xmlPath) }
        var n = 1
        while ("ppt/slides/slide$n.xml" in existing) n++
        return n
    }

    private fun nextSlideId(): Int = (pres.slides.maxOfOrNull { it.slideId } ?: 255) + 1

    private fun nextMediaPath(ext: String): String {
        val existing = HashSet<String>()
        ZipFile(File(pres.sourcePath)).use { zip ->
            val en = zip.entries()
            while (en.hasMoreElements()) existing.add(en.nextElement().name)
        }
        existing.addAll(addedMedia.keys)
        var n = 1
        while ("ppt/media/dox_img$n.$ext" in existing) n++
        return "ppt/media/dox_img$n.$ext"
    }

    private fun commitSlideDom(slideIndex: Int, doc: Document, extraRels: Pair<String, ByteArray>? = null) {
        val meta = pres.slides[slideIndex]
        val bytes = PptxXml.serializeDom(doc)
        modifiedSlides[meta.xmlPath] = bytes
        if (extraRels != null) {
            modifiedRels[extraRels.first] = extraRels.second
        }
        pres.invalidateSlide(slideIndex)
    }

    // ---- Shape operations (P6) ----

    fun moveOrResizeShape(
        slideIndex: Int,
        shapeId: String,
        newX: Double,
        newY: Double,
        newCx: Double,
        newCy: Double,
    ) {
        val doc = readSlideDom(slideIndex)
        if (!PptxXml.setShapeTransform(doc, shapeId, newX, newY, newCx, newCy)) return
        pushUndo()
        commitSlideDom(slideIndex, doc)
    }

    fun deleteShape(slideIndex: Int, shapeId: String): Boolean {
        val doc = readSlideDom(slideIndex)
        if (!PptxXml.deleteShapeAndCleanTiming(doc, shapeId)) return false
        pushUndo()
        commitSlideDom(slideIndex, doc)
        return true
    }

    // ---- Text & formatting (P7) ----

    fun updateShapeText(
        slideIndex: Int,
        shapeId: String,
        newText: String,
        bold: Boolean? = null,
        italic: Boolean? = null,
        underline: Boolean? = null,
        fontSizePt: Float? = null,
        colorArgb: Int? = null,
        align: PptxTextAlign? = null,
        bullets: Boolean? = null,
    ): Boolean {
        val doc = readSlideDom(slideIndex)
        if (!PptxXml.updateShapeTextAndStyle(doc, shapeId, newText, bold, italic, underline, fontSizePt, colorArgb, align, bullets)) {
            return false
        }
        pushUndo()
        commitSlideDom(slideIndex, doc)
        return true
    }

    fun updateShapeColors(
        slideIndex: Int,
        shapeId: String,
        fillArgb: Int?,
        lineArgb: Int?,
    ): Boolean {
        val doc = readSlideDom(slideIndex)
        if (!PptxXml.updateShapeColors(doc, shapeId, fillArgb, lineArgb)) return false
        pushUndo()
        commitSlideDom(slideIndex, doc)
        return true
    }

    fun updateShapeAltText(slideIndex: Int, shapeId: String, altText: String): Boolean {
        val doc = readSlideDom(slideIndex)
        if (!PptxXml.setShapeAltText(doc, shapeId, altText)) return false
        pushUndo()
        commitSlideDom(slideIndex, doc)
        return true
    }

    // ---- Slide properties & notes (P8) ----

    fun setSlideBackground(slideIndex: Int, colorArgb: Int) {
        val doc = readSlideDom(slideIndex)
        PptxXml.setSlideBackground(doc, colorArgb)
        pushUndo()
        commitSlideDom(slideIndex, doc)
    }

    fun setSlideHidden(slideIndex: Int, hidden: Boolean) {
        val doc = readSlideDom(slideIndex)
        doc.documentElement.setAttribute("show", if (hidden) "0" else "1")
        pushUndo()
        commitSlideDom(slideIndex, doc)
        val updated = pres.slides.toMutableList()
        updated[slideIndex] = updated[slideIndex].copy(isHidden = hidden)
        pres.replaceSlides(updated)
    }

    fun updateNotes(slideIndex: Int, notesText: String) {
        val meta = pres.slides[slideIndex]
        pushUndo()
        val notesPath = meta.notesPath ?: run {
            val n = nextNotesNumber()
            val np = "ppt/notesSlides/notesSlide$n.xml"
            val relsPath = OoxmlPackage.relsPathFor(meta.xmlPath)
            val relsDoc = PptxXml.parseDom(readRelsBytes(meta.xmlPath))
            val rId = PptxXml.addRelationship(relsDoc, REL_TYPE_NOTES, "../notesSlides/notesSlide$n.xml")
            modifiedRels[relsPath] = PptxXml.serializeDom(relsDoc)
            // Keep metadata pointing to the new notes part
            val updated = pres.slides.toMutableList()
            updated[slideIndex] = meta.copy(notesPath = np)
            pres.replaceSlides(updated)
            structureChanged = true
            np
        }
        val existingBytes = modifiedNotes[notesPath] ?: readZipEntryBytes(File(pres.sourcePath), notesPath)
        val notesDoc = if (existingBytes != null) PptxXml.parseDom(existingBytes) else PptxXml.createMinimalNotesDom()
        PptxXml.setNotesBodyText(notesDoc, notesText)
        modifiedNotes[notesPath] = PptxXml.serializeDom(notesDoc)
        pres.invalidateSlide(slideIndex)
    }

    private fun nextNotesNumber(): Int {
        val existing = HashSet<String>()
        ZipFile(File(pres.sourcePath)).use { zip ->
            val en = zip.entries()
            while (en.hasMoreElements()) existing.add(en.nextElement().name)
        }
        existing.addAll(modifiedNotes.keys)
        var n = 1
        while ("ppt/notesSlides/notesSlide$n.xml" in existing) n++
        return n
    }

    // ---- Insert shapes / text / table / image (P8) ----

    fun insertTextBox(slideIndex: Int, text: String = "Double-tap to edit"): String {
        val doc = readSlideDom(slideIndex)
        val id = PptxXml.insertAutoShape(
            doc = doc,
            presetGeom = "rect",
            fillArgb = null,
            lineArgb = null,
            x = pres.slideWidthEmu * 0.12,
            y = pres.slideHeightEmu * 0.35,
            cx = pres.slideWidthEmu * 0.76,
            cy = pres.slideHeightEmu * 0.22,
            text = text,
            namePrefix = "TextBox",
        )
        pushUndo()
        commitSlideDom(slideIndex, doc)
        return id
    }

    fun insertShape(
        slideIndex: Int,
        presetGeom: String,
        fillArgb: Int = 0xFF2563EB.toInt(),
        lineArgb: Int? = 0xFF1E3A8A.toInt(),
    ): String {
        val doc = readSlideDom(slideIndex)
        val w = pres.slideWidthEmu * 0.22
        val h = if (presetGeom == "ellipse" || presetGeom == "triangle") w else pres.slideHeightEmu * 0.24
        val id = PptxXml.insertAutoShape(
            doc = doc,
            presetGeom = presetGeom,
            fillArgb = fillArgb,
            lineArgb = lineArgb,
            x = (pres.slideWidthEmu - w) / 2.0,
            y = (pres.slideHeightEmu - h) / 2.0,
            cx = w,
            cy = h,
            text = null,
            namePrefix = presetGeom.replaceFirstChar { it.uppercase() },
        )
        pushUndo()
        commitSlideDom(slideIndex, doc)
        return id
    }

    fun insertTable(slideIndex: Int, rows: Int = 3, cols: Int = 3): String {
        val doc = readSlideDom(slideIndex)
        val id = PptxXml.insertTable(
            doc = doc,
            rows = rows,
            cols = cols,
            x = pres.slideWidthEmu * 0.1,
            y = pres.slideHeightEmu * 0.25,
            cx = pres.slideWidthEmu * 0.8,
            cy = pres.slideHeightEmu * 0.45,
        )
        pushUndo()
        commitSlideDom(slideIndex, doc)
        return id
    }

    fun insertImage(slideIndex: Int, bytes: ByteArray, ext: String = "png"): String {
        val cleanExt = ext.lowercase().removePrefix(".").ifBlank { "png" }
        val mediaPath = nextMediaPath(cleanExt)
        val meta = pres.slides[slideIndex]
        val relsPath = OoxmlPackage.relsPathFor(meta.xmlPath)
        val relsDoc = PptxXml.parseDom(readRelsBytes(meta.xmlPath))
        val target = "../media/${mediaPath.substringAfterLast('/')}"
        val rId = PptxXml.addRelationship(relsDoc, REL_TYPE_IMAGE, target)
        val doc = readSlideDom(slideIndex)
        val w = pres.slideWidthEmu * 0.45
        val h = pres.slideHeightEmu * 0.45
        val id = PptxXml.insertPicture(
            doc = doc,
            rId = rId,
            x = (pres.slideWidthEmu - w) / 2.0,
            y = (pres.slideHeightEmu - h) / 2.0,
            cx = w,
            cy = h,
            name = mediaPath.substringAfterLast('/'),
        )
        pushUndo()
        addedMedia[mediaPath] = bytes
        commitSlideDom(slideIndex, doc, extraRels = relsPath to PptxXml.serializeDom(relsDoc))
        return id
    }

    // ---- Slide management (P8) ----

    fun addBlankSlide(afterIndex: Int = pres.slides.lastIndex): Int {
        val num = nextSlideEntryNumber()
        val xmlPath = "ppt/slides/slide$num.xml"
        val relsPath = OoxmlPackage.relsPathFor(xmlPath)
        val refLayoutTarget = runCatching {
            val refMeta = pres.slides.getOrNull(afterIndex.coerceAtLeast(0))
            if (refMeta != null) {
                val rels = PptxXml.parseDom(readRelsBytes(refMeta.xmlPath))
                rels.documentElement.getElementsByTagNameNS(NS_REL_PKG, "Relationship")
                    .let { nl -> (0 until nl.length).map { nl.item(it) as Element } }
                    .firstOrNull { it.getAttribute("Type").endsWith("/slideLayout") }
                    ?.getAttribute("Target")
            } else null
        }.getOrNull() ?: "../slideLayouts/slideLayout1.xml"

        val doc = PptxXml.createBlankSlideDom(pres.slideWidthEmu, pres.slideHeightEmu)
        val relsDoc = PptxXml.parseDom(defaultRelsBytes())
        PptxXml.addRelationship(relsDoc, REL_TYPE_SLIDE_LAYOUT, refLayoutTarget)

        pushUndo()
        modifiedSlides[xmlPath] = PptxXml.serializeDom(doc)
        modifiedRels[relsPath] = PptxXml.serializeDom(relsDoc)
        structureChanged = true

        val insertAt = (afterIndex + 1).coerceIn(0, pres.slides.size)
        val updated = pres.slides.toMutableList()
        updated.add(
            insertAt,
            PptxSlideMeta(index = insertAt, slideId = nextSlideId(), xmlPath = xmlPath, titleHint = "Slide ${insertAt + 1}"),
        )
        pres.replaceSlides(reindex(updated))
        return insertAt
    }

    fun duplicateSlide(index: Int): Int {
        if (index !in pres.slides.indices) return index
        val srcMeta = pres.slides[index]
        val srcBytes = modifiedSlides[srcMeta.xmlPath] ?: readZipEntryBytes(File(pres.sourcePath), srcMeta.xmlPath)
            ?: return index
        val srcRelsBytes = readRelsBytes(srcMeta.xmlPath)

        val num = nextSlideEntryNumber()
        val xmlPath = "ppt/slides/slide$num.xml"
        val relsPath = OoxmlPackage.relsPathFor(xmlPath)

        pushUndo()
        // Copy slide XML verbatim (keeps p:timing, transitions, SmartArt, charts, extensions intact)
        modifiedSlides[xmlPath] = srcBytes.copyOf()
        // Strip notesSlide relationship on duplicate to avoid two slides sharing one notes part
        val relsDoc = PptxXml.parseDom(srcRelsBytes)
        PptxXml.removeRelationshipsByType(relsDoc, "/notesSlide")
        modifiedRels[relsPath] = PptxXml.serializeDom(relsDoc)
        structureChanged = true

        val insertAt = index + 1
        val updated = pres.slides.toMutableList()
        updated.add(
            insertAt,
            srcMeta.copy(index = insertAt, slideId = nextSlideId(), xmlPath = xmlPath, notesPath = null),
        )
        pres.replaceSlides(reindex(updated))
        return insertAt
    }

    fun deleteSlide(index: Int): Boolean {
        if (pres.slides.size <= 1 || index !in pres.slides.indices) return false
        pushUndo()
        val removed = pres.slides[index]
        deletedEntries.add(removed.xmlPath)
        deletedEntries.add(OoxmlPackage.relsPathFor(removed.xmlPath))
        modifiedSlides.remove(removed.xmlPath)
        modifiedRels.remove(OoxmlPackage.relsPathFor(removed.xmlPath))
        structureChanged = true
        val updated = pres.slides.toMutableList().apply { removeAt(index) }
        pres.replaceSlides(reindex(updated))
        return true
    }

    fun moveSlide(fromIndex: Int, toIndex: Int): Boolean {
        if (fromIndex !in pres.slides.indices || toIndex !in pres.slides.indices || fromIndex == toIndex) return false
        pushUndo()
        val updated = pres.slides.toMutableList()
        val item = updated.removeAt(fromIndex)
        updated.add(toIndex, item)
        structureChanged = true
        pres.replaceSlides(reindex(updated))
        return true
    }

    private fun reindex(list: List<PptxSlideMeta>): List<PptxSlideMeta> =
        list.mapIndexed { i, m -> m.copy(index = i) }
}

/**
 * Low-level OOXML DOM mutation, save-back writer, and blank `.pptx` template generator.
 */
object PptxXml {

    fun parseDom(bytes: ByteArray): Document {
        val factory = DocumentBuilderFactory.newInstance().apply {
            isNamespaceAware = true
            runCatching { setFeature("http://apache.org/xml/features/disallow-doctype-decl", true) }
        }
        return factory.newDocumentBuilder().parse(ByteArrayInputStream(bytes))
    }

    fun serializeDom(doc: Document): ByteArray {
        val tf = TransformerFactory.newInstance().newTransformer().apply {
            setOutputProperty(OutputKeys.ENCODING, "UTF-8")
            setOutputProperty(OutputKeys.STANDALONE, "yes")
            setOutputProperty(OutputKeys.INDENT, "no")
        }
        val out = ByteArrayOutputStream()
        tf.transform(DOMSource(doc), StreamResult(out))
        return out.toByteArray()
    }

    private fun nextShapeId(doc: Document): Int {
        var maxId = 1
        val all = doc.getElementsByTagNameNS(NS_P, "cNvPr")
        for (i in 0 until all.length) {
            val el = all.item(i) as? Element ?: continue
            el.getAttribute("id").toIntOrNull()?.let { if (it > maxId) maxId = it }
        }
        return maxId + 1
    }

    fun findShapeElement(doc: Document, shapeId: String): Element? {
        val tags = arrayOf("sp", "cxnSp", "pic", "grpSp", "graphicFrame")
        for (t in tags) {
            val nl = doc.getElementsByTagNameNS(NS_P, t)
            for (i in 0 until nl.length) {
                val el = nl.item(i) as? Element ?: continue
                val nv = el.findChildByLocal("nvSpPr")
                    ?: el.findChildByLocal("nvCxnSpPr")
                    ?: el.findChildByLocal("nvPicPr")
                    ?: el.findChildByLocal("nvGrpSpPr")
                    ?: el.findChildByLocal("nvGraphicFramePr")
                val id = nv?.findChildByLocal("cNvPr")?.getAttribute("id")
                if (id == shapeId) return el
            }
        }
        return null
    }

    fun setShapeAltText(doc: Document, shapeId: String, altText: String): Boolean {
        val el = findShapeElement(doc, shapeId) ?: return false
        val nv = el.findChildByLocal("nvSpPr")
            ?: el.findChildByLocal("nvCxnSpPr")
            ?: el.findChildByLocal("nvPicPr")
            ?: el.findChildByLocal("nvGrpSpPr")
            ?: el.findChildByLocal("nvGraphicFramePr")
            ?: return false
        val cNvPr = nv.findChildByLocal("cNvPr") ?: return false
        if (altText.isBlank()) {
            cNvPr.removeAttribute("descr")
        } else {
            cNvPr.setAttribute("descr", altText.trim())
        }
        return true
    }

    fun setShapeTransform(doc: Document, shapeId: String, x: Double, y: Double, cx: Double, cy: Double): Boolean {
        val el = findShapeElement(doc, shapeId) ?: return false
        val xfrm = when (el.localNameOrTag()) {
            "graphicFrame" -> el.findChildByLocal("xfrm")
            "grpSp" -> el.findChildByLocal("grpSpPr")?.findChildByLocal("xfrm")
            else -> el.findChildByLocal("spPr")?.findChildByLocal("xfrm")
        } ?: run {
            val parent = when (el.localNameOrTag()) {
                "graphicFrame" -> el
                "grpSp" -> el.findChildByLocal("grpSpPr") ?: doc.createElementNS(NS_P, "p:grpSpPr").also { el.appendChild(it) }
                else -> el.findChildByLocal("spPr") ?: doc.createElementNS(NS_P, "p:spPr").also { el.appendChild(it) }
            }
            doc.createElementNS(NS_A, "a:xfrm").also { parent.insertBefore(it, parent.firstChild) }
        }
        val off = xfrm.findChildByLocal("off") ?: doc.createElementNS(NS_A, "a:off").also { xfrm.appendChild(it) }
        val ext = xfrm.findChildByLocal("ext") ?: doc.createElementNS(NS_A, "a:ext").also { xfrm.appendChild(it) }
        off.setAttribute("x", x.roundToLong().toString())
        off.setAttribute("y", y.roundToLong().toString())
        ext.setAttribute("cx", cx.coerceAtLeast(12_700.0).roundToLong().toString())
        ext.setAttribute("cy", cy.coerceAtLeast(12_700.0).roundToLong().toString())
        return true
    }

    /**
     * Deletes a shape from the slide DOM AND strips every reference to its `spid`
     * from `<p:timing>` and `<p:bldLst>` so PowerPoint never shows a repair prompt.
     */
    fun deleteShapeAndCleanTiming(doc: Document, shapeId: String): Boolean {
        val el = findShapeElement(doc, shapeId) ?: return false
        el.parentNode?.removeChild(el)
        removeTimingReferences(doc, shapeId)
        return true
    }

    internal fun removeTimingReferences(doc: Document, shapeId: String) {
        val timingNodes = doc.getElementsByTagNameNS(NS_P, "timing")
        for (ti in 0 until timingNodes.length) {
            val timing = timingNodes.item(ti) as? Element ?: continue
            // 1. Remove any <p:spTgt spid="shapeId"/> and prune its enclosing effect <p:par>
            val targets = timing.getElementsByTagNameNS(NS_P, "spTgt")
            val toRemove = ArrayList<Element>()
            for (i in 0 until targets.length) {
                val tgt = targets.item(i) as? Element ?: continue
                if (tgt.getAttribute("spid") == shapeId) toRemove.add(tgt)
            }
            for (tgt in toRemove) {
                // Walk up to the nearest <p:par> representing this single effect
                var cur: Node? = tgt
                var effectPar: Element? = null
                while (cur != null && cur !== timing) {
                    if (cur is Element && cur.localNameOrTag() == "par") {
                        effectPar = cur
                        break
                    }
                    cur = cur.parentNode
                }
                if (effectPar != null) {
                    val parent = effectPar.parentNode
                    parent?.removeChild(effectPar)
                    pruneEmptyContainers(parent, timing)
                } else {
                    tgt.parentNode?.removeChild(tgt)
                }
            }
            // 2. Remove <p:bldP spid="shapeId"/> / <p:bldGraphic spid="shapeId"/> inside <p:bldLst>
            val bldLists = timing.getElementsByTagNameNS(NS_P, "bldLst")
            for (bi in 0 until bldLists.length) {
                val bldLst = bldLists.item(bi) as? Element ?: continue
                val children = bldLst.childNodes
                val drop = ArrayList<Node>()
                for (ci in 0 until children.length) {
                    val ch = children.item(ci) as? Element ?: continue
                    if (ch.getAttribute("spid") == shapeId) drop.add(ch)
                }
                drop.forEach { bldLst.removeChild(it) }
            }
        }
    }

    private fun pruneEmptyContainers(start: Node?, stopAt: Element) {
        var cur = start
        while (cur is Element && cur !== stopAt) {
            val local = cur.localNameOrTag()
            if (local == "childTnLst" || local == "par" || local == "cTn") {
                val hasElementChild = (0 until cur.childNodes.length).any { cur.childNodes.item(it) is Element }
                if (!hasElementChild) {
                    val next = cur.parentNode
                    next?.removeChild(cur)
                    cur = next
                    continue
                }
            }
            break
        }
    }

    fun updateShapeTextAndStyle(
        doc: Document,
        shapeId: String,
        newText: String,
        bold: Boolean?,
        italic: Boolean?,
        underline: Boolean?,
        fontSizePt: Float?,
        colorArgb: Int?,
        align: PptxTextAlign?,
        bullets: Boolean?,
    ): Boolean {
        val el = findShapeElement(doc, shapeId) ?: return false
        val txBody = el.findChildByLocal("txBody") ?: doc.createElementNS(NS_P, "p:txBody").also {
            doc.createElementNS(NS_A, "a:bodyPr").also { bp -> it.appendChild(bp) }
            doc.createElementNS(NS_A, "a:lstStyle").also { ls -> it.appendChild(ls) }
            el.appendChild(it)
        }

        // Preserve existing base run formatting from the first run if not explicitly overridden
        val firstP = txBody.findChildByLocal("p")
        val firstRPr = firstP?.findChildByLocal("r")?.findChildByLocal("rPr")
        val firstPPr = firstP?.findChildByLocal("pPr")
        val effBold = bold ?: firstRPr?.getAttribute("b")?.let { it == "1" || it == "true" } ?: false
        val effItalic = italic ?: firstRPr?.getAttribute("i")?.let { it == "1" || it == "true" } ?: false
        val effUnderline = underline ?: firstRPr?.getAttribute("u")?.let { it.isNotEmpty() && it != "none" } ?: false
        val effSize = fontSizePt ?: firstRPr?.getAttribute("sz")?.toFloatOrNull()?.div(100f)
        val effColorHex = colorArgb?.let { String.format("%06X", it and 0xFFFFFF) }
            ?: firstRPr?.findChildByLocal("solidFill")?.findChildByLocal("srgbClr")?.getAttribute("val")?.takeIf { it.isNotBlank() }
        val effAlign = align ?: when (firstPPr?.getAttribute("algn")) {
            "ctr" -> PptxTextAlign.CENTER
            "r" -> PptxTextAlign.RIGHT
            "just" -> PptxTextAlign.JUSTIFY
            else -> PptxTextAlign.LEFT
        }
        val effBullets = bullets ?: (firstPPr?.findChildByLocal("buChar") != null)

        // Remove existing <a:p> children while preserving <a:bodyPr> and <a:lstStyle>
        val oldPs = ArrayList<Node>()
        for (i in 0 until txBody.childNodes.length) {
            val n = txBody.childNodes.item(i)
            if (n is Element && n.localNameOrTag() == "p") oldPs.add(n)
        }
        oldPs.forEach { txBody.removeChild(it) }

        val lines = newText.split('\n')
        for (line in lines) {
            val p = doc.createElementNS(NS_A, "a:p")
            val pPr = doc.createElementNS(NS_A, "a:pPr")
            pPr.setAttribute(
                "algn",
                when (effAlign) {
                    PptxTextAlign.CENTER -> "ctr"
                    PptxTextAlign.RIGHT -> "r"
                    PptxTextAlign.JUSTIFY -> "just"
                    PptxTextAlign.DISTRIBUTED -> "dist"
                    PptxTextAlign.LEFT -> "l"
                },
            )
            if (effBullets) {
                val bu = doc.createElementNS(NS_A, "a:buChar")
                bu.setAttribute("char", "•")
                pPr.appendChild(bu)
            } else {
                pPr.appendChild(doc.createElementNS(NS_A, "a:buNone"))
            }
            p.appendChild(pPr)

            val r = doc.createElementNS(NS_A, "a:r")
            val rPr = doc.createElementNS(NS_A, "a:rPr")
            rPr.setAttribute("lang", "en-US")
            if (effBold) rPr.setAttribute("b", "1")
            if (effItalic) rPr.setAttribute("i", "1")
            if (effUnderline) rPr.setAttribute("u", "sng")
            if (effSize != null) rPr.setAttribute("sz", (effSize * 100f).roundToLong().coerceIn(600, 14_400).toString())
            if (effColorHex != null) {
                val sf = doc.createElementNS(NS_A, "a:solidFill")
                val srgb = doc.createElementNS(NS_A, "a:srgbClr")
                srgb.setAttribute("val", effColorHex)
                sf.appendChild(srgb)
                rPr.appendChild(sf)
            }
            r.appendChild(rPr)
            val t = doc.createElementNS(NS_A, "a:t")
            t.textContent = line
            r.appendChild(t)
            p.appendChild(r)
            txBody.appendChild(p)
        }
        return true
    }

    fun updateShapeColors(doc: Document, shapeId: String, fillArgb: Int?, lineArgb: Int?): Boolean {
        val el = findShapeElement(doc, shapeId) ?: return false
        val spPr = el.findChildByLocal("spPr") ?: doc.createElementNS(NS_P, "p:spPr").also { el.appendChild(it) }
        if (fillArgb != null) {
            removeDirectChildren(spPr, setOf("noFill", "solidFill", "gradFill", "pattFill", "blipFill", "grpFill"))
            if (fillArgb == 0) {
                spPr.appendChild(doc.createElementNS(NS_A, "a:noFill"))
            } else {
                val sf = doc.createElementNS(NS_A, "a:solidFill")
                val srgb = doc.createElementNS(NS_A, "a:srgbClr")
                srgb.setAttribute("val", String.format("%06X", fillArgb and 0xFFFFFF))
                sf.appendChild(srgb)
                val ln = spPr.findChildByLocal("ln")
                if (ln != null) spPr.insertBefore(sf, ln) else spPr.appendChild(sf)
            }
        }
        if (lineArgb != null) {
            spPr.findChildByLocal("ln")?.let { spPr.removeChild(it) }
            val ln = doc.createElementNS(NS_A, "a:ln")
            ln.setAttribute("w", "19050") // 1.5 pt
            if (lineArgb == 0) {
                ln.appendChild(doc.createElementNS(NS_A, "a:noFill"))
            } else {
                val sf = doc.createElementNS(NS_A, "a:solidFill")
                val srgb = doc.createElementNS(NS_A, "a:srgbClr")
                srgb.setAttribute("val", String.format("%06X", lineArgb and 0xFFFFFF))
                sf.appendChild(srgb)
                ln.appendChild(sf)
            }
            spPr.appendChild(ln)
        }
        return true
    }

    fun setSlideBackground(doc: Document, colorArgb: Int) {
        val cSld = doc.documentElement.findChildByLocal("cSld") ?: return
        cSld.findChildByLocal("bg")?.let { cSld.removeChild(it) }
        val bg = doc.createElementNS(NS_P, "p:bg")
        val bgPr = doc.createElementNS(NS_P, "p:bgPr")
        val sf = doc.createElementNS(NS_A, "a:solidFill")
        val srgb = doc.createElementNS(NS_A, "a:srgbClr")
        srgb.setAttribute("val", String.format("%06X", colorArgb and 0xFFFFFF))
        sf.appendChild(srgb)
        bgPr.appendChild(sf)
        bgPr.appendChild(doc.createElementNS(NS_A, "a:effectLst"))
        bg.appendChild(bgPr)
        val spTree = cSld.findChildByLocal("spTree")
        if (spTree != null) cSld.insertBefore(bg, spTree) else cSld.appendChild(bg)
    }

    fun insertAutoShape(
        doc: Document,
        presetGeom: String,
        fillArgb: Int?,
        lineArgb: Int?,
        x: Double,
        y: Double,
        cx: Double,
        cy: Double,
        text: String?,
        namePrefix: String,
    ): String {
        val spTree = doc.documentElement.findChildByLocal("cSld")?.findChildByLocal("spTree") ?: return ""
        val id = nextShapeId(doc).toString()
        val sp = doc.createElementNS(NS_P, "p:sp")

        val nvSpPr = doc.createElementNS(NS_P, "p:nvSpPr")
        val cNvPr = doc.createElementNS(NS_P, "p:cNvPr").apply {
            setAttribute("id", id)
            setAttribute("name", "$namePrefix $id")
        }
        nvSpPr.appendChild(cNvPr)
        val cNvSpPr = doc.createElementNS(NS_P, "p:cNvSpPr")
        if (text != null && fillArgb == null) cNvSpPr.setAttribute("txBox", "1")
        nvSpPr.appendChild(cNvSpPr)
        nvSpPr.appendChild(doc.createElementNS(NS_P, "p:nvPr"))
        sp.appendChild(nvSpPr)

        val spPr = doc.createElementNS(NS_P, "p:spPr")
        val xfrm = doc.createElementNS(NS_A, "a:xfrm")
        xfrm.appendChild(doc.createElementNS(NS_A, "a:off").apply {
            setAttribute("x", x.roundToLong().toString())
            setAttribute("y", y.roundToLong().toString())
        })
        xfrm.appendChild(doc.createElementNS(NS_A, "a:ext").apply {
            setAttribute("cx", cx.roundToLong().toString())
            setAttribute("cy", cy.roundToLong().toString())
        })
        spPr.appendChild(xfrm)
        val prst = doc.createElementNS(NS_A, "a:prstGeom").apply {
            setAttribute("prst", presetGeom)
            appendChild(doc.createElementNS(NS_A, "a:avLst"))
        }
        spPr.appendChild(prst)
        if (fillArgb != null) {
            val sf = doc.createElementNS(NS_A, "a:solidFill")
            sf.appendChild(doc.createElementNS(NS_A, "a:srgbClr").apply {
                setAttribute("val", String.format("%06X", fillArgb and 0xFFFFFF))
            })
            spPr.appendChild(sf)
        } else {
            spPr.appendChild(doc.createElementNS(NS_A, "a:noFill"))
        }
        if (lineArgb != null) {
            val ln = doc.createElementNS(NS_A, "a:ln").apply { setAttribute("w", "19050") }
            val sf = doc.createElementNS(NS_A, "a:solidFill")
            sf.appendChild(doc.createElementNS(NS_A, "a:srgbClr").apply {
                setAttribute("val", String.format("%06X", lineArgb and 0xFFFFFF))
            })
            ln.appendChild(sf)
            spPr.appendChild(ln)
        }
        sp.appendChild(spPr)

        if (text != null) {
            val txBody = doc.createElementNS(NS_P, "p:txBody")
            txBody.appendChild(doc.createElementNS(NS_A, "a:bodyPr").apply {
                setAttribute("wrap", "square")
                setAttribute("anchor", "ctr")
            })
            txBody.appendChild(doc.createElementNS(NS_A, "a:lstStyle"))
            val p = doc.createElementNS(NS_A, "a:p")
            p.appendChild(doc.createElementNS(NS_A, "a:pPr").apply { setAttribute("algn", "ctr") })
            val r = doc.createElementNS(NS_A, "a:r")
            val rPr = doc.createElementNS(NS_A, "a:rPr").apply {
                setAttribute("lang", "en-US")
                setAttribute("sz", "2400")
            }
            val sf = doc.createElementNS(NS_A, "a:solidFill")
            sf.appendChild(doc.createElementNS(NS_A, "a:srgbClr").apply { setAttribute("val", "1E293B") })
            rPr.appendChild(sf)
            r.appendChild(rPr)
            r.appendChild(doc.createElementNS(NS_A, "a:t").apply { textContent = text })
            p.appendChild(r)
            txBody.appendChild(p)
            sp.appendChild(txBody)
        }

        spTree.appendChild(sp)
        return id
    }

    fun insertTable(doc: Document, rows: Int, cols: Int, x: Double, y: Double, cx: Double, cy: Double): String {
        val spTree = doc.documentElement.findChildByLocal("cSld")?.findChildByLocal("spTree") ?: return ""
        val id = nextShapeId(doc).toString()
        val gf = doc.createElementNS(NS_P, "p:graphicFrame")
        val nv = doc.createElementNS(NS_P, "p:nvGraphicFramePr")
        nv.appendChild(doc.createElementNS(NS_P, "p:cNvPr").apply {
            setAttribute("id", id)
            setAttribute("name", "Table $id")
        })
        nv.appendChild(doc.createElementNS(NS_P, "p:cNvGraphicFramePr"))
        nv.appendChild(doc.createElementNS(NS_P, "p:nvPr"))
        gf.appendChild(nv)

        val xfrm = doc.createElementNS(NS_P, "p:xfrm")
        xfrm.appendChild(doc.createElementNS(NS_A, "a:off").apply {
            setAttribute("x", x.roundToLong().toString())
            setAttribute("y", y.roundToLong().toString())
        })
        xfrm.appendChild(doc.createElementNS(NS_A, "a:ext").apply {
            setAttribute("cx", cx.roundToLong().toString())
            setAttribute("cy", cy.roundToLong().toString())
        })
        gf.appendChild(xfrm)

        val graphic = doc.createElementNS(NS_A, "a:graphic")
        val graphicData = doc.createElementNS(NS_A, "a:graphicData").apply {
            setAttribute("uri", "http://schemas.openxmlformats.org/drawingml/2006/table")
        }
        val tbl = doc.createElementNS(NS_A, "a:tbl")
        tbl.appendChild(doc.createElementNS(NS_A, "a:tblPr").apply {
            setAttribute("firstRow", "1")
            setAttribute("bandRow", "1")
        })
        val tblGrid = doc.createElementNS(NS_A, "a:tblGrid")
        val colW = (cx / cols).roundToLong()
        repeat(cols) {
            tblGrid.appendChild(doc.createElementNS(NS_A, "a:gridCol").apply { setAttribute("w", colW.toString()) })
        }
        tbl.appendChild(tblGrid)
        val rowH = (cy / rows).roundToLong()
        for (r in 0 until rows) {
            val tr = doc.createElementNS(NS_A, "a:tr").apply { setAttribute("h", rowH.toString()) }
            for (c in 0 until cols) {
                val tc = doc.createElementNS(NS_A, "a:tc")
                val txBody = doc.createElementNS(NS_A, "a:txBody")
                txBody.appendChild(doc.createElementNS(NS_A, "a:bodyPr"))
                txBody.appendChild(doc.createElementNS(NS_A, "a:lstStyle"))
                val p = doc.createElementNS(NS_A, "a:p")
                val run = doc.createElementNS(NS_A, "a:r")
                run.appendChild(doc.createElementNS(NS_A, "a:rPr").apply {
                    setAttribute("sz", "1600")
                    if (r == 0) setAttribute("b", "1")
                })
                run.appendChild(doc.createElementNS(NS_A, "a:t").apply {
                    textContent = if (r == 0) "Header ${c + 1}" else "Cell"
                })
                p.appendChild(run)
                txBody.appendChild(p)
                tc.appendChild(txBody)
                tc.appendChild(doc.createElementNS(NS_A, "a:tcPr"))
                tr.appendChild(tc)
            }
            tbl.appendChild(tr)
        }
        graphicData.appendChild(tbl)
        graphic.appendChild(graphicData)
        gf.appendChild(graphic)
        spTree.appendChild(gf)
        return id
    }

    fun insertPicture(doc: Document, rId: String, x: Double, y: Double, cx: Double, cy: Double, name: String): String {
        val spTree = doc.documentElement.findChildByLocal("cSld")?.findChildByLocal("spTree") ?: return ""
        val id = nextShapeId(doc).toString()
        val pic = doc.createElementNS(NS_P, "p:pic")
        val nv = doc.createElementNS(NS_P, "p:nvPicPr")
        nv.appendChild(doc.createElementNS(NS_P, "p:cNvPr").apply {
            setAttribute("id", id)
            setAttribute("name", name)
        })
        nv.appendChild(doc.createElementNS(NS_P, "p:cNvPicPr"))
        nv.appendChild(doc.createElementNS(NS_P, "p:nvPr"))
        pic.appendChild(nv)

        val blipFill = doc.createElementNS(NS_P, "p:blipFill")
        blipFill.appendChild(doc.createElementNS(NS_A, "a:blip").apply {
            setAttributeNS(NS_R, "r:embed", rId)
        })
        val stretch = doc.createElementNS(NS_A, "a:stretch")
        stretch.appendChild(doc.createElementNS(NS_A, "a:fillRect"))
        blipFill.appendChild(stretch)
        pic.appendChild(blipFill)

        val spPr = doc.createElementNS(NS_P, "p:spPr")
        val xfrm = doc.createElementNS(NS_A, "a:xfrm")
        xfrm.appendChild(doc.createElementNS(NS_A, "a:off").apply {
            setAttribute("x", x.roundToLong().toString())
            setAttribute("y", y.roundToLong().toString())
        })
        xfrm.appendChild(doc.createElementNS(NS_A, "a:ext").apply {
            setAttribute("cx", cx.roundToLong().toString())
            setAttribute("cy", cy.roundToLong().toString())
        })
        spPr.appendChild(xfrm)
        spPr.appendChild(doc.createElementNS(NS_A, "a:prstGeom").apply {
            setAttribute("prst", "rect")
            appendChild(doc.createElementNS(NS_A, "a:avLst"))
        })
        pic.appendChild(spPr)
        spTree.appendChild(pic)
        return id
    }

    fun addRelationship(relsDoc: Document, type: String, target: String): String {
        val root = relsDoc.documentElement
        var maxNum = 0
        val nl = root.childNodes
        for (i in 0 until nl.length) {
            val el = nl.item(i) as? Element ?: continue
            val id = el.getAttribute("Id")
            id.removePrefix("rId").toIntOrNull()?.let { if (it > maxNum) maxNum = it }
        }
        val rId = "rId${maxNum + 1}"
        val rel = relsDoc.createElementNS(NS_REL_PKG, "Relationship").apply {
            setAttribute("Id", rId)
            setAttribute("Type", type)
            setAttribute("Target", target)
        }
        root.appendChild(rel)
        return rId
    }

    fun removeRelationshipsByType(relsDoc: Document, typeSuffix: String) {
        val root = relsDoc.documentElement
        val drop = ArrayList<Node>()
        for (i in 0 until root.childNodes.length) {
            val el = root.childNodes.item(i) as? Element ?: continue
            if (el.getAttribute("Type").endsWith(typeSuffix)) drop.add(el)
        }
        drop.forEach { root.removeChild(it) }
    }

    fun createBlankSlideDom(slideWidthEmu: Long, slideHeightEmu: Long): Document {
        val xml = """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<p:sld xmlns:a="$NS_A" xmlns:r="$NS_R" xmlns:p="$NS_P">
  <p:cSld>
    <p:bg><p:bgPr><a:solidFill><a:srgbClr val="FFFFFF"/></a:solidFill><a:effectLst/></p:bgPr></p:bg>
    <p:spTree>
      <p:nvGrpSpPr><p:cNvPr id="1" name=""/><p:cNvGrpSpPr/><p:nvPr/></p:nvGrpSpPr>
      <p:grpSpPr><a:xfrm><a:off x="0" y="0"/><a:ext cx="0" cy="0"/><a:chOff x="0" y="0"/><a:chExt cx="0" cy="0"/></a:xfrm></p:grpSpPr>
    </p:spTree>
  </p:cSld>
  <p:clrMapOvr><a:masterClrMapping/></p:clrMapOvr>
</p:sld>"""
        return parseDom(xml.toByteArray(Charsets.UTF_8))
    }

    fun createMinimalNotesDom(): Document {
        val xml = """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<p:notes xmlns:a="$NS_A" xmlns:r="$NS_R" xmlns:p="$NS_P">
  <p:cSld><p:spTree>
    <p:nvGrpSpPr><p:cNvPr id="1" name=""/><p:cNvGrpSpPr/><p:nvPr/></p:nvGrpSpPr>
    <p:grpSpPr><a:xfrm><a:off x="0" y="0"/><a:ext cx="0" cy="0"/><a:chOff x="0" y="0"/><a:chExt cx="0" cy="0"/></a:xfrm></p:grpSpPr>
    <p:sp>
      <p:nvSpPr><p:cNvPr id="2" name="Notes"/><p:cNvSpPr/><p:nvPr><p:ph type="body" idx="1"/></p:nvPr></p:nvSpPr>
      <p:spPr/>
      <p:txBody><a:bodyPr/><a:lstStyle/><a:p><a:r><a:t></a:t></a:r></a:p></p:txBody>
    </p:sp>
  </p:spTree></p:cSld>
</p:notes>"""
        return parseDom(xml.toByteArray(Charsets.UTF_8))
    }

    fun setNotesBodyText(notesDoc: Document, text: String) {
        val spTree = notesDoc.documentElement.findChildByLocal("cSld")?.findChildByLocal("spTree") ?: return
        val bodySp = (0 until spTree.childNodes.length)
            .mapNotNull { spTree.childNodes.item(it) as? Element }
            .firstOrNull {
                it.localNameOrTag() == "sp" &&
                    it.findChildByLocal("nvSpPr")?.findChildByLocal("nvPr")?.findChildByLocal("ph")?.getAttribute("type") == "body"
            } ?: return
        val txBody = bodySp.findChildByLocal("txBody") ?: return
        val oldPs = ArrayList<Node>()
        for (i in 0 until txBody.childNodes.length) {
            val n = txBody.childNodes.item(i)
            if (n is Element && n.localNameOrTag() == "p") oldPs.add(n)
        }
        oldPs.forEach { txBody.removeChild(it) }
        for (line in text.split('\n')) {
            val p = notesDoc.createElementNS(NS_A, "a:p")
            val r = notesDoc.createElementNS(NS_A, "a:r")
            r.appendChild(notesDoc.createElementNS(NS_A, "a:t").apply { textContent = line })
            p.appendChild(r)
            txBody.appendChild(p)
        }
    }

    /**
     * Saves the presentation by streaming the original zip entry-by-entry and splicing only
     * modified/added/deleted parts. Every chart, SmartArt, animation, transition, and extension
     * on untouched slides is carried through byte-for-byte.
     */
    suspend fun saveToFile(sourceFile: File, destFile: File, session: PptxEditorSession): Result<File> =
        withContext(Dispatchers.IO) {
            runCatching { saveToFileSync(sourceFile, destFile, session) }
        }

    fun saveToFileSync(sourceFile: File, destFile: File, session: PptxEditorSession): File {
        val replacements = LinkedHashMap<String, ByteArray>()
        replacements.putAll(session.getAllModifiedSlides())
        replacements.putAll(session.getAllModifiedRels())
        replacements.putAll(session.getAllModifiedNotes())
        replacements.putAll(session.getAllAddedMedia())

        val deleted = session.getDeletedEntries()

        if (session.hasStructureChanges()) {
            val presBytes = readZipEntryBytes(sourceFile, "ppt/presentation.xml")
                ?: error("Missing ppt/presentation.xml")
            val presRelsBytes = readZipEntryBytes(sourceFile, "ppt/_rels/presentation.xml.rels")
                ?: error("Missing ppt/_rels/presentation.xml.rels")
            val ctBytes = readZipEntryBytes(sourceFile, "[Content_Types].xml")
                ?: error("Missing [Content_Types].xml")

            val presDoc = parseDom(presBytes)
            val presRelsDoc = parseDom(presRelsBytes)
            val ctDoc = parseDom(ctBytes)

            // Rebuild sldIdLst & slide relationships cleanly while preserving non-slide rels
            removeRelationshipsByType(presRelsDoc, "/slide")
            val presRoot = presDoc.documentElement
            val sldIdLst = presRoot.findChildByLocal("sldIdLst")
                ?: presDoc.createElementNS(NS_P, "p:sldIdLst").also { presRoot.appendChild(it) }
            while (sldIdLst.firstChild != null) sldIdLst.removeChild(sldIdLst.firstChild)

            for (meta in session.pres.slides) {
                val target = meta.xmlPath.removePrefix("ppt/")
                val rId = addRelationship(presRelsDoc, REL_TYPE_SLIDE, target)
                val sldIdEl = presDoc.createElementNS(NS_P, "p:sldId").apply {
                    setAttribute("id", meta.slideId.toString())
                    setAttributeNS(NS_R, "r:id", rId)
                }
                sldIdLst.appendChild(sldIdEl)
                ensureContentTypeOverride(ctDoc, "/${meta.xmlPath}", CT_SLIDE)
            }
            for (np in session.getAllModifiedNotes().keys) {
                ensureContentTypeOverride(ctDoc, "/$np", CT_NOTES)
            }
            for (mediaPath in session.getAllAddedMedia().keys) {
                val ext = mediaPath.substringAfterLast('.').lowercase()
                val mime = when (ext) {
                    "jpg", "jpeg" -> "image/jpeg"
                    "webp" -> "image/webp"
                    "gif" -> "image/gif"
                    else -> "image/png"
                }
                ensureDefaultContentType(ctDoc, ext, mime)
            }

            replacements["ppt/presentation.xml"] = serializeDom(presDoc)
            replacements["ppt/_rels/presentation.xml.rels"] = serializeDom(presRelsDoc)
            replacements["[Content_Types].xml"] = serializeDom(ctDoc)
        }

        val written = HashSet<String>()
        ZipFile(sourceFile).use { zip ->
            ZipOutputStream(destFile.outputStream().buffered()).use { zos ->
                val entries = zip.entries()
                while (entries.hasMoreElements()) {
                    val entry = entries.nextElement()
                    val name = entry.name
                    if (name in deleted) continue
                    val outEntry = ZipEntry(name)
                    zos.putNextEntry(outEntry)
                    val rep = replacements[name]
                    if (rep != null) {
                        zos.write(rep)
                    } else {
                        zip.getInputStream(entry).use { it.copyTo(zos) }
                    }
                    zos.closeEntry()
                    written.add(name)
                }
                // Write brand-new entries (added slides, rels, notes, media)
                for ((name, bytes) in replacements) {
                    if (name in written || name in deleted) continue
                    zos.putNextEntry(ZipEntry(name))
                    zos.write(bytes)
                    zos.closeEntry()
                }
            }
        }
        return destFile
    }

    private fun ensureContentTypeOverride(ctDoc: Document, partName: String, contentType: String) {
        val root = ctDoc.documentElement
        for (i in 0 until root.childNodes.length) {
            val el = root.childNodes.item(i) as? Element ?: continue
            if (el.localNameOrTag() == "Override" && el.getAttribute("PartName") == partName) return
        }
        root.appendChild(ctDoc.createElementNS(NS_CT, "Override").apply {
            setAttribute("PartName", partName)
            setAttribute("ContentType", contentType)
        })
    }

    private fun ensureDefaultContentType(ctDoc: Document, ext: String, contentType: String) {
        val root = ctDoc.documentElement
        for (i in 0 until root.childNodes.length) {
            val el = root.childNodes.item(i) as? Element ?: continue
            if (el.localNameOrTag() == "Default" && el.getAttribute("Extension").equals(ext, ignoreCase = true)) return
        }
        root.insertBefore(
            ctDoc.createElementNS(NS_CT, "Default").apply {
                setAttribute("Extension", ext)
                setAttribute("ContentType", contentType)
            },
            root.firstChild,
        )
    }

    /** Creates a minimal valid blank OOXML `.pptx` file (16:9 widescreen, 1 slide). */
    fun createBlankPptx(destFile: File): File {
        val parts = linkedMapOf(
            "[Content_Types].xml" to """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<Types xmlns="$NS_CT">
  <Default Extension="rels" ContentType="application/vnd.openxmlformats-package.relationships+xml"/>
  <Default Extension="xml" ContentType="application/xml"/>
  <Override PartName="/ppt/presentation.xml" ContentType="application/vnd.openxmlformats-officedocument.presentationml.presentation.main+xml"/>
  <Override PartName="/ppt/slideMasters/slideMaster1.xml" ContentType="application/vnd.openxmlformats-officedocument.presentationml.slideMaster+xml"/>
  <Override PartName="/ppt/slideLayouts/slideLayout1.xml" ContentType="application/vnd.openxmlformats-officedocument.presentationml.slideLayout+xml"/>
  <Override PartName="/ppt/theme/theme1.xml" ContentType="application/vnd.openxmlformats-officedocument.theme+xml"/>
  <Override PartName="/ppt/slides/slide1.xml" ContentType="$CT_SLIDE"/>
</Types>""",
            "_rels/.rels" to """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<Relationships xmlns="$NS_REL_PKG">
  <Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/officeDocument" Target="ppt/presentation.xml"/>
</Relationships>""",
            "ppt/presentation.xml" to """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<p:presentation xmlns:a="$NS_A" xmlns:r="$NS_R" xmlns:p="$NS_P">
  <p:sldMasterIdLst><p:sldMasterId id="2147483648" r:id="rId1"/></p:sldMasterIdLst>
  <p:sldIdLst><p:sldId id="256" r:id="rId2"/></p:sldIdLst>
  <p:sldSz cx="${PptxUnits.DEFAULT_SLIDE_CX}" cy="${PptxUnits.DEFAULT_SLIDE_CY}"/>
  <p:notesSz cx="${PptxUnits.DEFAULT_SLIDE_CY}" cy="${PptxUnits.DEFAULT_SLIDE_CX}"/>
</p:presentation>""",
            "ppt/_rels/presentation.xml.rels" to """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<Relationships xmlns="$NS_REL_PKG">
  <Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/slideMaster" Target="slideMasters/slideMaster1.xml"/>
  <Relationship Id="rId2" Type="$REL_TYPE_SLIDE" Target="slides/slide1.xml"/>
  <Relationship Id="rId3" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/theme" Target="theme/theme1.xml"/>
</Relationships>""",
            "ppt/slideMasters/slideMaster1.xml" to """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<p:sldMaster xmlns:a="$NS_A" xmlns:r="$NS_R" xmlns:p="$NS_P">
  <p:cSld><p:bg><p:bgRef idx="1001"><a:schemeClr val="bg1"/></p:bgRef></p:bg><p:spTree>
    <p:nvGrpSpPr><p:cNvPr id="1" name=""/><p:cNvGrpSpPr/><p:nvPr/></p:nvGrpSpPr>
    <p:grpSpPr><a:xfrm><a:off x="0" y="0"/><a:ext cx="0" cy="0"/><a:chOff x="0" y="0"/><a:chExt cx="0" cy="0"/></a:xfrm></p:grpSpPr>
  </p:spTree></p:cSld>
  <p:clrMap bg1="lt1" tx1="dk1" bg2="lt2" tx2="dk2" accent1="accent1" accent2="accent2" accent3="accent3" accent4="accent4" accent5="accent5" accent6="accent6" hlink="hlink" folHlink="folHlink"/>
  <p:sldLayoutIdLst><p:sldLayoutId id="2147483649" r:id="rId1"/></p:sldLayoutIdLst>
</p:sldMaster>""",
            "ppt/slideMasters/_rels/slideMaster1.xml.rels" to """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<Relationships xmlns="$NS_REL_PKG">
  <Relationship Id="rId1" Type="$REL_TYPE_SLIDE_LAYOUT" Target="../slideLayouts/slideLayout1.xml"/>
  <Relationship Id="rId2" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/theme" Target="../theme/theme1.xml"/>
</Relationships>""",
            "ppt/slideLayouts/slideLayout1.xml" to """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<p:sldLayout xmlns:a="$NS_A" xmlns:r="$NS_R" xmlns:p="$NS_P" type="blank" preserve="1">
  <p:cSld name="Blank"><p:spTree>
    <p:nvGrpSpPr><p:cNvPr id="1" name=""/><p:cNvGrpSpPr/><p:nvPr/></p:nvGrpSpPr>
    <p:grpSpPr><a:xfrm><a:off x="0" y="0"/><a:ext cx="0" cy="0"/><a:chOff x="0" y="0"/><a:chExt cx="0" cy="0"/></a:xfrm></p:grpSpPr>
  </p:spTree></p:cSld>
  <p:clrMapOvr><a:masterClrMapping/></p:clrMapOvr>
</p:sldLayout>""",
            "ppt/slideLayouts/_rels/slideLayout1.xml.rels" to """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<Relationships xmlns="$NS_REL_PKG">
  <Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/slideMaster" Target="../slideMasters/slideMaster1.xml"/>
</Relationships>""",
            "ppt/theme/theme1.xml" to """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<a:theme xmlns:a="$NS_A" name="Dox Theme">
  <a:themeElements>
    <a:clrScheme name="Dox">
      <a:dk1><a:srgbClr val="0F172A"/></a:dk1><a:lt1><a:srgbClr val="FFFFFF"/></a:lt1>
      <a:dk2><a:srgbClr val="334155"/></a:dk2><a:lt2><a:srgbClr val="F1F5F9"/></a:lt2>
      <a:accent1><a:srgbClr val="2563EB"/></a:accent1><a:accent2><a:srgbClr val="EA580C"/></a:accent2>
      <a:accent3><a:srgbClr val="16A34A"/></a:accent3><a:accent4><a:srgbClr val="CA8A04"/></a:accent4>
      <a:accent5><a:srgbClr val="7C3AED"/></a:accent5><a:accent6><a:srgbClr val="0891B2"/></a:accent6>
      <a:hlink><a:srgbClr val="2563EB"/></a:hlink><a:folHlink><a:srgbClr val="7C3AED"/></a:folHlink>
    </a:clrScheme>
    <a:fontScheme name="Dox">
      <a:majorFont><a:latin typeface="Calibri Light"/><a:ea typeface=""/><a:cs typeface=""/></a:majorFont>
      <a:minorFont><a:latin typeface="Calibri"/><a:ea typeface=""/><a:cs typeface=""/></a:minorFont>
    </a:fontScheme>
    <a:fmtScheme name="Dox"><a:fillStyleLst/><a:lnStyleLst/><a:effectStyleLst/><a:bgFillStyleLst/></a:fmtScheme>
  </a:themeElements>
</a:theme>""",
            "ppt/slides/slide1.xml" to """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<p:sld xmlns:a="$NS_A" xmlns:r="$NS_R" xmlns:p="$NS_P">
  <p:cSld>
    <p:bg><p:bgPr><a:solidFill><a:srgbClr val="FFFFFF"/></a:solidFill><a:effectLst/></p:bgPr></p:bg>
    <p:spTree>
      <p:nvGrpSpPr><p:cNvPr id="1" name=""/><p:cNvGrpSpPr/><p:nvPr/></p:nvGrpSpPr>
      <p:grpSpPr><a:xfrm><a:off x="0" y="0"/><a:ext cx="0" cy="0"/><a:chOff x="0" y="0"/><a:chExt cx="0" cy="0"/></a:xfrm></p:grpSpPr>
      <p:sp>
        <p:nvSpPr><p:cNvPr id="2" name="Title 1"/><p:cNvSpPr txBox="1"/><p:nvPr/></p:nvSpPr>
        <p:spPr><a:xfrm><a:off x="914400" y="2286000"/><a:ext cx="10363200" cy="1200000"/></a:xfrm><a:prstGeom prst="rect"><a:avLst/></a:prstGeom><a:noFill/></p:spPr>
        <p:txBody><a:bodyPr wrap="square" anchor="ctr"/><a:lstStyle/>
          <a:p><a:pPr algn="ctr"/><a:r><a:rPr lang="en-US" sz="4400" b="1"><a:solidFill><a:srgbClr val="0F172A"/></a:solidFill></a:rPr><a:t>Untitled Presentation</a:t></a:r></a:p>
        </p:txBody>
      </p:sp>
    </p:spTree>
  </p:cSld>
  <p:clrMapOvr><a:masterClrMapping/></p:clrMapOvr>
</p:sld>""",
            "ppt/slides/_rels/slide1.xml.rels" to """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<Relationships xmlns="$NS_REL_PKG">
  <Relationship Id="rId1" Type="$REL_TYPE_SLIDE_LAYOUT" Target="../slideLayouts/slideLayout1.xml"/>
</Relationships>""",
        )
        ZipOutputStream(destFile.outputStream().buffered()).use { zos ->
            for ((name, xml) in parts) {
                zos.putNextEntry(ZipEntry(name))
                zos.write(xml.toByteArray(Charsets.UTF_8))
                zos.closeEntry()
            }
        }
        return destFile
    }

    private fun removeDirectChildren(parent: Element, localNames: Set<String>) {
        val drop = ArrayList<Node>()
        for (i in 0 until parent.childNodes.length) {
            val n = parent.childNodes.item(i)
            if (n is Element && n.localNameOrTag() in localNames) drop.add(n)
        }
        drop.forEach { parent.removeChild(it) }
    }
}

private fun readZipEntryBytes(file: File, entryName: String): ByteArray? = runCatching {
    ZipFile(file).use { zip ->
        val entry = zip.getEntry(entryName) ?: return@use null
        zip.getInputStream(entry).use { it.readBytes() }
    }
}.getOrNull()

private fun Element.findChildByLocal(localName: String): Element? {
    for (i in 0 until childNodes.length) {
        val n = childNodes.item(i)
        if (n is Element && n.localNameOrTag() == localName) return n
    }
    return null
}
