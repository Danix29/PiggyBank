package io.github.danix29.piggybank.alerts

import io.github.danix29.piggybank.core.BudgetLevel
import io.github.danix29.piggybank.core.budgetLevel
import io.github.danix29.piggybank.core.shortfalls
import io.github.danix29.piggybank.core.summarize
import io.github.danix29.piggybank.data.AccountEntity
import io.github.danix29.piggybank.data.BudgetEntity
import io.github.danix29.piggybank.data.MovementEntity
import io.github.danix29.piggybank.data.RecurringEntity
import io.github.danix29.piggybank.data.balances
import io.github.danix29.piggybank.formatMoney
import io.github.danix29.piggybank.short
import java.time.Duration
import java.time.LocalDate
import java.time.LocalTime
import java.time.YearMonth
import java.time.ZoneId
import java.time.ZonedDateTime

/** [key] identifies the alert so it is sent only once. */
data class Alert(val key: String, val title: String, val text: String)

fun planAlerts(
    accounts: List<AccountEntity>,
    movements: List<MovementEntity>,
    budgets: List<BudgetEntity>,
    recurring: List<RecurringEntity>,
    today: LocalDate,
    daysAhead: Int,
    zone: ZoneId,
): List<Alert> {
    val names = recurring.associate { it.id to it.name }
    val labels = accounts.associate { it.id to it.label }
    val missing = shortfalls(balances(accounts, movements), recurring.map { it.toCore() }, today, daysAhead).map {
        val dueNow = it.due <= today
        Alert(
            key = "shortfall:${it.recurringId}:${it.due}:${if (dueNow) "today" else "advance"}",
            title = "Saldo insuficiente para ${names[it.recurringId]}",
            text = "Faltan ${formatMoney(it.missingMinor)} en ${labels[it.accountId]} " +
                if (it.due == today) "para el cobro de hoy." else "para el cobro del ${it.due.short()}.",
        )
    }
    val month = YearMonth.from(today)
    val spent = summarize(movements.map { it.line(zone) }, month).byCategory
    val over = budgets.mapNotNull { budget ->
        val used = spent[budget.category] ?: 0
        val level = budgetLevel(used, budget.limitMinor)
        if (level == BudgetLevel.OK) return@mapNotNull null
        Alert(
            key = "budget:${budget.category.name}:$month:$level",
            title = if (level == BudgetLevel.EXCEEDED) "Presupuesto superado" else "Presupuesto casi agotado",
            text = "${budget.category.label}: ${formatMoney(used)} de ${formatMoney(budget.limitMinor)}.",
        )
    }
    return missing + over
}

private val CHECK_TIME = LocalTime.of(9, 0)

fun millisUntilNextCheck(now: ZonedDateTime): Long {
    val today = now.with(CHECK_TIME)
    val next = if (now < today) today else now.toLocalDate().plusDays(1).atTime(CHECK_TIME).atZone(now.zone)
    return Duration.between(now, next).toMillis()
}
