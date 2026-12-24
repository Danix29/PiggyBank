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
    Normalizer.normalize(this, Normalizer.Form.NFD).replace(marks, "").lowercase()
