package com.skalda.core.database

import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.round

sealed interface FormulaValue {
    data object Null : FormulaValue
    data class Text(val value: String) : FormulaValue
    data class Number(val value: Double) : FormulaValue
    data class Bool(val value: Boolean) : FormulaValue
    data class Error(val message: String) : FormulaValue
}

/**
 * Notion-2.0-compatible formula evaluator (`prop("x")`, `if`, arithmetic, comparisons,
 * `concat`, `length`, `contains`, `replace`, `format`, `toNumber`, `round`, `floor`, `ceil`, `abs`, `min`, `max`).
 */
object FormulaEngine {
    private enum class TokenKind { NUMBER, STRING, IDENT, LPAREN, RPAREN, COMMA, PLUS, MINUS, STAR, SLASH, EQ, NEQ, LT, GT, LTE, GTE, EOF }
    private data class Token(val kind: TokenKind, val text: String)

    fun evaluate(expression: String, props: Map<String, FormulaValue>): FormulaValue {
        if (expression.isBlank()) return FormulaValue.Null
        return try {
            val tokens = tokenize(expression)
            val parser = Parser(tokens, props)
            parser.parseExpr(0)
        } catch (e: Exception) {
            FormulaValue.Error(e.message ?: "Formula error")
        }
    }

    private fun tokenize(input: String): List<Token> {
        val out = mutableListOf<Token>()
        var i = 0
        while (i < input.length) {
            val c = input[i]
            when {
                c.isWhitespace() -> i++
                c == '(' -> { out.add(Token(TokenKind.LPAREN, "(")); i++ }
                c == ')' -> { out.add(Token(TokenKind.RPAREN, ")")); i++ }
                c == ',' -> { out.add(Token(TokenKind.COMMA, ",")); i++ }
                c == '+' -> { out.add(Token(TokenKind.PLUS, "+")); i++ }
                c == '-' -> { out.add(Token(TokenKind.MINUS, "-")); i++ }
                c == '*' -> { out.add(Token(TokenKind.STAR, "*")); i++ }
                c == '/' -> { out.add(Token(TokenKind.SLASH, "/")); i++ }
                c == '=' && i + 1 < input.length && input[i + 1] == '=' -> { out.add(Token(TokenKind.EQ, "==")); i += 2 }
                c == '!' && i + 1 < input.length && input[i + 1] == '=' -> { out.add(Token(TokenKind.NEQ, "!=")); i += 2 }
                c == '<' && i + 1 < input.length && input[i + 1] == '=' -> { out.add(Token(TokenKind.LTE, "<=")); i += 2 }
                c == '>' && i + 1 < input.length && input[i + 1] == '=' -> { out.add(Token(TokenKind.GTE, ">=")); i += 2 }
                c == '<' -> { out.add(Token(TokenKind.LT, "<")); i++ }
                c == '>' -> { out.add(Token(TokenKind.GT, ">")); i++ }
                c == '"' || c == '\'' -> {
                    val quote = c
                    i++
                    val sb = StringBuilder()
                    while (i < input.length && input[i] != quote) {
                        if (input[i] == '\\' && i + 1 < input.length) {
                            i++
                        }
                        sb.append(input[i])
                        i++
                    }
                    if (i < input.length) i++
                    out.add(Token(TokenKind.STRING, sb.toString()))
                }
                c.isDigit() -> {
                    val start = i
                    while (i < input.length && (input[i].isDigit() || input[i] == '.')) i++
                    out.add(Token(TokenKind.NUMBER, input.substring(start, i)))
                }
                c.isLetter() || c == '_' -> {
                    val start = i
                    while (i < input.length && (input[i].isLetterOrDigit() || input[i] == '_')) i++
                    out.add(Token(TokenKind.IDENT, input.substring(start, i)))
                }
                else -> i++
            }
        }
        out.add(Token(TokenKind.EOF, ""))
        return out
    }

