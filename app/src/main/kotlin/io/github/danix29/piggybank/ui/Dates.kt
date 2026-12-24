package io.github.danix29.piggybank.ui

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.ResolverStyle

val typedDate: DateTimeFormatter = DateTimeFormatter.ofPattern("dd/MM/uuuu")

private val flexibleDates = listOf("d/M/uuuu", "d-M-uuuu", "d.M.uuuu", "d/M/uu", "d-M-uu", "d.M.uu").map { DateTimeFormatter.ofPattern(it).withResolverStyle(ResolverStyle.STRICT) }

private val monthPrefixes = listOf("ene", "feb", "mar", "abr", "may", "jun", "jul", "ago", "sep", "oct", "nov", "dic")
private val weekdays = listOf("lunes", "martes", "miercoles", "jueves", "viernes", "sabado", "domingo")
private val daysAgo = Regex("""hace (\d{1,4}) d[ií]as?""")
private val dayAndMonth = Regex("""(\d{1,2})(?: de | )([a-zñ]{3,10})\.?(?:(?: de | )(\d{4}))?""")

/**
 * "15/12/2026", "15-12-2026", "15.12.26"; also "hoy", "ayer", "anteayer", "mañana", "hace 3 días", "15 dic", "15 de diciembre de 2025"
 * and the name of a weekday (the last one, today included). Without a year it is the current one.
 */
fun parseTypedDate(text: String, today: LocalDate = LocalDate.now()): LocalDate? {
    val typed = text.trim().lowercase()
    when (typed) {
        "hoy" -> return today
        "ayer" -> return today.minusDays(1)
        "anteayer" -> return today.minusDays(2)
        "mañana" -> return today.plusDays(1)
    }
    daysAgo.matchEntire(typed)?.let { return today.minusDays(it.groupValues[1].toLong()) }
    weekdays.indexOf(io.github.danix29.piggybank.core.searchKey(typed)).takeIf { it >= 0 }?.let { target ->
        return today.minusDays(((today.dayOfWeek.ordinal - target + 7) % 7).toLong())
    }
    dayAndMonth.matchEntire(typed)?.let { m ->
        val month = monthPrefixes.indexOf(m.groupValues[2].take(3).let { if (it == "set") "sep" else it }) + 1
        val year = m.groupValues[3].toIntOrNull() ?: today.year
        if (month > 0) return runCatching { LocalDate.of(year, month, m.groupValues[1].toInt()) }.getOrNull()
    }
    return flexibleDates.firstNotNullOfOrNull { runCatching { LocalDate.parse(typed, it) }.getOrNull() }
}

/** "Hoy", "Ayer" or the long date, for the title of a day in a list. */
fun dayLabel(day: LocalDate, today: LocalDate, long: DateTimeFormatter): String = when (day) {
    today -> "Hoy"
    today.minusDays(1) -> "Ayer"
    else -> day.format(long).replaceFirstChar { it.uppercase() }
}

fun noonOf(day: LocalDate, zone: ZoneId): Long = day.atTime(12, 0).atZone(zone).toInstant().toEpochMilli()

@Composable
fun DateField(value: String, label: String = "Fecha (día/mes/año)", onChange: (String) -> Unit) = OutlinedTextField(
    value, onChange, Modifier.fillMaxWidth(), singleLine = true, label = { Text(label) }, isError = parseTypedDate(value) == null,
    supportingText = { if (parseTypedDate(value) == null) Text("Día/mes/año, «hoy», «ayer» o «15 dic»") },
)
