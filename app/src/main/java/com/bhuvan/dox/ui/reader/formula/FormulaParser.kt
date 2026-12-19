package com.bhuvan.dox.ui.reader.formula

import com.bhuvan.dox.ui.reader.CellRef
import kotlin.math.max
import kotlin.math.min

/** Token types emitted by [FormulaTokenizer]. */
enum class TokenType {
    NUMBER, STRING, BOOL, ERROR, IDENT, SHEET_PREFIX,
    PLUS, MINUS, STAR, SLASH, CARET, AMP, PERCENT,
    EQ, NEQ, LT, LTE, GT, GTE,
    LPAREN, RPAREN, COMMA, COLON, BANG, EOF,
}

data class Token(val type: TokenType, val text: String, val pos: Int)

/** Lexical analyzer for Excel formulas (leading `=` is optional). */
object FormulaTokenizer {
    fun tokenize(input: String): List<Token> {
        val src = input.trim().removePrefix("=")
        val tokens = ArrayList<Token>(src.length / 2 + 4)
        var i = 0
        val n = src.length
        while (i < n) {
            val ch = src[i]
            when {
                ch.isWhitespace() -> i++
                ch == '(' -> { tokens.add(Token(TokenType.LPAREN, "(", i)); i++ }
                ch == ')' -> { tokens.add(Token(TokenType.RPAREN, ")", i)); i++ }
                ch == ',' -> { tokens.add(Token(TokenType.COMMA, ",", i)); i++ }
                ch == ':' -> { tokens.add(Token(TokenType.COLON, ":", i)); i++ }
                ch == '!' -> { tokens.add(Token(TokenType.BANG, "!", i)); i++ }
                ch == '+' -> { tokens.add(Token(TokenType.PLUS, "+", i)); i++ }
                ch == '-' -> { tokens.add(Token(TokenType.MINUS, "-", i)); i++ }
                ch == '*' -> { tokens.add(Token(TokenType.STAR, "*", i)); i++ }
                ch == '/' -> { tokens.add(Token(TokenType.SLASH, "/", i)); i++ }
                ch == '^' -> { tokens.add(Token(TokenType.CARET, "^", i)); i++ }
                ch == '&' -> { tokens.add(Token(TokenType.AMP, "&", i)); i++ }
                ch == '%' -> { tokens.add(Token(TokenType.PERCENT, "%", i)); i++ }
                ch == '=' -> { tokens.add(Token(TokenType.EQ, "=", i)); i++ }
                ch == '<' -> {
                    if (i + 1 < n && src[i + 1] == '>') { tokens.add(Token(TokenType.NEQ, "<>", i)); i += 2 }
                    else if (i + 1 < n && src[i + 1] == '=') { tokens.add(Token(TokenType.LTE, "<=", i)); i += 2 }
                    else { tokens.add(Token(TokenType.LT, "<", i)); i++ }
                }
                ch == '>' -> {
                    if (i + 1 < n && src[i + 1] == '=') { tokens.add(Token(TokenType.GTE, ">=", i)); i += 2 }
                    else { tokens.add(Token(TokenType.GT, ">", i)); i++ }
                }
                ch == '"' -> {
                    val start = i
                    i++
                    val sb = StringBuilder()
                    while (i < n) {
                        val q = src[i]
                        if (q == '"') {
                            if (i + 1 < n && src[i + 1] == '"') {
                                sb.append('"')
                                i += 2
                            } else {
                                i++
                                break
                            }
                        } else {
                            sb.append(q)
                            i++
                        }
                    }
                    tokens.add(Token(TokenType.STRING, sb.toString(), start))
                }
                ch == '\'' -> {
                    val start = i
                    i++
                    val sb = StringBuilder()
                    while (i < n) {
                        val q = src[i]
                        if (q == '\'') {
                            if (i + 1 < n && src[i + 1] == '\'') {
                                sb.append('\'')
                                i += 2
                            } else {
                                i++
                                break
                            }
                        } else {
                            sb.append(q)
                            i++
                        }
                    }
                    tokens.add(Token(TokenType.SHEET_PREFIX, sb.toString(), start))
                }
                ch == '#' -> {
                    val start = i
                    i++
                    while (i < n && (src[i].isLetterOrDigit() || src[i] == '/' || src[i] == '!' || src[i] == '?')) {
                        val c = src[i]
                        i++
                        if (c == '!' || c == '?') break
                    }
                    tokens.add(Token(TokenType.ERROR, src.substring(start, i), start))
                }
                ch.isDigit() || (ch == '.' && i + 1 < n && src[i + 1].isDigit()) -> {
                    val start = i
                    while (i < n && (src[i].isDigit() || src[i] == '.')) i++
                    if (i < n && (src[i] == 'E' || src[i] == 'e')) {
                        val expSave = i
                        i++
                        if (i < n && (src[i] == '+' || src[i] == '-')) i++
                        if (i < n && src[i].isDigit()) {
                            while (i < n && src[i].isDigit()) i++
                        } else {
                            i = expSave
                        }
                    }
                    tokens.add(Token(TokenType.NUMBER, src.substring(start, i), start))
                }
                ch.isLetter() || ch == '_' || ch == '$' -> {
                    val start = i
                    i++
                    while (i < n && (src[i].isLetterOrDigit() || src[i] == '_' || src[i] == '.' || src[i] == '$')) i++
                    val raw = src.substring(start, i)
                    when {
                        raw.equals("TRUE", ignoreCase = true) -> tokens.add(Token(TokenType.BOOL, "TRUE", start))
                        raw.equals("FALSE", ignoreCase = true) -> tokens.add(Token(TokenType.BOOL, "FALSE", start))
                        else -> tokens.add(Token(TokenType.IDENT, raw, start))
                    }
                }
                else -> i++
            }
        }
        tokens.add(Token(TokenType.EOF, "", n))
        return tokens
    }
}

