package io.github.danix29.piggybank

import java.text.NumberFormat
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Currency
import java.util.Locale

val SPANISH: Locale = Locale.forLanguageTag("es-ES")
private val shortDay = DateTimeFormatter.ofPattern("d MMM", SPANISH)

private class MoneyFormat(val format: NumberFormat, val decimals: Int)

/** NumberFormat is expensive to create and not thread-safe, so each thread keeps its own. */
private val formats = ThreadLocal.withInitial { HashMap<String, MoneyFormat>() }

private fun moneyFormat(currency: String): MoneyFormat? = formats.get()!!.getOrPut(currency) {
    val unit = runCatching { Currency.getInstance(currency) }.getOrNull() ?: return null
    val decimals = unit.defaultFractionDigits.coerceAtLeast(0)
    val format = NumberFormat.getCurrencyInstance(SPANISH).apply {
        this.currency = unit
        minimumFractionDigits = decimals
        maximumFractionDigits = decimals
    }
    MoneyFormat(format, decimals)
}

fun formatMoney(minor: Long, currency: String = "EUR"): String {
    val money = moneyFormat(currency) ?: return "$minor $currency"
    return money.format.format(minor.toBigDecimal().movePointLeft(money.decimals))
}

fun LocalDate.short(): String = format(shortDay)

/** Accepts "12", "12,5" and "1.234,56". Returns null for anything that is not a positive amount. */
fun parseTypedAmount(text: String): Long? =
    io.github.danix29.piggybank.core.AmountParser.findAll("${text.trim()} €").singleOrNull()?.minor?.takeIf { it >= 0 }
