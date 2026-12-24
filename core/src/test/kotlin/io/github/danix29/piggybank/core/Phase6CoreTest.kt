package io.github.danix29.piggybank.core

import java.time.DayOfWeek
import java.time.LocalDate
import java.time.YearMonth
import org.junit.Test
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue

class Phase6CoreTest {
    private var next = 1L
    private fun spend(date: String, euros: Long, category: Category = Category.FOOD, name: String = "Tienda", fixed: Boolean = false, tags: Set<String> = emptySet(), sub: String? = null) =
        Spend(next++, LocalDate.parse(date), euros * 100, category, name, merchantKey(name), fixed = fixed, tags = tags, subcategory = sub)

    @Test fun `compares categories of two periods with the biggest change first`() {
        val a = listOf(spend("2026-01-05", 100, Category.FOOD), spend("2026-01-06", 50, Category.GROCERIES))
        val b = listOf(spend("2026-02-05", 160, Category.FOOD), spend("2026-02-06", 40, Category.TRAVEL))
        val result = compare(a, b)
        assertEquals(Category.FOOD, result.first().category)
        assertEquals(60, result.first().percent)
        assertNull(result.first { it.category == Category.TRAVEL }.percent)
        assertEquals(-50_00L, result.first { it.category == Category.GROCERIES }.delta)
    }

    @Test fun `trend compares the last half with the first and averages the months`() {
        val spends = listOf(spend("2026-01-10", 10), spend("2026-02-10", 10), spend("2026-03-10", 40), spend("2026-04-10", 40))
        val up = categoryTrend(spends, Category.FOOD, YearMonth.of(2026, 4), 4)
        assertEquals(Trend.UP, up.trend)
        assertEquals(25_00L, up.average)
        assertEquals(listOf(10_00L, 10_00L, 40_00L, 40_00L), up.series)
        assertEquals(Trend.FLAT, categoryTrend(spends.take(2), Category.FOOD, YearMonth.of(2026, 2), 2).trend)
        assertEquals(Trend.DOWN, categoryTrend(spends.reversed().let { listOf(spend("2026-01-10", 40), spend("2026-02-10", 40), spend("2026-03-10", 5), spend("2026-04-10", 5)) }, null, YearMonth.of(2026, 4), 4).trend)
    }

    @Test fun `merchant card and top merchants`() {
        val spends = listOf(
            spend("2026-01-01", 10, name = "Mercadona 123"), spend("2026-02-01", 30, name = "MERCADONA S.A."),
            spend("2026-02-02", 100, name = "Ikea"), spend("2025-02-02", 999, name = "Viejo"),
        )
        val card = merchantCard(spends, merchantKey("Mercadona"))!!
        assertEquals(2, card.count)
        assertEquals(20_00L, card.average)
        assertEquals(LocalDate.parse("2026-01-01"), card.first)
        assertEquals(listOf("Ikea", "MERCADONA S.A."), topMerchants(spends, 2026).map { it.name })
        assertNull(merchantCard(spends, ""))
    }

    @Test fun `weekly summary covers the last full week and shows once per week`() {
        val today = LocalDate.parse("2026-12-14") // monday
        val spends = listOf(spend("2026-12-07", 30, Category.GROCERIES), spend("2026-12-13", 70, Category.FOOD), spend("2026-12-06", 20), spend("2026-12-14", 500))
        val week = weeklySummary(spends, today)
        assertEquals(100_00L, week.spent)
        assertEquals(20_00L, week.before)
        assertEquals(Category.FOOD, week.top)
        assertEquals(70_00L, week.biggest!!.minor)
        assertTrue(weeklyCardDue(today, null))
        assertTrue(!weeklyCardDue(today.plusDays(3), weeklyCardMonday(today)))
        assertTrue(weeklyCardDue(today.plusDays(7), weeklyCardMonday(today)))
    }

    @Test fun `outliers need history and a clear gap`() {
        val usual = (1..6).map { spend("2026-01-0$it", 10) }
        val big = spend("2026-01-09", 200)
        assertEquals(setOf(big.id), outliers(usual + big))
        assertTrue(outliers(usual.take(3) + big).isEmpty())
        assertTrue(outliers(usual + spend("2026-01-09", 40)).isEmpty())
    }

    @Test fun `fixed and variable split adds up`() {
        val split = fixedVariable(listOf(spend("2026-01-01", 600, fixed = true), spend("2026-01-02", 400)))
        assertEquals(60, split.fixedPercent)
        assertEquals(1000_00L, split.total)
        assertEquals(0, fixedVariable(emptyList()).fixedPercent)
    }

    @Test fun `savings rate is empty without income`() {
        val points = savingsRate(listOf(MonthPoint(YearMonth.of(2026, 1), 2000_00, 1500_00), MonthPoint(YearMonth.of(2026, 2), 0, 100_00)))
        assertEquals(25, points[0].percent)
        assertNull(points[1].percent)
        assertEquals(-100_00L, points[1].saved)
    }

