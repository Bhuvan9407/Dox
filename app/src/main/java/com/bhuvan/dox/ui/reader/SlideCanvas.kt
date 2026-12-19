package com.bhuvan.dox.ui.reader

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.DashPathEffect
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Shader
import android.util.LruCache
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * Downsampled image decoder & LRU bitmap cache for PowerPoint embedded media.
 * Keeps memory bounded even on image-heavy 100-slide decks.
 */
class PptxMediaCache(private val sourcePath: String, maxKb: Int = 24 * 1024) {
    private val cache = object : LruCache<String, Bitmap>(maxKb) {
        override fun sizeOf(key: String, value: Bitmap): Int = value.byteCount / 1024
    }
    var sessionProvider: (() -> PptxEditorSession?)? = null

    fun getBitmap(mediaPath: String, targetW: Int, targetH: Int): Bitmap? {
        cache.get(mediaPath)?.let { return it }
        return runCatching {
            val bytes = sessionProvider?.invoke()?.getAddedMediaBytes(mediaPath)
                ?: OoxmlPackage(File(sourcePath)).use { pkg -> pkg.readBytes(mediaPath) }
                ?: return null
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
            var sample = 1
            val reqW = targetW.coerceAtLeast(256)
            val reqH = targetH.coerceAtLeast(256)
            while (bounds.outWidth / (sample * 2) >= reqW && bounds.outHeight / (sample * 2) >= reqH) {
                sample *= 2
            }
            val opts = BitmapFactory.Options().apply { inSampleSize = sample }
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts)?.also {
                cache.put(mediaPath, it)
            }
        }.getOrNull()
    }

    fun evictAll() = cache.evictAll()
}

/**
 * Single native `android.graphics.Canvas` slide renderer serving:
 * - Vertical slide list
 * - Filmstrip thumbnails (LRU cached)
 * - Fullscreen `PresentMode`
 * - Android `PdfDocument` export
 * - PNG export
 */
object SlideRenderer {

