package io.github.danix29.piggybank

import android.view.WindowManager
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.util.concurrent.TimeUnit

@RunWith(RobolectricTestRunner::class)
@Config(application = NoticeListenerTest.QuietApp::class)
class MainActivityTest {
    private val app = ApplicationProvider.getApplicationContext<PiggyApp>()

    private fun leave(lock: Boolean, seconds: Long, comeBack: Boolean = false): MainActivity {
        app.settings.change { it.copy(lock = lock) }
        val controller = Robolectric.buildActivity(MainActivity::class.java).setup()
        val secure = controller.get().window.attributes.flags and WindowManager.LayoutParams.FLAG_SECURE != 0
        assertFalse("screenshots stay possible", secure)
        controller.pause().stop()
        if (comeBack) controller.restart().resume()
        shadowOf(app.mainLooper).idleFor(seconds, TimeUnit.SECONDS)
        return controller.get()
    }

    @Test fun `a locked app frees its screen after a minute away`() {
        assertFalse(leave(lock = true, seconds = 59).isFinishing)
        assertTrue(leave(lock = true, seconds = 61).isFinishing)
    }

    @Test fun `coming back in time keeps it`() = assertFalse(leave(lock = true, seconds = 120, comeBack = true).isFinishing)

    @Test @Config(sdk = [31]) fun `android 12 can only hide the recent apps preview by blocking captures`() {
        app.settings.change { it.copy(lock = true) }
        val flags = Robolectric.buildActivity(MainActivity::class.java).setup().get().window.attributes.flags
        assertTrue(flags and WindowManager.LayoutParams.FLAG_SECURE != 0)
    }

    @Test fun `without lock nothing is lost`() = assertFalse(leave(lock = false, seconds = 600).isFinishing)
}
