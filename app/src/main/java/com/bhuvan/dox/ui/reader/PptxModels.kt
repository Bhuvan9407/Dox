package com.bhuvan.dox.ui.reader

/** OOXML PowerPoint unit constants. */
object PptxUnits {
    const val EMU_PER_INCH = 914_400.0
    const val EMU_PER_PT = 12_700.0
    const val DEFAULT_INSET_LR_EMU = 91_440.0
    const val DEFAULT_INSET_TB_EMU = 45_720.0
    const val DEFAULT_SLIDE_CX = 12_192_000L // 13.333 in (16:9 widescreen)
    const val DEFAULT_SLIDE_CY = 6_858_000L  // 7.5 in
    const val ANGLE_UNIT_PER_DEG = 60_000.0
}

/** 2D transform rectangle + rotation/flips + optional group child coordinate space. */
data class PptxTransform(
    val x: Double = 0.0,
    val y: Double = 0.0,
    val cx: Double = 0.0,
    val cy: Double = 0.0,
    val rotDeg: Float = 0f,
    val flipH: Boolean = false,
    val flipV: Boolean = false,
    val chOffX: Double = 0.0,
    val chOffY: Double = 0.0,
    val chExtX: Double = 0.0,
    val chExtY: Double = 0.0,
) {
    val isValid: Boolean get() = cx > 0.0 || cy > 0.0
}

sealed interface PptxFill {
    data object None : PptxFill
    data class Solid(val colorArgb: Int) : PptxFill
    data class Gradient(
        val stops: List<Pair<Float, Int>>, // (pos 0..1, argb)
        val angleDeg: Float = 90f,
        val radial: Boolean = false,
    ) : PptxFill
    data class Pattern(val preset: String, val fgArgb: Int, val bgArgb: Int) : PptxFill
    data class Picture(
        val mediaPath: String,
        val alpha: Float = 1f,
        val cropL: Float = 0f,
        val cropT: Float = 0f,
        val cropR: Float = 0f,
        val cropB: Float = 0f,
    ) : PptxFill
}

enum class PptxDashStyle { SOLID, DOT, DASH, DASH_DOT, LG_DASH, LG_DASH_DOT, SYS_DOT, SYS_DASH }
enum class PptxArrowType { NONE, TRIANGLE, STEALTH, DIAMOND, OVAL, ARROW }

data class PptxArrowEnd(
    val type: PptxArrowType = PptxArrowType.NONE,
    val width: String = "med",
    val length: String = "med",
)

data class PptxLine(
    val widthEmu: Double = 12_700.0,
    val fill: PptxFill = PptxFill.None,
    val dash: PptxDashStyle = PptxDashStyle.SOLID,
    val headEnd: PptxArrowEnd = PptxArrowEnd(),
    val tailEnd: PptxArrowEnd = PptxArrowEnd(),
) {
    val isVisible: Boolean get() = widthEmu > 0.0 && fill !is PptxFill.None
}

data class PptxShadow(
    val blurRadEmu: Double = 0.0,
    val distEmu: Double = 0.0,
    val dirDeg: Float = 45f,
    val colorArgb: Int = 0x55000000,
)

data class PptxGlow(
    val radiusEmu: Double = 63_500.0,
    val colorArgb: Int = 0x882563EB.toInt(),
)

data class PptxReflection(
    val blurRadEmu: Double = 6_350.0,
    val startAlpha: Float = 0.45f,
    val endAlpha: Float = 0.0f,
    val distEmu: Double = 0.0,
)

enum class PptxChartType { BAR, COLUMN, LINE, PIE }

data class PptxChartSeries(
    val name: String,
    val values: List<Double>,
    val colorArgb: Int,
)

data class PptxChart(
    val type: PptxChartType,
    val title: String = "",
    val categories: List<String> = emptyList(),
    val series: List<PptxChartSeries> = emptyList(),
)

enum class PptxTextAnchor { TOP, CENTER, BOTTOM }
enum class PptxTextAlign { LEFT, CENTER, RIGHT, JUSTIFY, DISTRIBUTED }

