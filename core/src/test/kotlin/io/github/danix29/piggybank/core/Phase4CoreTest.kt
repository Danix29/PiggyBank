package io.github.danix29.piggybank.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.LocalDate

/** Made-up names and amounts. */
class Phase4CoreTest {
    private val today = LocalDate.of(2026, 12, 14)
    private fun goal(target: Long, saved: Long, deadline: LocalDate?) = Goal(1, "Viaje", target, saved, deadline?.toEpochDay())

    @Test fun `monthly amount needed to arrive on time`() {
        assertEquals(10_000L, monthlyNeeded(goal(120_000, 0, LocalDate.of(2027, 12, 20)), today))
        assertEquals(33_334L, monthlyNeeded(goal(100_000, 0, LocalDate.of(2027, 3, 1)), today))
        assertEquals("the last month counts when it is near", 40_000L, monthlyNeeded(goal(40_000, 0, LocalDate.of(2026, 12, 31)), today))
        assertEquals("past deadline asks for everything now", 5_000L, monthlyNeeded(goal(5_000, 0, LocalDate.of(2026, 1, 1)), today))
        assertEquals(0L, monthlyNeeded(goal(5_000, 5_000, LocalDate.of(2027, 1, 1)), today))
        assertNull(monthlyNeeded(goal(5_000, 0, null), today))
    }

    @Test fun `progress and remaining never leave their range`() {
        assertEquals(0.5f, goal(10_000, 5_000, null).progress(), 0.001f)
        assertEquals(1f, goal(10_000, 15_000, null).progress(), 0f)
        assertEquals(0L, goal(10_000, 15_000, null).remaining())
        assertEquals(0f, goal(0, 0, null).progress(), 0f)
    }

    @Test fun `simulator and emergency fund`() {
        assertEquals(10L, monthsToReach(100_000, 10_000))
        assertEquals(11L, monthsToReach(100_001, 10_000))
        assertEquals(0L, monthsToReach(0, 0))
        assertNull(monthsToReach(5, 0))
        assertEquals(3.0, emergencyMonths(300_000, 100_000)!!, 0.0001)
        assertEquals(0.0, emergencyMonths(-5, 100_000)!!, 0.0)
        assertNull(emergencyMonths(1, 0))
    }

    @Test fun `wishes go by priority then price and bought ones last`() {
        val list = listOf(Wish(1, "a", 500, 2, false), Wish(2, "b", 900, 1, false), Wish(3, "c", 100, 1, false), Wish(4, "d", 50, 1, true))
        assertEquals(listOf(3L, 2L, 1L, 4L), orderedWishes(list).map { it.id })
    }

    @Test fun `debts`() {
        assertEquals(70_000L, debtRemaining(100_000, 30_000))
        assertEquals(0L, debtRemaining(100, 500))
        assertEquals(4L, paymentsLeft(70_000, 20_000))
    }

    @Test fun `an incoming payment settles only the unambiguous shared expense`() {
        val owed = listOf(Owed(1, "Marta", 2_500, 0, 1), Owed(2, "Pablo", 2_500, 0, 2), Owed(3, "Luis", 4_000, 1_000, 3))
        assertEquals("only one is open for that amount", 3L, matchSettlement(3_000, "Bizum", owed))
        assertNull("two equals and no name", matchSettlement(2_500, "Bizum de alguien", owed))
        assertEquals(2L, matchSettlement(2_500, "Bizum de PABLO", owed))
        assertNull(matchSettlement(999, "Bizum", owed))
        assertNull(matchSettlement(-3_000, "Bizum", owed))
        assertEquals(3_000L, owed[2].open())
    }

    @Test fun `trip tag, coverage and daily allowance`() {
        val trip = Trip(1, "Japón 2027", LocalDate.of(2027, 4, 1).toEpochDay(), LocalDate.of(2027, 4, 10).toEpochDay(), 200_000)
        assertEquals("viaje-japón-2027", tripTag(trip))
        assertEquals("viaje", tripTag(trip.copy(name = "!!")))
        assertEquals(24, tripTag(trip.copy(name = "x".repeat(60))).length)
        assert(trip.covers(LocalDate.of(2027, 4, 5).toEpochDay()))
        assert(!trip.covers(LocalDate.of(2027, 4, 11).toEpochDay()))
        assertEquals("before it starts, the whole length", 20_000L, tripDailyAllowance(trip, 0, LocalDate.of(2027, 3, 1)))
        assertEquals(10_000L, tripDailyAllowance(trip, 100_000, LocalDate.of(2027, 4, 1)))
        assertEquals("on the last day all that is left", 50_000L, tripDailyAllowance(trip, 150_000, LocalDate.of(2027, 4, 10)))
        assertNull(tripDailyAllowance(trip, 0, LocalDate.of(2027, 4, 11)))
        assertNull(tripDailyAllowance(trip.copy(budgetMinor = null), 0, LocalDate.of(2027, 4, 2)))
    }
}
