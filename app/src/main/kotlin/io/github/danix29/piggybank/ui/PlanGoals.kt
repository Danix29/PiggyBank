package io.github.danix29.piggybank.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import io.github.danix29.piggybank.SPANISH
import io.github.danix29.piggybank.core.Goal
import io.github.danix29.piggybank.core.Wish
import io.github.danix29.piggybank.core.covers
import io.github.danix29.piggybank.core.debtRemaining
import io.github.danix29.piggybank.core.emergencyMonths
import io.github.danix29.piggybank.core.monthlyNeeded
import io.github.danix29.piggybank.core.monthsToReach
import io.github.danix29.piggybank.core.open
import io.github.danix29.piggybank.core.orderedWishes
import io.github.danix29.piggybank.core.paymentsLeft
import io.github.danix29.piggybank.core.progress
import io.github.danix29.piggybank.core.remaining
import io.github.danix29.piggybank.core.tripDailyAllowance
import io.github.danix29.piggybank.core.tripTag
import io.github.danix29.piggybank.data.DebtEntity
import io.github.danix29.piggybank.data.GoalEntity
import io.github.danix29.piggybank.data.MAX_PLAN_NAME
import io.github.danix29.piggybank.data.OwedEntity
import io.github.danix29.piggybank.data.TripEntity
import io.github.danix29.piggybank.data.WishEntity
import io.github.danix29.piggybank.formatMoney
import io.github.danix29.piggybank.parseTypedAmount
import io.github.danix29.piggybank.short
import java.time.LocalDate
import java.time.YearMonth
import java.time.format.DateTimeFormatter

private val monthYear = DateTimeFormatter.ofPattern("MMMM 'de' yyyy", SPANISH)

private fun UiState.saved(goal: GoalEntity): Long = goal.accountId?.let { balances[it] }?.coerceAtLeast(0) ?: goal.savedMinor

private fun GoalEntity.core(state: UiState) = Goal(id, name, targetMinor, state.saved(this), deadlineDay)

/** Average spending of the last three months with spending, 0 when there is none. */
private fun UiState.usualSpending(): Long {
    val month = YearMonth.now(zone)
    val spent = (1L..3L).map { summary(month.minusMonths(it)).expense }.filter { it > 0 }
    return if (spent.isEmpty()) 0 else spent.sum() / spent.size
}

/** Saving goals, the emergency fund and the shopping list. */
@Composable
fun GoalsSection(state: UiState, act: Act) {
    var editing by remember { mutableStateOf<GoalEntity?>(null) }
    var wish by remember { mutableStateOf<WishEntity?>(null) }
    val today = LocalDate.now(state.zone)
    Section("Metas de ahorro") {
        if (state.goals.isEmpty()) Muted("Ponle un objetivo y una fecha a lo que quieres conseguir y te diré cuánto apartar cada mes.")
        state.goals.forEach { entity ->
            val goal = entity.core(state)
            Panel(onClick = { editing = entity }) {
                Line(goal.name, goal.deadlineDay?.let { "Para el ${LocalDate.ofEpochDay(it).short()}" }, "${formatMoney(goal.savedMinor)} / ${formatMoney(goal.targetMinor)}")
                Bar(goal.progress(), if (goal.remaining() == 0L) LocalMoneyColors.current.income else MaterialTheme.colorScheme.primary)
                monthlyNeeded(goal, today)?.takeIf { it > 0 }?.let { Muted("Apartando ${formatMoney(it)} al mes llegas a tiempo.") }
                if (goal.remaining() == 0L) Text("¡Conseguida!", color = LocalMoneyColors.current.income, fontWeight = FontWeight.Medium)
            }
        }
        SecondaryButton("Nueva meta") { editing = GoalEntity(name = "", targetMinor = 0) }
        EmergencyFund(state)
        Text("Compras previstas", fontWeight = FontWeight.Medium, modifier = Modifier.padding(top = 12.dp))
        val wishes = orderedWishes(state.wishes.map { Wish(it.id, it.name, it.priceMinor, it.priority, it.bought) })
        if (wishes.isEmpty()) Muted("Lo que quieres comprar algún día, con su precio y lo importante que es.")
        wishes.forEach { w ->
            val entity = state.wishes.first { it.id == w.id }
            Line(
                (if (w.bought) "✓ " else "") + w.name, "Prioridad ${listOf("alta", "media", "baja")[w.priority - 1]}", formatMoney(w.priceMinor),
                if (w.bought) MaterialTheme.colorScheme.onSurfaceVariant else Color.Unspecified, onClick = { wish = entity },
            )
        }
        val pending = wishes.filter { !it.bought }.sumOf { it.priceMinor }
        if (pending > 0) Muted("En total, ${formatMoney(pending)} por comprar.")
        SecondaryButton("Nueva compra prevista") { wish = WishEntity(name = "", priceMinor = 0) }
    }
    editing?.let { GoalEditor(it, state, act) { editing = null } }
    wish?.let { WishEditor(it, act) { wish = null } }
}