sealed interface PptxBullet {
    data object None : PptxBullet
    data class Char(val symbol: String, val colorArgb: Int? = null, val sizePct: Float = 100f) : PptxBullet
    data class AutoNum(val type: String, val startAt: Int = 1, val colorArgb: Int? = null, val sizePct: Float = 100f) : PptxBullet
}

data class PptxTextRun(
    val text: String,
    val bold: Boolean = false,
    val italic: Boolean = false,
    val underline: Boolean = false,
    val strike: Boolean = false,
    val fontSizePt: Float = 18f,
    val fontFamily: String = "Calibri",
    val colorArgb: Int = 0xFF000000.toInt(),
    val hyperlink: String? = null,
    val isBreak: Boolean = false,
)

data class PptxParagraph(
    val level: Int = 0,
    val align: PptxTextAlign = PptxTextAlign.LEFT,
    val rtl: Boolean = false,
    val marginLeftEmu: Double = 0.0,
    val indentEmu: Double = 0.0,
    val spaceBeforePt: Float = 0f,
    val spaceAfterPt: Float = 0f,
    val lineSpacingPct: Float = 100f,
    val lineSpacingFixedPt: Float? = null,
    val bullet: PptxBullet = PptxBullet.None,
    val runs: List<PptxTextRun> = emptyList(),
) {
    val plainText: String get() = runs.joinToString("") { if (it.isBreak) "\n" else it.text }
}

data class PptxTextBody(
    val anchor: PptxTextAnchor = PptxTextAnchor.TOP,
    val insetLeftEmu: Double = PptxUnits.DEFAULT_INSET_LR_EMU,
    val insetRightEmu: Double = PptxUnits.DEFAULT_INSET_LR_EMU,
    val insetTopEmu: Double = PptxUnits.DEFAULT_INSET_TB_EMU,
    val insetBottomEmu: Double = PptxUnits.DEFAULT_INSET_TB_EMU,
    val fontScale: Float = 1f,          // normAutofit fontScale (e.g. 0.85f)
    val lineSpaceReduction: Float = 0f, // normAutofit lnSpcReduction (e.g. 0.1f)
    val wrap: Boolean = true,
    val vertical: String? = null,
    val numColumns: Int = 1,
    val paragraphs: List<PptxParagraph> = emptyList(),
) {
    val isEmpty: Boolean get() = paragraphs.all { it.runs.isEmpty() }
    val plainText: String get() = paragraphs.joinToString("\n") { it.plainText }
}

/** Custom geometry path element for `a:custGeom`. */
sealed interface PptxPathCmd {
    data class MoveTo(val x: Float, val y: Float) : PptxPathCmd
    data class LineTo(val x: Float, val y: Float) : PptxPathCmd
    data class CubicTo(val x1: Float, val y1: Float, val x2: Float, val y2: Float, val x3: Float, val y3: Float) : PptxPathCmd
    data class QuadTo(val x1: Float, val y1: Float, val x2: Float, val y2: Float) : PptxPathCmd
    data object Close : PptxPathCmd
}

data class PptxCustomPath(
    val w: Float,
    val h: Float,
    val commands: List<PptxPathCmd>,
    val fill: Boolean = true,
    val stroke: Boolean = true,
)

/** Renderable geometry on a slide or group. */
sealed interface PptxShape {
    val id: String
    val name: String
    val transform: PptxTransform
    val phType: String?
    val phIdx: String?
    val altText: String

    data class AutoShape(
        override val id: String,
        override val name: String,
        override val transform: PptxTransform,
        override val phType: String? = null,
        override val phIdx: String? = null,
        override val altText: String = "",
        val presetGeom: String = "rect",
        val adjusts: Map<String, Float> = emptyMap(),
        val customPaths: List<PptxCustomPath> = emptyList(),
        val fill: PptxFill = PptxFill.None,
        val line: PptxLine = PptxLine(),
        val shadow: PptxShadow? = null,
        val glow: PptxGlow? = null,
        val reflection: PptxReflection? = null,
        val textBody: PptxTextBody? = null,
        val isConnector: Boolean = false,
    ) : PptxShape

