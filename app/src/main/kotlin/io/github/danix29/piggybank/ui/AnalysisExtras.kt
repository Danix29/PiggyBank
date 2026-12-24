package io.github.danix29.piggybank.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import io.github.danix29.piggybank.SPANISH
import io.github.danix29.piggybank.core.Area
import io.github.danix29.piggybank.core.Category
import io.github.danix29.piggybank.core.LedgerLine
import io.github.danix29.piggybank.core.MerchantCard
import io.github.danix29.piggybank.core.Spend
import io.github.danix29.piggybank.core.Trend
import io.github.danix29.piggybank.core.areaCost
import io.github.danix29.piggybank.core.categoryTrend
import io.github.danix29.piggybank.core.compare
import io.github.danix29.piggybank.core.fixedVariable
import io.github.danix29.piggybank.core.inMonth
import io.github.danix29.piggybank.core.inYear
import io.github.danix29.piggybank.core.monthlySeries
import io.github.danix29.piggybank.core.biggestSpends
import io.github.danix29.piggybank.core.dayFigures
import io.github.danix29.piggybank.core.outliers
import io.github.danix29.piggybank.core.savingsRate
import io.github.danix29.piggybank.core.spendingByWeekday
import io.github.danix29.piggybank.core.topMerchants
import io.github.danix29.piggybank.core.weeklySummary
import io.github.danix29.piggybank.core.yearToDate
import io.github.danix29.piggybank.formatMoney
import io.github.danix29.piggybank.formatSigned
import io.github.danix29.piggybank.short
import java.time.LocalDate
import java.time.YearMonth
import java.time.format.TextStyle

/** Every expense the analysis sees, split payments counted in each of their categories. Same rules as [UiState.lines]. */
fun UiState.spendList(): List<Spend> = movements.filter { !it.pending && !it.internal && (it.amountMinor < 0 || it.refund) }.flatMap { m ->
    val base = Spend(
        m.id, m.date(zone), -m.amountMinor, m.category, displayName(m.concept), io.github.danix29.piggybank.core.merchantKey(m.concept), m.accountId,
        fixed = m.recurringId != null, subcategory = m.subcategory?.let { id -> customCategories.find { it.id == id }?.name }, tags = tags[m.id].orEmpty(),
    )
    splits[m.id]?.map { base.copy(minor = -it.amountMinor, category = it.category) } ?: listOf(base)
}

private val ranges = listOf(1, 2, 3, 6, 12)

