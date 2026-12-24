package io.github.danix29.piggybank.core

import java.time.DayOfWeek
import java.time.LocalDate
import java.time.YearMonth

/** One expense as the analysis sees it: positive amount, refunds negative. Nothing pending or internal gets here. */
data class Spend(
    val id: Long,
    val date: LocalDate,
    val minor: Long,
    val category: Category,
    val name: String,
    val key: String,
    val accountId: String? = null,
    /** Comes from a recurring payment: rent, insurance, subscriptions. */
    val fixed: Boolean = false,
    /** Name of the own category, when there is one. */
    val subcategory: String? = null,
    val tags: Set<String> = emptySet(),
)

fun List<Spend>.inMonth(month: YearMonth) = filter { it.date.isIn(month) }
fun List<Spend>.inYear(year: Int) = filter { it.date.year == year }
fun List<Spend>.ofAccounts(accounts: Set<String>) = if (accounts.isEmpty()) this else filter { it.accountId in accounts }

// ---------- 62: two periods, averages and trend

data class CategoryChange(val category: Category, val first: Long, val second: Long) {
    val delta: Long get() = second - first
    /** Null when there is nothing to compare with. */
    val percent: Int? get() = if (first <= 0) null else (delta * 100 / first).toInt()
}

/** What each category cost in [first] and in [second], the biggest change first. */
fun compare(first: List<Spend>, second: List<Spend>): List<CategoryChange> {
    val a = first.groupBy { it.category }.mapValues { (_, l) -> l.sumOf { it.minor } }
    val b = second.groupBy { it.category }.mapValues { (_, l) -> l.sumOf { it.minor } }
    return (a.keys + b.keys).map { CategoryChange(it, a[it] ?: 0, b[it] ?: 0) }
        .sortedWith(compareByDescending<CategoryChange> { kotlin.math.abs(it.delta) }.thenBy { it.category.ordinal })
}

enum class Trend { UP, DOWN, FLAT }

data class CategoryTrend(val series: List<Long>, val average: Long, val trend: Trend)

/** Month by month spending of [category] (all of them when null) over [count] months ending in [last]. */
fun categoryTrend(spends: List<Spend>, category: Category?, last: YearMonth, count: Int): CategoryTrend {
    val byMonth = spends.filter { category == null || it.category == category }.groupBy { YearMonth.from(it.date) }
    val series = (count - 1L downTo 0L).map { back -> byMonth[last.minusMonths(back)].orEmpty().sumOf { it.minor } }
    val average = if (series.isEmpty()) 0 else series.sum() / series.size
    val half = series.size / 2
    if (half == 0) return CategoryTrend(series, average, Trend.FLAT)
    val early = series.take(half).average()
    val late = series.takeLast(half).average()
    // A change under a tenth of the early half is noise.
    val trend = when {
        late > early * 1.1 + 1 -> Trend.UP
        late < early * 0.9 - 1 -> Trend.DOWN
        else -> Trend.FLAT
    }
    return CategoryTrend(series, average, trend)
}

// ---------- 63: merchants

data class MerchantCard(val name: String, val total: Long, val count: Int, val average: Long, val first: LocalDate, val last: LocalDate, val purchases: List<Spend>)

fun merchantCard(spends: List<Spend>, key: String): MerchantCard? {
    val all = spends.filter { it.key == key }.sortedByDescending { it.date }
    if (key.isEmpty() || all.isEmpty()) return null
    val total = all.sumOf { it.minor }
    return MerchantCard(all.first().name, total, all.size, total / all.size, all.last().date, all.first().date, all)
}

/** The shops where most was spent in [year]. */
fun topMerchants(spends: List<Spend>, year: Int, limit: Int = 10): List<MerchantCard> =
    spends.inYear(year).filter { it.key.isNotEmpty() }.map { it.key }.distinct()
        .mapNotNull { merchantCard(spends.inYear(year), it) }.filter { it.total > 0 }
        .sortedWith(compareByDescending<MerchantCard> { it.total }.thenBy { it.name }).take(limit)

// ---------- 64: week

data class WeekSummary(val spent: Long, val before: Long, val count: Int, val top: Category?, val biggest: Spend?)

private fun weekStart(day: LocalDate): LocalDate = day.with(DayOfWeek.MONDAY)

/** The last full week (Monday to Sunday) compared with the one before it. */
fun weeklySummary(spends: List<Spend>, today: LocalDate): WeekSummary {
    val start = weekStart(today).minusWeeks(1)
    val week = spends.filter { it.date >= start && it.date < start.plusWeeks(1) }
    val before = spends.filter { it.date >= start.minusWeeks(1) && it.date < start }
    return WeekSummary(
        week.sumOf { it.minor }, before.sumOf { it.minor }, week.size,
        week.groupBy { it.category }.maxByOrNull { (_, l) -> l.sumOf { it.minor } }?.key,
        week.maxByOrNull { it.minor },
    )
}

/** The card shows once per week, the first time the app opens on or after Monday. [shownFor] is the Monday it was last shown. */
fun weeklyCardDue(today: LocalDate, shownFor: LocalDate?): Boolean = shownFor == null || weekStart(today) > shownFor

fun weeklyCardMonday(today: LocalDate): LocalDate = weekStart(today)

// ---------- 65: outliers, fixed/variable, savings, weekdays, year to date

