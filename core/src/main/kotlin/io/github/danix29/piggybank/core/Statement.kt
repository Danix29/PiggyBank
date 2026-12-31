package io.github.danix29.piggybank.core

import java.math.BigDecimal
import java.time.LocalDate
import kotlin.math.abs

data class StatementRow(
    val date: LocalDate, val concept: String, val kind: Kind, val amountMinor: Long, val balanceMinor: Long? = null,
    /** Security the row is about, when a broker names it. */
    val isin: String? = null,
    /** Exact units bought or sold, always positive. */
    val units: Double? = null,
    /** When the payment was made, if the bank also says so: [date] is then the day it was charged, often days later. */
    val valueDate: LocalDate? = null,
)

/** Movements of one account in euros, oldest first. */
data class Statement(
    val rows: List<StatementRow>,
    /** Every balance follows from the previous one, so nothing was misread or left out. */
    val consistent: Boolean,
    /** Rows in other currencies or not completed. */
    val skipped: Int = 0,
    /** Last four characters of the account number the statement says it belongs to. */
    val accountTail: String? = null,
    /** The layout it was recognised as: Revolut, Trade Republic or nothing in particular. */
    val profile: String? = null,
) {
    val lastBalance: Long? get() = rows.lastOrNull()?.balanceMinor

    /** Units the statement says were bought (positive) or sold (negative) of each security. */
    val positions: Map<String, Double> get() = rows.filter { it.isin != null && it.units != null }
        .groupBy { it.isin!! }.mapValues { (_, l) -> l.sumOf { if (it.amountMinor < 0) it.units!! else -it.units!! } }
}

/** Check digit of an ISIN given its first eleven characters (Luhn over the letters turned into numbers). */
fun isinCheckDigit(body: String): Int {
    val digits = body.uppercase().flatMap { c -> if (c.isLetter()) (c - 'A' + 10).toString().toList() else listOf(c) }.map { it - '0' }
    val sum = digits.reversed().mapIndexed { i, d -> if (i % 2 == 0) (d * 2).let { it / 10 + it % 10 } else d }.sum()
    return (10 - sum % 10) % 10
}

/** Reads statements by what their columns say, not by bank, so a new bank usually needs no changes. */
object StatementParser {
    private const val MAX_LINE = 400
    private const val MAX_ROWS = 10_000
    private const val MAX_CELL = 4_000
    private const val MAX_COLS = 64
    private val months = listOf("ene", "feb", "mar", "abr", "may", "jun", "jul", "ago", "sep", "oct", "nov", "dic")

    // ---------- CSV

    private class Columns(header: List<String>) {
        private val names = header.map { it.folded().replace("\uFEFF", "").trim() }
        private fun find(vararg wanted: String): Int? = wanted.firstNotNullOfOrNull { w -> names.indexOfFirst { it == w }.takeIf { it >= 0 } }
            ?: wanted.firstNotNullOfOrNull { w -> names.indexOfFirst { it.startsWith("$w ") }.takeIf { it >= 0 } }

        val date = find("completed date", "fecha de operacion", "fecha operacion", "fecha", "date", "started date", "fecha valor")
        val otherDate = find("started date", "fecha valor")
        val concept = find("concepto", "descripcion", "description", "movimiento", "operacion", "comercio", "title", "name", "detalle")
        val detail = find("detalle", "type", "tipo")
        val amount = find("importe", "cantidad", "amount")
        val charge = find("cargo", "cargos", "debe", "gasto", "gastos")
        val deposit = find("abono", "abonos", "haber", "ingreso", "ingresos")
        val balance = find("saldo", "balance")
        val currency = find("divisa", "currency", "moneda")
        val state = find("state", "estado")
        val fee = find("fee", "comision", "comisiones")
        val tax = find("tax", "impuesto", "impuestos")
        val shares = find("shares", "participaciones", "acciones", "cantidad de titulos")
        val isin = find("isin", "symbol")
        val complete get() = date != null && concept != null && (amount != null || (charge != null && deposit != null))
    }