    @Test fun `weekday spending averages per occurrence`() {
        val monday = LocalDate.parse("2026-12-07")
        val spends = listOf(spend("2026-12-07", 20), spend("2026-12-14", 40), spend("2026-12-09", 5))
        val result = spendingByWeekday(spends, monday, monday.plusDays(13))
        assertEquals(60_00L, result.first { it.day == DayOfWeek.MONDAY }.total)
        assertEquals(30_00L, result.first { it.day == DayOfWeek.MONDAY }.average)
        assertEquals(0L, result.first { it.day == DayOfWeek.SUNDAY }.total)
        assertEquals(7, spendingByWeekday(spends, monday, monday.minusDays(1)).size)
    }

    @Test fun `year to date accumulates by month`() {
        val spends = listOf(spend("2026-01-10", 10), spend("2026-03-10", 30), spend("2025-12-31", 999))
        assertEquals(listOf(10_00L, 10_00L, 40_00L), yearToDate(spends, 2026, 3))
    }

    @Test fun `area cost groups by own category then tag then category`() {
        val car = Area("Coche", tags = setOf("coche"), categories = setOf(Category.TRANSPORT))
        val spends = listOf(
            spend("2026-01-10", 60, Category.TRANSPORT, sub = "Combustible"), spend("2026-02-10", 40, Category.TRANSPORT, sub = "Combustible"),
            spend("2026-03-10", 300, Category.OTHER, tags = setOf("coche")), spend("2026-03-11", 20, Category.TRANSPORT),
            spend("2026-03-12", 5, Category.FOOD),
        )
        val cost = areaCost(spends, car, 2026)
        assertEquals(420_00L, cost.total)
        assertEquals(listOf("coche" to 300_00L, "Combustible" to 100_00L, "Transporte/Parking" to 20_00L), cost.parts)
    }

    @Test fun `filters by account and period`() {
        val a = spend("2026-01-10", 10).copy(accountId = "x")
        val b = spend("2026-02-10", 10).copy(accountId = "y")
        assertEquals(listOf(a), listOf(a, b).ofAccounts(setOf("x")))
        assertEquals(2, listOf(a, b).ofAccounts(emptySet()).size)
        assertEquals(listOf(b), listOf(a, b).inMonth(YearMonth.of(2026, 2)))
    }
}

class Batch2CoreTest {
    @org.junit.Test fun `calculator follows the usual order and the decimals of the app`() {
        org.junit.Assert.assertEquals(1_550L, Calc.evalMinor("12+3,5"))
        org.junit.Assert.assertEquals(123_416L, Calc.evalMinor("1.234,50-0,34"))
        org.junit.Assert.assertEquals(2_997L, Calc.evalMinor("9,99*3"))
        org.junit.Assert.assertEquals(750L, Calc.evalMinor("30/4"))
        org.junit.Assert.assertEquals(1_400L, Calc.evalMinor("2+3*4"))
        org.junit.Assert.assertEquals(333L, Calc.evalMinor("10/3"))
        org.junit.Assert.assertEquals(500L, Calc.evalMinor("2 x 2,5"))
        org.junit.Assert.assertEquals(-200L, Calc.evalMinor("3-5"))
    }

    @org.junit.Test fun `calculator refuses what is not an operation`() {
        for (bad in listOf("", "5/0", "5+", "+5", "5++5", "5+a", "(5+3)", "1+" + "1".repeat(60), "5 5")) org.junit.Assert.assertNull(bad, Calc.evalMinor(bad))
        org.junit.Assert.assertFalse(Calc.isOperation("-5"))
        org.junit.Assert.assertFalse(Calc.isOperation("1.234,56"))
        org.junit.Assert.assertTrue(Calc.isOperation("5+5"))
    }

    @org.junit.Test fun `negative amounts in brackets and more currencies`() {
        org.junit.Assert.assertEquals(listOf(Money(-1_250, "EUR")), AmountParser.findAll("Cargo (12,50 €) en tienda"))
        org.junit.Assert.assertEquals(listOf(Money(-1_250, "USD")), AmountParser.findAll("(\$12.50)"))
        org.junit.Assert.assertEquals(listOf(Money(1_000, "SEK")), AmountParser.findAll("Pago 10,00 SEK"))
        org.junit.Assert.assertEquals(listOf(Money(2_550, "PLN")), AmountParser.findAll("25,50 PLN"))
        org.junit.Assert.assertEquals(listOf(Money(900, "CAD")), AmountParser.findAll("CAD 9,00"))
        org.junit.Assert.assertEquals(listOf(Money(1_250, "EUR")), AmountParser.findAll("Total (IVA incl.) 12,50 €"))
    }

    @org.junit.Test fun `tags are tidied`() {
        org.junit.Assert.assertEquals("japón-2027", normalizeTag("##Japón   2027"))
        org.junit.Assert.assertEquals("a-b", normalizeTag(" a - - b "))
        org.junit.Assert.assertEquals("viaje", normalizeTag("-viaje-"))
        org.junit.Assert.assertNull(normalizeTag("  "))
        org.junit.Assert.assertNull(normalizeTag("x".repeat(25)))
    }
}

