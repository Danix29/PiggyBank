package io.github.danix29.piggybank.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Made-up figures. */
class Phase5CoreTest {
    private val d0 = 20_000L

    @Test fun `xirr of a single contribution that grew ten percent in a year`() {
        val rate = xirr(listOf(Flow(d0, -100_000)), d0 + 365, 110_000)!!
        assertEquals(0.10, rate, 0.0005)
    }

    @Test fun `xirr weighs dates, not only totals`() {
        val early = xirr(listOf(Flow(d0, -50_000), Flow(d0 + 30, -50_000)), d0 + 365, 110_000)!!
        val late = xirr(listOf(Flow(d0, -50_000), Flow(d0 + 330, -50_000)), d0 + 365, 110_000)!!
        assertTrue("the later money earned the same sum in less time", late > early)
    }

    @Test fun `xirr declines to answer when there is nothing to say`() {
        assertNull("one way only", xirr(listOf(Flow(d0, -100)), d0 + 400, -5))
        assertNull("too short", xirr(listOf(Flow(d0, -100_000)), d0 + 10, 101_000))
        assertNull("no contributions", xirr(emptyList(), d0 + 400, 100))
        assertNotNull(xirr(listOf(Flow(d0, -100_000)), d0 + 365, 50_000))
        assertTrue(xirr(listOf(Flow(d0, -100_000)), d0 + 365, 50_000)!! < -0.4)
    }

    @Test fun `modified dietz weights by time invested`() {
        val r = modifiedDietz(listOf(Flow(d0, -100_000)), d0, d0 + 100, 110_000)!!
        assertEquals(0.10, r, 0.0001)
        val half = modifiedDietz(listOf(Flow(d0 + 50, -100_000)), d0, d0 + 100, 110_000)!!
        assertEquals(0.20, half, 0.0001)
        assertNull(modifiedDietz(emptyList(), d0, d0 + 100, 5))
    }

    @Test fun `the same contributions in an index`() {
        val history = listOf(DayPrice(d0 - 5, 100.0), DayPrice(d0 + 100, 110.0), DayPrice(d0 + 200, 121.0))
        val value = indexValueMinor(listOf(Flow(d0, -100_000), Flow(d0 + 100, -110_000)), history, 121.0)!!
        assertEquals(242_000L, value)
        assertNull(indexValueMinor(listOf(Flow(d0, -100)), emptyList(), 10.0))
        assertNull(indexValueMinor(listOf(Flow(d0, -100)), history, 0.0))
    }

    @Test fun `units from historic closes`() {
        val history = listOf(DayPrice(d0, 10.0), DayPrice(d0 + 30, 20.0))
        assertEquals(15.0, unitsFromHistory(listOf(Flow(d0 + 1, -5_000), Flow(d0 + 31, -20_000)), history)!!, 1e-9)
        assertEquals("before the first close uses the first", 5.0, unitsFromHistory(listOf(Flow(d0 - 9, -5_000)), history)!!, 1e-9)
        assertNull(unitsFromHistory(emptyList(), history))
    }

    @Test fun `rebalancing shows what to move`() {
        val slices = listOf(Slice("Fondo", 60_000), Slice("Cripto", 10_000), Slice("Liquidez", 30_000))
        val result = rebalance(slices, mapOf("Fondo" to 50.0, "Cripto" to 10.0, "Liquidez" to 40.0))
        assertEquals(listOf("Fondo", "Liquidez", "Cripto"), result.map { it.label }.let { listOf(it[0], it[1], it[2]) })
        assertEquals(-10_000L, result.first { it.label == "Fondo" }.moveMinor)
        assertEquals(10_000L, result.first { it.label == "Liquidez" }.moveMinor)
        assertEquals(0L, result.first { it.label == "Cripto" }.moveMinor)
        assertEquals(60.0, result.first { it.label == "Fondo" }.currentPct, 1e-9)
        assertTrue(rebalance(emptyList(), mapOf("a" to 1.0)).isEmpty())
        assertEquals("no target, left out", 3, rebalance(slices, mapOf("Fondo" to 50.0, "Cripto" to 10.0, "Liquidez" to 40.0)).size)
        assertEquals(1, rebalance(slices, mapOf("Fondo" to 50.0)).size)
        assertEquals(3, rebalance(slices, mapOf("Fondo" to 50.0), strict = true).size)
    }

    @Test fun `realized gain of a sale`() {
        assertEquals(5_000L, realizedGain(100_000, 0.5, 55_000))
        assertEquals(-20_000L, realizedGain(100_000, 1.0, 80_000))
        assertNull(realizedGain(100_000, 0.0, 10))
        assertNull(realizedGain(100_000, 1.5, 10))
        assertNull(realizedGain(100_000, Double.NaN, 10))
    }

    @Test fun `a hand typed value goes stale after thirty days`() {
        val day = 86_400_000L
        assertTrue(isManualStale(false, 1_000, 1_000 + 31 * day))
        assertTrue(!isManualStale(false, 1_000, 1_000 + 30 * day))
        assertTrue("a quoted asset never", !isManualStale(true, 1_000, 1_000 + 99 * day))
        assertTrue("never typed", !isManualStale(false, 0, 99 * day))
    }

    @Test fun `ranges of the chart`() {
        val points = (0L..400L).map { WorthPoint(20_000 + it, it) }
        val today = 20_400L
        assertEquals(93, withinSpan(points, Span.M3, today).size)
        assertEquals(367, withinSpan(points, Span.Y1, today).size)
        assertEquals(401, withinSpan(points, Span.ALL, today).size)
    }
}
