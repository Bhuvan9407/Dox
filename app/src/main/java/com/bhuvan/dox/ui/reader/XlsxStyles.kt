package com.bhuvan.dox.ui.reader

import org.xmlpull.v1.XmlPullParser
import java.io.InputStream
import kotlin.math.roundToInt

/**
 * Parses `xl/theme/theme1.xml` and `xl/styles.xml` into a resolved [StyleTable]
 * with theme colors + tint math and standard OOXML indexed colors.
 */
object XlsxStyles {

    /** Standard OOXML 64-entry indexed color table (0..63), plus 64/65 system foreground/background. */
    private val DEFAULT_INDEXED_COLORS = intArrayOf(
        0xFF000000.toInt(), 0xFFFFFFFF.toInt(), 0xFFFF0000.toInt(), 0xFF00FF00.toInt(),
        0xFF0000FF.toInt(), 0xFFFFFF00.toInt(), 0xFFFF00FF.toInt(), 0xFF00FFFF.toInt(),
        0xFF000000.toInt(), 0xFFFFFFFF.toInt(), 0xFFFF0000.toInt(), 0xFF00FF00.toInt(),
        0xFF0000FF.toInt(), 0xFFFFFF00.toInt(), 0xFFFF00FF.toInt(), 0xFF00FFFF.toInt(),
        0xFF800000.toInt(), 0xFF008000.toInt(), 0xFF000080.toInt(), 0xFF808000.toInt(),
        0xFF800080.toInt(), 0xFF008080.toInt(), 0xFFC0C0C0.toInt(), 0xFF808080.toInt(),
        0xFF9999FF.toInt(), 0xFF993366.toInt(), 0xFFFFFFCC.toInt(), 0xFFCCFFFF.toInt(),
        0xFF660066.toInt(), 0xFFFF8080.toInt(), 0xFF0066CC.toInt(), 0xFFCCCCFF.toInt(),
        0xFF000080.toInt(), 0xFFFF00FF.toInt(), 0xFFFFFF00.toInt(), 0xFF00FFFF.toInt(),
        0xFF800080.toInt(), 0xFF800000.toInt(), 0xFF008080.toInt(), 0xFF0000FF.toInt(),
        0xFF00CCFF.toInt(), 0xFFCCFFFF.toInt(), 0xFFCCFFCC.toInt(), 0xFFFFFF99.toInt(),
        0xFF99CCFF.toInt(), 0xFFFF99CC.toInt(), 0xFFCC99FF.toInt(), 0xFFFFCC99.toInt(),
        0xFF3366FF.toInt(), 0xFF33CCCC.toInt(), 0xFF99CC00.toInt(), 0xFFFFCC00.toInt(),
        0xFFFF9900.toInt(), 0xFFFF6600.toInt(), 0xFF666699.toInt(), 0xFF969696.toInt(),
        0xFF003366.toInt(), 0xFF339966.toInt(), 0xFF003300.toInt(), 0xFF333300.toInt(),
        0xFF993300.toInt(), 0xFF993366.toInt(), 0xFF333399.toInt(), 0xFF333333.toInt(),
        0xFF000000.toInt(), 0xFFFFFFFF.toInt(),
    )

    /** Office default 12-color theme scheme fallback when `theme1.xml` is missing. */
    val DEFAULT_THEME_COLORS = intArrayOf(
        0xFFFFFFFF.toInt(), // 0 lt1 (note Excel swaps 0/1 relative to clrScheme dk1/lt1)
        0xFF000000.toInt(), // 1 dk1
        0xFFE7E6E6.toInt(), // 2 lt2
        0xFF44546A.toInt(), // 3 dk2
        0xFF4472C4.toInt(), // 4 accent1
        0xFFED7D31.toInt(), // 5 accent2
        0xFFA5A5A5.toInt(), // 6 accent3
        0xFFFFC000.toInt(), // 7 accent4
        0xFF5B9BD5.toInt(), // 8 accent5
        0xFF70AD47.toInt(), // 9 accent6
        0xFF0563C1.toInt(), // 10 hlink
        0xFF954F72.toInt(), // 11 folHlink
    )

