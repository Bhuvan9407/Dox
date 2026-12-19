package com.bhuvan.dox.ui.reader

import android.graphics.Path
import android.graphics.RectF
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin

/**
 * DrawingML preset-shape geometry builder + custom `a:custGeom` path converter.
 *
 * Covers common OOXML preset shapes (`rect`, `roundRect`, `snip*`, `ellipse`, `triangle`,
 * `rtTriangle`, `diamond`, `parallelogram`, `trapezoid`, `pentagon`, `hexagon`, `heptagon`,
 * `octagon`, `star4..star10`, `rightArrow`, `leftArrow`, `upArrow`, `downArrow`, `leftRightArrow`,
 * `chevron`, `homePlate`, `plus`/`mathPlus`, `heart`, `cloud`, `wedgeRectCallout`, `line`, etc.)
 * with OOXML `adj` guide support.
 */
object PresetGeometry {

    /** Populates [outPath] inside `[0, 0, w, h]` for the given OOXML preset name. */
    fun buildPath(
        preset: String,
        w: Float,
        h: Float,
        adjusts: Map<String, Float> = emptyMap(),
        outPath: Path = Path(),
    ): Path {
        outPath.reset()
        if (w <= 0f || h <= 0f) {
            if (preset == "line" || preset == "straightConnector1") {
                outPath.moveTo(0f, 0f)
                outPath.lineTo(w, h)
            }
            return outPath
        }
        val m = min(w, h)
        val rect = RectF(0f, 0f, w, h)
        fun adj(name: String, default: Float): Float = (adjusts[name] ?: default).coerceIn(0f, 100_000f) / 100_000f

        when (preset) {
            "line", "straightConnector1" -> {
                outPath.moveTo(0f, 0f)
                outPath.lineTo(w, h)
            }
            "roundRect" -> {
                val r = (m * adj("adj", 16_667f)).coerceAtMost(m / 2f)
                outPath.addRoundRect(rect, r, r, Path.Direction.CW)
            }
            "round1Rect" -> {
                val r = (m * adj("adj", 16_667f)).coerceAtMost(m / 2f)
                outPath.addRoundRect(rect, floatArrayOf(0f, 0f, r, r, 0f, 0f, 0f, 0f), Path.Direction.CW)
            }
            "round2SameRect" -> {
                val r1 = (m * adj("adj1", 16_667f)).coerceAtMost(m / 2f)
                val r2 = (m * adj("adj2", 0f)).coerceAtMost(m / 2f)
                outPath.addRoundRect(rect, floatArrayOf(r1, r1, r1, r1, r2, r2, r2, r2), Path.Direction.CW)
            }
            "ellipse", "oval" -> outPath.addOval(rect, Path.Direction.CW)
            "triangle" -> {
                val apex = w * adj("adj", 50_000f)
                polygon(outPath, floatArrayOf(apex, 0f, w, h, 0f, h))
            }
            "rtTriangle" -> polygon(outPath, floatArrayOf(0f, 0f, w, h, 0f, h))
            "diamond" -> polygon(outPath, floatArrayOf(w / 2f, 0f, w, h / 2f, w / 2f, h, 0f, h / 2f))
            "parallelogram" -> {
                val dx = (m * adj("adj", 25_000f)).coerceAtMost(w * 0.45f)
                polygon(outPath, floatArrayOf(dx, 0f, w, 0f, w - dx, h, 0f, h))
            }
            "trapezoid" -> {
                val dx = (m * adj("adj", 25_000f)).coerceAtMost(w * 0.45f)
                polygon(outPath, floatArrayOf(dx, 0f, w - dx, 0f, w, h, 0f, h))
            }
            "pentagon" -> regularPolygon(outPath, w, h, 5, -90.0)
            "hexagon" -> {
                val dx = (m * adj("adj", 25_000f)).coerceAtMost(w * 0.45f)
                polygon(outPath, floatArrayOf(dx, 0f, w - dx, 0f, w, h / 2f, w - dx, h, dx, h, 0f, h / 2f))
            }
            "heptagon" -> regularPolygon(outPath, w, h, 7, -90.0)
            "octagon" -> {
                val d = (m * adj("adj", 29_289f)).coerceAtMost(m * 0.45f)
                polygon(outPath, floatArrayOf(d, 0f, w - d, 0f, w, d, w, h - d, w - d, h, d, h, 0f, h - d, 0f, d))
            }
            "decagon" -> regularPolygon(outPath, w, h, 10, -90.0)
            "dodecagon" -> regularPolygon(outPath, w, h, 12, -90.0)
            "star4" -> star(outPath, w, h, 4, adj("adj", 12_500f).coerceIn(0.05f, 0.9f))
            "star5" -> star(outPath, w, h, 5, adj("adj", 19_098f).coerceIn(0.1f, 0.9f))
            "star6" -> star(outPath, w, h, 6, adj("adj", 28_868f).coerceIn(0.1f, 0.9f))
            "star8" -> star(outPath, w, h, 8, adj("adj", 37_500f).coerceIn(0.1f, 0.9f))
            "star10" -> star(outPath, w, h, 10, adj("adj", 42_533f).coerceIn(0.1f, 0.9f))
            "rightArrow" -> {
                val tailHalf = (h * adj("adj1", 50_000f)) / 2f
                val headW = (m * adj("adj2", 50_000f)).coerceAtMost(w * 0.85f)
                val cy = h / 2f
                val sx = w - headW
                polygon(
                    outPath,
                    floatArrayOf(0f, cy - tailHalf, sx, cy - tailHalf, sx, 0f, w, cy, sx, h, sx, cy + tailHalf, 0f, cy + tailHalf),
                )
            }
            "leftArrow" -> {
                val tailHalf = (h * adj("adj1", 50_000f)) / 2f
                val headW = (m * adj("adj2", 50_000f)).coerceAtMost(w * 0.85f)
                val cy = h / 2f
                polygon(
                    outPath,
                    floatArrayOf(0f, cy, headW, 0f, headW, cy - tailHalf, w, cy - tailHalf, w, cy + tailHalf, headW, cy + tailHalf, headW, h),
                )
            }
            "upArrow" -> {
                val tailHalf = (w * adj("adj1", 50_000f)) / 2f
                val headH = (m * adj("adj2", 50_000f)).coerceAtMost(h * 0.85f)
                val cx = w / 2f
                polygon(
                    outPath,
                    floatArrayOf(cx, 0f, w, headH, cx + tailHalf, headH, cx + tailHalf, h, cx - tailHalf, h, cx - tailHalf, headH, 0f, headH),
                )
            }
            "downArrow" -> {
                val tailHalf = (w * adj("adj1", 50_000f)) / 2f
                val headH = (m * adj("adj2", 50_000f)).coerceAtMost(h * 0.85f)
                val cx = w / 2f
                val sy = h - headH
                polygon(
                    outPath,
                    floatArrayOf(cx - tailHalf, 0f, cx + tailHalf, 0f, cx + tailHalf, sy, w, sy, cx, h, 0f, sy, cx - tailHalf, sy),
                )
            }
            "leftRightArrow" -> {
                val tailHalf = (h * adj("adj1", 50_000f)) / 2f
                val headW = (m * adj("adj2", 50_000f)).coerceAtMost(w * 0.4f)
                val cy = h / 2f
                polygon(
                    outPath,
                    floatArrayOf(
                        0f, cy, headW, 0f, headW, cy - tailHalf,
                        w - headW, cy - tailHalf, w - headW, 0f, w, cy,
                        w - headW, h, w - headW, cy + tailHalf,
                        headW, cy + tailHalf, headW, h,
                    ),
                )
            }
            "chevron" -> {
                val dx = (m * adj("adj", 50_000f)).coerceAtMost(w * 0.45f)
                polygon(outPath, floatArrayOf(0f, 0f, w - dx, 0f, w, h / 2f, w - dx, h, 0f, h, dx, h / 2f))
            }
            "homePlate" -> {
                val dx = (m * adj("adj", 50_000f)).coerceAtMost(w * 0.45f)
                polygon(outPath, floatArrayOf(0f, 0f, w - dx, 0f, w, h / 2f, w - dx, h, 0f, h))
            }
            "plus", "mathPlus" -> {
                val t = (m * adj("adj", 25_000f)).coerceAtMost(m * 0.45f)
                val cx = w / 2f; val cy = h / 2f
                polygon(
                    outPath,
                    floatArrayOf(
                        cx - t, 0f, cx + t, 0f, cx + t, cy - t, w, cy - t,
                        w, cy + t, cx + t, cy + t, cx + t, h, cx - t, h,
                        cx - t, cy + t, 0f, cy + t, 0f, cy - t, cx - t, cy - t,
                    ),
                )
            }
            "heart" -> {
                outPath.moveTo(w * 0.5f, h * 0.95f)
                outPath.cubicTo(w * 0.05f, h * 0.62f, 0f, h * 0.25f, w * 0.25f, h * 0.1f)
                outPath.cubicTo(w * 0.4f, 0f, w * 0.5f, h * 0.15f, w * 0.5f, h * 0.25f)
                outPath.cubicTo(w * 0.5f, h * 0.15f, w * 0.6f, 0f, w * 0.75f, h * 0.1f)
                outPath.cubicTo(w, h * 0.25f, w * 0.95f, h * 0.62f, w * 0.5f, h * 0.95f)
                outPath.close()
            }
            "cloud" -> {
                outPath.addOval(RectF(w * 0.05f, h * 0.35f, w * 0.45f, h * 0.85f), Path.Direction.CW)
                outPath.addOval(RectF(w * 0.22f, h * 0.15f, w * 0.68f, h * 0.78f), Path.Direction.CW)
                outPath.addOval(RectF(w * 0.52f, h * 0.28f, w * 0.95f, h * 0.85f), Path.Direction.CW)
                outPath.addRoundRect(RectF(w * 0.18f, h * 0.45f, w * 0.82f, h * 0.86f), h * 0.2f, h * 0.2f, Path.Direction.CW)
            }
            "wedgeRectCallout", "wedgeRoundRectCallout" -> {
                val r = if (preset == "wedgeRoundRectCallout") m * 0.12f else 0f
                outPath.addRoundRect(RectF(0f, 0f, w, h * 0.82f), r, r, Path.Direction.CW)
                val tail = Path().apply {
                    moveTo(w * 0.25f, h * 0.8f)
                    lineTo(w * 0.15f, h)
                    lineTo(w * 0.42f, h * 0.8f)
                    close()
                }
                outPath.addPath(tail)
            }
            "snip1Rect" -> {
                val c = (m * adj("adj", 16_667f)).coerceAtMost(m / 2f)
                polygon(outPath, floatArrayOf(0f, 0f, w - c, 0f, w, c, w, h, 0f, h))
            }
            "flowChartProcess" -> outPath.addRect(rect, Path.Direction.CW)
            "flowChartDecision" -> polygon(outPath, floatArrayOf(w / 2f, 0f, w, h / 2f, w / 2f, h, 0f, h / 2f))
            "flowChartTerminator" -> outPath.addRoundRect(rect, m / 2f, m / 2f, Path.Direction.CW)
            "leftBrace" -> {
                val r = min(w * 0.5f, h * 0.12f)
                outPath.moveTo(w, 0f)
                outPath.quadTo(w * 0.5f, 0f, w * 0.5f, r)
                outPath.lineTo(w * 0.5f, h * 0.5f - r)
                outPath.quadTo(w * 0.5f, h * 0.5f, 0f, h * 0.5f)
                outPath.quadTo(w * 0.5f, h * 0.5f, w * 0.5f, h * 0.5f + r)
                outPath.lineTo(w * 0.5f, h - r)
                outPath.quadTo(w * 0.5f, h, w, h)
            }
            "curvedLeftArrow" -> {
                // Curved arrow looping along the right side and pointing left at the bottom
                val tipX = 0f
                val headW = (w * 0.45f).coerceAtMost(m * 0.6f)
                val thick = (w * 0.22f).coerceAtLeast(2f)
                val topCy = h * 0.22f
                val botCy = h * 0.78f
                outPath.moveTo(tipX, botCy)
                outPath.lineTo(headW, h * 0.58f)
                outPath.lineTo(headW, botCy - thick * 0.5f)
                outPath.cubicTo(w - thick * 0.4f, botCy - thick * 0.5f, w - thick * 0.4f, topCy + thick * 0.5f, w * 0.25f, topCy + thick * 0.5f)
                outPath.lineTo(w * 0.25f, 0f)
                outPath.cubicTo(w * 1.08f, 0f, w * 1.08f, botCy + thick * 0.5f, headW, botCy + thick * 0.5f)
                outPath.lineTo(headW, h)
                outPath.close()
            }
            else -> outPath.addRect(rect, Path.Direction.CW)
        }
        return outPath
    }

