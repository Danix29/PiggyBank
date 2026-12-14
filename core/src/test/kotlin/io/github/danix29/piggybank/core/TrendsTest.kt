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

    @Test fun `month projection keeps the pace and adds what is known to come`() {
        assertEquals(30_000L, projectMonthExpense(10_000, 10, 30, 0))
        assertEquals(34_000L, projectMonthExpense(10_000, 10, 30, 4_000))
        assertEquals("nothing left to project", 10_000L, projectMonthExpense(10_000, 31, 31, 0))
        assertEquals("only refunds so far", 500L, projectMonthExpense(-2_000, 5, 30, 500))
        assertEquals(0L, projectMonthExpense(0, 3, 28, 0))
        assertEquals("a wrong day does not break it", 31_000L, projectMonthExpense(1_000, 0, 31, 0))
        assertEquals(9_000_000_000_000L * 30, projectMonthExpense(9_000_000_000_000L, 1, 30, 0))
    }

    @Test fun `upcoming payments count as many times as they fall in the month`() {
        val today = LocalDate.of(2026, 12, 10)
        fun payment(frequency: Frequency, due: LocalDate) = Recurring(1, "x", 1_000, "b100", frequency, due.dayOfMonth, due)
        assertEquals(3_000L, upcomingInMonth(listOf(payment(Frequency.WEEKLY, today.plusDays(2))), today))
        assertEquals(1_000L, upcomingInMonth(listOf(payment(Frequency.MONTHLY, LocalDate.of(2026, 12, 31))), today))
        assertEquals(0L, upcomingInMonth(listOf(payment(Frequency.MONTHLY, LocalDate.of(2027, 1, 1)), payment(Frequency.YEARLY, today.minusDays(20))), today))
    }

    @Test fun `the year adds up to its months`() {
        val lines = (1..12).map { LedgerLine(-100L * it, Category.FOOD, "a", LocalDate.of(2026, it, 3)) } +
            LedgerLine(50_000, Category.SALARY, "a", LocalDate.of(2026, 5, 1)) + LedgerLine(-999, Category.FOOD, "a", LocalDate.of(2025, 12, 31)) +
            LedgerLine(-700, Category.SAVINGS, "a", LocalDate.of(2026, 6, 1), internal = true)
        val year = summarizeYear(lines, 2026)
        assertEquals(listOf(50_000L, 7_800L, 42_200L), listOf(year.income, year.expense, year.net))
        assertEquals((1..12).sumOf { summarize(lines, java.time.YearMonth.of(2026, it)).expense }, year.expense)
    }
}
