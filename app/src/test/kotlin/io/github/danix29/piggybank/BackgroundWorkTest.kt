package io.github.danix29.piggybank

import androidx.test.core.app.ApplicationProvider
import io.github.danix29.piggybank.capture.NoticeListener
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = NoticeListenerTest.QuietApp::class)
class BackgroundWorkTest {
    private val app = ApplicationProvider.getApplicationContext<PiggyApp>()
    private val day = 86_400_000L

    @Test fun `the daily check only does what is needed`() {
        val hints = app.hints
        hints.hasPendingNotices = false
        hints.hasPendingOutbox = false
        hints.hasPlans = false
        hints.markPurged(10 * day)
        assertFalse("nothing to do, so the database stays closed", hints.dailyWork(12 * day).any)
        hints.hasPlans = true
        assertEquals(DailyWork(notices = false, purge = false, alerts = true, sync = false), hints.dailyWork(12 * day))
        assertTrue("a week later the old notices are cleaned", hints.dailyWork(17 * day).purge)
        hints.markPurged(17 * day)
        assertFalse(hints.dailyWork(18 * day).purge)
        assertTrue("a clock moved back does not stop the cleaning", hints.dailyWork(5 * day).purge)
    }

    @Test fun `the reader can be switched off and on`() {
        assertTrue(NoticeListener.isEnabled(app))
        NoticeListener.setEnabled(app, false)
        assertFalse(NoticeListener.isEnabled(app))
        NoticeListener.setEnabled(app, true)
        assertTrue(NoticeListener.isEnabled(app))
    }
}
