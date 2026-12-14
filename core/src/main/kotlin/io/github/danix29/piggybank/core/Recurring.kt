package io.github.danix29.piggybank.core

import java.time.LocalDate
import java.time.YearMonth
import java.time.temporal.ChronoUnit
import kotlin.math.abs

enum class Frequency(val label: String, internal val months: Long, internal val gap: IntRange, val perYear: Int) {
    WEEKLY("Semanal", 0, 6..8, 52),
    BIWEEKLY("Quincenal", 0, 13..15, 26),
    MONTHLY("Mensual", 1, 27..34, 12),
    BIMONTHLY("Bimestral", 2, 58..64, 6),
    QUARTERLY("Trimestral", 3, 86..96, 4),
    HALF_YEARLY("Semestral", 6, 178..186, 2),
    YEARLY("Anual", 12, 358..372, 1),
}

/** [amountMinor] is positive. [anchorDay] keeps the original day so short months do not shift it. */
data class Recurring(
    val id: Long,
    val name: String,
    val amountMinor: Long,
    val accountId: String,
    val frequency: Frequency,
    val anchorDay: Int,
    val nextDue: LocalDate,
    /** An income that is expected, like a salary. It is never a shortfall. */
    val income: Boolean = false,
    /** The last day it may be due. After it, it is over. */
    val end: LocalDate? = null,
    val paused: Boolean = false,
) {
    /** Every date it falls on from [nextDue] to [last], whatever its pause: the caller decides what to do with it. */
    fun dates(last: LocalDate): List<LocalDate> {
        val limit = if (end != null && end < last) end else last
        return generateSequence(nextDue) { nextDate(it, frequency, anchorDay) }.takeWhile { it <= limit }.toList()
    }
}

/** A payment, or an income, that falls on one day. */
data class Due(val date: LocalDate, val payment: Recurring)

fun nextDate(from: LocalDate, frequency: Frequency, anchorDay: Int): LocalDate {
    if (frequency == Frequency.WEEKLY) return from.plusWeeks(1)
    if (frequency == Frequency.BIWEEKLY) return from.plusWeeks(2)
    val month = YearMonth.from(from).plusMonths(frequency.months)
    return month.atDay(minOf(anchorDay, month.lengthOfMonth()))
}

fun Recurring.following(): LocalDate = nextDate(nextDue, frequency, anchorDay)

const val CHARGE_DAYS = 5L

fun matchesCharge(r: Recurring, concept: String, amountMinor: Long, accountId: String?, date: LocalDate): Boolean =
    !r.paused && accountId == r.accountId && (if (r.income) amountMinor > 0 else amountMinor < 0) && withinTenPercent(abs(amountMinor), r.amountMinor) &&
        abs(ChronoUnit.DAYS.between(r.nextDue, date)) <= CHARGE_DAYS &&
        likeness(r.name, concept) == Likeness.SAME

private fun withinTenPercent(value: Long, reference: Long) = abs(value - reference) * 10 <= reference

data class Shortfall(val recurringId: Long, val accountId: String, val due: LocalDate, val missingMinor: Long)

/** Expected income is deliberately left out: the alert would rather warn too much than stay silent. */
fun shortfalls(
    balances: Map<String, Long>,
    payments: List<Recurring>,
    today: LocalDate,
    daysAhead: Int,
): List<Shortfall> {
    val horizon = today.plusDays(daysAhead.toLong())
    val remaining = balances.toMutableMap()
    return payments.filter { !it.paused && !it.income }.flatMap { p -> p.dates(horizon).map { it to p } }.sortedWith(compareBy({ it.first }, { it.second.id })).mapNotNull { (due, payment) ->
        val left = (remaining[payment.accountId] ?: return@mapNotNull null) - payment.amountMinor
        remaining[payment.accountId] = left
        if (left < 0) Shortfall(payment.id, payment.accountId, due, -left) else null
    }
}

data class HistoryCharge(val concept: String, val amountMinor: Long, val accountId: String, val date: LocalDate)

data class Suggestion(
    val name: String,
    val amountMinor: Long,
    val accountId: String,
    val frequency: Frequency,
    val anchorDay: Int,
    val nextDue: LocalDate,
)

private const val MIN_CHARGES = 3
private const val STALE_DAYS = 10L

/** Looks at the last three charges of each shop and account. */
fun suggest(history: List<HistoryCharge>, existing: List<Recurring>, today: LocalDate): List<Suggestion> =
    history.filter { it.amountMinor < 0 }.groupBy { it.accountId to merchantKey(it.concept) }.filterKeys { (_, shop) -> shop.isNotEmpty() }
        .mapNotNull { (_, charges) -> suggestion(charges.sortedBy { it.date }.takeLast(MIN_CHARGES), today) }
        .filter { s -> existing.none { it.accountId == s.accountId && likeness(it.name, s.name) == Likeness.SAME } }

private fun suggestion(charges: List<HistoryCharge>, today: LocalDate): Suggestion? {
    if (charges.size < MIN_CHARGES) return null
    val gaps = charges.zipWithNext { a, b -> ChronoUnit.DAYS.between(a.date, b.date).toInt() }
    val frequency = Frequency.entries.find { f -> gaps.all { it in f.gap } } ?: return null
    val last = charges.last()
    if (charges.any { !withinTenPercent(-it.amountMinor, -last.amountMinor) }) return null
    val anchorDay = charges.maxOf { it.date.dayOfMonth }
    val next = nextDate(last.date, frequency, anchorDay)
    if (next < today.minusDays(STALE_DAYS)) return null
    return Suggestion(last.concept, -last.amountMinor, last.accountId, frequency, anchorDay, next)
}

/** What falls in the next [days] days, in order. Paused ones are left out. */
fun upcomingDues(payments: List<Recurring>, from: LocalDate, days: Int): List<Due> =
    payments.filter { !it.paused }.flatMap { p -> p.dates(from.plusDays(days.toLong())).filter { it >= from }.map { Due(it, p) } }
        .sortedWith(compareBy({ it.date }, { it.payment.income }, { it.payment.id }))

/** The balance at the end of each day from [from], for [days] days after it, counting what falls on that account. */
fun balanceForecast(balance: Long, payments: List<Recurring>, from: LocalDate, days: Int): List<Long> {
    val byDay = upcomingDues(payments, from, days).groupBy { it.date }
    var running = balance
    return (0..days).map { offset ->
        byDay[from.plusDays(offset.toLong())]?.forEach { running += if (it.payment.income) it.payment.amountMinor else -it.payment.amountMinor }
        running
    }
}

/** What it costs in a year. */
fun yearlyCost(payment: Recurring): Long = payment.amountMinor * payment.frequency.perYear

/** An amount charged more than [percent] over what was expected: a price that went up. */
fun priceRose(expectedMinor: Long, chargedMinor: Long?, percent: Int = 5): Boolean =
    chargedMinor != null && expectedMinor > 0 && (chargedMinor - expectedMinor) * 100 > expectedMinor * percent
