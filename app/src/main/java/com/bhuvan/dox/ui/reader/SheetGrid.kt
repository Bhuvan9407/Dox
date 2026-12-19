package com.bhuvan.dox.ui.reader

import android.content.Context
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableDoubleStateOf
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.bhuvan.dox.ui.theme.surfaceRowColor
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min

/**
 * Prefix-sum coordinate map for a worksheet at zoom = 1.0 (in base px).
 * Uses `DoubleArray` so even 1,048,576 rows keep sub-pixel precision.
 */
@Stable
class SheetGeometry(
    val sheet: SheetData,
    val baseScale: Float,
    editor: WorkbookEditor? = null,
    sheetIndex: Int = 0,
) {
    val totalRows: Int = max(
        max(sheet.maxRow, editor?.getOverlay(sheetIndex)?.maxModifiedRow() ?: 0) + 25,
        100,
    ).coerceAtMost(1_048_576)
    val totalCols: Int = max(
        max(sheet.maxCol, editor?.getOverlay(sheetIndex)?.maxModifiedCol() ?: 0) + 12,
        26,
    ).coerceAtMost(16_384)

    val colOffsets: DoubleArray = DoubleArray(totalCols + 1).also { arr ->
        var acc = 0.0
        for (c in 0 until totalCols) {
            arr[c] = acc
            if (!sheet.isColHidden(c)) {
                val chars = editor?.effectiveColWidth(sheet, sheetIndex, c) ?: sheet.colWidthChars(c)
                acc += max(18.0, chars * 7.0 + 5.0) * baseScale
            }
        }
        arr[totalCols] = acc
    }

    val rowOffsets: DoubleArray = DoubleArray(totalRows + 1).also { arr ->
        var acc = 0.0
        for (r in 0 until totalRows) {
            arr[r] = acc
            if (!sheet.isRowHidden(r)) {
                val pt = editor?.effectiveRowHeight(sheet, sheetIndex, r) ?: sheet.rowHeightPt(r)
                acc += max(12.0, pt * (4.0 / 3.0)) * baseScale
            }
        }
        arr[totalRows] = acc
    }

    val contentWidth: Double get() = colOffsets[totalCols]
    val contentHeight: Double get() = rowOffsets[totalRows]

    val frozenCols: Int = (editor?.effectiveFrozenCols(sheet, sheetIndex) ?: sheet.frozenCols).coerceIn(0, totalCols - 1)
    val frozenRows: Int = (editor?.effectiveFrozenRows(sheet, sheetIndex) ?: sheet.frozenRows).coerceIn(0, totalRows - 1)

    val frozenWidthBase: Double get() = colOffsets[frozenCols]
    val frozenHeightBase: Double get() = rowOffsets[frozenRows]

    /** Returns the row/col index containing [offset] in base px using binary search. */
    fun findColAt(offset: Double): Int = binarySearchSpan(colOffsets, offset, totalCols)
    fun findRowAt(offset: Double): Int = binarySearchSpan(rowOffsets, offset, totalRows)

    private fun binarySearchSpan(offsets: DoubleArray, target: Double, count: Int): Int {
        if (count <= 0) return 0
        if (target <= 0.0) return 0
        if (target >= offsets[count]) return count - 1
        var lo = 0
        var hi = count - 1
        while (lo <= hi) {
            val mid = (lo + hi) ushr 1
            if (offsets[mid + 1] <= target) {
                lo = mid + 1
            } else if (offsets[mid] > target) {
                hi = mid - 1
            } else {
                return mid
            }
        }
        return lo.coerceIn(0, count - 1)
    }
}

/** Mutable viewport state shared between gestures, scroll chrome, and formula bar. */
@Stable
class SheetViewportState {
    var scrollX by mutableDoubleStateOf(0.0)
    var scrollY by mutableDoubleStateOf(0.0)
    var zoom by mutableFloatStateOf(1f)

    var selection by mutableStateOf(CellRange(0, 0, 0, 0))
    var activeCell by mutableStateOf(CellRef(0, 0))

    // Velocity in screen px/s for smooth exponential fling decay
    var flingVx by mutableFloatStateOf(0f)
    var flingVy by mutableFloatStateOf(0f)
    var flingGeneration by mutableIntStateOf(0)

    // One-shot programmatic scroll request (used by Find in sheet, etc.)
    private var pendingScrollTarget by mutableStateOf<CellRef?>(null)
    var scrollRequestId by mutableIntStateOf(0)
        private set

    fun reset() {
        scrollX = 0.0
        scrollY = 0.0
        zoom = 1f
        selection = CellRange(0, 0, 0, 0)
        activeCell = CellRef(0, 0)
        flingVx = 0f
        flingVy = 0f
        pendingScrollTarget = null
    }

    fun selectCell(row: Int, col: Int) {
        activeCell = CellRef(row, col)
        selection = CellRange(row, col, row, col)
    }

    fun scrollToCell(row: Int, col: Int) {
        val r = row.coerceAtLeast(0)
        val c = col.coerceAtLeast(0)
        selectCell(r, c)
        stopFling()
        pendingScrollTarget = CellRef(r, c)
        scrollRequestId++
    }

    internal fun consumePendingScroll(): CellRef? {
        val target = pendingScrollTarget
        pendingScrollTarget = null
        return target
    }

    fun selectRange(range: CellRange) {
        val n = range.normalized
        selection = n
        activeCell = CellRef(n.startRow, n.startCol)
    }

    fun clampScroll(geo: SheetGeometry, viewportW: Float, viewportH: Float, rowHeaderW: Float, colHeaderH: Float) {
        val z = zoom.toDouble()
        val frozenW = geo.frozenWidthBase * z
        val frozenH = geo.frozenHeightBase * z
        val maxScrollX = max(0.0, geo.contentWidth * z - (viewportW - rowHeaderW - frozenW).coerceAtLeast(0.0) - frozenW)
        val maxScrollY = max(0.0, geo.contentHeight * z - (viewportH - colHeaderH - frozenH).coerceAtLeast(0.0) - frozenH)
        scrollX = scrollX.coerceIn(0.0, maxScrollX)
        scrollY = scrollY.coerceIn(0.0, maxScrollY)
    }

    fun stopFling() {
        flingVx = 0f
        flingVy = 0f
    }
}

/** Caches loaded TTF [Typeface]s from `assets/fonts/` with clean system fallback. */
private class ExcelTypefaceCache(private val context: Context) {
    private val map = HashMap<String, Typeface>()

    fun get(excelFont: String, bold: Boolean, italic: Boolean): Typeface {
        val fileName = XlsxFontMapper.assetFileName(excelFont, bold, italic)
        return map.getOrPut(fileName) {
            runCatching {
                Typeface.createFromAsset(context.assets, "fonts/$fileName")
            }.getOrElse {
                val style = when {
                    bold && italic -> Typeface.BOLD_ITALIC
                    bold -> Typeface.BOLD
                    italic -> Typeface.ITALIC
                    else -> Typeface.NORMAL
                }
                Typeface.create(Typeface.SANS_SERIF, style)
            }
        }
    }
}

private data class WrapCacheKey(
    val text: String,
    val styleIndex: Int,
    val widthBucket: Int,
    val zoomBucket: Int,
    val colorArgb: Int,
)

