package io.github.danix29.piggybank.core

import org.junit.Assert.assertEquals
import org.junit.Test

class ReimbursementTest {
    private val day = 86_400_000L
    private fun purchase(id: Long, concept: String, minor: Long, at: Long, refunded: Long = 0) = Purchase(id, concept, minor, "b100", at * day, refunded)

    @Test fun `expenses that share a word come first, then the closest in time`() {
        val past = listOf(purchase(1, "Cine Oeste", -3_000, 99), purchase(2, "Tienda Funda", -3_000, 80), purchase(3, "Mercado", -3_000, 90))
        assertEquals(listOf(2L, 1L, 3L), reimbursementCandidates(700, 100 * day, "funda de Ana", past).map { it.id })
    }

    @Test fun `only expenses with that much left and near enough are offered`() {
        val past = listOf(
            purchase(1, "a", -500, 100), purchase(2, "b", -3_000, 100, refunded = 2_500), purchase(3, "c", -3_000, 30),
            purchase(4, "d", -3_000, 110), purchase(5, "e", 3_000, 100), purchase(6, "f", -3_000, 103),
        )
        assertEquals(listOf(6L), reimbursementCandidates(700, 100 * day, "", past).map { it.id })
    }
}
