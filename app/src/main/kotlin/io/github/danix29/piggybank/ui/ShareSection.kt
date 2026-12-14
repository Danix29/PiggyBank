package io.github.danix29.piggybank.ui

import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import io.github.danix29.piggybank.core.matchSettlement
import io.github.danix29.piggybank.core.open
import io.github.danix29.piggybank.data.MAX_PLAN_NAME
import io.github.danix29.piggybank.data.MovementEntity
import io.github.danix29.piggybank.formatMoney
import io.github.danix29.piggybank.parseTypedAmount

/** What a payment can be linked to: a debt it reduces, someone who owes part of it, or the money owed it settles. */
@Composable
fun ShareSection(movement: MovementEntity, state: UiState, act: Act) {
    var sharing by rememberSaveable { mutableStateOf(false) }
    if (movement.amountMinor < 0) {
        if (state.debts.isNotEmpty() && movement.transferId == null) {
            Text("¿Reduce una deuda?", fontWeight = FontWeight.Medium)
            Choices(state.debts, state.debts.find { it.id == movement.debtId }, { it.name }) { debt -> act { setDebtOf(movement.id, if (movement.debtId == debt.id) null else debt.id) } }
        }
        if (movement.transferId == null && !movement.excluded) TextButton(onClick = { sharing = true }) { Text("Alguien me debe parte de esto") }
    } else if (movement.refundOf == null && !movement.excluded) {
        val open = state.owed.filter { it.toCore().open() >= movement.amountMinor }
        val guess = matchSettlement(movement.amountMinor, movement.concept, state.owed.map { it.toCore() })?.let { id -> state.owed.find { it.id == id } }
        if (open.isNotEmpty()) {
            Text("¿Salda lo que te deben?", fontWeight = FontWeight.Medium)
            guess?.let {
                Panel(highlight = true) {
                    Text("Parece el pago de ${it.who}.")
                    Muted("No contará como ingreso: se resta del gasto compartido.")
                    Button(onClick = { act { settleOwed(it.id, movement.id) } }) { Text("Sí, salda lo de ${it.who}") }
                }
            }
            Choices(open.filter { it != guess }, null, { "${it.who} · ${formatMoney(it.toCore().open())}" }) { owed -> act { settleOwed(owed.id, movement.id) } }
        }
    }
    if (sharing) ShareEditor(movement, act) { sharing = false }
}

@Composable
private fun ShareEditor(movement: MovementEntity, act: Act, onClose: () -> Unit) {
    var who by rememberSaveable { mutableStateOf("") }
    var amount by rememberSaveable { mutableStateOf(typed(-movement.amountMinor / 2)) }
    val minor = parseTypedAmount(amount)?.takeIf { it in 1..-movement.amountMinor }
    Sheet(onClose) {
        Text("Alguien me debe", style = MaterialTheme.typography.titleLarge)
        OutlinedTextField(who, { who = it.take(MAX_PLAN_NAME) }, Modifier.fillMaxWidth(), singleLine = true, label = { Text("Quién") })
        AmountField(amount, "Cuánto te debe") { amount = it }
        Muted("Cuando te lo devuelva, salda desde su ingreso y se resta de este gasto en vez de contar como ingreso.")
        Row {
            Button(enabled = who.isNotBlank() && minor != null, onClick = { act { addOwed(who, minor!!, movement.concept, movement.id) }; onClose() }) { Text("Guardar") }
            TextButton(onClick = onClose) { Text("Cancelar") }
        }
    }
}