@Composable
private fun EmergencyFund(state: UiState) {
    val usual = state.usualSpending()
    val liquid = state.shownAccounts.sumOf { state.balances[it.id] ?: 0 }
    val months = emergencyMonths(liquid, usual) ?: return
    Panel(highlight = months < 3) {
        Text("Fondo de emergencia", fontWeight = FontWeight.Medium)
        Text("%.1f meses de gastos".format(java.util.Locale.forLanguageTag("es"), months), style = MaterialTheme.typography.headlineSmall)
        Bar((months / 6).toFloat().coerceIn(0f, 1f), if (months < 3) LocalMoneyColors.current.warning else MaterialTheme.colorScheme.primary)
        Muted("Lo habitual es tener entre 3 y 6. Gastas unos ${formatMoney(usual)} al mes.")
    }
}

@Composable
private fun GoalEditor(original: GoalEntity, state: UiState, act: Act, onClose: () -> Unit) {
    var name by rememberSaveable { mutableStateOf(original.name) }
    var target by rememberSaveable { mutableStateOf(original.targetMinor.takeIf { it > 0 }?.let(::typed).orEmpty()) }
    var date by rememberSaveable { mutableStateOf(original.deadlineDay?.let { LocalDate.ofEpochDay(it).format(typedDate) }.orEmpty()) }
    var account by rememberSaveable { mutableStateOf(original.accountId) }
    var add by rememberSaveable { mutableStateOf("") }
    var perMonth by rememberSaveable { mutableStateOf("") }
    val targetMinor = parseTypedAmount(target)?.takeIf { it > 0 }
    val deadline = parseTypedDate(date)
    val addMinor = parseTypedAmount(add)
    val simulated = parseTypedAmount(perMonth)?.let { monthsToReach(((targetMinor ?: 0) - state.saved(original)).coerceAtLeast(0), it) }
    Sheet(onClose) {
        Text(if (original.id == 0L) "Nueva meta" else "Meta de ahorro", style = MaterialTheme.typography.titleLarge)
        OutlinedTextField(name, { name = it.take(MAX_PLAN_NAME) }, Modifier.fillMaxWidth(), singleLine = true, label = { Text("Nombre") })
        AmountField(target, "Objetivo") { target = it }
        DateField(date, "Fecha límite (opcional)") { date = it }
        Muted("Hucha o cuenta (opcional): si eliges una, lo ahorrado es su saldo.")
        Choices(state.shownAccounts, state.accounts.find { it.id == account }, { it.label }, icon = { BankDot(bankOf(it.id)) }) { account = if (account == it.id) null else it.id }
        if (original.id != 0L && account == null) {
            Muted("Aportación (con signo menos para sacar)", Modifier.padding(top = 8.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.weight(1f)) { AmountField(add, "Importe") { add = it } }
                Button(enabled = addMinor != null && addMinor != 0L, onClick = { act { addToGoal(original.id, addMinor!!) }; add = ""; onClose() }) { Text("Aportar") }
            }
        }
        Muted("Simulador", Modifier.padding(top = 8.dp))
        AmountField(perMonth, "Si ahorro al mes…") { perMonth = it }
        simulated?.let { m ->
            Text(if (m == 0L) "Ya lo tienes." else "Llegas en $m ${if (m == 1L) "mes" else "meses"}, hacia ${LocalDate.now(state.zone).plusMonths(m).format(monthYear)}.")
        }
        Row {
            Button(
                enabled = name.isNotBlank() && targetMinor != null && (date.isBlank() || deadline != null),
                onClick = {
                    val saved = original.copy(name = name, targetMinor = targetMinor!!, deadlineDay = deadline?.toEpochDay(), accountId = account)
                    act { saveGoal(saved) }
                    onClose()
                },
            ) { Text("Guardar") }
            if (original.id != 0L) TextButton(onClick = { act { deleteGoal(original.id) }; onClose() }) { Text("Eliminar", color = MaterialTheme.colorScheme.error) }
            TextButton(onClick = onClose) { Text("Cancelar") }
        }
    }
}

