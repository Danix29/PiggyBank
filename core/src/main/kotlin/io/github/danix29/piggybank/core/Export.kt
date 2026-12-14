package io.github.danix29.piggybank.core

import java.time.LocalDate

data class ExportRow(
    val date: LocalDate, val concept: String, val category: String, val amountMinor: Long, val account: String, val note: String = "", val tags: Set<String> = emptySet(),
)

private val formulaStart = charArrayOf('=', '+', '-', '@', '\t', '\r')

/** Spreadsheets run a cell that starts with these as a formula; a leading apostrophe keeps it as text. */
fun csvText(value: String): String {
    val safe = if (value.isNotEmpty() && value[0] in formulaStart) "'$value" else value
    return if (safe.any { it == ';' || it == '"' || it == '\n' || it == '\r' }) "\"" + safe.replace("\"", "\"\"") + "\"" else safe
}

/** Euros with a decimal comma, the way a Spanish spreadsheet reads them. */
fun csvAmount(minor: Long): String {
    val abs = kotlin.math.abs(minor)
    return (if (minor < 0) "-" else "") + "${abs / 100},${(abs % 100).toString().padStart(2, '0')}"
}

/** Semicolon separated, one line per movement, newest last. */
fun csvOf(rows: List<ExportRow>): String = buildString {
    append("Fecha;Concepto;Categoría;Importe;Cuenta;Nota;Etiquetas\n")
    rows.sortedBy { it.date }.forEach {
        append(listOf(it.date.toString(), csvText(it.concept), csvText(it.category), csvAmount(it.amountMinor), csvText(it.account), csvText(it.note), csvText(it.tags.sorted().joinToString(" "))).joinToString(";"))
        append('\n')
    }
}