    fun fromCsv(text: String): Statement? {
        val delimiter = listOf(';', ',', '\t').maxBy { d -> text.lineSequence().take(30).maxOfOrNull { line -> line.count { it == d } } ?: 0 }
        val table = split(text, delimiter)
        val start = table.take(30).indexOfFirst { Columns(it).complete }
        if (start < 0) return null
        val columns = Columns(table[start])
        var skipped = 0
        val rows = table.drop(start + 1).take(MAX_ROWS).mapNotNull { cells ->
            fun cell(index: Int?) = index?.let { cells.getOrNull(it) }?.trim().orEmpty()
            if (cells.all { it.isBlank() }) return@mapNotNull null
            val foreign = cell(columns.currency).let { it.isNotEmpty() && it.uppercase() !in setOf("EUR", "€") }
            val unfinished = cell(columns.state).let { it.isNotEmpty() && it.uppercase() !in setOf("COMPLETED", "COMPLETADO", "COMPLETADA") }
            val date = dateOf(cell(columns.date)) ?: dateOf(cell(columns.otherDate))
            val amount = if (columns.amount != null) minorOf(cell(columns.amount)) else deposited(minorOf(cell(columns.charge)), minorOf(cell(columns.deposit)))
            if (foreign || unfinished || date == null || amount == null) {
                if (foreign || unfinished) skipped++
                return@mapNotNull null
            }
            val costs = abs(minorOf(cell(columns.fee)) ?: 0) + abs(minorOf(cell(columns.tax)) ?: 0)
            row(date, cell(columns.concept), cell(columns.detail), amount - costs, minorOf(cell(columns.balance)), cell(columns.isin), cell(columns.shares))
                .copy(valueDate = dateOf(cell(columns.otherDate))?.takeIf { it != date })
        }
        val profile = when {
            columns.tax != null && columns.shares != null -> "trade-republic"
            columns.otherDate != null && columns.fee != null -> "revolut"
            else -> null
        }
        return statement(rows, skipped)?.copy(accountTail = ibanTail(text), profile = profile)
    }

    private fun deposited(charge: Long?, deposit: Long?): Long? =
        if (charge == null && deposit == null) null else abs(deposit ?: 0) - abs(charge ?: 0)

    /** Quotes may hold delimiters, line breaks and doubled quotes. */
    private fun split(text: String, delimiter: Char): List<List<String>> {
        val table = mutableListOf<List<String>>()
        var cells = mutableListOf<String>()
        val cell = StringBuilder()
        var quoted = false
        var i = 0
        // A quote that never closes would swallow the rest of the file, so whatever does not fit is dropped.
        fun add(c: Char) { if (cell.length < MAX_CELL) cell.append(c) }
        fun endCell() { if (cells.size < MAX_COLS) cells += cell.toString(); cell.clear() }
        fun endRow() { endCell(); table += cells; cells = mutableListOf() }
        while (i < text.length && table.size <= MAX_ROWS) {
            val c = text[i]
            when {
                quoted && c == '"' && text.getOrNull(i + 1) == '"' -> { add('"'); i++ }
                c == '"' && (quoted || cell.isBlank()) -> quoted = !quoted
                quoted -> add(c)
                c == delimiter -> endCell()
                c == '\n' -> endRow()
                c != '\r' -> add(c)
            }
            i++
        }
        if (cell.isNotEmpty() || cells.isNotEmpty()) endRow()
        return table
    }

    // ---------- PDF, already as lines of text

    private const val DATE = """\d{1,2}[/.-]\d{1,2}[/.-]\d{2,4}|\d{4}-\d{2}-\d{2}|\d{1,2} \p{L}{3,10}\.? \d{4}"""
    private const val MONEY = """[-−+]?\s?\d[\d.,]{0,14}[.,]\d{2}\s?-?\s?(?:€|EUR)?"""
    private val startsWithDate = Regex("^($DATE)\\s+(?:(?:$DATE)\\s+)?")
    private val endsWithMoney = Regex("($MONEY)$")
    private val specialSpaces = Regex("[\u00a0\u202f\u2007]")

    private const val WRAPPED_LINES = 3

    /** Some banks break a long concept over two or three lines and print the amounts on the last one. */
    internal fun joinWrapped(lines: List<String>): List<String> {
        val joined = mutableListOf<String>()
        var open: String? = null
        var added = 0
        for (raw in lines) {
            val line = raw.replace(specialSpaces, " ").trim()
            val current = open
            if (current != null && !startsWithDate.containsMatchIn(line) && added < WRAPPED_LINES) {
                val merged = "$current $line"
                added++
                if (endsWithMoney.containsMatchIn(line)) { joined += merged; open = null } else open = merged
            } else {
                open = null
                if (startsWithDate.containsMatchIn(line) && !endsWithMoney.containsMatchIn(line) && line.length <= MAX_LINE) { open = line; added = 0 } else joined += line
            }
        }
        return joined
    }

