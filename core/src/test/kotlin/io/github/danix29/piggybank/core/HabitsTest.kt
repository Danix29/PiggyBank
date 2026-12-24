package io.github.danix29.piggybank.core

import java.time.LocalDate
import java.time.YearMonth
import org.junit.Test
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue

class HabitsTest {
    private fun spend(date: String, euros: Long, internal: Boolean = false, pending: Boolean = false) =
        LedgerLine(-euros * 100, Category.OTHER, "a", LocalDate.parse(date), internal, pending)
    private fun income(date: String, euros: Long) = LedgerLine(euros * 100, Category.SALARY, "a", LocalDate.parse(date))
    private val may = YearMonth.of(2026, 5)

    @Test fun `streak counts the days since the last spending`() {
        val lines = listOf(spend("2026-05-01", 5), spend("2026-05-03", 5))
        assertEquals(2, noSpendStreak(lines, LocalDate.parse("2026-05-05")))
    }

    @Test fun `streak is zero when something was spent today`() =
        assertEquals(0, noSpendStreak(listOf(spend("2026-05-05", 5)), LocalDate.parse("2026-05-05")))

    @Test fun `streak does not count days before the first movement and ignores pending and internal`() {
        val lines = listOf(spend("2026-05-02", 5), spend("2026-05-04", 9, pending = true), spend("2026-05-04", 9, internal = true))
        assertEquals(3, noSpendStreak(lines, LocalDate.parse("2026-05-05")))
        assertEquals(0, noSpendStreak(emptyList(), LocalDate.parse("2026-05-05")))
    }

    @Test fun `longest run without spending in a month`() {
        val lines = listOf(spend("2026-05-02", 5), spend("2026-05-10", 5))
        assertEquals(21, longestNoSpendRun(lines, may)) // 11..31
        assertEquals(31, longestNoSpendRun(emptyList(), may))
        assertEquals(7, longestNoSpendRun(lines, may, untilDay = 9)) // 3..9
    }

    @Test fun `weekend share`() {
        // 2026-05-02 is Saturday, 2026-05-04 is Monday.
        val lines = listOf(spend("2026-05-02", 30), spend("2026-05-04", 70))
        assertEquals(30, weekendSharePercent(lines, may))
        assertNull(weekendSharePercent(emptyList(), may))
    }

    @Test fun `tickets give average and median`() {
        val lines = listOf(spend("2026-05-02", 10), spend("2026-05-03", 20), spend("2026-05-04", 90))
        assertEquals(Tickets(3, 40_00, 20_00), tickets(lines, may))
        assertEquals(15_00L, tickets(listOf(spend("2026-05-02", 10), spend("2026-05-03", 20)), may)?.median)
        assertNull(tickets(emptyList(), may))
    }

    @Test fun `rolling average uses only the months before`() {
        val series = listOf(MonthPoint(YearMonth.of(2026, 3), 0, 100_00), MonthPoint(YearMonth.of(2026, 4), 0, 300_00), MonthPoint(may, 0, 999_00))
        assertEquals(200_00L, rollingAverageExpense(series, may, 3))
        assertEquals(300_00L, rollingAverageExpense(series, may, 1))
        assertNull(rollingAverageExpense(series, YearMonth.of(2026, 3), 3))
    }

    @Test fun `shares always add up to one hundred`() {
        assertEquals(100, sharesOf(listOf(1, 1, 1)).sum())
        assertEquals(listOf(50, 30, 20), sharesOf(listOf(50_00, 30_00, 20_00)))
        assertEquals(listOf(0, 0), sharesOf(listOf(0, 0)))
        assertEquals(listOf(100, 0), sharesOf(listOf(10, -5)))
    }

    @Test fun `movers pick the biggest rise and fall`() {
        val changes = listOf(CategoryChange(Category.FOOD, 100, 400), CategoryChange(Category.TRANSPORT, 500, 100), CategoryChange(Category.OTHER, 10, 20))
        val movers = biggestMovers(changes)
        assertEquals(Category.FOOD, movers.rise?.category)
        assertEquals(Category.TRANSPORT, movers.fall?.category)
        assertNull(biggestMovers(emptyList()).rise)
    }

    @Test fun `months saving in a row stop at the first loss`() {
        fun p(m: Int, income: Long, expense: Long) = MonthPoint(YearMonth.of(2026, m), income, expense)
        assertEquals(2, savingMonthsInARow(listOf(p(1, 10, 20), p(2, 10, 5), p(3, 10, 9))))
        assertEquals(0, savingMonthsInARow(listOf(p(1, 10, 5), p(2, 0, 0))))
    }

    @Test fun `best and worst month ignore empty ones`() {
        fun p(m: Int, income: Long, expense: Long) = MonthPoint(YearMonth.of(2026, m), income, expense)
        val e = extremes(listOf(p(1, 100, 50), p(2, 0, 0), p(3, 100, 130)))!!
        assertEquals(1, e.best.month.monthValue)
        assertEquals(3, e.worst.month.monthValue)
        assertNull(extremes(listOf(p(1, 0, 0))))
    }

