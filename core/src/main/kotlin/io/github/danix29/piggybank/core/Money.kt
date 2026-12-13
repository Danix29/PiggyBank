package io.github.danix29.piggybank.core

import java.math.BigDecimal

/** Amount in the smallest unit of its currency (cents for EUR, whole yen for JPY). */
data class Money(val minor: Long, val currency: String = "EUR")

object AmountParser {
    private const val CURRENCY = """€|EUR\b|euros?\b|US\$|\$|USD\b|£|GBP\b|¥|JPY\b|CHF\b"""
    private const val NUMBER = """\d{1,3}(?:[.,]\d{3})+(?:[.,]\d{1,2})?|\d+(?:[.,]\d{1,2})?"""
    private val amount = Regex(
        """(?<![\w.,])([-−+]?)\s?($CURRENCY)?\s?([-−]?)($NUMBER)(?!\d)\s?($CURRENCY)?""",
        RegexOption.IGNORE_CASE,
    )
    private val spaces = Regex("[   ]")
    private val noDecimals = setOf("JPY")

    fun findAll(text: String): List<Money> = locate(text).map { it.second }

    internal fun locate(text: String): List<Pair<IntRange, Money>> =
        amount.findAll(text.replace(spaces, " ")).mapNotNull { match ->
            val (sign, before, innerSign, number, after) = match.destructured
            val symbol = before.ifEmpty { after }
            if (symbol.isEmpty()) return@mapNotNull null
            val currency = currencyOf(symbol)
            val minor = toMinor(number, currency) ?: return@mapNotNull null
            val negative = sign in MINUS || innerSign in MINUS
            match.range to Money(if (negative) -minor else minor, currency)
        }.toList()

    private val MINUS = setOf("-", "−")

    private fun currencyOf(symbol: String) = when (symbol.uppercase()) {
        "$", "US$", "USD" -> "USD"
        "£", "GBP" -> "GBP"
        "¥", "JPY" -> "JPY"
        "CHF" -> "CHF"
        else -> "EUR"
    }

    private fun toMinor(number: String, currency: String): Long? {
        val separator = number.indexOfLast { it == '.' || it == ',' }
        val hasDecimals = separator >= 0 && number.length - separator - 1 in 1..2
        val whole = (if (hasDecimals) number.take(separator) else number).filter(Char::isDigit)
        val decimals = if (hasDecimals) number.substring(separator + 1) else "0"
        val scale = if (currency in noDecimals) 0 else 2
        return runCatching {
            BigDecimal("$whole.$decimals").movePointRight(scale).longValueExact()
        }.getOrNull()
    }
}
