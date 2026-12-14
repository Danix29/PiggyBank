package io.github.danix29.piggybank.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import io.github.danix29.piggybank.core.CHARGE_DAYS
import io.github.danix29.piggybank.core.Category
import io.github.danix29.piggybank.core.Frequency
import io.github.danix29.piggybank.core.effectiveLimit
import io.github.danix29.piggybank.core.merchantKey
import io.github.danix29.piggybank.core.nextDate
import io.github.danix29.piggybank.data.DismissedSuggestionEntity
import io.github.danix29.piggybank.data.MovementEntity
import io.github.danix29.piggybank.data.RecurringEntity
import io.github.danix29.piggybank.formatMoney
import io.github.danix29.piggybank.parseTypedAmount
import io.github.danix29.piggybank.short
import java.time.LocalDate
import java.time.YearMonth

@Composable
fun PlanningScreen(state: UiState, act: Act) {
    var budget by rememberSaveable { mutableStateOf<Category?>(null) }
    var editing by remember { mutableStateOf<RecurringEntity?>(null) }
    val spent = remember(state) { state.summary(YearMonth.now()).byCategory }
    val today = LocalDate.now()
    val remove = LocalUndoable.current

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp).padding(bottom = 24.dp)) {
        Section("Pagos recurrentes") {
            if (state.recurring.isEmpty()) Muted("Añade recibos y suscripciones para saber si tendrás saldo cuando lleguen.")
            state.recurring.forEach { payment ->
                val due = LocalDate.ofEpochDay(payment.nextDueDay)
                val missing = state.shortfalls.find { it.recurringId == payment.id }
                val late = today > due.plusDays(CHARGE_DAYS)
                Panel(highlight = missing != null || late) {
                    Line(
                        payment.name,
                        listOfNotNull(payment.frequency.label, due.short(), state.accountLabel(payment.accountId), "Ingreso".takeIf { payment.income }, "En pausa".takeIf { payment.paused }).joinToString(" · "),
                        (if (payment.income) "+" else "") + formatMoney(payment.amountMinor),
                        if (payment.income) LocalMoneyColors.current.income else Color.Unspecified, onClick = { editing = payment },
                    )
                    if (missing != null) Text("Faltan ${formatMoney(missing.missingMinor)} en la cuenta.", color = LocalMoneyColors.current.warning)
                    if (payment.accountId !in state.balances) Muted("Pon el saldo de la cuenta en Ajustes para recibir alertas.")
                    if (late) {
                        Text("Cobro no detectado.", color = LocalMoneyColors.current.warning)
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            Button(onClick = { act { advanceRecurring(payment.id) } }) { Text("Ya pagado") }
                            SecondaryButton("Omitir este", onClick = { act { advanceRecurring(payment.id) } })
                        }
                    }
                }
            }
            SecondaryButton("Añadir pago recurrente", onClick = { editing = blankRecurring() })
        }
        GoalsSection(state, act)
        DebtsSection(state, act)
        OwedSection(state, act)
        TripsSection(state, act)
        PriceRises(state, act)
        UpcomingSection(state)
        ForecastSection(state)
        SubscriptionsSection(state, act)
        if (state.suggestions.isNotEmpty()) {
            Section("Parecen recurrentes") {
                state.suggestions.take(5).forEach { s ->
                    Panel {
                        Line(s.name, "${s.frequency.label} · próximo ${s.nextDue.short()} · ${state.accountLabel(s.accountId)}", formatMoney(s.amountMinor))
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            Button(onClick = {
                                val category = state.movements.firstOrNull { merchantKey(it.concept) == merchantKey(s.name) }?.category ?: Category.OTHER
                                act {
                                    saveRecurring(
                                        RecurringEntity(
                                            name = s.name, amountMinor = s.amountMinor, accountId = s.accountId, category = category,
                                            frequency = s.frequency, anchorDay = s.anchorDay, nextDueDay = s.nextDue.toEpochDay(),
                                        ),
                                    )
                                }
                            }) { Text("Añadir") }
                            TextButton(onClick = { remove("Sugerencia descartada") { dismissSuggestionUndoable(DismissedSuggestionEntity(s.accountId, merchantKey(s.name))) } }) { Text("No lo es") }
                        }
                    }
                }
            }
        }
        Section("Presupuestos del mes") {
            BudgetOptions(state, act)
            val rollover = state.budgetSettings.rollover
            val lastMonth = remember(state) { state.summary(YearMonth.now(state.zone).minusMonths(1)).byCategory }
            Category.entries.filter { !it.internal }.sortedByDescending { state.budgets[it] ?: 0 }.forEach { category ->
                val own = state.budgets[category]
                val limit = own?.let { effectiveLimit(it, lastMonth[category] ?: 0, rollover) }
                val used = spent[category] ?: 0
                Line(
                    "${category.icon}  ${category.label}", if (limit != null && limit != own) "Con ${formatMoney(limit - own!!)} del mes pasado" else null,
                    value = if (limit == null) "Sin límite" else "${formatMoney(used)} / ${formatMoney(limit)}",
                    valueColor = if (limit == null) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface,
                    onClick = { budget = category },
                )
                if (limit != null) Bar(used.toFloat() / limit, if (used >= limit) LocalMoneyColors.current.warning else MaterialTheme.colorScheme.primary)
            }
        }
    }
    budget?.let { BudgetEditor(it, state.budgets[it], act) { budget = null } }
    editing?.let { RecurringEditor(it, state, act) { editing = null } }
}

