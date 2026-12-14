package io.github.danix29.piggybank

import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import io.github.danix29.piggybank.core.Category
import io.github.danix29.piggybank.core.Kind
import io.github.danix29.piggybank.core.Reason
import io.github.danix29.piggybank.core.Source
import io.github.danix29.piggybank.core.summarize
import io.github.danix29.piggybank.data.Ledger
import io.github.danix29.piggybank.data.MovementEntity
import io.github.danix29.piggybank.data.NoticeEntity
import io.github.danix29.piggybank.data.NoticeStatus
import io.github.danix29.piggybank.data.PiggyDatabase
import io.github.danix29.piggybank.data.RawNotice
import io.github.danix29.piggybank.data.SentAlertEntity
import io.github.danix29.piggybank.data.SplitEntity
import io.github.danix29.piggybank.data.balances
import io.github.danix29.piggybank.data.currentBalances
import io.github.danix29.piggybank.data.monthSpending
import io.github.danix29.piggybank.sync.PermanentBridgeException
import io.github.danix29.piggybank.sync.SyncOutcome
import io.github.danix29.piggybank.sync.checkReply
import io.github.danix29.piggybank.sync.checkStatus
import io.github.danix29.piggybank.sync.outcomeOf
import io.github.danix29.piggybank.ui.UiState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.IOException
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId
import java.util.concurrent.TimeUnit
import kotlin.random.Random

@RunWith(RobolectricTestRunner::class)
@Config(application = android.app.Application::class)
class BackgroundTest {
    private val context = ApplicationProvider.getApplicationContext<android.app.Application>()
    private val zone = ZoneId.of("Europe/Madrid")
    private val month = YearMonth.of(2026, 10)

    private fun memory() = Room.inMemoryDatabaseBuilder(context, PiggyDatabase::class.java).addCallback(PiggyDatabase.DefaultAccounts).build()

    private fun random(i: Int, random: Random): MovementEntity {
        // Days around both ends of a month with a clock change, where a wrong limit would show up.
        val at = LocalDate.of(2026, 9, 29).plusDays(random.nextLong(36)).atTime(random.nextInt(24), random.nextInt(60)).atZone(zone)
        return MovementEntity(
            uid = "$i", amountMinor = random.nextLong(-9_000, 9_000), currency = if (random.nextInt(8) == 0) "JPY" else "EUR", concept = "x",
            kind = Kind.entries.random(random), at = at.toInstant().toEpochMilli(), accountId = listOf("b100", "santander", null).random(random),
            category = Category.entries.random(random), reviewOf = if (random.nextInt(8) == 0) 1 else null,
            reviewReason = Reason.LATE, needsCheck = random.nextInt(8) == 0, transferId = if (random.nextInt(8) == 0) 1 else null,
            imported = random.nextInt(3) == 0, provisional = random.nextInt(10) == 0, excluded = random.nextInt(8) == 0,
        )
    }

    @Test fun `database totals are the same as the ones of the screen`() = runBlocking {
        val db = memory()
        val dao = db.dao()
        val random = Random(7)
        val opening = month.atDay(10).atStartOfDay(zone).toInstant().toEpochMilli()
        dao.accounts().filter { it.id != "revolut" }.forEach { dao.putAccount(it.copy(openingMinor = 1_000, openingAt = opening)) }
        repeat(600) { dao.addMovement(random(it, random)) }

        // Some payments are split, with lines that add up to their amount.
        val open = Category.entries.filter { !it.internal }
        dao.movements().filter { it.amountMinor < -1 && !it.internal && it.id % 3 == 0L }.forEach {
            val first = it.amountMinor / 3
            dao.addSplits(listOf(SplitEntity(movementId = it.id, category = open.random(random), amountMinor = first), SplitEntity(movementId = it.id, category = open.random(random), amountMinor = it.amountMinor - first)))
        }
        val all = dao.movements()
        assertEquals(balances(dao.accounts(), all), dao.currentBalances())
        val expected = UiState(movements = all, splits = dao.allSplits().groupBy { it.movementId }, zone = zone).summary(month).byCategory
        assertTrue(expected.size > 8)
        assertEquals(expected, dao.monthSpending(month, zone))
        db.close()
    }

    @Test fun `database closed by inactivity reopens and keeps notifying`() = runBlocking {
        context.deleteDatabase("auto.db")
        val db = PiggyDatabase.build(context, "auto.db", 50, TimeUnit.MILLISECONDS)
        val ledger = Ledger(db, zone)
        ledger.addManual(-100, "Uno", Category.OTHER, "b100", 1)
        delay(400)
        assertEquals(1, db.dao().movements().size)
        val seen = async(Dispatchers.IO) { withTimeout(5_000) { db.dao().observeMovements().first { it.size == 2 } } }
        delay(400)
        ledger.addManual(-200, "Dos", Category.OTHER, "b100", 2)
        assertEquals(2, seen.await().size)
        db.close()
    }

