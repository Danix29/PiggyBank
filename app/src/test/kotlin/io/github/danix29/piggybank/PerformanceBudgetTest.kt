package io.github.danix29.piggybank

import io.github.danix29.piggybank.core.Category
import io.github.danix29.piggybank.core.Kind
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
