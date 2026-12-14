package io.github.danix29.piggybank.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import io.github.danix29.piggybank.SPANISH
import io.github.danix29.piggybank.core.Category
import io.github.danix29.piggybank.data.MAX_NOTE
import io.github.danix29.piggybank.data.MovementEntity
import io.github.danix29.piggybank.formatMoney
import io.github.danix29.piggybank.formatSigned
import io.github.danix29.piggybank.parseTypedAmount
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import kotlin.math.abs

private val dayName = DateTimeFormatter.ofPattern("EEEE, d 'de' MMMM yyyy", SPANISH)

@Composable
fun MovementsScreen(state: UiState, onOpen: (Long) -> Unit) {
    var filter by rememberSaveable { mutableStateOf(Filter()) }
    val found = remember(state, filter) { state.filtered(filter, LocalDate.now(state.zone)) }
    val days = remember(found) { found.groupBy { it.date(state.zone) }.toList() }
    LazyColumn(contentPadding = PaddingValues(start = 20.dp, end = 20.dp, top = 12.dp, bottom = 96.dp)) {
        item {
            OutlinedTextField(filter.query, { filter = filter.copy(query = it) }, Modifier.fillMaxWidth(), singleLine = true, label = { Text("Buscar") })
            FilterRow(filter, state) { filter = it }
            if (filter.isActive && found.isNotEmpty()) {
                val count = if (found.size == 1) "1 movimiento" else "${found.size} movimientos"
                Text("$count · Total: ${formatSigned(totalOf(found, filter))}", Modifier.padding(top = 8.dp), fontWeight = FontWeight.Medium)
            }
        }
        if (days.isEmpty()) item { Muted(if (!filter.isActive) "Todavía no hay movimientos." else "Sin resultados.", Modifier.padding(top = 24.dp)) }
        days.forEach { (day, movements) ->
            item(key = day.toEpochDay()) { Muted(day.format(dayName).replaceFirstChar { it.uppercase() }, Modifier.padding(top = 20.dp, bottom = 4.dp)) }
            items(movements, key = { "m${it.id}" }) { MovementRow(it, state, onClick = { onOpen(it.id) }) }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun Sheet(onClose: () -> Unit, content: @Composable () -> Unit) {
    ModalBottomSheet(
        onDismissRequest = onClose, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
    ) {
        Column(
            Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp).padding(bottom = 32.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) { content() }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun <T> Choices(options: List<T>, selected: T?, label: (T) -> String, icon: (@Composable (T) -> Unit)? = null, onSelect: (T) -> Unit) {
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        options.forEach { FilterChip(selected = it == selected, onClick = { onSelect(it) }, label = { Text(label(it)) }, leadingIcon = icon?.let { draw -> { draw(it) } }) }
    }
}

@Composable
fun AmountField(value: String, label: String, onChange: (String) -> Unit) = OutlinedTextField(
    value, onChange, Modifier.fillMaxWidth(), singleLine = true, label = { Text(label) }, suffix = { Text("€") },
    isError = value.isNotBlank() && parseTypedAmount(value) == null,
    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
)

fun typed(minor: Long): String = "%d,%02d".format(abs(minor) / 100, abs(minor) % 100)

@Composable
fun MovementSheet(movement: MovementEntity, state: UiState, act: Act, onClose: () -> Unit) {
    var editing by rememberSaveable { mutableStateOf(false) }
    var recurring by rememberSaveable { mutableStateOf(false) }
    var deleting by rememberSaveable { mutableStateOf(false) }
    val remove = LocalUndoable.current
    if (editing) return MovementEditor(movement, state, act, onClose)
    if (recurring) return RecurringEditor(draftOf(movement, state), state, act, onClose)

    val sources = state.sources[movement.id].orEmpty()
    Sheet(onClose) {
        Text(formatMoney(movement.amountMinor, movement.currency), style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.SemiBold)
        Text(movement.concept.ifEmpty { "Sin concepto" })
        Muted(
            listOfNotNull(
                movement.date(state.zone).format(dayName), state.accountLabel(movement.accountId),
                sources.takeIf { it.isNotEmpty() }?.joinToString(" + ") { it.label } ?: "Añadido a mano",
            ).joinToString(" · "),
        )
        if (movement.transferId == null) {
            Choices(Category.entries, movement.category, { "${it.icon} ${it.label}" }) { act { setCategory(movement.id, it) } }
        }
        if (movement.category == Category.INVESTMENT && state.assets.isNotEmpty()) {
            Text("¿De qué inversión?", fontWeight = FontWeight.Medium)
            Choices(state.assets, state.assets.find { it.id == movement.assetId }, { it.name }) { act { assignContributions(listOf(movement.id), it.id) } }
        }
        var note by rememberSaveable { mutableStateOf(movement.note) }
        NoteField(note) { note = it }
        if (note.trim() != movement.note) SecondaryButton("Guardar nota") { act { setNote(movement.id, note) } }
        Column {
            TextButton(onClick = { editing = true }) { Text("Editar") }
            if (movement.amountMinor < 0 && movement.accountId != null && movement.recurringId == null) {
                TextButton(onClick = { recurring = true }) { Text("Hacer recurrente") }
            }
            if (sources.size > 1) TextButton(onClick = { act { unmerge(movement.id) }; onClose() }) { Text("Son pagos distintos: separar") }
            if (movement.transferId != null) TextButton(onClick = { act { unlinkTransfer(movement.id) } }) { Text("No es un traspaso") }
            TextButton(onClick = { if (deleting) { remove("Movimiento borrado") { deleteUndoable(movement.id) }; onClose() } else deleting = true }) {
                Text(if (deleting) "Toca otra vez para borrar" else "Borrar", color = MaterialTheme.colorScheme.error)
            }
        }
    }
}

@Composable
private fun NoteField(value: String, onChange: (String) -> Unit) =
    OutlinedTextField(value, { onChange(it.take(MAX_NOTE)) }, Modifier.fillMaxWidth(), label = { Text("Nota") }, maxLines = 3)

@Composable
fun MovementEditor(movement: MovementEntity?, state: UiState, act: Act, onClose: () -> Unit) {
    var income by rememberSaveable { mutableStateOf((movement?.amountMinor ?: -1) > 0) }
    var amount by rememberSaveable { mutableStateOf(movement?.takeIf { it.currency == "EUR" }?.let { typed(it.amountMinor) }.orEmpty()) }
    var concept by rememberSaveable { mutableStateOf(movement?.concept.orEmpty()) }
    var account by rememberSaveable { mutableStateOf(movement?.accountId ?: if (movement == null) "cash" else null) }
    var category by rememberSaveable { mutableStateOf(movement?.category ?: Category.OTHER) }
    var note by rememberSaveable { mutableStateOf("") }
    var date by rememberSaveable { mutableStateOf((movement?.date(state.zone) ?: LocalDate.now()).format(typedDate)) }
    val minor = parseTypedAmount(amount)?.takeIf { it > 0 }
    val day = parseTypedDate(date)

    Sheet(onClose) {
        Text(if (movement == null) "Nuevo movimiento" else "Editar movimiento", style = MaterialTheme.typography.titleLarge)
        Choices(listOf(false, true), income, { if (it) "Ingreso" else "Gasto" }) { income = it }
        AmountField(amount, "Importe") { amount = it }
        OutlinedTextField(concept, { concept = it }, Modifier.fillMaxWidth(), singleLine = true, label = { Text("Concepto") })
        DateField(date) { date = it }
        Choices(groupAccounts(state.shownAccounts, state.balances).flatMap { it.accounts }, state.accounts.find { it.id == account }, { it.label }, icon = { BankDot(bankOf(it.id)) }) { account = it.id }
        if (movement == null) NoteField(note) { note = it }
        if (movement == null) Choices(Category.entries, category, { "${it.icon} ${it.label}" }) { category = it }
        Row {
            Button(
                enabled = minor != null && day != null && concept.isNotBlank(),
                onClick = {
                    val signed = if (income) minor!! else -minor!!
                    act {
                        if (movement == null) {
                            val at = if (day == LocalDate.now()) System.currentTimeMillis() else noonOf(day!!, state.zone)
                            addManual(signed, concept, category, account, at, note)
                        } else {
                            val at = if (day == movement.date(state.zone)) movement.at else noonOf(day!!, state.zone)
                            update(movement.id, signed, concept, account, at)
                        }
                    }
                    onClose()
                },
            ) { Text("Guardar") }
            TextButton(onClick = onClose) { Text("Cancelar") }
        }
    }
}
