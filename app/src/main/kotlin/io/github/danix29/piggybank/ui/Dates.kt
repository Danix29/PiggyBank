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

/** "15/12/2026", "15-12-2026", "15.12.26"; "hoy" and "ayer" count too. */
fun parseTypedDate(text: String, today: LocalDate = LocalDate.now()): LocalDate? {
    val typed = text.trim().lowercase()
    if (typed == "hoy") return today
    if (typed == "ayer") return today.minusDays(1)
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
    supportingText = { if (parseTypedDate(value) == null) Text("Día/mes/año, o «hoy» y «ayer»") },
)
