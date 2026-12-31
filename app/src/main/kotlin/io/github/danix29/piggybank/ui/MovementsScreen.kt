package io.github.danix29.piggybank.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.draw.clip
import androidx.compose.material3.HorizontalDivider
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
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import io.github.danix29.piggybank.SPANISH
import io.github.danix29.piggybank.core.Categorizer
import io.github.danix29.piggybank.core.Category
import io.github.danix29.piggybank.core.Chosen
import io.github.danix29.piggybank.core.normalizeTag
import io.github.danix29.piggybank.core.ruleKey
import io.github.danix29.piggybank.data.CategoryRef
import io.github.danix29.piggybank.data.MAX_NOTE
import io.github.danix29.piggybank.data.MovementEntity
import io.github.danix29.piggybank.formatMoney
import io.github.danix29.piggybank.formatSigned
import io.github.danix29.piggybank.parseTypedAmount
import io.github.danix29.piggybank.piggy
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import kotlin.math.abs

private val dayName = DateTimeFormatter.ofPattern("EEEE, d 'de' MMMM yyyy", SPANISH)

private const val PAGE = 200

/** Longer than any shop name or bank text; a pasted paragraph does not belong in a concept. */
const val MAX_CONCEPT = 120

@Composable
fun MovementsScreen(state: UiState, act: Act, onOpen: (Long) -> Unit) {
    var filter by rememberSaveable { mutableStateOf(Filter()) }
    var limit by rememberSaveable(filter) { mutableIntStateOf(PAGE) }
    var selected by rememberSaveable { mutableStateOf(emptyList<Long>()) }
    var more by rememberSaveable { mutableStateOf(false) }
    var transfer by rememberSaveable { mutableStateOf(false) }
    var reviewing by rememberSaveable { mutableStateOf(false) }
    val others = state.uncategorized.size
    var action by rememberSaveable { mutableStateOf<BulkAction?>(null) }
    val remove = LocalUndoable.current
    val export = rememberCsvExport(state)
    val found = remember(state, filter) { state.filtered(filter, LocalDate.now(state.zone)) }
    // Only the first page is grouped and drawn. The next one is added when the end of the list comes into view.
    val shown = remember(found, limit) { found.take(limit) }
    val days = remember(shown, filter.sort) { if (filter.sort == Sort.DATE) shown.groupBy { state.dayOf(it) }.toList() else listOf(null to shown) }
    // What was selected and no longer exists, for instance after a delete, is forgotten.
    val picked = remember(selected, state) { selected.filter { state.movement(it) != null } }
    val pickedSet = remember(picked) { picked.toHashSet() }
    val haptic = androidx.compose.ui.platform.LocalHapticFeedback.current

    LazyColumn(contentPadding = PaddingValues(start = 20.dp, end = 20.dp, top = 12.dp, bottom = 96.dp)) {
        item {
            if (picked.isNotEmpty()) SelectionBar(
                picked.size, picked.mapNotNull { state.movement(it) }.filter { it.currency == "EUR" }.sumOf { it.amountMinor }, { action = it }, { selected = emptyList() },
                onAll = { selected = found.map { it.id } }, onExport = { export("PiggyBank selección", picked.mapNotNull { state.movement(it) }) },
            ) else {
                OutlinedTextField(
                    filter.query, { filter = filter.copy(query = it) }, Modifier.fillMaxWidth(), singleLine = true, label = { Text("Buscar") },
                    placeholder = { Text("café -leche >5 \"frase exacta\"") },
                    keyboardOptions = KeyboardOptions(imeAction = androidx.compose.ui.text.input.ImeAction.Search),
                    trailingIcon = { if (filter.query.isNotEmpty()) TextButton(onClick = { filter = filter.copy(query = "") }) { Text("Borrar") } },
                )
                FilterRow(filter, state, onMore = { more = true }) { filter = it }
                Row {
                    TextButton(onClick = { transfer = true }) { Text("Nuevo traspaso") }
                    if (others > 0) TextButton(onClick = { reviewing = true }) { Text("Revisar «Otros» ($others)") }
                    if (found.isNotEmpty()) TextButton(onClick = { export(if (filter.isActive) "PiggyBank filtro" else "PiggyBank movimientos", found) }) { Text("Exportar CSV") }
                }
            }
            if (filter.isActive && found.isNotEmpty()) {
                val count = io.github.danix29.piggybank.core.plural(found.size, "movimiento", "movimientos")
                Text("$count · Total: ${formatSigned(totalOf(found, filter))}", Modifier.padding(top = 8.dp), fontWeight = FontWeight.Medium)
            }
        }
        if (days.isEmpty()) item {
            Column(Modifier.padding(top = 24.dp)) {
                Muted(if (!filter.isActive) "Todavía no hay movimientos. Añade el primero con el botón +." else "Sin resultados.")
                if (filter.isActive) TextButton(onClick = { filter = Filter() }) { Text("Quitar filtros") }
            }
        }
        days.forEach { (day, movements) ->
            if (day != null) item(key = day.toEpochDay()) {
                val net = movements.filter { !it.internal && !it.pending && it.currency == "EUR" }.sumOf { it.amountMinor }
                // A band of its own marks where each day starts.
                Row(
                    Modifier.fillMaxWidth().padding(top = 24.dp, bottom = 4.dp).clip(RoundedCornerShape(10.dp))
                        .background(MaterialTheme.colorScheme.surfaceContainerHighest).padding(horizontal = 12.dp, vertical = 8.dp),
                ) {
                    Text(dayLabel(day, LocalDate.now(state.zone), dayName), Modifier.weight(1f), style = MaterialTheme.typography.titleSmall)
                    if (net != 0L) Text(formatSigned(net), style = MaterialTheme.typography.titleSmall)
                }
            }
            items(movements, key = { "m${it.id}" }) { movement ->
                val on = movement.id in pickedSet
                val row = @Composable {
                    MovementRow(
                        movement, state, showDate = day == null, selected = on,
                        onLongClick = { haptic.performHapticFeedback(androidx.compose.ui.hapticfeedback.HapticFeedbackType.LongPress); selected = (picked + movement.id).distinct() },
                        onClick = { if (picked.isNotEmpty()) selected = if (on) picked - movement.id else picked + movement.id else onOpen(movement.id) },
                    )
                }
                if (picked.isNotEmpty()) row() else SwipeableRow(onDelete = { remove("Movimiento borrado") { deleteUndoable(movement.id) } }, onCategory = { onOpen(movement.id) }, content = row)
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            }
        }
        if (found.size > shown.size) item(key = "more") {
            LaunchedEffect(limit) { limit += PAGE }
            Muted("Cargando más…", Modifier.padding(top = 16.dp))
        }
    }
    if (more) MoreFilters(filter, { filter = it }) { more = false }
    if (transfer) TransferEditor(state, act) { transfer = false }
    if (reviewing) ReviewOthersSheet(state, act) { reviewing = false }
    action?.let { BulkSheet(it, picked, state, act, onDone = { selected = emptyList() }) { action = null } }
}

