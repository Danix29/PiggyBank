package io.github.danix29.piggybank.core

import kotlin.math.abs

/** What the user taught the app about one kind of notice: where the amount and the shop are, and whether it is income. */
data class ReadingTemplate(val source: Source, val pattern: String, val income: Boolean)

/**
 * Turns one example notice, with its amount and shop marked, into a pattern that reads the next ones of the same kind.
 * The pattern keeps the words around and lets every number vary. It carries no amounts and no shop names.
 */
object Templates {
    private const val MAX_PATTERN = 800
    private const val AMOUNT = """(?<amount>[-−+]?\d[\d.,]*(?:\s?(?:€|EUR|euros?|USD|US\$|\$|£|GBP))?)"""
    private const val SHOP = """(?<shop>.+?)"""
    private val digits = Regex("""\d+""")

    private fun literal(text: String): String = Regex("""\d+|\s+|[^\d\s]+""").findAll(text).joinToString("") {
        when {
            it.value[0].isDigit() -> """\d+"""
            it.value[0].isWhitespace() -> """\s+"""
            else -> Regex.escape(it.value)
        }
    }

    /** Null when the marks do not make sense or the pattern would not even read its own example. */
    fun build(source: Source, text: String, amount: IntRange, shop: IntRange?, income: Boolean): ReadingTemplate? {
        val marks = listOfNotNull(amount to AMOUNT, shop?.let { it to SHOP }).sortedBy { it.first.first }
        if (marks.zipWithNext().any { (a, b) -> a.first.last >= b.first.first }) return null
        if (marks.any { it.first.first < 0 || it.first.last >= text.length || it.first.isEmpty() }) return null
        val pattern = buildString {
            append("^")
            var from = 0
            marks.forEach { (range, group) ->
                append(literal(text.substring(from, range.first)))
                append(group)
                from = range.last + 1
            }
            append(literal(text.substring(from)))
            append("$")
        }
        if (pattern.length > MAX_PATTERN) return null
        val template = ReadingTemplate(source, pattern, income)
        val read = read(template, Notice(source, "", text, 0)) ?: return null
        val wanted = AmountParser.findAll(text.substring(amount.first, amount.last + 1) + " €").firstOrNull() ?: return null
        return template.takeIf { abs(read.amount.minor) == abs(wanted.minor) }
    }

    private class Budgeted(private val text: String, private var left: Int = STEPS) : CharSequence {
        override val length get() = text.length
        override fun get(index: Int): Char {
            check(--left >= 0) { "pattern too slow" }
            return text[index]
        }
        override fun subSequence(startIndex: Int, endIndex: Int): CharSequence = text.subSequence(startIndex, endIndex)
        override fun toString() = text
    }

    private const val STEPS = 200_000

    fun read(template: ReadingTemplate, notice: Notice): Parsed? {
        if (notice.source != template.source) return null
        // The pattern may come from a backup: a runaway one gives up after a fixed number of steps instead of freezing the listener.
        val match = runCatching { Regex(template.pattern, RegexOption.DOT_MATCHES_ALL).matchEntire(Budgeted(notice.text.trim())) }.getOrNull() ?: return null
        val raw = match.groups["amount"]?.value ?: return null
        val money = AmountParser.findAll(if (raw.any { it in "€$£" } || raw.any(Char::isLetter)) raw else "$raw €").firstOrNull() ?: return null
        if (money.minor == 0L) return null
        val magnitude = abs(money.minor)
        val shop = runCatching { match.groups["shop"]?.value }.getOrNull()?.trim().orEmpty()
        return Parsed(
            source = notice.source, amount = money.copy(minor = if (template.income) magnitude else -magnitude), concept = shop,
            kind = if (notice.source.isWallet) Kind.CARD else Kind.OTHER, at = notice.postedAt, confident = true,
        )
    }

    /** A notice with every amount marked and every other number hidden, so it can be sent to somebody without data in it. */
    fun anonymize(text: String): String {
        var from = 0
        val amounts = AmountParser.locate(text).map { it.first }
        return buildString {
            amounts.forEach { range ->
                if (range.first >= from) {
                    append(text.substring(from, range.first).replace(digits, "#"))
                    append("{importe}")
                    from = range.last + 1
                }
            }
            append(text.substring(from).replace(digits, "#"))
        }
    }

    /** The text with the amount and the shop replaced by markers and every other number by a hash, safe to share. */
    fun anonymize(text: String, amount: IntRange, shop: IntRange?): String {
        val marks = listOfNotNull(amount to "{importe}", shop?.let { it to "{comercio}" }).sortedBy { it.first.first }
        var from = 0
        return buildString {
            marks.forEach { (range, marker) ->
                append(text.substring(from, range.first).replace(digits, "#"))
                append(marker)
                from = range.last + 1
            }
            append(text.substring(from).replace(digits, "#"))
        }
    }
}
