package io.github.danix29.piggybank.ui

import androidx.compose.ui.graphics.Color
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import io.github.danix29.piggybank.Discreet
import io.github.danix29.piggybank.R
import io.github.danix29.piggybank.backup.AutoBackupPlan
import io.github.danix29.piggybank.backup.BACKUP_LAST
import io.github.danix29.piggybank.capture.NoticeListener
import io.github.danix29.piggybank.core.HomeBlock
import io.github.danix29.piggybank.core.HomeLayout
import io.github.danix29.piggybank.core.MonthSummary
import io.github.danix29.piggybank.core.Pace
import io.github.danix29.piggybank.core.Reason
import io.github.danix29.piggybank.core.Silent
import io.github.danix29.piggybank.core.dailyAllowance
import io.github.danix29.piggybank.core.daysToPayday
import io.github.danix29.piggybank.core.noSpendStreak
import io.github.danix29.piggybank.core.plural
import io.github.danix29.piggybank.core.usualPayday
import io.github.danix29.piggybank.core.dailyTotals
import io.github.danix29.piggybank.core.dueLabel
import io.github.danix29.piggybank.core.paceAgainst
import io.github.danix29.piggybank.core.percentChange
import io.github.danix29.piggybank.core.projectMonthExpense
import io.github.danix29.piggybank.core.savedPercent
import io.github.danix29.piggybank.core.silentSources
import io.github.danix29.piggybank.core.weeklyCardDue
import io.github.danix29.piggybank.core.weeklyCardMonday
import io.github.danix29.piggybank.data.EUR
import io.github.danix29.piggybank.data.MovementEntity
import io.github.danix29.piggybank.estimateEuroMinor
import io.github.danix29.piggybank.formatMoney
import io.github.danix29.piggybank.piggy
import io.github.danix29.piggybank.short
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.time.LocalDate
import java.time.YearMonth

@Composable
private fun RowScope.Total(label: String, minor: Long, color: Color) = Column(Modifier.weight(1f)) {
    Card {
        Muted(label)
        Text(formatMoney(minor), style = MaterialTheme.typography.titleLarge, color = color, fontWeight = FontWeight.SemiBold)
    }
}

