package io.github.danix29.piggybank.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.material3.TextButton
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import io.github.danix29.piggybank.R
import io.github.danix29.piggybank.SPANISH
import io.github.danix29.piggybank.core.DayTotal
import io.github.danix29.piggybank.core.LedgerLine
import io.github.danix29.piggybank.core.cumulativeSpending
import io.github.danix29.piggybank.core.dailyTotals
import io.github.danix29.piggybank.core.monthlySeries
import io.github.danix29.piggybank.core.summarizeYear
import io.github.danix29.piggybank.formatMoney
import io.github.danix29.piggybank.formatSigned
import java.time.LocalDate
import java.time.YearMonth
import java.time.format.DateTimeFormatter
import kotlin.math.abs

/** With fewer days a single purchase would decide the whole month. */
private const val PROJECT_FROM = 3
private const val TOP_CATEGORIES = 5
private val monthName = DateTimeFormatter.ofPattern("MMMM yyyy", SPANISH)
private val dayTitle = DateTimeFormatter.ofPattern("EEEE d 'de' MMMM", SPANISH)

fun YearMonth.title(): String = format(monthName).replaceFirstChar { it.uppercase() }

@Composable
fun MonthHeader(back: Int, onChange: (Int) -> Unit) {
    Row(Modifier.fillMaxWidth().padding(top = 8.dp), Arrangement.SpaceBetween, Alignment.CenterVertically) {
        IconButton(onClick = { onChange(back + 1) }) { Glyph(R.drawable.ic_back, "Mes anterior") }
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text(YearMonth.now().minusMonths(back.toLong()).title(), Modifier.semantics { heading() }, style = MaterialTheme.typography.titleMedium)
            if (back > 0) TextButton(onClick = { onChange(0) }) { Text("Ir a este mes") }
        }
        IconButton(onClick = { onChange(back - 1) }, enabled = back > 0) {
            Glyph(R.drawable.ic_next, "Mes siguiente", if (back > 0) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.outlineVariant)
        }
    }
}

@Composable
fun AnalysisScreen(state: UiState, onOpen: (Long) -> Unit) {
    var back by rememberSaveable { mutableIntStateOf(0) }
    val month = YearMonth.now().minusMonths(back.toLong())
    var accounts by rememberSaveable { mutableStateOf(emptySet<String>()) }
    val lines = remember(state.lines, accounts) { if (accounts.isEmpty()) state.lines else state.lines.filter { it.accountId in accounts } }

    var detail by remember { mutableStateOf<Detail?>(null) }

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp).padding(bottom = 24.dp)) {
        MonthHeader(back) { back = it }
        if (state.shownAccounts.size > 1) {
            Muted("Cuentas", Modifier.padding(top = 8.dp))
            Choices(state.shownAccounts, null, { (if (it.id in accounts) "✓ " else "") + it.label }) { accounts = if (it.id in accounts) accounts - it.id else accounts + it.id }
        }
        val totals = remember(lines, month) { dailyTotals(lines, month) }
        MonthCalendar(month, totals, state, onOpen)

        Section("Ingresos y gastos") {
            var count by rememberSaveable { mutableIntStateOf(6) }
            val points = remember(lines, month, count) { monthlySeries(lines, month, count) }
            var selected by rememberSaveable(month, count) { mutableIntStateOf(count - 1) }
            val point = points[selected.coerceIn(points.indices)]
            Choices(listOf(6, 12), count, { "$it meses" }) { count = it }
            Text(point.month.title(), Modifier.padding(top = 8.dp), fontWeight = FontWeight.Medium)
            Row(horizontalArrangement = Arrangement.spacedBy(16.dp), modifier = Modifier.padding(vertical = 4.dp)) {
                LegendKey("Ingresos ${formatMoney(point.income)}", LocalMoneyColors.current.income)
                LegendKey("Gastos ${formatMoney(point.expense)}", LocalMoneyColors.current.expense)
            }
            Muted("Neto ${formatSigned(point.net)}", Modifier.padding(bottom = 10.dp))
            IncomeExpenseChart(points, selected) { selected = it }
        }

        Section("Ritmo de gasto") {
            val today = LocalDate.now()
            val length = maxOf(month.lengthOfMonth(), month.minusMonths(1).lengthOfMonth())
            val until = if (month == YearMonth.from(today)) today.dayOfMonth else month.lengthOfMonth()
            val current = remember(lines, month, until) { cumulativeSpending(lines, month, until) }
            val previous = remember(lines, month) { cumulativeSpending(lines, month.minusMonths(1), 31) }
            var day by rememberSaveable(month) { mutableIntStateOf(until) }
            Text("Hasta el día $day", fontWeight = FontWeight.Medium)
            Column(Modifier.padding(top = 4.dp, bottom = 10.dp), Arrangement.spacedBy(4.dp)) {
                val now = current.getOrNull(day - 1)?.let(::formatMoney) ?: "aún sin datos"
                LegendKey("${month.title()}: $now", LocalMoneyColors.current.expense)
                val before = previous.getOrElse(day - 1) { previous.last() }
                LegendKey("${month.minusMonths(1).title()}: ${formatMoney(before)}", MaterialTheme.colorScheme.onSurfaceVariant)
            }
            SpendingPaceChart(current, previous, length, day) { day = it }
            if (month == YearMonth.from(today) && today.dayOfMonth >= PROJECT_FROM) {
                val forecast = remember(state, today) { state.forecast(today) }
                Line(
                    "Previsión a fin de mes", if (forecast.upcoming > 0) "Incluye ${formatMoney(forecast.upcoming)} de recibos por llegar" else "Si sigues al mismo ritmo",
                    formatMoney(forecast.total),
                )
            }
        }

        var income by rememberSaveable { mutableStateOf(false) }
        val origins = remember(state, month, income, accounts) { state.origins(month, income, accounts) }
        FlowSwitch(income) { income = it }
        Section(if (income) "De dónde viene el dinero" else "Dónde más gastas") {
            if (origins.isEmpty()) Muted(if (income) "Sin ingresos este mes." else "Sin gastos este mes.")
            origins.filter { it.total > 0 }.take(8).forEach { origin ->
                val times = origin.movements.size
                Line(
                    origin.name, if (times == 1) "1 movimiento" else "$times movimientos", formatMoney(origin.total),
                    onClick = { detail = Detail(origin.name, origin.movements) },
                )
                Bar(origin.total.toFloat() / origins.first().total, if (income) LocalMoneyColors.current.income else LocalMoneyColors.current.expense)
            }
        }
        YearSection(month.year, lines)
        AnalysisExtras(state, month, accounts, lines, onOpen)
        ReportSection(state, month, lines)
    }
    detail?.let { DetailSheet(it, state, onOpen) { detail = null } }
}

