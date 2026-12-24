package io.github.danix29.piggybank.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SearchQueryTest {
    @Test fun `plain words are folded`() = assertEquals(listOf("cafe", "nandu"), parseSearch("CAFÉ Ñandú").words)

    @Test fun `quotes keep a phrase together`() {
        val q = parseSearch("""pago "bar de la esquina" hoy""")
        assertEquals(listOf("pago", "bar de la esquina", "hoy"), q.words)
        assertTrue(q.accepts("pago en bar de la esquina de hoy"))
        assertFalse(q.accepts("pago en bar esquina de la hoy"))
    }

    @Test fun `an open quote runs to the end`() = assertEquals(listOf("bar de la"), parseSearch("\"bar de la").words)

    @Test fun `a minus leaves out what contains the word`() {
        val q = parseSearch("cafe -leche")
        assertEquals(listOf("leche"), q.excluded)
        assertTrue(q.accepts("cafe solo"))
        assertFalse(q.accepts("cafe con leche"))
    }

    @Test fun `a minus before a number or alone is part of the search`() {
        assertEquals(listOf("-12,50", "-"), parseSearch("-12,50 -").words)
        assertTrue(parseSearch("-12,50").excluded.isEmpty())
    }

    @Test fun `amount limits are read in euros with comma or dot`() {
        val q = parseSearch(">50 <120,5")
        assertEquals(50_00L, q.minMinor)
        assertEquals(120_50L, q.maxMinor)
        assertTrue(q.acceptsAmount(50_00))
        assertTrue(q.acceptsAmount(120_50))
        assertFalse(q.acceptsAmount(49_99))
        assertFalse(q.acceptsAmount(120_51))
        assertTrue(q.words.isEmpty())
    }

    @Test fun `the strictest limit wins and a quoted limit is just text`() {
        val q = parseSearch(">10 >=30 <100 <=60")
        assertEquals(30_00L, q.minMinor)
        assertEquals(60_00L, q.maxMinor)
        assertEquals(listOf(">10"), parseSearch("\">10\"").words)
    }

    @Test fun `empty and blank queries are empty`() {
        assertTrue(parseSearch("").isEmpty)
        assertTrue(parseSearch("   ").isEmpty)
        assertNull(parseSearch("hola").minMinor)
        assertFalse(parseSearch("hola").isEmpty)
    }
}

class CalcExtendedTest {
    @Test fun `parentheses change the order`() {
        assertEquals(60_00L, Calc.evalMinor("(12+8)*3"))
        assertEquals(32_00L, Calc.evalMinor("12+(8*3)+(-4)"))
        assertEquals(5_00L, Calc.evalMinor("((2+3))"))
    }

    @Test fun `a unary minus is allowed after an operator or a parenthesis`() {
        assertEquals(-2_00L, Calc.evalMinor("-5+3"))
        assertEquals(8_00L, Calc.evalMinor("5--3"))
        assertEquals(-6_00L, Calc.evalMinor("2*(-3)"))
    }

    @Test fun `a percentage after plus or minus is a share of the left side`() {
        assertEquals(55_00L, Calc.evalMinor("50+10%"))
        assertEquals(180_00L, Calc.evalMinor("200-10%"))
        assertEquals(20_00L, Calc.evalMinor("80*25%"))
        assertEquals(50L, Calc.evalMinor("50%"))
        assertEquals(60_50L, Calc.evalMinor("(50+10%)+10%"))
    }

    @Test fun `unbalanced or runaway expressions are not an amount`() {
        assertNull(Calc.evalMinor("(1+2"))
        assertNull(Calc.evalMinor("1+2)"))
        assertNull(Calc.evalMinor("()"))
        assertNull(Calc.evalMinor("((((((((((1))))))))))"))
        assertNull(Calc.evalMinor("5%%"))
        assertNull(Calc.evalMinor("%5"))
    }

    @Test fun `the amount field treats them as operations`() {
        assertTrue(Calc.isOperation("(1+2)"))
        assertTrue(Calc.isOperation("200-10%"))
        assertFalse(Calc.isOperation("-12,50"))
        assertFalse(Calc.isOperation("12,50"))
    }
}

class RunawayTemplateTest {
    @Test fun `a pattern that backtracks without end gives up quickly and reads nothing`() {
        val template = ReadingTemplate(Source.B100, "^(?<amount>(a+)+)$", income = false)
        val started = System.nanoTime()
        val read = Templates.read(template, Notice(Source.B100, "t", "a".repeat(40) + "b", 0))
        assertNull(read)
        assertTrue("took ${(System.nanoTime() - started) / 1_000_000} ms", (System.nanoTime() - started) < 2_000_000_000L)
    }

    @Test fun `a normal pattern still reads its notice`() {
        val template = Templates.build(Source.B100, "Pago de 12,50 € en Tienda Ejemplo", 8..14, 18..32, income = false)!!
        val read = Templates.read(template, Notice(Source.B100, "t", "Pago de 7,25 € en Otro Sitio", 5))!!
        assertEquals(-7_25L, read.amount.minor)
        assertEquals("Otro Sitio", read.concept)
    }
}
