package com.bhuvan.dox.ui.reader

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.pdf.PdfRenderer
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.util.LruCache
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import com.tom_roush.pdfbox.multipdf.PDFMergerUtility
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDPage
import com.tom_roush.pdfbox.pdmodel.PDPageContentStream
import com.tom_roush.pdfbox.pdmodel.common.PDRectangle
import com.tom_roush.pdfbox.pdmodel.font.PDType1Font
import com.tom_roush.pdfbox.pdmodel.graphics.state.PDExtendedGraphicsState
import com.tom_roush.pdfbox.text.PDFTextStripper
import com.tom_roush.pdfbox.text.TextPosition
import com.tom_roush.pdfbox.util.Matrix
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.math.max
import kotlin.math.min

/**
 * Handles PDF rendering via Android's [PdfRenderer] and text extraction + PDF editing/saving
 * via PdfBox-Android on a scratch working file.
 */
class PdfDocumentEngine(context: Context) {

    private val appContext = context.applicationContext
    private val renderMutex = Mutex()
    @Volatile private var pdfBoxReady = false

    private var workingFile: File? = null
    private var pfd: ParcelFileDescriptor? = null
    private var renderer: PdfRenderer? = null

    private val pageCache = object : LruCache<String, Bitmap>(MAX_CACHE_BYTES) {
        override fun sizeOf(key: String, value: Bitmap): Int = value.byteCount
    }

    /**
     * Loads a SAF PDF URI into a local working file (creating a blank 1-page PDF if the file is
     * newly created and 0 bytes), then opens [PdfRenderer] and returns page metadata.
     */
    suspend fun open(uri: Uri): Result<List<PdfPageMeta>> = withContext(Dispatchers.IO) {
        runCatching {
            if (!pdfBoxReady) {
                PDFBoxResourceLoader.init(appContext)
                pdfBoxReady = true
            }
            close()
            val temp = File.createTempFile("dox_pdf_", ".pdf", appContext.cacheDir)
            DocumentIo.copyUriToFile(appContext, uri, temp).getOrThrow()
            if (temp.length() == 0L) {
                createBlankPdf(temp)
            }
            workingFile = temp
            openRendererFromFile(temp)
        }
    }

    /** Re-opens [PdfRenderer] on the current [workingFile] after a structural edit or save. */
    private suspend fun reloadRenderer(): List<PdfPageMeta> = withContext(Dispatchers.IO) {
        val file = workingFile ?: error("No PDF loaded.")
        closeRendererOnly()
        pageCache.evictAll()
        openRendererFromFile(file)
    }

    private fun openRendererFromFile(file: File): List<PdfPageMeta> {
        val descriptor = ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
        val pdfRenderer = PdfRenderer(descriptor)
        pfd = descriptor
        renderer = pdfRenderer

        return (0 until pdfRenderer.pageCount).map { index ->
            pdfRenderer.openPage(index).use { page ->
                PdfPageMeta(
                    index = index,
                    widthPx = page.width.coerceAtLeast(1),
                    heightPx = page.height.coerceAtLeast(1),
                )
            }
        }
    }

