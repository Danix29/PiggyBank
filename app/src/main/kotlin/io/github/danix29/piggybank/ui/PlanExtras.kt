package io.github.danix29.piggybank.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import io.github.danix29.piggybank.SPANISH
import io.github.danix29.piggybank.core.BudgetSettings
import io.github.danix29.piggybank.core.Category
import io.github.danix29.piggybank.core.SettingKeys
import io.github.danix29.piggybank.core.balanceForecast
import io.github.danix29.piggybank.core.dailyAllowance
import io.github.danix29.piggybank.core.priceRose
import io.github.danix29.piggybank.core.proposeLimits
import io.github.danix29.piggybank.core.upcomingDues
import io.github.danix29.piggybank.core.yearlyCost
import io.github.danix29.piggybank.data.RecurringEntity
import io.github.danix29.piggybank.formatMoney
import io.github.danix29.piggybank.parseTypedAmount
import io.github.danix29.piggybank.short
import java.time.LocalDate
import java.time.YearMonth
import java.time.format.DateTimeFormatter

private val dayTitle = DateTimeFormatter.ofPattern("EEEE d 'de' MMMM", SPANISH)

/** The payments and incomes of the next thirty days, day by day. */
@Composable
fun UpcomingSection(state: UiState) {
    val today = LocalDate.now(state.zone)
    val dues = remember(state.recurring) { upcomingDues(state.recurring.map { it.toCore() }, today, 30) }
    if (dues.isEmpty()) return
    Section("Próximos 30 días") {
        dues.groupBy { it.date }.forEach { (date, list) ->
            Muted(date.format(dayTitle).replaceFirstChar { it.uppercase() }, Modifier.padding(top = 8.dp))
            list.forEach { due ->
                val income = due.payment.income
                Line(
                    due.payment.name, state.accountLabel(due.payment.accountId), (if (income) "+" else "-") + formatMoney(due.payment.amountMinor),
                    if (income) LocalMoneyColors.current.income else MaterialTheme.colorScheme.onSurface,
                )
            }
        }
        val out = dues.filter { !it.payment.income }.sumOf { it.payment.amountMinor }
        val into = dues.filter { it.payment.income }.sumOf { it.payment.amountMinor }
        Muted("En total salen ${formatMoney(out)}" + if (into > 0) " y entran ${formatMoney(into)}." else ".", Modifier.padding(top = 8.dp))
    }
}

/** The balance of each account day by day until a month from now, with the lowest point. */
@Composable
fun ForecastSection(state: UiState) {
    val today = LocalDate.now(state.zone)
    val forecasts = remember(state.recurring, state.balances) {
        val core = state.recurring.map { it.toCore() }.filter { !it.paused }
        state.accounts.filter { account -> state.balances[account.id] != null && core.any { it.accountId == account.id } }.map { account ->
            account to balanceForecast(state.balances.getValue(account.id), core.filter { it.accountId == account.id }, today, 30)
        }
    }
    if (forecasts.isEmpty()) return
    Section("Previsión de saldo") {
        forecasts.forEach { (account, line) ->
            val lowest = line.min()
            val day = today.plusDays(line.indexOf(lowest).toLong())
            val limit = account.minBalanceMinor ?: 0
            Panel(highlight = lowest < limit) {
                Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) { BankDot(bankOf(account.id)); Text(account.label, fontWeight = FontWeight.Medium) }
                    Text(formatMoney(line.last()))
                }
                Sparkline(line, if (lowest < limit) LocalMoneyColors.current.warning else MaterialTheme.colorScheme.primary)
                Muted(if (lowest == line.first()) "No baja de lo que tienes hoy." else "Lo más bajo: ${formatMoney(lowest)} el ${day.short()}.")
            }
        }
    }
}