@Composable
private fun BudgetEditor(category: Category, limit: Long?, act: Act, onClose: () -> Unit) {
    var text by rememberSaveable { mutableStateOf(limit?.let(::typed).orEmpty()) }
    val minor = parseTypedAmount(text)?.takeIf { it > 0 }
    Sheet(onClose) {
        Text("${category.icon}  ${category.label}", style = MaterialTheme.typography.titleLarge)
        AmountField(text, "Límite mensual") { text = it }
        Muted("Te avisaré al llegar al porcentaje que elijas en los presupuestos y al 100 %.")
        Row {
            Button(enabled = minor != null, onClick = { act { setBudget(category, minor) }; onClose() }) { Text("Guardar") }
            if (limit != null) TextButton(onClick = { act { setBudget(category, null) }; onClose() }) { Text("Quitar límite") }
        }
    }
}

private fun blankRecurring() = RecurringEntity(
    name = "", amountMinor = 0, accountId = "b100", category = Category.SUBSCRIPTIONS,
    frequency = Frequency.MONTHLY, anchorDay = LocalDate.now().plusMonths(1).dayOfMonth,
    nextDueDay = LocalDate.now().plusMonths(1).toEpochDay(),
)

/** Proposes the next monthly date that is still to come. */
fun draftOf(movement: MovementEntity, state: UiState): RecurringEntity {
    val day = movement.date(state.zone)
    val next = generateSequence(day) { nextDate(it, Frequency.MONTHLY, day.dayOfMonth) }.first { it > LocalDate.now() }
    return RecurringEntity(
        name = movement.concept, amountMinor = -movement.amountMinor, accountId = movement.accountId ?: "b100",
        category = movement.category, frequency = Frequency.MONTHLY, anchorDay = day.dayOfMonth, nextDueDay = next.toEpochDay(),
    )
}

@Composable
fun RecurringEditor(original: RecurringEntity, state: UiState, act: Act, onClose: () -> Unit) {
    var name by rememberSaveable { mutableStateOf(original.name) }
    var amount by rememberSaveable { mutableStateOf(if (original.amountMinor > 0) typed(original.amountMinor) else "") }
    var account by rememberSaveable { mutableStateOf(original.accountId) }
    var frequency by rememberSaveable { mutableStateOf(original.frequency) }
    var date by rememberSaveable { mutableStateOf(LocalDate.ofEpochDay(original.nextDueDay).format(typedDate)) }
    var income by rememberSaveable { mutableStateOf(original.income) }
    var paused by rememberSaveable { mutableStateOf(original.paused) }
    var asset by rememberSaveable { mutableStateOf(original.assetId) }
    var end by rememberSaveable { mutableStateOf(original.endDay?.let { LocalDate.ofEpochDay(it).format(typedDate) }.orEmpty()) }
    val minor = parseTypedAmount(amount)?.takeIf { it > 0 }
    val day = parseTypedDate(date)
    val endDay = parseTypedDate(end)

    Sheet(onClose) {
        Text(if (original.id == 0L) "Nuevo pago recurrente" else "Pago recurrente", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Medium)
        OutlinedTextField(
            name, { name = it }, Modifier.fillMaxWidth(), singleLine = true, label = { Text("Nombre") },
            supportingText = { Text("Usa el nombre que muestra tu banco para reconocer el cobro.") },
        )
        AmountField(amount, "Importe") { amount = it }
        Toggle("Es un ingreso", "Una nómina o una renta que esperas. Nunca falta saldo por ella.", income) { income = it }
        Choices(Frequency.entries, frequency, { it.label }) { frequency = it }
        DateField(date, "Próximo cobro (día/mes/año)") { date = it }
        OutlinedTextField(
            end, { end = it }, Modifier.fillMaxWidth(), singleLine = true, label = { Text("Último cobro (opcional)") }, placeholder = { Text("día/mes/año") },
            isError = end.isNotBlank() && endDay == null,
        )
        if (state.assets.isNotEmpty() && !income) {
            Muted("¿Es una aportación a una inversión?")
            Choices(state.assets, state.assets.find { it.id == asset }, { it.name }) { asset = if (asset == it.id) null else it.id }
        }
        if (original.id != 0L) Toggle("En pausa", "No cuenta para las alertas ni se reconoce su cobro hasta que la reactives.", paused) { paused = it }
        Choices(groupAccounts(state.shownAccounts, state.balances).flatMap { it.accounts }, state.accounts.find { it.id == account }, { it.label }, icon = { BankDot(bankOf(it.id)) }) { account = it.id }
        Row {
            Button(
                enabled = name.isNotBlank() && minor != null && day != null && (end.isBlank() || endDay != null),
                onClick = {
                    // The original day is kept unless the date changes, so day 31 survives February.
                    val anchor = if (day!!.toEpochDay() == original.nextDueDay) original.anchorDay else day.dayOfMonth
                    val saved = original.copy(
                        name = name.trim(), amountMinor = minor!!, accountId = account, frequency = frequency,
                        anchorDay = anchor, nextDueDay = day.toEpochDay(), income = income, paused = paused, endDay = endDay?.toEpochDay(), assetId = asset.takeIf { !income },
                    )
                    act { saveRecurring(saved) }
                    onClose()
                },
            ) { Text("Guardar") }
            if (original.id != 0L) {
                TextButton(onClick = { act { deleteRecurring(original.id) }; onClose() }) { Text("Eliminar", color = MaterialTheme.colorScheme.error) }
            }
        }
    }
}
