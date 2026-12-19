package com.bhuvan.dox.ui.reader.formula

import com.bhuvan.dox.ui.reader.NumberFormat
import java.math.BigDecimal
import java.math.RoundingMode
import java.util.Calendar
import java.util.Locale
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.pow
import kotlin.math.sqrt

/** Built-in Excel function implementations (Math, Logic, Lookup, Text, Date). */
object FormulaFunctions {

    fun call(
        name: String,
        args: List<FormulaExpr>,
        eval: (FormulaExpr) -> FormulaValue,
        evalRange: (FormulaExpr.Range) -> List<List<FormulaValue>>,
        date1904: Boolean,
        numberFormat: NumberFormat,
    ): FormulaValue {
        fun flattenNumbers(exprs: List<FormulaExpr>): Pair<List<Double>, FormulaError?> {
            val out = ArrayList<Double>()
            for (arg in exprs) {
                if (arg is FormulaExpr.Range) {
                    val grid = evalRange(arg)
                    for (row in grid) for (v in row) {
                        when (v) {
                            is FormulaValue.Num -> out.add(v.value)
                            is FormulaValue.Err -> return emptyList<Double>() to v.error
                            else -> {} // Excel ignores text/bool/empty inside range math functions
                        }
                    }
                } else {
                    val v = eval(arg)
                    when (v) {
                        is FormulaValue.Err -> return emptyList<Double>() to v.error
                        is FormulaValue.Empty -> {}
                        else -> out.add(v.asNumber() ?: return emptyList<Double>() to FormulaError.VALUE)
                    }
                }
            }
            return out to null
        }

        fun argVal(index: Int): FormulaValue =
            if (index in args.indices) eval(args[index]) else FormulaValue.Empty

        fun argNum(index: Int, default: Double? = null): Double? {
            if (index !in args.indices) return default
            val v = eval(args[index])
            return if (v is FormulaValue.Empty && default != null) default else v.asNumber()
        }

        fun argRangeMatrix(index: Int): List<List<FormulaValue>>? {
            val expr = args.getOrNull(index) ?: return null
            return if (expr is FormulaExpr.Range) {
                evalRange(expr)
            } else {
                listOf(listOf(eval(expr)))
            }
        }

        return when (name.uppercase(Locale.ROOT)) {
            // ---------- Math ----------
            "SUM" -> {
                val (nums, err) = flattenNumbers(args)
                err?.let { FormulaValue.Err(it) } ?: FormulaValue.Num(nums.sum())
            }
            "AVERAGE" -> {
                val (nums, err) = flattenNumbers(args)
                if (err != null) FormulaValue.Err(err)
                else if (nums.isEmpty()) FormulaValue.Err(FormulaError.DIV_ZERO)
                else FormulaValue.Num(nums.sum() / nums.size)
            }
            "MIN" -> {
                val (nums, err) = flattenNumbers(args)
                err?.let { FormulaValue.Err(it) } ?: FormulaValue.Num(nums.minOrNull() ?: 0.0)
            }
            "MAX" -> {
                val (nums, err) = flattenNumbers(args)
                err?.let { FormulaValue.Err(it) } ?: FormulaValue.Num(nums.maxOrNull() ?: 0.0)
            }
            "COUNT" -> {
                var count = 0
                for (arg in args) {
                    if (arg is FormulaExpr.Range) {
                        for (row in evalRange(arg)) for (v in row) if (v is FormulaValue.Num) count++
                    } else {
                        val v = eval(arg)
                        if (v is FormulaValue.Num || (v is FormulaValue.Str && v.value.toDoubleOrNull() != null)) count++
                    }
                }
                FormulaValue.Num(count.toDouble())
            }
            "COUNTA" -> {
                var count = 0
                for (arg in args) {
                    if (arg is FormulaExpr.Range) {
                        for (row in evalRange(arg)) for (v in row) if (v !is FormulaValue.Empty) count++
                    } else if (eval(arg) !is FormulaValue.Empty) {
                        count++
                    }
                }
                FormulaValue.Num(count.toDouble())
            }
            "ROUND" -> roundOp(argNum(0), argNum(1, 0.0), RoundingMode.HALF_UP)
            "ROUNDUP" -> roundOp(argNum(0), argNum(1, 0.0), RoundingMode.UP)
            "ROUNDDOWN" -> roundOp(argNum(0), argNum(1, 0.0), RoundingMode.DOWN)
            "ABS" -> argNum(0)?.let { FormulaValue.Num(abs(it)) } ?: FormulaValue.Err(FormulaError.VALUE)
            "INT" -> argNum(0)?.let { FormulaValue.Num(floor(it)) } ?: FormulaValue.Err(FormulaError.VALUE)
            "SQRT" -> {
                val n = argNum(0) ?: return FormulaValue.Err(FormulaError.VALUE)
                if (n < 0) FormulaValue.Err(FormulaError.NUM) else FormulaValue.Num(sqrt(n))
            }
            "POWER" -> {
                val b = argNum(0) ?: return FormulaValue.Err(FormulaError.VALUE)
                val e = argNum(1) ?: return FormulaValue.Err(FormulaError.VALUE)
                val r = b.pow(e)
                if (r.isNaN() || r.isInfinite()) FormulaValue.Err(FormulaError.NUM) else FormulaValue.Num(r)
            }
            "MOD" -> {
                val a = argNum(0) ?: return FormulaValue.Err(FormulaError.VALUE)
                val b = argNum(1) ?: return FormulaValue.Err(FormulaError.VALUE)
                if (b == 0.0) FormulaValue.Err(FormulaError.DIV_ZERO)
                else FormulaValue.Num(a - b * floor(a / b))
            }
            "SUMIF" -> {
                val critRange = argRangeMatrix(0) ?: return FormulaValue.Err(FormulaError.VALUE)
                val critVal = argVal(1)
                val sumRange = if (args.size >= 3) argRangeMatrix(2) ?: return FormulaValue.Err(FormulaError.VALUE) else critRange
                var total = 0.0
                val rows = minOf(critRange.size, sumRange.size)
                for (r in 0 until rows) {
                    val cols = minOf(critRange[r].size, sumRange[r].size)
                    for (c in 0 until cols) {
                        if (matchesCriteria(critRange[r][c], critVal)) {
                            val sv = sumRange[r][c]
                            if (sv is FormulaValue.Num) total += sv.value
                        }
                    }
                }
                FormulaValue.Num(total)
            }
            "SUMIFS" -> {
                if (args.size < 3 || args.size % 2 == 0) return FormulaValue.Err(FormulaError.VALUE)
                val sumRange = argRangeMatrix(0) ?: return FormulaValue.Err(FormulaError.VALUE)
                val pairs = ((args.size - 1) / 2).let { count ->
                    (0 until count).map { i ->
                        val cr = argRangeMatrix(1 + i * 2) ?: return FormulaValue.Err(FormulaError.VALUE)
                        val cv = argVal(2 + i * 2)
                        cr to cv
                    }
                }
                var total = 0.0
                for (r in sumRange.indices) {
                    for (c in sumRange[r].indices) {
                        if (pairs.all { (cr, cv) -> r in cr.indices && c in cr[r].indices && matchesCriteria(cr[r][c], cv) }) {
                            val sv = sumRange[r][c]
                            if (sv is FormulaValue.Num) total += sv.value
                        }
                    }
                }
                FormulaValue.Num(total)
            }
            "COUNTIF" -> {
                val critRange = argRangeMatrix(0) ?: return FormulaValue.Err(FormulaError.VALUE)
                val critVal = argVal(1)
                var count = 0
                for (row in critRange) for (v in row) if (matchesCriteria(v, critVal)) count++
                FormulaValue.Num(count.toDouble())
            }
            "COUNTIFS" -> {
                if (args.size < 2 || args.size % 2 != 0) return FormulaValue.Err(FormulaError.VALUE)
                val pairs = (args.size / 2).let { count ->
                    (0 until count).map { i ->
                        val cr = argRangeMatrix(i * 2) ?: return FormulaValue.Err(FormulaError.VALUE)
                        val cv = argVal(i * 2 + 1)
                        cr to cv
                    }
                }
                val base = pairs.first().first
                var count = 0
                for (r in base.indices) {
                    for (c in base[r].indices) {
                        if (pairs.all { (cr, cv) -> r in cr.indices && c in cr[r].indices && matchesCriteria(cr[r][c], cv) }) {
                            count++
                        }
                    }
                }
                FormulaValue.Num(count.toDouble())
            }

            // ---------- Logic ----------
            "TRUE" -> FormulaValue.Bool(true)
            "FALSE" -> FormulaValue.Bool(false)
            "IF" -> {
                val cond = argVal(0)
                if (cond is FormulaValue.Err) return cond
                val b = cond.asBool() ?: return FormulaValue.Err(FormulaError.VALUE)
                if (b) {
                    if (args.size >= 2) eval(args[1]) else FormulaValue.Bool(true)
                } else {
                    if (args.size >= 3) eval(args[2]) else FormulaValue.Bool(false)
                }
            }
            "IFS" -> {
                if (args.size < 2 || args.size % 2 != 0) return FormulaValue.Err(FormulaError.VALUE)
                var i = 0
                while (i < args.size) {
                    val cond = eval(args[i])
                    if (cond is FormulaValue.Err) return cond
                    if (cond.asBool() == true) return eval(args[i + 1])
                    i += 2
                }
                FormulaValue.Err(FormulaError.N_A)
            }
            "AND" -> {
                var seen = false
                for (arg in args) {
                    if (arg is FormulaExpr.Range) {
                        for (row in evalRange(arg)) for (v in row) {
                            if (v is FormulaValue.Err) return v
                            if (v is FormulaValue.Bool || v is FormulaValue.Num) {
                                seen = true
                                if (v.asBool() == false) return FormulaValue.Bool(false)
                            }
                        }
                    } else {
                        val v = eval(arg)
                        if (v is FormulaValue.Err) return v
                        val b = v.asBool() ?: return FormulaValue.Err(FormulaError.VALUE)
                        seen = true
                        if (!b) return FormulaValue.Bool(false)
                    }
                }
                if (seen) FormulaValue.Bool(true) else FormulaValue.Err(FormulaError.VALUE)
            }
            "OR" -> {
                var seen = false
                for (arg in args) {
                    if (arg is FormulaExpr.Range) {
                        for (row in evalRange(arg)) for (v in row) {
                            if (v is FormulaValue.Err) return v
                            if (v is FormulaValue.Bool || v is FormulaValue.Num) {
                                seen = true
                                if (v.asBool() == true) return FormulaValue.Bool(true)
                            }
                        }
                    } else {
                        val v = eval(arg)
                        if (v is FormulaValue.Err) return v
                        val b = v.asBool() ?: return FormulaValue.Err(FormulaError.VALUE)
                        seen = true
                        if (b) return FormulaValue.Bool(true)
                    }
                }
                if (seen) FormulaValue.Bool(false) else FormulaValue.Err(FormulaError.VALUE)
            }
            "NOT" -> {
                val v = argVal(0)
                if (v is FormulaValue.Err) v
                else v.asBool()?.let { FormulaValue.Bool(!it) } ?: FormulaValue.Err(FormulaError.VALUE)
            }
            "IFERROR" -> {
                val v = argVal(0)
                if (v is FormulaValue.Err) argVal(1) else v
            }
            "IFNA" -> {
                val v = argVal(0)
                if (v is FormulaValue.Err && v.error == FormulaError.N_A) argVal(1) else v
            }

            // ---------- Lookup ----------
            "VLOOKUP" -> {
                val lookup = argVal(0)
                if (lookup is FormulaValue.Err) return lookup
                val table = argRangeMatrix(1) ?: return FormulaValue.Err(FormulaError.REF)
                val colIdx = argNum(2)?.toInt() ?: return FormulaValue.Err(FormulaError.VALUE)
                if (colIdx < 1 || table.isEmpty() || colIdx > table[0].size) return FormulaValue.Err(FormulaError.REF)
                val approx = if (args.size >= 4) argVal(3).asBool() ?: true else true

                val firstCol = table.map { it.firstOrNull() ?: FormulaValue.Empty }
                val matchRow = findMatchIndex(lookup, firstCol, if (approx) 1 else 0)
                if (matchRow < 0) FormulaValue.Err(FormulaError.N_A)
                else table[matchRow][colIdx - 1]
            }
            "HLOOKUP" -> {
                val lookup = argVal(0)
                if (lookup is FormulaValue.Err) return lookup
                val table = argRangeMatrix(1) ?: return FormulaValue.Err(FormulaError.REF)
                val rowIdx = argNum(2)?.toInt() ?: return FormulaValue.Err(FormulaError.VALUE)
                if (rowIdx < 1 || rowIdx > table.size || table.isEmpty()) return FormulaValue.Err(FormulaError.REF)
                val approx = if (args.size >= 4) argVal(3).asBool() ?: true else true

                val matchCol = findMatchIndex(lookup, table[0], if (approx) 1 else 0)
                if (matchCol < 0) FormulaValue.Err(FormulaError.N_A)
                else table[rowIdx - 1][matchCol]
            }
            "XLOOKUP" -> {
                val lookup = argVal(0)
                if (lookup is FormulaValue.Err) return lookup
                val lookupArr = argRangeMatrix(1) ?: return FormulaValue.Err(FormulaError.REF)
                val returnArr = argRangeMatrix(2) ?: return FormulaValue.Err(FormulaError.REF)
                val notFound = if (args.size >= 4) argVal(3) else FormulaValue.Err(FormulaError.N_A)
                val matchMode = if (args.size >= 5) argNum(4)?.toInt() ?: 0 else 0

                val flatLookup = if (lookupArr.size == 1) lookupArr[0] else lookupArr.map { it.firstOrNull() ?: FormulaValue.Empty }
                val flatReturn = if (returnArr.size == 1) returnArr[0] else returnArr.map { it.firstOrNull() ?: FormulaValue.Empty }
                val idx = findMatchIndex(lookup, flatLookup, matchMode)
                if (idx !in flatReturn.indices) notFound else flatReturn[idx]
            }
            "INDEX" -> {
                val matrix = argRangeMatrix(0) ?: return FormulaValue.Err(FormulaError.REF)
                val rowNum = (argNum(1, 1.0) ?: return FormulaValue.Err(FormulaError.VALUE)).toInt()
                val colNum = (argNum(2, 1.0) ?: return FormulaValue.Err(FormulaError.VALUE)).toInt()
                if (rowNum !in 1..matrix.size) return FormulaValue.Err(FormulaError.REF)
                val row = matrix[rowNum - 1]
                if (colNum !in 1..row.size) return FormulaValue.Err(FormulaError.REF)
                row[colNum - 1]
            }
            "MATCH" -> {
                val lookup = argVal(0)
                if (lookup is FormulaValue.Err) return lookup
                val matrix = argRangeMatrix(1) ?: return FormulaValue.Err(FormulaError.REF)
                val matchType = if (args.size >= 3) argNum(2)?.toInt() ?: 1 else 1
                val flat = if (matrix.size == 1) matrix[0] else matrix.map { it.firstOrNull() ?: FormulaValue.Empty }
                val idx = findMatchIndex(lookup, flat, matchType)
                if (idx < 0) FormulaValue.Err(FormulaError.N_A) else FormulaValue.Num((idx + 1).toDouble())
            }

            // ---------- Text ----------
            "CONCAT", "CONCATENATE" -> {
                val sb = StringBuilder()
                for (arg in args) {
                    if (arg is FormulaExpr.Range) {
                        for (row in evalRange(arg)) for (v in row) {
                            if (v is FormulaValue.Err) return v
                            sb.append(v.asText())
                        }
                    } else {
                        val v = eval(arg)
                        if (v is FormulaValue.Err) return v
                        sb.append(v.asText())
                    }
                }
                FormulaValue.Str(sb.toString())
            }
            "LEFT" -> {
                val s = argVal(0).asText()
                val n = (argNum(1, 1.0) ?: return FormulaValue.Err(FormulaError.VALUE)).toInt()
                if (n < 0) FormulaValue.Err(FormulaError.VALUE)
                else FormulaValue.Str(s.take(n))
            }
            "RIGHT" -> {
                val s = argVal(0).asText()
                val n = (argNum(1, 1.0) ?: return FormulaValue.Err(FormulaError.VALUE)).toInt()
                if (n < 0) FormulaValue.Err(FormulaError.VALUE)
                else FormulaValue.Str(s.takeLast(n))
            }
            "MID" -> {
                val s = argVal(0).asText()
                val start = (argNum(1) ?: return FormulaValue.Err(FormulaError.VALUE)).toInt()
                val len = (argNum(2) ?: return FormulaValue.Err(FormulaError.VALUE)).toInt()
                if (start < 1 || len < 0) FormulaValue.Err(FormulaError.VALUE)
                else {
                    val idx = (start - 1).coerceAtMost(s.length)
                    val end = (idx + len).coerceAtMost(s.length)
                    FormulaValue.Str(s.substring(idx, end))
                }
            }
            "LEN" -> FormulaValue.Num(argVal(0).asText().length.toDouble())
            "UPPER" -> FormulaValue.Str(argVal(0).asText().uppercase(Locale.ROOT))
            "LOWER" -> FormulaValue.Str(argVal(0).asText().lowercase(Locale.ROOT))
            "PROPER" -> FormulaValue.Str(
                argVal(0).asText().lowercase(Locale.ROOT).replace(Regex("(^|\\s|[\\-_])([a-z])")) {
                    it.groupValues[1] + it.groupValues[2].uppercase(Locale.ROOT)
                },
            )
            "TRIM" -> FormulaValue.Str(argVal(0).asText().trim().replace(Regex("\\s+"), " "))
            "VALUE" -> {
                val clean = argVal(0).asText().replace(",", "").replace("$", "").trim()
                clean.toDoubleOrNull()?.let { FormulaValue.Num(it) } ?: FormulaValue.Err(FormulaError.VALUE)
            }
            "SUBSTITUTE" -> {
                val text = argVal(0).asText()
                val old = argVal(1).asText()
                val replacement = argVal(2).asText()
                if (old.isEmpty()) FormulaValue.Str(text)
                else FormulaValue.Str(text.replace(old, replacement))
            }
            "FIND" -> {
                val needle = argVal(0).asText()
                val hay = argVal(1).asText()
                val start = (argNum(2, 1.0) ?: return FormulaValue.Err(FormulaError.VALUE)).toInt() - 1
                val idx = hay.indexOf(needle, startIndex = start.coerceAtLeast(0))
                if (idx < 0) FormulaValue.Err(FormulaError.VALUE) else FormulaValue.Num((idx + 1).toDouble())
            }
            "TEXT" -> {
                val v = argVal(0)
                val fmt = argVal(1).asText()
                if (v is FormulaValue.Err) return v
                val num = v.asNumber()
                if (num != null) FormulaValue.Str(numberFormat.formatNumber(num, fmt, date1904).text)
                else FormulaValue.Str(numberFormat.formatText(v.asText(), fmt).text)
            }

            // ---------- Date ----------
            "TODAY" -> {
                val cal = Calendar.getInstance()
                FormulaValue.Num(ymdToSerial(cal.get(Calendar.YEAR), cal.get(Calendar.MONTH) + 1, cal.get(Calendar.DAY_OF_MONTH), date1904).toDouble())
            }
            "NOW" -> {
                val cal = Calendar.getInstance()
                val day = ymdToSerial(cal.get(Calendar.YEAR), cal.get(Calendar.MONTH) + 1, cal.get(Calendar.DAY_OF_MONTH), date1904)
                val frac = (cal.get(Calendar.HOUR_OF_DAY) * 3600 + cal.get(Calendar.MINUTE) * 60 + cal.get(Calendar.SECOND)) / 86400.0
                FormulaValue.Num(day + frac)
            }
            "DATE" -> {
                val y = argNum(0)?.toInt() ?: return FormulaValue.Err(FormulaError.VALUE)
                val m = argNum(1)?.toInt() ?: return FormulaValue.Err(FormulaError.VALUE)
                val d = argNum(2)?.toInt() ?: return FormulaValue.Err(FormulaError.VALUE)
                val cal = Calendar.getInstance().apply {
                    set(y, m - 1, d, 0, 0, 0)
                    set(Calendar.MILLISECOND, 0)
                }
                FormulaValue.Num(ymdToSerial(cal.get(Calendar.YEAR), cal.get(Calendar.MONTH) + 1, cal.get(Calendar.DAY_OF_MONTH), date1904).toDouble())
            }
            "YEAR" -> {
                val s = argNum(0) ?: return FormulaValue.Err(FormulaError.VALUE)
                FormulaValue.Num(numberFormat.serialToYmd(floor(s).toLong(), date1904).first.toDouble())
            }
            "MONTH" -> {
                val s = argNum(0) ?: return FormulaValue.Err(FormulaError.VALUE)
                FormulaValue.Num(numberFormat.serialToYmd(floor(s).toLong(), date1904).second.toDouble())
            }
            "DAY" -> {
                val s = argNum(0) ?: return FormulaValue.Err(FormulaError.VALUE)
                FormulaValue.Num(numberFormat.serialToYmd(floor(s).toLong(), date1904).third.toDouble())
            }

            else -> throw UnknownFunctionException(name)
        }
    }

