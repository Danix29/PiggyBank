package io.github.danix29.piggybank.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** All texts here are synthetic. */
class NoticeParserTest {
    private fun parse(source: Source, text: String, title: String = "") =
        NoticeParser.parse(Notice(source, title, text, 1_000L))

    private fun movement(source: Source, text: String, title: String = "") =
        (parse(source, text, title) as ParseResult.Movement).parsed

    @Test fun `received bizum is income with its reason`() {
        val m = movement(Source.B100, "Bizum: A B.C. le ha enviado 25.00 EUR por cena", "b100 - bizum")
        assertEquals(Money(2500), m.amount)
        assertEquals(Kind.BIZUM, m.kind)
        assertEquals("Bizum de A B.C. - cena", m.concept)
        assertEquals("b100", m.accountId)
        assertTrue(m.confident)
    }

    @Test fun `sent bizum is an expense`() {
        val m = movement(Source.B100, "Bizum: ha enviado 12.50 EUR a A B.C. por entradas")
        assertEquals(Money(-1250), m.amount)
        assertEquals(Kind.BIZUM, m.kind)
        assertEquals("Bizum a A B.C. - entradas", m.concept)
    }

    @Test fun `card purchase keeps merchant and last digits`() {
        val m = movement(Source.SANTANDER, "Compra de 23,40 € en SUPER EJEMPLO con tu tarjeta *1234")
        assertEquals(Money(-2340), m.amount)
        assertEquals("SUPER EJEMPLO", m.concept)
        assertEquals("1234", m.cardLast4)
        assertEquals(Kind.CARD, m.kind)
        assertTrue(m.confident)
    }

    @Test fun `longer card endings keep only the last four digits`() =
        assertEquals("5678", movement(Source.SANTANDER, "Compra de 3,00 € en TIENDA, Tarj. :*345678").cardLast4)

    @Test fun `balance after the purchase is not the amount`() =
        assertEquals(Money(-1000), movement(Source.SANTANDER, "Compra 10,00 € en TIENDA. Saldo 90,00 €").amount)

    @Test fun `wallet puts the merchant in the title`() {
        val m = movement(Source.GOOGLE_WALLET, "23,40 € con Visa ••1234", "SUPER EJEMPLO")
        assertEquals(Money(-2340), m.amount)
        assertEquals("SUPER EJEMPLO", m.concept)
        assertEquals("1234", m.cardLast4)
        assertNull(m.accountId)
    }

    @Test fun `wallet with a generic title has no merchant`() =
        assertEquals("", movement(Source.GOOGLE_WALLET, "23,40 € con Visa ••1234", "Google Wallet").concept)

    @Test fun `refund is income`() {
        val m = movement(Source.REVOLUT, "Devolución de 15,00 € de TIENDA")
        assertEquals(Money(1500), m.amount)
        assertEquals(Kind.CARD, m.kind)
    }

    @Test fun `received transfer is income`() {
        val m = movement(Source.SANTANDER, "Has recibido una transferencia de 800,00 € de EMPRESA")
        assertEquals(Money(80000), m.amount)
        assertEquals(Kind.TRANSFER, m.kind)
    }

    @Test fun `direct debit is an expense`() =
        assertEquals(Money(-3000), movement(Source.SANTANDER, "Recibo de GIMNASIO por 30,00 € cargado").amount)

    @Test fun `signed amount decides when there is no verb`() {
        val m = movement(Source.REVOLUT, "-4,50 €", "CAFETERIA")
        assertEquals(Money(-450), m.amount)
        assertEquals("CAFETERIA", m.concept)
    }

    @Test fun `unknown wording needs review`() =
        assertFalse(movement(Source.MYINVESTOR, "Novedad en tu cuenta: 50,00 €").confident)

    @Test fun `declined payments codes and ads are ignored`() {
        listOf(
            "Compra denegada de 20,00 € en TIENDA",
            "Operación rechazada: 20,00 €",
            "Tu código de verificación es 123456 para 20,00 €",
            "Consigue hasta 50 € invitando a un amigo",
            "Autoriza la compra de 20,00 € en TIENDA",
        ).forEach { assertTrue(it, parse(Source.SANTANDER, it) is ParseResult.Ignored) }
    }

    @Test fun `text without amount is unrecognized`() =
        assertEquals(ParseResult.Unrecognized, parse(Source.B100, "Tienes un aviso nuevo"))
}