class HomeFiguresTest {
    @org.junit.Test fun `due labels in words`() {
        org.junit.Assert.assertEquals(listOf("Hoy", "Mañana", "En 5 días", "Ayer", "Hace 3 días"), listOf(0L, 1, 5, -1, -3).map(::dueLabel))
    }

    @org.junit.Test fun `percent changes and savings`() {
        org.junit.Assert.assertEquals(25, percentChange(80_00, 100_00))
        org.junit.Assert.assertEquals(-50, percentChange(200_00, 100_00))
        org.junit.Assert.assertNull(percentChange(0, 100_00))
        org.junit.Assert.assertEquals(20, savedPercent(1_000_00, 800_00))
        org.junit.Assert.assertEquals(-10, savedPercent(1_000_00, 1_100_00))
        org.junit.Assert.assertNull(savedPercent(0, 5))
    }

    @org.junit.Test fun `pace against a budget`() {
        org.junit.Assert.assertEquals(Pace.OVER, paceAgainst(1_000, 1_001))
        org.junit.Assert.assertEquals(Pace.CLOSE, paceAgainst(1_000, 900))
        org.junit.Assert.assertEquals(Pace.WITHIN, paceAgainst(1_000, 899))
        org.junit.Assert.assertNull(paceAgainst(0, 5))
    }
}

class SettingsIndexTest {
    @org.junit.Test fun `the search finds sections by the words people use`() {
        org.junit.Assert.assertTrue(SettingsIndex.keywordsOf("Tema").contains("oscuro"))
        for (query in listOf("excel", "contraseña", "huella", "AMOLED", "fondos", "qr", "pdf")) org.junit.Assert.assertTrue(query, SettingsIndex.matchesAny(query))
        org.junit.Assert.assertFalse(SettingsIndex.matchesAny("zzzz"))
        org.junit.Assert.assertTrue(SettingsIndex.matchesAny("   "))
        for (title in SettingsIndex.titles) org.junit.Assert.assertTrue(title, matchesSearch(title.lowercase(), title, SettingsIndex.keywordsOf(title)))
    }
}

class MonthFiguresTest {
    private val month = java.time.YearMonth.of(2026, 12)
    private fun spend(id: Long, day: Int, minor: Long, m: java.time.YearMonth = month) = Spend(id, m.atDay(day), minor, Category.FOOD, "Tienda $id", "tienda$id")

    @org.junit.Test fun `biggest expenses of the month, ties to the newest, refunds left out`() {
        val spends = listOf(spend(1, 3, 5_000), spend(2, 9, 5_000), spend(3, 4, 900), spend(4, 5, -2_000), spend(5, 6, 7_000, month.minusMonths(1)), spend(6, 7, 100), spend(7, 8, 200), spend(8, 10, 300))
        org.junit.Assert.assertEquals(listOf(2L, 1, 3, 8, 7), biggestSpends(spends, month).map { it.id })
        org.junit.Assert.assertEquals(listOf(2L, 1), biggestSpends(spends, month, 2).map { it.id })
        org.junit.Assert.assertTrue(biggestSpends(emptyList(), month).isEmpty())
    }

    @org.junit.Test fun `day figures count the quiet days and name the busiest one`() {
        val spends = listOf(spend(1, 1, 1_000), spend(2, 1, 500), spend(3, 4, 3_000), spend(4, 20, 9_999))
        val figures = dayFigures(spends, month, 5)
        org.junit.Assert.assertEquals(4_500L, figures.total)
        org.junit.Assert.assertEquals(900L, figures.average)
        org.junit.Assert.assertEquals(month.atDay(4) to 3_000L, figures.busiest)
        org.junit.Assert.assertEquals(3, figures.quietDays)
        val empty = dayFigures(emptyList(), month, 0)
        org.junit.Assert.assertEquals(DayFigures(0, 0, null, 1), empty)
        org.junit.Assert.assertEquals(31, dayFigures(emptyList(), month, 99).quietDays)
    }
}

class CsvCurrencyTest {
    @org.junit.Test fun `amounts in a currency without cents are not divided by one hundred`() {
        org.junit.Assert.assertEquals("1200", csvAmount(1_200, "JPY"))
        org.junit.Assert.assertEquals("-1200", csvAmount(-1_200, "JPY"))
        org.junit.Assert.assertEquals("12,50", csvAmount(1_250))
        org.junit.Assert.assertEquals("-0,05", csvAmount(-5, "USD"))
        org.junit.Assert.assertEquals("12,34", csvAmount(1_234, "NOPE"))
        val csv = csvOf(listOf(ExportRow(java.time.LocalDate.of(2026, 12, 1), "Ramen Ejemplo", "Comida", -1_200, "Efectivo", currency = "JPY")))
        org.junit.Assert.assertEquals("Fecha;Concepto;Categoría;Importe;Cuenta;Nota;Etiquetas;Moneda\n2026-12-01;Ramen Ejemplo;Comida;-1200;Efectivo;;;JPY\n", csv)
    }
}