    data class PictureShape(
        override val id: String,
        override val name: String,
        override val transform: PptxTransform,
        override val phType: String? = null,
        override val phIdx: String? = null,
        override val altText: String = "",
        val mediaPath: String,
        val cropL: Float = 0f,
        val cropT: Float = 0f,
        val cropR: Float = 0f,
        val cropB: Float = 0f,
        val alpha: Float = 1f,
        val presetGeom: String = "rect",
        val line: PptxLine = PptxLine(),
        val shadow: PptxShadow? = null,
        val glow: PptxGlow? = null,
        val reflection: PptxReflection? = null,
    ) : PptxShape

    data class GroupShape(
        override val id: String,
        override val name: String,
        override val transform: PptxTransform,
        override val phType: String? = null,
        override val phIdx: String? = null,
        override val altText: String = "",
        val children: List<PptxShape>,
    ) : PptxShape

    data class TableShape(
        override val id: String,
        override val name: String,
        override val transform: PptxTransform,
        override val phType: String? = null,
        override val phIdx: String? = null,
        override val altText: String = "",
        val table: PptxTable,
    ) : PptxShape

    data class ChartShape(
        override val id: String,
        override val name: String,
        override val transform: PptxTransform,
        override val phType: String? = null,
        override val phIdx: String? = null,
        override val altText: String = "",
        val chart: PptxChart,
    ) : PptxShape

    data class SmartArtShape(
        override val id: String,
        override val name: String,
        override val transform: PptxTransform,
        override val phType: String? = null,
        override val phIdx: String? = null,
        override val altText: String = "",
        val cachedShapes: List<PptxShape>,
    ) : PptxShape

    data class PlaceholderShape(
        override val id: String,
        override val name: String,
        override val transform: PptxTransform,
        override val phType: String? = null,
        override val phIdx: String? = null,
        override val altText: String = "",
        val kind: String, // "Chart", "Video", "OLE Object", "EMF/WMF"
        val label: String,
    ) : PptxShape
}

data class PptxTableCell(
    val textBody: PptxTextBody?,
    val fill: PptxFill = PptxFill.None,
    val borderL: PptxLine = PptxLine(),
    val borderR: PptxLine = PptxLine(),
    val borderT: PptxLine = PptxLine(),
    val borderB: PptxLine = PptxLine(),
    val gridSpan: Int = 1,
    val rowSpan: Int = 1,
    val hMerge: Boolean = false,
    val vMerge: Boolean = false,
    val insetLeftEmu: Double = PptxUnits.DEFAULT_INSET_LR_EMU,
    val insetRightEmu: Double = PptxUnits.DEFAULT_INSET_LR_EMU,
    val insetTopEmu: Double = PptxUnits.DEFAULT_INSET_TB_EMU,
    val insetBottomEmu: Double = PptxUnits.DEFAULT_INSET_TB_EMU,
    val anchor: PptxTextAnchor = PptxTextAnchor.TOP,
)

data class PptxTableRow(
    val heightEmu: Double,
    val cells: List<PptxTableCell>,
)

data class PptxTable(
    val colWidthsEmu: DoubleArray,
    val rows: List<PptxTableRow>,
    val firstRow: Boolean = false,
    val bandRow: Boolean = false,
)

enum class PptxTransitionType {
    NONE, FADE, PUSH, WIPE, SPLIT, COVER, UNCOVER, ZOOM
}

/** Basic slideshow animation effect types parsed from `<p:timing>`. */
enum class PptxAnimationEffectType {
    APPEAR, FADE, FLY_IN, FLY_OUT, WIPE, ZOOM, FLOAT, SPLIT
}