    fun renderSlideToBitmap(
        pres: PptxPresentation,
        slide: PptxSlide,
        widthPx: Int,
        heightPx: Int,
        typefaceCache: OfficeTypefaceCache,
        mediaCache: PptxMediaCache,
        hiddenShapeIds: Set<String> = emptySet(),
    ): Bitmap {
        val bmp = Bitmap.createBitmap(widthPx.coerceAtLeast(1), heightPx.coerceAtLeast(1), Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        renderSlide(canvas, pres, slide, widthPx.toFloat(), heightPx.toFloat(), typefaceCache, mediaCache, hiddenShapeIds)
        return bmp
    }

    fun renderSlide(
        canvas: Canvas,
        pres: PptxPresentation,
        slide: PptxSlide,
        widthPx: Float,
        heightPx: Float,
        typefaceCache: OfficeTypefaceCache,
        mediaCache: PptxMediaCache,
        hiddenShapeIds: Set<String> = emptySet(),
    ) {
        val emuToPxX = widthPx / pres.slideWidthEmu.coerceAtLeast(1L).toFloat()
        val emuToPxY = heightPx / pres.slideHeightEmu.coerceAtLeast(1L).toFloat()
        val emuToPx = min(emuToPxX, emuToPxY)

        val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
        val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
        val path = Path()

        // Background
        applyFill(canvas, fillPaint, slide.background, 0f, 0f, widthPx, heightPx, mediaCache) {
            canvas.drawRect(0f, 0f, widthPx, heightPx, fillPaint)
        }

        // Shapes
        for (shape in slide.shapes) {
            if (shape.id.isNotEmpty() && shape.id in hiddenShapeIds) continue
            drawShape(
                canvas = canvas,
                shape = shape,
                coordScaleX = emuToPx,
                coordScaleY = emuToPx,
                emuToPx = emuToPx,
                typefaceCache = typefaceCache,
                mediaCache = mediaCache,
                fillPaint = fillPaint,
                strokePaint = strokePaint,
                path = path,
                hiddenShapeIds = hiddenShapeIds,
            )
        }
    }

    /**
     * Hit-tests a normalized slide coordinate `(normX, normY in 0..1)` in reverse z-order
     * (front-most shape first), descending into groups with [groupChildScale].
     */
    fun hitTestShape(
        pres: PptxPresentation,
        slide: PptxSlide,
        normX: Float,
        normY: Float,
    ): PptxShape? {
        val sx = normX * pres.slideWidthEmu.toFloat()
        val sy = normY * pres.slideHeightEmu.toFloat()
        return hitTestList(slide.shapes, sx, sy, 1.0, 1.0)
    }

    private fun hitTestList(
        shapes: List<PptxShape>,
        px: Float,
        py: Float,
        scaleX: Double,
        scaleY: Double,
    ): PptxShape? {
        for (i in shapes.lastIndex downTo 0) {
            val s = shapes[i]
            val t = s.transform
            val l = (t.x * scaleX).toFloat()
            val top = (t.y * scaleY).toFloat()
            val w = (t.cx * scaleX).toFloat()
            val h = (t.cy * scaleY).toFloat()
            val hit = px in l..(l + w) && py in top..(top + h)
            if (hit) {
                if (s is PptxShape.GroupShape) {
                    val csx = if (t.chExtX > 0.0 && w > 0f) w / t.chExtX else scaleX
                    val csy = if (t.chExtY > 0.0 && h > 0f) h / t.chExtY else scaleY
                    val inner = hitTestList(
                        s.children,
                        px - l + (t.chOffX * csx).toFloat(),
                        py - top + (t.chOffY * csy).toFloat(),
                        csx,
                        csy,
                    )
                    if (inner != null) return s // Return top-level group so editing moves/deletes cleanly
                }
                return s
            }
        }
        return null
    }

    /**
     * Computes child pixel-per-unit scale factors for an OOXML `p:grpSp`.
     * Keeps [parentScaleX]/[parentScaleY] when `chExt` is absent or non-positive.
     *
     * Crucially, this is NOT applied via `Canvas.scale`, because legacy PowerPoint groups
     * frequently carry tiny `chExt` values (1/576" coordinates) producing 1,000x–4,000x ratios
     * where `a:ln/@w`, font sizes, dashes, and shadows must remain in slide-space EMU.
     */
    internal fun groupChildScale(
        groupPixelW: Float,
        groupPixelH: Float,
        chExtX: Double,
        chExtY: Double,
        parentScaleX: Float,
        parentScaleY: Float,
    ): Pair<Float, Float> {
        val sx = if (chExtX > 0.0 && groupPixelW > 0f) (groupPixelW / chExtX).toFloat() else parentScaleX
        val sy = if (chExtY > 0.0 && groupPixelH > 0f) (groupPixelH / chExtY).toFloat() else parentScaleY
        return sx to sy
    }

    private fun drawShape(
        canvas: Canvas,
        shape: PptxShape,
        coordScaleX: Float,
        coordScaleY: Float,
        emuToPx: Float,
        typefaceCache: OfficeTypefaceCache,
        mediaCache: PptxMediaCache,
        fillPaint: Paint,
        strokePaint: Paint,
        path: Path,
        hiddenShapeIds: Set<String> = emptySet(),
    ) {
        if (shape.id.isNotEmpty() && shape.id in hiddenShapeIds) return
        val t = shape.transform
        val x = (t.x * coordScaleX).toFloat()
        val y = (t.y * coordScaleY).toFloat()
        val w = (t.cx * coordScaleX).toFloat()
        val h = (t.cy * coordScaleY).toFloat()

        canvas.save()
        canvas.translate(x, y)
        if (t.rotDeg != 0f || t.flipH || t.flipV) {
            canvas.translate(w / 2f, h / 2f)
            if (t.rotDeg != 0f) canvas.rotate(t.rotDeg)
            if (t.flipH || t.flipV) canvas.scale(if (t.flipH) -1f else 1f, if (t.flipV) -1f else 1f)
            canvas.translate(-w / 2f, -h / 2f)
        }

        when (shape) {
            is PptxShape.GroupShape -> {
                val (childScaleX, childScaleY) = groupChildScale(
                    groupPixelW = w,
                    groupPixelH = h,
                    chExtX = t.chExtX,
                    chExtY = t.chExtY,
                    parentScaleX = coordScaleX,
                    parentScaleY = coordScaleY,
                )
                canvas.save()
                canvas.translate(
                    (-t.chOffX * childScaleX).toFloat(),
                    (-t.chOffY * childScaleY).toFloat(),
                )
                for (child in shape.children) {
                    drawShape(
                        canvas = canvas,
                        shape = child,
                        coordScaleX = childScaleX,
                        coordScaleY = childScaleY,
                        emuToPx = emuToPx,
                        typefaceCache = typefaceCache,
                        mediaCache = mediaCache,
                        fillPaint = fillPaint,
                        strokePaint = strokePaint,
                        path = path,
                        hiddenShapeIds = hiddenShapeIds,
                    )
                }
                canvas.restore()
            }

            is PptxShape.SmartArtShape -> {
                if (shape.cachedShapes.isNotEmpty()) {
                    for (child in shape.cachedShapes) {
                        drawShape(
                            canvas = canvas,
                            shape = child,
                            coordScaleX = coordScaleX,
                            coordScaleY = coordScaleY,
                            emuToPx = emuToPx,
                            typefaceCache = typefaceCache,
                            mediaCache = mediaCache,
                            fillPaint = fillPaint,
                            strokePaint = strokePaint,
                            path = path,
                            hiddenShapeIds = hiddenShapeIds,
                        )
                    }
                }
            }

            is PptxShape.AutoShape -> {
                if (shape.glow != null) {
                    val g = shape.glow
                    val blur = (g.radiusEmu * emuToPx).toFloat().coerceIn(2f, 36f)
                    fillPaint.setShadowLayer(blur, 0f, 0f, g.colorArgb)
                } else if (shape.shadow != null) {
                    val s = shape.shadow
                    val rad = s.dirDeg * PI / 180.0
                    val dx = (cos(rad) * s.distEmu * emuToPx).toFloat()
                    val dy = (sin(rad) * s.distEmu * emuToPx).toFloat()
                    val blur = (s.blurRadEmu * emuToPx).toFloat().coerceIn(0f, 32f)
                    fillPaint.setShadowLayer(blur, dx, dy, s.colorArgb)
                } else {
                    fillPaint.clearShadowLayer()
                }

                if (shape.customPaths.isNotEmpty()) {
                    for (cp in shape.customPaths) {
                        PresetGeometry.buildCustomPath(cp, w, h, path)
                        if (cp.fill && shape.fill !is PptxFill.None) {
                            applyFill(canvas, fillPaint, shape.fill, 0f, 0f, w, h, mediaCache) {
                                canvas.drawPath(path, fillPaint)
                            }
                        }
                        if (cp.stroke && shape.line.isVisible) {
                            drawLineStroke(canvas, strokePaint, path, shape.line, emuToPx, shape.isConnector || shape.presetGeom == "line", w, h)
                        }
                    }
                } else {
                    PresetGeometry.buildPath(shape.presetGeom, w, h, shape.adjusts, path)
                    if (!shape.isConnector && shape.fill !is PptxFill.None) {
                        applyFill(canvas, fillPaint, shape.fill, 0f, 0f, w, h, mediaCache) {
                            canvas.drawPath(path, fillPaint)
                        }
                    }
                    if (shape.line.isVisible) {
                        drawLineStroke(canvas, strokePaint, path, shape.line, emuToPx, shape.isConnector || shape.presetGeom == "line", w, h)
                    }
                }
                fillPaint.clearShadowLayer()

                shape.reflection?.let { refl ->
                    drawReflectionOverlay(canvas, path, shape.fill, w, h, emuToPx, refl)
                }

                shape.textBody?.let { body ->
                    PptxTextLayout.drawTextBody(canvas, body, w, h, emuToPx, typefaceCache)
                }
            }

            is PptxShape.PictureShape -> {
                val bmp = mediaCache.getBitmap(shape.mediaPath, w.roundToInt(), h.roundToInt())
                if (bmp != null) {
                    val srcL = (bmp.width * shape.cropL).roundToInt().coerceIn(0, (bmp.width - 1).coerceAtLeast(0))
                    val srcT = (bmp.height * shape.cropT).roundToInt().coerceIn(0, (bmp.height - 1).coerceAtLeast(0))
                    val srcR = (bmp.width * (1f - shape.cropR)).roundToInt().coerceIn(srcL + 1, bmp.width.coerceAtLeast(1))
                    val srcB = (bmp.height * (1f - shape.cropB)).roundToInt().coerceIn(srcT + 1, bmp.height.coerceAtLeast(1))
                    val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).apply {
                        alpha = (shape.alpha * 255f).roundToInt().coerceIn(0, 255)
                        shape.glow?.let { g ->
                            setShadowLayer((g.radiusEmu * emuToPx).toFloat().coerceIn(2f, 36f), 0f, 0f, g.colorArgb)
                        }
                    }
                    canvas.save()
                    if (shape.presetGeom != "rect") {
                        PresetGeometry.buildPath(shape.presetGeom, w, h, emptyMap(), path)
                        canvas.clipPath(path)
                    }
                    canvas.drawBitmap(bmp, Rect(srcL, srcT, srcR, srcB), RectF(0f, 0f, w, h), paint)
                    canvas.restore()

                    shape.reflection?.let { refl ->
                        val reflH = (h * 0.35f).coerceAtLeast(8f)
                        val dist = (refl.distEmu * emuToPx).toFloat().coerceAtLeast(0f)
                        canvas.save()
                        canvas.translate(0f, h + dist + h)
                        canvas.scale(1f, -1f)
                        canvas.clipRect(0f, h - reflH, w, h)
                        val rp = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).apply {
                            alpha = (refl.startAlpha * 0.55f * 255f).roundToInt().coerceIn(0, 255)
                        }
                        canvas.drawBitmap(bmp, Rect(srcL, srcT, srcR, srcB), RectF(0f, 0f, w, h), rp)
                        canvas.restore()
                    }
                } else {
                    drawPlaceholderBox(canvas, w, h, "Image", shape.name.ifBlank { "Missing media" }, emuToPx)
                }
                if (shape.line.isVisible) {
                    PresetGeometry.buildPath(shape.presetGeom, w, h, emptyMap(), path)
                    drawLineStroke(canvas, strokePaint, path, shape.line, emuToPx, false, w, h)
                }
            }

            is PptxShape.TableShape -> drawTable(canvas, shape.table, emuToPx, typefaceCache, mediaCache, fillPaint, strokePaint)

            is PptxShape.ChartShape -> drawChart(canvas, shape.chart, w, h, emuToPx, typefaceCache)

            is PptxShape.PlaceholderShape -> drawPlaceholderBox(canvas, w, h, shape.kind, shape.label, emuToPx)
        }

