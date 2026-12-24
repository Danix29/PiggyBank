package io.github.danix29.piggybank

import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import io.github.danix29.piggybank.backup.AutoBackupPlan
import io.github.danix29.piggybank.backup.Backup
import io.github.danix29.piggybank.backup.preview
import io.github.danix29.piggybank.core.AssetType
import io.github.danix29.piggybank.core.ExportRow
import io.github.danix29.piggybank.core.Kind
import io.github.danix29.piggybank.core.Statement
import io.github.danix29.piggybank.core.StatementRow
import io.github.danix29.piggybank.core.csvOf
import io.github.danix29.piggybank.core.isinCheckDigit
import io.github.danix29.piggybank.data.AssetDraft
import io.github.danix29.piggybank.data.Ledger
import io.github.danix29.piggybank.data.PiggyDatabase
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.LocalDate
import java.time.ZoneId

/** Made-up shops, accounts and securities. */
@RunWith(RobolectricTestRunner::class)
@Config(application = android.app.Application::class)
class Phase6Test {
    private val zone = ZoneId.of("Europe/Madrid")
    private val now = System.currentTimeMillis()
    private lateinit var db: PiggyDatabase
    private lateinit var ledger: Ledger
    private val dao get() = db.dao()
    private val day = LocalDate.of(2026, 12, 1)

    @Before fun open() {
        db = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext(), PiggyDatabase::class.java).addCallback(PiggyDatabase.DefaultAccounts).build()
        ledger = Ledger(db, zone, now = { now })
    }

    @After fun close() = db.close()

    private fun row(minor: Long, concept: String = "TIENDA", isin: String? = null, units: Double? = null, balance: Long? = null) =
        StatementRow(day, concept, Kind.CARD, minor, balance, isin, units)

    private fun statement(vararg rows: StatementRow, tail: String? = null) = Statement(rows.toList(), consistent = true, accountTail = tail)

    @Test fun `an import is marked and can be undone as a whole`() = runBlocking {
        ledger.importStatement("santander", statement(row(-100), row(-250, "OTRA")), updateBalance = false).also { assertNotNull(it.batch) }
        val second = ledger.importStatement("santander", statement(row(-999, "TERCERA")), updateBalance = false)
        assertEquals(3, dao.movements().size)
        assertEquals(1, ledger.undoImport(second.batch!!))
        assertEquals(2, dao.movements().size)
        assertTrue(dao.movements().none { it.concept == "TERCERA" })
    }

    @Test fun `undoing restores the balance the statement had changed`() = runBlocking {
        ledger.setBalance("santander", 50_000)
        val before = dao.accounts().first { it.id == "santander" }
        val result = ledger.importStatement("santander", statement(row(-100, balance = 12_300)), updateBalance = true)
        assertEquals(12_300L, dao.accounts().first { it.id == "santander" }.openingMinor)
        ledger.undoImport(result.batch!!, result.before)
        assertEquals(before.openingMinor, dao.accounts().first { it.id == "santander" }.openingMinor)
    }

    @Test fun `a known statement adds nothing and has no batch`() = runBlocking {
        val s = statement(row(-100))
        ledger.importStatement("santander", s, updateBalance = false)
        assertNull(ledger.importStatement("santander", s, updateBalance = false).batch)
    }

    @Test fun `the account number of a statement is remembered`() = runBlocking {
        ledger.importStatement("santander", statement(row(-100), tail = "1332"), updateBalance = false)
        assertEquals("1332", dao.accounts().first { it.id == "santander" }.ibanTail)
    }

    @Test fun `units from a statement update only the fund with that isin, once`() = runBlocking {
        val isin = "XS1234567".padEnd(11, '0').let { it + isinCheckDigit(it) }
        ledger.saveAsset(null, AssetDraft("Fondo Ejemplo", AssetType.FUND, isin = isin, symbol = "FONDO.MC", units = 10.0, unitsExact = true))
        ledger.saveAsset(null, AssetDraft("Otro", AssetType.FUND, symbol = "OTRO.MC", units = 7.0, unitsExact = true))
        val s = statement(row(-5_000, "Compra", isin, 2.5))
        val first = ledger.importStatement("myinvestor", s, updateBalance = false, applyUnits = true)
        assertEquals(1, first.unitsUpdated)
        assertEquals(listOf(12.5, 7.0), dao.assets().map { it.units }.sortedDescending())
        ledger.importStatement("myinvestor", s, updateBalance = false, applyUnits = true)
        assertEquals(12.5, dao.assets().first { it.isin == isin }.units, 0.0001)
        assertFalse(dao.assets().first { it.isin == isin }.unitsEstimated)
    }

    @Test fun `merging a copy adds only what is missing and keeps what is here`() = runBlocking {
        ledger.importStatement("santander", statement(row(-100, "UNO")), updateBalance = false)
        val copy = ledger.snapshot()
        ledger.importStatement("santander", statement(row(-200, "DOS")), updateBalance = false)
        val reduced = copy.copy(movements = copy.movements + copy.movements.map { it.copy(id = 99, uid = "otro-uid", concept = "TRES") })
        assertEquals(1, ledger.mergeBackup(reduced))
        assertEquals(setOf("UNO", "DOS", "TRES"), dao.movements().map { it.concept }.toSet())
        assertEquals(0, ledger.mergeBackup(reduced))
    }

    @Test fun `a copy shows what it holds before it is restored`() = runBlocking {
        ledger.importStatement("santander", statement(row(-100), row(-200, "B")), updateBalance = false)
        ledger.saveAsset(null, AssetDraft("Plan", AssetType.PENSION))
        val preview = Backup.open(Backup.seal(ledger.snapshot(), "contraseña larga".toCharArray()), "contraseña larga".toCharArray()).preview()
        assertEquals(2, preview.movements)
        assertEquals(1, preview.assets)
        assertTrue(preview.accounts >= 1)
    }

    @Test fun `auto copy rules`() {
        val dayMs = 86_400_000L
        assertTrue(AutoBackupPlan.due(10 * dayMs, 2 * dayMs))
        assertFalse(AutoBackupPlan.due(5 * dayMs, 2 * dayMs))
        assertTrue(AutoBackupPlan.due(0, 5))
        assertTrue(AutoBackupPlan.reminderDue(40 * dayMs, 0, hasData = true))
        assertFalse(AutoBackupPlan.reminderDue(40 * dayMs, 0, hasData = false))
        val names = (1..6).map { AutoBackupPlan.nameFor(LocalDate.of(2026, 1, it)) } + "notas.txt" + "PiggyBank 2025-01-01.piggybank"
        val delete = AutoBackupPlan.toDelete(names)
        assertEquals(listOf(AutoBackupPlan.nameFor(LocalDate.of(2026, 1, 1)), AutoBackupPlan.nameFor(LocalDate.of(2026, 1, 2))), delete)
    }

    @Test fun `csv export escapes formulas, quotes and uses decimal commas`() {
        val csv = csvOf(listOf(ExportRow(day, "=SUMA(1;2)", "Comida", -1234, "Cuenta; A", "dijo \"hola\"", setOf("b", "a"))))
        val line = csv.lines()[1]
        assertEquals("2026-12-01;\"'=SUMA(1;2)\";Comida;-12,34;\"Cuenta; A\";\"dijo \"\"hola\"\"\";a b;EUR", line)
        assertTrue(csv.startsWith("Fecha;Concepto;"))
    }
}
