package io.github.danix29.piggybank.core

import java.time.LocalDate
import java.time.temporal.ChronoUnit

/** A saving goal. Amounts are minor units of EUR. */
data class Goal(val id: Long, val name: String, val targetMinor: Long, val savedMinor: Long, val deadlineDay: Long?)

fun Goal.remaining(): Long = (targetMinor - savedMinor).coerceAtLeast(0)

fun Goal.progress(): Float = if (targetMinor <= 0) 0f else (savedMinor.toFloat() / targetMinor).coerceIn(0f, 1f)

/** What to put aside each month to arrive on time. Null without a date; the deadline month counts as the last one. */
fun monthlyNeeded(goal: Goal, today: LocalDate): Long? {
    val deadline = goal.deadlineDay?.let(LocalDate::ofEpochDay) ?: return null
    val left = goal.remaining()
    if (left == 0L) return 0
    val months = ChronoUnit.MONTHS.between(today.withDayOfMonth(1), deadline.withDayOfMonth(1)).coerceAtLeast(1)
    return (left + months - 1) / months
}

/** Months until [remaining] is saved at [perMonth], rounded up; null when nothing is saved. */
fun monthsToReach(remaining: Long, perMonth: Long): Long? = when {
    remaining <= 0 -> 0
    perMonth <= 0 -> null
    else -> (remaining + perMonth - 1) / perMonth
}

/** How many months of the usual spending the liquid money covers. Null without spending to compare with. */
fun emergencyMonths(liquidMinor: Long, monthlySpendMinor: Long): Double? =
    if (monthlySpendMinor <= 0) null else liquidMinor.coerceAtLeast(0).toDouble() / monthlySpendMinor

/** An item to buy some day. Priority 1 is the most wanted. */
data class Wish(val id: Long, val name: String, val priceMinor: Long, val priority: Int, val bought: Boolean)

fun orderedWishes(wishes: List<Wish>): List<Wish> = wishes.sortedWith(compareBy<Wish>({ it.bought }, { it.priority }, { it.priceMinor }))

/** What is left to pay: the debt at the start minus what was paid since. */
fun debtRemaining(startMinor: Long, paidMinor: Long): Long = (startMinor - paidMinor).coerceAtLeast(0)

/** Payments left at the usual installment, rounded up. */
fun paymentsLeft(remaining: Long, installment: Long): Long? = monthsToReach(remaining, installment)

/** Someone owes the user part of a payment. */
data class Owed(val id: Long, val who: String, val amountMinor: Long, val settledMinor: Long, val createdAt: Long)

fun Owed.open(): Long = (amountMinor - settledMinor).coerceAtLeast(0)

/**
 * The shared expense an incoming payment most likely settles: the only one still open for exactly that amount,
 * or, among several, the one whose person is named in the concept. Never a guess between equals.
 */
fun matchSettlement(incomingMinor: Long, concept: String, owed: List<Owed>): Long? {
    if (incomingMinor <= 0) return null
    val exact = owed.filter { it.open() == incomingMinor }
    if (exact.size == 1) return exact.single().id
    val named = exact.filter { who -> who.who.isNotBlank() && concept.contains(who.who, ignoreCase = true) }
    return named.singleOrNull()?.id
}

/** A trip with its own dates and budget. */
data class Trip(val id: Long, val name: String, val startDay: Long, val endDay: Long, val budgetMinor: Long?)

fun Trip.covers(day: Long): Boolean = day in startDay..endDay

/** The tag every movement of the trip gets. */
fun tripTag(trip: Trip): String {
    val name = trip.name.trim().lowercase().replace(Regex("[^\\p{L}\\p{N}]+"), "-").trim('-')
    return normalizeTag(("viaje-" + name).take(24).trimEnd('-')) ?: "viaje"
}

/** What is left per remaining day, counting today; null without a budget or once the trip is over. */
fun tripDailyAllowance(trip: Trip, spentMinor: Long, today: LocalDate): Long? {
    val budget = trip.budgetMinor ?: return null
    val last = LocalDate.ofEpochDay(trip.endDay)
    if (today > last) return null
    val from = maxOf(today, LocalDate.ofEpochDay(trip.startDay))
    val days = ChronoUnit.DAYS.between(from, last) + 1
    return (budget - spentMinor) / days
}