    fun parseTheme(input: InputStream?, parserFactory: () -> XmlPullParser): IntArray {
        if (input == null) return DEFAULT_THEME_COLORS.copyOf()
        val colors = DEFAULT_THEME_COLORS.copyOf()
        val parser = parserFactory()
        parser.setInput(input, "UTF-8")

        var inClrScheme = false
        var slot = -1
        var event = parser.eventType
        while (event != XmlPullParser.END_DOCUMENT) {
            when (event) {
                XmlPullParser.START_TAG -> {
                    val name = parser.localNameOrRaw()
                    when {
                        name == "clrScheme" -> inClrScheme = true
                        inClrScheme && slot < 0 -> slot = themeSlotIndex(name)
                        inClrScheme && slot >= 0 && name == "srgbClr" -> {
                            parseHexRgb(parser.getAttributeValue(null, "val"))?.let {
                                colors[slot] = it
                            }
                        }
                        inClrScheme && slot >= 0 && name == "sysClr" -> {
                            parseHexRgb(parser.getAttributeValue(null, "lastClr"))?.let {
                                colors[slot] = it
                            }
                        }
                    }
                }
                XmlPullParser.END_TAG -> {
                    val name = parser.localNameOrRaw()
                    if (name == "clrScheme") {
                        break
                    } else if (inClrScheme && themeSlotIndex(name) == slot && slot >= 0) {
                        slot = -1
                    }
                }
            }
            event = parser.next()
        }
        return colors
    }

    /**
     * Maps `clrScheme` element names to OOXML `theme="N"` attribute index.
     * Note the SpreadsheetML quirk: `lt1` = 0, `dk1` = 1, `lt2` = 2, `dk2` = 3.
     */
    private fun themeSlotIndex(name: String): Int = when (name) {
        "lt1" -> 0
        "dk1" -> 1
        "lt2" -> 2
        "dk2" -> 3
        "accent1" -> 4
        "accent2" -> 5
        "accent3" -> 6
        "accent4" -> 7
        "accent5" -> 8
        "accent6" -> 9
        "hlink" -> 10
        "folHlink" -> 11
        else -> -1
    }

    private data class FontDef(
        val name: String = "Calibri",
        val sizePt: Float = 11f,
        val colorArgb: Int = 0xFF000000.toInt(),
        val hasExplicitColor: Boolean = false,
        val bold: Boolean = false,
        val italic: Boolean = false,
        val underline: Boolean = false,
        val strike: Boolean = false,
    )

    private data class RawXf(
        val numFmtId: Int = 0,
        val fontId: Int = 0,
        val fillId: Int = 0,
        val borderId: Int = 0,
        val hAlign: XlsxHAlign = XlsxHAlign.GENERAL,
        val vAlign: XlsxVAlign = XlsxVAlign.BOTTOM,
        val wrapText: Boolean = false,
        val indent: Int = 0,
        val rotation: Int = 0,
    )