/**
 * High-performance native Compose `Canvas` spreadsheet grid.
 *
 * Features:
 * - Virtualized O(log n) row/col culling via prefix sums
 * - 4-quadrant frozen panes + sticky row/column headers + select-all corner
 * - Merged cells drawn once across their union rect
 * - Explicit fills, heavier-wins borders (all OOXML styles), clipped/overflowing text, wrap text, `###` for narrow numbers
 * - Smooth 2D pan, exponential fling decay, pinch-zoom (25%–400%), tap/double-tap/header/corner selection
 */
@Composable
fun SheetGrid(
    workbook: XlsxWorkbook,
    sheet: SheetData,
    numberFormat: NumberFormat,
    viewportState: SheetViewportState,
    darkGrid: Boolean,
    onVerticalScroll: (dy: Float, atTop: Boolean) -> Unit,
    editor: WorkbookEditor? = null,
    sheetIndex: Int = 0,
    editRevision: Int = 0,
    onCellDoubleTap: (CellRef) -> Unit = {},
    onCellLongPress: (CellRef) -> Unit = {},
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val density = LocalDensity.current
    val baseScale = density.density // 1 base px == 1 dp at 100% zoom so text & columns match mobile legibility
    val layoutKey = remember(sheet, editRevision, editor, sheetIndex) {
        val ov = editor?.getOverlay(sheetIndex)
        listOf(
            editor?.effectiveFrozenRows(sheet, sheetIndex) ?: sheet.frozenRows,
            editor?.effectiveFrozenCols(sheet, sheetIndex) ?: sheet.frozenCols,
            ov?.colWidthOverrides?.hashCode() ?: 0,
            ov?.rowHeightOverrides?.hashCode() ?: 0,
            ov?.maxModifiedRow() ?: 0,
            ov?.maxModifiedCol() ?: 0,
        )
    }
    val geometry = remember(sheet, baseScale, layoutKey) { SheetGeometry(sheet, baseScale, editor, sheetIndex) }
    val typefaceCache = remember(context) { ExcelTypefaceCache(context) }

    val colorScheme = MaterialTheme.colorScheme
    val defaultBgColor = if (darkGrid) colorScheme.surface else Color.White
    val defaultTextColor = if (darkGrid) colorScheme.onSurface.toArgb() else 0xFF000000.toInt()
    val headerBgColor = colorScheme.surfaceRowColor()
    val headerActiveBgColor = colorScheme.primaryContainer
    val headerTextColor = colorScheme.onSurfaceVariant.toArgb()
    val headerActiveTextColor = colorScheme.onPrimaryContainer.toArgb()
    val gridlineColor = colorScheme.outlineVariant
    val primaryColor = colorScheme.primary
    val primaryFillColor = primaryColor.copy(alpha = 0.14f)
    val frozenLineColor = colorScheme.outline

    val rowHeaderBaseW = with(density) { 42.dp.toPx() }
    val colHeaderBaseH = with(density) { 26.dp.toPx() }

    val textPaint = remember {
        TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            isSubpixelText = true
            isLinearText = true
        }
    }
    val headerTextPaint = remember {
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            textAlign = Paint.Align.CENTER
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.NORMAL)
        }
    }
    val borderPaint = remember { Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE } }
    val scratchRect = remember { RectF() }

    val wrapCache = remember(sheet) {
        object : LinkedHashMap<WrapCacheKey, StaticLayout>(128, 0.75f, true) {
            override fun removeEldestEntry(eldest: MutableMap.MutableEntry<WrapCacheKey, StaticLayout>?): Boolean =
                size > 256
        }
    }

    // Track actual canvas size for clamping & hit testing
    var canvasWidth by remember { mutableFloatStateOf(1f) }
    var canvasHeight by remember { mutableFloatStateOf(1f) }

    // Scroll to target cell requested by Find / jump-to-cell
    LaunchedEffect(viewportState.scrollRequestId, geometry, canvasWidth, canvasHeight) {
        if (canvasWidth <= 1f || canvasHeight <= 1f) return@LaunchedEffect
        val target = viewportState.consumePendingScroll() ?: return@LaunchedEffect
        val z = viewportState.zoom.toDouble()
        val r = target.row.coerceIn(0, geometry.totalRows - 1)
        val c = target.col.coerceIn(0, geometry.totalCols - 1)

        val frozenW = geometry.frozenWidthBase * z
        val frozenH = geometry.frozenHeightBase * z
        val availW = (canvasWidth - rowHeaderBaseW - frozenW).coerceAtLeast(1.0)
        val availH = (canvasHeight - colHeaderBaseH - frozenH).coerceAtLeast(1.0)

        if (c >= geometry.frozenCols) {
            val cellLeft = geometry.colOffsets[c] * z
            val cellRight = geometry.colOffsets[c + 1] * z
            val center = (cellLeft + cellRight) / 2.0
            viewportState.scrollX = center - frozenW - availW / 2.0
        }
        if (r >= geometry.frozenRows) {
            val cellTop = geometry.rowOffsets[r] * z
            val cellBottom = geometry.rowOffsets[r + 1] * z
            val center = (cellTop + cellBottom) / 2.0
            viewportState.scrollY = center - frozenH - availH / 2.0
        }
        viewportState.clampScroll(geometry, canvasWidth, canvasHeight, rowHeaderBaseW, colHeaderBaseH)
    }

    // Drive smooth exponential fling decay
    LaunchedEffect(viewportState.flingGeneration) {
        var lastNanos = 0L
        while (abs(viewportState.flingVx) > 25f || abs(viewportState.flingVy) > 25f) {
            withFrameNanos { nanos ->
                if (lastNanos != 0L) {
                    val dt = ((nanos - lastNanos) / 1_000_000_000.0).coerceIn(0.0, 0.05)
                    val prevY = viewportState.scrollY
                    viewportState.scrollX -= viewportState.flingVx * dt
                    viewportState.scrollY -= viewportState.flingVy * dt
                    viewportState.clampScroll(geometry, canvasWidth, canvasHeight, rowHeaderBaseW, colHeaderBaseH)
                    val dy = (viewportState.scrollY - prevY).toFloat()
                    onVerticalScroll(dy, viewportState.scrollY <= 1.0)
                    val decay = exp(-3.8 * dt).toFloat()
                    viewportState.flingVx *= decay
                    viewportState.flingVy *= decay
                }
                lastNanos = nanos
            }
        }
        viewportState.flingVx = 0f
        viewportState.flingVy = 0f
    }

    // Track last tap for double-tap detection
    var lastTapTimeMs by remember { mutableStateOf(0L) }
    var lastTapPos by remember { mutableStateOf(Offset.Zero) }

    val activeLabel = remember(viewportState.activeCell, sheet) {
        "Selected cell ${viewportState.activeCell.toA1()}"
    }

    Canvas(
        modifier = modifier
            .fillMaxSize()
            .semantics { contentDescription = activeLabel }
            .pointerInput(geometry, editor, sheetIndex) {
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    viewportState.stopFling()

                    val velocityTracker = VelocityTracker()
                    velocityTracker.addPosition(down.uptimeMillis, down.position)
                    val downPos = down.position
                    val downTime = down.uptimeMillis
                    var totalDrag = 0f
                    var wasMultiTouch = false
                    var longPressed = false

                    fun hitCellAt(sx: Float, sy: Float): CellRef {
                        val z = viewportState.zoom.toDouble()
                        val frozenW = geometry.frozenWidthBase * z
                        val frozenH = geometry.frozenHeightBase * z
                        val relX = sx - rowHeaderBaseW
                        val relY = sy - colHeaderBaseH
                        val docX = if (relX < frozenW) relX / z else (relX + viewportState.scrollX) / z
                        val docY = if (relY < frozenH) relY / z else (relY + viewportState.scrollY) / z
                        val col = geometry.findColAt(docX)
                        val row = geometry.findRowAt(docY)
                        val merges = editor?.effectiveMerges(sheet, sheetIndex) ?: sheet.mergedRanges
                        val merge = merges.firstOrNull { it.contains(row, col) }
                        return if (merge != null) {
                            viewportState.selectRange(merge)
                            CellRef(merge.startRow, merge.startCol)
                        } else {
                            viewportState.selectCell(row, col)
                            CellRef(row, col)
                        }
                    }

                    val inBody = downPos.x >= rowHeaderBaseW && downPos.y >= colHeaderBaseH
                    val maxSelRow = max(sheet.maxRow, editor?.getOverlay(sheetIndex)?.maxModifiedRow() ?: 0).coerceAtLeast(0)
                    val maxSelCol = max(sheet.maxCol, editor?.getOverlay(sheetIndex)?.maxModifiedCol() ?: 0).coerceAtLeast(0)

                    while (true) {
                        val remainingMs = if (!wasMultiTouch && !longPressed && inBody && totalDrag < viewConfiguration.touchSlop) {
                            (480L - (android.os.SystemClock.uptimeMillis() - downTime)).coerceAtLeast(1L)
                        } else {
                            -1L
                        }
                        val event = if (remainingMs > 0L) {
                            withTimeoutOrNull(remainingMs) { awaitPointerEvent() }
                        } else {
                            awaitPointerEvent()
                        }
                        if (event == null) {
                            // Real long-press timeout fired while finger is still held on cell!
                            longPressed = true
                            val target = hitCellAt(downPos.x, downPos.y)
                            onCellLongPress(target)
                            // Wait for finger release so menu doesn't get dismissed by lift
                            while (true) {
                                val relEv = awaitPointerEvent()
                                if (relEv.changes.none { it.pressed }) break
                                relEv.changes.forEach { it.consume() }
                            }
                            break
                        }
                        val pressed = event.changes.filter { it.pressed }
                        if (pressed.isEmpty()) {
                            // Gesture ended
                            if (!wasMultiTouch && !longPressed && totalDrag < viewConfiguration.touchSlop) {
                                // Handle tap (cell / row header / col header / corner)
                                val z = viewportState.zoom.toDouble()
                                val frozenW = geometry.frozenWidthBase * z
                                val frozenH = geometry.frozenHeightBase * z
                                val sx = downPos.x
                                val sy = downPos.y

                                val inCorner = sx < rowHeaderBaseW && sy < colHeaderBaseH
                                val inColHeader = sx >= rowHeaderBaseW && sy < colHeaderBaseH
                                val inRowHeader = sx < rowHeaderBaseW && sy >= colHeaderBaseH

                                when {
                                    inCorner -> viewportState.selectRange(
                                        CellRange(0, 0, maxSelRow, maxSelCol),
                                    )
                                    inColHeader -> {
                                        val relX = sx - rowHeaderBaseW
                                        val docX = if (relX < frozenW) relX / z else (relX + viewportState.scrollX) / z
                                        val col = geometry.findColAt(docX)
                                        viewportState.selectRange(CellRange(0, col, maxSelRow, col))
                                    }
                                    inRowHeader -> {
                                        val relY = sy - colHeaderBaseH
                                        val docY = if (relY < frozenH) relY / z else (relY + viewportState.scrollY) / z
                                        val row = geometry.findRowAt(docY)
                                        viewportState.selectRange(CellRange(row, 0, row, maxSelCol))
                                    }
                                    else -> {
                                        val target = hitCellAt(sx, sy)
                                        if (downTime - lastTapTimeMs < 320L && (downPos - lastTapPos).getDistance() < 64f) {
                                            onCellDoubleTap(target)
                                            lastTapTimeMs = 0L
                                        } else {
                                            lastTapTimeMs = downTime
                                            lastTapPos = downPos
                                        }
                                    }
                                }
                            } else if (!wasMultiTouch && !longPressed) {
                                val vel = velocityTracker.calculateVelocity()
                                if (abs(vel.x) > 120f || abs(vel.y) > 120f) {
                                    viewportState.flingVx = vel.x.coerceIn(-7000f, 7000f)
                                    viewportState.flingVy = vel.y.coerceIn(-7000f, 7000f)
                                    viewportState.flingGeneration++
                                }
                            }
                            break
                        }

                        if (pressed.size >= 2) {
                            wasMultiTouch = true
                            val zoomChange = event.calculateZoom()
                            val pan = event.calculatePan()
                            val centroid = event.calculateCentroid(useCurrent = true)
                            if (zoomChange != 1f || pan != Offset.Zero) {
                                val oldZoom = viewportState.zoom
                                val newZoom = (oldZoom * zoomChange).coerceIn(0.25f, 4.0f)
                                if (newZoom != oldZoom) {
                                    val anchorX = (centroid.x - rowHeaderBaseW + viewportState.scrollX) / oldZoom
                                    val anchorY = (centroid.y - colHeaderBaseH + viewportState.scrollY) / oldZoom
                                    viewportState.zoom = newZoom
                                    viewportState.scrollX = anchorX * newZoom - (centroid.x - rowHeaderBaseW) - pan.x
                                    viewportState.scrollY = anchorY * newZoom - (centroid.y - colHeaderBaseH) - pan.y
                                } else {
                                    viewportState.scrollX -= pan.x
                                    viewportState.scrollY -= pan.y
                                }
                                viewportState.clampScroll(geometry, canvasWidth, canvasHeight, rowHeaderBaseW, colHeaderBaseH)
                                pressed.forEach { if (it.positionChanged()) it.consume() }
                            }
                        } else {
                            val pan = event.calculatePan()
                            val change = pressed.first()
                            velocityTracker.addPosition(change.uptimeMillis, change.position)
                            totalDrag += pan.getDistance()
                            if (totalDrag >= viewConfiguration.touchSlop) {
                                val prevY = viewportState.scrollY
                                viewportState.scrollX -= pan.x
                                viewportState.scrollY -= pan.y
                                viewportState.clampScroll(geometry, canvasWidth, canvasHeight, rowHeaderBaseW, colHeaderBaseH)
                                val dy = (viewportState.scrollY - prevY).toFloat()
                                onVerticalScroll(dy, viewportState.scrollY <= 1.0)
                                change.consume()
                            }
                        }
                    }
                }
            },
    ) {
        canvasWidth = size.width
        canvasHeight = size.height
        // Read editRevision inside DrawScope so edits trigger redraw without recomposing ancestors
        @Suppress("UNUSED_VARIABLE")
        val revTrigger = editRevision
        val z = viewportState.zoom.toDouble()
        val scrollX = viewportState.scrollX
        val scrollY = viewportState.scrollY
        val rowHdrW = rowHeaderBaseW
        val colHdrH = colHeaderBaseH
        val frozenW = (geometry.frozenWidthBase * z).toFloat()
        val frozenH = (geometry.frozenHeightBase * z).toFloat()

        // Base background
        drawRect(defaultBgColor)

        val mainStartX = rowHdrW + frozenW
        val mainStartY = colHdrH + frozenH

        val visColStart = geometry.findColAt(scrollX / z)
        val visColEnd = geometry.findColAt((scrollX + (size.width - rowHdrW)) / z)
            .coerceAtMost(geometry.totalCols - 1)
        val visRowStart = geometry.findRowAt(scrollY / z)
        val visRowEnd = geometry.findRowAt((scrollY + (size.height - colHdrH)) / z)
            .coerceAtMost(geometry.totalRows - 1)

        val mainColStart = max(visColStart, geometry.frozenCols)
        val mainRowStart = max(visRowStart, geometry.frozenRows)

        fun drawQuadrant(
            clipLeft: Float,
            clipTop: Float,
            clipRight: Float,
            clipBottom: Float,
            rStart: Int,
            rEnd: Int,
            cStart: Int,
            cEnd: Int,
            offX: Double,
            offY: Double,
        ) {
            if (clipRight <= clipLeft || clipBottom <= clipTop || rEnd < rStart || cEnd < cStart) return
            clipRect(clipLeft, clipTop, clipRight, clipBottom) {
                drawGridRegion(
                    workbook = workbook,
                    sheet = sheet,
                    editor = editor,
                    sheetIndex = sheetIndex,
                    geo = geometry,
                    numberFormat = numberFormat,
                    typefaceCache = typefaceCache,
                    textPaint = textPaint,
                    borderPaint = borderPaint,
                    scratchRect = scratchRect,
                    wrapCache = wrapCache,
                    rStart = rStart,
                    rEnd = rEnd,
                    cStart = cStart,
                    cEnd = cEnd,
                    originX = rowHdrW - offX,
                    originY = colHdrH - offY,
                    zoom = z,
                    defaultTextColor = defaultTextColor,
                    gridlineColor = gridlineColor,
                    darkGrid = darkGrid,
                    selection = viewportState.selection,
                    activeCell = viewportState.activeCell,
                    primaryColor = primaryColor,
                    primaryFillColor = primaryFillColor,
                )
            }
        }

        // 4 quadrants: main scrollable, top-frozen strip, left-frozen strip, top-left corner
        drawQuadrant(
            mainStartX, mainStartY, size.width, size.height,
            mainRowStart, visRowEnd, mainColStart, visColEnd,
            scrollX, scrollY,
        )
        if (geometry.frozenRows > 0) {
            drawQuadrant(
                mainStartX, colHdrH, size.width, mainStartY,
                0, geometry.frozenRows - 1, mainColStart, visColEnd,
                scrollX, 0.0,
            )
        }
        if (geometry.frozenCols > 0) {
            drawQuadrant(
                rowHdrW, mainStartY, mainStartX, size.height,
                mainRowStart, visRowEnd, 0, geometry.frozenCols - 1,
                0.0, scrollY,
            )
        }
        if (geometry.frozenRows > 0 && geometry.frozenCols > 0) {
            drawQuadrant(
                rowHdrW, colHdrH, mainStartX, mainStartY,
                0, geometry.frozenRows - 1, 0, geometry.frozenCols - 1,
                0.0, 0.0,
            )
        }

        // Subtle divider lines marking frozen pane boundary
        if (geometry.frozenRows > 0) {
            drawLine(
                color = frozenLineColor,
                start = Offset(0f, mainStartY),
                end = Offset(size.width, mainStartY),
                strokeWidth = 2.dp.toPx(),
            )
        }
        if (geometry.frozenCols > 0) {
            drawLine(
                color = frozenLineColor,
                start = Offset(mainStartX, 0f),
                end = Offset(mainStartX, size.height),
                strokeWidth = 2.dp.toPx(),
            )
        }

        // Sticky Column Headers
        drawRect(headerBgColor, topLeft = Offset(rowHdrW, 0f), size = Size(size.width - rowHdrW, colHdrH))
        val sel = viewportState.selection
        val colBaseTextSize = (11f * baseScale * z.toFloat()).coerceIn(6.5f * baseScale, 12f * baseScale)

        fun drawColHeaders(clipL: Float, clipR: Float, cStart: Int, cEnd: Int, offX: Double) {
            if (clipR <= clipL || cEnd < cStart) return
            clipRect(clipL, 0f, clipR, colHdrH) {
                var lastLabelRight = Float.NEGATIVE_INFINITY
                for (c in cStart..cEnd) {
                    if (sheet.isColHidden(c)) continue
                    val x0 = (rowHdrW + geometry.colOffsets[c] * z - offX).toFloat()
                    val x1 = (rowHdrW + geometry.colOffsets[c + 1] * z - offX).toFloat()
                    val colW = x1 - x0
                    val isSel = c in sel.startCol..sel.endCol
                    if (isSel) {
                        drawRect(headerActiveBgColor, topLeft = Offset(x0, 0f), size = Size(colW, colHdrH))
                    }
                    drawLine(gridlineColor, Offset(x1, 0f), Offset(x1, colHdrH), strokeWidth = 1f)
                    if (colW >= 10f * baseScale * 0.6f) {
                        val label = CellRef.colToLetters(c)
                        headerTextPaint.textSize = colBaseTextSize
                        val measuredW = headerTextPaint.measureText(label)
                        val maxW = (colW - 4f).coerceAtLeast(1f)
                        val fittedSize = if (measuredW > maxW) {
                            (colBaseTextSize * (maxW / measuredW)).coerceAtLeast(5.5f * baseScale)
                        } else {
                            colBaseTextSize
                        }
                        headerTextPaint.textSize = fittedSize
                        val finalW = headerTextPaint.measureText(label)
                        val cx = (x0 + x1) / 2f
                        val labelLeft = cx - finalW / 2f
                        if (finalW <= colW - 1f && labelLeft >= lastLabelRight + 2f) {
                            val baseline = colHdrH / 2f - (headerTextPaint.descent() + headerTextPaint.ascent()) / 2f
                            headerTextPaint.color = if (isSel) headerActiveTextColor else headerTextColor
                            drawIntoCanvas { canvas ->
                                canvas.nativeCanvas.drawText(label, cx, baseline, headerTextPaint)
                            }
                            lastLabelRight = cx + finalW / 2f
                        }
                    }
                }
            }
        }
        drawColHeaders(mainStartX, size.width, mainColStart, visColEnd, scrollX)
        if (geometry.frozenCols > 0) {
            drawColHeaders(rowHdrW, mainStartX, 0, geometry.frozenCols - 1, 0.0)
        }

        // Sticky Row Headers (font shrinks smoothly with zoom; skips labels that would overlap)
        drawRect(headerBgColor, topLeft = Offset(0f, colHdrH), size = Size(rowHdrW, size.height - colHdrH))
        val rowBaseTextSize = (11f * baseScale * z.toFloat()).coerceIn(6f * baseScale, 12f * baseScale)
        fun drawRowHeaders(clipT: Float, clipB: Float, rStart: Int, rEnd: Int, offY: Double) {
            if (clipB <= clipT || rEnd < rStart) return
            clipRect(0f, clipT, rowHdrW, clipB) {
                var lastLabelBottom = Float.NEGATIVE_INFINITY
                val maxLabelW = (rowHdrW - 6f * baseScale).coerceAtLeast(8f)
                for (r in rStart..rEnd) {
                    if (sheet.isRowHidden(r)) continue
                    val y0 = (colHdrH + geometry.rowOffsets[r] * z - offY).toFloat()
                    val y1 = (colHdrH + geometry.rowOffsets[r + 1] * z - offY).toFloat()
                    val rowH = y1 - y0
                    val isSel = r in sel.startRow..sel.endRow
                    if (isSel) {
                        drawRect(headerActiveBgColor, topLeft = Offset(0f, y0), size = Size(rowHdrW, rowH))
                    }
                    drawLine(gridlineColor, Offset(0f, y1), Offset(rowHdrW, y1), strokeWidth = 1f)
                    if (rowH >= 3f) {
                        val label = (r + 1).toString()
                        val heightCappedSize = min(rowBaseTextSize, rowH * 0.78f)
                        val minReadableSize = 5.5f * baseScale
                        val drawSize = if (heightCappedSize >= minReadableSize) heightCappedSize else minReadableSize
                        headerTextPaint.textSize = drawSize
                        val measuredW = headerTextPaint.measureText(label)
                        val fittedSize = if (measuredW > maxLabelW) {
                            (drawSize * (maxLabelW / measuredW)).coerceAtLeast(4.5f * baseScale)
                        } else {
                            drawSize
                        }
                        headerTextPaint.textSize = fittedSize
                        val fm = headerTextPaint.fontMetrics
                        val textH = fm.descent - fm.ascent
                        val cy = (y0 + y1) / 2f
                        val labelTop = cy - textH / 2f
                        val labelBottom = cy + textH / 2f
                        val fitsRow = rowH >= textH * 0.9f
                        val noCollision = labelTop >= lastLabelBottom + 2f
                        if ((fitsRow && noCollision) || (r == 0 && noCollision) || (!fitsRow && noCollision && labelTop >= clipT)) {
                            val base = cy - (fm.descent + fm.ascent) / 2f
                            headerTextPaint.color = if (isSel) headerActiveTextColor else headerTextColor
                            drawIntoCanvas { canvas ->
                                canvas.nativeCanvas.drawText(label, rowHdrW / 2f, base, headerTextPaint)
                            }
                            lastLabelBottom = labelBottom
                        }
                    }
                }
            }
        }
        drawRowHeaders(mainStartY, size.height, mainRowStart, visRowEnd, scrollY)
        if (geometry.frozenRows > 0) {
            drawRowHeaders(colHdrH, mainStartY, 0, geometry.frozenRows - 1, 0.0)
        }

        // Header bottom/right hairlines & select-all corner
        drawRect(headerBgColor, topLeft = Offset.Zero, size = Size(rowHdrW, colHdrH))
        drawLine(gridlineColor, Offset(0f, colHdrH), Offset(size.width, colHdrH), strokeWidth = 1f)
        drawLine(gridlineColor, Offset(rowHdrW, 0f), Offset(rowHdrW, size.height), strokeWidth = 1f)
    }
}