enum class BulkAction { CATEGORY, ACCOUNT, TAG, DELETE }

@Composable
private fun SelectionBar(count: Int, totalMinor: Long, onAction: (BulkAction) -> Unit, onClear: () -> Unit, onAll: () -> Unit, onExport: () -> Unit) = Column {
    Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        Text((if (count == 1) "1 elegido" else "$count elegidos") + " · ${formatSigned(totalMinor)}", Modifier.weight(1f), fontWeight = FontWeight.Medium)
        TextButton(onClick = onAll) { Text("Todos") }
        TextButton(onClick = onClear) { Text("Cancelar") }
    }
    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        TextButton(onClick = { onAction(BulkAction.CATEGORY) }) { Text("Categoría") }
        TextButton(onClick = { onAction(BulkAction.ACCOUNT) }) { Text("Cuenta") }
        TextButton(onClick = { onAction(BulkAction.TAG) }) { Text("Etiqueta") }
        TextButton(onClick = onExport) { Text("CSV") }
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
            BulkAction.CATEGORY -> CategoryChoices(state, null) { ref ->
                when (ref) {
                    is CategoryRef.Builtin -> act { setCategories(ids, ref.category) }
                    is CategoryRef.Custom -> act { setCustomCategories(ids, ref.id) }
                }
                finish()
            }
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
    supportingText = { if (value.isNotBlank() && parseTypedAmount(value) == null) Text("Escribe un importe como 12,50, o una cuenta como 12+3,5") },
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
        Text(state.displayName(movement.concept).ifEmpty { "Sin concepto" })
        Muted(
            listOfNotNull(
                movement.date(state.zone).format(dayName), state.accountLabel(movement.accountId),
                sources.takeIf { it.isNotEmpty() }?.joinToString(" + ") { it.label } ?: "Añadido a mano",
            ).joinToString(" · "),
        )
        if (movement.transferId == null && state.splits[movement.id] == null) {
            val offer = LocalOffer.current
            CategoryChoices(state, refOf(movement)) { ref ->
                when (ref) {
                    is CategoryRef.Builtin -> act { setCategory(movement.id, ref.category) }
                    is CategoryRef.Custom -> act { setCustomCategory(movement.id, ref.id) }
                }
                // The same shop in the past: one tap changes them too.
                val key = ruleKey(movement.concept, movement.kind)
                val older = state.movements.count {
                    it.id != movement.id && !it.categoryByUser && it.transferId == null && ruleKey(it.concept, it.kind) == key && refOf(it) != ref
                }
                val target = (ref as? CategoryRef.Builtin)?.category ?: state.customCategories.find { it.id == (ref as CategoryRef.Custom).id }?.parent
                if (key.isNotEmpty() && older > 0 && ref is CategoryRef.Builtin && target != null) {
                    offer("Lo recordaré para este comercio. ¿Cambiar también $older anteriores?", "Cambiar") { changeRule(key, target, older = true) }
                }
            }
            WhySection(movement)
        }
        var renaming by rememberSaveable { mutableStateOf(false) }
        TextButton(onClick = { renaming = true }) { Text("Cambiar cómo se ve este comercio") }
        if (renaming) ShopNameSheet(movement.concept, state, act) { renaming = false }
        if (movement.category == Category.INVESTMENT && state.assets.isNotEmpty()) {
            Text("¿De qué inversión?", fontWeight = FontWeight.Medium)
            Choices(state.assets, state.assets.find { it.id == movement.assetId }, { it.name }) { act { assignContributions(listOf(movement.id), it.id) } }
        }
        ShareSection(movement, state, act)
        MovementExtras(movement, state, act, onSplit = { splitting = true }, onLink = { linking = true }, onClose = onClose)
        if (sources.size > 1) PartsHistory(movement.id, state.zone)
        var note by rememberSaveable { mutableStateOf(movement.note) }
        NoteField(note) { note = it }
        if (movement.excelNote.isNotEmpty()) Muted("Nota del Excel: ${movement.excelNote}")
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
    OutlinedTextField(
        value, { onChange(it.take(MAX_NOTE)) }, Modifier.fillMaxWidth(), label = { Text("Nota") }, maxLines = 3,
        supportingText = { if (value.length * 5 >= MAX_NOTE * 4) Text("${value.length}/$MAX_NOTE") },
    )