    private val ibanRegex = Regex("""\b[A-Z]{2}\d{2}(?:[ ]?[A-Z0-9]{4}){4,7}(?:[ ]?[A-Z0-9]{1,3})?\b""")

    /** The last four characters of the first account number found in the text, if any. */
    fun ibanTail(text: String): String? = ibanRegex.find(text.take(20_000))?.value?.replace(" ", "")?.takeLast(4)

    fun fromLines(lines: List<String>): Statement? = statement(
        joinWrapped(lines).asSequence().filter { it.length <= MAX_LINE }.mapNotNull { line ->
            val text = line.replace(specialSpaces, " ").trim()
            val start = startsWithDate.find(text) ?: return@mapNotNull null
            val date = dateOf(start.groupValues[1]) ?: return@mapNotNull null
            var rest = text.substring(start.range.last + 1)
            val last = endsWithMoney.find(rest) ?: return@mapNotNull null
            rest = rest.take(last.range.first).trimEnd()
            val before = endsWithMoney.find(rest)
            val amount = minorOf((before ?: last).value) ?: return@mapNotNull null
            if (before != null) rest = rest.take(before.range.first).trimEnd()
            row(date, rest, "", amount, before?.let { minorOf(last.value) })
        }.take(MAX_ROWS).toList(),
        skipped = 0,
    )?.copy(accountTail = ibanTail(lines.take(60).joinToString("\n")))

    // ---------- common

    private fun statement(read: List<StatementRow>, skipped: Int): Statement? {
        val rows = read.filter { it.amountMinor != 0L }
        if (rows.isEmpty()) return null
        if (rows.any { it.balanceMinor == null }) {
            val ordered = if (rows.first().date > rows.last().date) rows.reversed() else rows
            return Statement(ordered.sortedBy { it.date }, consistent = false, skipped)
        }
        // The starting balance, when the statement shows it as a row, tells the sign of the first movement.
        val opening = read.firstOrNull { it.amountMinor == 0L }?.balanceMinor
        val orders = listOf(rows, rows.reversed())
        orders.firstOrNull { follows(it, null) }?.let { return Statement(it, consistent = true, skipped) }
        orders.map { signed(it, opening) }.firstOrNull { follows(it, opening) }?.let { return Statement(it, consistent = true, skipped) }
        return Statement(if (rows.first().date > rows.last().date) rows.reversed() else rows, consistent = false, skipped)
    }

    private fun follows(rows: List<StatementRow>, opening: Long?): Boolean =
        (opening == null || opening + rows.first().amountMinor == rows.first().balanceMinor) &&
            rows.first().date <= rows.last().date && rows.zipWithNext().all { (a, b) -> a.balanceMinor!! + b.amountMinor == b.balanceMinor }

    /** Some banks print every amount without sign. */
    private fun signed(rows: List<StatementRow>, opening: Long?): List<StatementRow> = rows.mapIndexed { i, row ->
        val change = (if (i == 0) opening else rows[i - 1].balanceMinor)?.let { row.balanceMinor!! - it }
        if (change != null && abs(change) == abs(row.amountMinor)) row.copy(amountMinor = change) else row
    }

    private val unitsWord = Regex("""(?i)(\d{1,7}(?:[.,]\d{1,6})?)\s*(?:participaciones|part\.?|acciones|shares|uds\.?|titulos)""")

    private fun row(date: LocalDate, concept: String, detail: String, amount: Long, balance: Long?, isinCell: String = "", unitsCell: String = ""): StatementRow {
        val kind = kindOf("$concept $detail".folded())
        val text = "$concept $detail $isinCell"
        val isin = findIsin(text)
        val units = (unitsCell.takeIf { it.isNotBlank() } ?: unitsWord.find(text)?.groupValues?.get(1))?.let(::decimalOf)?.takeIf { it > 0 }
        return StatementRow(date, clean(concept, kind, amount > 0).ifEmpty { clean(detail, kind, amount > 0) }, kind, amount, balance, isin, if (isin == null) null else units)
    }

    /** "1.234,567" and "1,234.567" both mean a bit more than a thousand. */
    private fun decimalOf(text: String): Double? {
        val t = text.trim().filter { it.isDigit() || it == '.' || it == ',' || it == '-' }
        val separator = t.lastIndexOfAny(charArrayOf('.', ','))
        val whole = if (separator < 0) t else t.take(separator).filter { it.isDigit() || it == '-' } + "." + t.drop(separator + 1)
        return whole.toDoubleOrNull()?.let { kotlin.math.abs(it) }
    }