    private class Parser(
        private val tokens: List<Token>,
        private val props: Map<String, FormulaValue>
    ) {
        private var pos = 0
        private fun peek(): Token = tokens.getOrElse(pos) { tokens.last() }
        private fun advance(): Token = peek().also { if (pos < tokens.size - 1) pos++ }

        fun parseExpr(minBp: Int): FormulaValue {
            var left = parsePrefix()
            while (true) {
                val op = peek()
                val bp = infixBp(op.kind)
                if (bp < minBp) break
                advance()
                val right = parseExpr(bp + 1)
                left = evalInfix(op.kind, left, right)
            }
            return left
        }

        private fun parsePrefix(): FormulaValue {
            val t = advance()
            return when (t.kind) {
                TokenKind.NUMBER -> FormulaValue.Number(t.text.toDoubleOrNull() ?: 0.0)
                TokenKind.STRING -> FormulaValue.Text(t.text)
                TokenKind.MINUS -> {
                    val v = parseExpr(50)
                    FormulaValue.Number(-(asNumber(v)))
                }
                TokenKind.LPAREN -> {
                    val inner = parseExpr(0)
                    if (peek().kind == TokenKind.RPAREN) advance()
                    inner
                }
                TokenKind.IDENT -> {
                    if (t.text == "true") return FormulaValue.Bool(true)
                    if (t.text == "false") return FormulaValue.Bool(false)
                    if (peek().kind == TokenKind.LPAREN) {
                        advance()
                        val args = mutableListOf<FormulaValue>()
                        if (peek().kind != TokenKind.RPAREN) {
                            while (true) {
                                args.add(parseExpr(0))
                                if (peek().kind == TokenKind.COMMA) advance() else break
                            }
                        }
                        if (peek().kind == TokenKind.RPAREN) advance()
                        evalCall(t.text, args)
                    } else {
                        props[t.text] ?: FormulaValue.Null
                    }
                }
                else -> FormulaValue.Null
            }
        }

        private fun infixBp(kind: TokenKind): Int = when (kind) {
            TokenKind.EQ, TokenKind.NEQ, TokenKind.LT, TokenKind.GT, TokenKind.LTE, TokenKind.GTE -> 10
            TokenKind.PLUS, TokenKind.MINUS -> 20
            TokenKind.STAR, TokenKind.SLASH -> 30
            else -> -1
        }

        private fun evalInfix(kind: TokenKind, l: FormulaValue, r: FormulaValue): FormulaValue = when (kind) {
            TokenKind.PLUS -> if (l is FormulaValue.Text || r is FormulaValue.Text) {
                FormulaValue.Text(asText(l) + asText(r))
            } else {
                FormulaValue.Number(asNumber(l) + asNumber(r))
            }
            TokenKind.MINUS -> FormulaValue.Number(asNumber(l) - asNumber(r))
            TokenKind.STAR -> FormulaValue.Number(asNumber(l) * asNumber(r))
            TokenKind.SLASH -> {
                val denom = asNumber(r)
                if (denom == 0.0) FormulaValue.Error("Division by zero") else FormulaValue.Number(asNumber(l) / denom)
            }
            TokenKind.EQ -> FormulaValue.Bool(asText(l) == asText(r))
            TokenKind.NEQ -> FormulaValue.Bool(asText(l) != asText(r))
            TokenKind.LT -> FormulaValue.Bool(asNumber(l) < asNumber(r))
            TokenKind.GT -> FormulaValue.Bool(asNumber(l) > asNumber(r))
            TokenKind.LTE -> FormulaValue.Bool(asNumber(l) <= asNumber(r))
            TokenKind.GTE -> FormulaValue.Bool(asNumber(l) >= asNumber(r))
            else -> FormulaValue.Null
        }

        private fun evalCall(name: String, args: List<FormulaValue>): FormulaValue = when (name) {
            "prop" -> props[asText(args.getOrNull(0) ?: FormulaValue.Null)] ?: FormulaValue.Null
            "if" -> if (asBool(args.getOrNull(0) ?: FormulaValue.Null)) args.getOrElse(1) { FormulaValue.Null } else args.getOrElse(2) { FormulaValue.Null }
            "concat" -> FormulaValue.Text(args.joinToString("") { asText(it) })
            "length" -> FormulaValue.Number(asText(args.getOrNull(0) ?: FormulaValue.Null).length.toDouble())
            "contains" -> FormulaValue.Bool(asText(args.getOrNull(0) ?: FormulaValue.Null).contains(asText(args.getOrNull(1) ?: FormulaValue.Null)))
            "replace" -> FormulaValue.Text(asText(args.getOrNull(0) ?: FormulaValue.Null).replace(asText(args.getOrNull(1) ?: FormulaValue.Null), asText(args.getOrNull(2) ?: FormulaValue.Null)))
            "format" -> FormulaValue.Text(asText(args.getOrNull(0) ?: FormulaValue.Null))
            "toNumber" -> FormulaValue.Number(asNumber(args.getOrNull(0) ?: FormulaValue.Null))
            "round" -> FormulaValue.Number(round(asNumber(args.getOrNull(0) ?: FormulaValue.Null)))
            "floor" -> FormulaValue.Number(floor(asNumber(args.getOrNull(0) ?: FormulaValue.Null)))
            "ceil" -> FormulaValue.Number(ceil(asNumber(args.getOrNull(0) ?: FormulaValue.Null)))
            "abs" -> FormulaValue.Number(abs(asNumber(args.getOrNull(0) ?: FormulaValue.Null)))
            "min" -> FormulaValue.Number(min(asNumber(args.getOrNull(0) ?: FormulaValue.Null), asNumber(args.getOrNull(1) ?: FormulaValue.Null)))
            "max" -> FormulaValue.Number(max(asNumber(args.getOrNull(0) ?: FormulaValue.Null), asNumber(args.getOrNull(1) ?: FormulaValue.Null)))
            else -> FormulaValue.Error("Unknown function: $name")
        }

        private fun asText(v: FormulaValue): String = when (v) {
            FormulaValue.Null -> ""
            is FormulaValue.Text -> v.value
            is FormulaValue.Number -> if (v.value % 1.0 == 0.0) v.value.toLong().toString() else v.value.toString()
            is FormulaValue.Bool -> v.value.toString()
            is FormulaValue.Error -> v.message
        }

        private fun asNumber(v: FormulaValue): Double = when (v) {
            is FormulaValue.Number -> v.value
            is FormulaValue.Text -> DatabaseNumberFormat.tryParseFlexibleNumber(v.value) ?: 0.0
            is FormulaValue.Bool -> if (v.value) 1.0 else 0.0
            else -> 0.0
        }

        private fun asBool(v: FormulaValue): Boolean = when (v) {
            is FormulaValue.Bool -> v.value
            is FormulaValue.Number -> v.value != 0.0
            is FormulaValue.Text -> v.value.isNotEmpty()
            else -> false
        }
    }
}
