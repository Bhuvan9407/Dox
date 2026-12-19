package com.bhuvan.dox.ui.reader

import org.w3c.dom.Element
import org.xmlpull.v1.XmlPullParser
import java.io.InputStream
import kotlin.math.pow
import kotlin.math.roundToInt

/**
 * Shared DrawingML theme & color-modifier pipeline used by both Excel and PowerPoint.
 *
 * Parses `clrScheme` (12 colors), `fontScheme` (major/minor latin/ea/cs), and applies
 * OOXML color transforms (`tint`, `shade`, `lumMod`, `lumOff`, `satMod`, `satOff`,
 * `hueOff`, `hueMod`, `alpha`, `alphaMod`, `alphaOff`, `comp`, `inv`).
 */
data class OoxmlTheme(
    val name: String = "Office Theme",
    val colors: IntArray = DEFAULT_COLORS.copyOf(),
    val majorLatin: String = "Calibri Light",
    val minorLatin: String = "Calibri",
    val majorEa: String = "",
    val minorEa: String = "",
    val majorCs: String = "",
    val minorCs: String = "",
) {
    /**
     * Resolves a scheme color token (e.g. `dk1`, `lt1`, `tx1`, `bg1`, `accent1`, `phClr`)
     * applying an optional `clrMap` (`p:clrMap` / `p:clrMapOvr`) and placeholder color.
     */
    fun resolveSchemeColor(
        schemeName: String,
        clrMap: Map<String, String> = DEFAULT_CLR_MAP,
        phColorArgb: Int? = null,
    ): Int {
        if (schemeName == "phClr") return phColorArgb ?: colors[4]
        val mapped = clrMap[schemeName] ?: schemeName
        val slot = when (mapped) {
            "lt1", "bg1" -> 0
            "dk1", "tx1" -> 1
            "lt2", "bg2" -> 2
            "dk2", "tx2" -> 3
            "accent1" -> 4
            "accent2" -> 5
            "accent3" -> 6
            "accent4" -> 7
            "accent5" -> 8
            "accent6" -> 9
            "hlink" -> 10
            "folHlink" -> 11
            else -> return 0xFF000000.toInt()
        }
        return colors[slot]
    }

    /** Resolves `+mj-lt`, `+mn-lt`, `+mj-ea`, `+mn-ea`, `+mj-cs`, `+mn-cs` font tokens. */
    fun resolveFontName(raw: String?): String {
        if (raw.isNullOrBlank()) return minorLatin
        return when (raw) {
            "+mj-lt" -> majorLatin.ifBlank { minorLatin }
            "+mn-lt" -> minorLatin
            "+mj-ea" -> majorEa.ifBlank { majorLatin.ifBlank { minorLatin } }
            "+mn-ea" -> minorEa.ifBlank { minorLatin }
            "+mj-cs" -> majorCs.ifBlank { majorLatin.ifBlank { minorLatin } }
            "+mn-cs" -> minorCs.ifBlank { minorLatin }
            else -> raw
        }
    }

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is OoxmlTheme) return false
        return name == other.name &&
            colors.contentEquals(other.colors) &&
            majorLatin == other.majorLatin &&
            minorLatin == other.minorLatin
    }

    override fun hashCode(): Int {
        var r = name.hashCode()
        r = 31 * r + colors.contentHashCode()
        r = 31 * r + majorLatin.hashCode()
        r = 31 * r + minorLatin.hashCode()
        return r
    }

    companion object {
        /** OOXML 12-color default scheme indexed with SpreadsheetML convention (0=lt1, 1=dk1, 2=lt2, 3=dk2, 4..9=accent1..6, 10=hlink, 11=folHlink). */
        val DEFAULT_COLORS = intArrayOf(
            0xFFFFFFFF.toInt(),
            0xFF000000.toInt(),
            0xFFE7E6E6.toInt(),
            0xFF44546A.toInt(),
            0xFF4472C4.toInt(),
            0xFFED7D31.toInt(),
            0xFFA5A5A5.toInt(),
            0xFFFFC000.toInt(),
            0xFF5B9BD5.toInt(),
            0xFF70AD47.toInt(),
            0xFF0563C1.toInt(),
            0xFF954F72.toInt(),
        )

        val DEFAULT_CLR_MAP: Map<String, String> = mapOf(
            "bg1" to "lt1",
            "tx1" to "dk1",
            "bg2" to "lt2",
            "tx2" to "dk2",
            "accent1" to "accent1",
            "accent2" to "accent2",
            "accent3" to "accent3",
            "accent4" to "accent4",
            "accent5" to "accent5",
            "accent6" to "accent6",
            "hlink" to "hlink",
            "folHlink" to "folHlink",
        )

        val PRESET_COLORS: Map<String, Int> = mapOf(
            "black" to 0xFF000000.toInt(),
            "white" to 0xFFFFFFFF.toInt(),
            "red" to 0xFFFF0000.toInt(),
            "green" to 0xFF008000.toInt(),
            "lime" to 0xFF00FF00.toInt(),
            "blue" to 0xFF0000FF.toInt(),
            "yellow" to 0xFFFFFF00.toInt(),
            "cyan" to 0xFF00FFFF.toInt(),
            "aqua" to 0xFF00FFFF.toInt(),
            "magenta" to 0xFFFF00FF.toInt(),
            "gray" to 0xFF808080.toInt(),
            "grey" to 0xFF808080.toInt(),
            "dkGray" to 0xFFA9A9A9.toInt(),
            "ltGray" to 0xFFD3D3D3.toInt(),
            "silver" to 0xFFC0C0C0.toInt(),
            "orange" to 0xFFFFA500.toInt(),
            "purple" to 0xFF800080.toInt(),
            "navy" to 0xFF000080.toInt(),
            "teal" to 0xFF008080.toInt(),
            "maroon" to 0xFF800000.toInt(),
            "brown" to 0xFFA52A2A.toInt(),
            "pink" to 0xFFFFC0CB.toInt(),
            "gold" to 0xFFFFD700.toInt(),
        )

        fun parse(
            input: InputStream?,
            parserFactory: () -> XmlPullParser = OoxmlPackage::newPullParser,
        ): OoxmlTheme {
            if (input == null) return OoxmlTheme()
            val colors = DEFAULT_COLORS.copyOf()
            var themeName = "Office Theme"
            var majorLatin = "Calibri Light"
            var minorLatin = "Calibri"
            var majorEa = ""
            var minorEa = ""
            var majorCs = ""
            var minorCs = ""

            val parser = parserFactory()
            parser.setInput(input, "UTF-8")

            var inClrScheme = false
            var colorSlot = -1
            var inFontScheme = false
            var inMajor = false
            var inMinor = false

            var event = parser.eventType
            while (event != XmlPullParser.END_DOCUMENT) {
                when (event) {
                    XmlPullParser.START_TAG -> {
                        val name = parser.localNameOrRaw()
                        when {
                            name == "theme" -> parser.getAttributeValue(null, "name")?.let { themeName = it }
                            name == "clrScheme" -> inClrScheme = true
                            inClrScheme && colorSlot < 0 -> colorSlot = themeSlotIndex(name)
                            inClrScheme && colorSlot >= 0 && name == "srgbClr" ->
                                parseHexRgb(parser.getAttributeValue(null, "val"))?.let { colors[colorSlot] = it }
                            inClrScheme && colorSlot >= 0 && name == "sysClr" ->
                                parseHexRgb(parser.getAttributeValue(null, "lastClr"))?.let { colors[colorSlot] = it }
                            name == "fontScheme" -> inFontScheme = true
                            inFontScheme && name == "majorFont" -> inMajor = true
                            inFontScheme && name == "minorFont" -> inMinor = true
                            inMajor && name == "latin" -> parser.getAttributeValue(null, "typeface")?.let { if (it.isNotBlank()) majorLatin = it }
                            inMinor && name == "latin" -> parser.getAttributeValue(null, "typeface")?.let { if (it.isNotBlank()) minorLatin = it }
                            inMajor && name == "ea" -> parser.getAttributeValue(null, "typeface")?.let { majorEa = it }
                            inMinor && name == "ea" -> parser.getAttributeValue(null, "typeface")?.let { minorEa = it }
                            inMajor && name == "cs" -> parser.getAttributeValue(null, "typeface")?.let { majorCs = it }
                            inMinor && name == "cs" -> parser.getAttributeValue(null, "typeface")?.let { minorCs = it }
                        }
                    }
                    XmlPullParser.END_TAG -> {
                        val name = parser.localNameOrRaw()
                        when {
                            name == "clrScheme" -> inClrScheme = false
                            inClrScheme && colorSlot >= 0 && themeSlotIndex(name) == colorSlot -> colorSlot = -1
                            name == "majorFont" -> inMajor = false
                            name == "minorFont" -> inMinor = false
                            name == "fontScheme" -> inFontScheme = false
                        }
                    }
                }
                event = parser.next()
            }
            return OoxmlTheme(
                name = themeName,
                colors = colors,
                majorLatin = majorLatin,
                minorLatin = minorLatin,
                majorEa = majorEa,
                minorEa = minorEa,
                majorCs = majorCs,
                minorCs = minorCs,
            )
        }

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

        fun parseHexRgb(raw: String?): Int? {
            if (raw.isNullOrBlank()) return null
            val hex = raw.trim().removePrefix("#")
            return when (hex.length) {
                8 -> hex.toLongOrNull(16)?.toInt()
                6 -> (0xFF000000L or (hex.toLongOrNull(16) ?: return null)).toInt()
                else -> null
            }
        }

        /**
         * Resolves any DrawingML color child (`a:srgbClr`, `a:schemeClr`, `a:sysClr`, `a:prstClr`, `a:hslClr`)
         * inside [container] and applies all child modifier elements in document order.
         */
        fun resolveDomColor(
            container: Element?,
            theme: OoxmlTheme,
            clrMap: Map<String, String> = DEFAULT_CLR_MAP,
            phColorArgb: Int? = null,
        ): Int? {
            if (container == null) return null
            val children = container.childNodes
            for (i in 0 until children.length) {
                val node = children.item(i) as? Element ?: continue
                val local = node.localNameOrTag()
                val base = when (local) {
                    "srgbClr" -> parseHexRgb(node.getAttribute("val"))
                    "schemeClr" -> theme.resolveSchemeColor(node.getAttribute("val"), clrMap, phColorArgb)
                    "sysClr" -> parseHexRgb(node.getAttribute("lastClr"))
                        ?: if (node.getAttribute("val") == "windowText") 0xFF000000.toInt() else 0xFFFFFFFF.toInt()
                    "prstClr" -> PRESET_COLORS[node.getAttribute("val")]
                    "scrgbClr" -> {
                        val r = (node.getAttribute("r").toDoubleOrNull() ?: 0.0) / 100000.0
                        val g = (node.getAttribute("g").toDoubleOrNull() ?: 0.0) / 100000.0
                        val b = (node.getAttribute("b").toDoubleOrNull() ?: 0.0) / 100000.0
                        packArgb(255, (r * 255).roundToInt(), (g * 255).roundToInt(), (b * 255).roundToInt())
                    }
                    else -> null
                } ?: continue
                return applyDomColorModifiers(base, node)
            }
            return null
        }

        /** Applies OOXML child modifiers (`lumMod`, `lumOff`, `tint`, `shade`, `satMod`, `alpha`, etc.). */
        fun applyDomColorModifiers(baseArgb: Int, colorElem: Element): Int {
            var a = (baseArgb ushr 24) and 0xFF
            var r = ((baseArgb ushr 16) and 0xFF) / 255.0
            var g = ((baseArgb ushr 8) and 0xFF) / 255.0
            var b = (baseArgb and 0xFF) / 255.0

            val mods = colorElem.childNodes
            for (i in 0 until mods.length) {
                val m = mods.item(i) as? Element ?: continue
                val valRaw = m.getAttribute("val").toDoubleOrNull() ?: continue
                val frac = valRaw / 100_000.0 // OOXML percentages are in 1/1000th %
                when (m.localNameOrTag()) {
                    "alpha" -> a = (frac * 255.0).roundToInt().coerceIn(0, 255)
                    "alphaMod" -> a = (a * frac).roundToInt().coerceIn(0, 255)
                    "alphaOff" -> a = (a + frac * 255.0).roundToInt().coerceIn(0, 255)
                    "tint" -> {
                        // DrawingML tint operates in linear RGB space toward white (1.0)
                        r = linearToSrgb(srgbToLinear(r) * frac + (1.0 - frac))
                        g = linearToSrgb(srgbToLinear(g) * frac + (1.0 - frac))
                        b = linearToSrgb(srgbToLinear(b) * frac + (1.0 - frac))
                    }
                    "shade" -> {
                        // DrawingML shade operates in linear RGB space toward black (0.0)
                        r = linearToSrgb(srgbToLinear(r) * frac)
                        g = linearToSrgb(srgbToLinear(g) * frac)
                        b = linearToSrgb(srgbToLinear(b) * frac)
                    }
                    "lumMod", "lumOff", "satMod", "satOff", "hueMod", "hueOff" -> {
                        val hsl = rgbToHsl(r, g, b)
                        when (m.localNameOrTag()) {
                            "lumMod" -> hsl[2] = (hsl[2] * frac).coerceIn(0.0, 1.0)
                            "lumOff" -> hsl[2] = (hsl[2] + frac).coerceIn(0.0, 1.0)
                            "satMod" -> hsl[1] = (hsl[1] * frac).coerceIn(0.0, 1.0)
                            "satOff" -> hsl[1] = (hsl[1] + frac).coerceIn(0.0, 1.0)
                            "hueMod" -> hsl[0] = ((hsl[0] * frac) % 1.0 + 1.0) % 1.0
                            "hueOff" -> hsl[0] = ((hsl[0] + (valRaw / 60_000.0) / 360.0) % 1.0 + 1.0) % 1.0
                        }
                        val rgb = hslToRgb(hsl[0], hsl[1], hsl[2])
                        r = rgb[0]; g = rgb[1]; b = rgb[2]
                    }
                    "inv" -> { r = 1.0 - r; g = 1.0 - g; b = 1.0 - b }
                    "comp" -> {
                        val hsl = rgbToHsl(r, g, b)
                        hsl[0] = (hsl[0] + 0.5) % 1.0
                        val rgb = hslToRgb(hsl[0], hsl[1], hsl[2])
                        r = rgb[0]; g = rgb[1]; b = rgb[2]
                    }
                    "gray" -> {
                        val gray = 0.2126 * r + 0.7152 * g + 0.0722 * b
                        r = gray; g = gray; b = gray
                    }
                }
            }
            return packArgb(
                a,
                (r * 255.0).roundToInt(),
                (g * 255.0).roundToInt(),
                (b * 255.0).roundToInt(),
            )
        }

        private fun srgbToLinear(c: Double): Double =
            if (c <= 0.04045) c / 12.92 else ((c + 0.055) / 1.055).pow(2.4)

        private fun linearToSrgb(c: Double): Double {
            val clamped = c.coerceIn(0.0, 1.0)
            return if (clamped <= 0.0031308) clamped * 12.92 else 1.055 * clamped.pow(1.0 / 2.4) - 0.055
        }

        fun applyHslTint(argb: Int, tint: Double): Int {
            val a = (argb ushr 24) and 0xFF
            val hsl = rgbToHsl(
                ((argb ushr 16) and 0xFF) / 255.0,
                ((argb ushr 8) and 0xFF) / 255.0,
                (argb and 0xFF) / 255.0,
            )
            hsl[2] = (if (tint < 0.0) hsl[2] * (1.0 + tint) else hsl[2] * (1.0 - tint) + tint).coerceIn(0.0, 1.0)
            val rgb = hslToRgb(hsl[0], hsl[1], hsl[2])
            return packArgb(a, (rgb[0] * 255.0).roundToInt(), (rgb[1] * 255.0).roundToInt(), (rgb[2] * 255.0).roundToInt())
        }

        fun packArgb(a: Int, r: Int, g: Int, b: Int): Int =
            ((a.coerceIn(0, 255)) shl 24) or
                ((r.coerceIn(0, 255)) shl 16) or
                ((g.coerceIn(0, 255)) shl 8) or
                (b.coerceIn(0, 255))

        private fun rgbToHsl(r: Double, g: Double, b: Double): DoubleArray {
            val maxC = maxOf(r, g, b)
            val minC = minOf(r, g, b)
            var h = 0.0
            var s = 0.0
            val l = (maxC + minC) / 2.0
            if (maxC != minC) {
                val d = maxC - minC
                s = if (l > 0.5) d / (2.0 - maxC - minC) else d / (maxC + minC)
                h = when (maxC) {
                    r -> (g - b) / d + (if (g < b) 6.0 else 0.0)
                    g -> (b - r) / d + 2.0
                    else -> (r - g) / d + 4.0
                } / 6.0
            }
            return doubleArrayOf(h, s, l)
        }

        private fun hslToRgb(h: Double, s: Double, l: Double): DoubleArray {
            if (s == 0.0) return doubleArrayOf(l, l, l)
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
            val q = if (l < 0.5) l * (1.0 + s) else l + s - l * s
            val p = 2.0 * l - q
            return doubleArrayOf(
                hueToRgb(p, q, h + 1.0 / 3.0),
                hueToRgb(p, q, h),
                hueToRgb(p, q, h - 1.0 / 3.0),
            )
        }
    }
}

/** Namespace-safe element local name helper for W3C DOM nodes. */
internal fun Element.localNameOrTag(): String {
    val ln = localName
    if (!ln.isNullOrEmpty()) return ln
    val t = tagName ?: return ""
    val colon = t.indexOf(':')
    return if (colon >= 0) t.substring(colon + 1) else t
}
