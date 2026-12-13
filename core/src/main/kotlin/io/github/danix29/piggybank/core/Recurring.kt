package io.github.danix29.piggybank.core

import java.time.LocalDate
import java.time.YearMonth
import java.time.temporal.ChronoUnit
import kotlin.math.abs

enum class Frequency(val label: String, internal val months: Long, internal val gap: IntRange) {
    WEEKLY("Semanal", 0, 6..8),
    MONTHLY("Mensual", 1, 27..34),
    QUARTERLY("Trimestral", 3, 86..96),
    YEARLY("Anual", 12, 358..372),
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
)

fun nextDate(from: LocalDate, frequency: Frequency, anchorDay: Int): LocalDate {
    if (frequency == Frequency.WEEKLY) return from.plusWeeks(1)
    val month = YearMonth.from(from).plusMonths(frequency.months)
    return month.atDay(minOf(anchorDay, month.lengthOfMonth()))
}

fun Recurring.following(): LocalDate = nextDate(nextDue, frequency, anchorDay)

const val CHARGE_DAYS = 5L

fun matchesCharge(r: Recurring, concept: String, amountMinor: Long, accountId: String?, date: LocalDate): Boolean =
    accountId == r.accountId && amountMinor < 0 && withinTenPercent(-amountMinor, r.amountMinor) &&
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
    return payments.flatMap { p ->
        generateSequence(p.nextDue) { nextDate(it, p.frequency, p.anchorDay) }
            .takeWhile { it <= horizon }.map { it to p }.toList()
    }.sortedWith(compareBy({ it.first }, { it.second.id })).mapNotNull { (due, payment) ->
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
    history.filter { it.amountMinor < 0 && merchantKey(it.concept).isNotEmpty() }
        .groupBy { it.accountId to merchantKey(it.concept) }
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