    @Test fun `cleaning gives the space back and keeps recent notices`() = runBlocking {
        context.deleteDatabase("clean.db")
        val db = PiggyDatabase.build(context, "clean.db", 1, TimeUnit.MINUTES)
        val day = 86_400_000L
        val ledger = Ledger(db, zone, now = { 200 * day })
        repeat(300) { db.dao().addNotice(NoticeEntity(source = Source.B100, notifKey = "$it", title = "", text = "x".repeat(1_000), originAt = if (it < 290) 100 * day else 180 * day, status = NoticeStatus.DONE)) }
        db.compact()
        val file = context.getDatabasePath("clean.db")
        val before = file.length()
        assertEquals(290, ledger.purge(30))
        db.compact()
        assertEquals(10, db.dao().countNotices())
        assertTrue("${file.length()} < $before", file.length() < before / 2)
        db.close()
    }

    @Test fun `old alerts are purged and recent ones stay`() = runBlocking {
        val db = memory()
        val day = 86_400_000L
        val ledger = Ledger(db, zone, now = { 200 * day })
        db.dao().addSentAlert(SentAlertEntity("old", 109 * day))
        db.dao().addSentAlert(SentAlertEntity("recent", 111 * day))
        ledger.purge()
        assertTrue("purged, so it can be added again", db.dao().addSentAlert(SentAlertEntity("old", 1)) != -1L)
        assertEquals(-1L, db.dao().addSentAlert(SentAlertEntity("recent", 1)))
        db.close()
    }

    /** The real application, whose start is called by hand. */
    class ColdApp : PiggyApp() {
        override fun startBackgroundWork() = Unit
    }

    @Test
    @Config(application = ColdApp::class)
    fun `starting without pending work does not open the database`() = runBlocking {
        val app = ApplicationProvider.getApplicationContext<ColdApp>()
        val file = app.getDatabasePath("piggybank.db")
        app.hints.isFirstStart(BuildConfig.VERSION_CODE)
        app.hints.hasPendingNotices = false
        app.hints.hasPendingOutbox = false
        app.resumePending()
        assertFalse(file.exists())
        app.hints.hasPendingNotices = true
        app.resumePending()
        assertTrue(file.exists())
        assertFalse("nothing was really waiting", app.hints.hasPendingNotices)
    }

    @Test
    @Config(application = ColdApp::class)
    fun `freeing memory creates nothing`() {
        val app = ApplicationProvider.getApplicationContext<ColdApp>()
        fun quotes() = (PiggyApp::class.java.getDeclaredField("lazyQuotes").apply { isAccessible = true }.get(app) as Lazy<*>).isInitialized()
        app.onTrimMemory(android.content.ComponentCallbacks2.TRIM_MEMORY_BACKGROUND)
        assertFalse(quotes())
        app.quotes
        app.onTrimMemory(android.content.ComponentCallbacks2.TRIM_MEMORY_BACKGROUND)
        assertTrue(quotes())
    }

    @Test
    @Config(application = ColdApp::class)
    fun `pending work is remembered until it is done`() = runBlocking {
        val app = ApplicationProvider.getApplicationContext<ColdApp>()
        assertTrue("unknown counts as pending", app.hints.hasPendingNotices && app.hints.hasPendingOutbox)
        assertTrue(app.hints.isFirstStart(1))
        assertFalse(app.hints.isFirstStart(1))
        assertTrue("an update checks again", app.hints.isFirstStart(2))

        val db = memory()
        val ledger = Ledger(db, zone, hints = app.hints)
        app.hints.hasPendingNotices = false
        app.hints.hasPendingOutbox = false
        val notice = RawNotice(Source.B100, "k", "", "Compra de 1,50 € en TIENDA", 1)
        ledger.ingest(notice)
        assertFalse(app.hints.hasPendingNotices)
        assertTrue(app.hints.hasPendingOutbox)
        ledger.ingest(notice)
        assertFalse("a notice read again is not new work", app.hints.hasPendingNotices)
        db.close()
    }

    @Test fun `errors that will not fix themselves are not retried`() {
        listOf("denied", "bad change", "bad changes", "bad request", "unknown action").forEach { reason ->
            assertThrows(reason, PermanentBridgeException::class.java) { checkReply("""{"ok":false,"error":"$reason"}""") }
        }
        listOf(400, 401, 403, 404).forEach { code -> assertThrows("$code", PermanentBridgeException::class.java) { checkStatus(code) } }
        assertEquals(SyncOutcome.GIVE_UP, outcomeOf(PermanentBridgeException("denied"), attempt = 0))
        assertEquals("a broken address is a bug, not a bad network", SyncOutcome.GIVE_UP, outcomeOf(IllegalArgumentException(), attempt = 0))
    }

    @Test fun `temporary errors are retried a few times`() {
        listOf("""{"ok":false,"error":"busy"}""", """{"ok":false,"error":"internal error"}""", "<html>error</html>").forEach { text ->
            val error = assertThrows(IOException::class.java) { checkReply(text) }
            assertTrue(text, error !is PermanentBridgeException)
        }
        listOf(408, 429, 500, 503).forEach { code ->
            assertTrue("$code", assertThrows(IOException::class.java) { checkStatus(code) } !is PermanentBridgeException)
        }
        assertEquals(listOf(SyncOutcome.RETRY, SyncOutcome.RETRY, SyncOutcome.GIVE_UP), listOf(0, 4, 5).map { outcomeOf(IOException(), it) })
        checkReply("""{"ok":true}""")
        checkStatus(200)
    }
}