@Composable
private fun Sparkline(values: List<Long>, color: Color) {
    val path = remember { Path() }
    val axis = MaterialTheme.colorScheme.outlineVariant
    Canvas(Modifier.fillMaxWidth().height(48.dp)) {
        val low = minOf(values.min(), 0L)
        val span = (values.max() - low).coerceAtLeast(1).toFloat()
        fun y(v: Long) = size.height - (v - low) / span * size.height
        drawLine(axis, Offset(0f, y(0)), Offset(size.width, y(0)), 1.dp.toPx())
        path.rewind()
        values.forEachIndexed { i, v ->
            val x = size.width * i / (values.size - 1).coerceAtLeast(1)
            if (i == 0) path.moveTo(x, y(v)) else path.lineTo(x, y(v))
        }
        drawPath(path, color, style = Stroke(2.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
    }
}

/** A recurring charge that came out higher than expected. */
@Composable
fun PriceRises(state: UiState, act: Act) {
    val risen = state.recurring.filter { !it.paused && !it.income && priceRose(it.amountMinor, it.lastChargeMinor) }
    if (risen.isEmpty()) return
    Section("Han subido") {
        risen.forEach { payment ->
            val now = payment.lastChargeMinor!!
            Panel(highlight = true) {
                Text("${payment.name}: ${formatMoney(payment.amountMinor)} → ${formatMoney(now)}", fontWeight = FontWeight.Medium)
                Muted("Un ${(now - payment.amountMinor) * 100 / payment.amountMinor} % más que lo que esperabas.")
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = { act { acceptPrice(payment.id) } }) { Text("Actualizar importe") }
                    TextButton(onClick = { act { dismissPrice(payment.id) } }) { Text("Ignorar") }
                }
            }
        }
    }
}

private const val REVIEW_MONTHS = 12
private const val REVIEW_YEARLY = 6_000L
private const val ASKED_DAYS = 180L

/** What the subscriptions cost in a year, and the ones that may have been forgotten. */
@Composable
fun SubscriptionsSection(state: UiState, act: Act) {
    val today = LocalDate.now(state.zone)
    val subs = state.recurring.filter { it.category == Category.SUBSCRIPTIONS && !it.income && !it.paused }.sortedByDescending { yearlyCost(it.toCore()) }
    val uncontrolled = state.suggestions.sumOf { it.amountMinor * it.frequency.perYear }
    if (subs.isEmpty() && uncontrolled == 0L) return
    Section("Suscripciones") {
        if (subs.isNotEmpty()) {
            val yearly = subs.sumOf { yearlyCost(it.toCore()) }
            Text("${formatMoney(yearly)} al año", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.SemiBold)
            Muted("Unos ${formatMoney(yearly / 12)} al mes en ${subs.size} suscripciones.")
            subs.forEach { Line(it.name, it.frequency.label, formatMoney(yearlyCost(it.toCore())) + " /año") }
        }
        subs.filter { it.isForgotten(state, today) }.forEach { sub ->
            val months = state.movements.count { it.recurringId == sub.id }
            Panel(highlight = true) {
                Text("¿Sigues usando ${sub.name}?", fontWeight = FontWeight.Medium)
                Muted("Llevas $months cobros y son ${formatMoney(yearlyCost(sub.toCore()))} al año.")
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = { act { setSetting(askedKey(sub.id), today.toEpochDay().toString()) } }) { Text("Sí, la uso") }
                    TextButton(onClick = { act { setRecurringPaused(sub.id, true) } }) { Text("Ya la cancelé") }
                }
            }
        }
        if (uncontrolled > 0) Muted("Hay cobros que se repiten y no tienes controlados: ${formatMoney(uncontrolled)} al año. Mira «Parecen recurrentes».", Modifier.padding(top = 8.dp))
    }
}

private fun askedKey(id: Long) = "sub.ok.$id"

/** Paid for a year or more, costly, and not confirmed as useful in the last months. */
private fun RecurringEntity.isForgotten(state: UiState, today: LocalDate): Boolean {
    val charges = state.movements.filter { it.recurringId == id }
    if (charges.size < REVIEW_MONTHS || yearlyCost(toCore()) < REVIEW_YEARLY) return false
    val asked = state.appSettings[askedKey(id)]?.toLongOrNull() ?: return true
    return today.toEpochDay() - asked > ASKED_DAYS
}

