package io.github.danix29.piggybank

import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import io.github.danix29.piggybank.core.AssetType
import io.github.danix29.piggybank.core.Category
import io.github.danix29.piggybank.core.Kind
import io.github.danix29.piggybank.data.AssetDraft
import io.github.danix29.piggybank.data.Ledger
import io.github.danix29.piggybank.data.MovementEntity
import io.github.danix29.piggybank.data.PiggyDatabase
import io.github.danix29.piggybank.sync.ExcelEdit
import io.github.danix29.piggybank.sync.PairingCode
import io.github.danix29.piggybank.sync.checkReply
import io.github.danix29.piggybank.sync.PermanentBridgeException
import io.github.danix29.piggybank.sync.explainBridgeError
import io.github.danix29.piggybank.sync.investmentRows
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.ZoneId

/** Made-up shops and a made-up secret. */
@RunWith(RobolectricTestRunner::class)
@Config(application = android.app.Application::class)
class Phase6SyncTest {
    private val now = System.currentTimeMillis()
    private lateinit var db: PiggyDatabase
    private lateinit var ledger: Ledger
    private val dao get() = db.dao()

    @Before fun open() {
        db = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext(), PiggyDatabase::class.java).addCallback(PiggyDatabase.DefaultAccounts).build()
        ledger = Ledger(db, ZoneId.of("Europe/Madrid"), now = { now })
    }

    @After fun close() = db.close()

    private fun movement(uid: String) = MovementEntity(uid = uid, amountMinor = -500, concept = "Tienda", kind = Kind.CARD, at = now, accountId = "cash", category = Category.OTHER, note = "mía")

    @Test fun `an edit from the workbook changes the category and keeps its note apart`() = runBlocking {
        dao.addMovement(movement("a"))
        assertEquals(1, ledger.applyExcelEdits(listOf(ExcelEdit("a", "Gaming", "del Excel", now + 1))))
        val m = dao.movements().single()
        assertEquals(listOf(Category.GAMING, "mía", "del Excel", true), listOf(m.category, m.note, m.excelNote, m.categoryByUser))
        assertEquals(0, ledger.applyExcelEdits(listOf(ExcelEdit("a", "Gaming", "del Excel", now + 2))))
    }

    @Test fun `a change of the phone that has not left yet is not overwritten`() = runBlocking {
        dao.addMovement(movement("a"))
        ledger.setCategory(dao.movements().single().id, Category.FOOD)
        assertEquals(0, ledger.applyExcelEdits(listOf(ExcelEdit("a", "Gaming", "x", 1))))
        assertEquals(Category.FOOD, dao.movements().single().category)
        assertEquals(0, ledger.applyExcelEdits(listOf(ExcelEdit("desconocido", "Gaming", "x", now + 10))))
    }

    @Test fun `an unknown category is ignored but the note still arrives`() = runBlocking {
        dao.addMovement(movement("a"))
        ledger.applyExcelEdits(listOf(ExcelEdit("a", "Inventada", "nota", now + 1)))
        val m = dao.movements().single()
        assertEquals(listOf(Category.OTHER, "nota"), listOf(m.category, m.excelNote))
    }

    @Test fun `investment rows carry name, account and value only`() = runBlocking {
        ledger.saveAsset(null, AssetDraft("Plan Ejemplo", AssetType.PENSION, accountId = "myinvestor", investedMinor = 50_000, manualValueMinor = 60_000))
        val rows = investmentRows(dao.assets(), dao.accounts())
        assertEquals(listOf("Plan Ejemplo", 50_000L, 60_000L), rows.single().let { listOf(it.name, it.investedMinor, it.valueMinor) })
        assertTrue(rows.single().account.isNotEmpty())
    }

    @Test fun `the QR is accepted only with a script address and a full secret`() {
        val secret = "a".repeat(64)
        val url = "https://script.google.com/macros/s/abc-1/exec"
        val code = "piggybank://pair?u=${java.net.URLEncoder.encode(url, "UTF-8")}&k=$secret"
        assertEquals(url to secret, PairingCode.parse(code)!!.let { it.url to it.secret })
        for (bad in listOf("", "https://evil.com", code.replace("script.google.com", "evil.com"), code.replace(secret, "corta"), code.replace("piggybank://", "otra://"), code + "x".repeat(600))) assertNull(bad, PairingCode.parse(bad))
    }

    @Test fun `a malformed qr gives null and never throws`() {
        val secret = "a".repeat(64)
        for (bad in listOf("piggybank://pair?u=%ZZ&k=$secret", "piggybank://pair?u=%&k=$secret", "piggybank://pair?u=https%3A%2F%2Fscript.google.com%2Fmacros%2Fs%2Fabc-1%2Fexec&k=%E0%A4%A", "piggybank://pair?")) {
            assertNull(bad, PairingCode.parse(bad))
        }
    }

    @Test fun `busy and internal errors have their own explanation`() {
        assertTrue(explainBridgeError("busy").contains("ocupada"))
        assertTrue(explainBridgeError("internal error").contains("Ejecuciones"))
        assertTrue(explainBridgeError("something else").contains("rechazado"))
        // They are retried (an IOException), and the cause travels so it can be shown if the retries run out.
        for (cause in listOf("busy", "internal error")) {
            val e = assertThrows(java.io.IOException::class.java) { checkReply("""{"ok":false,"error":"$cause"}""") }
            assertEquals(cause, e.message)
            assertFalse(e is PermanentBridgeException)
        }
        assertEquals("refused", assertThrows(java.io.IOException::class.java) { checkReply("""{"ok":false,"error":"whatever"}""") }.message)
    }

    @Test fun `permanent errors keep their cause and are explained`() {
        val e = assertThrows(PermanentBridgeException::class.java) { checkReply("""{"ok":false,"error":"denied"}""") }
        assertEquals("denied", e.message)
        assertTrue(explainBridgeError("denied").contains("clave"))
        assertTrue(explainBridgeError("status 404").contains("ya no existe"))
        assertTrue(explainBridgeError("status 403").contains("Cualquier persona"))
        assertTrue(explainBridgeError("unknown action").contains("antigua"))
        assertEquals("Sin errores.", explainBridgeError(null))
    }
}