/** A single animated shape effect within a click step. */
data class PptxAnimationEffect(
    val shapeId: String,
    val type: PptxAnimationEffectType = PptxAnimationEffectType.FADE,
    val isExit: Boolean = false,
    val direction: String = "b",
    val durationMs: Int = 400,
)

/** One click step in a slideshow: all parallel effects revealed/triggered together. */
data class PptxAnimationStep(
    val effects: List<PptxAnimationEffect>,
) {
    val shapeIds: Set<String> get() = effects.map { it.shapeId }.toSet()
    val entranceShapeIds: Set<String> get() = effects.filter { !it.isExit }.map { it.shapeId }.toSet()
    val exitShapeIds: Set<String> get() = effects.filter { it.isExit }.map { it.shapeId }.toSet()
}

data class PptxTransition(
    val type: PptxTransitionType = PptxTransitionType.NONE,
    val durationMs: Int = 450,
    val direction: String = "l",
    val advanceAfterMs: Int? = null,
)

data class PptxSlideMeta(
    val index: Int,
    val slideId: Int,
    val xmlPath: String,
    val isHidden: Boolean = false,
    val titleHint: String = "",
    val notesPath: String? = null,
    val transition: PptxTransition = PptxTransition(),
)

data class PptxSlide(
    val meta: PptxSlideMeta,
    val background: PptxFill,
    val shapes: List<PptxShape>,
    val notesText: String = "",
    val transition: PptxTransition = meta.transition,
    val animations: List<PptxAnimationStep> = emptyList(),
) {
    /** Concatenated plain text of all shapes for instant Find-in-deck search. */
    val searchableText: String by lazy {
        val sb = StringBuilder()
        fun walk(list: List<PptxShape>) {
            for (sh in list) {
                when (sh) {
                    is PptxShape.AutoShape -> sh.textBody?.plainText?.let { if (it.isNotBlank()) sb.append(it).append('\n') }
                    is PptxShape.GroupShape -> walk(sh.children)
                    is PptxShape.TableShape -> sh.table.rows.forEach { r ->
                        r.cells.forEach { c -> c.textBody?.plainText?.let { if (it.isNotBlank()) sb.append(it).append('\n') } }
                    }
                    is PptxShape.SmartArtShape -> walk(sh.cachedShapes)
                    else -> {}
                }
            }
        }
        walk(shapes)
        if (notesText.isNotBlank()) sb.append(notesText)
        sb.toString()
    }
}

/** Loaded presentation metadata + lazily cached rendered slide trees. */
class PptxPresentation(
    val sourcePath: String,
    val slideWidthEmu: Long,
    val slideHeightEmu: Long,
    val theme: OoxmlTheme,
    slides: List<PptxSlideMeta>,
    private val cache: MutableMap<Int, PptxSlide> = HashMap(),
) {
    var slides: List<PptxSlideMeta> = slides
        private set

    val aspectRatio: Float
        get() = (slideWidthEmu.toFloat() / slideHeightEmu.coerceAtLeast(1L).toFloat()).coerceIn(0.4f, 4f)

    fun getCachedSlide(index: Int): PptxSlide? = synchronized(cache) { cache[index] }
    fun putCachedSlide(index: Int, slide: PptxSlide) = synchronized(cache) { cache[index] = slide }
    fun invalidateSlide(index: Int) = synchronized(cache) { cache.remove(index) }
    fun invalidateAll() = synchronized(cache) { cache.clear() }
    fun replaceSlides(newSlides: List<PptxSlideMeta>) {
        slides = newSlides
        invalidateAll()
    }
}

/** Categorized error thrown when opening unsupported or malformed PowerPoint files. */
sealed class PptxOpenException(message: String, cause: Throwable? = null) : Exception(message, cause) {
    class EncryptedFile : PptxOpenException("This PowerPoint file is password-protected or encrypted.")
    class LegacyPpt : PptxOpenException("Legacy binary .ppt files aren't supported yet. Open it with another app or save as .pptx.")
    class InvalidArchive(message: String, cause: Throwable? = null) : PptxOpenException(message, cause)
}