@Composable
private fun YearSection(year: Int, lines: List<LedgerLine>) = Section("Resumen del año $year") {
    val summary = remember(lines, year) { summarizeYear(lines, year) }
    if (summary.income == 0L && summary.expense == 0L) return@Section Muted("Sin movimientos este año.")
    Line("Ingresos", value = formatMoney(summary.income), valueColor = LocalMoneyColors.current.income)
    Line("Gastos", value = formatMoney(summary.expense), valueColor = LocalMoneyColors.current.expense)
    Line("Ahorro neto", if (summary.income > 0 && summary.net > 0) "${summary.net * 100 / summary.income} % de lo que ingresas" else null, formatSigned(summary.net))
    val top = summary.byCategory.entries.filter { it.value > 0 }.sortedByDescending { it.value }.take(TOP_CATEGORIES)
    top.forEach { (category, total) ->
        Line("${category.icon}  ${category.label}", value = formatMoney(total))
        Bar(total.toFloat() / top.first().value, LocalMoneyColors.current.expense)
    }
}

/** Each day shows its net. The sign tells income from expense, so color is never the only clue. */
@Composable
private fun MonthCalendar(month: YearMonth, totals: Map<LocalDate, DayTotal>, state: UiState, onOpen: (Long) -> Unit) {
    var chosen by rememberSaveable(month) { mutableStateOf<LocalDate?>(null) }
    val largest = totals.values.maxOfOrNull { abs(it.net) }?.coerceAtLeast(1) ?: 1
    val days = List(month.atDay(1).dayOfWeek.value - 1) { null } + (1..month.lengthOfMonth()).map { month.atDay(it) }

    Row(Modifier.fillMaxWidth().padding(top = 8.dp, bottom = 4.dp)) {
        listOf("L", "M", "X", "J", "V", "S", "D").forEach {
            Text(it, Modifier.weight(1f), textAlign = TextAlign.Center, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
    days.chunked(7).forEach { week ->
        Row(Modifier.fillMaxWidth().padding(bottom = 3.dp), Arrangement.spacedBy(3.dp)) {
            week.forEach { day ->
                if (day == null) Box(Modifier.weight(1f))
                else DayCell(day, totals[day], largest, day == chosen, Modifier.weight(1f)) { chosen = if (chosen == day) null else day }
            }
            repeat(7 - week.size) { Box(Modifier.weight(1f)) }
        }
    }
    val day = chosen
    if (day == null) {
        Muted("Toca un día para ver sus movimientos.", Modifier.padding(top = 6.dp))
        return
    }
    val total = totals[day]
    Panel(Modifier.padding(top = 8.dp)) {
        Text(day.format(dayTitle).replaceFirstChar { it.uppercase() }, fontWeight = FontWeight.Medium)
        if (total != null) {
            Muted("Ingresos ${formatMoney(total.income)} · Gastos ${formatMoney(total.expense)} · Neto ${formatSigned(total.net)}")
        }
        val movements = state.movements.filter { it.date(state.zone) == day }
        if (movements.isEmpty()) Muted("Sin movimientos.")
        movements.forEach { MovementRow(it, state, onClick = { onOpen(it.id) }) }
    }
}

@Composable
private fun DayCell(day: LocalDate, total: DayTotal?, largest: Long, chosen: Boolean, modifier: Modifier, onClick: () -> Unit) {
    val colors = LocalMoneyColors.current
    val shape = RoundedCornerShape(8.dp)
    val net = total?.net ?: 0
    // Three steps are enough to spot the heavy days and keep the text readable on top.
    val strength = when {
        net == 0L -> 0f
        abs(net) * 3 > largest * 2 -> 0.42f
        abs(net) * 3 > largest -> 0.28f
        else -> 0.15f
    }
    val fill = if (strength == 0f) Color.Transparent else (if (net > 0) colors.income else colors.expense).copy(alpha = strength)
    val line = when {
        chosen -> MaterialTheme.colorScheme.onSurface
        day == LocalDate.now() -> MaterialTheme.colorScheme.primary
        else -> MaterialTheme.colorScheme.outlineVariant
    }
    Column(
        modifier.height(50.dp).clip(shape).background(fill).border(1.dp, line, shape).clickable(onClick = onClick)
            .clearAndSetSemantics {
                contentDescription = day.format(dayTitle) + if (total == null) ", sin movimientos" else ", neto ${formatSigned(net)}"
                selected = chosen
                onClick { onClick(); true }
            }.padding(vertical = 5.dp),
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.SpaceBetween,
    ) {
        Text("${day.dayOfMonth}", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        if (total != null) {
            Text((if (net > 0) "+" else "") + compactEuros(net), maxLines = 1, style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Medium)
        }
    }
}
