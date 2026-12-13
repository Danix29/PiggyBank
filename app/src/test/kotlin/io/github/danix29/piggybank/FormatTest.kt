package io.github.danix29.piggybank

import io.github.danix29.piggybank.ui.compactEuros
import io.github.danix29.piggybank.ui.parseTypedDate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.LocalDate

class FormatTest {
    @Test fun `compact amounts`() {
        val expected = mapOf(
            0L to "0", 150L to "1,5", 990L to "9,9", 999L to "10", 2_340L to "23", -4_600L to "-46", 99_960L to "1k",
            100_000L to "1k", 124_000L to "1,2k", -1_500_000L to "-15k", 1_000_000L to "10k",
        )
        expected.forEach { (minor, text) -> assertEquals(text, compactEuros(minor)) }
    }

    @Test fun `money is the same from any thread`() {
        val expected = listOf("-12,34\u00a0€", "0,05\u00a0€", "1.234.567,89\u00a0€")
        val amounts = listOf(-1_234L, 5L, 123_456_789L)
        assertEquals(expected, amounts.map { formatMoney(it) })
        assertEquals("yen have no decimals", "1200", formatMoney(1_200, "JPY").filter(Char::isDigit))
        assertEquals("700 ???", formatMoney(700, "???"))
        val results = java.util.concurrent.ConcurrentLinkedQueue<List<String>>()
        (1..8).map { kotlin.concurrent.thread { repeat(200) { results += amounts.map { formatMoney(it) } } } }.forEach { it.join() }
        assertEquals(setOf(expected), results.toSet())
    }

    @Test fun `typed amounts and dates`() {
        assertEquals(123_456L, parseTypedAmount("1.234,56"))
        assertNull(parseTypedAmount("12 y pico"))
        assertNull(parseTypedAmount("-5"))
        assertEquals(LocalDate.of(2026, 2, 28), parseTypedDate("28/2/2026"))
        assertNull(parseTypedDate("30/02/2026"))
    }
}