@Composable
fun AnalysisExtras(state: UiState, month: YearMonth, accounts: Set<String>, lines: List<LedgerLine>, onOpen: (Long) -> Unit) {
    val all = remember(state.movements, state.splits, state.tags, accounts) { state.spendList().let { s -> if (accounts.isEmpty()) s else s.filter { it.accountId in accounts } } }
    val extraordinary = remember(all) { outliers(all) }
    var withoutExtras by rememberSaveable { mutableStateOf(false) }
    val spends = if (withoutExtras) all.filter { it.id !in extraordinary } else all
    var trendOf by remember { mutableStateOf<Category?>(null) }
    var merchant by remember { mutableStateOf<MerchantCard?>(null) }
    var listed by remember { mutableStateOf<List<Spend>?>(null) }

    Section("El mes en cifras") {
        val until = if (month == YearMonth.now()) LocalDate.now().dayOfMonth else month.lengthOfMonth()
        val figures = remember(all, month, until) { dayFigures(all, month, until) }
        val biggest = remember(all, month) { biggestSpends(all, month) }
        if (biggest.isEmpty()) Muted("Sin gastos este mes.") else {
            Line("Gasto medio al día", null, formatMoney(figures.average))
            figures.busiest?.let { (day, total) -> Line("Día de más gasto", day.short(), formatMoney(total)) }
            Line("Días sin gastar", if (figures.quietDays == 1) "1 día" else "${figures.quietDays} días", null)
            Muted("Los cinco mayores gastos", Modifier.padding(top = 8.dp))
            biggest.forEach { Line(it.name, it.date.short(), formatMoney(it.minor), onClick = { onOpen(it.id) }) }
        }
    }

    HabitsSection(state, month)

    Section("Gastos atípicos") {
        if (extraordinary.isEmpty()) Muted("Nada fuera de lo normal: hace falta historial en cada categoría para detectarlo.")
        else {
            val total = all.filter { it.id in extraordinary }.sumOf { it.minor }
            Toggle("Sin extraordinarios", "${extraordinary.size} compras, ${formatMoney(total)}. Dejan de contar en las vistas de esta pantalla.", withoutExtras) { withoutExtras = it }
            SecondaryButton("Ver cuáles son") { listed = all.filter { it.id in extraordinary }.sortedByDescending { it.minor } }
        }
    }

    Section("Comparar") {
        var years by rememberSaveable { mutableStateOf(false) }
        var back by rememberSaveable { mutableIntStateOf(1) }
        Choices(listOf(false, true), years, { if (it) "Años" else "Meses" }) { years = it }
        if (!years) Choices(ranges, back, { if (it == 1) "Mes anterior" else "Hace $it meses" }) { back = it }
        val first = if (years) spends.inYear(month.year - 1) else spends.inMonth(month.minusMonths(back.toLong()))
        val second = if (years) spends.inYear(month.year) else spends.inMonth(month)
        val firstName = if (years) "${month.year - 1}" else month.minusMonths(back.toLong()).title()
        val secondName = if (years) "${month.year}" else month.title()
        Muted("$firstName → $secondName")
        val changes = remember(first, second) { compare(first, second).filter { it.first != 0L || it.second != 0L } }
        if (changes.isEmpty()) Muted("Sin gastos en estos periodos.")
        changes.take(10).forEach { c ->
            Line(
                "${c.category.icon}  ${c.category.label}", "${formatMoney(c.first)} → ${formatMoney(c.second)}" + (c.percent?.let { "  ($it %)" } ?: ""),
                formatSigned(c.delta), valueColor = if (c.delta > 0) LocalMoneyColors.current.expense else LocalMoneyColors.current.income, onClick = { trendOf = c.category },
            )
        }
        if (changes.isNotEmpty()) Muted("Toca una categoría para ver su media y su evolución.")
    }

    Section("Comercios del año ${month.year}") {
        val top = remember(spends, month.year) { topMerchants(spends, month.year) }
        if (top.isEmpty()) Muted("Sin gastos este año.")
        top.forEach { card -> Line(card.name, "${card.count} compras · media ${formatMoney(card.average)}", formatMoney(card.total), onClick = { merchant = card }) }
    }

    Section("Hábitos") {
        val split = fixedVariable(spends.inMonth(month))
        Line("Gastos fijos", "Recibos y pagos recurrentes", formatMoney(split.fixed))
        Line("Gastos variables", value = formatMoney(split.variable))
        if (split.total > 0) {
            Bar(split.fixedPercent / 100f, MaterialTheme.colorScheme.primary)
            Muted("${split.fixedPercent} % del mes ya estaba comprometido.")
        }
        Text("Ahorro mes a mes", Modifier.padding(top = 12.dp), fontWeight = FontWeight.Medium)
        savingsRate(monthlySeries(lines, month, 6)).forEach { p ->
            Line(p.month.title(), p.percent?.let { "$it % de lo que ingresas" } ?: "Sin ingresos este mes", formatSigned(p.saved))
        }
        Text("Gasto por día de la semana", Modifier.padding(top = 12.dp), fontWeight = FontWeight.Medium)
        val to = if (month == YearMonth.now()) LocalDate.now() else month.atEndOfMonth()
        val days = remember(spends, to) { spendingByWeekday(spends, to.minusDays(89), to) }
        val largest = days.maxOf { it.average }.coerceAtLeast(1)
        days.forEach { d ->
            Line(d.day.getDisplayName(TextStyle.FULL, SPANISH).replaceFirstChar { it.uppercase() }, "Media por ${d.day.getDisplayName(TextStyle.FULL, SPANISH)}", formatMoney(d.average))
            Bar(d.average.toFloat() / largest, LocalMoneyColors.current.expense)
        }
        Muted("Últimos 90 días hasta ${to.short()}.")
    }

    Section("Gasto acumulado del año") {
        val months = if (month.year == LocalDate.now().year) LocalDate.now().monthValue else 12
        val current = remember(spends, month.year) { yearToDate(spends, month.year, months) }
        val previous = remember(spends, month.year) { yearToDate(spends, month.year - 1, 12) }
        var at by rememberSaveable(month.year) { mutableIntStateOf(months) }
        Text("Hasta el mes $at", fontWeight = FontWeight.Medium)
        Column(Modifier.padding(top = 4.dp, bottom = 10.dp), Arrangement.spacedBy(4.dp)) {
            LegendKey("${month.year}: ${current.getOrNull(at - 1)?.let(::formatMoney) ?: "aún sin datos"}", LocalMoneyColors.current.expense)
            LegendKey("${month.year - 1}: ${formatMoney(previous.getOrElse(at - 1) { 0 })}", MaterialTheme.colorScheme.onSurfaceVariant)
        }
        SpendingPaceChart(current, previous, 12, at) { at = it }
    }

    Section("Coste real por ámbito") {
        var area by rememberSaveable { mutableStateOf<String?>(null) }
        val options = remember(state.allTags) { state.allTags.map { "#$it" } + Category.entries.filter { !it.internal }.map { it.label } }
        Choices(options, area, { it }) { area = it }
        val chosen = area?.let { name ->
            if (name.startsWith("#")) Area(name, tags = setOf(name.drop(1))) else Area(name, categories = Category.entries.filter { it.label == name }.toSet())
        }
        if (chosen == null) Muted("Elige una etiqueta o una categoría: reúne todo lo que cuesta, por subcategorías.")
        else {
            val cost = remember(spends, chosen, month.year) { areaCost(spends, chosen, month.year) }
            Line("Total ${month.year}", value = formatMoney(cost.total))
            cost.parts.forEach { (name, total) ->
                Line(name, value = formatMoney(total))
                Bar(total.toFloat() / cost.parts.first().second.coerceAtLeast(1), LocalMoneyColors.current.expense)
            }
        }
    }

    trendOf?.let { category ->
        Sheet(onClose = { trendOf = null }) {
            var count by rememberSaveable { mutableIntStateOf(6) }
            val trend = remember(spends, category, month, count) { categoryTrend(spends, category, month, count) }
            Text("${category.icon}  ${category.label}", style = MaterialTheme.typography.titleLarge)
            Choices(listOf(6, 12), count, { "$it meses" }) { count = it }
            Line("Media mensual", value = formatMoney(trend.average))
            Muted(when (trend.trend) { Trend.UP -> "Va a más: la segunda mitad gasta más que la primera."; Trend.DOWN -> "Va a menos."; Trend.FLAT -> "Estable." })
            val largest = trend.series.maxOrNull()?.coerceAtLeast(1) ?: 1
            trend.series.forEachIndexed { i, value ->
                val m = month.minusMonths((trend.series.size - 1L - i))
                Line(m.title(), value = formatMoney(value))
                Bar(value.toFloat() / largest, LocalMoneyColors.current.expense)
            }
        }
    }
    merchant?.let { card ->
        Sheet(onClose = { merchant = null }) {
            Text(card.name, style = MaterialTheme.typography.titleLarge)
            Line("Total gastado", value = formatMoney(card.total))
            Line("Compras", "Desde el ${card.first.short()} hasta el ${card.last.short()}", "${card.count}")
            Line("Gasto medio", value = formatMoney(card.average))
            val largest = card.purchases.maxOf { it.minor }.coerceAtLeast(1)
            card.purchases.take(30).forEach { p ->
                Line(p.date.short(), value = formatMoney(p.minor), onClick = { merchant = null; onOpen(p.id) })
                Bar(p.minor.coerceAtLeast(0).toFloat() / largest, LocalMoneyColors.current.expense)
            }
        }
    }
    listed?.let { rows ->
        Sheet(onClose = { listed = null }) {
            Text("Gastos atípicos", style = MaterialTheme.typography.titleLarge)
            Muted("Más de tres veces lo habitual de su categoría.")
            rows.forEach { s -> Line(s.name, "${s.category.label} · ${s.date.short()}", formatMoney(s.minor), onClick = { listed = null; onOpen(s.id) }) }
        }
    }
}

/** Last week against the one before. Shown once on the first opening of each week; no notification. */
@Composable
fun WeeklyCard(state: UiState, today: LocalDate, onDismiss: () -> Unit) {
    val week = remember(state.movements, today) { weeklySummary(state.spendList(), today) }
    if (week.count == 0) return
    Panel(Modifier.fillMaxWidth().padding(bottom = 12.dp)) {
        Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween) {
            Text("Tu semana pasada", fontWeight = FontWeight.Medium)
            SecondaryButton("Entendido", onClick = onDismiss)
        }
        Line("Gastaste", "${week.count} compras", formatMoney(week.spent))
        if (week.before > 0) {
            val diff = week.spent - week.before
            Muted(if (diff > 0) "${formatMoney(diff)} más que la semana anterior." else if (diff < 0) "${formatMoney(-diff)} menos que la semana anterior." else "Igual que la semana anterior.")
        }
        week.top?.let { Muted("Lo que más: ${it.icon} ${it.label}.") }
        week.biggest?.let { Muted("La compra más grande: ${it.name}, ${formatMoney(it.minor)}.") }
    }
}
