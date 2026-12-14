package io.github.danix29.piggybank.core

import java.time.LocalDate
import kotlin.math.max

/** With rollover, what was left unspent last month is added to this month's limit, up to one more month's worth. */
fun effectiveLimit(limitMinor: Long, previousSpentMinor: Long, rollover: Boolean): Long =
    if (!rollover || limitMinor <= 0) limitMinor else limitMinor + (limitMinor - previousSpentMinor).coerceIn(0, limitMinor)

/** How much can be spent each remaining day, today included, without passing the budget. Negative when it is already passed. */
fun dailyAllowance(budgetMinor: Long, spentMinor: Long, today: LocalDate): Long? {
    if (budgetMinor <= 0) return null
    val daysLeft = max(1, today.lengthOfMonth() - today.dayOfMonth + 1)
    return (budgetMinor - spentMinor) / daysLeft
}

private const val STEP = 500L

/**
 * A limit for each category from what was really spent in the months given: the average of the months with spending,
 * plus a tenth, rounded up to a whole 5 euros. Categories with less than two months of spending are left out.
 */
fun proposeLimits(months: List<Map<Category, Long>>): Map<Category, Long> {
    val perCategory = Category.entries.filter { !it.internal }.associateWith { c -> months.mapNotNull { it[c]?.takeIf { v -> v > 0 } } }
    return perCategory.filterValues { it.size >= 2 }.mapValues { (_, spent) ->
        val raw = spent.average() * 1.1
        ((raw / STEP).let { kotlin.math.ceil(it) } * STEP).toLong()
    }
}

/** Where the budget options live, by name, in the settings kept with the data. */
object SettingKeys {
    const val TOTAL_BUDGET = "budget.total"
    const val ROLLOVER = "budget.rollover"
    const val WARN_PERCENT = "budget.warn"
}

/** The options of the budgets. Anything missing or unreadable is the default. */
data class BudgetSettings(val totalMinor: Long? = null, val rollover: Boolean = false, val warnPercent: Int = 80) {
    companion object {
        val WARN_CHOICES = listOf(70, 80, 90)

        fun of(values: Map<String, String>) = BudgetSettings(
            totalMinor = values[SettingKeys.TOTAL_BUDGET]?.toLongOrNull()?.takeIf { it > 0 },
            rollover = values[SettingKeys.ROLLOVER] == "1",
            warnPercent = values[SettingKeys.WARN_PERCENT]?.toIntOrNull()?.takeIf { it in WARN_CHOICES } ?: 80,
        )
    }
}