/** Recursive-descent parser turning tokens into a [FormulaExpr] AST. */
class FormulaParser(private val tokens: List<Token>) {
    private var pos = 0

    private fun peek(offset: Int = 0): Token =
        tokens.getOrElse(pos + offset) { tokens.last() }

    private fun advance(): Token = peek().also { if (pos < tokens.lastIndex) pos++ }

    private fun match(type: TokenType): Boolean =
        if (peek().type == type) { advance(); true } else false

    fun parse(): FormulaExpr {
        if (peek().type == TokenType.EOF) return FormulaExpr.Literal(FormulaValue.Empty)
        val expr = parseComparison()
        if (peek().type != TokenType.EOF) {
            throw IllegalArgumentException("Unexpected token '${peek().text}'")
        }
        return expr
    }

    private fun parseComparison(): FormulaExpr {
        var left = parseConcat()
        while (true) {
            val t = peek()
            if (t.type in arrayOf(TokenType.EQ, TokenType.NEQ, TokenType.LT, TokenType.LTE, TokenType.GT, TokenType.GTE)) {
                advance()
                left = FormulaExpr.Binary(t.text, left, parseConcat())
            } else break
        }
        return left
    }

    private fun parseConcat(): FormulaExpr {
        var left = parseAdditive()
        while (match(TokenType.AMP)) {
            left = FormulaExpr.Binary("&", left, parseAdditive())
        }
        return left
    }

    private fun parseAdditive(): FormulaExpr {
        var left = parseMultiplicative()
        while (true) {
            val t = peek()
            if (t.type == TokenType.PLUS || t.type == TokenType.MINUS) {
                advance()
                left = FormulaExpr.Binary(t.text, left, parseMultiplicative())
            } else break
        }
        return left
    }

    private fun parseMultiplicative(): FormulaExpr {
        var left = parsePower()
        while (true) {
            val t = peek()
            if (t.type == TokenType.STAR || t.type == TokenType.SLASH) {
                advance()
                left = FormulaExpr.Binary(t.text, left, parsePower())
            } else break
        }
        return left
    }

    private fun parsePower(): FormulaExpr {
        val left = parseUnary()
        return if (match(TokenType.CARET)) {
            FormulaExpr.Binary("^", left, parsePower())
        } else {
            left
        }
    }

    private fun parseUnary(): FormulaExpr {
        val t = peek()
        if (t.type == TokenType.PLUS || t.type == TokenType.MINUS) {
            advance()
            return FormulaExpr.Unary(t.text, parseUnary())
        }
        return parsePostfix()
    }

    private fun parsePostfix(): FormulaExpr {
        var expr = parsePrimary()
        while (match(TokenType.PERCENT)) {
            expr = FormulaExpr.Percent(expr)
        }
        return expr
    }

