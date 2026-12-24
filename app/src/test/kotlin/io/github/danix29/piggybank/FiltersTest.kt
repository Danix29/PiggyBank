package io.github.danix29.piggybank

import io.github.danix29.piggybank.core.Category
import io.github.danix29.piggybank.core.Frequency
import io.github.danix29.piggybank.core.Kind
import io.github.danix29.piggybank.data.AccountEntity
import io.github.danix29.piggybank.data.MovementEntity
import io.github.danix29.piggybank.data.RecurringEntity
import io.github.danix29.piggybank.ui.Direction
import io.github.danix29.piggybank.ui.Filter
import io.github.danix29.piggybank.ui.Period
import io.github.danix29.piggybank.ui.Sort
import io.github.danix29.piggybank.ui.UiState
import io.github.danix29.piggybank.short
import io.github.danix29.piggybank.ui.dayLabel
import io.github.danix29.piggybank.ui.filtered
import io.github.danix29.piggybank.ui.noonOf
import io.github.danix29.piggybank.ui.totalOf
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneId

class FiltersTest {
    private val zone = ZoneId.of("Europe/Madrid")
    private val today = LocalDate.of(2026, 12, 13)

    private fun movement(id: Long, minor: Long, date: LocalDate = today, category: Category = Category.FOOD, account: String = "b100", kind: Kind = Kind.OTHER) =
        MovementEntity(id = id, uid = "$id", amountMinor = minor, concept = "Concepto $id", kind = kind, at = noonOf(date, zone), accountId = account, category = category)

    private val state = UiState(
        movements = listOf(
            movement(1, -1_000), movement(2, 5_000, category = Category.SALARY), movement(3, -2_000, today.minusMonths(1), account = "santander"),
            movement(4, 300, kind = Kind.CARD), movement(5, -700).copy(reviewOf = 1), movement(6, -900).copy(currency = "JPY"),
            movement(7, -400, today.minusMonths(2), Category.TRAVEL).copy(note = "Con Ana"),
        ),
        accounts = listOf(AccountEntity("b100", "B100"), AccountEntity("santander", "Santander")), zone = zone,
    )

    private fun ids(filter: Filter) = state.filtered(filter, today).map { it.id }

    @Test fun `each filter and all of them together`() {
        assertEquals(7, ids(Filter()).size)
        assertEquals(listOf(1L, 3, 4, 5, 6, 7), ids(Filter(direction = Direction.EXPENSES)))
        assertEquals(listOf(2L), ids(Filter(direction = Direction.INCOME)))
        assertEquals(listOf(5L, 6), ids(Filter(direction = Direction.REVIEW)))
        assertEquals(listOf(3L), ids(Filter(accountId = "santander")))
        assertEquals(listOf(3L), ids(Filter(period = Period.LAST_MONTH)))
        assertEquals(listOf(7L), ids(Filter(category = Category.TRAVEL)))
        assertEquals(listOf(7L), ids(Filter(query = " con ana ")))
        assertEquals(listOf(1L, 4, 5, 6), ids(Filter(query = "concepto", direction = Direction.EXPENSES, accountId = "b100", category = Category.FOOD, period = Period.THIS_MONTH)))
        assertTrue(ids(Filter(direction = Direction.INCOME, accountId = "santander")).isEmpty())
    }

    @Test fun `expenses add up to the same as the analysis`() {
        val invested = state.copy(movements = state.movements + movement(8, -5_000, category = Category.INVESTMENT))
        val month = Filter(direction = Direction.EXPENSES, period = Period.THIS_MONTH)
        assertEquals(-invested.summary(java.time.YearMonth.from(today)).expense, totalOf(invested.filtered(month, today), month))
        assertEquals(listOf(8L), invested.filtered(Filter(direction = Direction.EXPENSES, category = Category.INVESTMENT), today).map { it.id })
    }

    @Test fun `the total leaves out doubts and other currencies`() {
        val expenses = Filter(direction = Direction.EXPENSES)
        assertEquals(-3_100L, totalOf(state.filtered(expenses, today), expenses))
        val review = Filter(direction = Direction.REVIEW)
        assertEquals(-700L, totalOf(state.filtered(review, today), review))
        assertFalse(Filter(query = "  ").isActive)
        assertTrue(Filter(period = Period.THIS_MONTH).isActive)
    }

    @Test fun `forecast does not repeat the rent every day`() {
        val day = LocalDate.of(2026, 12, 10)
        val month = UiState(
            movements = listOf(movement(1, -60_000, day.withDayOfMonth(1)).copy(recurringId = 9), movement(2, -10_000, day)),
            recurring = listOf(
                RecurringEntity(1, "Luz", 4_000, "b100", Category.OTHER, Frequency.MONTHLY, 20, day.withDayOfMonth(20).toEpochDay()),
                RecurringEntity(2, "Fondo", 9_000, "b100", Category.INVESTMENT, Frequency.MONTHLY, 20, day.withDayOfMonth(20).toEpochDay()),
            ),
            zone = zone,
        ).forecast(day)
        assertEquals(4_000L, month.upcoming)
        assertEquals(60_000L + 31_000 + 4_000, month.total)
    }

