package io.github.danix29.piggybank.core

import java.time.DayOfWeek
import java.time.LocalDate
import java.time.YearMonth
import kotlin.math.abs

private fun LedgerLine.isSpending() = amountMinor < 0 && !internal && !pending && !refund

/** Days in a row, counting back from [today], on which nothing was spent. Today counts while nothing has been spent on it. */
fun noSpendStreak(lines: List<LedgerLine>, today: LocalDate): Int {
    val spent = lines.filter { it.isSpending() }.mapTo(HashSet()) { it.date }
    val first = lines.minOfOrNull { it.date } ?: return 0
    var day = if (today in spent) return 0 else today
    var streak = 0
    while (day >= first && day !in spent) { streak++; day = day.minusDays(1) }
    return streak
}

/** The longest run of days without spending inside [month], up to [untilDay]. */
fun longestNoSpendRun(lines: List<LedgerLine>, month: YearMonth, untilDay: Int = month.lengthOfMonth()): Int {
    val spent = lines.filter { it.isSpending() && YearMonth.from(it.date) == month }.mapTo(HashSet()) { it.date.dayOfMonth }
    var best = 0
    var run = 0
    for (d in 1..untilDay.coerceIn(0, month.lengthOfMonth())) if (d in spent) run = 0 else best = maxOf(best, ++run)
    return best
}

/** Share of the spending of [month] made on Saturday and Sunday, in whole percent. Null without spending. */
fun weekendSharePercent(lines: List<LedgerLine>, month: YearMonth): Int? {
    val spending = lines.filter { it.isSpending() && YearMonth.from(it.date) == month }
    val total = spending.sumOf { -it.amountMinor }
    if (total <= 0) return null
    val weekend = spending.filter { it.date.dayOfWeek == DayOfWeek.SATURDAY || it.date.dayOfWeek == DayOfWeek.SUNDAY }.sumOf { -it.amountMinor }
    return Math.round(weekend * 100.0 / total).toInt()
}

/** Mean and median payment of [month], in minor units. Null without spending. */
data class Tickets(val count: Int, val average: Long, val median: Long)

fun tickets(lines: List<LedgerLine>, month: YearMonth): Tickets? {
    val amounts = lines.filter { it.isSpending() && YearMonth.from(it.date) == month }.map { -it.amountMinor }.sorted()
    if (amounts.isEmpty()) return null
    val mid = amounts.size / 2
    val median = if (amounts.size % 2 == 1) amounts[mid] else (amounts[mid - 1] + amounts[mid]) / 2
    return Tickets(amounts.size, amounts.sum() / amounts.size, median)
}

/** What was spent per month on average in the [count] full months before [current]. Months without any spending count as zero. */
fun rollingAverageExpense(series: List<MonthPoint>, current: YearMonth, count: Int): Long? {
    val previous = series.filter { it.month < current }.takeLast(count)
    return if (previous.isEmpty()) null else previous.sumOf { it.expense } / previous.size
}

/** Percentages that always add up to 100 (largest remainder), in the order of [values]. Empty or all zero gives zeros. */
fun sharesOf(values: List<Long>): List<Int> {
    val total = values.sumOf { it.coerceAtLeast(0) }
    if (total <= 0) return values.map { 0 }
    val exact = values.map { it.coerceAtLeast(0) * 100.0 / total }
    val shares = exact.map { it.toInt() }.toMutableList()
    var left = 100 - shares.sum()
    exact.withIndex().sortedByDescending { it.value - it.value.toInt() }.forEach { if (left > 0) { shares[it.index]++; left-- } }
    return shares
}

/** The category that grew the most and the one that fell the most between two periods. */
data class Movers(val rise: CategoryChange?, val fall: CategoryChange?)

fun biggestMovers(changes: List<CategoryChange>): Movers =
    Movers(changes.filter { it.delta > 0 }.maxByOrNull { it.delta }, changes.filter { it.delta < 0 }.minByOrNull { it.delta })

/** Months in a row, ending at the last one of [series], in which less was spent than earned. */
fun savingMonthsInARow(series: List<MonthPoint>): Int = series.asReversed().takeWhile { it.income > 0 && it.expense < it.income }.size

