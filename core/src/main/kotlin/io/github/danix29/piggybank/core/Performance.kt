package io.github.danix29.piggybank.core

import kotlin.math.abs
import kotlin.math.pow
import kotlin.math.roundToLong

/** Money the investor put in (negative) or took out (positive) on an epoch day. */
data class Flow(val day: Long, val minor: Long)

/** The close of an index or asset on an epoch day. */
data class DayPrice(val day: Long, val price: Double)

private const val MIN_SPAN_DAYS = 30L

/**
 * Annualized return of the contributions and the value they have today. Null when there is not enough to say:
 * fewer than two dates, money going only one way, or less than a month, where any figure would be noise.
 */
fun xirr(flows: List<Flow>, endDay: Long, endValueMinor: Long): Double? {
    val all = flows + Flow(endDay, endValueMinor)
    val first = all.minOf { it.day }
    if (endDay - first < MIN_SPAN_DAYS || all.none { it.minor < 0 } || all.none { it.minor > 0 }) return null
    fun npv(rate: Double) = all.sumOf { it.minor / 100.0 / (1 + rate).pow((it.day - first) / 365.0) }
    var low = -0.99
    var high = 10.0
    if (npv(low).let { it.isNaN() || it.isInfinite() } || npv(low) * npv(high) > 0) return null
    repeat(200) {
        val mid = (low + high) / 2
        if (npv(low) * npv(mid) <= 0) high = mid else low = mid
    }
    return ((low + high) / 2).takeIf { it.isFinite() }
}

/**
 * Return over the period weighting each contribution by how long it was invested (modified Dietz), as a fraction.
 * Null without money invested.
 */
fun modifiedDietz(flows: List<Flow>, startDay: Long, endDay: Long, endValueMinor: Long): Double? {
    val span = (endDay - startDay).coerceAtLeast(1).toDouble()
    val net = flows.sumOf { -it.minor }
    val weighted = flows.sumOf { -it.minor * ((endDay - it.day).coerceIn(0, endDay - startDay) / span) }
    if (weighted <= 0) return null
    return (endValueMinor - net) / weighted
}

/** What the same contributions would be worth today in an index, buying and selling it on those days. */
fun indexValueMinor(flows: List<Flow>, history: List<DayPrice>, endPrice: Double): Long? {
    if (history.isEmpty() || !isPrice(endPrice)) return null
    val sorted = history.sortedBy { it.day }
    fun priceOn(day: Long) = (sorted.lastOrNull { it.day <= day } ?: sorted.first()).price
    val units = flows.sumOf { -it.minor / 100.0 / priceOn(it.day) }
    if (units <= 0) return null
    return (units * endPrice * 100).roundToLong()
}

/** Units bought by contributions at the close of their day. Null when a contribution has no price to use. */
fun unitsFromHistory(contributions: List<Flow>, history: List<DayPrice>): Double? {
    if (history.isEmpty() || contributions.isEmpty()) return null
    val sorted = history.sortedBy { it.day }
    return contributions.sumOf { c ->
        val price = (sorted.lastOrNull { it.day <= c.day } ?: sorted.first()).price
        if (!isPrice(price)) return null
        -c.minor / 100.0 / price
    }.takeIf { it > 0 }
}

/** A value to place in a chart of how the money is split. */
data class Slice(val label: String, val valueMinor: Long)

/** What is wanted and what there is for one label, as percentages, and what to move to match. */
data class Deviation(val label: String, val currentPct: Double, val targetPct: Double, val moveMinor: Long)

/**
 * Compares the split with the one the user wants. [targets] are percentages and need not add up to 100: they are
 * taken as they are, and what is missing stays unassigned. A label with no target is wanted at zero only if
 * [strict]; otherwise it is left out of the comparison.
 */
fun rebalance(slices: List<Slice>, targets: Map<String, Double>, strict: Boolean = false): List<Deviation> {
    val total = slices.sumOf { it.valueMinor }.takeIf { it > 0 } ?: return emptyList()
    val byLabel = slices.groupBy { it.label }.mapValues { (_, list) -> list.sumOf { it.valueMinor } }
    val labels = (byLabel.keys + targets.keys).filter { strict || it in targets }
    return labels.map { label ->
        val value = byLabel[label] ?: 0
        val target = targets[label] ?: 0.0
        Deviation(label, value * 100.0 / total, target, (total * target / 100.0).roundToLong() - value)
    }.sortedByDescending { abs(it.moveMinor) }
}

/** The cost that goes with the part of an asset that was sold, and what the sale gained. Null if the sale does not fit. */
fun realizedGain(investedMinor: Long, soldFraction: Double, proceedsMinor: Long): Long? {
    if (!soldFraction.isFinite() || soldFraction <= 0 || soldFraction > 1 || investedMinor < 0 || proceedsMinor < 0) return null
    return proceedsMinor - (investedMinor * soldFraction).roundToLong()
}

/** A value typed by hand that nobody has updated for [days] days. */
fun isManualStale(hasSymbol: Boolean, priceAt: Long, now: Long, days: Long = 30): Boolean =
    !hasSymbol && priceAt > 0 && now >= priceAt && (now - priceAt) / 86_400_000L > days

/** Splits of a total between ranges of the chart: 3 months, 6 months, 1 year and everything. */
enum class Span(val label: String, val days: Long?) { M3("3M", 92), M6("6M", 183), Y1("1A", 366), ALL("Todo", null) }

data class WorthPoint(val day: Long, val minor: Long)

fun withinSpan(points: List<WorthPoint>, span: Span, today: Long): List<WorthPoint> =
    span.days?.let { limit -> points.filter { it.day >= today - limit } } ?: points