    @Test fun `tags, amounts, dates and order`() {
        val tagged = state.copy(tags = mapOf(1L to setOf("japón"), 7L to setOf("japón", "coche")))
        assertEquals(listOf(1L, 7L), tagged.filtered(Filter(tag = "japón"), today).map { it.id })
        assertEquals("tags are found by typing too", listOf(7L), tagged.filtered(Filter(query = "coche"), today).map { it.id })
        assertEquals(listOf(1L, 2, 3, 5, 6), state.filtered(Filter(minMinor = 700), today).map { it.id }.sorted())
        assertEquals(listOf(4L, 7L), state.filtered(Filter(maxMinor = 400), today).map { it.id }.sorted())
        assertEquals(listOf(1L, 3L), state.filtered(Filter(minMinor = 1_000, maxMinor = 2_000), today).map { it.id }.sorted())
        assertEquals(listOf(3L), state.filtered(Filter(from = today.minusMonths(1), to = today.minusMonths(1)), today).map { it.id })
        assertEquals(listOf(7L), state.filtered(Filter(to = today.minusMonths(2)), today).map { it.id })
        assertEquals(listOf(2L, 3L, 1L), state.filtered(Filter(sort = Sort.AMOUNT), today).take(3).map { it.id })
        assertEquals("by shop", state.filtered(Filter(sort = Sort.SHOP), today).map { it.concept }.let { it == it.sortedBy { c -> c.lowercase() } }, true)
        assertTrue(Filter(sort = Sort.SHOP).isActive && Filter(minMinor = 1).isActive && !Filter().isActive)
    }

    @Test fun `holds are not questions and show in the hold filter only as pending`() {
        val hold = movement(9, -5_000).copy(provisional = true)
        val withHold = state.copy(movements = state.movements + hold)
        assertFalse(9L in withHold.filtered(Filter(direction = Direction.REVIEW), today).map { it.id })
        assertTrue(9L in withHold.filtered(Filter(direction = Direction.EXPENSES), today).map { it.id })
    }
}

class SearchImprovementsTest {
    private val zone = java.time.ZoneId.of("Europe/Madrid")
    private val today = java.time.LocalDate.of(2026, 12, 15)
    private fun m(id: Long, concept: String, minor: Long, note: String = "", at: java.time.LocalDate = today) =
        MovementEntity(id = id, uid = "$id", amountMinor = minor, concept = concept, kind = Kind.CARD, at = noonOf(at, zone), accountId = "b100", category = Category.FOOD, note = note)
    private val state = UiState(
        movements = listOf(m(1, "Café Ñandú", -1_250), m(2, "Zapatería Ruiz", -4_990, "regalo para Ana"), m(3, "Álamo Café", -1_250, at = today.minusDays(1)), m(4, "Bar Zeta", -80)),
        accounts = listOf(AccountEntity("b100", "B100")), zone = zone,
    )
    private fun ids(q: String) = state.filtered(Filter(query = q), today).map { it.id }

    @Test fun `search ignores accents and case`() {
        assertEquals(listOf(1L, 3), ids("cafe").sorted())
        assertEquals(listOf(1L), ids("NANDU"))
        assertEquals(listOf(3L), ids("alamo"))
    }

    @Test fun `search finds words in any order and across fields`() {
        assertEquals(listOf(2L), ids("ana regalo"))
        assertEquals(listOf(2L), ids("ruiz zapateria"))
        assertEquals(listOf(2L), ids("ruiz b100"))
    }

    @Test fun `search finds amounts typed with comma, dot or cents`() {
        assertEquals(listOf(1L, 3), ids("12,50").sorted())
        assertEquals(listOf(1L, 3), ids("12.50").sorted())
        assertEquals(listOf(2L), ids("49,90"))
        assertEquals(listOf(4L), ids("0,80"))
    }

    @Test fun `shop order ignores accents and ties go to the newest`() {
        val order = state.filtered(Filter(sort = Sort.SHOP), today).map { it.id }
        assertEquals(listOf(3L, 4, 1, 2), order)
        val byAmount = state.filtered(Filter(sort = Sort.AMOUNT), today).map { it.id }
        assertEquals(listOf(2L, 1, 3, 4), byAmount)
    }

    @Test fun `day titles say today and yesterday`() {
        val long = java.time.format.DateTimeFormatter.ofPattern("EEEE, d 'de' MMMM yyyy", io.github.danix29.piggybank.SPANISH)
        assertEquals("Hoy", dayLabel(today, today, long))
        assertEquals("Ayer", dayLabel(today.minusDays(1), today, long))
        assertEquals("Lunes, 7 de diciembre 2026", dayLabel(today.minusDays(8), today, long))
    }

    @Test fun `amounts are spoken in words`() {
        assertEquals("12 euros con 34 céntimos", io.github.danix29.piggybank.spokenMoney(1_234))
        assertEquals("menos 5 euros", io.github.danix29.piggybank.spokenMoney(-500))
        assertEquals("menos 80 céntimos", io.github.danix29.piggybank.spokenMoney(-80))
        assertEquals("1200 JPY", io.github.danix29.piggybank.spokenMoney(1_200, "JPY"))
    }
}