/** The month with the highest and the lowest net result. Null when there are no months with movements. */
data class Extremes(val best: MonthPoint, val worst: MonthPoint)

fun extremes(series: List<MonthPoint>): Extremes? {
    val used = series.filter { it.income != 0L || it.expense != 0L }
    return if (used.isEmpty()) null else Extremes(used.maxBy { it.net }, used.minBy { it.net })
}

/** Average spent per day so far in the month. */
fun spendingPerDay(spentMinor: Long, dayOfMonth: Int): Long = if (dayOfMonth <= 0) 0 else spentMinor.coerceAtLeast(0) / dayOfMonth

/** The money that stays once the payments due are made; negative when the balance does not cover them. */
fun freeAfterPayments(balanceMinor: Long, dues: List<Due>): Long = balanceMinor - dues.sumOf { it.payment.amountMinor }

/** The day of the month on which the biggest income usually arrives, if it repeated in at least two of the months given. */
fun usualPayday(lines: List<LedgerLine>): Int? {
    val biggestPerMonth = lines.filter { it.amountMinor > 0 && !it.internal && !it.pending && !it.refund }
        .groupBy { YearMonth.from(it.date) }.values.map { month -> month.maxBy { it.amountMinor }.date.dayOfMonth }
    val (day, times) = biggestPerMonth.groupingBy { it }.eachCount().maxByOrNull { it.value } ?: return null
    return if (times >= 2) day else null
}

/** Days until the next payday (0 when it is today). A day that does not exist in a short month falls on its last day. */
fun daysToPayday(payday: Int, today: LocalDate): Int {
    fun inMonth(month: YearMonth) = month.atDay(payday.coerceIn(1, month.lengthOfMonth()))
    val thisMonth = inMonth(YearMonth.from(today))
    val next = if (thisMonth >= today) thisMonth else inMonth(YearMonth.from(today).plusMonths(1))
    return java.time.temporal.ChronoUnit.DAYS.between(today, next).toInt()
}

/** How much would have been saved by rounding every payment up to the next [stepMinor] (a euro by default). */
fun roundUpSavings(lines: List<LedgerLine>, month: YearMonth, stepMinor: Long = 1_00): Long =
    lines.filter { it.isSpending() && YearMonth.from(it.date) == month }.sumOf { (stepMinor - abs(it.amountMinor) % stepMinor) % stepMinor }

/** [totalMinor] split between [people]; the cents that do not divide go one by one to the first ones. */
fun splitEvenly(totalMinor: Long, people: Int): List<Long> {
    require(people > 0) { "at least one person" }
    val each = totalMinor / people
    val extra = (totalMinor - each * people).toInt()
    return List(people) { each + if (it < extra) 1 else 0 }
}

/** Value after [months] of saving [monthlyMinor] with a yearly [ratePercent], paid each month. */
fun savingsAfter(startMinor: Long, monthlyMinor: Long, ratePercent: Double, months: Int): Long {
    val monthly = ratePercent / 100 / 12
    var balance = startMinor.toDouble()
    repeat(months.coerceAtLeast(0)) { balance = balance * (1 + monthly) + monthlyMinor }
    return Math.round(balance)
}

/** Months to reach [targetMinor] saving [monthlyMinor] with a yearly [ratePercent]; null when it never gets there within 100 years. */
fun monthsToTarget(startMinor: Long, targetMinor: Long, monthlyMinor: Long, ratePercent: Double): Int? {
    if (startMinor >= targetMinor) return 0
    val monthly = ratePercent / 100 / 12
    var balance = startMinor.toDouble()
    for (m in 1..1200) {
        balance = balance * (1 + monthly) + monthlyMinor
        if (balance >= targetMinor) return m
    }
    return null
}

/** What [minor] of today buys after [years] of yearly [inflationPercent]. */
fun inflationAdjusted(minor: Long, inflationPercent: Double, years: Int): Long =
    Math.round(minor / Math.pow(1 + inflationPercent / 100, years.toDouble()))