@Composable
private fun WishEditor(original: WishEntity, act: Act, onClose: () -> Unit) {
    var name by rememberSaveable { mutableStateOf(original.name) }
    var price by rememberSaveable { mutableStateOf(original.priceMinor.takeIf { it > 0 }?.let(::typed).orEmpty()) }
    var priority by rememberSaveable { mutableStateOf(original.priority) }
    val minor = parseTypedAmount(price)?.takeIf { it > 0 }
    Sheet(onClose) {
        Text("Compra prevista", style = MaterialTheme.typography.titleLarge)
        OutlinedTextField(name, { name = it.take(MAX_PLAN_NAME) }, Modifier.fillMaxWidth(), singleLine = true, label = { Text("Qué es") })
        AmountField(price, "Precio") { price = it }
        Choices(listOf(1, 2, 3), priority, { listOf("Alta", "Media", "Baja")[it - 1] }) { priority = it }
        Row {
            Button(enabled = name.isNotBlank() && minor != null, onClick = { val saved = original.copy(name = name, priceMinor = minor!!, priority = priority); act { saveWish(saved) }; onClose() }) { Text("Guardar") }
            if (original.id != 0L) {
                TextButton(onClick = { act { setWishBought(original.id, !original.bought) }; onClose() }) { Text(if (original.bought) "Quitar «comprada»" else "Ya la compré") }
                TextButton(onClick = { act { deleteWish(original.id) }; onClose() }) { Text("Eliminar", color = MaterialTheme.colorScheme.error) }
            }
        }
    }
}

/** Debts: what is left, and how many payments. */
@Composable
fun DebtsSection(state: UiState, act: Act) {
    var editing by remember { mutableStateOf<DebtEntity?>(null) }
    val paid = remember(state.movements) { state.movements.filter { it.debtId != null }.groupBy { it.debtId }.mapValues { (_, list) -> list.sumOf { -it.amountMinor } } }
    Section("Deudas") {
        if (state.debts.isEmpty()) Muted("Un préstamo, la hipoteca o una tarjeta. Marca en cada pago que la reduce y verás cuánto queda.")
        state.debts.forEach { debt ->
            val left = debtRemaining(debt.startMinor, paid[debt.id] ?: 0)
            Panel(onClick = { editing = debt }) {
                Line(debt.name, paymentsLeft(left, debt.installmentMinor)?.takeIf { left > 0 }?.let { "Unas $it cuotas de ${formatMoney(debt.installmentMinor)}" }, formatMoney(left))
                Bar(1f - left.toFloat() / debt.startMinor)
                if (left == 0L) Text("Pagada", color = LocalMoneyColors.current.income, fontWeight = FontWeight.Medium)
            }
        }
        SecondaryButton("Nueva deuda") { editing = DebtEntity(name = "", startMinor = 0) }
    }
    editing?.let { DebtEditor(it, act) { editing = null } }
}

@Composable
private fun DebtEditor(original: DebtEntity, act: Act, onClose: () -> Unit) {
    var name by rememberSaveable { mutableStateOf(original.name) }
    var start by rememberSaveable { mutableStateOf(original.startMinor.takeIf { it > 0 }?.let(::typed).orEmpty()) }
    var installment by rememberSaveable { mutableStateOf(original.installmentMinor.takeIf { it > 0 }?.let(::typed).orEmpty()) }
    val startMinor = parseTypedAmount(start)?.takeIf { it > 0 }
    val installmentMinor = if (installment.isBlank()) 0 else parseTypedAmount(installment)?.takeIf { it > 0 }
    Sheet(onClose) {
        Text("Deuda", style = MaterialTheme.typography.titleLarge)
        OutlinedTextField(name, { name = it.take(MAX_PLAN_NAME) }, Modifier.fillMaxWidth(), singleLine = true, label = { Text("Nombre") })
        AmountField(start, "Lo que debes ahora") { start = it }
        AmountField(installment, "Cuota (opcional)") { installment = it }
        Muted("Cada pago que enlaces a la deuda desde su movimiento la reduce.")
        Row {
            Button(enabled = name.isNotBlank() && startMinor != null && installmentMinor != null, onClick = { val saved = original.copy(name = name, startMinor = startMinor!!, installmentMinor = installmentMinor!!); act { saveDebt(saved) }; onClose() }) { Text("Guardar") }
            if (original.id != 0L) TextButton(onClick = { act { deleteDebt(original.id) }; onClose() }) { Text("Eliminar", color = MaterialTheme.colorScheme.error) }
        }
    }
}

