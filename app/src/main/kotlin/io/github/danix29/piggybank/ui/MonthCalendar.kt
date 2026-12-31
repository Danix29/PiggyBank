package io.github.danix29.piggybank.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import io.github.danix29.piggybank.SPANISH
import io.github.danix29.piggybank.core.DayTotal
import io.github.danix29.piggybank.formatMoney
import io.github.danix29.piggybank.formatSigned
import java.time.LocalDate
import java.time.YearMonth
import java.time.format.DateTimeFormatter
import kotlin.math.abs
import kotlin.math.sqrt

private val dayTitle = DateTimeFormatter.ofPattern("EEEE d 'de' MMMM", SPANISH)

/** Each day shows its net. The sign tells income from expense, so color is never the only clue. */
@Composable
fun MonthCalendar(month: YearMonth, totals: Map<LocalDate, DayTotal>, state: UiState, onOpen: (Long) -> Unit) {
    var chosen by rememberSaveable(month) { mutableStateOf<LocalDate?>(null) }
    val largest = totals.values.maxOfOrNull { abs(it.net) }?.coerceAtLeast(1) ?: 1
    val days = List(month.atDay(1).dayOfWeek.value - 1) { null } + (1..month.lengthOfMonth()).map { month.atDay(it) }

    Row(Modifier.fillMaxWidth().padding(bottom = 12.dp), Arrangement.SpaceBetween) {
        val colors = LocalMoneyColors.current
        Figure("Días en positivo", totals.values.count { it.net > 0 }, colors.income)
        Figure("Días en negativo", totals.values.count { it.net < 0 }, colors.expense)
        val today = LocalDate.now()
        val passed = if (month == YearMonth.from(today)) today.dayOfMonth else month.lengthOfMonth()
        Figure("Días sin gasto", (1..passed).count { (totals[month.atDay(it)]?.expense ?: 0) <= 0 }, MaterialTheme.colorScheme.onSurface)
    }
    Row(Modifier.fillMaxWidth().padding(bottom = 6.dp)) {
        listOf("L", "M", "X", "J", "V", "S", "D").forEach {
            Text(it, Modifier.weight(1f), textAlign = TextAlign.Center, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
    days.chunked(7).forEach { week ->
        Row(Modifier.fillMaxWidth().padding(bottom = 4.dp), Arrangement.spacedBy(4.dp)) {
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
        val movements = state.movementsOn(day)
        if (movements.isEmpty()) Muted("Sin movimientos.")
        movements.forEach { MovementRow(it, state, onClick = { onOpen(it.id) }) }
    }
}

@Composable
private fun Figure(label: String, value: Int, color: Color) = Column(horizontalAlignment = Alignment.CenterHorizontally) {
    Text("$value", style = MaterialTheme.typography.headlineSmall, color = color, fontWeight = FontWeight.SemiBold)
    Muted(label)
}

@Composable
private fun DayCell(day: LocalDate, total: DayTotal?, largest: Long, chosen: Boolean, modifier: Modifier, onClick: () -> Unit) {
    val colors = LocalMoneyColors.current
    val shape = RoundedCornerShape(12.dp)
    val net = total?.net ?: 0
    val money = if (net > 0) colors.income else colors.expense
    // The square root keeps small days visible next to a payday or a big purchase.
    val strength = if (net == 0L) 0f else 0.22f + 0.55f * sqrt(abs(net).toFloat() / largest)
    val empty = MaterialTheme.colorScheme.surfaceContainerHighest.copy(alpha = 0.6f)
    val fill = if (net == 0L) Brush.verticalGradient(listOf(empty, empty))
    else Brush.verticalGradient(listOf(money.copy(alpha = strength * 0.35f), money.copy(alpha = strength)))
    val today = day == LocalDate.now()
    Column(
        modifier.height(58.dp).clip(shape).background(fill)
            .then(if (chosen) Modifier.border(2.dp, MaterialTheme.colorScheme.onSurface, shape) else Modifier)
            .clickable(onClick = onClick)
            .clearAndSetSemantics {
                contentDescription = day.format(dayTitle) + if (total == null) ", sin movimientos" else ", neto ${formatSigned(net)}"
                selected = chosen
                onClick { onClick(); true }
            }.padding(vertical = 4.dp),
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.SpaceBetween,
    ) {
        Box(Modifier.size(20.dp).clip(CircleShape).background(if (today) MaterialTheme.colorScheme.primary else Color.Transparent), Alignment.Center) {
            Text(
                "${day.dayOfMonth}", style = MaterialTheme.typography.labelSmall,
                color = if (today) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        if (total != null) {
            Text((if (net > 0) "+" else "") + compactEuros(net), maxLines = 1, style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold)
        }
    }
}
