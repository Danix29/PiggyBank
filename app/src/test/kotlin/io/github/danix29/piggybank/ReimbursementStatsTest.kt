package io.github.danix29.piggybank

import io.github.danix29.piggybank.core.Category
import io.github.danix29.piggybank.core.Kind
import io.github.danix29.piggybank.data.MovementEntity
import io.github.danix29.piggybank.ui.UiState
import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.LocalDate
import java.time.YearMonth

class ReimbursementStatsTest {
    private fun movement(id: Long, minor: Long, concept: String, date: LocalDate, kind: Kind, refundOf: Long? = null) = MovementEntity(
        id = id, uid = "$id", amountMinor = minor, concept = concept, kind = kind, accountId = "b100", category = Category.FOOD, refundOf = refundOf,
        at = date.atTime(12, 0).atZone(java.time.ZoneId.systemDefault()).toInstant().toEpochMilli(),
    )
    private val november = YearMonth.of(2026, 11)
    private val december = YearMonth.of(2026, 12)
    private val dinner = movement(1, -6_000, "Cena", november.atDay(30), Kind.CARD)
    private val bizum = movement(2, 4_000, "Bizum de Ana", december.atDay(2), Kind.BIZUM, refundOf = 1)

    @Test fun `a linked bizum lowers that expense instead of being income`() {
        val state = UiState(movements = listOf(dinner, bizum))
        assertEquals(2_000L, state.summary(november).expense)
        assertEquals(0L, state.summary(december).income)
        assertEquals(0L, state.summary(december).expense)
        assertEquals(listOf("Cena" to 2_000L), state.origins(november, income = false).map { it.name to it.total })
    }

    @Test fun `without its expense the bizum is money in again`() {
        assertEquals(4_000L, UiState(movements = listOf(bizum)).summary(december).income)
    }
}
