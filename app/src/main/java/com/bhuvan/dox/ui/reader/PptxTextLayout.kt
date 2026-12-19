package com.bhuvan.dox.ui.reader

import android.graphics.Canvas
import android.graphics.Paint
import android.text.Layout
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.StaticLayout
import android.text.TextPaint
import android.text.style.AbsoluteSizeSpan
import android.text.style.ForegroundColorSpan
import android.text.style.LineHeightSpan
import android.text.style.StrikethroughSpan
import android.text.style.TypefaceSpan
import android.text.style.UnderlineSpan
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * Renders [PptxTextBody] onto an [android.graphics.Canvas] with:
 * - Rich-text run spans (bold, italic, underline, strike, color, size, bundled Office TTF)
 * - Bullets (`buChar`) & auto-numbering (`buAutoNum` arabicPeriod/alphaLcPeriod/romanUcPeriod/etc.)
 * - Line spacing (`spcPct` / `spcPts`), paragraph spacing (`spcBef` / `spcAft`), margins & indent
 * - Vertical anchoring (`t`, `ctr`, `b`), horizontal alignment (`l`, `ctr`, `r`, `just`), RTL
 * - Stored `normAutofit` scaling (`fontScale` + `lnSpcReduction`)
 */
object PptxTextLayout {

    fun drawTextBody(
        canvas: Canvas,
        body: PptxTextBody,
        boxW: Float,
        boxH: Float,
        emuToPx: Float,
        typefaceCache: OfficeTypefaceCache,
        clipToBounds: Boolean = false,
    ) {
        if (body.isEmpty || boxW <= 2f || boxH <= 2f) return

        val padL = (body.insetLeftEmu * emuToPx).toFloat()
        val padR = (body.insetRightEmu * emuToPx).toFloat()
        val padT = (body.insetTopEmu * emuToPx).toFloat()
        val padB = (body.insetBottomEmu * emuToPx).toFloat()
        val contentW = max(1f, boxW - padL - padR)
        val contentH = max(1f, boxH - padT - padB)
        val ptToPx = (PptxUnits.EMU_PER_PT * emuToPx).toFloat()

        val paint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            isSubpixelText = true
            isLinearText = true
        }
        val bulletPaint = Paint(Paint.ANTI_ALIAS_FLAG)

        data class BuiltPara(
            val layout: StaticLayout,
            val para: PptxParagraph,
            val marLPx: Float,
            val spcBefPx: Float,
            val spcAftPx: Float,
            val bulletText: String?,
            val bulletColor: Int,
            val bulletSizePx: Float,
            val indentPx: Float,
        )

        val autoCounters = IntArray(9)
        val built = ArrayList<BuiltPara>(body.paragraphs.size)
        var totalHeight = 0f

