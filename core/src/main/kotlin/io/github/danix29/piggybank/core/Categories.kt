package io.github.danix29.piggybank.core

import java.time.LocalDate
import java.time.YearMonth

/** Labels travel to the workbook, where the desktop tool maps them to the ones used there. */
enum class Category(val label: String, val icon: String, val internal: Boolean = false) {
    GROCERIES("Supermercado", "🛒"),
    FOOD("Comida/Ocio", "🍔"),
    TRANSPORT("Transporte/Parking", "🚗"),
    ONLINE("Compras online", "🛍️"),
    SUBSCRIPTIONS("Suscripciones", "💳"),
    GAMING("Gaming", "🎮"),
    UNIVERSITY("Universidad", "🎓"),
    TRAVEL("Viajes", "🧳"),
    CLOTHES("Ropa", "👕"),
    HEALTH("Salud y cuidado", "💊"),
    GIFTS("Regalos", "🎁"),
    HOBBIES("Aficiones", "🃏"),
    SALARY("Nómina", "💼"),
    SALES("Ventas", "🏷️"),
    BIZUM("Bizum", "🔄"),
    TRANSFER("Transferencias (otros)", "💸"),
    SAVINGS("Ahorro (traspaso interno)", "🏦", internal = true),
    INVESTMENT("Inversión", "📈", internal = true),
    OTHER("Otros", "📦"),
}

private val emptyReason = Regex("""^(?:sin concepto|bizum (?:de|a) .*|\W*)$""")

/** What the sender wrote: "Bizum de Ana - cena" is "cena". Empty when it says nothing. */
private fun bizumReason(concept: String): String =
    concept.substringAfter(" - ", "").trim().takeUnless { emptyReason.matches(it.folded()) }.orEmpty()

/** Key under which a correction is remembered; empty when there is nothing to learn from. */
fun ruleKey(concept: String, kind: Kind): String {
    if (kind != Kind.BIZUM) return merchantKey(concept)
    val reason = merchantKey(bizumReason(concept))
    return if (reason.isEmpty()) "" else "bizum: $reason"
}

private const val MIN_NAME = 4

/**
 * Statements and notices cut the same shop at different points, so one name may be the beginning of the other.
 * Whole words only.
 */
fun ruleCovers(rule: String, key: String): Boolean = rule == key ||
    (minOf(rule.length, key.length) >= MIN_NAME && ("$rule ".startsWith("$key ") || "$key ".startsWith("$rule ")))

/** The rule in charge of a shop when several cover it: its own one or else the most precise. */
fun ruleInCharge(rules: Collection<String>, key: String): String? =
    if (key in rules) key else rules.filter { ruleCovers(it, key) }.maxByOrNull { it.length }

/** A rule written by hand. Every condition that is set has to hold; the more of them, the earlier it is tried. */
data class AdvancedRule(
    val id: Long,
    val merchantKey: String? = null,
    val accountId: String? = null,
    /** Absolute amounts, in cents. */
    val minMinor: Long? = null,
    val maxMinor: Long? = null,
    val category: Category,
    val customId: Long? = null,
) {
    val specificity: Int get() = listOfNotNull(merchantKey, accountId, minMinor, maxMinor).size

    /** A condition about the amount or the account cannot hold when that is not known. */
    fun matches(concept: String, kind: Kind, amountMinor: Long?, account: String?): Boolean {
        if (specificity == 0) return false
        if (merchantKey != null) {
            val key = ruleKey(concept, kind)
            if (key.isEmpty() || !ruleCovers(merchantKey, key)) return false
        }
        if (accountId != null && accountId != account) return false
        if (minMinor != null && (amountMinor == null || kotlin.math.abs(amountMinor) < minMinor)) return false
        if (maxMinor != null && (amountMinor == null || kotlin.math.abs(amountMinor) > maxMinor)) return false
        return true
    }
}

enum class WhyKind { ADVANCED, LEARNED, KEYWORD, ACCOUNT, DEFAULT }

/** The category chosen, which of the user's own categories it is when it is one, and why. [detail] is the rule or the word. */
data class Chosen(val category: Category, val customId: Long?, val why: WhyKind, val detail: String = "")

