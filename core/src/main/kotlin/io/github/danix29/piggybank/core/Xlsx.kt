package io.github.danix29.piggybank.core

import java.io.ByteArrayInputStream
import java.time.LocalDate
import java.util.zip.ZipInputStream

/**
 * Light reader for the first sheet of an .xlsx file: it is only a zip with XML inside, so no library is needed.
 * Gives the table as CSV for [StatementParser.fromCsv]. Limits keep a hostile file from filling the memory.
 */
object Xlsx {
    private const val MAX_ENTRY = 12L * 1024 * 1024
    private const val MAX_TOTAL = 16L * 1024 * 1024
    private const val MAX_CELLS = 200_000
    /** A statement has a handful of columns. Anything past this is dropped, so a cell called XFD1 cannot widen every row. */
    private const val MAX_COLUMNS = 64
    private const val SHARED = "xl/sharedStrings.xml"
    private const val FIRST_SHEET = "xl/worksheets/sheet1.xml"
    private val cell = Regex("""<c\b([^>]*?)(?:/>|>(.*?)</c>)""", RegexOption.DOT_MATCHES_ALL)
    private val row = Regex("""<row\b[^>]*>(.*?)</row>""", RegexOption.DOT_MATCHES_ALL)
    private val attr = Regex("""(\w+)="([^"]*)"""")
    private val value = Regex("""<v>(.*?)</v>""", RegexOption.DOT_MATCHES_ALL)
    private val text = Regex("""<t\b[^>]*>(.*?)</t>""", RegexOption.DOT_MATCHES_ALL)
    private val sharedItem = Regex("""<si\b[^>]*>(.*?)</si>""", RegexOption.DOT_MATCHES_ALL)
    private val dateHeader = Regex("""fecha|date""")

    fun isXlsx(bytes: ByteArray) = bytes.size > 4 && bytes[0] == 'P'.code.toByte() && bytes[1] == 'K'.code.toByte()

    /** Null when the file is not a readable workbook. */
    fun toCsv(bytes: ByteArray): String? {
        val entries = runCatching { unzip(bytes) }.getOrNull() ?: return null
        val sheet = entries.sheet ?: return null
        val shared = entries.shared?.let { xml -> sharedItem.findAll(xml).map { item -> text.findAll(item.groupValues[1]).joinToString("") { unescape(it.groupValues[1]) } }.toList() }.orEmpty()
        var cells = 0
        val rows = mutableListOf<Map<Int, String>>()
        for (r in row.findAll(sheet)) {
            val line = mutableMapOf<Int, String>()
            for (c in cell.findAll(r.groupValues[1])) {
                if (++cells > MAX_CELLS) return null
                val attrs = attr.findAll(c.groupValues[1]).associate { it.groupValues[1] to it.groupValues[2] }
                val column = columnOf(attrs["r"] ?: continue)
                if (column !in 0 until MAX_COLUMNS) continue
                val body = c.groupValues[2]
                line[column] = when (attrs["t"]) {
                    "s" -> value.find(body)?.groupValues?.get(1)?.toIntOrNull()?.let(shared::getOrNull).orEmpty()
                    "inlineStr" -> text.findAll(body).joinToString("") { unescape(it.groupValues[1]) }
                    else -> value.find(body)?.groupValues?.get(1)?.let(::unescape).orEmpty()
                }
            }
            rows += line
        }
        if (rows.isEmpty()) return null
        val width = rows.maxOf { (it.keys.maxOrNull() ?: -1) + 1 }
        // Dates are numbers of days in the file; the header says which columns hold them.
        val headerRow = rows.take(30).firstOrNull { r -> r.values.count { dateHeader.containsMatchIn(it.folded()) } > 0 && r.size >= 3 }
        val dateColumns = headerRow?.filter { dateHeader.containsMatchIn(it.value.folded()) }?.keys.orEmpty()
        val headerIndex = rows.indexOf(headerRow)
        return rows.mapIndexed { index, r ->
            (0 until width).joinToString(";") { column ->
                val raw = r[column].orEmpty()
                val converted = if (headerRow != null && index > headerIndex && column in dateColumns) serialDate(raw) ?: raw else raw
                quote(converted)
            }
        }.joinToString("\n")
    }

    private fun serialDate(raw: String): String? = raw.toDoubleOrNull()?.takeIf { it in 36_526.0..80_000.0 }
        ?.let { LocalDate.of(1899, 12, 30).plusDays(it.toLong()).toString() }

    private fun quote(value: String) = if (value.any { it == ';' || it == '"' || it == '\n' }) "\"" + value.replace("\"", "\"\"") + "\"" else value

    /** -1 when the reference is not a column Excel could have (at most three letters). */
    private fun columnOf(reference: String): Int {
        val letters = reference.takeWhile { it in 'A'..'Z' || it in 'a'..'z' }.uppercase()
        if (letters.isEmpty() || letters.length > 3) return -1
        return letters.fold(0) { n, c -> n * 26 + (c - 'A' + 1) } - 1
    }

    private fun unescape(s: String) = s.replace("&lt;", "<").replace("&gt;", ">").replace("&quot;", "\"").replace("&apos;", "'").replace("&amp;", "&")

    private class Parts(val sheet: String?, val shared: String?)

    /** Reads only the shared strings and one sheet (sheet1, or else the first one met), within a total budget. */
    private fun unzip(bytes: ByteArray): Parts {
        var sheet: String? = null
        var sheetName: String? = null
        var shared: String? = null
        var budget = MAX_TOTAL
        ZipInputStream(ByteArrayInputStream(bytes)).use { zip ->
            while (true) {
                val entry = zip.nextEntry ?: break
                val name = entry.name
                val isSheet = name.startsWith("xl/worksheets/sheet") && name.endsWith(".xml")
                val wanted = name == SHARED || name == FIRST_SHEET || (isSheet && sheetName != FIRST_SHEET && sheet == null)
                if (!wanted) continue
                val out = java.io.ByteArrayOutputStream()
                val buffer = ByteArray(8192)
                var total = 0L
                while (true) {
                    val n = zip.read(buffer)
                    if (n < 0) break
                    total += n
                    budget -= n
                    require(total <= MAX_ENTRY && budget >= 0) { "too big" }
                    out.write(buffer, 0, n)
                }
                val body = out.toString(Charsets.UTF_8)
                if (name == SHARED) shared = body else { sheet = body; sheetName = name }
            }
        }
        return Parts(sheet, shared)
    }
}
