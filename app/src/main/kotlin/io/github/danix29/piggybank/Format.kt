package io.github.danix29.piggybank

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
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

/** Hides every amount on screen for the moments when somebody else may look. Read while drawing, so the screen follows it. */
object Discreet {
    var on by mutableStateOf(false)
    const val MASK = "•••• €"
}

fun formatMoney(minor: Long, currency: String = "EUR"): String = if (Discreet.on) Discreet.MASK else formatMoneyPlain(minor, currency)

/**
 * The amount whatever the discreet mode says. For a text the user asked to carry amounts, like the alerts: that choice has its
 * own switch ("alerts without amounts"), and masking them here would send a notification that says nothing.
 */
fun formatMoneyPlain(minor: Long, currency: String = "EUR"): String {
    val money = moneyFormat(currency) ?: return "$minor $currency"
    return money.format.format(minor.toBigDecimal().movePointLeft(money.decimals))
}

private val percent = ThreadLocal.withInitial {
    NumberFormat.getPercentInstance(SPANISH).apply { minimumFractionDigits = 2; maximumFractionDigits = 2 }
}

/** "+1,25 %". The sign is always there, because color alone does not tell everybody a gain from a loss. */
fun formatChange(percentage: Double): String = if (!percentage.isFinite()) "—" else (if (percentage > 0) "+" else "") + percent.get()!!.format(percentage / 100)

/** What a screen reader says: "12 euros con 34 céntimos", with its sign in words. */
fun spokenMoney(minor: Long, currency: String = "EUR"): String {
    if (Discreet.on) return "importe oculto"
    val abs = kotlin.math.abs(minor)
    val unit = runCatching { Currency.getInstance(currency).defaultFractionDigits }.getOrDefault(2).coerceAtLeast(0)
    val sign = if (minor < 0) "menos " else ""
    val name = if (currency == "EUR") "euros" else currency
    if (unit == 0) return "$sign$abs $name"
    val factor = Math.pow(10.0, unit.toDouble()).toLong()
    val whole = abs / factor
    val rest = abs % factor
    if (whole == 0L && currency == "EUR") return "$sign$rest céntimos"
    return if (rest == 0L) "$sign$whole $name" else "$sign$whole $name con $rest ${if (currency == "EUR") "céntimos" else "decimales"}"
}

fun formatSigned(minor: Long): String = (if (minor > 0) "+" else "") + formatMoney(minor)

/** As many decimals as the units have, up to eight. */
fun formatUnits(units: Double): String = unitsFormat.get()!!.format(units)

private val unitsFormat = ThreadLocal.withInitial {
    NumberFormat.getNumberInstance(SPANISH).apply { maximumFractionDigits = 8; isGroupingUsed = false }
}

/** What a payment in another currency is about worth in euro cents, until the bank says the exact figure. */
fun estimateEuroMinor(minor: Long, currency: String, rate: Double): Long? {
    val digits = runCatching { Currency.getInstance(currency).defaultFractionDigits }.getOrNull()?.coerceAtLeast(0) ?: return null
    if (!rate.isFinite() || rate <= 0) return null
    return Math.round(minor / Math.pow(10.0, digits.toDouble()) * rate * 100)
}

fun LocalDate.short(): String = format(shortDay)

private val shortDayYear = DateTimeFormatter.ofPattern("d MMM yyyy", SPANISH)

/** As [short], plus the year when it is not the one of [today]: "3 abr" is ambiguous in a list that goes back years. */
fun LocalDate.short(today: LocalDate): String = if (year == today.year) short() else format(shortDayYear)

/** Accepts "12", "12,5" and "1.234,56". Returns null for anything that is not a positive amount. */
fun parseTypedAmount(text: String): Long? {
    if (io.github.danix29.piggybank.core.Calc.isOperation(text)) return io.github.danix29.piggybank.core.Calc.evalMinor(text)?.takeIf { it >= 0 }
    return io.github.danix29.piggybank.core.AmountParser.findAll("${text.trim()} €").singleOrNull()?.minor?.takeIf { it >= 0 }
}
