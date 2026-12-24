package io.github.danix29.piggybank.core

private val legalSuffix = Regex("""\bs\.?\s?(?:l\.?\s?u|l|a\.?\s?u|a|coop)\b\.?""")
private val numbered = Regex("""\S*\d\S*""")
private val notLetter = Regex("""[^\p{L}]+""")

/** Stable key for a shop: no accents, store numbers, punctuation or legal suffix. */
fun merchantKey(concept: String): String = recentKeys.get()!!.getOrPut(concept) {
    concept.folded().replace(legalSuffix, " ").replace(numbered, " ").replace(notLetter, " ").trim()
}

/**
 * The same text is keyed many times in a row: a new notice against each recent movement, a list grouped by shop, then again by another screen.
 * The last few hundred are remembered for each thread (the order of use decides what goes), so three regular expressions are not repeated.
 */
private const val REMEMBERED = 512
private val recentKeys = ThreadLocal.withInitial {
    object : LinkedHashMap<String, String>(256, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, String>) = size > REMEMBERED
    }
}

/** Two shop names the user confirmed as being the same one. */
@ConsistentCopyVisibility
data class Alias private constructor(val first: String, val second: String) {
    companion object {
        fun of(a: String, b: String): Alias = ofKeys(merchantKey(a), merchantKey(b))

        /** For whoever already has the keys: they are not worked out again. */
        fun ofKeys(a: String, b: String): Alias = if (a <= b) Alias(a, b) else Alias(b, a)
    }
}

fun isSameShop(a: String, b: String): Boolean = likeness(a, b) == Likeness.SAME

internal enum class Likeness { SAME, UNKNOWN, DIFFERENT }

internal fun likeness(a: String, b: String, aliases: Set<Alias> = emptySet()): Likeness {
    val left = merchantKey(a)
    val right = merchantKey(b)
    if (left.isEmpty() || right.isEmpty()) return Likeness.UNKNOWN
    if (left == right || Alias.ofKeys(left, right) in aliases) return Likeness.SAME
    val compactLeft = left.replace(" ", "")
    val compactRight = right.replace(" ", "")
    val shorter = minOf(compactLeft.length, compactRight.length)
    if (shorter >= 4 && (compactLeft in compactRight || compactRight in compactLeft)) return Likeness.SAME
    val leftWords = left.split(' ').filter { it.length >= 3 }.toSet()
    val rightWords = right.split(' ').filter { it.length >= 3 }.toSet()
    val needed = minOf(leftWords.size, rightWords.size)
    val shared = leftWords.intersect(rightWords).size
    return if (needed > 0 && shared * 2 > needed) Likeness.SAME else Likeness.DIFFERENT
}