private const val OUTLIER_FACTOR = 3
private const val OUTLIER_MIN_MINOR = 50_00L
private const val OUTLIER_MIN_SAMPLES = 5

/** Purchases far above what is usual in their category: more than three times its median, and not small. Needs a history. */
fun outliers(spends: List<Spend>): Set<Long> {
    val found = mutableSetOf<Long>()
    spends.filter { it.minor > 0 }.groupBy { it.category }.forEach { (_, all) ->
        if (all.size < OUTLIER_MIN_SAMPLES) return@forEach
        val sorted = all.map { it.minor }.sorted()
        val median = sorted[sorted.size / 2]
        all.filter { it.minor >= OUTLIER_MIN_MINOR && it.minor > median * OUTLIER_FACTOR }.forEach { found += it.id }
    }
    return found
}

data class FixedSplit(val fixed: Long, val variable: Long) {
    val total: Long get() = fixed + variable
    val fixedPercent: Int get() = if (total <= 0) 0 else (fixed * 100 / total).toInt()
}

fun fixedVariable(spends: List<Spend>): FixedSplit = FixedSplit(spends.filter { it.fixed }.sumOf { it.minor }, spends.filterNot { it.fixed }.sumOf { it.minor })

data class SavingsPoint(val month: YearMonth, val income: Long, val expense: Long) {
    val saved: Long get() = income - expense
    /** Null in a month without income: the rate would mean nothing. */
    val percent: Int? get() = if (income <= 0) null else (saved * 100 / income).toInt()
}

fun savingsRate(series: List<MonthPoint>): List<SavingsPoint> = series.map { SavingsPoint(it.month, it.income, it.expense) }

data class WeekdayTotal(val day: DayOfWeek, val total: Long, val average: Long)

/** Spending by weekday over [from]..[to]: the total and what an average one of those days costs. */
fun spendingByWeekday(spends: List<Spend>, from: LocalDate, to: LocalDate): List<WeekdayTotal> {
    if (to < from) return DayOfWeek.entries.map { WeekdayTotal(it, 0, 0) }
    val inside = spends.filter { it.date in from..to }
    val occurrences = generateSequence(from) { it.plusDays(1) }.takeWhile { it <= to }.groupingBy { it.dayOfWeek }.eachCount()
    return DayOfWeek.entries.map { day ->
        val total = inside.filter { it.date.dayOfWeek == day }.sumOf { it.minor }
        WeekdayTotal(day, total, total / (occurrences[day] ?: 1))
    }
}

/** Accumulated spending at the end of each month of [year], up to [untilMonth]. */
fun yearToDate(spends: List<Spend>, year: Int, untilMonth: Int): List<Long> {
    val byMonth = spends.inYear(year).groupBy { it.date.monthValue }.mapValues { (_, l) -> l.sumOf { it.minor } }
    return (1..untilMonth.coerceIn(1, 12)).runningFold(0L) { total, month -> total + (byMonth[month] ?: 0) }.drop(1)
}

// ---------- 66: real cost of an area

/** An area is defined by a tag and/or categories: the car is the tag "coche" or the category Transporte. */
data class Area(val name: String, val tags: Set<String> = emptySet(), val categories: Set<Category> = emptySet()) {
    fun covers(spend: Spend) = spend.category in categories || spend.tags.any { it in tags }
}

data class AreaCost(val total: Long, val parts: List<Pair<String, Long>>)

/** What the area cost in [year], by own category or, lacking one, by tag or built-in category. */
fun areaCost(spends: List<Spend>, area: Area, year: Int): AreaCost {
    val inside = spends.inYear(year).filter(area::covers)
    val parts = inside.groupBy { spend ->
        spend.subcategory ?: spend.tags.firstOrNull { it in area.tags } ?: spend.category.label
    }.map { (name, all) -> name to all.sumOf { it.minor } }.sortedByDescending { it.second }
    return AreaCost(inside.sumOf { it.minor }, parts)
}

/** The largest expenses of a month, the biggest first and the newest first among equals. Refunds are not expenses here. */
fun biggestSpends(spends: List<Spend>, month: YearMonth, limit: Int = 5): List<Spend> =
    spends.inMonth(month).filter { it.minor > 0 }.sortedWith(compareByDescending<Spend> { it.minor }.thenByDescending { it.date }).take(limit)

/** What a month looks like day by day, up to [untilDay] (today, for the current month). */
data class DayFigures(val total: Long, val average: Long, val busiest: Pair<LocalDate, Long>?, val quietDays: Int)

fun dayFigures(spends: List<Spend>, month: YearMonth, untilDay: Int): DayFigures {
    val days = untilDay.coerceIn(1, month.lengthOfMonth())
    val perDay = spends.inMonth(month).filter { it.date.dayOfMonth <= days }.groupBy { it.date }.mapValues { (_, day) -> day.sumOf { it.minor } }
    val total = perDay.values.sum().coerceAtLeast(0)
    val busiest = perDay.entries.filter { it.value > 0 }.maxWithOrNull(compareBy<Map.Entry<LocalDate, Long>> { it.value }.thenBy { it.key })?.let { it.key to it.value }
    return DayFigures(total, total / days, busiest, (1..days).count { (perDay[month.atDay(it)] ?: 0) <= 0 })
}

/** Same as `YearMonth.from(this) == month`, without creating an object for each date of a long list. */
fun LocalDate.isIn(month: YearMonth): Boolean = year == month.year && monthValue == month.monthValue