        for (p in body.paragraphs) {
            val lvl = p.level.coerceIn(0, 8)
            // Reset deeper numbering counters whenever a higher level appears
            for (d in (lvl + 1)..8) autoCounters[d] = 0

            val marLPx = (p.marginLeftEmu * emuToPx).toFloat().coerceAtLeast(0f)
            val indentPx = (p.indentEmu * emuToPx).toFloat()
            val availW = max(1f, contentW - marLPx)

            val firstRun = p.runs.firstOrNull { !it.isBreak }
            val refSizePx = max(4f, (firstRun?.fontSizePt ?: 18f) * body.fontScale * ptToPx)
            val refColor = firstRun?.colorArgb ?: 0xFF000000.toInt()

            val bulletStr: String?
            val bulletColor: Int
            val bulletSizePx: Float
            when (val b = p.bullet) {
                is PptxBullet.None -> {
                    autoCounters[lvl] = 0
                    bulletStr = null
                    bulletColor = refColor
                    bulletSizePx = refSizePx
                }
                is PptxBullet.Char -> {
                    bulletStr = b.symbol
                    bulletColor = b.colorArgb ?: refColor
                    bulletSizePx = refSizePx * (b.sizePct / 100f)
                }
                is PptxBullet.AutoNum -> {
                    val num = if (autoCounters[lvl] == 0) b.startAt else autoCounters[lvl] + 1
                    autoCounters[lvl] = num
                    bulletStr = formatAutoNum(b.type, num)
                    bulletColor = b.colorArgb ?: refColor
                    bulletSizePx = refSizePx * (b.sizePct / 100f)
                }
            }

            val ssb = SpannableStringBuilder()
            for (r in p.runs) {
                val start = ssb.length
                val txt = if (r.isBreak) "\n" else r.text
                ssb.append(txt)
                val end = ssb.length
                if (end > start) {
                    val szPx = max(3f, r.fontSizePt * body.fontScale * ptToPx).roundToInt()
                    ssb.setSpan(AbsoluteSizeSpan(szPx, false), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                    ssb.setSpan(ForegroundColorSpan(r.colorArgb), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                    val tf = typefaceCache.get(r.fontFamily, r.bold, r.italic)
                    ssb.setSpan(CustomTypefaceSpan(tf), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                    if (r.underline) ssb.setSpan(UnderlineSpan(), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                    if (r.strike) ssb.setSpan(StrikethroughSpan(), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                }
            }

            val align = when (p.align) {
                PptxTextAlign.CENTER -> Layout.Alignment.ALIGN_CENTER
                PptxTextAlign.RIGHT -> if (p.rtl) Layout.Alignment.ALIGN_NORMAL else Layout.Alignment.ALIGN_OPPOSITE
                else -> if (p.rtl) Layout.Alignment.ALIGN_OPPOSITE else Layout.Alignment.ALIGN_NORMAL
            }
            val widthInt = if (body.wrap) availW.roundToInt().coerceAtLeast(1) else max(availW, boxW * 4f).roundToInt().coerceAtLeast(1)
            val maxRunSizePx = p.runs.filter { !it.isBreak }.maxOfOrNull {
                max(3f, it.fontSizePt * body.fontScale * ptToPx)
            } ?: refSizePx
            val spacingMult = if (p.lineSpacingFixedPt != null) {
                1f
            } else {
                (p.lineSpacingPct / 100f).coerceIn(0.5f, 3.0f)
            }
            if (ssb.isNotEmpty()) {
                val targetLinePx = when {
                    p.lineSpacingFixedPt != null -> max(4, (p.lineSpacingFixedPt * body.fontScale * ptToPx).roundToInt())
                    p.lineSpacingPct < 100f -> max(4, (maxRunSizePx * 1.15f * (p.lineSpacingPct / 100f).coerceIn(0.55f, 1f)).roundToInt())
                    else -> null
                }
                if (targetLinePx != null) {
                    ssb.setSpan(ExactLineHeightSpan(targetLinePx), 0, ssb.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                }
            }
            val layout = StaticLayout.Builder.obtain(ssb, 0, ssb.length, paint, widthInt)
                .setAlignment(align)
                .setLineSpacing(0f, if (p.lineSpacingFixedPt == null && p.lineSpacingPct >= 100f) spacingMult else 1f)
                .setIncludePad(false)
                .build()

            val spcBefPx = p.spaceBeforePt * ptToPx
            val spcAftPx = p.spaceAfterPt * ptToPx
            built.add(
                BuiltPara(
                    layout = layout,
                    para = p,
                    marLPx = marLPx,
                    spcBefPx = spcBefPx,
                    spcAftPx = spcAftPx,
                    bulletText = bulletStr,
                    bulletColor = bulletColor,
                    bulletSizePx = bulletSizePx,
                    indentPx = indentPx,
                ),
            )
            totalHeight += spcBefPx + layout.height + spcAftPx
        }

        var cursorY = when (body.anchor) {
            PptxTextAnchor.CENTER -> padT + (contentH - totalHeight) / 2f
            PptxTextAnchor.BOTTOM -> padT + contentH - totalHeight
            PptxTextAnchor.TOP -> padT
        }

        canvas.save()
        if (clipToBounds) {
            canvas.clipRect(0f, 0f, boxW, boxH)
        }
        for (bp in built) {
            cursorY += bp.spcBefPx
            val drawX = padL + bp.marLPx
            if (bp.bulletText != null && bp.para.runs.isNotEmpty()) {
                bulletPaint.color = bp.bulletColor
                bulletPaint.textSize = bp.bulletSizePx
                bulletPaint.typeface = typefaceCache.get("Arial", false, false)
                bulletPaint.textAlign = if (bp.para.rtl) Paint.Align.RIGHT else Paint.Align.LEFT
                val baseline = cursorY + bp.layout.getLineBaseline(0)
                val bx = if (bp.para.rtl) {
                    (boxW - padR - bp.marLPx + bp.bulletSizePx * 0.9f).coerceAtMost(boxW - padR * 0.25f)
                } else if (bp.indentPx < 0f) {
                    (drawX + bp.indentPx).coerceAtLeast(padL * 0.25f)
                } else {
                    (drawX - bp.bulletSizePx * 0.9f).coerceAtLeast(padL * 0.25f)
                }
                canvas.drawText(bp.bulletText, bx, baseline, bulletPaint)
            }
            canvas.save()
            canvas.translate(drawX, cursorY)
            bp.layout.draw(canvas)
            canvas.restore()
            cursorY += bp.layout.height + bp.spcAftPx
        }
        canvas.restore()
    }

    private fun formatAutoNum(type: String, n: Int): String = when {
        type.startsWith("alphaLc") -> "${('a'.code + ((n - 1) % 26)).toChar()}."
        type.startsWith("alphaUc") -> "${('A'.code + ((n - 1) % 26)).toChar()}."
        type.startsWith("romanLc") -> "${toRoman(n).lowercase()}."
        type.startsWith("romanUc") -> "${toRoman(n)}."
        type.contains("ParenR") -> "$n)"
        else -> "$n."
    }

    private fun toRoman(num: Int): String {
        val vals = intArrayOf(100, 90, 50, 40, 10, 9, 5, 4, 1)
        val syms = arrayOf("C", "XC", "L", "XL", "X", "IX", "V", "IV", "I")
        var n = num.coerceIn(1, 399)
        val sb = StringBuilder()
        for (i in vals.indices) {
            while (n >= vals[i]) {
                sb.append(syms[i])
                n -= vals[i]
            }
        }
        return sb.toString()
    }
}

private class CustomTypefaceSpan(private val customTf: android.graphics.Typeface) : TypefaceSpan("sans-serif") {
    override fun updateDrawState(ds: TextPaint) {
        ds.typeface = customTf
    }

    override fun updateMeasureState(paint: TextPaint) {
        paint.typeface = customTf
    }
}

private class ExactLineHeightSpan(private val targetPx: Int) : LineHeightSpan {
    override fun chooseHeight(
        text: CharSequence,
        start: Int,
        end: Int,
        spanstartv: Int,
        lineHeight: Int,
        fm: Paint.FontMetricsInt,
    ) {
        val current = fm.descent - fm.ascent
        if (current <= 0 || current == targetPx) return
        val ratio = targetPx.toFloat() / current.toFloat()
        fm.descent = (fm.descent * ratio).roundToInt()
        fm.ascent = fm.descent - targetPx
        fm.bottom = fm.descent
        fm.top = fm.ascent
    }
}
