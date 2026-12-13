package io.github.danix29.piggybank

import java.text.NumberFormat
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Currency
import java.util.Locale

val SPANISH: Locale = Locale.forLanguageTag("es-ES")
private val shortDay = DateTimeFormatter.ofPattern("d MMM", SPANISH)

fun formatMoney(minor: Long, currency: String = "EUR"): String {
    val unit = runCatching { Currency.getInstance(currency) }.getOrNull() ?: return "$minor $currency"
    return NumberFormat.getCurrencyInstance(SPANISH).apply {
        this.currency = unit
        minimumFractionDigits = unit.defaultFractionDigits
        maximumFractionDigits = unit.defaultFractionDigits
    }.format(minor.toBigDecimal().movePointLeft(unit.defaultFractionDigits))
}

fun LocalDate.short(): String = format(shortDay)

/** Accepts "12", "12,5" and "1.234,56". Returns null for anything that is not a positive amount. */
fun parseTypedAmount(text: String): Long? =
    io.github.danix29.piggybank.core.AmountParser.findAll("${text.trim()} €").singleOrNull()?.minor?.takeIf { it >= 0 }