@Composable
fun HomeScreen(state: UiState, act: Act, onOpen: (Long) -> Unit, onPlan: () -> Unit, onInvest: () -> Unit, onSettings: () -> Unit = {}) {
    var back by rememberSaveable { mutableIntStateOf(0) }
    val month = YearMonth.now().minusMonths(back.toLong())
    val summary = remember(state, month) { state.summary(month) }
    val previous = remember(state, month) { state.summary(month.minusMonths(1)) }

    var detail by remember { mutableStateOf<Detail?>(null) }

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp).padding(bottom = 24.dp)) {
        MonthHeader(back) { back = it }
        Row(Modifier.fillMaxWidth().padding(top = 12.dp), Arrangement.SpaceBetween, Alignment.CenterVertically) {
            Text(formatMoney(summary.net), style = MaterialTheme.typography.displayMedium, fontWeight = FontWeight.SemiBold)
            val settings = LocalContext.current.piggy.settings
            IconButton(onClick = { settings.change { it.copy(discreet = !it.discreet) } }) {
                Glyph(if (Discreet.on) R.drawable.ic_eye_off else R.drawable.ic_eye, if (Discreet.on) "Mostrar importes" else "Ocultar importes")
            }
        }
        Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), Arrangement.spacedBy(12.dp)) {
            Total("Entradas", summary.income, LocalMoneyColors.current.income)
            Total("Salidas", summary.expense, LocalMoneyColors.current.expense)
        }
        // Notes about the month, apart from the totals and with room between them.
        Column(Modifier.fillMaxWidth().padding(top = 8.dp, bottom = 12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (previous.expense > 0) {
                val change = summary.expense - previous.expense
                val percent = percentChange(previous.expense, summary.expense)?.let { " (${if (it > 0) "+" else ""}$it %)" }.orEmpty()
                Muted("${formatMoney(kotlin.math.abs(change))} ${if (change > 0) "más" else "menos"} de gasto que el mes anterior$percent")
            }
            savedPercent(summary.income, summary.expense)?.let { Muted(if (it >= 0) "Has ahorrado el $it % de tus ingresos" else "Has gastado un ${-it} % más de lo que has ingresado") }

            if (back == 0) {
                val budget = state.budgetSettings.totalMinor ?: state.budgets.values.sum().takeIf { it > 0 }
                val now = LocalDate.now(state.zone)
                dailyAllowance(budget ?: 0, summary.expense, now)?.let {
                    Muted(if (it >= 0) "Te quedan ${formatMoney(it)} al día este mes" else "Has pasado el presupuesto del mes")
                }
                val projected = projectMonthExpense(summary.expense, now.dayOfMonth, now.lengthOfMonth(), 0)
                when (paceAgainst(budget ?: 0, projected)) {
                    Pace.OVER -> Muted("A este ritmo acabarás el mes en ${formatMoney(projected)}, por encima del presupuesto")
                    Pace.CLOSE -> Muted("A este ritmo acabarás el mes en ${formatMoney(projected)}, justo al límite")
                    else -> Unit
                }
                remember(state.lines, now) { dailyTotals(state.lines, YearMonth.from(now))[now] }?.takeIf { it.expense > 0 }?.let { Muted("Hoy has gastado ${formatMoney(it.expense)}") }
                val streak = remember(state.lines, now) { noSpendStreak(state.lines, now) }
                if (streak >= 2) Muted("Llevas ${plural(streak, "día", "días")} sin gastar")
                val payday = remember(state.lines) { usualPayday(state.lines) }
                payday?.let { daysToPayday(it, now) }?.takeIf { it in 1..10 }?.let { Muted("Cobras habitualmente en ${plural(it, "día", "días")}") }
            }
        }
        ImportCard()
        OnboardingCard(state, act, onSettings)
        SetupCard()
        SilentBanks(state)
        if (back == 0) {
            val today = LocalDate.now(state.zone)
            val shown = state.appSettings["week.card"]?.toLongOrNull()?.let(LocalDate::ofEpochDay)
            if (weeklyCardDue(today, shown)) WeeklyCard(state, today) { act { setSetting("week.card", weeklyCardMonday(today).toEpochDay().toString()) } }
            val now = System.currentTimeMillis()
            val last = state.appSettings[BACKUP_LAST]?.toLongOrNull() ?: 0L
            val snoozed = state.appSettings["backup.snooze"]?.toLongOrNull() ?: 0L
            if (now >= snoozed && AutoBackupPlan.reminderDue(now, last, state.movements.isNotEmpty())) {
                Panel(Modifier.fillMaxWidth().padding(bottom = 12.dp)) {
                    Text("Hace más de un mes que no guardas una copia de seguridad", fontWeight = FontWeight.Medium)
                    Muted("Ajustes → Copia de seguridad. Puedes dejarla automática.")
                    SecondaryButton("Recordármelo en una semana") { act { setSetting("backup.snooze", (now + 7 * 86_400_000L).toString()) } }
                }
            }
        }

        val layout = HomeLayout.of(state.appSettings["home.order"], state.appSettings["home.hidden"])
        layout.visible.forEach { block ->
            when (block) {
                HomeBlock.REVIEWS -> {
                    if (state.reviews.isNotEmpty()) {
                        Section("Por revisar (${state.reviews.size})") { state.reviews.take(5).forEach { ReviewCard(it, state, act, onOpen) }
                            if (state.reviews.size > 5) Muted("y ${state.reviews.size - 5} más en Movimientos → Por revisar") }
                    }
                }
                HomeBlock.UPCOMING -> {
                    if (state.recurring.isNotEmpty()) {
                        Section("Próximos pagos") {
                            state.recurring.take(3).forEach { payment ->
                                val due = LocalDate.ofEpochDay(payment.nextDueDay)
                                val missing = state.shortfalls.find { it.recurringId == payment.id }
                                val account = state.accountLabel(payment.accountId)
                                Line(
                                    payment.name,
                                    dueLabel(due.toEpochDay() - LocalDate.now(state.zone).toEpochDay()).let { whenDue ->
                                        if (missing == null) "$whenDue · ${due.short()} · $account" else "$whenDue · ${due.short()} · Faltan ${formatMoney(missing.missingMinor)} en $account"
                                    },
                                    formatMoney(payment.amountMinor),
                                    if (missing == null) MaterialTheme.colorScheme.onSurface else LocalMoneyColors.current.warning,
                                    onClick = onPlan,
                                )
                            }
                            if (state.recurring.size > 3) Line("Ver los ${state.recurring.size} pagos", onClick = onPlan)
                }
            }
                }
                HomeBlock.INVEST -> {
                    if (state.assets.isNotEmpty()) {
                        NetWorthSection(state)
                        InvestmentsSection(state, onInvest)
                    }
                }
                HomeBlock.BREAKDOWN -> {
                    if (state.movements.isEmpty()) {
                        Section("Movimientos") { Muted("Aquí aparecerá tu próximo pago en cuanto llegue el aviso del banco.") }
                    } else {
                        Breakdown(state, month, summary) { detail = it }
                    }
                }
                HomeBlock.BALANCES -> {
                    if (state.balances.isNotEmpty()) {
                        Section("Saldos") {
                            val groups = groupAccounts(state.shownAccounts.filter { it.id in state.balances }, state.balances)
                            if (state.balances.size > 1) {
                                Text(formatMoney(state.balances.values.sum()), Modifier.padding(bottom = 10.dp), style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.SemiBold)
                                ShareBar(groups)
                            }
                            AccountGroups(groups, state.balances, missing = null, onClick = null)
                }
            }
                }
            }
        }
    }
    detail?.let { DetailSheet(it, state, onOpen) { detail = null } }
}

