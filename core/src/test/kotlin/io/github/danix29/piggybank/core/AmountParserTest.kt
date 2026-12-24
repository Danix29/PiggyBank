package io.github.danix29.piggybank.core

import org.junit.Assert.assertEquals
import org.junit.Test

class AmountParserTest {
    private fun one(text: String) = AmountParser.findAll(text).single()

    @Test fun `dot decimals with currency code`() = assertEquals(Money(6000), one("60.00 EUR"))
    @Test fun `spanish thousands and decimals`() = assertEquals(Money(123456), one("1.234,56 €"))
    @Test fun `symbol before amount`() = assertEquals(Money(500), one("€5"))
    @Test fun `english thousands and decimals`() = assertEquals(Money(123456, "USD"), one("1,234.56 USD"))
    @Test fun `three digits after a separator are thousands`() = assertEquals(Money(150000), one("1.500 €"))
    @Test fun `currency without decimals`() = assertEquals(Money(1200, "JPY"), one("¥1200"))
    @Test fun `negative amount`() = assertEquals(Money(-1230), one("-12,30€"))
    @Test fun `negative sign before symbol`() = assertEquals(Money(-1230), one("-€12.30"))
    @Test fun `single decimal digit`() = assertEquals(Money(1250), one("12,5 €"))
    @Test fun `non breaking space`() = assertEquals(Money(2340), one("23,40 €"))
    @Test fun `millions`() = assertEquals(Money(123456789), one("1.234.567,89 EUR"))
    @Test fun `euros in words`() = assertEquals(Money(1000), one("Has pagado 10 euros"))
    @Test fun `number without currency is not an amount`() =
        assertEquals(emptyList<Money>(), AmountParser.findAll("Tarjeta 1234 el 12.10.2026"))
    @Test fun `several amounts keep their order`() =
        assertEquals(listOf(Money(1000), Money(9000)), AmountParser.findAll("Compra 10,00 € Saldo 90,00 €"))
    @Test fun `absurdly long number does not crash`() =
        assertEquals(emptyList<Money>(), AmountParser.findAll("99999999999999999999999 €"))
}

class AmountGroupingTest {
    private fun one(text: String) = AmountParser.findAll(text).single()

    @Test fun `thousands apart by a space`() {
        assertEquals(Money(1_234_56), one("Cargo de 1 234,56 € en tienda"))
        assertEquals(Money(12_345_00), one("Total 12 345 €"))
        assertEquals(Money(-1_000_00), one("-1 000,00 EUR"))
    }

    @Test fun `thousands apart by an apostrophe`() {
        assertEquals(Money(1_234_50, "CHF"), one("CHF 1'234.50"))
        assertEquals(Money(1_234_50, "CHF"), one("1’234.50 CHF"))
    }

    @Test fun `a number before the amount is not part of it`() {
        assertEquals(listOf(Money(15_00)), AmountParser.findAll("2 pagos de 15 €"))
        assertEquals(listOf(Money(15_00), Money(20_00)), AmountParser.findAll("15 € 20 €"))
        assertEquals(Money(7_50), one("Mesa 12 7,50 €"))
    }
}