    /** Builds a combined [Path] from OOXML `a:custGeom` path commands scaled to `(w, h)`. */
    fun buildCustomPath(customPath: PptxCustomPath, w: Float, h: Float, outPath: Path = Path()): Path {
        outPath.reset()
        val sx = if (customPath.w > 0f) w / customPath.w else 1f
        val sy = if (customPath.h > 0f) h / customPath.h else 1f
        for (cmd in customPath.commands) {
            when (cmd) {
                is PptxPathCmd.MoveTo -> outPath.moveTo(cmd.x * sx, cmd.y * sy)
                is PptxPathCmd.LineTo -> outPath.lineTo(cmd.x * sx, cmd.y * sy)
                is PptxPathCmd.CubicTo -> outPath.cubicTo(
                    cmd.x1 * sx, cmd.y1 * sy,
                    cmd.x2 * sx, cmd.y2 * sy,
                    cmd.x3 * sx, cmd.y3 * sy,
                )
                is PptxPathCmd.QuadTo -> outPath.quadTo(cmd.x1 * sx, cmd.y1 * sy, cmd.x2 * sx, cmd.y2 * sy)
                PptxPathCmd.Close -> outPath.close()
            }
        }
        return outPath
    }

    private fun polygon(path: Path, pts: FloatArray) {
        if (pts.size < 4) return
        path.moveTo(pts[0], pts[1])
        var i = 2
        while (i < pts.size) {
            path.lineTo(pts[i], pts[i + 1])
            i += 2
        }
        path.close()
    }

    private fun regularPolygon(path: Path, w: Float, h: Float, sides: Int, startDeg: Double) {
        val rx = w / 2f
        val ry = h / 2f
        for (i in 0 until sides) {
            val rad = (startDeg + 360.0 * i / sides) * PI / 180.0
            val x = rx + (rx * cos(rad)).toFloat()
            val y = ry + (ry * sin(rad)).toFloat()
            if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
        }
        path.close()
    }

    private fun star(path: Path, w: Float, h: Float, points: Int, innerRatio: Float) {
        val rx = w / 2f
        val ry = h / 2f
        val total = points * 2
        for (i in 0 until total) {
            val rad = (-90.0 + 360.0 * i / total) * PI / 180.0
            val scale = if (i % 2 == 0) 1f else innerRatio
            val x = rx + (rx * scale * cos(rad)).toFloat()
            val y = ry + (ry * scale * sin(rad)).toFloat()
            if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
        }
        path.close()
    }
}
