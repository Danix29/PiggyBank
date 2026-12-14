package io.github.danix29.piggybank

import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import io.github.danix29.piggybank.core.Category
import io.github.danix29.piggybank.core.Source
import io.github.danix29.piggybank.data.DismissedSuggestionEntity
import io.github.danix29.piggybank.data.Ledger
import io.github.danix29.piggybank.data.NoticeStatus
import io.github.danix29.piggybank.data.PiggyDatabase
import io.github.danix29.piggybank.data.RawNotice
import io.github.danix29.piggybank.data.balances
import io.github.danix29.piggybank.sync.sendPending
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.ZoneId

@RunWith(RobolectricTestRunner::class)
@Config(application = android.app.Application::class)
class UndoTest {
    private val zone = ZoneId.of("Europe/Madrid")
    private lateinit var db: PiggyDatabase
    private lateinit var ledger: Ledger
    private val dao get() = db.dao()

    @Before fun open() {
        db = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext(), PiggyDatabase::class.java).addCallback(PiggyDatabase.DefaultAccounts).build()
        ledger = Ledger(db, zone, now = { 5_000_000_000 })
    }

    @After fun close() = db.close()

    @Test fun `a deleted payment comes back whole`() = runBlocking {
        ledger.setBalance("b100", 10_000)
        ledger.ingest(RawNotice(Source.GOOGLE_WALLET, "w", "CAFE EJEMPLO", "1,50 € con Visa", 5_000_000_100))
        ledger.ingest(RawNotice(Source.B100, "b", "", "Compra de 1,50 € en CAFE EJEMPLO", 5_000_000_200))
        ledger.setNote(dao.movements().single().id, "con Ana")
        val before = dao.movements().single()
        val parts = dao.parts(before.id)
        val balance = balances(dao.accounts(), dao.movements())

        val undo = ledger.deleteUndoable(before.id)!!
        assertTrue(dao.movements().isEmpty() && dao.parts(before.id).isEmpty())
        assertTrue("the sheet is told it is gone", dao.outbox(5).single().deleted)
        with(ledger) { undo() }

        assertEquals(before, dao.movements().single())
        assertEquals(parts, dao.parts(before.id))
        assertEquals(balance, balances(dao.accounts(), dao.movements()))
        assertEquals("the notices point to it again, so rereading them changes nothing", 2, dao.noticesByKey("w").size + dao.noticesByKey("b").size)
        assertTrue(dao.noticesByKey("w").plus(dao.noticesByKey("b")).all { it.movementId == before.id })
        assertEquals("and the sheet gets it back", false, dao.outbox(5).single().deleted)
        with(ledger) { undo() }
        assertEquals("undoing twice does nothing", 1, dao.movements().size)
    }

    @Test fun `deleting what was doubted or linked comes back with its links`() = runBlocking {
        ledger.ingest(RawNotice(Source.GOOGLE_WALLET, "w", "LA TASCA", "1,50 € con Visa", 5_000_000_100))
        ledger.ingest(RawNotice(Source.B100, "b", "", "Compra de 1,50 € en HOSTELERIA NORTE", 5_000_000_200))
        val doubt = dao.movements().single { it.reviewOf != null }
        val first = dao.movements().single { it.id == doubt.reviewOf }
        val undo = ledger.deleteUndoable(first.id)!!
        assertNull("the doubt is free while the first one is gone", dao.movement(doubt.id)!!.reviewOf)
        with(ledger) { undo() }
        assertEquals(first.id, dao.movement(doubt.id)!!.reviewOf)
        assertEquals(doubt.reviewReason, dao.movement(doubt.id)!!.reviewReason)
        assertNotNull(dao.movement(first.id))
    }

    @Test fun `a transfer is linked again`() = runBlocking {
        ledger.addManual(-5_000, "Traspaso", Category.OTHER, "b100", 5_000_000_000)
        ledger.addManual(5_000, "Traspaso", Category.OTHER, "santander", 5_000_100_000)
        val (a, b) = dao.movements().sortedBy { it.id }
        db.dao().updateMovement(a.copy(transferId = b.id, category = Category.SAVINGS))
        db.dao().updateMovement(b.copy(transferId = a.id, category = Category.SAVINGS))
        val undo = ledger.deleteUndoable(a.id)!!
        assertNull(dao.movement(b.id)!!.transferId)
        with(ledger) { undo() }
        assertEquals(listOf(b.id, a.id), listOf(dao.movement(a.id)!!.transferId, dao.movement(b.id)!!.transferId))
    }

    @Test fun `dismissed suggestions and notices come back`() = runBlocking {
        val suggestion = DismissedSuggestionEntity("b100", "gimnasio")
        val undoSuggestion = ledger.dismissSuggestionUndoable(suggestion)
        assertEquals(listOf(suggestion), dao.dismissed())
        with(ledger) { undoSuggestion() }
        assertTrue(dao.dismissed().isEmpty())

        ledger.ingest(RawNotice(Source.B100, "n", "", "Texto que nadie entiende", 5_000_000_300))
        val notice = dao.noticesByKey("n").single()
        assertEquals(NoticeStatus.UNRECOGNIZED, notice.status)
        val undoNotice = ledger.dismissNoticeUndoable(notice.id)!!
        assertEquals(NoticeStatus.IGNORED, dao.notice(notice.id)!!.status)
        with(ledger) { undoNotice() }
        assertEquals(NoticeStatus.UNRECOGNIZED, dao.notice(notice.id)!!.status)
        assertNull(ledger.deleteUndoable(999))
        Unit
    }
}
