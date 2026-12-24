package io.github.danix29.piggybank.core

import java.math.BigDecimal
import java.math.MathContext
import java.math.RoundingMode

/**
 * What can be typed in an amount field: "12,5+3", "1.234,50-34", "9,99*3" or "30/4". Same decimals as the rest of the app,
 * the usual order of operations, no parentheses. Null when it is not an operation that ends in a number.
 */
object Calc {
    private const val MAX_LENGTH = 40
    private val token = Regex("""\s*(?:([0-9][0-9.,]*)|([+\-*/x×÷]))""")

    fun isOperation(text: String): Boolean = text.trim().drop(1).any { it in "+-*/x×÷" } && text.any { it.isDigit() }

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
        val finished get() = at == tokens.size

        fun expression(): BigDecimal? {
            var left = term() ?: return null
            while (at < tokens.size) {
                val op = tokens[at] as? Char ?: return null
                if (op != '+' && op != '-') return null
                at++
                val right = term() ?: return null
                left = if (op == '+') left + right else left - right
            }
            return left
        }

        private fun term(): BigDecimal? {
            var left = factor() ?: return null
            while (at < tokens.size) {
                val op = tokens[at] as? Char ?: return null
                if (op !in "*x×/÷") break
                at++
                val right = factor() ?: return null
                left = if (op in "*x×") left * right else if (right.signum() == 0) return null else left.divide(right, MathContext(20))
            }
            return left
        }

        private fun factor(): BigDecimal? = (tokens.getOrNull(at) as? BigDecimal)?.also { at++ }
    }
}
