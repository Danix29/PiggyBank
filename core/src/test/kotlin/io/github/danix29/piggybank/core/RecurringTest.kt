package io.github.danix29.piggybank.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

class RecurringTest {
    private val today = LocalDate.of(2026, 12, 13)
    private fun d(y: Int, m: Int, day: Int) = LocalDate.of(y, m, day)
    private fun pay(
        id: Long = 1, amount: Long = 1000, due: LocalDate = today.plusDays(2), account: String = "b100",
        frequency: Frequency = Frequency.MONTHLY, anchor: Int = due.dayOfMonth, name: String = "GIMNASIO SOL",
    ) = Recurring(id, name, amount, account, frequency, anchor, due)

    private fun Recurring.advance() = copy(nextDue = following())

    @Test fun `day 31 falls back and comes back`() {
        val jan = pay(due = d(2026, 1, 31))
        assertEquals(d(2026, 2, 28), jan.following())
        assertEquals(d(2026, 3, 31), jan.advance().following())
    }

    @Test fun `29 february returns on the next leap year`() {
        var p = pay(due = d(2024, 2, 29), frequency = Frequency.YEARLY)
        val dates = (1..4).map { p = p.advance(); p.nextDue }
        assertEquals(listOf(d(2025, 2, 28), d(2026, 2, 28), d(2027, 2, 28), d(2028, 2, 29)), dates)
    }

    @Test fun `weekly and quarterly steps`() {
        assertEquals(d(2027, 1, 2), pay(due = d(2026, 12, 26), frequency = Frequency.WEEKLY).following())
        assertEquals(d(2027, 2, 28), pay(due = d(2026, 11, 30), frequency = Frequency.QUARTERLY).following())
    }

    @Test fun `charge limits are inclusive`() {
        val p = pay(amount = 1000, due = today)
        fun ok(
            amount: Long = -1000, date: LocalDate = today, account: String? = "b100", concept: String = "Gimnasio Sol 12",
        ) = matchesCharge(p, concept, amount, account, date)
        assertTrue(ok())
        assertTrue(ok(amount = -1100))
        assertFalse(ok(amount = -1101))
        assertTrue(ok(amount = -900))
        assertFalse(ok(amount = -899))
        assertTrue(ok(date = today.minusDays(5)))
        assertFalse(ok(date = today.plusDays(6)))
        assertFalse(ok(amount = 1000))
        assertFalse(ok(account = "santander"))
        assertFalse(ok(account = null))
        assertFalse(ok(concept = "FARMACIA LUNA"))
        assertFalse(ok(concept = ""))
    }

    @Test fun `exact balance is enough`() =
        assertEquals(emptyList<Shortfall>(), shortfalls(mapOf("b100" to 1000), listOf(pay()), today, 3))

    @Test fun `one cent less is a shortfall`() = assertEquals(
        listOf(Shortfall(1, "b100", today.plusDays(2), 1)),
        shortfalls(mapOf("b100" to 999), listOf(pay()), today, 3),
    )

    @Test fun `payments on the same day add up`() = assertEquals(
        listOf(Shortfall(2, "b100", today.plusDays(2), 500)),
        shortfalls(mapOf("b100" to 1500), listOf(pay(1), pay(2)), today, 3),
    )

    @Test fun `earlier payment uses up the balance first`() = assertEquals(
        listOf(Shortfall(1, "b100", today.plusDays(3), 200)),
        shortfalls(mapOf("b100" to 1000), listOf(pay(1, due = today.plusDays(3)), pay(2, 200, due = today)), today, 3),
    )

    @Test fun `accounts are independent`() = assertEquals(
        listOf(2L),
        shortfalls(mapOf("b100" to 5000, "santander" to 0), listOf(pay(1), pay(2, account = "santander")), today, 3)
            .map { it.recurringId },
    )

    @Test fun `payments beyond the window are not reported`() = assertEquals(
        emptyList<Shortfall>(),
        shortfalls(mapOf("b100" to 0), listOf(pay(due = today.plusDays(4))), today, 3),
    )

    @Test fun `weekly payment counts every occurrence in the window`() = assertEquals(
        listOf(today.plusDays(7)),
        shortfalls(mapOf("b100" to 1000), listOf(pay(due = today, frequency = Frequency.WEEKLY)), today, 7).map { it.due },
    )

    @Test fun `overdue payment still counts`() =
        assertEquals(1, shortfalls(mapOf("b100" to 0), listOf(pay(due = today.minusDays(3))), today, 3).size)

    @Test fun `account without balance is left out`() =
        assertEquals(emptyList<Shortfall>(), shortfalls(emptyMap(), listOf(pay()), today, 3))

    private fun charge(date: LocalDate, amount: Long = -1000) = HistoryCharge("MUSICA EJEMPLO", amount, "b100", date)

    @Test fun `three regular charges are suggested`() {
        val history = listOf(charge(d(2026, 9, 30)), charge(d(2026, 10, 31)), charge(d(2026, 11, 30), -1050))
        val s = suggest(history, emptyList(), today).single()
        assertEquals(Frequency.MONTHLY, s.frequency)
        assertEquals(1050, s.amountMinor)
        assertEquals(d(2026, 12, 31), s.nextDue)
        assertEquals(31, s.anchorDay)
    }

    @Test fun `two charges irregular dates or amounts are not suggested`() {
        val two = listOf(charge(d(2026, 10, 30)), charge(d(2026, 11, 30)))
        val irregular = listOf(charge(d(2026, 9, 1)), charge(d(2026, 10, 20)), charge(d(2026, 11, 30)))
        val variable = listOf(charge(d(2026, 9, 30)), charge(d(2026, 10, 30), -3000), charge(d(2026, 11, 30)))
        listOf(two, irregular, variable).forEach { assertTrue(suggest(it, emptyList(), today).isEmpty()) }
    }

    @Test fun `known or abandoned payments are not suggested`() {
        val monthly = listOf(charge(d(2026, 9, 30)), charge(d(2026, 10, 30)), charge(d(2026, 11, 30)))
        assertTrue(suggest(monthly, listOf(pay(name = "Musica Ejemplo")), today).isEmpty())
        assertTrue(suggest(monthly, emptyList(), today.plusMonths(2)).isEmpty())
    }
}
