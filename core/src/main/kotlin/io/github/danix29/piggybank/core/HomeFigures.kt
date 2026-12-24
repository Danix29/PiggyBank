package io.github.danix29.piggybank.core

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