/** What a new movement starts with, for instance when it is made from a notice. */
data class Prefill(val amountMinor: Long? = null, val concept: String = "", val accountId: String? = null, val at: Long? = null)

@Composable
fun MovementEditor(movement: MovementEntity?, state: UiState, act: Act, prefill: Prefill? = null, onSaved: () -> Unit = {}, onClose: () -> Unit) {
    var income by rememberSaveable { mutableStateOf((movement?.amountMinor ?: prefill?.amountMinor ?: -1) > 0) }
    var amount by rememberSaveable { mutableStateOf((movement?.takeIf { it.currency == "EUR" }?.amountMinor ?: prefill?.amountMinor)?.let { typed(it) }.orEmpty()) }
    var concept by rememberSaveable { mutableStateOf(movement?.concept ?: prefill?.concept.orEmpty()) }
    var account by rememberSaveable { mutableStateOf(movement?.accountId ?: prefill?.accountId ?: if (movement == null) "cash" else null) }
    var category by rememberSaveable { mutableStateOf(movement?.category ?: Category.OTHER) }
    var own by rememberSaveable { mutableStateOf<Long?>(null) }
    var note by rememberSaveable { mutableStateOf("") }
    var date by rememberSaveable { mutableStateOf((movement?.date(state.zone) ?: LocalDate.now()).format(typedDate)) }
    val minor = parseTypedAmount(amount)?.takeIf { it > 0 }
    val day = parseTypedDate(date)

    Sheet(onClose) {
        Text(if (movement == null) "Nuevo movimiento" else "Editar movimiento", style = MaterialTheme.typography.titleLarge)
        Choices(listOf(false, true), income, { if (it) "Ingreso" else "Gasto" }) { income = it }
        AmountField(amount, "Importe") { amount = it }
        Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
            // Many number keyboards have no operators: these keys write them.
            listOf("+", "-", "×", "÷").forEach { op -> TextButton(onClick = { if (amount.lastOrNull()?.isDigit() == true) amount += op }) { Text(op) } }
            if (io.github.danix29.piggybank.core.Calc.isOperation(amount) && minor != null) Muted("= ${formatMoney(minor)}", Modifier.padding(start = 8.dp))
        }
        OutlinedTextField(concept, { concept = it.take(MAX_CONCEPT) }, Modifier.fillMaxWidth(), singleLine = true, label = { Text("Concepto") })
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
        if (movement == null) CategoryChoices(state, own?.let { CategoryRef.Custom(it) } ?: CategoryRef.Builtin(category)) { ref ->
            when (ref) {
                is CategoryRef.Builtin -> { category = ref.category; own = null }
                is CategoryRef.Custom -> { own = ref.id; category = state.customCategories.find { it.id == ref.id }?.parent ?: category }
            }
        }
        val valid = minor != null && day != null && concept.isNotBlank()
        fun save() {
            // Read now: the action runs later, and "save and add another" empties these fields right after.
            val signed = if (income) minor!! else -minor!!
            val text = concept
            val kind = category
            val from = account
            val extra = note
            val mine = own
            val date = day!!
            act {
                if (movement == null) {
                    val at = if (date == LocalDate.now()) System.currentTimeMillis() else noonOf(date, state.zone)
                    addManual(signed, text, kind, from, at, extra, mine)
                } else {
                    val at = if (date == movement.date(state.zone)) movement.at else noonOf(date, state.zone)
                    update(movement.id, signed, text, from, at)
                }
            }
        }
        Row {
            Button(enabled = valid, onClick = { save(); onSaved(); onClose() }) { Text("Guardar") }
            // Several payments in a row (the receipts of a trip, a day of shopping) keep the date and the account.
            if (movement == null) TextButton(enabled = valid, onClick = { save(); amount = ""; concept = ""; note = ""; category = Category.OTHER; own = null }) { Text("Guardar y otro") }
            TextButton(onClick = onClose) { Text("Cancelar") }
        }
    }
}

