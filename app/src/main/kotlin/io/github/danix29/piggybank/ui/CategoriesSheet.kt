package io.github.danix29.piggybank.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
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
import io.github.danix29.piggybank.core.Category
import io.github.danix29.piggybank.core.merchantKey
import io.github.danix29.piggybank.data.AdvancedRuleEntity
import io.github.danix29.piggybank.data.CategoryRef
import io.github.danix29.piggybank.data.CustomCategoryEntity
import io.github.danix29.piggybank.data.MAX_CATEGORY_NAME
import io.github.danix29.piggybank.formatMoney
import io.github.danix29.piggybank.parseTypedAmount
import io.github.danix29.piggybank.short

private val ICONS = listOf("🐶", "🐱", "⛽", "🏠", "💡", "📱", "🎬", "🍕", "☕", "🍺", "🧴", "🚌", "✈️", "🎓", "💊", "🎁", "🛠️", "👶", "🌱", "🏋️")
private val COLORS = listOf(0xFFE57373L, 0xFFFFB74DL, 0xFFFFF176L, 0xFF81C784L, 0xFF4DB6ACL, 0xFF64B5F6L, 0xFF9575CDL, 0xFFF06292L)

/** What is wrong with the name of an own category, or null. */
fun categoryNameError(name: String, ownId: Long?, state: UiState): String? {
    val wanted = name.trim()
    return when {
        wanted.isEmpty() -> "Ponle un nombre."
        wanted.length > MAX_CATEGORY_NAME -> "Demasiado largo."
        Category.entries.any { it.label.equals(wanted, ignoreCase = true) } -> "Ya existe una categoría con ese nombre."
        state.customCategories.any { it.id != ownId && it.name.equals(wanted, ignoreCase = true) } -> "Ya tienes una categoría con ese nombre."
        else -> null
    }
}

/** The own categories of the user, and the way to merge any two. */
@Composable
fun CategoriesSheet(state: UiState, act: Act, onClose: () -> Unit) {
    var editing by remember { mutableStateOf<CustomCategoryEntity?>(null) }
    var creating by rememberSaveable { mutableStateOf(false) }
    var merging by rememberSaveable { mutableStateOf(false) }
    if (creating || editing != null) return CategoryEditor(editing, state, act) { creating = false; editing = null }
    if (merging) return MergeSheet(state, act) { merging = false }
    Sheet(onClose) {
        Text("Mis categorías", style = MaterialTheme.typography.titleLarge)
        Muted("Cada una cuenta dentro de una de las de siempre, que es la que conocen las gráficas, los presupuestos y tu Excel.")
        if (state.customCategories.isEmpty()) Muted("Todavía no has creado ninguna.")
        state.customCategories.forEach { own ->
            val used = state.movements.count { it.subcategory == own.id }
            Line("${own.icon}  ${own.name}", "Cuenta en ${own.parent.label} · ${if (used == 1) "1 movimiento" else "$used movimientos"}", onClick = { editing = own })
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            SecondaryButton("Nueva categoría") { creating = true }
            SecondaryButton("Fusionar dos") { merging = true }
        }
    }
}

@Composable
@OptIn(ExperimentalLayoutApi::class)
private fun CategoryEditor(own: CustomCategoryEntity?, state: UiState, act: Act, onClose: () -> Unit) {
    var name by rememberSaveable { mutableStateOf(own?.name.orEmpty()) }
    var icon by rememberSaveable { mutableStateOf(own?.icon ?: ICONS.first()) }
    var parent by rememberSaveable { mutableStateOf(own?.parent ?: Category.OTHER) }
    var color by rememberSaveable { mutableStateOf(own?.color) }
    var deleting by rememberSaveable { mutableStateOf(false) }
    val error = categoryNameError(name, own?.id, state)
    Sheet(onClose) {
        Text(if (own == null) "Nueva categoría" else "Editar categoría", style = MaterialTheme.typography.titleLarge)
        OutlinedTextField(
            name, { name = it.take(MAX_CATEGORY_NAME) }, Modifier.fillMaxWidth(), singleLine = true, label = { Text("Nombre") },
            isError = name.isNotEmpty() && error != null, supportingText = error?.takeIf { name.isNotEmpty() }?.let { { Text(it) } },
        )
        Muted("Icono")
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) { ICONS.forEach { FilterChip(icon == it, { icon = it }, { Text(it) }) } }
        Muted("Cuenta dentro de")
        Choices(Category.entries.filter { !it.internal }, parent, { "${it.icon} ${it.label}" }) { parent = it }
        Muted("Color")
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilterChip(color == null, { color = null }, { Text("Como su categoría") })
            COLORS.forEach { value -> FilterChip(color == value, { color = value }, { Box(Modifier.size(16.dp).background(Color(value), CircleShape)) }) }
        }
        Row {
            Button(enabled = error == null, onClick = { act { saveCustomCategory(own?.id, name, icon, parent, color) }; onClose() }) { Text("Guardar") }
            TextButton(onClick = onClose) { Text("Cancelar") }
        }
        if (own != null) {
            if (deleting) Muted("Sus movimientos se quedan en ${own.parent.label}.")
            TextButton(onClick = { if (deleting) { act { deleteCustomCategory(own.id) }; onClose() } else deleting = true }) {
                Text(if (deleting) "Toca otra vez para borrarla" else "Borrar categoría", color = MaterialTheme.colorScheme.error)
            }
        }
    }
}

