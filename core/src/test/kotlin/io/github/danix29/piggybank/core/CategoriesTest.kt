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

    private fun bizum(reason: String, categorizer: Categorizer = plain) = categorizer.categorize("Bizum de Ana - $reason", Kind.BIZUM)

    @Test fun `bizum uses its description`() {
        val expected = mapOf(
            "gasolina" to Category.TRANSPORT, "Coche" to Category.TRANSPORT, "cena" to Category.FOOD, "Pizzas" to Category.FOOD,
            "cerveza" to Category.FOOD, "cine" to Category.FOOD, "Hotel Tokyo" to Category.TRAVEL, "vuelos japon" to Category.TRAVEL,
            "regalo papa" to Category.GIFTS, "cumpleaños" to Category.GIFTS, "server" to Category.GAMING, "cartas" to Category.HOBBIES,
        )
        expected.forEach { (reason, category) -> assertEquals(reason, category, bizum(reason)) }
        assertEquals(Category.GIFTS, plain.categorize("INGRESO BIZUM - regalo", Kind.BIZUM))
    }

    @Test fun `bizum without a useful description stays as bizum`() {
        listOf("", ".", "Sin concepto", "Bizum de Ana", "jajaja").forEach { assertEquals(it, Category.BIZUM, bizum(it)) }
        assertEquals("the person is not the reason", Category.BIZUM, plain.categorize("Bizum de Coche Cena", Kind.BIZUM))
    }

    @Test fun `corrected description is remembered apart from shops`() {
        val key = ruleKey("Bizum de Ana - Rincón", Kind.BIZUM)
        val rules = Categorizer(mapOf(key to Category.FOOD))
        assertEquals(Category.FOOD, rules.categorize("Bizum a Luis - rincon", Kind.BIZUM))
        assertEquals(Category.OTHER, rules.categorize("RINCON", Kind.CARD))
        assertEquals("", ruleKey("Bizum de Ana", Kind.BIZUM))
        assertEquals("", ruleKey("PAGO BIZUM - .", Kind.BIZUM))
    }

    @Test fun `new categories recognize common shops`() {
        val expected = mapOf(
            "Hotel at Booking.com Amsterdam" to Category.TRAVEL, "RYANAIR" to Category.TRAVEL, "ZARA 123" to Category.CLOTHES,
            "FARMACIA SOL" to Category.HEALTH, "BARBER SHOP" to Category.HEALTH, "FLORISTERIA LUNA" to Category.GIFTS,
        )
        expected.forEach { (shop, category) -> assertEquals(shop, category, plain.categorize(shop, Kind.CARD)) }
    }

    @Test fun `transfers use their kind`() {
        assertEquals(Category.TRANSFER, plain.categorize("EMPRESA", Kind.TRANSFER))
    }

    @Test fun `salary is told apart from other transfers`() {
        assertEquals(Category.SALARY, plain.categorize("Nómina diciembre", Kind.TRANSFER))
        assertEquals(Category.SALARY, learned("COLEGIO EJEMPLO MADRID, S.L" to Category.SALARY).categorize("COLEGIO EJEMPLO", Kind.TRANSFER))
    }

    @Test fun `sales are told apart from other income`() {
        assertEquals(Category.SALES, plain.categorize("Stripe Technology Europe Ltd", Kind.TRANSFER))
        assertEquals(Category.SALES, bizum("venta bici"))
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

    @Test fun `the most precise rule is in charge`() {
        val rules = listOf("tienda sol", "tienda sol premium")
        assertEquals("tienda sol premium", ruleInCharge(rules, "tienda sol premium madrid"))
        assertEquals("tienda sol", ruleInCharge(rules, "tienda sol"))
        assertEquals(null, ruleInCharge(rules, "tienda solar"))
    }
}
