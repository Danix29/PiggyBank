package io.github.danix29.piggybank.core

private val tagShape = Regex("""[\p{L}\p{N}_-]{1,24}""")

/** "#Japón 2027" becomes "japón-2027". Null when nothing usable is left. */
fun normalizeTag(raw: String): String? =
    raw.trim().trimStart('#').lowercase().replace(Regex("""[\s-]+"""), "-").trim('-').takeIf { tagShape.matches(it) }
