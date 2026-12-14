package io.github.danix29.piggybank.core

import java.io.ByteArrayInputStream
import java.time.LocalDate
import java.util.zip.ZipInputStream

/**
 * Light reader for the first sheet of an .xlsx file: it is only a zip with XML inside, so no library is needed.
 * Gives the table as CSV for [StatementParser.fromCsv]. Limits keep a hostile file from filling the memory.
 */
object Xlsx {
    private const val MAX_ENTRY = 8L * 1024 * 1024
    private const val MAX_CELLS = 200_000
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
        val sheet = entries["xl/worksheets/sheet1.xml"] ?: entries.entries.firstOrNull { it.key.startsWith("xl/worksheets/sheet") }?.value ?: return null
        val shared = entries["xl/sharedStrings.xml"]?.let { xml -> sharedItem.findAll(xml).map { item -> text.findAll(item.groupValues[1]).joinToString("") { unescape(it.groupValues[1]) } }.toList() }.orEmpty()
        var cells = 0
        val rows = mutableListOf<Map<Int, String>>()
        for (r in row.findAll(sheet)) {
            val line = mutableMapOf<Int, String>()
            for (c in cell.findAll(r.groupValues[1])) {
                if (++cells > MAX_CELLS) return null
                val attrs = attr.findAll(c.groupValues[1]).associate { it.groupValues[1] to it.groupValues[2] }
                val column = columnOf(attrs["r"] ?: continue)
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

    private fun columnOf(reference: String): Int = reference.takeWhile { it.isLetter() }.uppercase().fold(0) { n, c -> n * 26 + (c - 'A' + 1) } - 1

    private fun unescape(s: String) = s.replace("&lt;", "<").replace("&gt;", ">").replace("&quot;", "\"").replace("&apos;", "'").replace("&amp;", "&")

    private fun unzip(bytes: ByteArray): Map<String, String> {
        val result = mutableMapOf<String, String>()
        ZipInputStream(ByteArrayInputStream(bytes)).use { zip ->
            while (true) {
                val entry = zip.nextEntry ?: break
                if (!entry.name.startsWith("xl/") || !entry.name.endsWith(".xml")) continue
                val out = java.io.ByteArrayOutputStream()
                val buffer = ByteArray(8192)
                var total = 0L
                while (true) {
                    val n = zip.read(buffer)
                    if (n < 0) break
                    total += n
                    require(total <= MAX_ENTRY) { "too big" }
                    out.write(buffer, 0, n)
                }
                result[entry.name] = out.toString(Charsets.UTF_8)
            }
        }
        return result
    }
}
