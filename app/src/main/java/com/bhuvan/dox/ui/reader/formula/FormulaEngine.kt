package com.bhuvan.dox.ui.reader.formula

import com.bhuvan.dox.ui.reader.NumberFormat
import kotlin.math.pow

/**
 * Callback interface decoupling the formula engine from any specific workbook storage.
 */
interface FormulaCellProvider {
    fun sheetIndexByName(name: String): Int?
    fun getCellValue(sheetIndex: Int, row: Int, col: Int): FormulaValue
    fun getFormula(sheetIndex: Int, row: Int, col: Int): String?
    fun sheetMaxRow(sheetIndex: Int): Int
    fun sheetMaxCol(sheetIndex: Int): Int
    val date1904: Boolean
}

/**
 * Dependency graph + evaluator for Excel formulas.
 *
 * Range dependencies are stored as compact rectangular [SheetRangeDep] intervals
 * (never expanded into per-cell edges) so `SUM(A:A)` costs 1 dependency entry.
 */
class FormulaEngine(
    private val numberFormat: NumberFormat = NumberFormat(),
) {
    // formula cell -> direct cell/range precedents
    private val precedentsCells = HashMap<SheetCellKey, Set<SheetCellKey>>()
    private val precedentsRanges = HashMap<SheetCellKey, List<SheetRangeDep>>()

    // precedent cell -> dependent formula cells
    private val cellDependents = HashMap<SheetCellKey, MutableSet<SheetCellKey>>()
    // sheetIndex -> list of (range, dependent formula cell)
    private val rangeDependents = HashMap<Int, MutableList<Pair<SheetRangeDep, SheetCellKey>>>()

    private val compiledCache = HashMap<String, FormulaExpr>()

    fun clear() {
        precedentsCells.clear()
        precedentsRanges.clear()
        cellDependents.clear()
        rangeDependents.clear()
        compiledCache.clear()
    }

    /** Registers/updates a formula cell inside the dependency graph. */
    fun registerFormula(sheetIndex: Int, row: Int, col: Int, formula: String, provider: FormulaCellProvider) {
        val key = SheetCellKey(sheetIndex, row, col)
        unregisterFormula(key)
        val expr = parseCached(formula) ?: return

        val refs = HashSet<SheetCellKey>()
        val ranges = ArrayList<SheetRangeDep>()
        collectDeps(expr, sheetIndex, provider, refs, ranges)

        precedentsCells[key] = refs
        precedentsRanges[key] = ranges
        for (r in refs) {
            cellDependents.getOrPut(r) { HashSet() }.add(key)
        }
        for (rg in ranges) {
            rangeDependents.getOrPut(rg.sheetIndex) { ArrayList() }.add(rg to key)
        }
    }

    fun unregisterFormula(key: SheetCellKey) {
        precedentsCells.remove(key)?.forEach { p ->
            cellDependents[p]?.remove(key)
            if (cellDependents[p]?.isEmpty() == true) cellDependents.remove(p)
        }
        precedentsRanges.remove(key)?.forEach { rg ->
            rangeDependents[rg.sheetIndex]?.removeAll { it.second == key }
        }
    }

    /** Returns direct dependent formula cells of a modified cell `(sheetIndex, row, col)`. */
    fun directDependents(sheetIndex: Int, row: Int, col: Int): Set<SheetCellKey> {
        val key = SheetCellKey(sheetIndex, row, col)
        val out = HashSet<SheetCellKey>()
        cellDependents[key]?.let { out.addAll(it) }
        rangeDependents[sheetIndex]?.forEach { (rg, dep) ->
            if (rg.contains(sheetIndex, row, col)) out.add(dep)
        }
        return out
    }

    /**
     * Recomputes [changedKeys] and all transitively affected formula cells in topological order.
     * Returns a map of `(cell -> evaluated FormulaValue)` for updated formulas.
     * Unknown functions are skipped (absent from the returned map) so callers keep cached values.
     */
    fun recomputeFrom(
        changedKeys: Collection<SheetCellKey>,
        provider: FormulaCellProvider,
    ): Map<SheetCellKey, FormulaValue> {
        // 1. Collect reachable formula cells via BFS
        val affected = LinkedHashSet<SheetCellKey>()
        val queue = ArrayDeque<SheetCellKey>()
        for (k in changedKeys) {
            if (provider.getFormula(k.sheetIndex, k.row, k.col) != null && affected.add(k)) {
                queue.add(k)
            }
            for (dep in directDependents(k.sheetIndex, k.row, k.col)) {
                if (affected.add(dep)) queue.add(dep)
            }
        }
        while (queue.isNotEmpty()) {
            val cur = queue.removeFirst()
            for (dep in directDependents(cur.sheetIndex, cur.row, cur.col)) {
                if (affected.add(dep)) queue.add(dep)
            }
        }

        // 2. Topological sort inside affected set with cycle detection
        val state = HashMap<SheetCellKey, Int>() // 0=unvisited, 1=visiting, 2=done
        val order = ArrayList<SheetCellKey>(affected.size)
        val cyclic = HashSet<SheetCellKey>()

        fun dfs(node: SheetCellKey) {
            val st = state[node] ?: 0
            if (st == 2) return
            if (st == 1) {
                cyclic.add(node)
                return
            }
            state[node] = 1
            for (dep in directDependents(node.sheetIndex, node.row, node.col)) {
                if (dep in affected) {
                    if (state[dep] == 1) {
                        cyclic.add(node)
                        cyclic.add(dep)
                    } else {
                        dfs(dep)
                    }
                }
            }
            state[node] = 2
            order.add(node)
        }

        for (node in affected) {
            if ((state[node] ?: 0) == 0) dfs(node)
        }
        order.reverse()

        // 3. Evaluate in topological order using an overlay cache for intermediate results
        val results = LinkedHashMap<SheetCellKey, FormulaValue>()
        val overlayProvider = object : FormulaCellProvider by provider {
            override fun getCellValue(sheetIndex: Int, row: Int, col: Int): FormulaValue {
                val k = SheetCellKey(sheetIndex, row, col)
                return results[k] ?: provider.getCellValue(sheetIndex, row, col)
            }
        }

        for (cell in order) {
            if (cell in cyclic) {
                results[cell] = FormulaValue.Err(FormulaError.CIRC)
                continue
            }
            val formula = provider.getFormula(cell.sheetIndex, cell.row, cell.col) ?: continue
            try {
                results[cell] = evaluate(cell.sheetIndex, formula, overlayProvider, visiting = mutableSetOf(cell))
            } catch (_: UnknownFunctionException) {
                // Keep cached value untouched
            }
        }
        return results
    }

    /** Evaluates a single formula string relative to [currentSheetIndex]. */
    fun evaluate(
        currentSheetIndex: Int,
        formula: String,
        provider: FormulaCellProvider,
        visiting: MutableSet<SheetCellKey> = HashSet(),
    ): FormulaValue {
        val expr = parseCached(formula) ?: return FormulaValue.Err(FormulaError.ERROR)
        return evalExpr(expr, currentSheetIndex, provider, visiting)
    }

    private fun parseCached(formula: String): FormulaExpr? {
        val key = formula.trim().removePrefix("=")
        compiledCache[key]?.let { return it }
        return runCatching { FormulaParser.parse(key) }.getOrNull()?.also { compiledCache[key] = it }
    }

    private fun resolveSheetIndex(sheetName: String?, fallback: Int, provider: FormulaCellProvider): Int? =
        if (sheetName == null) fallback else provider.sheetIndexByName(sheetName)

    private fun collectDeps(
        expr: FormulaExpr,
        currentSheet: Int,
        provider: FormulaCellProvider,
        refs: MutableSet<SheetCellKey>,
        ranges: MutableList<SheetRangeDep>,
    ) {
        when (expr) {
            is FormulaExpr.Literal -> {}
            is FormulaExpr.Ref -> {
                val si = resolveSheetIndex(expr.sheet, currentSheet, provider) ?: return
                refs.add(SheetCellKey(si, expr.row, expr.col))
            }
            is FormulaExpr.Range -> {
                val si = resolveSheetIndex(expr.sheet, currentSheet, provider) ?: return
                ranges.add(SheetRangeDep(si, expr.startRow, expr.startCol, expr.endRow, expr.endCol))
            }
            is FormulaExpr.Unary -> collectDeps(expr.operand, currentSheet, provider, refs, ranges)
            is FormulaExpr.Percent -> collectDeps(expr.operand, currentSheet, provider, refs, ranges)
            is FormulaExpr.Binary -> {
                collectDeps(expr.left, currentSheet, provider, refs, ranges)
                collectDeps(expr.right, currentSheet, provider, refs, ranges)
            }
            is FormulaExpr.Call -> expr.args.forEach { collectDeps(it, currentSheet, provider, refs, ranges) }
        }
    }

    private fun evalExpr(
        expr: FormulaExpr,
        currentSheet: Int,
        provider: FormulaCellProvider,
        visiting: MutableSet<SheetCellKey>,
    ): FormulaValue {
        return when (expr) {
        is FormulaExpr.Literal -> expr.value
        is FormulaExpr.Ref -> {
            val si = resolveSheetIndex(expr.sheet, currentSheet, provider)
                ?: return FormulaValue.Err(FormulaError.REF)
            val key = SheetCellKey(si, expr.row, expr.col)
            if (key in visiting) FormulaValue.Err(FormulaError.CIRC)
            else provider.getCellValue(si, expr.row, expr.col)
        }
        is FormulaExpr.Range -> {
            // Standalone range evaluates to its top-left cell
            val si = resolveSheetIndex(expr.sheet, currentSheet, provider)
                ?: return FormulaValue.Err(FormulaError.REF)
            provider.getCellValue(si, expr.startRow, expr.startCol)
        }
        is FormulaExpr.Unary -> {
            val v = evalExpr(expr.operand, currentSheet, provider, visiting)
            if (v is FormulaValue.Err) v
            else {
                val n = v.asNumber() ?: return FormulaValue.Err(FormulaError.VALUE)
                if (expr.op == "-") FormulaValue.Num(-n) else FormulaValue.Num(n)
            }
        }
        is FormulaExpr.Percent -> {
            val v = evalExpr(expr.operand, currentSheet, provider, visiting)
            if (v is FormulaValue.Err) v
            else {
                val n = v.asNumber() ?: return FormulaValue.Err(FormulaError.VALUE)
                FormulaValue.Num(n / 100.0)
            }
        }
        is FormulaExpr.Binary -> {
            val l = evalExpr(expr.left, currentSheet, provider, visiting)
            val r = evalExpr(expr.right, currentSheet, provider, visiting)
            if (l is FormulaValue.Err) return l
            if (r is FormulaValue.Err) return r
            when (expr.op) {
                "&" -> FormulaValue.Str(l.asText() + r.asText())
                "=" -> FormulaValue.Bool(FormulaFunctions.compareValues(l, r) == 0)
                "<>" -> FormulaValue.Bool(FormulaFunctions.compareValues(l, r) != 0)
                "<" -> FormulaValue.Bool(FormulaFunctions.compareValues(l, r) < 0)
                "<=" -> FormulaValue.Bool(FormulaFunctions.compareValues(l, r) <= 0)
                ">" -> FormulaValue.Bool(FormulaFunctions.compareValues(l, r) > 0)
                ">=" -> FormulaValue.Bool(FormulaFunctions.compareValues(l, r) >= 0)
                else -> {
                    val ln = l.asNumber() ?: return FormulaValue.Err(FormulaError.VALUE)
                    val rn = r.asNumber() ?: return FormulaValue.Err(FormulaError.VALUE)
                    when (expr.op) {
                        "+" -> FormulaValue.Num(ln + rn)
                        "-" -> FormulaValue.Num(ln - rn)
                        "*" -> FormulaValue.Num(ln * rn)
                        "/" -> if (rn == 0.0) FormulaValue.Err(FormulaError.DIV_ZERO) else FormulaValue.Num(ln / rn)
                        "^" -> {
                            val p = ln.pow(rn)
                            if (p.isNaN() || p.isInfinite()) FormulaValue.Err(FormulaError.NUM) else FormulaValue.Num(p)
                        }
                        else -> FormulaValue.Err(FormulaError.ERROR)
                    }
                }
            }
        }
        is FormulaExpr.Call -> FormulaFunctions.call(
            name = expr.name,
            args = expr.args,
            eval = { evalExpr(it, currentSheet, provider, visiting) },
            evalRange = { rg ->
                val si = resolveSheetIndex(rg.sheet, currentSheet, provider)
                if (si == null) {
                    listOf(listOf(FormulaValue.Err(FormulaError.REF)))
                } else {
                    val maxR = provider.sheetMaxRow(si).coerceAtLeast(0)
                    val maxC = provider.sheetMaxCol(si).coerceAtLeast(0)
                    val rEnd = if (rg.fullCol) rg.endRow.coerceAtMost(maxR) else rg.endRow
                    val cEnd = if (rg.fullRow) rg.endCol.coerceAtMost(maxC) else rg.endCol
                    val out = ArrayList<List<FormulaValue>>((rEnd - rg.startRow + 1).coerceAtLeast(0))
                    for (r in rg.startRow..rEnd) {
                        val row = ArrayList<FormulaValue>((cEnd - rg.startCol + 1).coerceAtLeast(0))
                        for (c in rg.startCol..cEnd) {
                            row.add(provider.getCellValue(si, r, c))
                        }
                        out.add(row)
                    }
                    out
                }
            },
            date1904 = provider.date1904,
            numberFormat = numberFormat,
        )
        }
    }
}
