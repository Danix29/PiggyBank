package io.github.danix29.piggybank.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.YearMonth

class TrendsTest {
    private val month = YearMonth.of(2026, 2)
    private fun line(day: LocalDate, minor: Long, internal: Boolean = false, pending: Boolean = false, refund: Boolean = false) =
        LedgerLine(minor, Category.OTHER, "b100", day, internal, pending, refund)

    @Test fun `days add income and expenses apart`() {
        val days = dailyTotals(
            listOf(
                line(month.atDay(3), -1000), line(month.atDay(3), 5000), line(month.atDay(3), -999, internal = true),
                line(month.atDay(3), -999, pending = true), line(month.atDay(4), 300, refund = true), line(month.atDay(1).minusDays(1), -7),
            ),
            month,
        )
        assertEquals(DayTotal(5000, 1000), days[month.atDay(3)])
        assertEquals(4000L, days[month.atDay(3)]!!.net)
        assertEquals(300L, days[month.atDay(4)]!!.net)
        assertNull(days[month.atDay(5)])
        assertEquals(2, days.size)
    }

    @Test fun `days of a month add up to its summary`() {
        val lines = (1..28).map { line(month.atDay(it), if (it % 5 == 0) 900L else -it * 10L) }
        assertEquals(summarize(lines, month).net, dailyTotals(lines, month).values.sumOf { it.net })
    }

    @Test fun `series keeps empty months and crosses the year`() {
        val series = monthlySeries(listOf(line(LocalDate.of(2025, 12, 31), -500), line(month.atDay(1), 700)), month, 3)
        assertEquals(listOf(YearMonth.of(2025, 12), YearMonth.of(2026, 1), month), series.map { it.month })
        assertEquals(listOf(500L, 0L, 0L), series.map { it.expense })
        assertEquals(700, series.last().income)
    }

    @Test fun `spending accumulates until the given day`() {
        val lines = listOf(line(month.atDay(1), -100), line(month.atDay(3), -50), line(month.atDay(3), 999))
        assertEquals(listOf(100L, 100L, 150L, 150L), cumulativeSpending(lines, month, 4))
        assertEquals(28, cumulativeSpending(lines, month, 31).size)
    }

    @Test fun `scale is a round number above the data`() {
        assertEquals(100_00, niceCeiling(63_20))
        assertEquals(200_00, niceCeiling(100_01))
        assertEquals(1_000_00, niceCeiling(1_000_00))
        assertEquals(500_00, niceCeiling(400_00))
        assertTrue(niceCeiling(0) > 0)
    }

    @Test(timeout = 2_000) fun `scale of an absurd amount ends and never falls below it`() {
        listOf(Long.MAX_VALUE, Long.MAX_VALUE - 1, Long.MAX_VALUE / 2, Long.MAX_VALUE / 10 + 1, 5_000_000_000_000_000_001).forEach {
            assertTrue("$it", niceCeiling(it) >= it)
        }
    }
}
