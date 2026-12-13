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
    BIZUM("Bizum", "🔄"),
    TRANSFER("Transferencias (otros)", "💸"),
    SAVINGS("Ahorro (traspaso interno)", "🏦", internal = true),
    INVESTMENT("Inversión", "📈", internal = true),
    OTHER("Otros", "📦"),
}

class Categorizer(private val rules: Map<String, Category>) {
    /** Order: Bizum, learned rule, internal movement, transfer, keyword, other. */
    fun categorize(concept: String, kind: Kind): Category {
        if (kind == Kind.BIZUM) return Category.BIZUM
        learned(merchantKey(concept))?.let { return it }
        val text = concept.folded()
        val found = patterns.entries.firstOrNull { (_, pattern) -> pattern.containsMatchIn(text) }?.key
        return when {
            found?.internal == true -> found
            kind == Kind.TRANSFER -> Category.TRANSFER
            else -> found ?: Category.OTHER
        }
    }

    /**
     * Statements and notices cut the same shop at different points, so one name may be the beginning of the other.
     * Whole words only, and only when every matching rule agrees.
     */
    private fun learned(key: String): Category? = rules[key] ?: rules.entries
        .filter { (known, _) -> minOf(known.length, key.length) >= MIN_NAME && ("$known ".startsWith("$key ") || "$key ".startsWith("$known ")) }
        .map { it.value }.distinct().singleOrNull()

    private companion object {
        const val MIN_NAME = 4

        /** Internal categories go first so they win over the rest. */
        val patterns: Map<Category, Regex> = linkedMapOf(
            Category.SAVINGS to "move to save|off to save|health[_ ]saving",
            Category.INVESTMENT to "aportacion(?: periodica)?|plan de pensiones|fondo de inversion",
            Category.GROCERIES to "mercadona|carrefour|lidl|aldi|dia|alcampo|ahorramas|eroski|consum|hipercor|supermercados?|super",
            Category.TRANSPORT to "repsol|cepsa|moeve|galp|shell|bp|ballenoil|plenoil|petroprix|gasolinera|parking|aparcamiento|renfe|metro|emt|uber|cabify|bolt|taxi|autopista|itv",
            Category.SUBSCRIPTIONS to "spotify|netflix|hbo|disney|youtube|icloud|google one|openai|chatgpt|anthropic|claude|github|patreon",
            Category.GAMING to "steam|steamgames|playstation|nintendo|xbox|epic games|riot|blizzard|instant gaming",
            Category.ONLINE to "amazon|amzn|aliexpress|ebay|zalando|shein|temu|pccomponentes|vinted|wallapop|paypal",
            Category.UNIVERSITY to "universidad|uah",
            Category.FOOD to "restaurante|cafeteria|cafe|bar|burger|mcdonalds?|kfc|telepizza|dominos|glovo|just eat|cines?|cinesa|pizzeria|kebab|cerveceria",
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

fun summarize(lines: List<LedgerLine>, month: YearMonth): MonthSummary {
    val counted = lines.filter { !it.internal && !it.pending && YearMonth.from(it.date) == month }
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
