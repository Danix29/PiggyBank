package io.github.danix29.piggybank.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test
import java.time.LocalDate
import java.time.YearMonth

class CategoriesTest {
    private val plain = Categorizer(emptyMap())
    private val day = LocalDate.of(2026, 12, 10)
    private val month = YearMonth.of(2026, 12)

    @Test fun `shop key ignores numbers accents and legal suffixes`() =
        assertEquals(merchantKey("Panadería Sol, S.L. 0012"), merchantKey("PANADERIA SOL"))

    @Test fun `different shops have different keys`() =
        assertNotEquals(merchantKey("PANADERIA SOL"), merchantKey("PANADERIA LUNA"))

    @Test fun `keyword decides when nothing was learned`() =
        assertEquals(Category.GROCERIES, plain.categorize("MERCADONA 123", Kind.CARD))

    @Test fun `keyword only matches whole words`() =
        assertEquals(Category.OTHER, plain.categorize("DIADEMAS SUR", Kind.CARD))

    @Test fun `learned rule beats keyword`() {
        val learned = Categorizer(mapOf(merchantKey("MERCADONA") to Category.ONLINE))
        assertEquals(Category.ONLINE, learned.categorize("Mercadona 99", Kind.CARD))
    }

    private fun learned(vararg rules: Pair<String, Category>) =
        Categorizer(rules.associate { (shop, category) -> merchantKey(shop) to category })

    @Test fun `shorter or longer name of a learned shop is recognized`() {
        val pension = learned("FONDO EJEMPLO S.A. CIF A-12345678" to Category.INVESTMENT)
        assertEquals(Category.INVESTMENT, pension.categorize("Fondo Ejemplo, S.A.", Kind.OTHER))
        assertEquals(Category.INVESTMENT, pension.categorize("FONDO EJEMPLO CIF MADRID", Kind.TRANSFER))
    }

    @Test fun `similar beginnings are not enough`() {
        val rules = learned("FONDO EJEMPLO" to Category.INVESTMENT, "BAR" to Category.FOOD)
        assertEquals(Category.OTHER, rules.categorize("FONDO NORTE", Kind.CARD))
        assertEquals(Category.OTHER, rules.categorize("FONDOEJEMPLAR", Kind.CARD))
        assertEquals(Category.OTHER, learned("SOL" to Category.GAMING).categorize("SOL Y MAR", Kind.CARD))
    }

    @Test fun `contradictory learned names decide nothing`() {
        val rules = learned("TIENDA NORTE UNO" to Category.ONLINE, "TIENDA NORTE DOS" to Category.GAMING)
        assertEquals(Category.OTHER, rules.categorize("TIENDA NORTE", Kind.CARD))
    }

    @Test fun `bizum and transfers use their kind`() {
        assertEquals(Category.BIZUM, plain.categorize("Bizum de A - mercadona", Kind.BIZUM))
        assertEquals(Category.TRANSFER, plain.categorize("EMPRESA", Kind.TRANSFER))
    }

    @Test fun `unknown shop is other`() = assertEquals(Category.OTHER, plain.categorize("XYZ", Kind.CARD))

    @Test fun `savings and investment are internal`() =
        assertEquals(setOf(Category.SAVINGS, Category.INVESTMENT), Category.entries.filter { it.internal }.toSet())

    private fun line(
        minor: Long, category: Category = Category.GROCERIES, internal: Boolean = false,
        pending: Boolean = false, refund: Boolean = false, date: LocalDate = day,
    ) = LedgerLine(minor, category, "b100", date, internal, pending, refund)

    @Test fun `summary leaves out internal pending and other months`() {
        val s = summarize(
            listOf(
                line(-1000), line(5000, Category.TRANSFER), line(-700, internal = true),
                line(-800, pending = true), line(-900, date = day.minusMonths(1)),
            ),
            month,
        )
        assertEquals(5000, s.income)
        assertEquals(1000, s.expense)
        assertEquals(4000, s.net)
        assertEquals(mapOf(Category.GROCERIES to 1000L), s.byCategory)
        assertEquals(mapOf("b100" to 1000L), s.byAccount)
    }

    @Test fun `refund reduces spending instead of adding income`() {
        val s = summarize(listOf(line(-1000), line(400, refund = true)), month)
        assertEquals(0, s.income)
        assertEquals(600, s.expense)
        assertEquals(600L, s.byCategory[Category.GROCERIES])
    }

    @Test fun `budget thresholds`() {
        assertEquals(BudgetLevel.OK, budgetLevel(7_999, 10_000))
        assertEquals(BudgetLevel.WARNING, budgetLevel(8_000, 10_000))
        assertEquals(BudgetLevel.WARNING, budgetLevel(9_999, 10_000))
        assertEquals(BudgetLevel.EXCEEDED, budgetLevel(10_000, 10_000))
        assertEquals(BudgetLevel.OK, budgetLevel(500, 0))
    }

    @Test fun `labels are unique because they identify the category outside the app`() =
        assertEquals(Category.entries.size, Category.entries.map { it.label }.toSet().size)
}
