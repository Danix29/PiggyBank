package io.github.danix29.piggybank.core

import java.time.LocalDate

data class ExportRow(
    val date: LocalDate, val concept: String, val category: String, val amountMinor: Long, val account: String, val note: String = "", val tags: Set<String> = emptySet(), val currency: String = "EUR",
)

private val formulaStart = charArrayOf('=', '+', '-', '@', '\t', '\r')

/** Spreadsheets run a cell that starts with these as a formula; a leading apostrophe keeps it as text. */
fun csvText(value: String): String {
    val safe = if (value.isNotEmpty() && value[0] in formulaStart) "'$value" else value
    return if (safe.any { it == ';' || it == '"' || it == '\n' || it == '\r' }) "\"" + safe.replace("\"", "\"\"") + "\"" else safe
}

/** Euros with a decimal comma, the way a Spanish spreadsheet reads them. */
fun csvAmount(minor: Long, currency: String = "EUR"): String {
    val abs = kotlin.math.abs(minor)
    val sign = if (minor < 0) "-" else ""
    // A yen has no cents: 1200 is "1200", not "12,00".
    val decimals = runCatching { java.util.Currency.getInstance(currency).defaultFractionDigits }.getOrDefault(2).coerceAtLeast(0)
    if (decimals == 0) return "$sign$abs"
    var factor = 1L
    repeat(decimals) { factor *= 10 }
    return "$sign${abs / factor},${(abs % factor).toString().padStart(decimals, '0')}"
}

/** Semicolon separated, one line per movement, newest last. */
fun csvOf(rows: List<ExportRow>): String = buildString {
    append("Fecha;Concepto;Categoría;Importe;Cuenta;Nota;Etiquetas;Moneda\n")
    rows.sortedBy { it.date }.forEach {
        append(listOf(it.date.toString(), csvText(it.concept), csvText(it.category), csvAmount(it.amountMinor, it.currency), csvText(it.account), csvText(it.note), csvText(it.tags.sorted().joinToString(" ")), csvText(it.currency)).joinToString(";"))
        append('\n')
    }
}