    private fun roundOp(num: Double?, digits: Double?, mode: RoundingMode): FormulaValue {
        if (num == null || digits == null || num.isNaN() || num.isInfinite()) {
            return FormulaValue.Err(FormulaError.VALUE)
        }
        val d = digits.toInt().coerceIn(-15, 15)
        val bd = BigDecimal.valueOf(num).setScale(d, mode)
        return FormulaValue.Num(bd.toDouble())
    }

    private fun ymdToSerial(year: Int, month: Int, day: Int, date1904: Boolean): Long {
        // Howard Hinnant days-from-civil
        val y = if (month <= 2) year - 1 else year
        val era = (if (y >= 0) y else y - 399) / 400
        val yoe = y - era * 400
        val mp = month + (if (month > 2) -3 else 9)
        val doy = (153 * mp + 2) / 5 + day - 1
        val doe = yoe * 365 + yoe / 4 - yoe / 100 + doy
        val epochDay = era.toLong() * 146097L + doe.toLong() - 719468L
        if (date1904) return epochDay + 24107L
        val s1900 = epochDay + 25568L
        return if (s1900 >= 60L) s1900 + 1L else s1900
    }

    fun compareValues(a: FormulaValue, b: FormulaValue): Int {
        if (a is FormulaValue.Num && b is FormulaValue.Num) return a.value.compareTo(b.value)
        if (a is FormulaValue.Bool && b is FormulaValue.Bool) return a.value.compareTo(b.value)
        // Excel ordering: numbers < text < booleans
        fun rank(v: FormulaValue) = when (v) {
            is FormulaValue.Empty -> 0
            is FormulaValue.Num -> 1
            is FormulaValue.Str -> 2
            is FormulaValue.Bool -> 3
            is FormulaValue.Err -> 4
        }
        if (a is FormulaValue.Empty && b is FormulaValue.Num) return 0.0.compareTo(b.value)
        if (a is FormulaValue.Num && b is FormulaValue.Empty) return a.value.compareTo(0.0)
        if (a is FormulaValue.Empty && b is FormulaValue.Str) return "".compareTo(b.value, ignoreCase = true)
        if (a is FormulaValue.Str && b is FormulaValue.Empty) return a.value.compareTo("", ignoreCase = true)
        val ra = rank(a)
        val rb = rank(b)
        return if (ra != rb) ra.compareTo(rb) else a.asText().compareTo(b.asText(), ignoreCase = true)
    }

