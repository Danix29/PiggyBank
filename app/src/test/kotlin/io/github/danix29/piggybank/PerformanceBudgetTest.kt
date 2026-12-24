package io.github.danix29.piggybank

import io.github.danix29.piggybank.core.Category
import io.github.danix29.piggybank.core.Kind
import io.github.danix29.piggybank.core.isIn
import io.github.danix29.piggybank.data.AccountEntity
import io.github.danix29.piggybank.data.MovementEntity
import io.github.danix29.piggybank.ui.Filter
import io.github.danix29.piggybank.ui.Sort
import io.github.danix29.piggybank.ui.UiState
import io.github.danix29.piggybank.ui.filtered
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId

/** Guards the cost of the lists: a big history must stay cheap to search, sort and add up. The bounds are generous on purpose. */
class PerformanceBudgetTest {
    private val zone = ZoneId.of("Europe/Madrid")
    private val today = LocalDate.of(2026, 12, 15)
    private val shops = listOf("Café Ñandú", "Zapatería Ruiz", "Álamo Café", "Bar Zeta", "Súper Ejemplo", "Gasolinera Ejemplo")

    private val state = UiState(
        movements = (1..20_000).map { i ->
            MovementEntity(
                id = i.toLong(), uid = "u$i", amountMinor = -(100L + i % 9_000), concept = "${shops[i % shops.size]} $i", kind = Kind.CARD,
                at = today.minusDays((i % 700).toLong()).atTime(12, 0).atZone(zone).toInstant().toEpochMilli(), accountId = "b100", category = Category.FOOD,
            )
        },
        accounts = listOf(AccountEntity("b100", "B100")), zone = zone,
    )

    private inline fun millis(block: () -> Unit): Long = System.nanoTime().let { start -> block(); (System.nanoTime() - start) / 1_000_000 }

    @Test fun `searching twenty thousand movements is quick once the index exists`() {
        state.filtered(Filter(query = "cafe"), today) // builds the index
        val took = millis { repeat(5) { state.filtered(Filter(query = "zapateria 12"), today) } }
        assertTrue("five searches took $took ms", took < 2_500)
    }

    @Test fun `search results are the same as comparing the text field by field`() {
        val found = state.filtered(Filter(query = "alamo cafe 1"), today).map { it.id }.toSet()
        val brute = state.movements.filter { io.github.danix29.piggybank.core.matchesSearch("alamo cafe 1", it.concept, state.displayName(it.concept), it.note, it.category.label, state.categoryName(it), state.accountLabel(it.accountId).orEmpty(), "", io.github.danix29.piggybank.core.amountSearchText(it.amountMinor)) }.map { it.id }.toSet()
        assertEquals(brute, found)
        assertTrue(found.isNotEmpty())
    }

    @Test fun `the same month is summed once per state`() {
        val month = YearMonth.from(today)
        assertSame(state.summary(month), state.summary(month))
        assertSame(state.lines, state.lines)
    }

    @Test fun `the cached day is the one of the instant in the zone of the state`() {
        state.movements.take(500).forEach { assertEquals(it.date(zone), state.dayOf(it)) }
    }

    @Test fun `sorting by shop keeps the accent-blind order and newest first on ties`() {
        val sorted = state.filtered(Filter(sort = Sort.SHOP), today)
        assertEquals(state.movements.size, sorted.size)
        val keys = sorted.take(2_000).map { io.github.danix29.piggybank.core.searchKey(state.displayName(it.concept)) }
        assertEquals(keys.sorted(), keys)
    }

    @Test fun `flow of a month only has what the summary counts`() {
        val month = YearMonth.from(today)
        assertEquals(state.summary(month).expense, -state.flow(month, income = false).sumOf { it.amountMinor })
    }
}

class UncategorizedTest {
    private val zone = ZoneId.of("Europe/Madrid")
    private fun m(id: Long, category: Category, byUser: Boolean = false, pending: Boolean = false, minor: Long = -500) = MovementEntity(
        id = id, uid = "$id", amountMinor = minor, concept = "Comercio $id", kind = Kind.CARD, at = 1_000_000L * id, accountId = "b100",
        category = category, categoryByUser = byUser, needsCheck = pending,
    )