/** Who owes the user money for shared expenses. */
@Composable
fun OwedSection(state: UiState, act: Act) {
    val open = state.owed.filter { it.toCore().open() > 0 }
    var settling by remember { mutableStateOf<OwedEntity?>(null) }
    if (state.owed.isEmpty()) return
    Section("Te deben") {
        Text(formatMoney(open.sumOf { it.toCore().open() }), style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.SemiBold)
        state.owed.forEach { owed ->
            val left = owed.toCore().open()
            Line(owed.who, owed.concept.ifBlank { null }, if (left == 0L) "Saldado" else formatMoney(left), onClick = { settling = owed })
        }
    }
    settling?.let { owed ->
        val left = owed.toCore().open()
        Sheet({ settling = null }) {
            Text(owed.who, style = MaterialTheme.typography.titleLarge)
            Muted(if (left == 0L) "Está saldado." else "Te debe ${formatMoney(left)} de ${formatMoney(owed.amountMinor)}.")
            Row {
                if (left > 0) Button(onClick = { act { settleOwedAmount(owed.id, left) }; settling = null }) { Text("Me lo ha dado") }
                TextButton(onClick = { act { deleteOwed(owed.id) }; settling = null }) { Text("Eliminar", color = MaterialTheme.colorScheme.error) }
            }
            if (left > 0) Muted("Si te lo ha enviado por Bizum, abre ese ingreso en Movimientos y salda desde ahí: así no cuenta como ingreso.")
        }
    }
}

/** Trips with their own dates and budget. */
@Composable
fun TripsSection(state: UiState, act: Act) {
    var editing by remember { mutableStateOf<TripEntity?>(null) }
    val today = LocalDate.now(state.zone)
    Section("Viajes") {
        if (state.trips.isEmpty()) Muted("Con fechas y presupuesto, lo que gastes esos días se etiqueta solo.")
        state.trips.forEach { entity ->
            val trip = entity.toCore()
            val tag = tripTag(trip)
            val spent = state.movements.filter { it.amountMinor < 0 && !it.internal && !it.pending && tag in state.tags[it.id].orEmpty() }.sumOf { -it.amountMinor }
            val active = trip.covers(today.toEpochDay())
            Panel(highlight = active, onClick = { editing = entity }) {
                Line(trip.name, "${LocalDate.ofEpochDay(trip.startDay).short()} – ${LocalDate.ofEpochDay(trip.endDay).short()}" + if (active) " · en curso" else "", formatMoney(spent) + (trip.budgetMinor?.let { " / ${formatMoney(it)}" } ?: ""))
                trip.budgetMinor?.let { Bar((spent.toFloat() / it).coerceIn(0f, 1f), if (spent > it) LocalMoneyColors.current.warning else MaterialTheme.colorScheme.primary) }
                tripDailyAllowance(trip, spent, today)?.let { Muted(if (it >= 0) "Te quedan ${formatMoney(it)} al día." else "Te has pasado del presupuesto.") }
                Muted("Etiqueta: #$tag")
            }
        }
        SecondaryButton("Nuevo viaje") { editing = TripEntity(name = "", startDay = today.toEpochDay(), endDay = today.plusDays(7).toEpochDay()) }
        if (state.trips.isNotEmpty()) Muted("Los gastos en otra divisa cuentan cuando tienen su equivalente en euros.")
    }
    editing?.let { TripEditor(it, act) { editing = null } }
}

@Composable
private fun TripEditor(original: TripEntity, act: Act, onClose: () -> Unit) {
    var name by rememberSaveable { mutableStateOf(original.name) }
    var from by rememberSaveable { mutableStateOf(LocalDate.ofEpochDay(original.startDay).format(typedDate)) }
    var to by rememberSaveable { mutableStateOf(LocalDate.ofEpochDay(original.endDay).format(typedDate)) }
    var budget by rememberSaveable { mutableStateOf(original.budgetMinor?.let(::typed).orEmpty()) }
    val start = parseTypedDate(from)
    val end = parseTypedDate(to)
    val budgetMinor = if (budget.isBlank()) null else parseTypedAmount(budget)?.takeIf { it > 0 }
    val valid = name.isNotBlank() && start != null && end != null && end >= start && (budget.isBlank() || budgetMinor != null)
    Sheet(onClose) {
        Text(if (original.id == 0L) "Nuevo viaje" else "Viaje", style = MaterialTheme.typography.titleLarge)
        OutlinedTextField(name, { name = it.take(MAX_PLAN_NAME) }, Modifier.fillMaxWidth(), singleLine = true, label = { Text("Nombre") })
        DateField(from, "Desde (día/mes/año)") { from = it }
        DateField(to, "Hasta") { to = it }
        AmountField(budget, "Presupuesto (opcional)") { budget = it }
        Muted("Todo lo que gastes entre esas fechas lleva la etiqueta del viaje, también lo anterior que ya tengas.")
        Row {
            Button(enabled = valid, onClick = { val saved = original.copy(name = name, startDay = start!!.toEpochDay(), endDay = end!!.toEpochDay(), budgetMinor = budgetMinor); act { saveTrip(saved) }; onClose() }) { Text("Guardar") }
            if (original.id != 0L) TextButton(onClick = { act { deleteTrip(original.id) }; onClose() }) { Text("Eliminar", color = MaterialTheme.colorScheme.error) }
        }
    }
}
