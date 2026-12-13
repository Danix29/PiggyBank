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

    private fun post(packageName: String, title: String, text: String, at: Long, id: Int = 1, flags: Int = 0) {
        val notification = Notification.Builder(app, "test").setContentTitle(title).setContentText(text).setWhen(at).build()
        notification.flags = notification.flags or flags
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

    @Test fun `group summaries and ongoing notices are dropped`() = runBlocking {
        val at = System.currentTimeMillis()
        val bank = Source.B100.packageName
        post(bank, "b100", "Compra de 2.00 EUR en TIENDA", at, id = 1, flags = Notification.FLAG_GROUP_SUMMARY)
        post(bank, "b100", "Compra de 3.00 EUR en TIENDA", at, id = 2, flags = Notification.FLAG_ONGOING_EVENT)
        post(bank, "b100", "Compra de 1.00 EUR en TIENDA", at, id = 3)
        waitUntil { dao.movements().isNotEmpty() }
        assertEquals(listOf(-100L), dao.movements().map { it.amountMinor })
    }

    @Test fun `disabled apps are dropped without opening their content`() {
        app.settings.change { it.copy(sources = setOf(Source.B100)) }
        // Reading the extras of this notification fails, so the test only passes if nobody does.
        val sealed = Notification().apply { extras = null }
        listOf(Source.REVOLUT.packageName, "com.whatsapp").forEach { name ->
            listener.onNotificationPosted(StatusBarNotification(name, name, 1, null, 10_001, 0, 0, sealed, Process.myUserHandle(), 1))
        }
    }

    @Test fun `huge texts are cut before being stored`() = runBlocking {
        post(Source.B100.packageName, "t".repeat(5_000), "Compra de 1.00 EUR en TIENDA " + "x".repeat(50_000), System.currentTimeMillis())
        waitUntil { dao.movements().isNotEmpty() }
        val notice = dao.notice(1)!!
        assertEquals(300, notice.title.length)
        assertEquals(1_000, notice.text.length)
    }
}