@Composable
private fun Breakdown(state: UiState, month: YearMonth, summary: MonthSummary, onDetail: (Detail) -> Unit) {
    var income by rememberSaveable { mutableStateOf(false) }
    val name = if (income) "Ingresos" else "Gastos"
    val categories = (if (income) summary.incomeByCategory else summary.byCategory).entries.sortedByDescending { it.value }
    val accounts = (if (income) summary.incomeByAccount else summary.byAccount).entries.sortedByDescending { it.value }
    FlowSwitch(income) { income = it }
    Section("$name por categoría") {
        if (categories.isEmpty()) Muted(if (income) "Sin ingresos este mes." else "Sin gastos este mes.")
        val top = categories.maxOfOrNull { it.value }?.coerceAtLeast(1) ?: 1
        categories.forEach { (category, total) ->
            val limit = state.budgets[category].takeIf { !income }
            Line(
                "${category.icon}  ${category.label}", value = formatMoney(total) + (limit?.let { " / ${formatMoney(it)}" } ?: ""),
                onClick = { onDetail(Detail("$name: ${category.label}", state.flow(month, income).filter { it.category == category })) },
            )
            val color = when {
                income -> LocalMoneyColors.current.income
                limit != null && total >= limit -> LocalMoneyColors.current.warning
                else -> LocalMoneyColors.current.expense
            }
            Bar(total.toFloat() / (limit ?: top), color)
        }
    }
    if (accounts.size > 1) {
        Section("$name por cuenta") {
            accounts.forEach { (id, total) ->
                val label = state.accountLabel(id) ?: id
                Line(label, value = formatMoney(total), onClick = { onDetail(Detail("$name: $label", state.flow(month, income).filter { it.accountId == id })) })
                Bar(total.toFloat() / accounts.first().value.coerceAtLeast(1), bankOf(id).color())
            }
        }
    }
}

