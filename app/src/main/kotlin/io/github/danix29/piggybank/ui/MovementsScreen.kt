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
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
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
import io.github.danix29.piggybank.core.normalizeTag
import io.github.danix29.piggybank.data.MAX_NOTE
import io.github.danix29.piggybank.data.MovementEntity
import io.github.danix29.piggybank.formatMoney
import io.github.danix29.piggybank.formatSigned
import io.github.danix29.piggybank.parseTypedAmount
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import kotlin.math.abs

private val dayName = DateTimeFormatter.ofPattern("EEEE, d 'de' MMMM yyyy", SPANISH)

private const val PAGE = 200

@Composable
fun MovementsScreen(state: UiState, act: Act, onOpen: (Long) -> Unit) {
    var filter by rememberSaveable { mutableStateOf(Filter()) }
    var limit by rememberSaveable(filter) { mutableIntStateOf(PAGE) }
    var selected by rememberSaveable { mutableStateOf(emptyList<Long>()) }
    var more by rememberSaveable { mutableStateOf(false) }
    var transfer by rememberSaveable { mutableStateOf(false) }
    var action by rememberSaveable { mutableStateOf<BulkAction?>(null) }
    val found = remember(state, filter) { state.filtered(filter, LocalDate.now(state.zone)) }
    // Only the first page is grouped and drawn. The next one is added when the end of the list comes into view.
    val shown = remember(found, limit) { found.take(limit) }
    val days = remember(shown, filter.sort) { if (filter.sort == Sort.DATE) shown.groupBy { it.date(state.zone) }.toList() else listOf(null to shown) }
    // What was selected and no longer exists, for instance after a delete, is forgotten.
    val picked = remember(selected, state) { selected.filter { state.movement(it) != null } }

    LazyColumn(contentPadding = PaddingValues(start = 20.dp, end = 20.dp, top = 12.dp, bottom = 96.dp)) {
        item {
            if (picked.isNotEmpty()) SelectionBar(picked.size, { action = it }, { selected = emptyList() }) else {
                OutlinedTextField(filter.query, { filter = filter.copy(query = it) }, Modifier.fillMaxWidth(), singleLine = true, label = { Text("Buscar") })
                FilterRow(filter, state, onMore = { more = true }) { filter = it }
                TextButton(onClick = { transfer = true }) { Text("Nuevo traspaso entre mis cuentas") }
            }
            if (filter.isActive && found.isNotEmpty()) {
                val count = if (found.size == 1) "1 movimiento" else "${found.size} movimientos"
                Text("$count · Total: ${formatSigned(totalOf(found, filter))}", Modifier.padding(top = 8.dp), fontWeight = FontWeight.Medium)
            }
        }
        if (days.isEmpty()) item { Muted(if (!filter.isActive) "Todavía no hay movimientos." else "Sin resultados.", Modifier.padding(top = 24.dp)) }
        days.forEach { (day, movements) ->
            if (day != null) item(key = day.toEpochDay()) { Muted(day.format(dayName).replaceFirstChar { it.uppercase() }, Modifier.padding(top = 20.dp, bottom = 4.dp)) }
            items(movements, key = { "m${it.id}" }) { movement ->
                val on = movement.id in picked
                MovementRow(
                    movement, state, showDate = day == null, selected = on,
                    onLongClick = { selected = (picked + movement.id).distinct() },
                    onClick = { if (picked.isNotEmpty()) selected = if (on) picked - movement.id else picked + movement.id else onOpen(movement.id) },
                )
            }
        }
        if (found.size > shown.size) item(key = "more") {
            LaunchedEffect(limit) { limit += PAGE }
            Muted("Cargando más…", Modifier.padding(top = 16.dp))
        }
    }
    if (more) MoreFilters(filter, { filter = it }) { more = false }
    if (transfer) TransferEditor(state, act) { transfer = false }
    action?.let { BulkSheet(it, picked, state, act, onDone = { selected = emptyList() }) { action = null } }
}

enum class BulkAction { CATEGORY, ACCOUNT, TAG, DELETE }

@Composable
private fun SelectionBar(count: Int, onAction: (BulkAction) -> Unit, onClear: () -> Unit) = Column {
    Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(if (count == 1) "1 elegido" else "$count elegidos", Modifier.weight(1f), fontWeight = FontWeight.Medium)
        TextButton(onClick = onClear) { Text("Cancelar") }
    }
    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        TextButton(onClick = { onAction(BulkAction.CATEGORY) }) { Text("Categoría") }
        TextButton(onClick = { onAction(BulkAction.ACCOUNT) }) { Text("Cuenta") }
        TextButton(onClick = { onAction(BulkAction.TAG) }) { Text("Etiqueta") }
        TextButton(onClick = { onAction(BulkAction.DELETE) }) { Text("Borrar", color = MaterialTheme.colorScheme.error) }
    }
}

@Composable
private fun BulkSheet(action: BulkAction, ids: List<Long>, state: UiState, act: Act, onDone: () -> Unit, onClose: () -> Unit) {
    val remove = LocalUndoable.current
    var tag by rememberSaveable { mutableStateOf("") }
    fun finish() { onDone(); onClose() }
    Sheet(onClose) {
        Text(if (ids.size == 1) "1 movimiento" else "${ids.size} movimientos", style = MaterialTheme.typography.titleLarge)
        when (action) {
            BulkAction.CATEGORY -> Choices(Category.entries, null, { "${it.icon} ${it.label}" }) { category -> act { setCategories(ids, category) }; finish() }
            BulkAction.ACCOUNT -> Choices(groupAccounts(state.shownAccounts, state.balances).flatMap { it.accounts }, null, { it.label }, icon = { BankDot(bankOf(it.id)) }) { account ->
                act { setAccounts(ids, account.id) }
                finish()
            }
            BulkAction.TAG -> {
                OutlinedTextField(tag, { tag = it.take(24) }, Modifier.fillMaxWidth(), singleLine = true, label = { Text("Etiqueta") }, prefix = { Text("#") })
                if (state.allTags.isNotEmpty()) Choices(state.allTags.take(12), null, { "#$it" }) { tag = it }
                Button(enabled = normalizeTag(tag) != null, onClick = { act { addTag(ids, tag) }; finish() }) { Text("Añadir") }
            }
            BulkAction.DELETE -> {
                Muted("Se pueden recuperar durante unos segundos desde el aviso que sale abajo.")
                Button(onClick = { remove(if (ids.size == 1) "Movimiento borrado" else "Movimientos borrados") { deleteManyUndoable(ids) }; finish() }) { Text("Borrar") }
            }
        }
    }
}

