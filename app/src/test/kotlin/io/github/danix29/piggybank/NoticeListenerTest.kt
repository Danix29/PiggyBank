package io.github.danix29.piggybank

import android.app.Notification
import android.os.Process
import android.service.notification.StatusBarNotification
import androidx.test.core.app.ApplicationProvider
import io.github.danix29.piggybank.capture.NoticeListener
import io.github.danix29.piggybank.core.Source
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Same path as on the phone: Android delivers a notification and the ledger ends up with a movement. */
@RunWith(RobolectricTestRunner::class)
@Config(application = NoticeListenerTest.QuietApp::class)
class NoticeListenerTest {
    /** The real application without background jobs. */
    class QuietApp : PiggyApp() {
        override fun startBackgroundWork() = Unit
    }

    private val app = ApplicationProvider.getApplicationContext<QuietApp>()
    private val dao get() = app.database.dao()
    private lateinit var listener: NoticeListener

    @Before fun start() {
        listener = Robolectric.setupService(NoticeListener::class.java)
    }

    private fun post(packageName: String, title: String, text: String, at: Long, id: Int = 1) {
        val notification = Notification.Builder(app, "test").setContentTitle(title).setContentText(text).setWhen(at).build()
        listener.onNotificationPosted(
            StatusBarNotification(packageName, packageName, id, null, 10_001, 0, 0, notification, Process.myUserHandle(), at),
        )
    }

    private suspend fun waitUntil(check: suspend () -> Boolean) = withTimeout(5_000) { while (!check()) delay(20) }

    @Test fun `wallet and bank notifications end as one movement`() = runBlocking {
        val at = System.currentTimeMillis()
        post(Source.GOOGLE_WALLET.packageName, "TIENDA EJEMPLO", "12,00 € con Visa ••1234", at)
        post(Source.B100.packageName, "b100", "Compra de 12.00 EUR en TIENDA EJEMPLO con tu tarjeta *1234", at + 5_000)
        waitUntil { dao.movements().singleOrNull()?.accountId == "b100" }
        assertEquals(-1_200, dao.movements().single().amountMinor)
    }

    @Test fun `other apps and disabled banks are never stored`() = runBlocking {
        app.settings.change { it.copy(sources = setOf(Source.B100)) }
        val at = System.currentTimeMillis()
        post("com.whatsapp", "Ana", "Te debo 20,00 €", at)
        post(Source.REVOLUT.packageName, "TIENDA", "-20,00 €", at)
        post(Source.B100.packageName, "b100", "Compra de 1.00 EUR en TIENDA", at)
        waitUntil { dao.movements().isNotEmpty() }
        assertEquals(1, dao.movements().size)
        assertTrue(dao.noticesByKey("whatsapp").isEmpty())
        assertEquals(-100, dao.movements().single().amountMinor)
    }
}
