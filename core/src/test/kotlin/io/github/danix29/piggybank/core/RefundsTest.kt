package io.github.danix29.piggybank.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class RefundsTest {
    private val day = 86_400_000L
    private fun refund(minor: Long, concept: String = "TIENDA SOL", at: Long = 100 * day, account: String? = "b100", kind: Kind = Kind.CARD) =
        Parsed(Source.B100, Money(minor), concept, kind, at, account)

    private val past = listOf(
        Purchase(1, "TIENDA SOL 12", -5_000, "b100", 90 * day), Purchase(2, "TIENDA SOL", -2_000, "b100", 95 * day),
        Purchase(3, "OTRA TIENDA", -9_000, "b100", 99 * day), Purchase(4, "TIENDA SOL", -8_000, "santander", 99 * day),
    )

    @Test fun `a refund goes to the latest purchase of the same shop that can cover it`() {
        assertEquals(2L, matchRefund(refund(2_000), past))
        assertEquals("too much for the latest one", 1L, matchRefund(refund(3_000), past))
        assertNull("more than anything bought", matchRefund(refund(6_000), past))
    }

    @Test fun `what was already given back is not given back twice`() {
        val partly = past.map { if (it.id == 2L) it.copy(refundedMinor = 1_500) else it }
        assertEquals(1L, matchRefund(refund(1_000), partly))
        assertEquals(2L, matchRefund(refund(500), partly))
    }

    @Test fun `the account, the age and the kind have to fit`() {
        assertNull(matchRefund(refund(1_000, account = "revolut"), past))
        assertEquals(4L, matchRefund(refund(1_000, account = "santander"), past))
        assertNull("too old", matchRefund(refund(1_000, at = 300 * day), past))
        assertNull("before the purchase", matchRefund(refund(1_000, at = 10 * day), past))
        assertNull("a transfer is not a refund", matchRefund(refund(1_000, kind = Kind.TRANSFER), past))
        assertNull("an expense is not either", matchRefund(refund(-1_000), past))
        assertNull(matchRefund(refund(1_000, concept = "NADA QUE VER"), past))
    }
}