/** The options of the budgets: the total, what is left over, and when to warn. */
@Composable
fun BudgetOptions(state: UiState, act: Act) {
    val options = state.budgetSettings
    var editing by rememberSaveable { mutableStateOf(false) }
    var proposing by rememberSaveable { mutableStateOf(false) }
    val today = LocalDate.now(state.zone)
    Line(
        "Presupuesto de todo el mes", if (options.totalMinor == null) "Sin límite total" else null,
        options.totalMinor?.let { "${formatMoney(state.summary(YearMonth.from(today)).expense)} / ${formatMoney(it)}" } ?: "Poner", onClick = { editing = true },
    )
    val budget = options.totalMinor ?: state.budgets.values.sum().takeIf { it > 0 }
    dailyAllowance(budget ?: 0, state.summary(YearMonth.from(today)).expense, today)?.let {
        Text(if (it >= 0) "Te quedan ${formatMoney(it)} al día este mes." else "Has pasado el presupuesto del mes.", fontWeight = FontWeight.Medium, color = if (it >= 0) Color.Unspecified else LocalMoneyColors.current.warning)
    }
    Toggle("Sumar lo que sobra", "Lo que no gastaste de un límite el mes pasado se suma a este, hasta un mes más.", options.rollover) { on -> act { setSetting(SettingKeys.ROLLOVER, if (on) "1" else null) } }
    Muted("Avisar al llegar al", Modifier.padding(top = 8.dp))
    Choices(BudgetSettings.WARN_CHOICES, options.warnPercent, { "$it %" }) { value -> act { setSetting(SettingKeys.WARN_PERCENT, value.toString()) } }
    SecondaryButton("Proponer límites con mis últimos meses") { proposing = true }
    if (editing) TotalBudgetEditor(options.totalMinor, act) { editing = false }
    if (proposing) ProposeLimitsSheet(state, act) { proposing = false }
}

@Composable
private fun TotalBudgetEditor(current: Long?, act: Act, onClose: () -> Unit) {
    var text by rememberSaveable { mutableStateOf(current?.let(::typed).orEmpty()) }
    val minor = parseTypedAmount(text)?.takeIf { it > 0 }
    Sheet(onClose) {
        Text("Presupuesto de todo el mes", style = MaterialTheme.typography.titleLarge)
        AmountField(text, "Límite del mes") { text = it }
        Muted("Cuenta todos los gastos del mes, también los de categorías sin límite propio.")
        Row {
            Button(enabled = minor != null, onClick = { act { setSetting(SettingKeys.TOTAL_BUDGET, minor.toString()) }; onClose() }) { Text("Guardar") }
            if (current != null) TextButton(onClick = { act { setSetting(SettingKeys.TOTAL_BUDGET, null) }; onClose() }) { Text("Quitar límite") }
        }
    }
}

/** Limits from what was really spent in the last three months. Nothing changes until one is accepted. */
@Composable
private fun ProposeLimitsSheet(state: UiState, act: Act, onClose: () -> Unit) {
    val month = YearMonth.now(state.zone)
    val proposals = remember(state) { proposeLimits((1L..3L).map { state.summary(month.minusMonths(it)).byCategory }).entries.sortedByDescending { it.value } }
    Sheet(onClose) {
        Text("Límites propuestos", style = MaterialTheme.typography.titleLarge)
        Muted("La media de lo que gastaste en cada categoría estos tres meses, más un diez por ciento. Solo las categorías con gasto en dos meses o más.")
        if (proposals.isEmpty()) Muted("Aún no hay meses suficientes.")
        proposals.forEach { (category, limit) ->
            val now = state.budgets[category]
            Line("${category.icon}  ${category.label}", if (now == null) "Sin límite hoy" else "Hoy: ${formatMoney(now)}", formatMoney(limit), onClick = { act { setBudget(category, limit) } })
        }
        if (proposals.isNotEmpty()) Row {
            Button(onClick = { act { proposals.forEach { setBudget(it.key, it.value) } }; onClose() }) { Text("Aplicar todos") }
            TextButton(onClick = onClose) { Text("Cerrar") }
        }
    }
}
