package io.github.danix29.piggybank.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Made-up notices. */
class TemplatesTest {
    private val text = "Nuevo movimiento en tu cuenta: 23,40 € en PANADERIA SOL, a las 10:32"
    private fun range(of: String) = text.indexOf(of).let { it until it + of.length }
    private fun notice(body: String, source: Source = Source.REVOLUT) = Notice(source, "", body, 1_000)

    @Test fun `a marked example reads the next notices of its kind`() {
        val template = Templates.build(Source.REVOLUT, text, range("23,40 €"), range("PANADERIA SOL"), income = false)!!
        val next = Templates.read(template, notice("Nuevo movimiento en tu cuenta: 7,05 € en CAFE LUNA, a las 18:05"))!!
        assertEquals(Money(-705), next.amount)
        assertEquals("CAFE LUNA", next.concept)
        assertTrue(next.confident)
        assertEquals("revolut", next.accountId)
        assertNull("another wording", Templates.read(template, notice("Otra cosa: 7,05 € en CAFE LUNA")))
        assertNull("another app", Templates.read(template, notice("Nuevo movimiento en tu cuenta: 7,05 € en CAFE LUNA, a las 18:05", Source.B100)))
    }

    @Test fun `income templates and amounts without symbol`() {
        val body = "Te han ingresado 1.250,00 por nomina"
        val at = body.indexOf("1.250,00")
        val template = Templates.build(Source.B100, body, at until at + 8, null, income = true)!!
        assertEquals(Money(80_050), Templates.read(template, notice("Te han ingresado 800,50 por nomina", Source.B100))!!.amount)
    }

    @Test fun `the pattern never carries what was typed`() {
        val template = Templates.build(Source.REVOLUT, text, range("23,40 €"), range("PANADERIA SOL"), false)!!
        assertTrue(template.pattern, "23" !in template.pattern && "PANADERIA" !in template.pattern && "10" !in template.pattern)
        assertEquals(
            "Nuevo movimiento en tu cuenta: {importe} en {comercio}, a las #:#",
            Templates.anonymize(text, range("23,40 €"), range("PANADERIA SOL")),
        )
    }

    @Test fun `a whole notice can be shared without numbers`() {
        assertEquals("Compra de {importe} en TIENDA SOL, tarjeta *#, #:# h", Templates.anonymize("Compra de 23,40 € en TIENDA SOL, tarjeta *1234, 10:32 h"))
        assertEquals("sin importes ni números", Templates.anonymize("sin importes ni números"))
    }

    @Test fun `bad marks give no template`() {
        assertNull(Templates.build(Source.B100, text, range("23,40 €"), range("40 € en PANADERIA"), false))
        assertNull(Templates.build(Source.B100, text, 0 until 5, null, false))
        assertNull(Templates.build(Source.B100, text, 500 until 600, null, false))
        assertNull(Templates.build(Source.B100, text, 5 until 5, null, false))
        assertNull(Templates.build(Source.B100, "x".repeat(2_000) + " 1,00", 2_001 until 2_005, null, false))
    }

    @Test fun `a broken pattern or a hostile text does not hang or crash`() {
        assertNull(Templates.read(ReadingTemplate(Source.B100, "([", false), notice("1,00", Source.B100)))
        val template = Templates.build(Source.REVOLUT, text, range("23,40 €"), range("PANADERIA SOL"), false)!!
        val started = System.nanoTime()
        Templates.read(template, notice("Nuevo movimiento en tu cuenta: 1,00 € en " + "a ".repeat(500), Source.REVOLUT))
        assertTrue((System.nanoTime() - started) / 1_000_000 < 1_000)
    }
}
