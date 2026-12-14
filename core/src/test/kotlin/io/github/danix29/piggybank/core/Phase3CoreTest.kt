package io.github.danix29.piggybank.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

class Phase3CoreTest {
    private val today = LocalDate.of(2026, 12, 14)
    private fun rec(id: Long, minor: Long, due: LocalDate = today, frequency: Frequency = Frequency.MONTHLY, income: Boolean = false, end: LocalDate? = null, paused: Boolean = false, account: String = "b100") =
        Recurring(id, "Pago $id", minor, account, frequency, due.dayOfMonth, due, income, end, paused)

    // ---- rules
    @Test fun `a rule written by hand comes before everything else`() {
        val rules = listOf(AdvancedRule(1, merchantKey = "mercadona", minMinor = 10_000, category = Category.GIFTS))
        val categorizer = Categorizer(mapOf("mercadona" to Category.CLOTHES), rules)
        assertEquals(Category.GIFTS, categorizer.categorize("MERCADONA 12", Kind.CARD, -12_000, "b100"))
        assertEquals("a small purchase is not matched", Category.CLOTHES, categorizer.categorize("MERCADONA 12", Kind.CARD, -2_000, "b100"))
        assertEquals("an unknown amount cannot satisfy a condition about it", Category.CLOTHES, categorizer.categorize("MERCADONA 12", Kind.CARD))
    }

    @Test fun `the most specific rule wins and ties go to the oldest`() {
        val rules = listOf(
            AdvancedRule(1, merchantKey = "tienda sol", category = Category.GIFTS), AdvancedRule(2, merchantKey = "tienda sol", accountId = "santander", category = Category.HOBBIES),
            AdvancedRule(3, accountId = "cash", maxMinor = 500, category = Category.FOOD), AdvancedRule(4, accountId = "cash", maxMinor = 500, category = Category.GAMING),
        )
        val categorizer = Categorizer(emptyMap(), rules)
        assertEquals(Category.HOBBIES, categorizer.categorize("TIENDA SOL", Kind.CARD, -900, "santander"))
        assertEquals(Category.GIFTS, categorizer.categorize("TIENDA SOL", Kind.CARD, -900, "b100"))
        assertEquals(Category.FOOD, categorizer.categorize("Kiosco", Kind.CARD, -300, "cash"))
        assertEquals("an empty rule matches nothing", Category.OTHER, Categorizer(emptyMap(), listOf(AdvancedRule(9, category = Category.GIFTS))).categorize("Kiosco", Kind.CARD, -300, "cash"))
    }

    @Test fun `an account falls back to its category only when nothing else knows`() {
        val categorizer = Categorizer(emptyMap(), accountDefaults = mapOf("cash" to Category.FOOD))
        assertEquals(Category.FOOD, categorizer.categorize("Kiosco", Kind.CARD, -300, "cash"))
        assertEquals(Category.GROCERIES, categorizer.categorize("MERCADONA", Kind.CARD, -300, "cash"))
        assertEquals(Category.OTHER, categorizer.categorize("Kiosco", Kind.CARD, -300, "b100"))
        assertEquals(Category.TRANSFER, categorizer.categorize("Ana", Kind.TRANSFER, 300, "cash"))
    }

