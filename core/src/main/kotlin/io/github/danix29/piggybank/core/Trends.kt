package io.github.danix29.piggybank.core

import java.time.LocalDate
import java.time.YearMonth

/** Same counting rules as [summarize]: the days of a month always add up to its summary. */
data class DayTotal(val income: Long, val expense: Long) {
    val net: Long get() = income - expense
}

/** Only days with movements are present. */
fun dailyTotals(lines: List<LedgerLine>, month: YearMonth): Map<LocalDate, DayTotal> =
    lines.filter { !it.internal && !it.pending && YearMonth.from(it.date) == month }.groupBy { it.date }
        .mapValues { (_, day) -> summarize(day, month).let { DayTotal(it.income, it.expense) } }

data class MonthPoint(val month: YearMonth, val income: Long, val expense: Long) {
    val net: Long get() = income - expense
}

/** [count] consecutive months ending in [last], including the empty ones. */
fun monthlySeries(lines: List<LedgerLine>, last: YearMonth, count: Int): List<MonthPoint> {
    val byMonth = lines.groupBy { YearMonth.from(it.date) }
    return (count - 1L downTo 0L).map { back ->
        val month = last.minusMonths(back)
        val summary = summarize(byMonth[month].orEmpty(), month)
        MonthPoint(month, summary.income, summary.expense)
    }
}

/** Running total of expenses for each day from 1 to [untilDay]. */
fun cumulativeSpending(lines: List<LedgerLine>, month: YearMonth, untilDay: Int): List<Long> {
    val days = dailyTotals(lines, month)
    return (1..minOf(untilDay, month.lengthOfMonth())).runningFold(0L) { total, day ->
        total + (days[month.atDay(day)]?.expense ?: 0)
    }.drop(1)
}

/**
 * Spending expected by the end of the month: the same pace until then, plus the payments already known to come.
 * [spentSoFar] should leave out the recurring payments, or a rent paid on the first day would be repeated every day.
 */
fun projectMonthExpense(spentSoFar: Long, dayOfMonth: Int, daysInMonth: Int, upcomingRecurringMinor: Long): Long {
    val spent = spentSoFar.coerceAtLeast(0)
    val day = dayOfMonth.coerceIn(1, daysInMonth)
    return spent + spent * (daysInMonth - day) / day + upcomingRecurringMinor.coerceAtLeast(0)
}

/** What the [payments] will charge from [from] to the end of its month, each one as many times as it falls. */
fun upcomingInMonth(payments: List<Recurring>, from: LocalDate): Long {
    val end = YearMonth.from(from).atEndOfMonth()
    return payments.sumOf { p ->
        p.amountMinor * generateSequence(p.nextDue) { nextDate(it, p.frequency, p.anchorDay) }.takeWhile { it <= end }.count { it >= from }
    }
}

/** Top of an axis: 1, 2 or 5 times a power of ten, never below the data. */
fun niceCeiling(maxMinor: Long): Long {
    var step = 10_00L
    while (true) {
        for (factor in longArrayOf(1, 2, 5)) if (maxMinor <= step * factor) return step * factor
        if (step > Long.MAX_VALUE / 50) return maxMinor
        step *= 10
    }
}
