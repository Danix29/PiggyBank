package io.github.danix29.piggybank.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class RemembersKeysTest {
    @Test fun `the key of a shop is the same the second time and after many other ones`() {
        val first = merchantKey("MERCADONA S.A. 0123 Madrid")
        repeat(2_000) { merchantKey("Tienda número $it de prueba") }
        assertEquals(first, merchantKey("MERCADONA S.A. 0123 Madrid"))
        assertEquals("mercadona madrid", first)
    }

    @Test fun `an alias made from keys is the same as one made from names`() {
        assertEquals(Alias.of("Café Ñandú 12", "Bar Zeta SL"), Alias.ofKeys(merchantKey("Café Ñandú 12"), merchantKey("Bar Zeta SL")))
        assertEquals(Alias.of("a b", "c d"), Alias.of("c d", "a b"))
    }

    @Test fun `likeness still uses the aliases the user confirmed`() {
        val aliases = setOf(Alias.of("Panadería Sol", "Horno Luna"))
        assertEquals(Likeness.SAME, likeness("Horno Luna 7", "PANADERIA SOL", aliases))
        assertEquals(Likeness.DIFFERENT, likeness("Horno Luna 7", "Gasolinera Norte"))
        assertTrue(likeness("", "x") == Likeness.UNKNOWN)
    }
}
