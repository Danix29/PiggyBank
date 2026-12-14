package io.github.danix29.piggybank.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class InvestmentsTest {
    private fun holding(units: Double = 0.0, invested: Long = 0, price: Double? = null, symbol: String? = "X", day: Double? = null, manual: Long? = null, type: AssetType = AssetType.FUND) =
        Holding(type, symbol, units, invested, price, day, manual)

    @Test fun `value and gain come from units and price`() {
        val fund = holding(units = 12.3456, invested = 100_000, price = 100.0)
        assertEquals(123_456L, fund.currentValueMinor)
        assertEquals(23_456L, fund.gainMinor)
        assertEquals(23.456, fund.gainPct!!, 1e-9)
        val coin = holding(units = 0.004512, invested = 20_000, price = 44_280.16, type = AssetType.CRYPTO)
        assertEquals(19_979L, coin.currentValueMinor)
        assertEquals(-21L, coin.gainMinor)
    }

    @Test fun `without a price it is worth what was paid or what the user says`() {
        assertEquals(5_000L, holding(invested = 5_000).currentValueMinor)
        assertEquals(0L, holding(invested = 5_000).gainMinor)
        assertEquals(6_000L, holding(invested = 5_000, symbol = null, manual = 6_000).currentValueMinor)
        listOf(Double.NaN, Double.POSITIVE_INFINITY, -1.0, 0.0).forEach { assertEquals(5_000L, holding(units = 1.0, invested = 5_000, price = it).currentValueMinor) }
    }

    @Test fun `an unknown cost is not a gain`() {
        assertNull(holding(units = 1.0, price = 100.0).gainMinor)
        assertNull(portfolioOf(listOf(holding(units = 1.0, price = 100.0))).gainPct)
        val both = portfolioOf(listOf(holding(units = 1.0, price = 100.0), holding(units = 1.0, invested = 5_000, price = 60.0)))
        assertEquals(16_000L, both.valueMinor)
        assertEquals(1_000L, both.gainMinor)
        assertEquals(20.0, both.gainPct!!, 1e-9)
    }

    @Test fun `change of the day is measured against yesterday`() {
        assertEquals(1_000L, holding(units = 1.0, price = 110.0, day = 10.0).dayChangeMinor)
        assertEquals(-1_000L, portfolioOf(listOf(holding(units = 1.0, price = 90.0, day = -10.0), holding(invested = 5))).dayChangeMinor)
        assertNull(portfolioOf(listOf(holding(invested = 5))).dayChangeMinor)
    }

    @Test fun `net worth adds balances and investments`() {
        val portfolio = portfolioOf(listOf(holding(units = 2.0, price = 50.0)))
        assertEquals(10_500L, netWorth(mapOf("a" to 1_000L, "debt" to -500L), portfolio))
        assertEquals(0L, netWorth(emptyMap(), portfolioOf(emptyList())))
    }

    @Test fun `units are estimated from the money`() {
        assertEquals(0.5, estimateUnits(5_000, 100.0)!!, 1e-12)
        assertEquals(-0.5, estimateUnits(-5_000, 100.0)!!, 1e-12)
        listOf(null, 0.0, -3.0, Double.NaN).forEach { assertNull(estimateUnits(5_000, it)) }
    }

    @Test fun `isin is told from other references`() {
        assertEquals("IE00B03HD191", findIsin("Suscripción IE00B03HD191 fondo"))
        assertEquals("US0378331005", findIsin("compra us0378331005"))
        listOf("IE00B03HD192", "REF123456789", "ES1234567890", "IE00B03HD1910", "").forEach { assertNull(it, findIsin(it)) }
    }

    private val assets = listOf(
        AssetName(1, "Fondo Mundo", "IE00B03HD191", "myinvestor"), AssetName(2, "Fondo Europa", null, "myinvestor"), AssetName(3, "Fondo Mundo", null, "revolut"),
    )

    @Test fun `contributions find their asset`() {
        val rules = listOf(AssetRule("myinvestor", "aportacion periodica", 2))
        assertEquals("isin wins over the rule", 1L, matchAsset("Aportación periódica IE00B03HD191", "b100", assets, rules))
        assertEquals(2L, matchAsset("APORTACIÓN PERIÓDICA 12", "myinvestor", assets, rules))
        assertEquals("the bank adds its own words", 2L, matchAsset("Aportación periódica Plan Ejemplo", "myinvestor", assets, rules))
        val twice = assets + AssetName(5, "Otra cartera", "IE00B03HD191", "revolut")
        assertEquals("each portfolio has its own", 5L, matchAsset("IE00B03HD191", "revolut", twice, emptyList()))
        assertNull("rules belong to one account", matchAsset("Aportación periódica", "revolut", assets, rules))
        assertEquals(1L, matchAsset("Compra FONDO MUNDO", "myinvestor", assets, emptyList()))
        assertNull("unknown isin is another fund, whatever its name", matchAsset("Fondo Mundo US0378331005", "myinvestor", assets, emptyList()))
        assertNull(matchAsset("Fondo Mundo", null, assets, emptyList()))
        assertNull("two with the same name", matchAsset("Fondo Mundo", "myinvestor", assets + AssetName(4, "Fondo Mundo", null, "myinvestor"), emptyList()))
    }

    @Test fun `each type has its own pause`() {
        val minute = 60_000L
        assertFalse(isQuoteDue(AssetType.ETF_STOCK, priceAt = 0, now = 4 * minute))
        assertTrue(isQuoteDue(AssetType.CRYPTO, priceAt = 0, now = 5 * minute))
        assertFalse(isQuoteDue(AssetType.FUND, priceAt = 0, now = 5 * 60 * minute))
        assertTrue(isQuoteDue(AssetType.FUND, priceAt = 0, now = 6 * 60 * minute))
        assertFalse(isQuoteDue(AssetType.PENSION, priceAt = 0, now = System.currentTimeMillis()))
        assertTrue("clock moved back", isQuoteDue(AssetType.FUND, priceAt = 10, now = 5))
    }

    @Test fun `typed units keep their decimals`() {
        assertEquals(mapOf("0,004512" to 0.004512, "12.3456" to 12.3456, "1.234,5" to 1234.5, "1,234.5" to 1234.5, "7" to 7.0), listOf("0,004512", "12.3456", "1.234,5", "1,234.5", "7").associateWith { parseUnits(it) })
        listOf("", "abc", "-1", "0", "1,2,3", "1e5", "9".repeat(400)).forEach { assertNull(it, parseUnits(it)) }
    }
}