        canvas.restore()
    }

    private fun drawTable(
        canvas: Canvas,
        table: PptxTable,
        emuToPx: Float,
        typefaceCache: OfficeTypefaceCache,
        mediaCache: PptxMediaCache,
        fillPaint: Paint,
        strokePaint: Paint,
    ) {
        val colCount = table.colWidthsEmu.size
        if (colCount == 0 || table.rows.isEmpty()) return
        val colX = FloatArray(colCount + 1)
        var accX = 0f
        for (c in 0 until colCount) {
            colX[c] = accX
            accX += (table.colWidthsEmu[c] * emuToPx).toFloat()
        }
        colX[colCount] = accX

        val rowY = FloatArray(table.rows.size + 1)
        var accY = 0f
        for (r in table.rows.indices) {
            rowY[r] = accY
            accY += (table.rows[r].heightEmu * emuToPx).toFloat()
        }
        rowY[table.rows.size] = accY

        for (r in table.rows.indices) {
            val row = table.rows[r]
            for (c in row.cells.indices) {
                if (c >= colCount) break
                val cell = row.cells[c]
                if (cell.hMerge || cell.vMerge) continue
                val cEnd = (c + cell.gridSpan).coerceAtMost(colCount)
                val rEnd = (r + cell.rowSpan).coerceAtMost(table.rows.size)
                val x0 = colX[c]
                val x1 = colX[cEnd]
                val y0 = rowY[r]
                val y1 = rowY[rEnd]
                val cw = x1 - x0
                val ch = y1 - y0

                if (cell.fill !is PptxFill.None) {
                    applyFill(canvas, fillPaint, cell.fill, x0, y0, x1, y1, mediaCache) {
                        canvas.drawRect(x0, y0, x1, y1, fillPaint)
                    }
                }
                fun drawEdge(line: PptxLine, lx0: Float, ly0: Float, lx1: Float, ly1: Float) {
                    if (!line.isVisible) return
                    val color = (line.fill as? PptxFill.Solid)?.colorArgb ?: 0xFFCBD5E1.toInt()
                    strokePaint.color = color
                    strokePaint.strokeWidth = max(0.75f, (line.widthEmu * emuToPx).toFloat())
                    strokePaint.pathEffect = null
                    canvas.drawLine(lx0, ly0, lx1, ly1, strokePaint)
                }
                drawEdge(cell.borderT, x0, y0, x1, y0)
                drawEdge(cell.borderB, x0, y1, x1, y1)
                drawEdge(cell.borderL, x0, y0, x0, y1)
                drawEdge(cell.borderR, x1, y0, x1, y1)

                cell.textBody?.let { tb ->
                    val adjusted = tb.copy(
                        anchor = cell.anchor,
                        insetLeftEmu = cell.insetLeftEmu,
                        insetRightEmu = cell.insetRightEmu,
                        insetTopEmu = cell.insetTopEmu,
                        insetBottomEmu = cell.insetBottomEmu,
                    )
                    canvas.save()
                    canvas.translate(x0, y0)
                    PptxTextLayout.drawTextBody(canvas, adjusted, cw, ch, emuToPx, typefaceCache, clipToBounds = true)
                    canvas.restore()
                }
            }
        }
    }

    private fun drawReflectionOverlay(
        canvas: Canvas,
        path: Path,
        fill: PptxFill,
        w: Float,
        h: Float,
        emuToPx: Float,
        refl: PptxReflection,
    ) {
        val baseColor = when (fill) {
            is PptxFill.Solid -> fill.colorArgb
            is PptxFill.Gradient -> fill.stops.lastOrNull()?.second ?: return
            else -> return
        }
        val dist = (refl.distEmu * emuToPx).toFloat().coerceAtLeast(0f)
        val reflH = (h * 0.35f).coerceAtLeast(6f)
        val startA = (refl.startAlpha * 0.55f * 255f).roundToInt().coerceIn(0, 255)
        val topColor = (baseColor and 0x00FFFFFF) or (startA shl 24)
        val botColor = baseColor and 0x00FFFFFF
        val p = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
            shader = LinearGradient(0f, h - reflH, 0f, h, botColor, topColor, Shader.TileMode.CLAMP)
        }
        canvas.save()
        canvas.translate(0f, h + dist + h)
        canvas.scale(1f, -1f)
        canvas.clipRect(0f, h - reflH, w, h)
        canvas.drawPath(path, p)
        canvas.restore()
    }

    /** Native Canvas renderer for basic bar, column, line, and pie charts (P10). */
    private fun drawChart(
        canvas: Canvas,
        chart: PptxChart,
        w: Float,
        h: Float,
        emuToPx: Float,
        typefaceCache: OfficeTypefaceCache,
    ) {
        if (w < 20f || h < 20f || chart.series.isEmpty()) return
        val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFFFFFFFF.toInt() }
        val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            color = 0xFFE2E8F0.toInt()
            strokeWidth = 1f
        }
        canvas.drawRoundRect(RectF(0f, 0f, w, h), 6f, 6f, bgPaint)
        canvas.drawRoundRect(RectF(0f, 0f, w, h), 6f, 6f, borderPaint)

        val titleSize = max(11f, (13.0 * PptxUnits.EMU_PER_PT * emuToPx).toFloat())
        val labelSize = max(8f, (9.5 * PptxUnits.EMU_PER_PT * emuToPx).toFloat())
        val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = 0xFF0F172A.toInt()
            textSize = titleSize
            typeface = typefaceCache.get("Calibri", true, false)
            textAlign = Paint.Align.CENTER
        }
        var plotTop = h * 0.1f
        if (chart.title.isNotBlank()) {
            canvas.drawText(chart.title, w / 2f, titleSize * 1.25f, textPaint)
            plotTop = titleSize * 1.9f
        }
        val plotLeft = w * 0.12f
        val plotRight = w * 0.94f
        val plotBottom = h * 0.84f
        val plotW = (plotRight - plotLeft).coerceAtLeast(10f)
        val plotH = (plotBottom - plotTop).coerceAtLeast(10f)

        val axisPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = 0xFF94A3B8.toInt()
            strokeWidth = max(1f, 1.2f * emuToPx * 12_700f)
        }
        val labelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = 0xFF475569.toInt()
            textSize = labelSize
            typeface = typefaceCache.get("Calibri", false, false)
            textAlign = Paint.Align.CENTER
        }

        val piePalette = intArrayOf(
            0xFF2563EB.toInt(), 0xFFEA580C.toInt(), 0xFF16A34A.toInt(),
            0xFFCA8A04.toInt(), 0xFF7C3AED.toInt(), 0xFF0891B2.toInt(),
        )

        when (chart.type) {
            PptxChartType.PIE -> {
                val vals = chart.series.first().values
                val total = vals.sumOf { max(0.0, it) }.takeIf { it > 0.0 } ?: 1.0
                val diameter = min(plotW, plotH) * 0.86f
                val cx = (plotLeft + plotRight) / 2f
                val cy = (plotTop + plotBottom) / 2f
                val oval = RectF(cx - diameter / 2f, cy - diameter / 2f, cx + diameter / 2f, cy + diameter / 2f)
                val slicePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
                var startAngle = -90f
                vals.forEachIndexed { i, v ->
                    val sweep = (max(0.0, v) / total * 360.0).toFloat()
                    slicePaint.color = piePalette[i % piePalette.size]
                    canvas.drawArc(oval, startAngle, sweep, true, slicePaint)
                    startAngle += sweep
                }
            }

            PptxChartType.COLUMN -> {
                val catCount = max(chart.categories.size, chart.series.maxOf { it.values.size }).coerceAtLeast(1)
                val maxVal = chart.series.flatMap { it.values }.maxOfOrNull { max(0.0, it) }?.takeIf { it > 0.0 } ?: 1.0
                canvas.drawLine(plotLeft, plotBottom, plotRight, plotBottom, axisPaint)
                canvas.drawLine(plotLeft, plotTop, plotLeft, plotBottom, axisPaint)

                val groupW = plotW / catCount
                val barW = (groupW * 0.72f / chart.series.size).coerceAtLeast(2f)
                val barPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }

                for (ci in 0 until catCount) {
                    val gx = plotLeft + ci * groupW + groupW * 0.14f
                    chart.series.forEachIndexed { si, ser ->
                        val v = max(0.0, ser.values.getOrElse(ci) { 0.0 })
                        val bh = (v / maxVal * plotH).toFloat()
                        barPaint.color = ser.colorArgb
                        canvas.drawRect(gx + si * barW, plotBottom - bh, gx + (si + 1) * barW - 1f, plotBottom, barPaint)
                    }
                    chart.categories.getOrNull(ci)?.let { lbl ->
                        canvas.drawText(lbl.take(10), plotLeft + (ci + 0.5f) * groupW, plotBottom + labelSize * 1.2f, labelPaint)
                    }
                }
            }

            PptxChartType.BAR -> {
                val catCount = max(chart.categories.size, chart.series.maxOf { it.values.size }).coerceAtLeast(1)
                val maxVal = chart.series.flatMap { it.values }.maxOfOrNull { max(0.0, it) }?.takeIf { it > 0.0 } ?: 1.0
                canvas.drawLine(plotLeft, plotBottom, plotRight, plotBottom, axisPaint)
                canvas.drawLine(plotLeft, plotTop, plotLeft, plotBottom, axisPaint)

                val groupH = plotH / catCount
                val barH = (groupH * 0.72f / chart.series.size).coerceAtLeast(2f)
                val barPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }

                for (ci in 0 until catCount) {
                    val gy = plotTop + ci * groupH + groupH * 0.14f
                    chart.series.forEachIndexed { si, ser ->
                        val v = max(0.0, ser.values.getOrElse(ci) { 0.0 })
                        val bw = (v / maxVal * plotW).toFloat()
                        barPaint.color = ser.colorArgb
                        canvas.drawRect(plotLeft, gy + si * barH, plotLeft + bw, gy + (si + 1) * barH - 1f, barPaint)
                    }
                    chart.categories.getOrNull(ci)?.let { lbl ->
                        labelPaint.textAlign = Paint.Align.RIGHT
                        canvas.drawText(lbl.take(8), plotLeft - 4f, plotTop + (ci + 0.5f) * groupH + labelSize * 0.35f, labelPaint)
                        labelPaint.textAlign = Paint.Align.CENTER
                    }
                }
            }

            PptxChartType.LINE -> {
                val catCount = max(chart.categories.size, chart.series.maxOf { it.values.size }).coerceAtLeast(1)
                val maxVal = chart.series.flatMap { it.values }.maxOfOrNull { max(0.0, it) }?.takeIf { it > 0.0 } ?: 1.0
                canvas.drawLine(plotLeft, plotBottom, plotRight, plotBottom, axisPaint)
                canvas.drawLine(plotLeft, plotTop, plotLeft, plotBottom, axisPaint)

                val linePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    style = Paint.Style.STROKE
                    strokeWidth = max(2f, 2f * emuToPx * 12_700f)
                }
                val dotPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
                val stepX = if (catCount <= 1) plotW else plotW / (catCount - 1)

                for (ser in chart.series) {
                    linePaint.color = ser.colorArgb
                    dotPaint.color = ser.colorArgb
                    val lp = Path()
                    ser.values.forEachIndexed { ci, v ->
                        val px = if (catCount <= 1) plotLeft + plotW / 2f else plotLeft + ci * stepX
                        val py = plotBottom - (max(0.0, v) / maxVal * plotH).toFloat()
                        if (ci == 0) lp.moveTo(px, py) else lp.lineTo(px, py)
                        canvas.drawCircle(px, py, max(3f, linePaint.strokeWidth * 1.3f), dotPaint)
                    }
                    canvas.drawPath(lp, linePaint)
                }
                chart.categories.forEachIndexed { ci, lbl ->
                    val px = if (catCount <= 1) plotLeft + plotW / 2f else plotLeft + ci * stepX
                    canvas.drawText(lbl.take(10), px, plotBottom + labelSize * 1.2f, labelPaint)
                }
            }
        }

        // Compact legend at bottom
        if (chart.series.size > 1 || chart.type == PptxChartType.PIE) {
            val entries = if (chart.type == PptxChartType.PIE) {
                chart.categories.mapIndexed { i, c -> c to piePalette[i % piePalette.size] }
            } else {
                chart.series.map { it.name to it.colorArgb }
            }
            val dotP = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
            labelPaint.textAlign = Paint.Align.LEFT
            val itemW = (w * 0.9f / entries.size.coerceAtLeast(1)).coerceAtLeast(36f)
            entries.take(6).forEachIndexed { i, (name, col) ->
                val lx = w * 0.05f + i * itemW
                val ly = h * 0.94f
                dotP.color = col
                canvas.drawRect(lx, ly - labelSize * 0.65f, lx + labelSize * 0.65f, ly, dotP)
                canvas.drawText(name.take(10), lx + labelSize * 0.9f, ly, labelPaint)
            }
        }
    }

    private fun drawPlaceholderBox(
        canvas: Canvas,
        w: Float,
        h: Float,
        kind: String,
        label: String,
        emuToPx: Float,
    ) {
        val bg = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFFF1F5F9.toInt() }
        val border = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            color = 0xFF94A3B8.toInt()
            strokeWidth = 2f
            pathEffect = DashPathEffect(floatArrayOf(10f, 6f), 0f)
        }
        val text = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = 0xFF475569.toInt()
            textAlign = Paint.Align.CENTER
            textSize = max(12f, (14.0 * PptxUnits.EMU_PER_PT * emuToPx).toFloat())
        }
        canvas.drawRoundRect(RectF(0f, 0f, w, h), 12f, 12f, bg)
        canvas.drawRoundRect(RectF(1f, 1f, w - 1f, h - 1f), 12f, 12f, border)
        val cy = h / 2f - (text.descent() + text.ascent()) / 2f
        canvas.drawText(kind, w / 2f, cy - text.textSize * 0.6f, text)
        text.textSize *= 0.8f
        text.color = 0xFF64748B.toInt()
        canvas.drawText(label, w / 2f, cy + text.textSize * 0.8f, text)
    }

    private inline fun applyFill(
        canvas: Canvas,
        paint: Paint,
        fill: PptxFill,
        left: Float,
        top: Float,
        right: Float,
        bottom: Float,
        mediaCache: PptxMediaCache,
        draw: () -> Unit,
    ) {
        paint.shader = null
        when (fill) {
            is PptxFill.None -> return
            is PptxFill.Solid -> {
                paint.color = fill.colorArgb
                draw()
            }
            is PptxFill.Gradient -> {
                if (fill.stops.isEmpty()) return
                if (fill.stops.size == 1) {
                    paint.color = fill.stops[0].second
                    draw()
                    return
                }
                val colors = fill.stops.map { it.second }.toIntArray()
                val positions = fill.stops.map { it.first.coerceIn(0f, 1f) }.toFloatArray()
                val w = (right - left).coerceAtLeast(1f)
                val h = (bottom - top).coerceAtLeast(1f)
                paint.shader = if (fill.radial) {
                    RadialGradient(
                        left + w / 2f,
                        top + h / 2f,
                        max(w, h) * 0.7f,
                        colors,
                        positions,
                        Shader.TileMode.CLAMP,
                    )
                } else {
                    val rad = fill.angleDeg * PI / 180.0
                    val dx = cos(rad).toFloat() * w / 2f
                    val dy = sin(rad).toFloat() * h / 2f
                    val cx = left + w / 2f
                    val cy = top + h / 2f
                    LinearGradient(cx - dx, cy - dy, cx + dx, cy + dy, colors, positions, Shader.TileMode.CLAMP)
                }
                draw()
                paint.shader = null
            }
            is PptxFill.Pattern -> {
                paint.color = fill.bgArgb
                draw()
                paint.color = (fill.fgArgb and 0x00FFFFFF) or 0x44000000
                draw()
            }
            is PptxFill.Picture -> {
                val bmp = mediaCache.getBitmap(fill.mediaPath, (right - left).roundToInt(), (bottom - top).roundToInt())
                if (bmp != null) {
                    val srcL = (bmp.width * fill.cropL).roundToInt().coerceIn(0, (bmp.width - 1).coerceAtLeast(0))
                    val srcT = (bmp.height * fill.cropT).roundToInt().coerceIn(0, (bmp.height - 1).coerceAtLeast(0))
                    val srcR = (bmp.width * (1f - fill.cropR)).roundToInt().coerceIn(srcL + 1, bmp.width.coerceAtLeast(1))
                    val srcB = (bmp.height * (1f - fill.cropB)).roundToInt().coerceIn(srcT + 1, bmp.height.coerceAtLeast(1))
                    canvas.drawBitmap(bmp, Rect(srcL, srcT, srcR, srcB), RectF(left, top, right, bottom), Paint(Paint.FILTER_BITMAP_FLAG))
                } else {
                    paint.color = 0xFFFFFFFF.toInt()
                    draw()
                }
            }
        }
    }

    private fun drawLineStroke(
        canvas: Canvas,
        paint: Paint,
        path: Path,
        line: PptxLine,
        emuToPx: Float,
        isConnector: Boolean,
        w: Float,
        h: Float,
    ) {
        val color = (line.fill as? PptxFill.Solid)?.colorArgb ?: 0xFF000000.toInt()
        val sw = max(0.75f, (line.widthEmu * emuToPx).toFloat())
        paint.color = color
        paint.strokeWidth = sw
        paint.pathEffect = when (line.dash) {
            PptxDashStyle.DOT, PptxDashStyle.SYS_DOT -> DashPathEffect(floatArrayOf(sw * 1.5f, sw * 2f), 0f)
            PptxDashStyle.DASH, PptxDashStyle.SYS_DASH -> DashPathEffect(floatArrayOf(sw * 4f, sw * 2.5f), 0f)
            PptxDashStyle.DASH_DOT -> DashPathEffect(floatArrayOf(sw * 4f, sw * 2f, sw * 1.5f, sw * 2f), 0f)
            PptxDashStyle.LG_DASH -> DashPathEffect(floatArrayOf(sw * 8f, sw * 3f), 0f)
            PptxDashStyle.LG_DASH_DOT -> DashPathEffect(floatArrayOf(sw * 8f, sw * 2.5f, sw * 1.5f, sw * 2.5f), 0f)
            PptxDashStyle.SOLID -> null
        }
        canvas.drawPath(path, paint)
        paint.pathEffect = null

        if (isConnector) {
            if (line.headEnd.type != PptxArrowType.NONE) {
                drawArrowHead(canvas, w, h, 0f, 0f, sw, color, line.headEnd)
            }
            if (line.tailEnd.type != PptxArrowType.NONE) {
                drawArrowHead(canvas, 0f, 0f, w, h, sw, color, line.tailEnd)
            }
        }
    }

    private fun drawArrowHead(
        canvas: Canvas,
        fromX: Float,
        fromY: Float,
        tipX: Float,
        tipY: Float,
        strokeW: Float,
        color: Int,
        end: PptxArrowEnd,
    ) {
        val ang = kotlin.math.atan2((tipY - fromY).toDouble(), (tipX - fromX).toDouble())
        val sizeMult = when (end.length) { "lg" -> 5.5f; "sm" -> 3f; else -> 4.2f }
        val headLen = max(8f, strokeW * sizeMult)
        val fillP = Paint(Paint.ANTI_ALIAS_FLAG).apply { this.color = color; style = Paint.Style.FILL }

        if (end.type == PptxArrowType.OVAL) {
            canvas.drawCircle(tipX, tipY, headLen * 0.45f, fillP)
            return
        }
        val spread = 0.45
        val p1x = tipX - (headLen * cos(ang - spread)).toFloat()
        val p1y = tipY - (headLen * sin(ang - spread)).toFloat()
        val p2x = tipX - (headLen * cos(ang + spread)).toFloat()
        val p2y = tipY - (headLen * sin(ang + spread)).toFloat()
        val p = Path().apply {
            moveTo(tipX, tipY)
            lineTo(p1x, p1y)
            if (end.type == PptxArrowType.DIAMOND) {
                lineTo(tipX - (headLen * 1.6f * cos(ang)).toFloat(), tipY - (headLen * 1.6f * sin(ang)).toFloat())
            }
            lineTo(p2x, p2y)
            close()
        }
        canvas.drawPath(p, fillP)
    }
}