private fun DrawScope.drawGridRegion(
    workbook: XlsxWorkbook,
    sheet: SheetData,
    editor: WorkbookEditor?,
    sheetIndex: Int,
    geo: SheetGeometry,
    numberFormat: NumberFormat,
    typefaceCache: ExcelTypefaceCache,
    textPaint: TextPaint,
    borderPaint: Paint,
    scratchRect: RectF,
    wrapCache: MutableMap<WrapCacheKey, StaticLayout>,
    rStart: Int,
    rEnd: Int,
    cStart: Int,
    cEnd: Int,
    originX: Double,
    originY: Double,
    zoom: Double,
    defaultTextColor: Int,
    gridlineColor: Color,
    darkGrid: Boolean,
    selection: CellRange,
    activeCell: CellRef,
    primaryColor: Color,
    primaryFillColor: Color,
) {
    // 1. Default gridlines
    if (sheet.showGridLines) {
        val leftX = (originX + geo.colOffsets[cStart] * zoom).toFloat()
        val rightX = (originX + geo.colOffsets[cEnd + 1] * zoom).toFloat()
        val topY = (originY + geo.rowOffsets[rStart] * zoom).toFloat()
        val botY = (originY + geo.rowOffsets[rEnd + 1] * zoom).toFloat()
        for (c in cStart..cEnd + 1) {
            val x = (originX + geo.colOffsets[c] * zoom).toFloat()
            drawLine(gridlineColor, Offset(x, topY), Offset(x, botY), strokeWidth = 1f)
        }
        for (r in rStart..rEnd + 1) {
            val y = (originY + geo.rowOffsets[r] * zoom).toFloat()
            drawLine(gridlineColor, Offset(leftX, y), Offset(rightX, y), strokeWidth = 1f)
        }
    }

    val overlay = editor?.getOverlay(sheetIndex)
    val effectiveMerges = editor?.effectiveMerges(sheet, sheetIndex) ?: sheet.mergedRanges

    // Pre-collect visible merges so covered cells are skipped and master rects are drawn once.
    val visibleMerges = if (effectiveMerges.isEmpty()) emptyList() else effectiveMerges.filter { m ->
        m.endRow >= rStart && m.startRow <= rEnd && m.endCol >= cStart && m.startCol <= cEnd
    }

    fun mergeFor(row: Int, col: Int): CellRange? {
        for (i in visibleMerges.indices) {
            val m = visibleMerges[i]
            if (m.contains(row, col)) return m
        }
        return null
    }

    fun styleFor(styleIndex: Int): CellStyle = editor?.styleAt(styleIndex) ?: workbook.styles.get(styleIndex)

    fun isCellEmpty(row: Int, col: Int): Boolean {
        val ov = overlay?.getOverride(row, col)
        if (ov != null) return ov.type == XlsxCellType.EMPTY && ov.formula == null
        return sheet.findCellIndex(row, col) < 0
    }

    fun borderFor(row: Int, col: Int): XlsxBorders? {
        if (row < 0 || col < 0) return null
        val ov = overlay?.getOverride(row, col)
        if (ov != null) return styleFor(ov.styleIndex).borders
        return neighborBorder(workbook, sheet, row, col)
    }

    val rowLow = sheet.findRowSlot(rStart).let { if (it < 0) -it - 1 else it }
    val rowHigh = sheet.findRowSlot(rEnd).let { if (it < 0) -it - 2 else it }

    // Visits every non-overridden CSR cell in [rStart..rEnd, cStart..cEnd], then overlay cells in range.
    fun forEachCell(
        block: (r: Int, c: Int, type: Byte, styleIdx: Int, num: Double, text: String?) -> Unit,
    ) {
        if (rowLow <= rowHigh) {
            for (rSlot in rowLow..rowHigh) {
                val r = sheet.rowIndices[rSlot]
                if (sheet.isRowHidden(r)) continue
                val ovRow = overlay?.rowOverrides?.get(r)
                val cellStart = sheet.rowOffsets[rSlot]
                val cellEnd = sheet.rowOffsets[rSlot + 1]
                val cIdxStart = sheet.cellCols.binarySearch(cStart, cellStart, cellEnd).let { if (it < 0) -it - 1 else it }
                for (idx in cIdxStart until cellEnd) {
                    val c = sheet.cellCols[idx]
                    if (c > cEnd) break
                    if (sheet.isColHidden(c)) continue
                    if (ovRow != null && ovRow.containsKey(c)) continue
                    val type = sheet.cellTypes[idx]
                    val sIdx = sheet.cellStyles[idx]
                    val txt = when (type) {
                        XlsxCellType.SHARED_STRING -> workbook.sharedStrings.get(sheet.cellStringRefs[idx])
                        XlsxCellType.LOCAL_STRING, XlsxCellType.ERROR -> sheet.localStrings.getOrElse(sheet.cellStringRefs[idx]) { "" }
                        else -> null
                    }
                    block(r, c, type, sIdx, sheet.cellNumbers[idx], txt)
                }
            }
        }
        if (overlay != null && overlay.rowOverrides.isNotEmpty()) {
            for ((r, ovRow) in overlay.rowOverrides) {
                if (r !in rStart..rEnd || sheet.isRowHidden(r)) continue
                for ((c, snap) in ovRow.subMap(cStart, true, cEnd, true)) {
                    if (sheet.isColHidden(c)) continue
                    val txt = if (snap.type == XlsxCellType.SHARED_STRING) {
                        workbook.sharedStrings.get(snap.sharedStringIndex)
                    } else {
                        snap.textValue
                    }
                    block(r, c, snap.type, snap.styleIndex, snap.numberValue, txt)
                }
            }
        }
    }

    // Precompute min/max for any conditional-formatting colorScale rules
    val colorScaleBounds = if (sheet.conditionalFormats.isEmpty()) emptyMap() else {
        val map = HashMap<ConditionalFormatRule.ColorScale, Pair<Double, Double>>()
        for (rule in sheet.conditionalFormats) {
            if (rule is ConditionalFormatRule.ColorScale) {
                var lo = Double.POSITIVE_INFINITY
                var hi = Double.NEGATIVE_INFINITY
                for (rng in rule.ranges) {
                    val rrEnd = rng.endRow.coerceAtMost(sheet.maxRow)
                    val ccEnd = rng.endCol.coerceAtMost(sheet.maxCol)
                    for (rr in rng.startRow..rrEnd) {
                        for (cc in rng.startCol..ccEnd) {
                            val idx = sheet.findCellIndex(rr, cc)
                            if (idx >= 0 && sheet.cellTypes[idx] == XlsxCellType.NUMBER) {
                                val v = sheet.cellNumbers[idx]
                                if (v < lo) lo = v
                                if (v > hi) hi = v
                            }
                        }
                    }
                }
                if (lo < hi) map[rule] = lo to hi
            }
        }
        map
    }

    fun cfStyleFor(row: Int, col: Int, type: Byte, num: Double): DxfStyle? {
        if (sheet.conditionalFormats.isEmpty() || type != XlsxCellType.NUMBER) return null
        for (rule in sheet.conditionalFormats) {
            if (rule.ranges.none { it.contains(row, col) }) continue
            when (rule) {
                is ConditionalFormatRule.CellIs -> {
                    val matched = when (rule.operator) {
                        CfOperator.LESS_THAN -> num < rule.formula1
                        CfOperator.LESS_THAN_OR_EQUAL -> num <= rule.formula1
                        CfOperator.GREATER_THAN -> num > rule.formula1
                        CfOperator.GREATER_THAN_OR_EQUAL -> num >= rule.formula1
                        CfOperator.EQUAL -> abs(num - rule.formula1) < 1e-12
                        CfOperator.NOT_EQUAL -> abs(num - rule.formula1) >= 1e-12
                        CfOperator.BETWEEN -> rule.formula2 != null && num in min(rule.formula1, rule.formula2)..max(rule.formula1, rule.formula2)
                        CfOperator.NOT_BETWEEN -> rule.formula2 != null && num !in min(rule.formula1, rule.formula2)..max(rule.formula1, rule.formula2)
                    }
                    if (matched) return workbook.styles.getDxf(rule.dxfId)
                }
                is ConditionalFormatRule.ColorScale -> {
                    val bounds = colorScaleBounds[rule] ?: continue
                    val t = ((num - bounds.first) / (bounds.second - bounds.first)).coerceIn(0.0, 1.0)
                    val color = lerpColorList(rule.colorsArgb, t)
                    return DxfStyle(fillColorArgb = color)
                }
            }
        }
        return null
    }

    // 2. Explicit & conditional-formatting cell fills
    forEachCell { r, c, type, styleIdx, num, _ ->
        val cf = cfStyleFor(r, c, type, num)
        val rawFill = cf?.fillColorArgb ?: styleFor(styleIdx).fillColorArgb ?: return@forEachCell
        // In dark grid mode, treat explicit pure-white fills as default canvas background so sheets stay dark
        if (darkGrid && (rawFill and 0x00FFFFFF) == 0x00FFFFFF) return@forEachCell
        val m = mergeFor(r, c)
        if (m != null && (r != m.startRow || c != m.startCol)) return@forEachCell

        val x0 = (originX + geo.colOffsets[m?.startCol ?: c] * zoom).toFloat()
        val x1 = (originX + geo.colOffsets[(m?.endCol ?: c) + 1] * zoom).toFloat()
        val y0 = (originY + geo.rowOffsets[m?.startRow ?: r] * zoom).toFloat()
        val y1 = (originY + geo.rowOffsets[(m?.endRow ?: r) + 1] * zoom).toFloat()
        drawRect(Color(rawFill), topLeft = Offset(x0, y0), size = Size(x1 - x0, y1 - y0))
    }

    // 3. Borders (heavier style wins on shared edges)
    drawIntoCanvas { canvas ->
        val nc = canvas.nativeCanvas
        forEachCell { r, c, _, styleIdx, _, _ ->
            val borders = styleFor(styleIdx).borders
            if (!borders.left.isVisible && !borders.right.isVisible &&
                !borders.top.isVisible && !borders.bottom.isVisible
            ) return@forEachCell

            val m = mergeFor(r, c)
            if (m != null && (r != m.startRow || c != m.startCol)) return@forEachCell
            val r0 = m?.startRow ?: r
            val r1 = m?.endRow ?: r
            val c0 = m?.startCol ?: c
            val c1 = m?.endCol ?: c

            val x0 = (originX + geo.colOffsets[c0] * zoom).toFloat()
            val x1 = (originX + geo.colOffsets[c1 + 1] * zoom).toFloat()
            val y0 = (originY + geo.rowOffsets[r0] * zoom).toFloat()
            val y1 = (originY + geo.rowOffsets[r1 + 1] * zoom).toFloat()

            val topSide = pickHeavier(borders.top, borderFor(r0 - 1, c0)?.bottom)
            val botSide = pickHeavier(borders.bottom, borderFor(r1 + 1, c0)?.top)
            val leftSide = pickHeavier(borders.left, borderFor(r0, c0 - 1)?.right)
            val rightSide = pickHeavier(borders.right, borderFor(r0, c1 + 1)?.left)

            if (borders.top.isVisible && topSide === borders.top) {
                drawBorderLine(nc, borderPaint, x0, y0, x1, y0, borders.top, zoom, darkGrid, false)
            }
            if (borders.bottom.isVisible && botSide === borders.bottom) {
                drawBorderLine(nc, borderPaint, x0, y1, x1, y1, borders.bottom, zoom, darkGrid, false)
            }
            if (borders.left.isVisible && leftSide === borders.left) {
                drawBorderLine(nc, borderPaint, x0, y0, x0, y1, borders.left, zoom, darkGrid, true)
            }
            if (borders.right.isVisible && rightSide === borders.right) {
                drawBorderLine(nc, borderPaint, x1, y0, x1, y1, borders.right, zoom, darkGrid, true)
            }
        }
    }

    // 4. Text rendering (clipped, or spilling into empty right neighbors, with ### for narrow numbers)
    val padX = (4.0 * geo.baseScale * zoom).toFloat()
    val padY = (2.0 * geo.baseScale * zoom).toFloat()
    val zoomBucket = (zoom * 100.0).toInt()

    drawIntoCanvas { canvas ->
        val nc = canvas.nativeCanvas
        forEachCell { r, c, type, styleIdx, num, text ->
            if (type == XlsxCellType.EMPTY) return@forEachCell
            val m = mergeFor(r, c)
            if (m != null && (r != m.startRow || c != m.startCol)) return@forEachCell

            val style = styleFor(styleIdx)
            val fmt = when (type) {
                XlsxCellType.NUMBER -> numberFormat.formatNumber(num, style.formatCode, workbook.date1904)
                XlsxCellType.SHARED_STRING, XlsxCellType.LOCAL_STRING -> numberFormat.formatText(text.orEmpty(), style.formatCode)
                XlsxCellType.BOOLEAN -> FormattedValue(if (num != 0.0) "TRUE" else "FALSE")
                XlsxCellType.ERROR -> FormattedValue(text ?: "#ERR")
                else -> return@forEachCell
            }
            val displayText = fmt.text
            if (displayText.isEmpty()) return@forEachCell

            val r0 = m?.startRow ?: r
            val r1 = m?.endRow ?: r
            val c0 = m?.startCol ?: c
            val c1 = m?.endCol ?: c

            val cellL = (originX + geo.colOffsets[c0] * zoom).toFloat()
            val cellR = (originX + geo.colOffsets[c1 + 1] * zoom).toFloat()
            val cellT = (originY + geo.rowOffsets[r0] * zoom).toFloat()
            val cellB = (originY + geo.rowOffsets[r1 + 1] * zoom).toFloat()
            val cellW = cellR - cellL
            val cellH = cellB - cellT
            if (cellW < 4f || cellH < 4f) return@forEachCell

            val cf = cfStyleFor(r, c, type, num)
            val isHyperlink = sheet.hyperlinks.containsKey(packCellKey(r, c))
            val effectiveFill = cf?.fillColorArgb ?: style.fillColorArgb
            val hasColoredFill = effectiveFill != null &&
                !(darkGrid && (effectiveFill and 0x00FFFFFF) == 0x00FFFFFF)
            val resolvedColor = fmt.colorOverrideArgb
                ?: cf?.fontColorArgb
                ?: if (style.hasExplicitFontColor) {
                    if (darkGrid && !hasColoredFill && isDarkArgb(style.fontColorArgb)) {
                        defaultTextColor
                    } else {
                        style.fontColorArgb
                    }
                } else if (isHyperlink) {
                    if (darkGrid) 0xFF8AB4F8.toInt() else 0xFF0563C1.toInt()
                } else {
                    defaultTextColor
                }

            textPaint.typeface = typefaceCache.get(style.fontName, cf?.bold ?: style.bold, cf?.italic ?: style.italic)
            textPaint.textSize = (style.fontSizePt * (4f / 3f) * geo.baseScale * zoom.toFloat()).coerceIn(6f, 120f)
            textPaint.color = resolvedColor
            textPaint.isUnderlineText = style.underline || isHyperlink
            textPaint.isStrikeThruText = style.strike

            val effectiveHAlign = when (style.hAlign) {
                XlsxHAlign.GENERAL -> when (type) {
                    XlsxCellType.NUMBER -> XlsxHAlign.RIGHT
                    XlsxCellType.BOOLEAN, XlsxCellType.ERROR -> XlsxHAlign.CENTER
                    else -> XlsxHAlign.LEFT
                }
                else -> style.hAlign
            }

            val availW = (cellW - padX * 2f).coerceAtLeast(1f)
            if (style.wrapText && displayText.length > 1) {
                val wBucket = (availW / 4f).toInt()
                val key = WrapCacheKey(displayText, styleIdx, wBucket, zoomBucket, resolvedColor)
                val layout = wrapCache.getOrPut(key) {
                    val align = when (effectiveHAlign) {
                        XlsxHAlign.CENTER, XlsxHAlign.CENTER_CONTINUOUS -> Layout.Alignment.ALIGN_CENTER
                        XlsxHAlign.RIGHT -> Layout.Alignment.ALIGN_OPPOSITE
                        else -> Layout.Alignment.ALIGN_NORMAL
                    }
                    StaticLayout.Builder.obtain(
                        displayText, 0, displayText.length, textPaint, availW.toInt().coerceAtLeast(1),
                    )
                        .setAlignment(align)
                        .setIncludePad(false)
                        .build()
                }
                val dy = when (style.vAlign) {
                    XlsxVAlign.TOP -> cellT + padY
                    XlsxVAlign.CENTER -> cellT + (cellH - layout.height) / 2f
                    else -> cellB - layout.height - padY
                }.coerceAtLeast(cellT)
                nc.save()
                scratchRect.set(cellL + 1f, cellT + 1f, cellR - 1f, cellB - 1f)
                nc.clipRect(scratchRect)
                nc.translate(cellL + padX, dy)
                layout.draw(nc)
                nc.restore()
            } else {
                val measured = textPaint.measureText(displayText)
                val drawTextStr = if (type == XlsxCellType.NUMBER && measured > availW) {
                    val hashW = textPaint.measureText("#").coerceAtLeast(1f)
                    "#".repeat((availW / hashW).toInt().coerceIn(1, 24))
                } else {
                    displayText
                }
                val finalWidth = if (drawTextStr === displayText) measured else textPaint.measureText(drawTextStr)

                var clipRight = cellR
                if (type != XlsxCellType.NUMBER && effectiveHAlign == XlsxHAlign.LEFT && finalWidth > availW && m == null) {
                    var ncCol = c1 + 1
                    while (ncCol <= cEnd && ncCol < geo.totalCols && isCellEmpty(r0, ncCol)) {
                        clipRight = (originX + geo.colOffsets[ncCol + 1] * zoom).toFloat()
                        if (clipRight - cellL - padX >= finalWidth) break
                        ncCol++
                    }
                }

                val drawX = when (effectiveHAlign) {
                    XlsxHAlign.RIGHT -> cellR - padX - finalWidth
                    XlsxHAlign.CENTER, XlsxHAlign.CENTER_CONTINUOUS -> cellL + (cellW - finalWidth) / 2f
                    else -> cellL + padX
                }
                val fm = textPaint.fontMetrics
                val textH = fm.descent - fm.ascent
                val drawY = when (style.vAlign) {
                    XlsxVAlign.TOP -> cellT + padY - fm.ascent
                    XlsxVAlign.CENTER -> cellT + (cellH - textH) / 2f - fm.ascent
                    else -> cellB - padY - fm.descent
                }

                nc.save()
                scratchRect.set(cellL + 1f, cellT + 1f, clipRight - 1f, cellB - 1f)
                nc.clipRect(scratchRect)
                nc.drawText(drawTextStr, drawX, drawY, textPaint)
                nc.restore()
            }
        }
    }

    // 4b. Read-only comment indicator triangles (top-right orange corner)
    if (sheet.comments.isNotEmpty()) {
        val triSize = (6f * geo.baseScale * zoom.toFloat()).coerceIn(4f, 14f)
        val commentColor = Color(0xFFFF9800)
        for (packed in sheet.comments.keys) {
            val r = (packed ushr 32).toInt()
            val c = (packed and 0xFFFFFFFFL).toInt()
            if (r !in rStart..rEnd || c !in cStart..cEnd) continue
            if (sheet.isRowHidden(r) || sheet.isColHidden(c)) continue
            val x1 = (originX + geo.colOffsets[c + 1] * zoom).toFloat()
            val y0 = (originY + geo.rowOffsets[r] * zoom).toFloat()
            val path = androidx.compose.ui.graphics.Path().apply {
                moveTo(x1 - triSize, y0)
                lineTo(x1, y0)
                lineTo(x1, y0 + triSize)
                close()
            }
            drawPath(path, commentColor)
        }
    }

    // 5. Selection overlay
    val sel = selection.normalized
    if (sel.endRow >= rStart && sel.startRow <= rEnd && sel.endCol >= cStart && sel.startCol <= cEnd) {
        val sx0 = (originX + geo.colOffsets[sel.startCol.coerceIn(0, geo.totalCols - 1)] * zoom).toFloat()
        val sx1 = (originX + geo.colOffsets[(sel.endCol + 1).coerceIn(0, geo.totalCols)] * zoom).toFloat()
        val sy0 = (originY + geo.rowOffsets[sel.startRow.coerceIn(0, geo.totalRows - 1)] * zoom).toFloat()
        val sy1 = (originY + geo.rowOffsets[(sel.endRow + 1).coerceIn(0, geo.totalRows)] * zoom).toFloat()
        if (!sel.isSingleCell()) {
            drawRect(primaryFillColor, topLeft = Offset(sx0, sy0), size = Size(sx1 - sx0, sy1 - sy0))
        }
        drawRect(
            color = primaryColor,
            topLeft = Offset(sx0, sy0),
            size = Size(sx1 - sx0, sy1 - sy0),
            style = androidx.compose.ui.graphics.drawscope.Stroke(width = 2.dp.toPx()),
        )
        // Google Sheets-style selection corner handles
        val handleR = 4.5.dp.toPx()
        drawCircle(primaryColor, radius = handleR, center = Offset(sx0, sy0))
        drawCircle(primaryColor, radius = handleR, center = Offset(sx1, sy1))
    }

    // Active cell crisp ring when multi-cell selected
    if (!sel.isSingleCell() && activeCell.row in rStart..rEnd && activeCell.col in cStart..cEnd) {
        val ax0 = (originX + geo.colOffsets[activeCell.col] * zoom).toFloat()
        val ax1 = (originX + geo.colOffsets[activeCell.col + 1] * zoom).toFloat()
        val ay0 = (originY + geo.rowOffsets[activeCell.row] * zoom).toFloat()
        val ay1 = (originY + geo.rowOffsets[activeCell.row + 1] * zoom).toFloat()
        drawRect(
            color = primaryColor,
            topLeft = Offset(ax0, ay0),
            size = Size(ax1 - ax0, ay1 - ay0),
            style = androidx.compose.ui.graphics.drawscope.Stroke(width = 1.5.dp.toPx()),
        )
    }
}

