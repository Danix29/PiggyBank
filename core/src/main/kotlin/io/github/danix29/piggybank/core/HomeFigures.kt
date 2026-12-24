package io.github.danix29.piggybank.core

import kotlin.math.abs

/** "Hoy", "Mañana", "En 3 días" or, for something overdue, "Hace 2 días". */
fun dueLabel(daysUntil: Long): String = when {
    daysUntil == 0L -> "Hoy"
    daysUntil == 1L -> "Mañana"
    daysUntil > 1 -> "En $daysUntil días"
    daysUntil == -1L -> "Ayer"
    else -> "Hace ${-daysUntil} días"
}

/** How much more or less [current] is than [previous], in whole percent. Null when there is nothing to compare with. */
fun percentChange(previous: Long, current: Long): Int? =
    if (previous <= 0) null else Math.round((current - previous) * 100.0 / previous).toInt()

/** The share of the income that was not spent, in whole percent, negative when more was spent than earned. */
fun savedPercent(income: Long, expense: Long): Int? = if (income <= 0) null else Math.round((income - expense) * 100.0 / income).toInt()

enum class Pace { WITHIN, CLOSE, OVER }

/** Where the month is heading: over the budget, within a tenth of it, or comfortably under. */
fun paceAgainst(budgetMinor: Long, projectedMinor: Long): Pace? = when {
    budgetMinor <= 0 -> null
    projectedMinor > budgetMinor -> Pace.OVER
    projectedMinor * 10 >= budgetMinor * 9 -> Pace.CLOSE
    else -> Pace.WITHIN
}

/** "1,2 k €" style: short amounts for the labels of a chart, where the full figure does not fit. */
fun compactMoney(minor: Long): String {
    val euros = abs(minor) / 100.0
    val sign = if (minor < 0) "-" else ""
    fun one(value: Double, unit: String) = sign + String.format(java.util.Locale.forLanguageTag("es-ES"), "%.1f", value).removeSuffix(",0") + unit + " €"
    return when {
        euros >= 1_000_000 -> one(euros / 1_000_000, " M")
        euros >= 1_000 -> one(euros / 1_000, " k")
        else -> sign + Math.round(euros) + " €"
    }
}

/** "hace 5 min", "hace 2 h", "hace 3 días": how long ago something happened, from the two instants in milliseconds. */
fun ago(thenMillis: Long, nowMillis: Long): String {
    val seconds = (nowMillis - thenMillis) / 1000
    return when {
        seconds < 60 -> "hace un momento"
        seconds < 3_600 -> "hace ${seconds / 60} min"
        seconds < 86_400 -> "hace ${seconds / 3_600} h"
        seconds < 86_400 * 2 -> "ayer"
        else -> "hace ${seconds / 86_400} días"
    }
}

/** "1 movimiento", "3 movimientos". */
fun plural(count: Int, one: String, many: String): String = "$count ${if (count == 1) one else many}"

/** An IBAN as it is read in a list: only the last four characters. */
fun maskIban(iban: String): String {
    val clean = iban.filterNot { it.isWhitespace() }
    return if (clean.length <= 4) clean else "•••• " + clean.takeLast(4)
}

/** The check of the standard (mod 97) and the length of the Spanish ones, for what is typed in an account. */
fun isValidIban(iban: String): Boolean {
    val clean = iban.filterNot { it.isWhitespace() }.uppercase()
    if (clean.length !in 15..34 || !clean.all { it.isLetterOrDigit() } || !clean[0].isLetter() || !clean[1].isLetter()) return false
    if (clean.startsWith("ES") && clean.length != 24) return false
    var rest = 0
    for (c in clean.substring(4) + clean.substring(0, 4)) {
        val digits = if (c.isDigit()) c.toString() else (c - 'A' + 10).toString()
        for (d in digits) rest = (rest * 10 + (d - '0')) % 97
    }
    return rest == 1
}