    private fun parsePrimary(): FormulaExpr {
        val t = peek()
        return when (t.type) {
            TokenType.NUMBER -> {
                advance()
                FormulaExpr.Literal(FormulaValue.Num(t.text.toDoubleOrNull() ?: Double.NaN))
            }
            TokenType.STRING -> {
                advance()
                FormulaExpr.Literal(FormulaValue.Str(t.text))
            }
            TokenType.BOOL -> {
                advance()
                FormulaExpr.Literal(FormulaValue.Bool(t.text.equals("TRUE", ignoreCase = true)))
            }
            TokenType.ERROR -> {
                advance()
                FormulaExpr.Literal(FormulaValue.Err(FormulaError.fromCode(t.text) ?: FormulaError.ERROR))
            }
            TokenType.LPAREN -> {
                advance()
                val inner = parseComparison()
                if (!match(TokenType.RPAREN)) throw IllegalArgumentException("Missing ')'")
                inner
            }
            TokenType.SHEET_PREFIX -> {
                val sheetName = advance().text
                if (!match(TokenType.BANG)) throw IllegalArgumentException("Expected '!' after sheet name")
                parseRefOrRange(sheetName)
            }
            TokenType.IDENT -> {
                // Sheet qualifier without quotes: Sheet2!A1 or Sheet2!A1:B5
                if (peek(1).type == TokenType.BANG) {
                    val sheetName = advance().text
                    advance() // consume '!'
                    parseRefOrRange(sheetName)
                } else if (peek(1).type == TokenType.LPAREN) {
                    val name = advance().text.uppercase()
                    advance() // consume '('
                    val args = ArrayList<FormulaExpr>()
                    if (!match(TokenType.RPAREN)) {
                        do {
                            if (peek().type == TokenType.COMMA || peek().type == TokenType.RPAREN) {
                                args.add(FormulaExpr.Literal(FormulaValue.Empty))
                            } else {
                                args.add(parseComparison())
                            }
                        } while (match(TokenType.COMMA))
                        if (!match(TokenType.RPAREN)) throw IllegalArgumentException("Missing ')' in call to $name")
                    }
                    FormulaExpr.Call(name, args)
                } else {
                    parseRefOrRange(null)
                }
            }
            else -> throw IllegalArgumentException("Unexpected token '${t.text}'")
        }
    }

    private fun parseRefOrRange(sheet: String?): FormulaExpr {
        val firstTok = advance()
        val firstText = firstTok.text

        // Check for column-only range like A:C or $A:$C
        if (match(TokenType.COLON)) {
            val secondText = advance().text
            val aRef = parseSingleCellRef(firstText)
            val bRef = parseSingleCellRef(secondText)
            if (aRef != null && bRef != null) {
                return FormulaExpr.Range(
                    sheet = sheet,
                    startRow = min(aRef.row, bRef.row),
                    startCol = min(aRef.col, bRef.col),
                    endRow = max(aRef.row, bRef.row),
                    endCol = max(aRef.col, bRef.col),
                )
            }
            val aCol = parseColOnly(firstText)
            val bCol = parseColOnly(secondText)
            if (aCol >= 0 && bCol >= 0) {
                return FormulaExpr.Range(
                    sheet = sheet,
                    startRow = 0,
                    startCol = min(aCol, bCol),
                    endRow = 1_048_575,
                    endCol = max(aCol, bCol),
                    fullCol = true,
                )
            }
            val aRow = parseRowOnly(firstText)
            val bRow = parseRowOnly(secondText)
            if (aRow >= 0 && bRow >= 0) {
                return FormulaExpr.Range(
                    sheet = sheet,
                    startRow = min(aRow, bRow),
                    startCol = 0,
                    endRow = max(aRow, bRow),
                    endCol = 16_383,
                    fullRow = true,
                )
            }
            throw IllegalArgumentException("Invalid range '$firstText:$secondText'")
        }

        val single = parseSingleCellRef(firstText)
            ?: throw IllegalArgumentException("Unknown reference or name '$firstText'")
        return single.copy(sheet = sheet)
    }

    private fun parseSingleCellRef(raw: String): FormulaExpr.Ref? {
        var i = 0
        var absCol = false
        if (i < raw.length && raw[i] == '$') { absCol = true; i++ }
        val colStart = i
        while (i < raw.length && raw[i].isLetter()) i++
        val colLen = i - colStart
        var absRow = false
        if (i < raw.length && raw[i] == '$') { absRow = true; i++ }
        val rowStart = i
        while (i < raw.length && raw[i].isDigit()) i++
        val rowLen = i - rowStart
        if (i != raw.length || colLen !in 1..3 || rowLen !in 1..7) return null
        val col = CellRef.lettersToCol(raw.substring(colStart, colStart + colLen))
        val row = raw.substring(rowStart, rowStart + rowLen).toIntOrNull()?.minus(1) ?: return null
        if (col !in 0..16_383 || row !in 0..1_048_575) return null
        return FormulaExpr.Ref(null, row, col, absRow, absCol)
    }

    private fun parseColOnly(raw: String): Int {
        val clean = raw.removePrefix("$")
        if (clean.isEmpty() || clean.length > 3 || !clean.all { it.isLetter() }) return -1
        return CellRef.lettersToCol(clean).takeIf { it in 0..16_383 } ?: -1
    }

    private fun parseRowOnly(raw: String): Int {
        val clean = raw.removePrefix("$")
        if (clean.isEmpty() || !clean.all { it.isDigit() }) return -1
        return clean.toIntOrNull()?.minus(1)?.takeIf { it in 0..1_048_575 } ?: -1
    }

    companion object {
        fun parse(formula: String): FormulaExpr = FormulaParser(FormulaTokenizer.tokenize(formula)).parse()
    }
}