    private fun findMatchIndex(lookup: FormulaValue, list: List<FormulaValue>, matchType: Int): Int {
        if (matchType == 0) {
            val lText = lookup.asText()
            val hasWild = lookup is FormulaValue.Str && (lText.contains('*') || lText.contains('?'))
            for (i in list.indices) {
                val cand = list[i]
                if (hasWild && cand is FormulaValue.Str) {
                    if (wildcardMatches(cand.value, lText)) return i
                } else if (compareValues(cand, lookup) == 0) {
                    return i
                }
            }
            return -1
        }
        if (matchType == 1) {
            var best = -1
            for (i in list.indices) {
                if (list[i] is FormulaValue.Empty) continue
                val cmp = compareValues(list[i], lookup)
                if (cmp == 0) return i
                if (cmp < 0) best = i
            }
            return best
        }
        // matchType == -1: smallest value >= lookup
        var best = -1
        for (i in list.indices) {
            if (list[i] is FormulaValue.Empty) continue
            val cmp = compareValues(list[i], lookup)
            if (cmp == 0) return i
            if (cmp > 0) best = i
        }
        return best
    }

    fun matchesCriteria(cellValue: FormulaValue, criteria: FormulaValue): Boolean {
        if (criteria is FormulaValue.Num) {
            return cellValue is FormulaValue.Num && abs(cellValue.value - criteria.value) < 1e-12
        }
        if (criteria is FormulaValue.Bool) {
            return cellValue is FormulaValue.Bool && cellValue.value == criteria.value
        }
        val raw = criteria.asText()
        val ops = arrayOf("<=", ">=", "<>", "<", ">", "=")
        for (op in ops) {
            if (raw.startsWith(op)) {
                val rhs = raw.substring(op.length)
                val rhsNum = rhs.toDoubleOrNull()
                if (rhsNum != null && cellValue is FormulaValue.Num) {
                    return when (op) {
                        "=" -> cellValue.value == rhsNum
                        "<>" -> cellValue.value != rhsNum
                        "<" -> cellValue.value < rhsNum
                        "<=" -> cellValue.value <= rhsNum
                        ">" -> cellValue.value > rhsNum
                        ">=" -> cellValue.value >= rhsNum
                        else -> false
                    }
                }
                val rhsVal = if (rhs.isEmpty()) FormulaValue.Empty else FormulaValue.Str(rhs)
                val cmp = compareValues(cellValue, rhsVal)
                return when (op) {
                    "=" -> cmp == 0
                    "<>" -> cmp != 0
                    "<" -> cmp < 0
                    "<=" -> cmp <= 0
                    ">" -> cmp > 0
                    ">=" -> cmp >= 0
                    else -> false
                }
            }
        }
        val num = raw.toDoubleOrNull()
        if (num != null && cellValue is FormulaValue.Num) return abs(cellValue.value - num) < 1e-12
        return wildcardMatches(cellValue.asText(), raw)
    }

    private fun wildcardMatches(text: String, pattern: String): Boolean {
        val regex = buildString {
            append('^')
            var i = 0
            while (i < pattern.length) {
                val c = pattern[i]
                when {
                    c == '~' && i + 1 < pattern.length -> { append(Regex.escape(pattern[i + 1].toString())); i += 2 }
                    c == '*' -> { append(".*"); i++ }
                    c == '?' -> { append('.'); i++ }
                    else -> { append(Regex.escape(c.toString())); i++ }
                }
            }
            append('$')
        }
        return Regex(regex, RegexOption.IGNORE_CASE).matches(text)
    }
}
