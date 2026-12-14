package io.github.danix29.piggybank

import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = NoticeListenerTest.QuietApp::class)
class SettingsTest {
    private val app = ApplicationProvider.getApplicationContext<PiggyApp>()

    @Test fun `the news appear once per version and never on the first start`() {
        assertFalse(app.settings.isNewVersion(5))
        assertFalse(app.settings.isNewVersion(5))
        assertTrue(app.settings.isNewVersion(6))
        assertFalse(app.settings.isNewVersion(6))
    }

    @Test fun `new preferences are kept and the discreet mode reaches the amounts`() {
        app.settings.change { it.copy(lockAfterSec = 300, wifiOnly = true, beta = true, hideAmountsInAlerts = true, discreet = true) }
        assertEquals(Discreet.MASK, formatMoney(12_345))
        assertEquals("••", io.github.danix29.piggybank.ui.compactEuros(12_345))
        app.settings.change { it.copy(discreet = false) }
        assertEquals("123,45 €", formatMoney(12_345).replace('\u00a0', ' '))
        val loaded = Settings(app).preferences.value
        assertEquals(listOf(300, true, true, true, false), listOf(loaded.lockAfterSec, loaded.wifiOnly, loaded.beta, loaded.hideAmountsInAlerts, loaded.discreet))
        app.settings.change { it.copy(lockAfterSec = 7) }
        assertEquals("a value that is not a choice goes back to the default", 60, Settings(app).preferences.value.lockAfterSec)
    }
}
