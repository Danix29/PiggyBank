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

class Categorizer(private val rules: Map<String, Category>) {
    /** Order: learned rule, internal movement, transfer, keyword, other. A Bizum is read by its description. */
    fun categorize(concept: String, kind: Kind): Category {
        val key = ruleKey(concept, kind)
        if (kind == Kind.BIZUM && key.isEmpty()) return Category.BIZUM
        learned(key)?.let { return it }
        val text = (if (kind == Kind.BIZUM) bizumReason(concept) else concept).folded()
        val found = patterns.entries.firstOrNull { (_, pattern) -> pattern.containsMatchIn(text) }?.key
        return when {
            kind == Kind.BIZUM -> found?.takeUnless { it.internal } ?: Category.BIZUM
            found?.internal == true || found == Category.SALARY || found == Category.SALES -> found
            kind == Kind.TRANSFER -> Category.TRANSFER
            else -> found ?: Category.OTHER
        }
    }

    /** Without a rule of its own, only when every one that covers it agrees. */
    private fun learned(key: String): Category? = rules[key] ?: rules.entries.filter { (known, _) -> ruleCovers(known, key) }
        .map { it.value }.distinct().singleOrNull()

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

fun summarize(lines: List<LedgerLine>, month: YearMonth): MonthSummary = summarize(lines.filter { YearMonth.from(it.date) == month })

fun summarizeYear(lines: List<LedgerLine>, year: Int): MonthSummary = summarize(lines.filter { it.date.year == year })

private fun summarize(lines: List<LedgerLine>): MonthSummary {
    val counted = lines.filter { !it.internal && !it.pending }
    val (spending, income) = counted.partition { it.amountMinor < 0 || it.refund }
    return MonthSummary(
        income = income.sumOf { it.amountMinor },
        expense = -spending.sumOf { it.amountMinor },
        byCategory = spending.groupBy { it.category }.mapValues { (_, l) -> -l.sumOf { it.amountMinor } },
        byAccount = spending.filter { it.accountId != null }.groupBy { it.accountId!! }
            .mapValues { (_, l) -> -l.sumOf { it.amountMinor } },
        incomeByCategory = income.groupBy { it.category }.mapValues { (_, l) -> l.sumOf { it.amountMinor } },
        incomeByAccount = income.filter { it.accountId != null }.groupBy { it.accountId!! }
            .mapValues { (_, l) -> l.sumOf { it.amountMinor } },
    )
}

enum class BudgetLevel { OK, WARNING, EXCEEDED }

fun budgetLevel(spentMinor: Long, limitMinor: Long): BudgetLevel = when {
    limitMinor <= 0 -> BudgetLevel.OK
    spentMinor >= limitMinor -> BudgetLevel.EXCEEDED
    spentMinor * 100 >= limitMinor * 80 -> BudgetLevel.WARNING
    else -> BudgetLevel.OK
}