    @Test fun `the category says why it was chosen and which own category it is`() {
        val categorizer = Categorizer(
            mapOf("panaderia sol" to Category.FOOD), listOf(AdvancedRule(7, accountId = "cash", category = Category.GIFTS, customId = 3)),
            customRules = mapOf("panaderia sol" to 5L), accountDefaults = mapOf("b100" to Category.HEALTH),
        )
        assertEquals(Chosen(Category.GIFTS, 3, WhyKind.ADVANCED), categorizer.choose("lo que sea", Kind.CARD, -100, "cash"))
        assertEquals(Chosen(Category.FOOD, 5, WhyKind.LEARNED, "panaderia sol"), categorizer.choose("PANADERIA SOL 4", Kind.CARD, -100, "b100"))
        assertEquals(Chosen(Category.GROCERIES, null, WhyKind.KEYWORD, "mercadona"), categorizer.choose("MERCADONA", Kind.CARD, -100, "b100"))
        assertEquals(WhyKind.ACCOUNT, categorizer.choose("Kiosco", Kind.CARD, -100, "b100").why)
        assertEquals(WhyKind.DEFAULT, categorizer.choose("Kiosco", Kind.CARD, -100, "santander").why)
        assertEquals(Chosen(Category.BIZUM, null, WhyKind.DEFAULT), categorizer.choose("Bizum de Ana", Kind.BIZUM))
    }

    // ---- recurring
    @Test fun `new frequencies fall where they should`() {
        val d = LocalDate.of(2026, 1, 31)
        assertEquals(LocalDate.of(2026, 2, 14), nextDate(d, Frequency.BIWEEKLY, 31))
        assertEquals(LocalDate.of(2026, 3, 31), nextDate(d, Frequency.BIMONTHLY, 31))
        assertEquals(LocalDate.of(2026, 7, 31), nextDate(d, Frequency.HALF_YEARLY, 31))
        assertEquals(listOf(52, 26, 12, 6, 4, 2, 1), Frequency.entries.map { it.perYear })
        val gaps = Frequency.entries.map { it.gap }
        assertTrue("their gaps never overlap, or a charge would be read as two things", gaps.zipWithNext().all { (a, b) -> a.last < b.first })
    }

    @Test fun `a suggestion finds the new frequencies`() {
        fun history(vararg days: Long) = days.map { HistoryCharge("GIMNASIO", -3_000, "b100", today.minusDays(it)) }
        assertEquals(Frequency.HALF_YEARLY, suggest(history(364, 182, 0), emptyList(), today).single().frequency)
        assertEquals(Frequency.BIWEEKLY, suggest(history(28, 14, 0), emptyList(), today).single().frequency)
        assertEquals(Frequency.BIMONTHLY, suggest(history(122, 61, 0), emptyList(), today).single().frequency)
    }

    @Test fun `incomes are matched on the right side and never fall short`() {
        val salary = rec(1, 150_000, income = true)
        assertTrue(matchesCharge(salary, "Pago 1", 148_000, "b100", today))
        assertFalse(matchesCharge(salary, "Pago 1", -148_000, "b100", today))
        assertFalse(matchesCharge(rec(1, 150_000), "Pago 1", 150_000, "b100", today))
        assertTrue(shortfalls(mapOf("b100" to 100), listOf(salary), today, 5).isEmpty())
    }

    @Test fun `a paused or finished payment does not ask for money`() {
        val balances = mapOf("b100" to 100L)
        assertEquals(1, shortfalls(balances, listOf(rec(1, 5_000, today.plusDays(1))), today, 5).size)
        assertTrue(shortfalls(balances, listOf(rec(1, 5_000, today.plusDays(1), paused = true)), today, 5).isEmpty())
        assertTrue(shortfalls(balances, listOf(rec(1, 5_000, today.plusDays(1), end = today)), today, 5).isEmpty())
        assertFalse(matchesCharge(rec(1, 5_000, paused = true), "Pago 1", -5_000, "b100", today))
        assertEquals(listOf(today.plusDays(1)), rec(1, 5_000, today.plusDays(1), end = today.plusDays(10)).dates(today.plusMonths(3)))
    }