private fun lerpColorList(colors: List<Int>, t: Double): Int {
    if (colors.isEmpty()) return 0xFFFFFFFF.toInt()
    if (colors.size == 1) return colors[0]
    val scaled = t * (colors.size - 1)
    val idx = scaled.toInt().coerceIn(0, colors.size - 2)
    val f = scaled - idx
    val c0 = colors[idx]
    val c1 = colors[idx + 1]
    val r = (((c0 ushr 16) and 0xFF) + (((c1 ushr 16) and 0xFF) - ((c0 ushr 16) and 0xFF)) * f).toInt().coerceIn(0, 255)
    val g = (((c0 ushr 8) and 0xFF) + (((c1 ushr 8) and 0xFF) - ((c0 ushr 8) and 0xFF)) * f).toInt().coerceIn(0, 255)
    val b = ((c0 and 0xFF) + ((c1 and 0xFF) - (c0 and 0xFF)) * f).toInt().coerceIn(0, 255)
    return (0xFF shl 24) or (r shl 16) or (g shl 8) or b
}

private fun isDarkArgb(argb: Int): Boolean {
    val r = (argb ushr 16) and 0xFF
    val g = (argb ushr 8) and 0xFF
    val b = argb and 0xFF
    val luma = 0.2126 * r + 0.7152 * g + 0.0722 * b
    return luma < 45.0
}

