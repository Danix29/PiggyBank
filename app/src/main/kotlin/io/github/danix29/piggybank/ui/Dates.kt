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
private val strictDate = DateTimeFormatter.ofPattern("d/M/uuuu").withResolverStyle(ResolverStyle.STRICT)

fun parseTypedDate(text: String): LocalDate? = runCatching { LocalDate.parse(text.trim(), strictDate) }.getOrNull()

fun noonOf(day: LocalDate, zone: ZoneId): Long = day.atTime(12, 0).atZone(zone).toInstant().toEpochMilli()

@Composable
fun DateField(value: String, label: String = "Fecha (día/mes/año)", onChange: (String) -> Unit) = OutlinedTextField(
    value, onChange, Modifier.fillMaxWidth(), singleLine = true, label = { Text(label) }, isError = parseTypedDate(value) == null,
)
