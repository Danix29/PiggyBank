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
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import io.github.danix29.piggybank.R
import io.github.danix29.piggybank.SPANISH
import io.github.danix29.piggybank.core.Reason
import io.github.danix29.piggybank.data.EUR
import io.github.danix29.piggybank.data.MovementEntity
import io.github.danix29.piggybank.formatMoney
import io.github.danix29.piggybank.short
import java.time.LocalDate
import java.time.YearMonth
import java.time.format.DateTimeFormatter

private val monthName = DateTimeFormatter.ofPattern("MMMM yyyy", SPANISH)

@Composable
fun HomeScreen(state: UiState, act: Act, onOpen: (Long) -> Unit, onPlan: () -> Unit) {
    var back by rememberSaveable { mutableIntStateOf(0) }
    val month = YearMonth.now().minusMonths(back.toLong())
    val summary = remember(state, month) { state.summary(month) }
    val previous = remember(state, month) { state.summary(month.minusMonths(1)) }

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp).padding(bottom = 24.dp)) {
        Row(Modifier.fillMaxWidth().padding(top = 8.dp), Arrangement.SpaceBetween, Alignment.CenterVertically) {
            IconButton(onClick = { back++ }) { Glyph(R.drawable.ic_back, "Mes anterior") }
            Text(month.format(monthName).replaceFirstChar { it.uppercase() }, style = MaterialTheme.typography.titleMedium)
            IconButton(onClick = { back-- }, enabled = back > 0) {
                Glyph(R.drawable.ic_next, "Mes siguiente", if (back > 0) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.outlineVariant)
            }
        }
        Text(
            formatMoney(summary.net), Modifier.padding(top = 12.dp),
            style = MaterialTheme.typography.displayMedium, fontWeight = FontWeight.SemiBold,
        )
        Muted("Ingresos ${formatMoney(summary.income)}  ·  Gastos ${formatMoney(summary.expense)}")
        if (previous.expense > 0) {
            val change = summary.expense - previous.expense
            Muted("${formatMoney(kotlin.math.abs(change))} ${if (change > 0) "más" else "menos"} de gasto que el mes anterior")
        }

        SetupCard()

        if (state.reviews.isNotEmpty()) {
            Section("Por revisar (${state.reviews.size})") { state.reviews.take(5).forEach { ReviewCard(it, state, act, onOpen) } }
        }
        if (state.recurring.isNotEmpty()) {
            Section("Próximos pagos") {
                state.recurring.take(3).forEach { payment ->
                    val due = LocalDate.ofEpochDay(payment.nextDueDay)
                    val missing = state.shortfalls.find { it.recurringId == payment.id }
                    val account = state.accountLabel(payment.accountId)
                    Line(
                        payment.name,
                        if (missing == null) "${due.short()} · $account" else "${due.short()} · Faltan ${formatMoney(missing.missingMinor)} en $account",
                        formatMoney(payment.amountMinor),
                        if (missing == null) MaterialTheme.colorScheme.onSurface else LocalMoneyColors.current.warning,
                        onClick = onPlan,
                    )
                }
            }
        }
        if (summary.byCategory.isNotEmpty()) {
            Section("Gasto por categoría") {
                val top = summary.byCategory.values.max().coerceAtLeast(1)
                summary.byCategory.entries.sortedByDescending { it.value }.forEach { (category, spent) ->
                    val limit = state.budgets[category]
                    Line("${category.icon}  ${category.label}", value = formatMoney(spent) + (limit?.let { " / ${formatMoney(it)}" } ?: ""))
                    val over = limit != null && spent >= limit
                    Bar(spent.toFloat() / (limit ?: top), if (over) LocalMoneyColors.current.warning else MaterialTheme.colorScheme.primary)
                }
            }
        } else if (state.movements.isEmpty()) {
            Section("Movimientos") { Muted("Aquí aparecerá tu próximo pago en cuanto llegue el aviso del banco.") }
        }
        if (summary.byAccount.size > 1) {
            Section("Gasto por cuenta") {
                summary.byAccount.entries.sortedByDescending { it.value }
                    .forEach { (id, spent) -> Line(state.accountLabel(id) ?: id, value = formatMoney(spent)) }
            }
        }
        if (state.balances.isNotEmpty()) {
            Section("Saldos") {
                state.accounts.filter { it.id in state.balances }.forEach { Line(it.label, value = formatMoney(state.balances.getValue(it.id))) }
                if (state.balances.size > 1) Line("Total", value = formatMoney(state.balances.values.sum()))
            }
        }
    }
}

@Composable
private fun ReviewCard(movement: MovementEntity, state: UiState, act: Act, onOpen: (Long) -> Unit) = Panel(highlight = true) {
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
            Muted("Se completará con el aviso del banco. También puedes poner el importe en euros.")
            TextButton(onClick = { onOpen(movement.id) }) { Text("Poner importe") }
        }
        else -> {
            Text("¿Gasto o ingreso?", fontWeight = FontWeight.Medium)
            Text(describe(movement))
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Button(onClick = { act { confirmDirection(movement.id, income = false) } }) { Text("Gasto") }
                SecondaryButton("Ingreso", onClick = { act { confirmDirection(movement.id, income = true) } })
                TextButton(onClick = { act { delete(movement.id) } }) { Text("Descartar") }
            }
        }
    }
}