class FormatBatch2Test {
    private val today = java.time.LocalDate.of(2026, 12, 15)

    @Test fun `typed amounts can be an operation`() {
        assertEquals(1_550L, io.github.danix29.piggybank.parseTypedAmount("12+3,5"))
        assertEquals(1_234L, io.github.danix29.piggybank.parseTypedAmount("12,34"))
        assertEquals(null, io.github.danix29.piggybank.parseTypedAmount("3-5"))
        assertEquals(null, io.github.danix29.piggybank.parseTypedAmount("2/0"))
    }

    @Test fun `typed dates accept several separators, two digit years, today and yesterday`() {
        val day = java.time.LocalDate.of(2026, 12, 5)
        for (text in listOf("5/12/2026", "05-12-2026", "5.12.2026", "5/12/26", " 5.12.26 ")) assertEquals(text, day, io.github.danix29.piggybank.ui.parseTypedDate(text))
        assertEquals(null, io.github.danix29.piggybank.ui.parseTypedDate("31/02/2026"))
        assertEquals(java.time.LocalDate.now(), io.github.danix29.piggybank.ui.parseTypedDate("hoy"))
        assertEquals(today, io.github.danix29.piggybank.ui.parseTypedDate("Hoy", today))
        assertEquals(today.minusDays(1), io.github.danix29.piggybank.ui.parseTypedDate("ayer", today))
    }

    @Test fun `short dates add the year only when it is another one`() {
        assertEquals("3 abr", java.time.LocalDate.of(2026, 4, 3).short(today).replace(".", ""))
        assertTrue(java.time.LocalDate.of(2025, 4, 3).short(today).endsWith("2025"))
    }

    @Test fun `unknown currencies and impossible changes do not print rubbish`() {
        assertEquals("—", io.github.danix29.piggybank.formatChange(Double.NaN))
        assertEquals("—", io.github.danix29.piggybank.formatChange(Double.POSITIVE_INFINITY))
    }
}

class SearchSyntaxTest {
    private val zone = java.time.ZoneId.of("Europe/Madrid")
    private val today = java.time.LocalDate.of(2026, 12, 15)
    private fun m(id: Long, concept: String, minor: Long) =
        MovementEntity(id = id, uid = "$id", amountMinor = minor, concept = concept, kind = Kind.CARD, at = noonOf(today, zone), accountId = "b100", category = Category.FOOD)
    private val state = UiState(
        movements = listOf(m(1, "Café solo", -120), m(2, "Café con leche", -180), m(3, "Cena de grupo", -6_500), m(4, "Bar de la esquina", -2_000)),
        accounts = listOf(AccountEntity("b100", "B100")), zone = zone,
    )
    private fun ids(q: String) = state.filtered(Filter(query = q), today).map { it.id }.sorted()

    @Test fun `a minus leaves out words`() = assertEquals(listOf(1L), ids("cafe -leche"))
    @Test fun `quotes search an exact phrase`() = assertEquals(listOf(4L), ids("\"bar de la\""))
    @Test fun `greater and smaller than filter by amount in euros`() {
        assertEquals(listOf(3L), ids(">50"))
        assertEquals(listOf(1L, 2L), ids("<5"))
        assertEquals(listOf(4L), ids(">10 <30"))
        assertEquals(listOf(3L), ids("cena >60"))
        assertEquals(emptyList<Long>(), ids("cafe >60"))
    }
}

class TypedDateWordsTest {
    private val today = java.time.LocalDate.of(2026, 12, 24) // Thursday
    private fun d(text: String) = io.github.danix29.piggybank.ui.parseTypedDate(text, today)

    @Test fun `relative words`() {
        assertEquals(today.minusDays(2), d("anteayer"))
        assertEquals(today.plusDays(1), d("Mañana"))
        assertEquals(today.minusDays(3), d("hace 3 días"))
        assertEquals(today.minusDays(1), d("hace 1 dia"))
    }

    @Test fun `weekdays are the last one including today`() {
        assertEquals(today, d("jueves"))
        assertEquals(today.minusDays(3), d("Lunes"))
        assertEquals(java.time.LocalDate.of(2026, 12, 20), d("domingo"))
        assertEquals(today.minusDays(6), d("viernes"))
        assertEquals(today.minusDays(5), d("sábado"))
    }

    @Test fun `day and month in words with the year of today by default`() {
        assertEquals(java.time.LocalDate.of(2026, 12, 15), d("15 dic"))
        assertEquals(java.time.LocalDate.of(2026, 3, 1), d("1 de marzo"))
        assertEquals(java.time.LocalDate.of(2025, 9, 7), d("7 septiembre 2025"))
        assertEquals(java.time.LocalDate.of(2026, 9, 7), d("7 set"))
        assertEquals(java.time.LocalDate.of(2026, 1, 31), d("31 ene."))
    }

    @Test fun `impossible or unknown dates are refused`() {
        assertEquals(null, d("31 feb"))
        assertEquals(null, d("15 xyz"))
        assertEquals(null, d("hace mucho"))
        assertEquals(null, d("32 dic"))
    }
}