/**
 * Reusable Compose wrapper rendering a slide asynchronously into a cached [Bitmap]
 * so scrolling a 100-slide deck stays buttery smooth.
 */
@Composable
fun SlideCanvasView(
    pres: PptxPresentation,
    slideIndex: Int,
    targetWidthPx: Int,
    typefaceCache: OfficeTypefaceCache,
    mediaCache: PptxMediaCache,
    bitmapCache: LruCache<String, Bitmap>,
    modifier: Modifier = Modifier,
    session: PptxEditorSession? = null,
    revision: Int = 0,
    hiddenShapeIds: Set<String> = emptySet(),
) {
    val targetH = (targetWidthPx / pres.aspectRatio).roundToInt().coerceAtLeast(1)
    val hiddenKey = if (hiddenShapeIds.isEmpty()) "" else hiddenShapeIds.sorted().joinToString(",")
    val slideId = pres.slides.getOrNull(slideIndex)?.slideId ?: slideIndex
    val cacheKey = "${slideId}_${slideIndex}_${targetWidthPx}_r${revision}_${hiddenKey}"
    var bitmap by remember(cacheKey) { mutableStateOf(bitmapCache.get(cacheKey)) }

    LaunchedEffect(cacheKey, pres, revision) {
        if (bitmap != null) return@LaunchedEffect
        val rendered = withContext(Dispatchers.Default) {
            runCatching {
                val slide = PptxDocumentEngine.loadSlideSync(pres, slideIndex, session)
                SlideRenderer.renderSlideToBitmap(
                    pres = pres,
                    slide = slide,
                    widthPx = targetWidthPx,
                    heightPx = targetH,
                    typefaceCache = typefaceCache,
                    mediaCache = mediaCache,
                    hiddenShapeIds = hiddenShapeIds,
                )
            }.onFailure { err ->
                android.util.Log.e("SlideCanvas", "Failed to render slide ${slideIndex + 1}", err)
            }.getOrNull()
        }
        if (rendered != null) {
            bitmapCache.put(cacheKey, rendered)
            bitmap = rendered
        }
    }

    val slideTitle = pres.slides.getOrNull(slideIndex)?.titleHint?.takeIf { it.isNotBlank() }
    val slideA11y = if (slideTitle != null) "Slide ${slideIndex + 1}: $slideTitle" else "Slide ${slideIndex + 1}"

    Box(
        modifier = modifier
            .aspectRatio(pres.aspectRatio)
            .background(Color.White),
    ) {
        bitmap?.let { bmp ->
            Image(
                bitmap = bmp.asImageBitmap(),
                contentDescription = slideA11y,
                contentScale = ContentScale.Fit,
                modifier = Modifier.fillMaxSize(),
            )
        }
    }
}
