package io.github.danix29.piggybank.core

import java.math.BigDecimal
import java.math.MathContext
import java.math.RoundingMode

/**
 * What can be typed in an amount field: "12,5+3", "1.234,50-34", "9,99*3", "30/4", "(12+8)*3" or "200-10%". Same decimals as the
 * rest of the app and the usual order of operations. A percentage after + or - is a share of the left side ("50+10%" is 55); after
 * a product it is a fraction ("80*25%" is 20). Null when it is not an operation that ends in a number.
 */
object Calc {
    private const val MAX_LENGTH = 40
    private const val MAX_DEPTH = 8
    private val token = Regex("""\s*(?:([0-9][0-9.,]*)|([+\-*/x×÷()%]))""")

    fun isOperation(text: String): Boolean = text.trim().drop(1).any { it in "+-*/x×÷%)" } && text.any { it.isDigit() }

    /** The result in cents, rounded half up. */
    fun evalMinor(text: String): Long? {
        val source = text.trim()
        if (source.isEmpty() || source.length > MAX_LENGTH) return null
        val tokens = mutableListOf<Any>()
        var at = 0
        while (at < source.length) {
            val match = token.matchAt(source, at) ?: return null
            match.groups[1]?.let { tokens += number(it.value) ?: return null } ?: tokens.add(match.groupValues[2].single())
            at = match.range.last + 1
        }
        val parser = Parser(tokens)
        val result = runCatching { parser.expression() }.getOrNull() ?: return null
        if (!parser.finished) return null
        return runCatching { result.movePointRight(2).setScale(0, RoundingMode.HALF_UP).longValueExact() }.getOrNull()
    }

    private fun number(raw: String): BigDecimal? = AmountParser.findAll("$raw €").singleOrNull()?.minor?.let { BigDecimal(it).movePointLeft(2) }

    private class Parser(private val tokens: List<Any>) {
        private var at = 0
        private var depth = 0
        /** The last term was only a percentage: "10%" in "50+10%". */
        private var barePercent = false
        val finished get() = at == tokens.size

        fun expression(): BigDecimal? {
            var left = term() ?: return null
            while (at < tokens.size) {
                val op = tokens[at] as? Char ?: return null
                if (op != '+' && op != '-') break
                at++
                var right = term() ?: return null
                if (barePercent) right = left * right
                left = if (op == '+') left + right else left - right
            }
            return left
        }

        private fun term(): BigDecimal? {
            var left = factor() ?: return null
            var bare = barePercent
            while (at < tokens.size) {
                val op = tokens[at] as? Char ?: return null
                if (op !in "*x×/÷") break
                bare = false
                at++
                val right = factor() ?: return null
                left = if (op in "*x×") left * right else if (right.signum() == 0) return null else left.divide(right, MathContext(20))
            }
            barePercent = bare
            return left
        }

        private fun factor(): BigDecimal? {
            barePercent = false
            return when (val next = tokens.getOrNull(at)) {
                is BigDecimal -> {
                    at++
                    if (tokens.getOrNull(at) == '%') { at++; barePercent = true; next.movePointLeft(2) } else next
                }
                '-' -> { at++; factor()?.negate() }
                '(' -> {
                    if (++depth > MAX_DEPTH) return null
                    at++
                    val inner = expression() ?: return null
                    if (tokens.getOrNull(at) != ')') return null
                    at++
                    depth--
                    barePercent = false
                    inner
                }
                else -> null
            }
        }
    }
}