class Categorizer(
    private val rules: Map<String, Category>,
    private val advanced: List<AdvancedRule> = emptyList(),
    /** What an account falls back to when nothing else says what a payment is. */
    private val accountDefaults: Map<String, Category> = emptyMap(),
    /** The user's own category learned for a shop. */
    private val customRules: Map<String, Long> = emptyMap(),
) {
    private val ordered = advanced.sortedWith(compareByDescending<AdvancedRule> { it.specificity }.thenBy { it.id })

    fun categorize(concept: String, kind: Kind, amountMinor: Long? = null, accountId: String? = null): Category =
        choose(concept, kind, amountMinor, accountId).category

    /** Order: rule written by hand, learned rule, internal movement, transfer, keyword, account default, other. A Bizum is read by its description. */
    fun choose(concept: String, kind: Kind, amountMinor: Long? = null, accountId: String? = null): Chosen {
        ordered.firstOrNull { it.matches(concept, kind, amountMinor, accountId) }?.let { return Chosen(it.category, it.customId, WhyKind.ADVANCED) }
        val key = ruleKey(concept, kind)
        if (kind == Kind.BIZUM && key.isEmpty()) return Chosen(Category.BIZUM, null, WhyKind.DEFAULT)
        learned(key)?.let { (known, category) -> return Chosen(category, customRules[known], WhyKind.LEARNED, known) }
        val text = (if (kind == Kind.BIZUM) bizumReason(concept) else concept).folded()
        val entry = patterns.entries.firstOrNull { (_, pattern) -> pattern.containsMatchIn(text) }
        val found = entry?.key
        val word = entry?.value?.find(text)?.value.orEmpty()
        val result = when {
            kind == Kind.BIZUM -> found?.takeUnless { it.internal } ?: Category.BIZUM
            found?.internal == true || found == Category.SALARY || found == Category.SALES -> found
            kind == Kind.TRANSFER -> Category.TRANSFER
            else -> found ?: Category.OTHER
        }
        val keyword = found != null && result == found
        if (!keyword && result == Category.OTHER) accountDefaults[accountId]?.let { return Chosen(it, null, WhyKind.ACCOUNT) }
        return Chosen(result, null, if (keyword) WhyKind.KEYWORD else WhyKind.DEFAULT, if (keyword) word else "")
    }

    /** Without a rule of its own, only when every one that covers it agrees. Gives the rule that decided as well. */
    private fun learned(key: String): Pair<String, Category>? {
        rules[key]?.let { return key to it }
        val covering = rules.entries.filter { (known, _) -> ruleCovers(known, key) }
        val only = covering.map { it.value }.distinct().singleOrNull() ?: return null
        return covering.maxBy { it.key.length }.key to only
    }

    private companion object {
        /** Internal categories go first so they win over the rest. */
        val patterns: Map<Category, Regex> = linkedMapOf(
            Category.SAVINGS to "move to save|off to save|health[_ ]saving",
            Category.INVESTMENT to "aportacion(?: periodica)?|plan de pensiones|fondo de inversion",
            Category.SALARY to "nomina|salario|sueldo",
            Category.SALES to "ventas?|stripe|payhip",
            Category.GIFTS to "regalos?|cumple|cumpleanos|floristeria|flor|flores|navidad|reyes",
            Category.TRAVEL to "hotel|hoteles|hostal|booking|airbnb|trip|vuelos?|avion|viajes?|ryanair|iberia|vueling|easyjet|edreams|rumbo|hostelworld|maletas?",
            Category.GROCERIES to "mercadona|carrefour|lidl|aldi|dia|alcampo|ahorramas|eroski|consum|hipercor|supermercados?|super",
            Category.TRANSPORT to "coche|gasolina|gasoil|diesel|norauto|taller|peaje|repsol|cepsa|moeve|galp|shell|bp|ballenoil|plenoil|petroprix|gasolinera|parking|aparcamiento|renfe|metro|emt|uber|cabify|bolt|taxi|autopista|itv",
            Category.SUBSCRIPTIONS to "spotify|netflix|hbo|disney|youtube|icloud|google one|openai|chatgpt|anthropic|claude|github|patreon",
            Category.GAMING to "server|servidor|minecraft|g2a|kinguin|instant gaming|steam|steamgames|playstation|nintendo|xbox|epic games|riot|blizzard",
            Category.ONLINE to "amazon|amzn|aliexpress|ebay|zalando|temu|pccomponentes|vinted|wallapop|paypal",
            Category.UNIVERSITY to "universidad|uah",
            Category.CLOTHES to "zara|bershka|stradivarius|primark|springfield|mango|ropa|zapatillas|h m|h&m|new yorker|jd|womensecret|shein|uniqlo",
            Category.HEALTH to "farmacia|barber|barberia|peluqueria|dentista|optica|fisio|clinica|gafas|lentillas",
            Category.HOBBIES to "cartas|cartitas|comics?|cardtrader|mundicomic|dnd",
            Category.FOOD to "cena|cenita|comida|desayuno|almuerzo|pizzas?|cervezas?|cerve|copas|barbacoa|bbq|paella|ramen|patatas|palomitas|helado|churros|bebidas?|taco|tacos|kebabs?|pasteleria|churreria|restaurante|cafeteria|cafe|bar|burger|mcdonalds?|kfc|telepizza|dominos|glovo|just eat|cines?|cinesa|pizzeria|kebab|cerveceria",
        ).mapValues { (_, words) -> Regex("""(?<![\p{L}\d])(?:$words)(?!\p{L})""") }
    }
}