    private val transferWords = Regex("transferencia|traspaso|nomina")
    private val cardWords = Regex("compra|pago movil|tpv|tarjeta|card_payment")

    private fun kindOf(text: String): Kind = when {
        "bizum" in text -> Kind.BIZUM
        transferWords.containsMatchIn(text) -> Kind.TRANSFER
        cardWords.containsMatchIn(text) -> Kind.CARD
        else -> Kind.OTHER
    }

    private val longNumber = Regex("""\b(?:[A-Z]{2}\d{2}(?:\s?\d{4}){3,}(?:\s?\d{1,4})?|\d(?:[\s-]?\d){8,})\b""")
    private val purchase = Regex("""^(?:compra internet|compra|pago movil)(?: en)? (.+?)(?:\s*,.*)?$""", RegexOption.IGNORE_CASE)
    private val bizum = Regex("""^bizum (de|a favor de) (.+?)\s*concepto:?\s*(.*)$""", RegexOption.IGNORE_CASE)
    private val transfer = Regex("""^transferencia(?: inmediata)? (?:de|a favor de|a) (.+?)\s*(?:,?\s*concepto:?\s*(.*))?$""", RegexOption.IGNORE_CASE)
    private val debit = Regex("""^recibo (.+?)\s*(?:,?\s*(?:n[ºo°]? ?recibo|concepto:?|ref\.?|mandato).*)?$""", RegexOption.IGNORE_CASE)

    private val blanks = Regex("""\s+""")

    /** What is left at the end of some shops is the number of their terminal. */
    private val terminal = Regex("""\s+\d{6,}$""")

    /** Leaves the name of the shop or person. Card and account numbers are removed first, whatever the layout. */
    private fun clean(raw: String, kind: Kind, received: Boolean): String {
        val text = raw.replace(longNumber, " ").substringBefore('\\').replace(blanks, " ").trim().trim(',', ' ')
        fun reason(value: String) = value.trim(' ', '.', ',').let { if (it.isEmpty()) "" else " - $it" }
        val named = when (kind) {
            Kind.BIZUM -> bizum.find(text)?.let { "Bizum ${if (received) "de" else "a"} ${it.groupValues[2].trim(' ', ',')}${reason(it.groupValues[3])}" }
            Kind.TRANSFER -> transfer.find(text)?.let { it.groupValues[1].trim(' ', ',') + reason(it.groupValues[2]) }
            Kind.CARD -> purchase.find(text)?.groupValues?.get(1)
            Kind.OTHER -> debit.find(text)?.groupValues?.get(1)
        }
        return (named ?: text).replace(terminal, "").trim(' ', ',').take(120)
    }

    private val isoDate = Regex("""^(\d{4})-(\d{2})-(\d{2})""")
    private val numericDate = Regex("""^(\d{1,2})[/.-](\d{1,2})[/.-](\d{2,4})""")
    private val writtenDate = Regex("""^(\d{1,2}) (\p{L}{3})\p{L}*\.? (\d{4})""")

    private fun dateOf(text: String): LocalDate? = runCatching {
        isoDate.find(text)?.let { (y, m, d) -> return LocalDate.of(y.toInt(), m.toInt(), d.toInt()) }
        numericDate.find(text)?.let { (d, m, y) -> return LocalDate.of(y.toInt().let { if (it < 100) 2000 + it else it }, m.toInt(), d.toInt()) }
        writtenDate.find(text)?.let { (d, m, y) -> LocalDate.of(y.toInt(), months.indexOf(m.folded()) + 1, d.toInt()) }
    }.getOrNull()

    private operator fun MatchResult.component1() = groupValues[1]
    private operator fun MatchResult.component2() = groupValues[2]
    private operator fun MatchResult.component3() = groupValues[3]

    /** Accepts both decimal separators and a sign on either side. */
    private fun minorOf(text: String): Long? {
        val digits = text.filter { it.isDigit() || it == '.' || it == ',' }
        if (digits.none(Char::isDigit)) return null
        val separator = digits.indexOfLast { it == '.' || it == ',' }
        val decimal = separator >= 0 && digits.length - separator - 1 in 1..2
        val whole = (if (decimal) digits.take(separator) else digits).filter(Char::isDigit).ifEmpty { "0" }
        val value = runCatching { BigDecimal("$whole.${if (decimal) digits.substring(separator + 1) else "0"}").movePointRight(2).longValueExact() }.getOrNull() ?: return null
        return if (text.any { it == '-' || it == '−' }) -value else value
    }
}
