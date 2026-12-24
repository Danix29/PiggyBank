package io.github.danix29.piggybank.ui

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import io.github.danix29.piggybank.core.Category
import io.github.danix29.piggybank.data.EUR
import io.github.danix29.piggybank.data.MovementEntity
import java.io.Serializable
import java.time.LocalDate
import java.time.YearMonth
import kotlin.math.abs

enum class Direction(val label: String) { ALL("Todos"), EXPENSES("Gastos"), INCOME("Ingresos"), REVIEW("Por revisar") }

enum class Sort(val label: String) { DATE("Fecha"), AMOUNT("Importe"), SHOP("Comercio") }

enum class Period(val label: String, val back: Long?) { ALL("Siempre", null), THIS_MONTH("Este mes", 0), LAST_MONTH("Mes anterior", 1) }

data class Filter(
    val query: String = "",
    val direction: Direction = Direction.ALL,
    val accountId: String? = null,
    val category: Category? = null,
    val period: Period = Period.ALL,
    val tag: String? = null,
    /** Absolute amounts, in cents. */
    val minMinor: Long? = null,
    val maxMinor: Long? = null,
    val from: LocalDate? = null,
    val to: LocalDate? = null,
    val sort: Sort = Sort.DATE,
) : Serializable {
    val isActive: Boolean get() = copy(query = query.trim()) != Filter()
}

/**
 * Every condition has to be met. A refund belongs to the expenses, and money that only changes place is neither an expense
 * nor an income, so the totals are the same as in the rest of the app.
 */
fun UiState.filtered(filter: Filter, today: LocalDate): List<MovementEntity> {
    val query = filter.query.trim()
    val month = filter.period.back?.let { YearMonth.from(today).minusMonths(it) }
    val matching = movements.filter {
        val income = it.amountMinor > 0 && !it.refund
        val counts = !it.internal || filter.category != null
        when (filter.direction) {
            Direction.ALL -> true
            Direction.EXPENSES -> !income && counts
            Direction.INCOME -> income && counts
            Direction.REVIEW -> it.pending && !it.provisional
        } && (filter.tag == null || filter.tag in tags[it.id].orEmpty()) &&
            (filter.minMinor == null || abs(it.amountMinor) >= filter.minMinor) && (filter.maxMinor == null || abs(it.amountMinor) <= filter.maxMinor) &&
            (filter.from == null || !it.date(zone).isBefore(filter.from)) && (filter.to == null || !it.date(zone).isAfter(filter.to)) && (filter.accountId == null || it.accountId == filter.accountId) && (filter.category == null || it.category == filter.category) &&
            (month == null || YearMonth.from(it.date(zone)) == month) &&
            (query.isEmpty() || io.github.danix29.piggybank.core.matchesSearch(
                query, it.concept, displayName(it.concept), it.note, it.category.label, categoryName(it), accountLabel(it.accountId).orEmpty(),
                tags[it.id].orEmpty().joinToString(" "), io.github.danix29.piggybank.core.amountSearchText(it.amountMinor),
            ))
    }
    return when (filter.sort) {
        Sort.DATE -> matching
        Sort.AMOUNT -> matching.sortedWith(compareByDescending<MovementEntity> { abs(it.amountMinor) }.thenByDescending { it.at })
        Sort.SHOP -> matching.sortedWith(compareBy<MovementEntity> { io.github.danix29.piggybank.core.searchKey(displayName(it.concept)) }.thenByDescending { it.at })
    }
}

/** Possible duplicates only add up when they are what is being looked at, and other currencies never do. */
fun totalOf(movements: List<MovementEntity>, filter: Filter): Long =
    movements.filter { it.currency == EUR && (!it.pending || filter.direction == Direction.REVIEW) }.sumOf { it.amountMinor }

@Composable
fun FilterRow(filter: Filter, state: UiState, onMore: () -> Unit = {}, onChange: (Filter) -> Unit) = Row(
    Modifier.horizontalScroll(rememberScrollState()), Arrangement.spacedBy(8.dp), Alignment.CenterVertically,
) {
    Direction.entries.drop(1).forEach { direction ->
        val on = filter.direction == direction
        FilterChip(on, { onChange(filter.copy(direction = if (on) Direction.ALL else direction)) }, { Text(direction.label) })
    }
    Period.entries.drop(1).forEach { period ->
        val on = filter.period == period
        FilterChip(on, { onChange(filter.copy(period = if (on) Period.ALL else period)) }, { Text(period.label) })
    }
    val accounts = groupAccounts(state.shownAccounts, state.balances).flatMap { it.accounts }
    PickerChip("Cuenta", accounts, accounts.find { it.id == filter.accountId }, { it.label }) { onChange(filter.copy(accountId = it?.id)) }
    PickerChip("Categoría", Category.entries, filter.category, { "${it.icon} ${it.label}" }) { onChange(filter.copy(category = it)) }
    if (state.allTags.isNotEmpty()) PickerChip("Etiqueta", state.allTags, filter.tag, { "#$it" }) { onChange(filter.copy(tag = it)) }
    FilterChip(filter.minMinor != null || filter.maxMinor != null || filter.from != null || filter.to != null || filter.sort != Sort.DATE, onMore, { Text("Más…") })
    if (filter.copy(query = "").isActive) TextButton(onClick = { onChange(Filter(query = filter.query)) }) { Text("Quitar filtros") }
}

@Composable
private fun <T> PickerChip(name: String, options: List<T>, selected: T?, label: (T) -> String, onSelect: (T?) -> Unit) = Box {
    var open by remember { mutableStateOf(false) }
    FilterChip(selected != null, { open = true }, { Text(selected?.let(label) ?: name) })
    DropdownMenu(open, { open = false }) {
        if (selected != null) DropdownMenuItem({ Text("Todas") }, { open = false; onSelect(null) })
        options.forEach { DropdownMenuItem({ Text(label(it)) }, { open = false; onSelect(it) }) }
    }
}