    @Test fun `only what is still other, not chosen by the user and counted is uncategorized`() {
        val state = UiState(
            movements = listOf(m(1, Category.OTHER), m(2, Category.OTHER, byUser = true), m(3, Category.FOOD), m(4, Category.OTHER, pending = true), m(5, Category.OTHER, minor = 0), m(6, Category.OTHER)),
            zone = zone,
        )
        assertEquals(listOf(1L, 6L), state.uncategorized.map { it.id })
    }
}

class HabitsOfTest {
    private val zone = ZoneId.of("Europe/Madrid")
    private val today = LocalDate.of(2026, 12, 24)
    private fun spend(id: Long, day: LocalDate, minor: Long) = MovementEntity(
        id = id, uid = "$id", amountMinor = -minor, concept = "Comercio $id", kind = Kind.CARD,
        at = day.atTime(12, 0).atZone(zone).toInstant().toEpochMilli(), accountId = "b100", category = Category.FOOD,
    )

    @Test fun `the figures of the month come from the shared lines`() {
        val state = UiState(
            movements = listOf(spend(1, LocalDate.of(2026, 12, 19), 10_00), spend(2, LocalDate.of(2026, 12, 21), 30_00)), // Saturday and Monday
            zone = zone,
        )
        val habits = io.github.danix29.piggybank.ui.habitsOf(state, YearMonth.of(2026, 12), today)
        assertEquals(3, habits.streak)
        assertEquals(20_00L, habits.tickets?.average)
        assertEquals(25, habits.weekend)
        assertEquals(18, habits.longestRun) // 1..18
        assertEquals(0, habits.savingMonths)
        assertEquals(0L, habits.roundUp)
    }
}

class StateIndexesTest {
    private val zone = ZoneId.of("Europe/Madrid")
    private fun m(id: Long, day: LocalDate, minor: Long, recurring: Long? = null, custom: Long? = null) = MovementEntity(
        id = id, uid = "$id", amountMinor = minor, concept = "Comercio $id", kind = Kind.CARD,
        at = day.atTime(12, 0).atZone(zone).toInstant().toEpochMilli(), accountId = "b100", category = Category.FOOD, recurringId = recurring, subcategory = custom,
    )
    private val dec = LocalDate.of(2026, 12, 20)
    private val state = UiState(
        movements = listOf(m(1, dec, -500, recurring = 7), m(2, dec, -700, custom = 3), m(3, dec.minusMonths(1), -900, recurring = 7, custom = 3), m(4, dec, 1_000)),
        tags = mapOf(1L to setOf("viaje"), 3L to setOf("viaje", "otro"), 4L to setOf("viaje")),
        accounts = listOf(AccountEntity("b100", "B100")), zone = zone,
    )

    @Test fun `movements by day and by month keep the order of the list`() {
        assertEquals(listOf(1L, 2L, 4L), state.movementsOn(dec).map { it.id })
        assertEquals(emptyList<Long>(), state.movementsOn(dec.plusDays(1)).map { it.id })
        assertEquals(listOf(3L), state.movementsIn(YearMonth.of(2026, 11)).map { it.id })
    }

    @Test fun `charges, own category uses and spending by tag`() {
        assertEquals(listOf(1L, 3L), state.chargesOf.getValue(7).map { it.id })
        assertEquals(2, state.usesOfCustom[3])
        // Only what is spending counts: the income of the movement 4 does not.
        assertEquals(1_400L, state.spentByTag["viaje"])
        assertEquals(900L, state.spentByTag["otro"])
    }

    @Test fun `balances add up the same with one pass`() {
        val accounts = listOf(AccountEntity("b100", "B100", openingMinor = 10_000, openingAt = 0), AccountEntity("x", "X", openingMinor = null), AccountEntity("y", "Y", openingMinor = 5, openingAt = Long.MAX_VALUE))
        val result = io.github.danix29.piggybank.data.balances(accounts, state.movements)
        assertEquals(mapOf("b100" to 10_000L - 500 - 700 - 900 + 1_000, "y" to 5L), result)
    }

    @Test fun `month and day checks agree with the long way`() {
        val day = LocalDate.of(2026, 12, 31)
        assertTrue(day.isIn(YearMonth.of(2026, 12)) && !day.isIn(YearMonth.of(2025, 12)) && !day.isIn(YearMonth.of(2026, 11)))
    }
}
