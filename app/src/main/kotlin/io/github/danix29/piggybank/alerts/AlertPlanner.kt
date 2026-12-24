package io.github.danix29.piggybank.alerts

import io.github.danix29.piggybank.core.BudgetLevel
import io.github.danix29.piggybank.core.BudgetSettings
import io.github.danix29.piggybank.core.Category
import io.github.danix29.piggybank.core.budgetLevel
import io.github.danix29.piggybank.core.effectiveLimit
import io.github.danix29.piggybank.core.priceRose
import io.github.danix29.piggybank.core.shortfalls
import io.github.danix29.piggybank.data.AccountEntity
import io.github.danix29.piggybank.data.BudgetEntity
import io.github.danix29.piggybank.data.RecurringEntity
import io.github.danix29.piggybank.formatMoneyPlain
import io.github.danix29.piggybank.short
import java.time.Duration
import java.time.LocalDate
import java.time.LocalTime
import java.time.YearMonth
import java.time.ZonedDateTime

/** [key] identifies the alert so it is sent only once. */
data class Alert(val key: String, val title: String, val text: String)

/** [spent] is what went out this month in each category. */
fun planAlerts(
    accounts: List<AccountEntity>,
    balances: Map<String, Long>,
    spent: Map<Category, Long>,
    budgets: List<BudgetEntity>,
    recurring: List<RecurringEntity>,
    today: LocalDate,
    daysAhead: Int,
    showAmounts: Boolean = true,
    options: BudgetSettings = BudgetSettings(),
    /** What was spent last month, for the rollover. */
    previousSpent: Map<Category, Long> = emptyMap(),
): List<Alert> {
    val names = recurring.associate { it.id to it.name }
    val labels = accounts.associate { it.id to it.label }
    val missing = shortfalls(balances, recurring.map { it.toCore() }, today, daysAhead).map {
        val dueNow = it.due <= today
        Alert(
            key = "shortfall:${it.recurringId}:${it.due}:${if (dueNow) "today" else "advance"}",
            title = "Saldo insuficiente para ${names[it.recurringId]}",
            text = (if (showAmounts) "Faltan ${formatMoneyPlain(it.missingMinor)} en ${labels[it.accountId]} " else "No hay saldo suficiente en ${labels[it.accountId]} ") +
                if (it.due == today) "para el cobro de hoy." else "para el cobro del ${it.due.short()}.",
        )
    }
    val month = YearMonth.from(today)
    fun budgetAlert(key: String, name: String, used: Long, limit: Long): Alert? {
        val level = budgetLevel(used, limit, options.warnPercent)
        if (level == BudgetLevel.OK) return null
        return Alert(
            // The key of the usual threshold is the one it always had, so nothing already sent is sent again.
            key = "budget:$key:$month:$level" + if (level == BudgetLevel.WARNING && options.warnPercent != 80) ":${options.warnPercent}" else "",
            title = if (level == BudgetLevel.EXCEEDED) "Presupuesto superado" else "Presupuesto casi agotado",
            text = if (showAmounts) "$name: ${formatMoneyPlain(used)} de ${formatMoneyPlain(limit)}."
            else "$name: ${if (level == BudgetLevel.EXCEEDED) "has pasado el límite" else "estás cerca del límite"}.",
        )
    }
    val over = budgets.mapNotNull { budget ->
        val limit = effectiveLimit(budget.limitMinor, previousSpent[budget.category] ?: 0, options.rollover)
        budgetAlert(budget.category.name, budget.category.label, spent[budget.category] ?: 0, limit)
    } + listOfNotNull(options.totalMinor?.let { budgetAlert("ALL", "Todo el mes", spent.values.sum(), it) })
    val rises = recurring.filter { !it.paused && !it.income && priceRose(it.amountMinor, it.lastChargeMinor) }.map {
        Alert(
            key = "price:${it.id}:${it.lastChargeMinor}", title = "Ha subido ${it.name}",
            text = if (showAmounts) "Ahora cobran ${formatMoneyPlain(it.lastChargeMinor!!)}, antes ${formatMoneyPlain(it.amountMinor)}." else "El último cobro es más alto de lo habitual.",
        )
    }
    val week = today.with(java.time.DayOfWeek.MONDAY)
    val low = accounts.filter { account -> account.minBalanceMinor != null && (balances[account.id] ?: Long.MAX_VALUE) < account.minBalanceMinor }.map {
        Alert(
            key = "low:${it.id}:$week", title = "Saldo bajo en ${it.label}",
            text = if (showAmounts) "Tienes ${formatMoneyPlain(balances.getValue(it.id))}, por debajo de ${formatMoneyPlain(it.minBalanceMinor!!)}." else "Está por debajo del mínimo que pusiste.",
        )
    }
    return missing + over + rises + low
}

private val CHECK_TIME = LocalTime.of(9, 0)

fun millisUntilNextCheck(now: ZonedDateTime): Long {
    val today = now.with(CHECK_TIME)
    val next = if (now < today) today else now.toLocalDate().plusDays(1).atTime(CHECK_TIME).atZone(now.zone)
    return Duration.between(now, next).toMillis()
}
