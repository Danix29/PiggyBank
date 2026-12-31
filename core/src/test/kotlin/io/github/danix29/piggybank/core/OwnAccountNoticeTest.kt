package io.github.danix29.piggybank.core

import org.junit.Assert.assertEquals
import org.junit.Test

class OwnAccountNoticeTest {
    private fun concept(text: String) = (NoticeParser.parse(Notice(Source.B100, "B100", text, 0)) as ParseResult.Movement).parsed.concept

    @Test fun `the account that received the money is not who sent it`() {
        val text = "Has recibido una transferencia de 100,00 € en tu cuenta 0000-0000-**-******0000 en concepto de \"nómina\""
        assertEquals("nómina", concept(text))
        assertEquals("Transferencia", concept("Has recibido una transferencia de 100,00 € en tu cuenta 0000-0000-**-******0000"))
        assertEquals("EMPRESA SL", concept("Has recibido una transferencia de 100,00 € de EMPRESA SL en tu cuenta 0000-**-0000"))
    }
}
