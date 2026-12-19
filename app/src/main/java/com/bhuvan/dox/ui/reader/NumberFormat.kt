package com.bhuvan.dox.ui.reader

import java.math.BigDecimal
import java.math.RoundingMode
import java.text.DecimalFormat
import java.text.DecimalFormatSymbols
import java.util.Locale
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.log10
import kotlin.math.pow
import kotlin.math.round
import kotlin.math.roundToLong

/** Result of formatting a cell value: text plus an optional section color override (e.g. `[Red]`). */
data class FormattedValue(
    val text: String,
    val colorOverrideArgb: Int? = null,
)

/**
 * Excel OOXML number-format parser & formatter with built-in format IDs (0–49),
 * multi-section rules (`pos;neg;zero;text`), color/condition brackets, dates/times
 * (including the 1900 leap-year bug at serial 60 and `date1904`), elapsed durations
 * (`[h]:mm:ss`), percentages, thousands grouping, scientific notation, fractions, and `@`.
 */
class NumberFormat(
    private val cacheCapacity: Int = 6000,
) {
    private data class CacheKey(val bits: Long, val formatCode: String, val date1904: Boolean)

    private val cache = object : LinkedHashMap<CacheKey, FormattedValue>(256, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<CacheKey, FormattedValue>?): Boolean =
            size > cacheCapacity
    }

    fun clearCache() {
        synchronized(cache) { cache.clear() }
    }

    fun formatNumber(value: Double, formatCode: String, date1904: Boolean = false): FormattedValue {
        if (value.isNaN() || value.isInfinite()) return FormattedValue("#NUM!")
        val code = if (formatCode.isBlank()) "General" else formatCode
        val key = CacheKey(value.toRawBits(), code, date1904)
        synchronized(cache) {
            cache[key]?.let { return it }
        }
        val result = formatNumberUncached(value, code, date1904)
        synchronized(cache) {
            cache[key] = result
        }
        return result
    }

    fun formatText(text: String, formatCode: String): FormattedValue {
        val code = if (formatCode.isBlank()) "General" else formatCode
        if (code.equals("General", ignoreCase = true) || code == "@") return FormattedValue(text)
        val sections = splitSections(code)
        if (sections.size >= 4) {
            val sec = parseSection(sections[3])
            val rendered = sec.pattern.replace("@", text)
            return FormattedValue(stripLiterals(rendered), sec.colorArgb)
        }
        return FormattedValue(text)
    }

    private fun formatNumberUncached(value: Double, formatCode: String, date1904: Boolean): FormattedValue {
        if (formatCode.equals("General", ignoreCase = true)) {
            return FormattedValue(formatGeneral(value))
        }

        val rawSections = splitSections(formatCode)
        val parsed = rawSections.map { parseSection(it) }

        val (selected, isImplicitNeg) = selectSection(value, parsed)
        if (selected == null) return FormattedValue(formatGeneral(value))

        val pat = selected.pattern
        if (pat.isEmpty()) return FormattedValue("", selected.colorArgb)
        if (pat.equals("General", ignoreCase = true) || pat == "@") {
            val v = if (isImplicitNeg) -value else value
            return FormattedValue(formatGeneral(v), selected.colorArgb)
        }

        val effectiveValue = if (isImplicitNeg) abs(value) else value
        val formatted = if (isDateTimePattern(pat)) {
            formatDateTime(effectiveValue, pat, date1904)
        } else {
            formatNumericPattern(effectiveValue, pat, isImplicitNeg && rawSections.size == 1 && value < 0)
        }
        return FormattedValue(formatted, selected.colorArgb)
    }

    private data class Section(
        val pattern: String,
        val colorArgb: Int? = null,
        val condition: Condition? = null,
    )

    private data class Condition(val op: String, val threshold: Double) {
        fun matches(value: Double): Boolean = when (op) {
            "=" -> value == threshold
            "<>" -> value != threshold
            "<" -> value < threshold
            "<=" -> value <= threshold
            ">" -> value > threshold
            ">=" -> value >= threshold
            else -> false
        }
    }

    private fun selectSection(value: Double, sections: List<Section>): Pair<Section?, Boolean> {
        // Explicit conditional brackets take priority in order.
        val hasConditions = sections.any { it.condition != null }
        if (hasConditions) {
            for (s in sections) {
                val c = s.condition
                if (c != null && c.matches(value)) {
                    return s to (value < 0)
                }
            }
            val fallback = sections.lastOrNull { it.condition == null && it.pattern != "@" }
            return fallback to (value < 0)
        }

        return when {
            sections.size == 1 -> sections[0] to (value < 0)
            value > 0 -> sections[0] to false
            value < 0 -> sections[1] to true
            else -> (if (sections.size >= 3) sections[2] else sections[0]) to false
        }
    }

    private fun parseSection(raw: String): Section {
        var colorArgb: Int? = null
        var condition: Condition? = null
        val sb = StringBuilder(raw.length)
        var i = 0
        while (i < raw.length) {
            val ch = raw[i]
            if (ch == '"' ) {
                sb.append(ch)
                i++
                while (i < raw.length) {
                    sb.append(raw[i])
                    if (raw[i] == '"') { i++; break }
                    i++
                }
            } else if (ch == '\\' && i + 1 < raw.length) {
                sb.append(ch).append(raw[i + 1])
                i += 2
            } else if (ch == '[') {
                val close = raw.indexOf(']', i + 1)
                if (close > i) {
                    val token = raw.substring(i + 1, close)
                    when {
                        isElapsedToken(token) -> sb.append('[').append(token).append(']')
                        token.startsWith("$") -> {
                            // Currency/locale bracket like [$€-407] or [$-409]
                            val dash = token.indexOf('-')
                            val symbol = if (dash >= 0) token.substring(1, dash) else token.substring(1)
                            if (symbol.isNotEmpty()) {
                                sb.append('"').append(symbol).append('"')
                            }
                        }
                        else -> {
                            val named = NAMED_COLORS[token.lowercase(Locale.ROOT)]
                            if (named != null) {
                                colorArgb = named
                            } else if (token.lowercase(Locale.ROOT).startsWith("color")) {
                                val idx = token.substring(5).toIntOrNull()
                                if (idx != null) colorArgb = indexedColorForBracket(idx)
                            } else {
                                parseCondition(token)?.let { condition = it }
                            }
                        }
                    }
                    i = close + 1
                } else {
                    sb.append(ch)
                    i++
                }
            } else {
                sb.append(ch)
                i++
            }
        }
        return Section(sb.toString(), colorArgb, condition)
    }

    private fun isElapsedToken(token: String): Boolean {
        val low = token.lowercase(Locale.ROOT)
        return low == "h" || low == "hh" || low == "m" || low == "mm" || low == "s" || low == "ss"
    }

    private fun parseCondition(token: String): Condition? {
        val trimmed = token.trim()
        val ops = arrayOf("<=", ">=", "<>", "<", ">", "=")
        for (op in ops) {
            if (trimmed.startsWith(op)) {
                val num = trimmed.substring(op.length).trim().toDoubleOrNull() ?: return null
                return Condition(op, num)
            }
        }
        return null
    }

    private fun splitSections(code: String): List<String> {
        val out = ArrayList<String>(4)
        val cur = StringBuilder()
        var inQuotes = false
        var i = 0
        while (i < code.length) {
            val ch = code[i]
            when {
                ch == '\\' && !inQuotes && i + 1 < code.length -> {
                    cur.append(ch).append(code[i + 1])
                    i += 2
                }
                ch == '"' -> {
                    inQuotes = !inQuotes
                    cur.append(ch)
                    i++
                }
                ch == ';' && !inQuotes -> {
                    out.add(cur.toString())
                    cur.setLength(0)
                    i++
                }
                else -> {
                    cur.append(ch)
                    i++
                }
            }
        }
        out.add(cur.toString())
        return out
    }

    private fun isDateTimePattern(pattern: String): Boolean {
        var inQuotes = false
        var i = 0
        while (i < pattern.length) {
            val ch = pattern[i]
            if (ch == '\\' && !inQuotes) { i += 2; continue }
            if (ch == '"') { inQuotes = !inQuotes; i++; continue }
            if (!inQuotes) {
                val low = ch.lowercaseChar()
                if (low == 'y' || low == 'd' || low == 'h' || low == 's') return true
                if (low == 'm') return true
                if (ch == '[' && i + 1 < pattern.length) {
                    val c = pattern[i + 1].lowercaseChar()
                    if (c == 'h' || c == 'm' || c == 's') return true
                }
            }
            i++
        }
        return false
    }

    private fun formatDateTime(value: Double, pattern: String, date1904: Boolean): String {
        if (value < 0 && !pattern.contains("[h", ignoreCase = true) && !pattern.contains("[m", ignoreCase = true) && !pattern.contains("[s", ignoreCase = true)) {
            return "########"
        }

        val hasAmPm = pattern.contains("am/pm", ignoreCase = true) || pattern.contains("a/p", ignoreCase = true)
        val hasElapsedH = pattern.contains("[h", ignoreCase = true)
        val hasElapsedM = pattern.contains("[m", ignoreCase = true)
        val hasElapsedS = pattern.contains("[s", ignoreCase = true)

        val wholeDays = floor(value).toLong()
        val fracDay = value - wholeDays
        val totalSeconds = (fracDay * 86400.0).roundToLong()
        val adjDays = wholeDays + totalSeconds / 86400L
        val remSec = ((totalSeconds % 86400L) + 86400L) % 86400L
        val hour24 = (remSec / 3600L).toInt()
        val minute = ((remSec % 3600L) / 60L).toInt()
        val second = (remSec % 60L).toInt()

        val (year, month, day) = serialToYmd(adjDays, date1904)
        val hourDisplay = if (hasAmPm) {
            val h = hour24 % 12
            if (h == 0) 12 else h
        } else {
            hour24
        }

        // Tokenize date/time pattern preserving quoted literals and escapes.
        val tokens = ArrayList<String>()
        var i = 0
        while (i < pattern.length) {
            val ch = pattern[i]
            when {
                ch == '"' -> {
                    val end = pattern.indexOf('"', i + 1)
                    if (end >= 0) {
                        tokens.add("L:" + pattern.substring(i + 1, end))
                        i = end + 1
                    } else {
                        tokens.add("L:" + pattern.substring(i + 1))
                        i = pattern.length
                    }
                }
                ch == '\\' && i + 1 < pattern.length -> {
                    tokens.add("L:" + pattern[i + 1])
                    i += 2
                }
                (ch == '_' || ch == '*') && i + 1 < pattern.length -> {
                    if (ch == '_') tokens.add("L: ")
                    i += 2
                }
                ch == '[' -> {
                    val close = pattern.indexOf(']', i + 1)
                    if (close > i) {
                        tokens.add("E:" + pattern.substring(i + 1, close).lowercase(Locale.ROOT))
                        i = close + 1
                    } else {
                        tokens.add("L:[")
                        i++
                    }
                }
                pattern.startsWith("AM/PM", i, ignoreCase = true) -> {
                    val raw = pattern.substring(i, i + 5)
                    tokens.add("AP:$raw")
                    i += 5
                }
                pattern.startsWith("A/P", i, ignoreCase = true) -> {
                    val raw = pattern.substring(i, i + 3)
                    tokens.add("AP1:$raw")
                    i += 3
                }
                ch.lowercaseChar() in charArrayOf('y', 'm', 'd', 'h', 's') -> {
                    val low = ch.lowercaseChar()
                    var j = i + 1
                    while (j < pattern.length && pattern[j].lowercaseChar() == low) j++
                    tokens.add("T:" + pattern.substring(i, j).lowercase(Locale.ROOT))
                    i = j
                }
                else -> {
                    tokens.add("L:$ch")
                    i++
                }
            }
        }

        // Disambiguate `m` tokens: minute if adjacent to `h`/`s`/`[h]`/`[s]`, else month.
        val isMinute = BooleanArray(tokens.size)
        for (idx in tokens.indices) {
            val tk = tokens[idx]
            if (tk.startsWith("T:m")) {
                var prevDate = ""
                for (p in idx - 1 downTo 0) {
                    if (tokens[p].startsWith("T:") || tokens[p].startsWith("E:")) {
                        prevDate = tokens[p]
                        break
                    }
                }
                var nextDate = ""
                for (n in idx + 1 until tokens.size) {
                    if (tokens[n].startsWith("T:") || tokens[n].startsWith("E:")) {
                        nextDate = tokens[n]
                        break
                    }
                }
                val nearHour = prevDate.startsWith("T:h") || prevDate.startsWith("E:h")
                val nearSec = nextDate.startsWith("T:s") || nextDate.startsWith("E:s")
                isMinute[idx] = nearHour || nearSec
            }
        }

        val elapsedTotalSec = (abs(value) * 86400.0).roundToLong()
        val elapsedSign = if (value < 0) "-" else ""
        val sb = StringBuilder()
        var wroteSign = false
        for (idx in tokens.indices) {
            val tk = tokens[idx]
            when {
                tk.startsWith("L:") -> sb.append(tk.substring(2))
                tk.startsWith("AP:") -> {
                    val upper = tk.substring(3).first().isUpperCase()
                    val label = if (hour24 >= 12) "PM" else "AM"
                    sb.append(if (upper) label else label.lowercase(Locale.ROOT))
                }
                tk.startsWith("AP1:") -> {
                    val upper = tk.substring(4).first().isUpperCase()
                    val label = if (hour24 >= 12) "P" else "A"
                    sb.append(if (upper) label else label.lowercase(Locale.ROOT))
                }
                tk.startsWith("E:") -> {
                    val code = tk.substring(2)
                    if (!wroteSign && elapsedSign.isNotEmpty()) { sb.append(elapsedSign); wroteSign = true }
                    when {
                        code.startsWith("h") -> {
                            val hrs = elapsedTotalSec / 3600L
                            sb.append(if (code.length >= 2) "%02d".format(Locale.US, hrs) else hrs.toString())
                        }
                        code.startsWith("m") -> {
                            val mins = if (hasElapsedH) (elapsedTotalSec % 3600L) / 60L else elapsedTotalSec / 60L
                            sb.append(if (code.length >= 2) "%02d".format(Locale.US, mins) else mins.toString())
                        }
                        code.startsWith("s") -> {
                            val secs = if (hasElapsedH || hasElapsedM) elapsedTotalSec % 60L else elapsedTotalSec
                            sb.append(if (code.length >= 2) "%02d".format(Locale.US, secs) else secs.toString())
                        }
                    }
                }
                tk.startsWith("T:") -> {
                    val t = tk.substring(2)
                    when (t[0]) {
                        'y' -> sb.append(
                            if (t.length <= 2) "%02d".format(Locale.US, year % 100)
                            else "%04d".format(Locale.US, year),
                        )
                        'm' -> if (isMinute[idx]) {
                            sb.append(if (t.length >= 2) "%02d".format(Locale.US, minute) else minute.toString())
                        } else {
                            when (t.length) {
                                1 -> sb.append(month)
                                2 -> sb.append("%02d".format(Locale.US, month))
                                3 -> sb.append(MONTH_SHORT[month.coerceIn(1, 12) - 1])
                                4 -> sb.append(MONTH_FULL[month.coerceIn(1, 12) - 1])
                                else -> sb.append(MONTH_SHORT[month.coerceIn(1, 12) - 1].first())
                            }
                        }
                        'd' -> when (t.length) {
                            1 -> sb.append(day)
                            2 -> sb.append("%02d".format(Locale.US, day))
                            3 -> sb.append(dayOfWeekShort(adjDays, date1904))
                            else -> sb.append(dayOfWeekFull(adjDays, date1904))
                        }
                        'h' -> sb.append(if (t.length >= 2) "%02d".format(Locale.US, hourDisplay) else hourDisplay.toString())
                        's' -> {
                            val secVal = if (hasElapsedS && !hasElapsedH && !hasElapsedM) (elapsedTotalSec % 60L).toInt() else second
                            sb.append(if (t.length >= 2) "%02d".format(Locale.US, secVal) else secVal.toString())
                        }
                    }
                }
            }
        }
        return sb.toString()
    }

    /**
     * Converts an Excel serial day number to `(year, month, day)`.
     * Preserves Excel's intentional 1900 leap-year bug (`serial == 60` -> `1900-02-29`).
     */
    fun serialToYmd(serial: Long, date1904: Boolean): Triple<Int, Int, Int> {
        if (!date1904) {
            if (serial == 60L) return Triple(1900, 2, 29)
            if (serial == 0L) return Triple(1900, 1, 0)
            val adj = if (serial > 60L) serial - 1L else serial
            // Day 1 == 1900-01-01 -> civil day offset from 1970-01-01 is -25568
            return civilFromDays(adj - 25568L)
        }
        // 1904 system: serial 0 == 1904-01-01 -> offset from 1970-01-01 is -24107
        return civilFromDays(serial - 24107L)
    }

    private fun dayOfWeekIndex(serial: Long, date1904: Boolean): Int {
        // 0 = Sun, 1 = Mon, ... 6 = Sat
        val epochDay = if (!date1904) {
            val adj = if (serial > 60L) serial - 1L else serial
            adj - 25568L
        } else {
            serial - 24107L
        }
        // 1970-01-01 was Thursday (4)
        return (((epochDay + 4L) % 7L + 7L) % 7L).toInt()
    }

    private fun dayOfWeekShort(serial: Long, date1904: Boolean) = DOW_SHORT[dayOfWeekIndex(serial, date1904)]
    private fun dayOfWeekFull(serial: Long, date1904: Boolean) = DOW_FULL[dayOfWeekIndex(serial, date1904)]

    /** Howard Hinnant's civil-from-days algorithm (works with zero java.time overhead). */
    private fun civilFromDays(zIn: Long): Triple<Int, Int, Int> {
        val z = zIn + 719468L
        val era = (if (z >= 0) z else z - 146096L) / 146097L
        val doe = z - era * 146097L
        val yoe = (doe - doe / 1460L + doe / 36524L - doe / 146096L) / 365L
        val y = yoe + era * 400L
        val doy = doe - (365L * yoe + yoe / 4L - yoe / 100L)
        val mp = (5L * doy + 2L) / 153L
        val d = doy - (153L * mp + 2L) / 5L + 1L
        val m = mp + (if (mp < 10L) 3L else -9L)
        val year = y + (if (m <= 2L) 1L else 0L)
        return Triple(year.toInt(), m.toInt(), d.toInt())
    }

    private fun formatNumericPattern(value: Double, pattern: String, prependMinus: Boolean): String {
        val prefix = StringBuilder()
        val suffix = StringBuilder()
        val core = StringBuilder()

        var percentCount = 0
        var seenPlaceholder = false
        var lastPlaceholderIdx = -1

        // Strip literals into prefix/suffix around core numeric template.
        var i = 0
        val tokens = ArrayList<Pair<Boolean, String>>() // (isLiteral, text)
        while (i < pattern.length) {
            val ch = pattern[i]
            when {
                ch == '"' -> {
                    val end = pattern.indexOf('"', i + 1)
                    val lit = if (end >= 0) pattern.substring(i + 1, end) else pattern.substring(i + 1)
                    tokens.add(true to lit)
                    i = if (end >= 0) end + 1 else pattern.length
                }
                ch == '\\' && i + 1 < pattern.length -> {
                    tokens.add(true to pattern[i + 1].toString())
                    i += 2
                }
                ch == '_' && i + 1 < pattern.length -> {
                    tokens.add(true to " ")
                    i += 2
                }
                ch == '*' && i + 1 < pattern.length -> {
                    i += 2 // skip fill char in basic Canvas layout
                }
                ch == '%' -> {
                    percentCount++
                    tokens.add(true to "%")
                    i++
                }
                ch in charArrayOf('0', '#', '?', '.', ',', 'E', 'e', '+', '-', '/') -> {
                    tokens.add(false to ch.toString())
                    if (ch in charArrayOf('0', '#', '?')) {
                        if (!seenPlaceholder) seenPlaceholder = true
                        lastPlaceholderIdx = tokens.lastIndex
                    }
                    i++
                }
                else -> {
                    tokens.add(true to ch.toString())
                    i++
                }
            }
        }

        val firstPlaceholderIdx = tokens.indexOfFirst { !it.first && it.second[0] in charArrayOf('0', '#', '?') }
        if (firstPlaceholderIdx < 0) {
            // Pure literal pattern
            return tokens.joinToString("") { it.second }
        }

        // For fixed-denominator fractions like "# ?/8", include trailing denominator digits in core.
        val slashIdx = tokens.indexOfFirst { !it.first && it.second == "/" }
        if (slashIdx > lastPlaceholderIdx) {
            var k = slashIdx + 1
            while (k < tokens.size && tokens[k].first && tokens[k].second.length == 1 && tokens[k].second[0] in '0'..'9') {
                lastPlaceholderIdx = k
                k++
            }
        }

        for (idx in 0 until firstPlaceholderIdx) prefix.append(tokens[idx].second)
        for (idx in firstPlaceholderIdx..lastPlaceholderIdx) core.append(tokens[idx].second)
        for (idx in (lastPlaceholderIdx + 1) until tokens.size) {
            val (isLit, t) = tokens[idx]
            if (!isLit && t == ",") {
                core.append(',')
            } else {
                suffix.append(t)
            }
        }

        val coreStr = core.toString()

        // Scale trailing commas (each trailing comma divides by 1000).
        var trailingCommas = 0
        var endIdx = coreStr.length - 1
        while (endIdx >= 0 && coreStr[endIdx] == ',') {
            trailingCommas++
            endIdx--
        }
        var workCore = coreStr.substring(0, endIdx + 1)
        var scaledBd = BigDecimal.valueOf(value)
        if (percentCount > 0) scaledBd = scaledBd.movePointRight(percentCount * 2)
        if (trailingCommas > 0) scaledBd = scaledBd.movePointLeft(trailingCommas * 3)
        val scaled = scaledBd.toDouble()

        val numStr = when {
            workCore.contains('/') -> formatFraction(scaled, workCore)
            workCore.contains('E', ignoreCase = true) -> formatScientific(scaled, workCore)
            else -> formatDecimal(scaled, workCore)
        }

        val minus = if (prependMinus && !numStr.startsWith("-")) "-" else ""
        // Avoid "-$10" vs "$-10": match Excel placing '-' before prefix unless pattern starts with literal '-'
        return if (minus.isNotEmpty()) {
            "$minus$prefix$numStr$suffix"
        } else {
            "$prefix$numStr$suffix"
        }
    }

    private fun formatDecimal(value: Double, core: String): String {
        val hasGrouping = core.contains(',')
        val clean = core.replace(",", "")
        val dot = clean.indexOf('.')
        val intPat = if (dot >= 0) clean.substring(0, dot) else clean
        val fracPat = if (dot >= 0) clean.substring(dot + 1) else ""

        val minInt = intPat.count { it == '0' }.coerceAtLeast(if (intPat.contains('?')) 1 else 0)
        val minFrac = fracPat.count { it == '0' }
        val maxFrac = fracPat.count { it == '0' || it == '#' || it == '?' }

        val dfs = DecimalFormatSymbols(Locale.US)
        val pat = buildString {
            if (hasGrouping) append("#,##")
            if (minInt == 0) append('#') else repeat(minInt) { append('0') }
            if (maxFrac > 0) {
                append('.')
                repeat(minFrac) { append('0') }
                repeat(maxFrac - minFrac) { append('#') }
            }
        }
        val df = DecimalFormat(pat, dfs)
        df.roundingMode = RoundingMode.HALF_UP
        df.isGroupingUsed = hasGrouping
        if (hasGrouping) df.groupingSize = 3
        val v = if (abs(value) < 0.5 * 10.0.pow(-maxFrac.coerceAtLeast(0)) && value < 0) 0.0 else value
        // Convert via BigDecimal.valueOf so binary float artifacts like 0.2345 * 100 = 23.449999999999996 round like Excel
        val bd = BigDecimal.valueOf(v)
        val out = df.format(bd)
        return if (out == "-0") "0" else out
    }

    private fun formatScientific(value: Double, core: String): String {
        val eIdx = core.indexOfFirst { it == 'E' || it == 'e' }
        val expChar = core[eIdx]
        val mantPat = core.substring(0, eIdx)
        val expPart = core.substring(eIdx + 1)
        val forcePlus = expPart.startsWith("+")
        val expDigits = expPart.count { it == '0' }.coerceAtLeast(1)

        if (value == 0.0) {
            val zeroExp = if (forcePlus) "+${"0".repeat(expDigits)}" else "0".repeat(expDigits)
            return "${formatDecimal(0.0, mantPat)}$expChar$zeroExp"
        }

        val dot = mantPat.indexOf('.')
        val fracPat = if (dot >= 0) mantPat.substring(dot + 1) else ""
        val maxFrac = fracPat.count { it == '0' || it == '#' || it == '?' }

        val sign = if (value < 0) "-" else ""
        val absVal = abs(value)
        var exp = floor(log10(absVal)).toInt()
        var mant = absVal / 10.0.pow(exp)
        val factor = 10.0.pow(maxFrac)
        mant = round(mant * factor) / factor
        if (mant >= 10.0) {
            mant /= 10.0
            exp += 1
        }
        val expSign = when {
            exp < 0 -> "-"
            forcePlus -> "+"
            else -> ""
        }
        val expStr = abs(exp).toString().padStart(expDigits, '0')
        return "$sign${formatDecimal(mant, mantPat)}$expChar$expSign$expStr"
    }

    private fun formatFraction(value: Double, core: String): String {
        val sign = if (value < 0) "-" else ""
        val absVal = abs(value)
        val slash = core.indexOf('/')
        val denomPat = core.substring(slash + 1).trim()
        val fixedDenom = denomPat.toIntOrNull()
        val maxDenom = when {
            fixedDenom != null && fixedDenom > 0 -> fixedDenom
            denomPat.length >= 3 -> 999
            denomPat.length == 2 -> 99
            else -> 9
        }

        val whole = floor(absVal).toLong()
        val frac = absVal - whole
        var bestNum = 0
        var bestDen = 1
        var bestErr = Double.MAX_VALUE
        if (fixedDenom != null && fixedDenom > 0) {
            bestDen = fixedDenom
            bestNum = round(frac * fixedDenom).toInt()
        } else {
            for (d in 1..maxDenom) {
                val n = round(frac * d).toInt()
                val err = abs(frac - n.toDouble() / d)
                if (err < bestErr - 1e-12) {
                    bestErr = err
                    bestNum = n
                    bestDen = d
                }
            }
        }

        var w = whole
        if (bestNum >= bestDen) {
            w += (bestNum / bestDen)
            bestNum %= bestDen
        }
        return if (bestNum == 0) {
            "$sign$w"
        } else if (w == 0L) {
            "$sign$bestNum/$bestDen"
        } else {
            "$sign$w $bestNum/$bestDen"
        }
    }

    private fun stripLiterals(raw: String): String {
        val sb = StringBuilder(raw.length)
        var i = 0
        while (i < raw.length) {
            when (raw[i]) {
                '\\' -> if (i + 1 < raw.length) { sb.append(raw[i + 1]); i += 2 } else i++
                '"' -> i++
                '_' -> if (i + 1 < raw.length) { sb.append(' '); i += 2 } else i++
                '*' -> i += 2
                else -> { sb.append(raw[i]); i++ }
            }
        }
        return sb.toString()
    }

    companion object {
        private val MONTH_SHORT = arrayOf("Jan", "Feb", "Mar", "Apr", "May", "Jun", "Jul", "Aug", "Sep", "Oct", "Nov", "Dec")
        private val MONTH_FULL = arrayOf("January", "February", "March", "April", "May", "June", "July", "August", "September", "October", "November", "December")
        private val DOW_SHORT = arrayOf("Sun", "Mon", "Tue", "Wed", "Thu", "Fri", "Sat")
        private val DOW_FULL = arrayOf("Sunday", "Monday", "Tuesday", "Wednesday", "Thursday", "Friday", "Saturday")

        private val NAMED_COLORS = mapOf(
            "black" to 0xFF000000.toInt(),
            "blue" to 0xFF0000FF.toInt(),
            "cyan" to 0xFF00FFFF.toInt(),
            "green" to 0xFF008000.toInt(),
            "magenta" to 0xFFFF00FF.toInt(),
            "red" to 0xFFFF0000.toInt(),
            "white" to 0xFFFFFFFF.toInt(),
            "yellow" to 0xFFFFFF00.toInt(),
        )

        private fun indexedColorForBracket(index: Int): Int? = when (index) {
            1 -> 0xFF000000.toInt()
            2 -> 0xFFFFFFFF.toInt()
            3 -> 0xFFFF0000.toInt()
            4 -> 0xFF00FF00.toInt()
            5 -> 0xFF0000FF.toInt()
            6 -> 0xFFFFFF00.toInt()
            7 -> 0xFFFF00FF.toInt()
            8 -> 0xFF00FFFF.toInt()
            9 -> 0xFF800000.toInt()
            10 -> 0xFF008000.toInt()
            11 -> 0xFF000080.toInt()
            12 -> 0xFF808000.toInt()
            13 -> 0xFF800080.toInt()
            14 -> 0xFF008080.toInt()
            else -> null
        }

        fun formatGeneral(value: Double): String {
            if (value == 0.0) return "0"
            val absVal = abs(value)
            if (absVal >= 1e11 || (absVal < 1e-9 && absVal > 0.0)) {
                return String.format(Locale.US, "%.5E", value).replace(Regex("\\.?0+E"), "E")
            }
            if (value == floor(value) && absVal < 1e15) {
                return value.toLong().toString()
            }
            val s = String.format(Locale.US, "%.10g", value)
            return if (s.contains('.') && !s.contains('E') && !s.contains('e')) {
                s.trimEnd('0').trimEnd('.')
            } else {
                s
            }
        }

        /** Standard OOXML built-in format codes (IDs 0–49). */
        fun builtInFormatCode(numFmtId: Int): String? = when (numFmtId) {
            0 -> "General"
            1 -> "0"
            2 -> "0.00"
            3 -> "#,##0"
            4 -> "#,##0.00"
            5 -> "\"$\"#,##0_);(\"$\"#,##0)"
            6 -> "\"$\"#,##0_);[Red](\"$\"#,##0)"
            7 -> "\"$\"#,##0.00_);(\"$\"#,##0.00)"
            8 -> "\"$\"#,##0.00_);[Red](\"$\"#,##0.00)"
            9 -> "0%"
            10 -> "0.00%"
            11 -> "0.00E+00"
            12 -> "# ?/?"
            13 -> "# ??/??"
            14 -> "m/d/yyyy"
            15 -> "d-mmm-yy"
            16 -> "d-mmm"
            17 -> "mmm-yy"
            18 -> "h:mm AM/PM"
            19 -> "h:mm:ss AM/PM"
            20 -> "h:mm"
            21 -> "h:mm:ss"
            22 -> "m/d/yyyy h:mm"
            37 -> "#,##0 ;(#,##0)"
            38 -> "#,##0 ;[Red](#,##0)"
            39 -> "#,##0.00;(#,##0.00)"
            40 -> "#,##0.00;[Red](#,##0.00)"
            41 -> "_(* #,##0_);_(* (#,##0);_(* \"-\"_);_(@_)"
            42 -> "_(\"$\"* #,##0_);_(\"$\"* (#,##0);_(\"$\"* \"-\"_);_(@_)"
            43 -> "_(* #,##0.00_);_(* (#,##0.00);_(* \"-\"??_);_(@_)"
            44 -> "_(\"$\"* #,##0.00_);_(\"$\"* (#,##0.00);_(\"$\"* \"-\"??_);_(@_)"
            45 -> "mm:ss"
            46 -> "[h]:mm:ss"
            47 -> "mmss.0"
            48 -> "##0.0E+0"
            49 -> "@"
            else -> null
        }
    }
}
