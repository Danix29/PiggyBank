package io.github.danix29.piggybank.core

import java.text.Normalizer

private val marks = Regex("\\p{Mn}+")

/** The form of a text to compare in searches and sorts: no accents, no case. */
fun searchKey(text: String): String = text.folded()

/** What of an amount can be typed to find it: "12,34", "12.34" and "1234", without sign. */
fun amountSearchText(minor: Long): String {
    val abs = kotlin.math.abs(minor)
    val whole = abs / 100
    val cents = (abs % 100).toString().padStart(2, '0')
    return "$whole,$cents $whole.$cents $abs"
}

/** Lowercase text without accents, for keyword matching. */
internal fun String.folded(): String =
    if (all { it.code < 128 }) lowercase() else Normalizer.normalize(this, Normalizer.Form.NFD).replace(marks, "").lowercase()

/** Words of a search, folded once, so a list can be filtered without folding the query again for each item. */
fun searchWords(query: String): List<String> = query.folded().split(' ').filter { it.isNotBlank() }

/** True when every word is in the already folded [haystack] (see [searchKey]). */
fun containsAllWords(haystack: String, words: List<String>): Boolean = words.all { it in haystack }
