package io.github.danix29.piggybank.core

import java.math.BigDecimal

/**
 * What a search box can say beyond plain words: `"frase exacta"`, `-palabra` to leave out what contains it, and `>50` or `<20`
 * to keep only amounts of at least or at most that many euros. Words are already folded (no accents, no case).
 */
data class SearchQuery(
    val words: List<String> = emptyList(),
    val excluded: List<String> = emptyList(),
    val minMinor: Long? = null,
    val maxMinor: Long? = null,
) {
    val isEmpty: Boolean get() = words.isEmpty() && excluded.isEmpty() && minMinor == null && maxMinor == null

    /** True when the folded [haystack] has every word and none of the excluded ones. The amount limits are the caller's. */
    fun accepts(haystack: String): Boolean = words.all { it in haystack } && excluded.none { it in haystack }

    fun acceptsAmount(absMinor: Long): Boolean = (minMinor == null || absMinor >= minMinor) && (maxMinor == null || absMinor <= maxMinor)
}

private val limit = Regex("""([<>])=?\s*(\d+(?:[.,]\d{1,2})?)""")

fun parseSearch(text: String): SearchQuery {
    val words = mutableListOf<String>()
    val excluded = mutableListOf<String>()
    var min: Long? = null
    var max: Long? = null
    for (token in tokens(text)) {
        val (raw, quoted) = token
        val amount = if (quoted) null else limit.matchEntire(raw)
        when {
            amount != null -> {
                val minor = BigDecimal(amount.groupValues[2].replace(',', '.')).movePointRight(2).toLong()
                if (amount.groupValues[1] == ">") min = maxOf(min ?: 0, minor) else max = minOf(max ?: Long.MAX_VALUE, minor)
            }
            !quoted && raw.length > 1 && raw[0] == '-' && raw[1].isLetter() -> raw.substring(1).folded().takeIf { it.isNotBlank() }?.let(excluded::add)
            else -> raw.folded().trim().takeIf { it.isNotEmpty() }?.let(words::add)
        }
    }
    return SearchQuery(words, excluded, min, max)
}

/** Words split by spaces; what is between double quotes stays together. An unclosed quote runs to the end. */
private fun tokens(text: String): List<Pair<String, Boolean>> {
    val result = mutableListOf<Pair<String, Boolean>>()
    val current = StringBuilder()
    var quoted = false
    var wasQuoted = false
    fun flush() { if (current.isNotEmpty()) result += current.toString() to wasQuoted; current.clear(); wasQuoted = false }
    for (c in text) when {
        c == '"' -> { if (quoted) flush() else { flush(); wasQuoted = true }; quoted = !quoted }
        c.isWhitespace() && !quoted -> flush()
        else -> current.append(c)
    }
    flush()
    return result
}
