package io.github.danix29.piggybank.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class Phase7CoreTest {
    @Test fun `layout starts in the default order with everything visible`() {
        val layout = HomeLayout.of(null, null)
        assertEquals(HomeBlock.entries, layout.visible)
    }

    @Test fun `saved layout ignores unknown and repeated blocks and keeps the forgotten ones`() {
        val layout = HomeLayout.of("balances,nada,balances,reviews", "invest,otra")
        assertEquals(listOf(HomeBlock.BALANCES, HomeBlock.REVIEWS, HomeBlock.UPCOMING, HomeBlock.INVEST, HomeBlock.BREAKDOWN), layout.order)
        assertFalse(HomeBlock.INVEST in layout.visible)
        assertEquals(layout, HomeLayout.of(layout.orderSetting(), layout.hiddenSetting()))
    }

    @Test fun `moving stays inside the list and toggling twice restores`() {
        val layout = HomeLayout.of(null, null)
        assertEquals(layout, layout.move(HomeBlock.REVIEWS, -1))
        assertEquals(layout, layout.move(HomeBlock.BALANCES, 1))
        assertEquals(HomeBlock.REVIEWS, layout.move(HomeBlock.REVIEWS, 1).order[1])
        assertEquals(layout, layout.toggle(HomeBlock.BALANCES).toggle(HomeBlock.BALANCES))
    }

    @Test fun `search ignores accents and needs every word`() {
        assertTrue(matchesSearch("copia seguridad", "Copia de seguridad", "backup"))
        assertTrue(matchesSearch("SEGURIDAD", "Copia de seguridad"))
        assertTrue(matchesSearch("categorias", "Categorías"))
        assertFalse(matchesSearch("copia hoja", "Copia de seguridad"))
        assertTrue(matchesSearch("   ", "lo que sea"))
    }
}
