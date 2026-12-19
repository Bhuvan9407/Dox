package com.bhuvan.dox.ui.reader.formula

import com.bhuvan.dox.ui.reader.CellRange
import com.bhuvan.dox.ui.reader.CellRef

/** Excel error codes. */
enum class FormulaError(val code: String) {
    DIV_ZERO("#DIV/0!"),
    VALUE("#VALUE!"),
    REF("#REF!"),
    NAME("#NAME?"),
    N_A("#N/A"),
    NUM("#NUM!"),
    CIRC("#CIRC!"),
    ERROR("#ERROR!");

    companion object {
        fun fromCode(code: String): FormulaError? = entries.firstOrNull { it.code.equals(code.trim(), ignoreCase = true) }
    }
}

/** Evaluated result of a formula expression. */
sealed interface FormulaValue {
    data object Empty : FormulaValue
    data class Num(val value: Double) : FormulaValue
    data class Str(val value: String) : FormulaValue
    data class Bool(val value: Boolean) : FormulaValue
    data class Err(val error: FormulaError) : FormulaValue

    fun asNumber(): Double? = when (this) {
        is Num -> value
        is Bool -> if (value) 1.0 else 0.0
        is Empty -> 0.0
        is Str -> value.trim().toDoubleOrNull()
        is Err -> null
    }

    fun asStrictNumber(): Double? = when (this) {
        is Num -> value
        else -> null
    }

    fun asText(): String = when (this) {
        is Empty -> ""
        is Num -> com.bhuvan.dox.ui.reader.NumberFormat.formatGeneral(value)
        is Str -> value
        is Bool -> if (value) "TRUE" else "FALSE"
        is Err -> error.code
    }

    fun asBool(): Boolean? = when (this) {
        is Bool -> value
        is Num -> value != 0.0
        is Empty -> false
        is Str -> when {
            value.equals("TRUE", true) -> true
            value.equals("FALSE", true) -> false
            else -> null
        }
        is Err -> null
    }
}

/** Thrown when encountering an unimplemented Excel function so cached `<v>` is preserved. */
class UnknownFunctionException(val funcName: String) : RuntimeException("Unknown function: $funcName")

/** AST nodes for Excel formulas. */
sealed interface FormulaExpr {
    data class Literal(val value: FormulaValue) : FormulaExpr
    data class Ref(val sheet: String?, val row: Int, val col: Int, val absRow: Boolean, val absCol: Boolean) : FormulaExpr {
        fun toCellRef(): CellRef = CellRef(row, col)
    }
    data class Range(
        val sheet: String?,
        val startRow: Int,
        val startCol: Int,
        val endRow: Int,
        val endCol: Int,
        val fullCol: Boolean = false,
        val fullRow: Boolean = false,
    ) : FormulaExpr {
        fun toCellRange(): CellRange = CellRange(startRow, startCol, endRow, endCol)
    }
    data class Unary(val op: String, val operand: FormulaExpr) : FormulaExpr
    data class Binary(val op: String, val left: FormulaExpr, val right: FormulaExpr) : FormulaExpr
    data class Percent(val operand: FormulaExpr) : FormulaExpr
    data class Call(val name: String, val args: List<FormulaExpr>) : FormulaExpr
}

/** Qualified cell coordinate used by the formula engine and dependency graph. */
data class SheetCellKey(val sheetIndex: Int, val row: Int, val col: Int)

/** Qualified rectangular range dependency entry (interval-based, never expanded per cell). */
data class SheetRangeDep(
    val sheetIndex: Int,
    val startRow: Int,
    val startCol: Int,
    val endRow: Int,
    val endCol: Int,
) {
    fun contains(sheetIdx: Int, row: Int, col: Int): Boolean =
        sheetIndex == sheetIdx && row in startRow..endRow && col in startCol..endCol
}