private fun neighborBorder(workbook: XlsxWorkbook, sheet: SheetData, row: Int, col: Int): XlsxBorders? {
    if (row < 0 || col < 0) return null
    val idx = sheet.findCellIndex(row, col)
    if (idx < 0) return null
    return workbook.styles.get(sheet.cellStyles[idx]).borders
}

private fun pickHeavier(a: XlsxBorderSide, b: XlsxBorderSide?): XlsxBorderSide {
    if (b == null || !b.isVisible) return a
    return if (b.style.rank > a.style.rank) b else a
}

private fun drawBorderLine(
    canvas: android.graphics.Canvas,
    paint: Paint,
    x0: Float,
    y0: Float,
    x1: Float,
    y1: Float,
    side: XlsxBorderSide,
    zoom: Double,
    darkGrid: Boolean,
    vertical: Boolean,
) {
    val color = if (darkGrid && isDarkArgb(side.colorArgb)) 0xFFBBBBBB.toInt() else side.colorArgb
    paint.color = color
    val z = zoom.toFloat().coerceAtLeast(0.5f)
    val baseW = when (side.style) {
        XlsxBorderStyle.HAIR -> 0.8f
        XlsxBorderStyle.THIN, XlsxBorderStyle.DOTTED, XlsxBorderStyle.DASHED,
        XlsxBorderStyle.DASH_DOT, XlsxBorderStyle.DASH_DOT_DOT -> 1.2f * z
        XlsxBorderStyle.MEDIUM, XlsxBorderStyle.MEDIUM_DASHED,
        XlsxBorderStyle.MEDIUM_DASH_DOT, XlsxBorderStyle.MEDIUM_DASH_DOT_DOT,
        XlsxBorderStyle.SLANT_DASH_DOT -> 2.2f * z
        XlsxBorderStyle.THICK -> 3.4f * z
        XlsxBorderStyle.DOUBLE -> 1.0f * z
        XlsxBorderStyle.NONE -> return
    }
    paint.strokeWidth = baseW
    paint.pathEffect = when (side.style) {
        XlsxBorderStyle.DOTTED -> DashPathEffect(floatArrayOf(2f * z, 2.5f * z), 0f)
        XlsxBorderStyle.DASHED, XlsxBorderStyle.MEDIUM_DASHED -> DashPathEffect(floatArrayOf(6f * z, 3f * z), 0f)
        XlsxBorderStyle.DASH_DOT, XlsxBorderStyle.MEDIUM_DASH_DOT, XlsxBorderStyle.SLANT_DASH_DOT ->
            DashPathEffect(floatArrayOf(6f * z, 2.5f * z, 2f * z, 2.5f * z), 0f)
        XlsxBorderStyle.DASH_DOT_DOT, XlsxBorderStyle.MEDIUM_DASH_DOT_DOT ->
            DashPathEffect(floatArrayOf(6f * z, 2.5f * z, 2f * z, 2f * z, 2f * z, 2.5f * z), 0f)
        else -> null
    }

    if (side.style == XlsxBorderStyle.DOUBLE) {
        val off = 1.4f * z
        if (vertical) {
            canvas.drawLine(x0 - off, y0, x1 - off, y1, paint)
            canvas.drawLine(x0 + off, y0, x1 + off, y1, paint)
        } else {
            canvas.drawLine(x0, y0 - off, x1, y1 - off, paint)
            canvas.drawLine(x0, y0 + off, x1, y1 + off, paint)
        }
    } else {
        canvas.drawLine(x0, y0, x1, y1, paint)
    }
}
