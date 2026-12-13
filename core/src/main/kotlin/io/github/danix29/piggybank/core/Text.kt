package io.github.danix29.piggybank.core

import java.text.Normalizer

private val marks = Regex("\\p{Mn}+")

/** Lowercase text without accents, for keyword matching. */
internal fun String.folded(): String =
    Normalizer.normalize(this, Normalizer.Form.NFD).replace(marks, "").lowercase()