@Composable
private fun ReviewCard(movement: MovementEntity, state: UiState, act: Act, onOpen: (Long) -> Unit) = Panel(highlight = true) {
    val remove = LocalUndoable.current
    val other = state.movement(movement.reviewOf)
    fun describe(m: MovementEntity) = listOfNotNull(
        formatMoney(m.amountMinor, m.currency), m.concept.ifEmpty { null },
        state.sources[m.id]?.joinToString { it.label }, m.date(state.zone).short(),
    ).joinToString(" · ")

    when {
        other != null -> {
            Text("¿Es el mismo pago?", fontWeight = FontWeight.Medium)
            Text(describe(other))
            Text(describe(movement))
            if (movement.reviewReason == Reason.DIFFERENT_AMOUNT && other.currency == movement.currency) {
                Text("Difieren en ${formatMoney(kotlin.math.abs(other.amountMinor - movement.amountMinor), movement.currency)}", color = LocalMoneyColors.current.warning)
            }
            Muted(
                when (movement.reviewReason) {
                    Reason.LATE -> "Mismo importe, pero llegaron con mucha diferencia de tiempo."
                    Reason.DIFFERENT_AMOUNT -> "Mismo comercio, con importe o moneda distintos."
                    Reason.DIFFERENT_MERCHANT -> "Mismo importe y hora, con nombres distintos."
                    else -> "El mismo aviso ha llegado dos veces seguidas."
                },
            )
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Button(onClick = { act { resolveReview(movement.id, same = true) } }) { Text("Es el mismo") }
                SecondaryButton("Son dos", onClick = { act { resolveReview(movement.id, same = false) } })
            }
        }
        movement.currency != EUR -> {
            Text("Pago en otra moneda", fontWeight = FontWeight.Medium)
            Text(describe(movement))
            val client = LocalContext.current.piggy.quotes
            // The rate is asked for only now, with the app open, and kept for an hour.
            val estimate by produceState<Long?>(null, movement.currency, movement.amountMinor) {
                value = client.euroRate(movement.currency)?.let { estimateEuroMinor(movement.amountMinor, movement.currency, it) }
            }
            estimate?.let { Text("Unos ${formatMoney(it)} al cambio de hoy", color = LocalMoneyColors.current.warning) }
            Muted("Se completará con el aviso del banco. También puedes poner el importe en euros.")
            TextButton(onClick = { onOpen(movement.id) }) { Text("Poner importe") }
        }
        else -> {
            Text("¿Gasto o ingreso?", fontWeight = FontWeight.Medium)
            Text(describe(movement))
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Button(onClick = { act { confirmDirection(movement.id, income = false) } }) { Text("Gasto") }
                SecondaryButton("Ingreso", onClick = { act { confirmDirection(movement.id, income = true) } })
                TextButton(onClick = { remove("Movimiento descartado") { deleteUndoable(movement.id) } }) { Text("Descartar") }
            }
        }
    }
}

/** Looked at once when the screen opens, never in the background. */
@Composable
private fun SilentBanks(state: UiState) {
    val app = LocalContext.current.piggy
    var dismissed by rememberSaveable { mutableStateOf(false) }
    val silent by produceState(emptyList<Silent>(), state.listening) {
        value = if (!NoticeListener.isEnabled(app) || !NoticeListener.isAllowed(app)) emptyList() else withContext(Dispatchers.IO) {
            silentSources(app.ledger.sourceActivity().associate { it.source to (it.lastAt to it.total) }, state.listening, System.currentTimeMillis())
        }
    }
    if (dismissed || silent.isEmpty()) return
    Section("Sin avisos") {
        Panel(highlight = true) {
            silent.forEach { Text("${it.source.label} lleva ${it.days} días sin avisos.", fontWeight = FontWeight.Medium) }
            Muted("Puede que no hayas pagado con ellos, o que la app haya cambiado sus avisos o los tenga silenciados.")
            TextButton(onClick = { dismissed = true }) { Text("Entendido") }
        }
    }
}
