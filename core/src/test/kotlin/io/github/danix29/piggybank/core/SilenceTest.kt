package io.github.danix29.piggybank.core

import org.junit.Assert.assertEquals
import org.junit.Test

class SilenceTest {
    private val day = 86_400_000L
    private val now = 100 * day

    @Test fun `only an app that was talking and stopped is reported`() {
        val heard = mapOf(
            Source.B100 to (now - 40 * day to 12), Source.SANTANDER to (now - 3 * day to 30), Source.REVOLUT to (now - 60 * day to 2),
            Source.GOOGLE_WALLET to (now - 90 * day to 50), Source.ING to (now - 21 * day to 3), Source.BBVA to (now + day to 9),
        )
        val all = Source.entries.toSet()
        assertEquals(listOf(Silent(Source.B100, 40), Silent(Source.ING, 21)), silentSources(heard, all, now))
        assertEquals("an app that is turned off is not a problem", listOf(Silent(Source.ING, 21)), silentSources(heard, all - Source.B100, now))
        assertEquals(emptyList<Silent>(), silentSources(emptyMap(), all, now))
    }
}