/** Amount, dates and order. The rest of the filters are in the row. */
@Composable
private fun MoreFilters(filter: Filter, onChange: (Filter) -> Unit, onClose: () -> Unit) {
    var min by rememberSaveable { mutableStateOf(filter.minMinor?.let(::typed).orEmpty()) }
    var max by rememberSaveable { mutableStateOf(filter.maxMinor?.let(::typed).orEmpty()) }
    var from by rememberSaveable { mutableStateOf(filter.from?.format(typedDate).orEmpty()) }
    var to by rememberSaveable { mutableStateOf(filter.to?.format(typedDate).orEmpty()) }
    var sort by rememberSaveable { mutableStateOf(filter.sort) }
    val valid = (min.isBlank() || parseTypedAmount(min) != null) && (max.isBlank() || parseTypedAmount(max) != null) &&
        (from.isBlank() || parseTypedDate(from) != null) && (to.isBlank() || parseTypedDate(to) != null)
    Sheet(onClose) {
        Text("Más filtros", style = MaterialTheme.typography.titleLarge)
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            AmountField(min, "Desde") { min = it }
            AmountField(max, "Hasta") { max = it }
        }
        DateField(from, "Desde (día/mes/año)") { from = it }
        DateField(to, "Hasta (día/mes/año)") { to = it }
        Muted("Ordenar por")
        Choices(Sort.entries, sort, { it.label }) { sort = it }
        Row {
            Button(
                enabled = valid,
                onClick = {
                    onChange(
                        filter.copy(
                            minMinor = parseTypedAmount(min), maxMinor = parseTypedAmount(max),
                            from = parseTypedDate(from), to = parseTypedDate(to), sort = sort,
                        ),
                    )
                    onClose()
                },
            ) { Text("Aplicar") }
            TextButton(onClick = { onChange(filter.copy(minMinor = null, maxMinor = null, from = null, to = null, sort = Sort.DATE)); onClose() }) { Text("Quitar") }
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
    var splitting by rememberSaveable { mutableStateOf(false) }
    var linking by rememberSaveable { mutableStateOf(false) }
    val remove = LocalUndoable.current
    if (editing) return MovementEditor(movement, state, act, onClose = onClose)
    if (recurring) return RecurringEditor(draftOf(movement, state), state, act, onClose)
    if (splitting) return SplitEditor(movement, state, act) { splitting = false }
    if (linking) return LinkTransferSheet(movement, state, act) { linking = false; onClose() }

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
        if (movement.transferId == null && state.splits[movement.id] == null) {
            Choices(Category.entries, movement.category, { "${it.icon} ${it.label}" }) { act { setCategory(movement.id, it) } }
        }
        if (movement.category == Category.INVESTMENT && state.assets.isNotEmpty()) {
            Text("¿De qué inversión?", fontWeight = FontWeight.Medium)
            Choices(state.assets, state.assets.find { it.id == movement.assetId }, { it.name }) { act { assignContributions(listOf(movement.id), it.id) } }
        }
        MovementExtras(movement, state, act, onSplit = { splitting = true }, onLink = { linking = true }, onClose = onClose)
        if (sources.size > 1) PartsHistory(movement.id, state.zone)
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

/** What a new movement starts with, for instance when it is made from a notice. */
data class Prefill(val amountMinor: Long? = null, val concept: String = "", val accountId: String? = null, val at: Long? = null)

@Composable
fun MovementEditor(movement: MovementEntity?, state: UiState, act: Act, prefill: Prefill? = null, onSaved: () -> Unit = {}, onClose: () -> Unit) {
    var income by rememberSaveable { mutableStateOf((movement?.amountMinor ?: prefill?.amountMinor ?: -1) > 0) }
    var amount by rememberSaveable { mutableStateOf((movement?.takeIf { it.currency == "EUR" }?.amountMinor ?: prefill?.amountMinor)?.let { typed(it) }.orEmpty()) }
    var concept by rememberSaveable { mutableStateOf(movement?.concept ?: prefill?.concept.orEmpty()) }
    var account by rememberSaveable { mutableStateOf(movement?.accountId ?: prefill?.accountId ?: if (movement == null) "cash" else null) }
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
        if (movement == null && concept.trim().length >= 2) {
            // The newest movement of each shop that starts like this, with the category and account it had.
            val options = remember(concept, state.movements) {
                state.movements.filter { it.concept.isNotBlank() && it.concept.startsWith(concept.trim(), ignoreCase = true) && !it.concept.equals(concept.trim(), ignoreCase = true) }
                    .distinctBy { it.concept.lowercase() }.take(4)
            }
            if (options.isNotEmpty()) Choices(options, null, { it.concept }) { concept = it.concept; category = it.category; account = it.accountId ?: account }
        }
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
                    onSaved()
                    onClose()
                },
            ) { Text("Guardar") }
            TextButton(onClick = onClose) { Text("Cancelar") }
        }
    }
}