/** Why the movement has its category, worked out when the sheet opens. */
@Composable
private fun WhySection(movement: MovementEntity) {
    val dao = LocalContext.current.piggy.database.dao()
    val chosen by produceState<Chosen?>(null, movement.id, movement.category, movement.subcategory) {
        value = withContext(Dispatchers.IO) {
            val rules = dao.rules()
            Categorizer(
                rules.associate { it.merchantKey to it.category }, dao.advancedRules().map { it.toCore() },
                dao.accounts().mapNotNull { a -> a.defaultCategory?.let { a.id to it } }.toMap(), rules.mapNotNull { r -> r.customId?.let { r.merchantKey to it } }.toMap(),
            ).choose(movement.concept, movement.kind, movement.amountMinor, movement.accountId)
        }
    }
    chosen?.let { Muted(whyText(it, movement.categoryByUser)) }
}

/** The name the user wants to see for a shop. Empty goes back to what the bank says. */
@Composable
fun ShopNameSheet(concept: String, state: UiState, act: Act, onClose: () -> Unit) {
    var name by rememberSaveable { mutableStateOf(state.displayName(concept).takeIf { it != concept }.orEmpty()) }
    Sheet(onClose) {
        Text("Cómo se ve este comercio", style = MaterialTheme.typography.titleLarge)
        Muted("El banco dice «$concept». Se cambia en todos los movimientos de este comercio, y solo en esta app.")
        OutlinedTextField(name, { name = it.take(48) }, Modifier.fillMaxWidth(), singleLine = true, label = { Text("Nombre") })
        Row {
            Button(onClick = { act { renameShop(concept, name) }; onClose() }) { Text("Guardar") }
            TextButton(onClick = onClose) { Text("Cancelar") }
        }
    }
}

/** Right: delete, with the undo of the screen. Left: open the movement to choose its category. Nothing is lost by a wrong swipe. */
@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
fun SwipeableRow(onDelete: () -> Unit, onCategory: () -> Unit, content: @Composable () -> Unit) {
    val state = androidx.compose.material3.rememberSwipeToDismissBoxState(
        confirmValueChange = { value ->
            when (value) {
                androidx.compose.material3.SwipeToDismissBoxValue.StartToEnd -> { onDelete(); true }
                androidx.compose.material3.SwipeToDismissBoxValue.EndToStart -> { onCategory(); false }
                else -> false
            }
        },
    )
    androidx.compose.material3.SwipeToDismissBox(
        state,
        backgroundContent = {
            val toDelete = state.dismissDirection == androidx.compose.material3.SwipeToDismissBoxValue.StartToEnd
            androidx.compose.foundation.layout.Box(
                Modifier.fillMaxWidth().padding(horizontal = 12.dp), contentAlignment = if (toDelete) androidx.compose.ui.Alignment.CenterStart else androidx.compose.ui.Alignment.CenterEnd,
            ) { Muted(if (toDelete) "Borrar" else "Categoría") }
        },
    ) {
        androidx.compose.foundation.layout.Box(
            Modifier.background(MaterialTheme.colorScheme.background).semantics {
                // A swipe cannot be made with a screen reader: the same two actions are offered in its menu.
                customActions = listOf(
                    androidx.compose.ui.semantics.CustomAccessibilityAction("Borrar") { onDelete(); true },
                    androidx.compose.ui.semantics.CustomAccessibilityAction("Cambiar categoría") { onCategory(); true },
                )
            },
        ) { content() }
    }
}