    @Test fun `spending per day`() {
        assertEquals(10_00, spendingPerDay(100_00, 10))
        assertEquals(0, spendingPerDay(100_00, 0))
        assertEquals(0, spendingPerDay(-5, 3))
    }

    @Test fun `free money after payments`() {
        fun due(euros: Long) = Due(LocalDate.parse("2026-05-10"), Recurring(1, "x", euros * 100, "a", Frequency.MONTHLY, 10, LocalDate.parse("2026-05-10")))
        assertEquals(30_00, freeAfterPayments(100_00, listOf(due(50), due(20))))
        assertEquals(-10_00, freeAfterPayments(10_00, listOf(due(20))))
    }

    @Test fun `payday is the day the biggest income repeats`() {
        val lines = listOf(income("2026-03-28", 1500), income("2026-03-05", 20), income("2026-04-28", 1500), income("2026-05-27", 1500))
        assertEquals(28, usualPayday(lines))
        assertNull(usualPayday(listOf(income("2026-03-28", 1500), income("2026-04-10", 1500))))
        assertNull(usualPayday(emptyList()))
    }

    @Test fun `days to payday wrap to the next month and short months`() {
        assertEquals(0, daysToPayday(28, LocalDate.parse("2026-05-28")))
        assertEquals(3, daysToPayday(28, LocalDate.parse("2026-05-25")))
        assertEquals(13, daysToPayday(10, LocalDate.parse("2026-05-28")))
        // The 31st does not exist in June: it is paid on the 30th.
        assertEquals(1, daysToPayday(31, LocalDate.parse("2026-06-29")))
    }

    @Test fun `round up savings`() {
        val lines = listOf(LedgerLine(-1_250, Category.OTHER, "a", LocalDate.parse("2026-05-02")), LedgerLine(-300, Category.OTHER, "a", LocalDate.parse("2026-05-03")))
        assertEquals(50, roundUpSavings(lines, may))
        assertEquals(1_450, roundUpSavings(lines, may, 10_00))
    }

    @Test fun `split evenly gives the extra cents to the first`() {
        assertEquals(listOf(34L, 33L, 33L), splitEvenly(100, 3))
        assertEquals(100L, splitEvenly(100, 3).sum())
        assertEquals(listOf(0L), splitEvenly(0, 1))
        assertTrue(runCatching { splitEvenly(10, 0) }.isFailure)
    }

    @Test fun `savings grow with interest`() {
        assertEquals(1_200_00, savingsAfter(0, 100_00, 0.0, 12))
        assertTrue(savingsAfter(0, 100_00, 3.0, 12) > 1_200_00)
        assertEquals(500_00, savingsAfter(500_00, 100_00, 5.0, -3))
    }

    @Test fun `months to a target`() {
        assertEquals(0, monthsToTarget(100, 50, 10, 0.0))
        assertEquals(10, monthsToTarget(0, 1_000_00, 100_00, 0.0))
        assertNull(monthsToTarget(0, 1_000_000_00, 1, 0.0))
    }

    @Test fun `inflation shrinks the purchasing power`() {
        assertEquals(100_00, inflationAdjusted(100_00, 3.0, 0))
        assertEquals(97_09, inflationAdjusted(100_00, 3.0, 1))
        assertTrue(inflationAdjusted(100_00, 2.0, 10) < 85_00)
    }

    @Test fun `compact money for chart labels`() {
        assertEquals("999 €", compactMoney(999_00))
        assertEquals("1,2 k €", compactMoney(1_234_00))
        assertEquals("1 k €", compactMoney(1_000_00))
        assertEquals("2,5 M €", compactMoney(2_500_000_00))
        assertEquals("-3 k €", compactMoney(-3_000_00))
        assertEquals("0 €", compactMoney(0))
    }

    @Test fun `ago in human words`() {
        val now = 10_000_000_000L
        assertEquals("hace un momento", ago(now - 30_000, now))
        assertEquals("hace 5 min", ago(now - 5 * 60_000, now))
        assertEquals("hace 2 h", ago(now - 2 * 3_600_000, now))
        assertEquals("ayer", ago(now - 30 * 3_600_000, now))
        assertEquals("hace 4 días", ago(now - 4 * 86_400_000, now))
    }

    @Test fun `plural`() {
        assertEquals("1 movimiento", plural(1, "movimiento", "movimientos"))
        assertEquals("0 movimientos", plural(0, "movimiento", "movimientos"))
    }

    @Test fun `iban masking and check`() {
        assertEquals("•••• 1332", maskIban("ES91 2100 0418 4502 0005 1332"))
        assertEquals("AB", maskIban("AB"))
        assertTrue(isValidIban("ES91 2100 0418 4502 0005 1332"))
        assertTrue(isValidIban("GB82 WEST 1234 5698 7654 32"))
        assertFalse(isValidIban("ES91 2100 0418 4502 0005 1333"))
        assertFalse(isValidIban("ES91 2100"))
        assertFalse(isValidIban(""))
        assertFalse(isValidIban("1234567890123456"))
    }
}