    /** Renders [pageIndex] into an ARGB_8888 bitmap scaled cleanly to [targetWidthPx]. */
    suspend fun renderPage(pageIndex: Int, targetWidthPx: Int): Bitmap? = withContext(Dispatchers.IO) {
        val clampedWidth = targetWidthPx.coerceIn(180, 2400)
        val key = "${pageIndex}_$clampedWidth"
        pageCache.get(key)?.let { return@withContext it }

        renderMutex.withLock {
            pageCache.get(key)?.let { return@withContext it }
            val currentRenderer = renderer ?: return@withContext null
            if (pageIndex !in 0 until currentRenderer.pageCount) return@withContext null

            currentRenderer.openPage(pageIndex).use { page ->
                val scale = clampedWidth.toFloat() / page.width.coerceAtLeast(1)
                val height = (page.height * scale).toInt().coerceAtLeast(1)
                val bmp = Bitmap.createBitmap(clampedWidth, height, Bitmap.Config.ARGB_8888)
                bmp.eraseColor(Color.WHITE)
                page.render(bmp, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                pageCache.put(key, bmp)
                bmp
            }
        }
    }

    /** Extracts text, character bounds, and editable text blocks for every page. */
    suspend fun extractTextIndex(): List<PdfPageTextIndex> = withContext(Dispatchers.IO) {
        val file = workingFile ?: return@withContext emptyList()
        runCatching {
            PDDocument.load(file).use { doc ->
                val count = doc.numberOfPages
                var nextBlockId = 1L
                (0 until count).map { pageIndex ->
                    val page = doc.getPage(pageIndex)
                    val crop = page.cropBox ?: page.mediaBox
                    val rotation = ((page.rotation % 360) + 360) % 360
                    val displayW = if (rotation == 90 || rotation == 270) crop.height else crop.width
                    val displayH = if (rotation == 90 || rotation == 270) crop.width else crop.height

                    val chars = StringBuilder()
                    val bounds = mutableListOf<PdfNormRect?>()
                    val rawBlocks = mutableListOf<PdfTextBlock>()

                    val stripper = object : PDFTextStripper() {
                        override fun writeString(text: String?, textPositions: MutableList<TextPosition>?) {
                            if (text.isNullOrEmpty() || textPositions.isNullOrEmpty()) return
                            val positions = textPositions
                            var blockMinLeft = 1f
                            var blockMinTop = 1f
                            var blockMaxRight = 0f
                            var blockMaxBottom = 0f
                            var hasGlyphBounds = false
                            var fontSum = 0f
                            var fontCount = 0

                            text.forEachIndexed { idx, ch ->
                                chars.append(ch)
                                val pos = positions.getOrNull(idx) ?: positions.lastOrNull()
                                if (pos != null && displayW > 0f && displayH > 0f && !ch.isWhitespace()) {
                                    val left = (pos.xDirAdj / displayW).coerceIn(0f, 1f)
                                    val right = ((pos.xDirAdj + pos.widthDirAdj) / displayW).coerceIn(left, 1f)
                                    val glyphH = pos.heightDir.takeIf { it > 0f } ?: pos.fontSizeInPt.coerceAtLeast(8f)
                                    val top = ((pos.yDirAdj - glyphH) / displayH).coerceIn(0f, 1f)
                                    val bottom = ((pos.yDirAdj + glyphH * 0.25f) / displayH).coerceIn(top, 1f)
                                    val rect = PdfNormRect(left, top, right, bottom)
                                    bounds += rect

                                    blockMinLeft = min(blockMinLeft, left)
                                    blockMinTop = min(blockMinTop, top)
                                    blockMaxRight = max(blockMaxRight, right)
                                    blockMaxBottom = max(blockMaxBottom, bottom)
                                    hasGlyphBounds = true
                                    fontSum += pos.fontSizeInPt.takeIf { it > 0f } ?: glyphH
                                    fontCount++
                                } else {
                                    bounds += null
                                }
                            }

                            val trimmed = text.trim()
                            if (trimmed.isNotEmpty() && hasGlyphBounds) {
                                val avgFont = if (fontCount > 0) fontSum / fontCount else 11f
                                val candidateRect = PdfNormRect(
                                    blockMinLeft,
                                    blockMinTop,
                                    blockMaxRight,
                                    blockMaxBottom,
                                )
                                val prev = rawBlocks.lastOrNull()
                                val sameLine = prev != null &&
                                    kotlin.math.abs(prev.bounds.top - candidateRect.top) < 0.015f &&
                                    (candidateRect.left - prev.bounds.right) in -0.02f..0.035f
                                if (sameLine && prev != null) {
                                    rawBlocks[rawBlocks.lastIndex] = prev.copy(
                                        text = "${prev.text} $trimmed",
                                        bounds = PdfNormRect(
                                            min(prev.bounds.left, candidateRect.left),
                                            min(prev.bounds.top, candidateRect.top),
                                            max(prev.bounds.right, candidateRect.right),
                                            max(prev.bounds.bottom, candidateRect.bottom),
                                        ),
                                    )
                                } else {
                                    rawBlocks += PdfTextBlock(
                                        id = nextBlockId++,
                                        pageIndex = pageIndex,
                                        text = trimmed,
                                        bounds = candidateRect,
                                        fontSizePt = avgFont.coerceIn(7f, 36f),
                                    )
                                }
                            }
                        }

                        override fun writeLineSeparator() {
                            chars.append('\n')
                            bounds += null
                        }

                        override fun writeWordSeparator() {
                            chars.append(' ')
                            bounds += null
                        }
                    }
                    stripper.startPage = pageIndex + 1
                    stripper.endPage = pageIndex + 1
                    stripper.getText(doc)

                    PdfPageTextIndex(
                        pageIndex = pageIndex,
                        text = chars.toString(),
                        charBounds = bounds,
                        textBlocks = rawBlocks,
                    )
                }
            }
        }.getOrDefault(emptyList())
    }

    /** Commits all live annotations onto the working PDF file. */
    suspend fun flattenAnnotations(annotations: List<PdfAnnotation>): Result<List<PdfPageMeta>> =
        withContext(Dispatchers.IO) {
            runCatching {
                val file = workingFile ?: error("No PDF loaded.")
                if (annotations.isNotEmpty()) {
                    val tempOut = File.createTempFile("dox_pdf_out_", ".pdf", appContext.cacheDir)
                    PDDocument.load(file).use { doc ->
                        val byPage = annotations.groupBy { it.pageIndex }
                        byPage.forEach { (pageIdx, pageAnnotations) ->
                            if (pageIdx in 0 until doc.numberOfPages) {
                                val page = doc.getPage(pageIdx)
                                drawAnnotationsOnPage(doc, page, pageAnnotations)
                            }
                        }
                        doc.save(tempOut)
                    }
                    tempOut.copyTo(file, overwrite = true)
                    tempOut.delete()
                }
                reloadRenderer()
            }
        }

    /** Writes annotations (if any) and streams the resulting PDF to [destUri]. */
    suspend fun saveToUri(destUri: Uri, annotations: List<PdfAnnotation>): Result<List<PdfPageMeta>> =
        withContext(Dispatchers.IO) {
            runCatching {
                val file = workingFile ?: error("No PDF loaded.")
                val pages = if (annotations.isNotEmpty()) {
                    flattenAnnotations(annotations).getOrThrow()
                } else {
                    reloadRenderer()
                }
                DocumentIo.copyFileToUri(appContext, file, destUri).getOrThrow()
                pages
            }
        }

    /** Rotates a page by 90 degrees clockwise. */
    suspend fun rotatePage(pageIndex: Int): Result<List<PdfPageMeta>> = mutateDocument { doc ->
        if (pageIndex in 0 until doc.numberOfPages) {
            val page = doc.getPage(pageIndex)
            page.rotation = (page.rotation + 90) % 360
        }
    }

    /** Deletes [pageIndex] (refuses if it is the last remaining page). */
    suspend fun deletePage(pageIndex: Int): Result<List<PdfPageMeta>> = mutateDocument { doc ->
        check(doc.numberOfPages > 1) { "Cannot delete the only page in a PDF." }
        if (pageIndex in 0 until doc.numberOfPages) {
            doc.removePage(pageIndex)
        }
    }

    /** Moves page [fromIndex] to [toIndex]. */
    suspend fun movePage(fromIndex: Int, toIndex: Int): Result<List<PdfPageMeta>> =
        withContext(Dispatchers.IO) {
            runCatching {
                val file = workingFile ?: error("No PDF loaded.")
                val tempOut = File.createTempFile("dox_pdf_reorder_", ".pdf", appContext.cacheDir)
                PDDocument.load(file).use { doc ->
                    val count = doc.numberOfPages
                    require(fromIndex in 0 until count && toIndex in 0 until count)
                    val pages = (0 until count).map { doc.getPage(it) }.toMutableList()
                    val moved = pages.removeAt(fromIndex)
                    pages.add(toIndex, moved)

                    PDDocument().use { reordered ->
                        pages.forEach { reordered.addPage(it) }
                        reordered.save(tempOut)
                    }
                }
                tempOut.copyTo(file, overwrite = true)
                tempOut.delete()
                reloadRenderer()
            }
        }

    /** Appends a new blank A4 page at the end of the PDF. */
    suspend fun addBlankPage(): Result<List<PdfPageMeta>> = mutateDocument { doc ->
        doc.addPage(PDPage(PDRectangle.A4))
    }

    /** Appends all pages from [otherPdfUri] onto the end of the current PDF. */
    suspend fun mergePdf(otherPdfUri: Uri): Result<List<PdfPageMeta>> = withContext(Dispatchers.IO) {
        runCatching {
            val file = workingFile ?: error("No PDF loaded.")
            val extraFile = File.createTempFile("dox_pdf_merge_in_", ".pdf", appContext.cacheDir)
            val tempOut = File.createTempFile("dox_pdf_merge_out_", ".pdf", appContext.cacheDir)
            try {
                DocumentIo.copyUriToFile(appContext, otherPdfUri, extraFile).getOrThrow()
                val merger = PDFMergerUtility()
                merger.addSource(file)
                merger.addSource(extraFile)
                merger.destinationFileName = tempOut.absolutePath
                merger.mergeDocuments(null)
                tempOut.copyTo(file, overwrite = true)
            } finally {
                extraFile.delete()
                tempOut.delete()
            }
            reloadRenderer()
        }
    }

    private suspend fun mutateDocument(block: (PDDocument) -> Unit): Result<List<PdfPageMeta>> =
        withContext(Dispatchers.IO) {
            runCatching {
                val file = workingFile ?: error("No PDF loaded.")
                val tempOut = File.createTempFile("dox_pdf_mut_", ".pdf", appContext.cacheDir)
                PDDocument.load(file).use { doc ->
                    block(doc)
                    doc.save(tempOut)
                }
                tempOut.copyTo(file, overwrite = true)
                tempOut.delete()
                reloadRenderer()
            }
        }

    private fun drawAnnotationsOnPage(
        doc: PDDocument,
        page: PDPage,
        annotations: List<PdfAnnotation>,
    ) {
        val crop = page.cropBox ?: page.mediaBox
        val rotation = ((page.rotation % 360) + 360) % 360
        val displayW = if (rotation == 90 || rotation == 270) crop.height else crop.width
        val displayH = if (rotation == 90 || rotation == 270) crop.width else crop.height

        PDPageContentStream(doc, page, PDPageContentStream.AppendMode.APPEND, true, true).use { cs ->
            annotations.forEach { ann ->
                when (ann) {
                    is PdfAnnotation.InkStroke -> {
                        if (ann.points.size >= 2) {
                            cs.saveGraphicsState()
                            if (ann.isHighlight) {
                                val gs = PDExtendedGraphicsState().apply {
                                    nonStrokingAlphaConstant = 0.35f
                                    strokingAlphaConstant = 0.35f
                                }
                                cs.setGraphicsStateParameters(gs)
                            }
                            val r = Color.red(ann.colorArgb) / 255f
                            val g = Color.green(ann.colorArgb) / 255f
                            val b = Color.blue(ann.colorArgb) / 255f
                            cs.setStrokingColor(r, g, b)
                            cs.setLineCapStyle(1) // round cap
                            cs.setLineJoinStyle(1) // round join
                            cs.setLineWidth((ann.widthNorm * displayW).coerceAtLeast(1f))

                            val first = normToPdfUserSpace(ann.points.first(), crop, rotation)
                            cs.moveTo(first.first, first.second)
                            for (i in 1 until ann.points.size) {
                                val pt = normToPdfUserSpace(ann.points[i], crop, rotation)
                                cs.lineTo(pt.first, pt.second)
                            }
                            cs.stroke()
                            cs.restoreGraphicsState()
                        }
                    }

                    is PdfAnnotation.TextNote -> {
                        val safeText = ann.text
                            .replace("\r\n", "\n")
                            .split('\n')
                        val fontSizePt = (ann.fontSizeNorm * displayH).coerceIn(8f, 48f)
                        val r = Color.red(ann.colorArgb) / 255f
                        val g = Color.green(ann.colorArgb) / 255f
                        val b = Color.blue(ann.colorArgb) / 255f

                        cs.saveGraphicsState()
                        cs.setNonStrokingColor(r, g, b)
                        cs.setFont(PDType1Font.HELVETICA_BOLD, fontSizePt)
                        safeText.forEachIndexed { lineIdx, line ->
                            val lineNormY = (ann.y + (lineIdx * (fontSizePt * 1.25f) / displayH))
                                .coerceIn(0f, 0.99f)
                            val (pdfX, pdfY) = normToPdfUserSpace(
                                PdfNormPoint(ann.x, lineNormY),
                                crop,
                                rotation,
                            )
                            cs.beginText()
                            val matrix = if (rotation == 0) {
                                Matrix.getTranslateInstance(pdfX, pdfY)
                            } else {
                                Matrix.getRotateInstance(
                                    Math.toRadians(rotation.toDouble()),
                                    pdfX,
                                    pdfY,
                                )
                            }
                            cs.setTextMatrix(matrix)
                            cs.showText(sanitizeWinAnsi(line))
                            cs.endText()
                        }
                        cs.restoreGraphicsState()
                    }

                    is PdfAnnotation.TextEdit -> {
                        val padX = (2f / displayW).coerceAtLeast(0.002f)
                        val padY = (2f / displayH).coerceAtLeast(0.002f)
                        val left = (ann.bounds.left - padX).coerceIn(0f, 1f)
                        val top = (ann.bounds.top - padY).coerceIn(0f, 1f)
                        val right = (ann.bounds.right + padX).coerceIn(left, 1f)
                        val bottom = (ann.bounds.bottom + padY).coerceIn(top, 1f)

                        val p1 = normToPdfUserSpace(PdfNormPoint(left, top), crop, rotation)
                        val p2 = normToPdfUserSpace(PdfNormPoint(right, bottom), crop, rotation)
                        val rectX = min(p1.first, p2.first)
                        val rectY = min(p1.second, p2.second)
                        val rectW = kotlin.math.abs(p2.first - p1.first)
                        val rectH = kotlin.math.abs(p2.second - p1.second)

                        cs.saveGraphicsState()
                        cs.setNonStrokingColor(1f, 1f, 1f)
                        cs.addRect(rectX, rectY, rectW, rectH)
                        cs.fill()

                        if (ann.newText.isNotEmpty()) {
                            val fontSizePt = ann.fontSizePt.coerceIn(7f, 36f)
                            val r = Color.red(ann.colorArgb) / 255f
                            val g = Color.green(ann.colorArgb) / 255f
                            val b = Color.blue(ann.colorArgb) / 255f
                            cs.setNonStrokingColor(r, g, b)
                            cs.setFont(PDType1Font.HELVETICA, fontSizePt)

                            val lines = ann.newText.replace("\r\n", "\n").split('\n')
                            val baselineNormY = (ann.bounds.bottom - (fontSizePt * 0.18f) / displayH)
                                .coerceIn(ann.bounds.top, 0.99f)
                            lines.forEachIndexed { lineIdx, line ->
                                val lineY = (baselineNormY + (lineIdx * (fontSizePt * 1.2f) / displayH))
                                    .coerceIn(0f, 0.99f)
                                val (pdfX, pdfY) = normToPdfUserSpace(
                                    PdfNormPoint(ann.bounds.left, lineY),
                                    crop,
                                    rotation,
                                )
                                cs.beginText()
                                val matrix = if (rotation == 0) {
                                    Matrix.getTranslateInstance(pdfX, pdfY)
                                } else {
                                    Matrix.getRotateInstance(
                                        Math.toRadians(rotation.toDouble()),
                                        pdfX,
                                        pdfY,
                                    )
                                }
                                cs.setTextMatrix(matrix)
                                cs.showText(sanitizeWinAnsi(line))
                                cs.endText()
                            }
                        }
                        cs.restoreGraphicsState()
                    }
                }
            }
        }
    }

    private fun normToPdfUserSpace(
        point: PdfNormPoint,
        crop: PDRectangle,
        rotation: Int,
    ): Pair<Float, Float> {
        val llx = crop.lowerLeftX
        val lly = crop.lowerLeftY
        val w = crop.width
        val h = crop.height
        return when (rotation) {
            90 -> (llx + point.y * w) to (lly + point.x * h)
            180 -> (llx + (1f - point.x) * w) to (lly + point.y * h)
            270 -> (llx + (1f - point.y) * w) to (lly + (1f - point.x) * h)
            else -> (llx + point.x * w) to (lly + (1f - point.y) * h)
        }
    }

    /** Type1 Helvetica supports WinAnsi; replace unsupported glyphs cleanly so PDFBox never throws. */
    private fun sanitizeWinAnsi(input: String): String = buildString {
        for (ch in input) {
            append(if (ch.code in 32..255) ch else '?')
        }
    }

    private fun createBlankPdf(file: File) {
        PDDocument().use { doc ->
            doc.addPage(PDPage(PDRectangle.A4))
            doc.save(file)
        }
    }

    private fun closeRendererOnly() {
        runCatching { renderer?.close() }
        runCatching { pfd?.close() }
        renderer = null
        pfd = null
    }

    fun close() {
        closeRendererOnly()
        pageCache.evictAll()
        workingFile?.delete()
        workingFile = null
    }

    private companion object {
        const val MAX_CACHE_BYTES = 28 * 1024 * 1024 // 28 MB bitmap cache
    }
}

/** Searches across extracted per-page text indexes and merges consecutive character bounds into rects. */
fun searchPdfPages(
    pages: List<PdfPageTextIndex>,
    query: String,
    caseSensitive: Boolean,
): List<PdfSearchMatch> {
    if (query.isEmpty() || pages.isEmpty()) return emptyList()
    val results = mutableListOf<PdfSearchMatch>()
    for (page in pages) {
        val text = page.text
        var idx = 0
        while (idx <= text.length - query.length) {
            val found = text.indexOf(query, startIndex = idx, ignoreCase = !caseSensitive)
            if (found < 0) break
            val end = found + query.length
            val charRects = (found until end).mapNotNull { page.charBounds.getOrNull(it) }
            val mergedRects = mergeLineRects(charRects)
            val snippetStart = (found - 18).coerceAtLeast(0)
            val snippetEnd = (end + 18).coerceAtMost(text.length)
            val snippet = text.substring(snippetStart, snippetEnd).replace('\n', ' ').trim()
            results += PdfSearchMatch(
                pageIndex = page.pageIndex,
                rects = mergedRects,
                snippet = snippet,
            )
            idx = end.coerceAtLeast(found + 1)
        }
    }
    return results
}

private fun mergeLineRects(rects: List<PdfNormRect>): List<PdfNormRect> {
    if (rects.isEmpty()) return emptyList()
    val merged = mutableListOf<PdfNormRect>()
    var current = rects.first()
    for (i in 1 until rects.size) {
        val next = rects[i]
        val sameLine = kotlin.math.abs(current.top - next.top) < 0.025f
        if (sameLine) {
            current = PdfNormRect(
                left = min(current.left, next.left),
                top = min(current.top, next.top),
                right = max(current.right, next.right),
                bottom = max(current.bottom, next.bottom),
            )
        } else {
            merged += current
            current = next
        }
    }
    merged += current
    return merged
}