    fun parseStyles(
        input: InputStream?,
        themeColors: IntArray,
        parserFactory: () -> XmlPullParser,
    ): StyleTable {
        if (input == null) return StyleTable()

        val customNumFmts = HashMap<Int, String>()
        val indexedColors = DEFAULT_INDEXED_COLORS.copyOf()
        val fonts = ArrayList<FontDef>()
        val fills = ArrayList<Int?>()
        val borders = ArrayList<XlsxBorders>()
        val xfs = ArrayList<RawXf>()
        val dxfs = ArrayList<DxfStyle>()

        val parser = parserFactory()
        parser.setInput(input, "UTF-8")

        var section = ""
        var curDxf: DxfStyle? = null
        var inDxfFont = false
        var inDxfFill = false
        var curFont: FontDef? = null
        var curFillPattern: String? = null
        var curFillColor: Int? = null
        var inFill = false
        var curBorderSide: String? = null
        var curBorderStyle: XlsxBorderStyle = XlsxBorderStyle.NONE
        var curBorderColor: Int = 0xFF000000.toInt()
        var curLeft = XlsxBorderSide()
        var curRight = XlsxBorderSide()
        var curTop = XlsxBorderSide()
        var curBottom = XlsxBorderSide()
        var inBorder = false
        var curXf: RawXf? = null
        var customIndexedPos = 0

        var event = parser.eventType
        while (event != XmlPullParser.END_DOCUMENT) {
            when (event) {
                XmlPullParser.START_TAG -> {
                    val name = parser.localNameOrRaw()
                    when (name) {
                        "numFmts", "fonts", "fills", "borders", "cellXfs", "cellStyleXfs", "indexedColors", "dxfs" -> {
                            section = name
                            if (name == "indexedColors") customIndexedPos = 0
                        }
                        "dxf" -> if (section == "dxfs") curDxf = DxfStyle()
                        "numFmt" -> if (section == "numFmts") {
                            val id = parser.getAttributeValue(null, "numFmtId")?.toIntOrNull()
                            val code = parser.getAttributeValue(null, "formatCode")
                            if (id != null && code != null) customNumFmts[id] = code
                        }
                        "rgbColor" -> if (section == "indexedColors" && customIndexedPos < indexedColors.size) {
                            parseHexRgb(parser.getAttributeValue(null, "rgb"))?.let {
                                indexedColors[customIndexedPos] = it
                            }
                            customIndexedPos++
                        }
                        "font" -> if (section == "fonts") curFont = FontDef() else if (section == "dxfs" && curDxf != null) inDxfFont = true
                        "b" -> if (curFont != null) {
                            val v = parser.getAttributeValue(null, "val")
                            curFont = curFont!!.copy(bold = v != "0" && v != "false")
                        } else if (inDxfFont && curDxf != null) {
                            val v = parser.getAttributeValue(null, "val")
                            curDxf = curDxf!!.copy(bold = v != "0" && v != "false")
                        }
                        "i" -> if (curFont != null) {
                            val v = parser.getAttributeValue(null, "val")
                            curFont = curFont!!.copy(italic = v != "0" && v != "false")
                        } else if (inDxfFont && curDxf != null) {
                            val v = parser.getAttributeValue(null, "val")
                            curDxf = curDxf!!.copy(italic = v != "0" && v != "false")
                        }
                        "u" -> curFont?.let {
                            val v = parser.getAttributeValue(null, "val")
                            curFont = it.copy(underline = v != "none" && v != "0" && v != "false")
                        }
                        "strike" -> curFont?.let {
                            val v = parser.getAttributeValue(null, "val")
                            curFont = it.copy(strike = v != "0" && v != "false")
                        }
                        "sz" -> curFont?.let {
                            val sz = parser.getAttributeValue(null, "val")?.toFloatOrNull()
                            if (sz != null && sz > 0f) curFont = it.copy(sizePt = sz)
                        }
                        "name" -> curFont?.let {
                            val fName = parser.getAttributeValue(null, "val")
                            if (!fName.isNullOrBlank()) curFont = it.copy(name = fName)
                        }
                        "fill" -> if (section == "fills") {
                            inFill = true
                            curFillPattern = null
                            curFillColor = null
                        } else if (section == "dxfs" && curDxf != null) {
                            inDxfFill = true
                        }
                        "patternFill" -> if (inFill) {
                            curFillPattern = parser.getAttributeValue(null, "patternType")
                        }
                        "fgColor" -> if (inFill) {
                            curFillColor = resolveColor(parser, themeColors, indexedColors)
                        } else if (inDxfFill && curDxf != null) {
                            resolveColor(parser, themeColors, indexedColors)?.let {
                                curDxf = curDxf!!.copy(fillColorArgb = it)
                            }
                        }
                        "bgColor" -> if (inDxfFill && curDxf != null && curDxf!!.fillColorArgb == null) {
                            resolveColor(parser, themeColors, indexedColors)?.let {
                                curDxf = curDxf!!.copy(fillColorArgb = it)
                            }
                        }
                        "border" -> if (section == "borders") {
                            inBorder = true
                            curLeft = XlsxBorderSide()
                            curRight = XlsxBorderSide()
                            curTop = XlsxBorderSide()
                            curBottom = XlsxBorderSide()
                        }
                        "left", "start" -> if (inBorder) {
                            curBorderSide = "left"
                            curBorderStyle = XlsxBorderStyle.fromXml(parser.getAttributeValue(null, "style"))
                            curBorderColor = 0xFF000000.toInt()
                        }
                        "right", "end" -> if (inBorder) {
                            curBorderSide = "right"
                            curBorderStyle = XlsxBorderStyle.fromXml(parser.getAttributeValue(null, "style"))
                            curBorderColor = 0xFF000000.toInt()
                        }
                        "top" -> if (inBorder) {
                            curBorderSide = "top"
                            curBorderStyle = XlsxBorderStyle.fromXml(parser.getAttributeValue(null, "style"))
                            curBorderColor = 0xFF000000.toInt()
                        }
                        "bottom" -> if (inBorder) {
                            curBorderSide = "bottom"
                            curBorderStyle = XlsxBorderStyle.fromXml(parser.getAttributeValue(null, "style"))
                            curBorderColor = 0xFF000000.toInt()
                        }
                        "color" -> {
                            val resolved = resolveColor(parser, themeColors, indexedColors)
                            if (resolved != null) {
                                when {
                                    curFont != null -> curFont = curFont!!.copy(
                                        colorArgb = resolved,
                                        hasExplicitColor = true,
                                    )
                                    inDxfFont && curDxf != null -> curDxf = curDxf!!.copy(fontColorArgb = resolved)
                                    inBorder && curBorderSide != null -> curBorderColor = resolved
                                }
                            }
                        }
                        "xf" -> if (section == "cellXfs") {
                            curXf = RawXf(
                                numFmtId = parser.getAttributeValue(null, "numFmtId")?.toIntOrNull() ?: 0,
                                fontId = parser.getAttributeValue(null, "fontId")?.toIntOrNull() ?: 0,
                                fillId = parser.getAttributeValue(null, "fillId")?.toIntOrNull() ?: 0,
                                borderId = parser.getAttributeValue(null, "borderId")?.toIntOrNull() ?: 0,
                            )
                        }
                        "alignment" -> curXf?.let { xf ->
                            val h = when (parser.getAttributeValue(null, "horizontal")) {
                                "left" -> XlsxHAlign.LEFT
                                "center" -> XlsxHAlign.CENTER
                                "right" -> XlsxHAlign.RIGHT
                                "fill" -> XlsxHAlign.FILL
                                "justify" -> XlsxHAlign.JUSTIFY
                                "centerContinuous" -> XlsxHAlign.CENTER_CONTINUOUS
                                "distributed" -> XlsxHAlign.DISTRIBUTED
                                else -> XlsxHAlign.GENERAL
                            }
                            val v = when (parser.getAttributeValue(null, "vertical")) {
                                "top" -> XlsxVAlign.TOP
                                "center" -> XlsxVAlign.CENTER
                                "justify" -> XlsxVAlign.JUSTIFY
                                "distributed" -> XlsxVAlign.DISTRIBUTED
                                else -> XlsxVAlign.BOTTOM
                            }
                            val wrap = parser.getAttributeValue(null, "wrapText").let { it == "1" || it == "true" }
                            val indent = parser.getAttributeValue(null, "indent")?.toIntOrNull() ?: 0
                            val rot = parser.getAttributeValue(null, "textRotation")?.toIntOrNull() ?: 0
                            curXf = xf.copy(hAlign = h, vAlign = v, wrapText = wrap, indent = indent, rotation = rot)
                        }
                    }
                }
                XmlPullParser.END_TAG -> {
                    val name = parser.localNameOrRaw()
                    when (name) {
                        "font" -> {
                            if (curFont != null) {
                                fonts.add(curFont!!)
                                curFont = null
                            }
                            inDxfFont = false
                        }
                        "fill" -> if (inFill) {
                            fills.add(if (curFillPattern == "solid") curFillColor else null)
                            inFill = false
                        } else {
                            inDxfFill = false
                        }
                        "dxf" -> if (section == "dxfs") {
                            curDxf?.let { dxfs.add(it) }
                            curDxf = null
                        }
                        "left", "start" -> if (inBorder && curBorderSide == "left") {
                            curLeft = XlsxBorderSide(curBorderStyle, curBorderColor)
                            curBorderSide = null
                        }
                        "right", "end" -> if (inBorder && curBorderSide == "right") {
                            curRight = XlsxBorderSide(curBorderStyle, curBorderColor)
                            curBorderSide = null
                        }
                        "top" -> if (inBorder && curBorderSide == "top") {
                            curTop = XlsxBorderSide(curBorderStyle, curBorderColor)
                            curBorderSide = null
                        }
                        "bottom" -> if (inBorder && curBorderSide == "bottom") {
                            curBottom = XlsxBorderSide(curBorderStyle, curBorderColor)
                            curBorderSide = null
                        }
                        "border" -> if (inBorder) {
                            borders.add(XlsxBorders(curLeft, curRight, curTop, curBottom))
                            inBorder = false
                        }
                        "xf" -> if (section == "cellXfs") {
                            curXf?.let { xfs.add(it) }
                            curXf = null
                        }
                        "numFmts", "fonts", "fills", "borders", "cellXfs", "cellStyleXfs", "indexedColors", "dxfs" -> {
                            if (section == name) section = ""
                        }
                    }
                }
            }
            event = parser.next()
        }

        val resolvedStyles = if (xfs.isEmpty()) {
            listOf(CellStyle.DEFAULT)
        } else {
            xfs.map { xf ->
                val f = fonts.getOrNull(xf.fontId) ?: FontDef()
                val fill = fills.getOrNull(xf.fillId)
                val border = borders.getOrNull(xf.borderId) ?: XlsxBorders()
                val fmtCode = customNumFmts[xf.numFmtId]
                    ?: NumberFormat.builtInFormatCode(xf.numFmtId)
                    ?: "General"
                CellStyle(
                    numFmtId = xf.numFmtId,
                    formatCode = fmtCode,
                    fontName = f.name,
                    fontSizePt = f.sizePt,
                    fontColorArgb = f.colorArgb,
                    hasExplicitFontColor = f.hasExplicitColor,
                    bold = f.bold,
                    italic = f.italic,
                    underline = f.underline,
                    strike = f.strike,
                    fillColorArgb = fill,
                    borders = border,
                    hAlign = xf.hAlign,
                    vAlign = xf.vAlign,
                    wrapText = xf.wrapText,
                    indent = xf.indent,
                    rotation = xf.rotation,
                )
            }
        }
        return StyleTable(resolvedStyles, customNumFmts, dxfs)
    }

