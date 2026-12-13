package io.github.danix29.piggybank

import io.github.danix29.piggybank.core.Category
import io.github.danix29.piggybank.core.Kind
import io.github.danix29.piggybank.core.Reason
import io.github.danix29.piggybank.data.MovementEntity
import io.github.danix29.piggybank.ui.UiState
import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.YearMonth
import java.time.ZoneId

class FlowTest {
    private val zone = ZoneId.of("Europe/Madrid")
    private val month = YearMonth.of(2026, 12)
    private var id = 0L

    private fun movement(minor: Long, concept: String, category: Category = Category.OTHER, kind: Kind = Kind.CARD, day: YearMonth = month) =
        MovementEntity(
            ++id, "$id", minor, concept = concept, kind = kind, accountId = "b100", category = category,
            at = day.atDay(5).atTime(12, 0).atZone(zone).toInstant().toEpochMilli(),
        )

    private val state = UiState(
        zone = zone,
        movements = listOf(
            movement(-1_000, "Tienda Norte 12"), movement(-500, "TIENDA NORTE"), movement(300, "Tienda Norte"),
            movement(80_000, "Empresa Sol", Category.TRANSFER, Kind.TRANSFER), movement(2_000, "Bizum de Ana", Category.BIZUM, Kind.BIZUM),
            movement(5_000, "Hucha", Category.SAVINGS, Kind.TRANSFER), movement(-9_000, "Otro mes", day = month.minusMonths(1)),
            movement(-700, "Dudoso").copy(reviewOf = 1, reviewReason = Reason.LATE),
        ),
    )

    @Test fun `origins group the same shop and subtract refunds`() {
        val spent = state.origins(month, income = false).single()
        assertEquals(1_200, spent.total)
        assertEquals(3, spent.movements.size)
    }

    @Test fun `income shows who paid, largest first, without own transfers`() =
        assertEquals(listOf("Empresa Sol" to 80_000L, "Bizum de Ana" to 2_000L), state.origins(month, income = true).map { it.name to it.total })

    @Test fun `origins always add up to the summary`() {
        val summary = state.summary(month)
        assertEquals(summary.expense, state.origins(month, income = false).sumOf { it.total })
        assertEquals(summary.income, state.origins(month, income = true).sumOf { it.total })
        assertEquals(summary.income, summary.incomeByCategory.values.sum())
        assertEquals(summary.income, summary.incomeByAccount.values.sum())
    }

    @Test fun `movements without a name stay together`() {
        val nameless = UiState(zone = zone, movements = listOf(movement(-100, ""), movement(-200, "1234")))
        assertEquals(listOf(300L), nameless.origins(month, income = false).map { it.total })
    }
}