/** One EUR movement as seen by totals. Expenses are negative. */
data class LedgerLine(
    val amountMinor: Long,
    val category: Category,
    val accountId: String?,
    val date: LocalDate,
    val internal: Boolean = false,
    val pending: Boolean = false,
    val refund: Boolean = false,
)

/** Income and expenses are positive magnitudes; refunds reduce expenses. */
data class MonthSummary(
    val income: Long,
    val expense: Long,
    val byCategory: Map<Category, Long>,
    val byAccount: Map<String, Long>,
    val incomeByCategory: Map<Category, Long>,
    val incomeByAccount: Map<String, Long>,
) {
    val net: Long get() = income - expense
}

fun summarize(lines: List<LedgerLine>, month: YearMonth): MonthSummary =
    summarize(lines) { it.date.year == month.year && it.date.monthValue == month.monthValue }

fun summarizeYear(lines: List<LedgerLine>, year: Int): MonthSummary = summarize(lines) { it.date.year == year }

/** One pass and no intermediate lists: this runs for each month shown and on every change of the data. */
private inline fun summarize(lines: List<LedgerLine>, inPeriod: (LedgerLine) -> Boolean): MonthSummary {
    var income = 0L
    var expense = 0L
    val byCategory = LinkedHashMap<Category, Long>()
    val byAccount = LinkedHashMap<String, Long>()
    val incomeByCategory = LinkedHashMap<Category, Long>()
    val incomeByAccount = LinkedHashMap<String, Long>()
    for (line in lines) {
        if (line.internal || line.pending || !inPeriod(line)) continue
        val amount = line.amountMinor
        if (amount < 0 || line.refund) {
            expense -= amount
            byCategory.merge(line.category, -amount, Long::plus)
            line.accountId?.let { byAccount.merge(it, -amount, Long::plus) }
        } else {
            income += amount
            incomeByCategory.merge(line.category, amount, Long::plus)
            line.accountId?.let { incomeByAccount.merge(it, amount, Long::plus) }
        }
    }
    return MonthSummary(income, expense, byCategory, byAccount, incomeByCategory, incomeByAccount)
}

enum class BudgetLevel { OK, WARNING, EXCEEDED }

fun budgetLevel(spentMinor: Long, limitMinor: Long, warnPercent: Int = 80): BudgetLevel = when {
    limitMinor <= 0 -> BudgetLevel.OK
    spentMinor >= limitMinor -> BudgetLevel.EXCEEDED
    spentMinor * 100 >= limitMinor * warnPercent.coerceIn(50, 99) -> BudgetLevel.WARNING
    else -> BudgetLevel.OK
}