    fun resolveColor(
        parser: XmlPullParser,
        themeColors: IntArray,
        indexedColors: IntArray = DEFAULT_INDEXED_COLORS,
    ): Int? {
        val rgb = parser.getAttributeValue(null, "rgb")
        val theme = parser.getAttributeValue(null, "theme")?.toIntOrNull()
        val indexed = parser.getAttributeValue(null, "indexed")?.toIntOrNull()
        val tint = parser.getAttributeValue(null, "tint")?.toDoubleOrNull() ?: 0.0

        val base = when {
            rgb != null -> parseHexRgb(rgb)
            theme != null && theme in themeColors.indices -> themeColors[theme]
            indexed != null && indexed in indexedColors.indices -> indexedColors[indexed]
            else -> null
        } ?: return null

        return if (tint != 0.0) applyTint(base, tint) else base
    }

    fun parseHexRgb(raw: String?): Int? {
        if (raw.isNullOrBlank()) return null
        val hex = raw.trim().removePrefix("#")
        return when (hex.length) {
            8 -> hex.toLongOrNull(16)?.toInt()
            6 -> (0xFF000000L or (hex.toLongOrNull(16) ?: return null)).toInt()
            else -> null
        }
    }

    /** Applies OOXML tint formula in HSL luminance space (`-1.0` black .. `+1.0` white). */
    fun applyTint(argb: Int, tint: Double): Int {
        val a = argb ushr 24 and 0xFF
        val r = (argb ushr 16 and 0xFF) / 255.0
        val g = (argb ushr 8 and 0xFF) / 255.0
        val b = (argb and 0xFF) / 255.0

        val maxC = maxOf(r, g, b)
        val minC = minOf(r, g, b)
        var h = 0.0
        var s = 0.0
        var l = (maxC + minC) / 2.0

        if (maxC != minC) {
            val d = maxC - minC
            s = if (l > 0.5) d / (2.0 - maxC - minC) else d / (maxC + minC)
            h = when (maxC) {
                r -> (g - b) / d + (if (g < b) 6.0 else 0.0)
                g -> (b - r) / d + 2.0
                else -> (r - g) / d + 4.0
            } / 6.0
        }

        l = if (tint < 0.0) {
            l * (1.0 + tint)
        } else {
            l * (1.0 - tint) + tint
        }.coerceIn(0.0, 1.0)

        fun hueToRgb(p: Double, q: Double, tIn: Double): Double {
            var t = tIn
            if (t < 0.0) t += 1.0
            if (t > 1.0) t -= 1.0
            return when {
                t < 1.0 / 6.0 -> p + (q - p) * 6.0 * t
                t < 1.0 / 2.0 -> q
                t < 2.0 / 3.0 -> p + (q - p) * (2.0 / 3.0 - t) * 6.0
                else -> p
            }
        }

        val (nr, ng, nb) = if (s == 0.0) {
            Triple(l, l, l)
        } else {
            val q = if (l < 0.5) l * (1.0 + s) else l + s - l * s
            val p = 2.0 * l - q
            Triple(hueToRgb(p, q, h + 1.0 / 3.0), hueToRgb(p, q, h), hueToRgb(p, q, h - 1.0 / 3.0))
        }

        return (a shl 24) or
            (((nr * 255.0).roundToInt().coerceIn(0, 255)) shl 16) or
            (((ng * 255.0).roundToInt().coerceIn(0, 255)) shl 8) or
            ((nb * 255.0).roundToInt().coerceIn(0, 255))
    }
}

/** Handles both namespace-aware (`localName`) and namespace-naive (`name`) pull parsers. */
internal fun XmlPullParser.localNameOrRaw(): String {
    val raw = name ?: return ""
    val colon = raw.indexOf(':')
    return if (colon >= 0) raw.substring(colon + 1) else raw
}