/** Everything of one category goes into another, and the first one disappears. Two taps, because it cannot be undone. */
@Composable
private fun MergeSheet(state: UiState, act: Act, onClose: () -> Unit) {
    var from by remember { mutableStateOf<CategoryRef?>(null) }
    var into by remember { mutableStateOf<CategoryRef?>(null) }
    var sure by rememberSaveable { mutableStateOf(false) }
    val allowed = { c: Category -> !c.internal }
    val moving = from?.let { f -> state.movements.count { m -> if (f is CategoryRef.Custom) m.subcategory == f.id else m.category == (f as CategoryRef.Builtin).category } } ?: 0
    Sheet(onClose) {
        Text("Fusionar categorías", style = MaterialTheme.typography.titleLarge)
        Muted("La primera desaparece y todo lo suyo pasa a la segunda: movimientos, reglas, presupuestos y pagos recurrentes.")
        Text("Quitar", fontWeight = FontWeight.Medium)
        CategoryChoices(state, from, allowed) { from = it; sure = false }
        Text("Pasar a", fontWeight = FontWeight.Medium)
        CategoryChoices(state, into, allowed) { into = it; sure = false }
        val ready = from != null && into != null && from != into
        if (ready) Muted(if (moving == 1) "1 movimiento cambia de categoría." else "$moving movimientos cambian de categoría.", Modifier.padding(top = 4.dp))
        Row {
            Button(
                enabled = ready,
                onClick = { if (!sure) sure = true else { act { mergeCategories(from!!, into!!) }; onClose() } },
            ) { Text(if (sure) "Sí, fusionar" else "Fusionar") }
            TextButton(onClick = onClose) { Text("Cancelar") }
        }
    }
}

/** A rule that looks at the amount or the account as well as the shop. */
@Composable
@OptIn(ExperimentalLayoutApi::class)
fun AdvancedRuleEditor(state: UiState, act: Act, onClose: () -> Unit) {
    var shop by rememberSaveable { mutableStateOf("") }
    var account by rememberSaveable { mutableStateOf<String?>(null) }
    var min by rememberSaveable { mutableStateOf("") }
    var max by rememberSaveable { mutableStateOf("") }
    var target by remember { mutableStateOf<CategoryRef?>(null) }
    var older by rememberSaveable { mutableStateOf(true) }
    val key = merchantKey(shop)
    val minMinor = parseTypedAmount(min)
    val maxMinor = parseTypedAmount(max)
    val validAmounts = (min.isBlank() || minMinor != null) && (max.isBlank() || maxMinor != null) && (minMinor ?: 0) <= (maxMinor ?: Long.MAX_VALUE)
    val conditions = listOfNotNull(key.takeIf { it.isNotEmpty() }, account, minMinor, maxMinor).size
    val accounts = groupAccounts(state.shownAccounts, state.balances).flatMap { it.accounts }
    Sheet(onClose) {
        Text("Nueva regla", style = MaterialTheme.typography.titleLarge)
        Muted("Se aplica cuando se cumplen todas las condiciones que pongas, y gana a lo que la app aprende sola.")
        OutlinedTextField(shop, { shop = it }, Modifier.fillMaxWidth(), singleLine = true, label = { Text("Comercio (opcional)") })
        Muted("Cuenta (opcional)")
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            accounts.forEach { a -> FilterChip(account == a.id, { account = if (account == a.id) null else a.id }, { Text(a.label) }) }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            AmountField(min, "Importe desde") { min = it }
            AmountField(max, "Hasta") { max = it }
        }
        Muted("Categoría")
        CategoryChoices(state, target, { !it.internal }) { target = it }
        Toggle("Aplicarla también a los anteriores", "No cambia lo que elegiste tú.", older) { older = it }
        Row {
            Button(
                enabled = conditions > 0 && validAmounts && target != null,
                onClick = {
                    val ref = target!!
                    val parent = (ref as? CategoryRef.Builtin)?.category ?: state.customCategories.first { it.id == (ref as CategoryRef.Custom).id }.parent
                    val rule = AdvancedRuleEntity(
                        merchantKey = key.takeIf { it.isNotEmpty() }, accountId = account, minMinor = minMinor, maxMinor = maxMinor,
                        category = parent, customId = (ref as? CategoryRef.Custom)?.id,
                    )
                    act { addAdvancedRule(rule, older) }
                    onClose()
                },
            ) { Text("Guardar") }
            TextButton(onClick = onClose) { Text("Cancelar") }
        }
    }
}

/** The own categories one after another: a tap and the next one comes. */
@Composable
fun ReviewOthersSheet(state: UiState, act: Act, onClose: () -> Unit) {
    var skipped by remember { mutableStateOf(emptySet<Long>()) }
    val pending = remember(state, skipped) {
        state.movements.filter { it.category == Category.OTHER && it.subcategory == null && !it.categoryByUser && !it.pending && !it.internal && it.amountMinor != 0L && it.id !in skipped }
    }
    val current = pending.firstOrNull()
    Sheet(onClose) {
        Text("Revisar «Otros»", style = MaterialTheme.typography.titleLarge)
        if (current == null) {
            Text("No queda nada por revisar.")
            Button(onClick = onClose) { Text("Cerrar") }
            return@Sheet
        }
        Muted(if (pending.size == 1) "Queda 1" else "Quedan ${pending.size}")
        Panel {
            Text(state.displayName(current.concept).ifEmpty { "Sin concepto" }, fontWeight = FontWeight.Medium)
            Muted("${formatMoney(current.amountMinor, current.currency)} · ${current.date(state.zone).short()} · ${state.accountLabel(current.accountId).orEmpty()}")
        }
        CategoryChoices(state, null, { it != Category.OTHER }) { ref ->
            when (ref) {
                is CategoryRef.Builtin -> act { setCategory(current.id, ref.category) }
                is CategoryRef.Custom -> act { setCustomCategory(current.id, ref.id) }
            }
        }
        Row {
            TextButton(onClick = { skipped = skipped + current.id }) { Text("Saltar") }
            TextButton(onClick = onClose) { Text("Cerrar") }
        }
    }
}