    @Test fun `the next thirty days in order, and the balance day by day`() {
        val rent = rec(1, 60_000, today.plusDays(2)); val pay = rec(2, 150_000, today.plusDays(5), income = true)
        val weekly = rec(3, 1_000, today.plusDays(1), Frequency.WEEKLY); val paused = rec(4, 9_999, today.plusDays(3), paused = true)
        val dues = upcomingDues(listOf(rent, pay, weekly, paused), today, 30)
        assertEquals(dues.map { it.date }.sorted(), dues.map { it.date })
        assertEquals(setOf(1L, 2L, 3L), dues.map { it.payment.id }.toSet())
        assertEquals(5, dues.count { it.payment.id == 3L })
        val line = balanceForecast(10_000, listOf(rent, pay, weekly, paused), today, 7)
        assertEquals(listOf(10_000L, 9_000L, -51_000L, -51_000L, -51_000L, 99_000L, 99_000L, 99_000L), line)
                assertEquals(10_000L, balanceForecast(10_000, emptyList(), today, 3).distinct().single())
    }

    @Test fun `what a subscription costs in a year, and a price that rose`() {
        assertEquals(11_988L, yearlyCost(rec(1, 999)))
        assertEquals(2_000L, yearlyCost(rec(1, 1_000, frequency = Frequency.HALF_YEARLY)))
        assertTrue(priceRose(1_000, 1_100)); assertFalse(priceRose(1_000, 1_050)); assertFalse(priceRose(1_000, 900)); assertFalse(priceRose(1_000, null)); assertFalse(priceRose(0, 500))
    }

    // ---- budgets
    @Test fun `the warning level moves with the threshold`() {
        assertEquals(BudgetLevel.OK, budgetLevel(6_900, 10_000, 70))
        assertEquals(BudgetLevel.WARNING, budgetLevel(7_000, 10_000, 70))
        assertEquals(BudgetLevel.OK, budgetLevel(8_900, 10_000, 90))
        assertEquals(BudgetLevel.WARNING, budgetLevel(9_000, 10_000, 90))
        assertEquals("nonsense thresholds are kept sane", BudgetLevel.WARNING, budgetLevel(5_000, 10_000, 1))
        assertEquals(BudgetLevel.EXCEEDED, budgetLevel(10_000, 10_000, 70))
    }

    @Test fun `rollover adds what was left, never more than a month`() {
        assertEquals(10_000L, effectiveLimit(10_000, 3_000, rollover = false))
        assertEquals(17_000L, effectiveLimit(10_000, 3_000, rollover = true))
        assertEquals("overspending takes nothing away", 10_000L, effectiveLimit(10_000, 14_000, rollover = true))
        assertEquals("a month with no spending doubles it at most", 20_000L, effectiveLimit(10_000, 0, rollover = true))
        assertEquals(0L, effectiveLimit(0, 0, rollover = true))
    }

    @Test fun `what is left to spend each day`() {
        assertEquals(1_818L, dailyAllowance(30_000, 10_000, LocalDate.of(2026, 12, 21)))
        assertEquals("the last day has the whole rest", 5_000L, dailyAllowance(30_000, 25_000, LocalDate.of(2026, 12, 31)))
        assertTrue(dailyAllowance(30_000, 45_000, LocalDate.of(2026, 12, 14))!! < 0)
        assertNull(dailyAllowance(0, 100, today))
    }

    @Test fun `limits are proposed from what was really spent`() {
        val months = listOf(
            mapOf(Category.GROCERIES to 30_000L, Category.FOOD to 10_000L, Category.TRAVEL to 90_000L),
            mapOf(Category.GROCERIES to 40_000L, Category.FOOD to 0L, Category.SAVINGS to 5_000L),
            mapOf(Category.GROCERIES to 35_000L, Category.FOOD to 12_000L),
        )
        val proposed = proposeLimits(months)
        assertEquals(38_500L, proposed[Category.GROCERIES])
        assertEquals(12_500L, proposed[Category.FOOD])
        assertNull("one month is not a habit", proposed[Category.TRAVEL])
        assertNull("internal money is not a budget", proposed[Category.SAVINGS])
        assertTrue(proposed.values.all { it % 500 == 0L })
        assertTrue(proposeLimits(emptyList()).isEmpty())
    }
}
