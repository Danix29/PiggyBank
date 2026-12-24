package io.github.danix29.piggybank.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import io.github.danix29.piggybank.core.extremes
import io.github.danix29.piggybank.core.longestNoSpendRun
import io.github.danix29.piggybank.core.monthlySeries
import io.github.danix29.piggybank.core.noSpendStreak
import io.github.danix29.piggybank.core.plural
import io.github.danix29.piggybank.core.rollingAverageExpense
import io.github.danix29.piggybank.core.roundUpSavings
import io.github.danix29.piggybank.core.savingMonthsInARow
import io.github.danix29.piggybank.core.tickets
import io.github.danix29.piggybank.core.weekendSharePercent
import io.github.danix29.piggybank.formatMoney
import java.time.LocalDate
import java.time.YearMonth

/** What the way of spending says, apart from how much: all of it worked out from the lines the screens already share. */
@Composable
fun HabitsSection(state: UiState, month: YearMonth) {
    Section("Cómo gastas") {
        val today = LocalDate.now(state.zone)
        val habits = remember(state.lines, month) { habitsOf(state, month, today) }
        if (habits.tickets == null) { Muted("Sin gastos este mes."); return@Section }
        habits.streak.takeIf { it > 0 && month == YearMonth.from(today) }?.let { Line("Racha sin gastar", null, plural(it, "día", "días")) }
        Line("Mayor racha del mes", null, plural(habits.longestRun, "día", "días"))
        Line("Compra media", "Mediana ${formatMoney(habits.tickets.median)}", formatMoney(habits.tickets.average))
        habits.weekend?.let { Line("Gasto en fin de semana", null, "$it %") }
        habits.average?.let { Line("Media de los meses anteriores", null, formatMoney(it)) }
        Line("Meses seguidos ahorrando", null, habits.savingMonths.toString())
        habits.extremes?.let {
            Line("Mejor mes", it.best.month.title(), formatMoney(it.best.net))
            Line("Peor mes", it.worst.month.title(), formatMoney(it.worst.net))
        }
        Line("Redondeando cada pago al euro", "Lo que habrías apartado este mes", formatMoney(habits.roundUp))
    }
}

internal class Habits(
    val streak: Int, val longestRun: Int, val tickets: io.github.danix29.piggybank.core.Tickets?, val weekend: Int?, val average: Long?,
    val savingMonths: Int, val extremes: io.github.danix29.piggybank.core.Extremes?, val roundUp: Long,
)

internal fun habitsOf(state: UiState, month: YearMonth, today: LocalDate): Habits {
    val lines = state.lines
    val until = if (month == YearMonth.from(today)) today.dayOfMonth else month.lengthOfMonth()
    val series = monthlySeries(lines, month, 12)
    return Habits(
        streak = noSpendStreak(lines, today), longestRun = longestNoSpendRun(lines, month, until), tickets = tickets(lines, month),
        weekend = weekendSharePercent(lines, month), average = rollingAverageExpense(series, month, 3),
        savingMonths = savingMonthsInARow(series), extremes = extremes(series), roundUp = roundUpSavings(lines, month),
    )
}
