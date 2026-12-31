package io.github.danix29.piggybank

import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDPage
import com.tom_roush.pdfbox.pdmodel.PDPageContentStream
import com.tom_roush.pdfbox.pdmodel.font.PDType1Font
import io.github.danix29.piggybank.core.Category
import io.github.danix29.piggybank.core.Kind
import io.github.danix29.piggybank.core.Source
import io.github.danix29.piggybank.core.Statement
import io.github.danix29.piggybank.core.StatementRow
import io.github.danix29.piggybank.data.Ledger
import io.github.danix29.piggybank.data.PiggyDatabase
import io.github.danix29.piggybank.data.RawNotice
import io.github.danix29.piggybank.data.StatementResult
import io.github.danix29.piggybank.data.currentBalances
import io.github.danix29.piggybank.statement.StatementReader
import io.github.danix29.piggybank.statement.UnreadableStatement
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.ByteArrayOutputStream
import java.time.LocalDate
import java.time.ZoneId

@RunWith(RobolectricTestRunner::class)
@Config(application = android.app.Application::class)
class StatementImportTest {
    private val context = ApplicationProvider.getApplicationContext<android.app.Application>()
    private val zone = ZoneId.of("Europe/Madrid")
    private val day = LocalDate.of(2026, 12, 13)
    private lateinit var db: PiggyDatabase
    private lateinit var ledger: Ledger
    private val dao get() = db.dao()

    @Before fun open() {
        db = Room.inMemoryDatabaseBuilder(context, PiggyDatabase::class.java).addCallback(PiggyDatabase.DefaultAccounts).build()
        ledger = Ledger(db, zone, now = { day.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli() })
    }

    @After fun close() = db.close()

    private fun row(minor: Long, date: LocalDate = day, balance: Long? = null, concept: String = "TIENDA") = StatementRow(date, concept, Kind.CARD, minor, balance)
    private fun statement(vararg rows: StatementRow) = Statement(rows.toList(), consistent = true)
    private fun at(date: LocalDate, hour: Int) = date.atTime(hour, 0).atZone(zone).toInstant().toEpochMilli()
    private suspend fun capture(euros: String, time: Long) =
        ledger.ingest(RawNotice(Source.SANTANDER, "k$time", "", "Compra de $euros € en TIENDA", time))

    private fun pdf(vararg lines: String): ByteArray {
        PDFBoxResourceLoader.init(context)
        return PDDocument().use { document ->
            val page = PDPage()
            document.addPage(page)
            PDPageContentStream(document, page).use { out ->
                lines.forEachIndexed { i, line ->
                    out.beginText()
                    out.setFont(PDType1Font.HELVETICA, 9f)
                    out.newLineAtOffset(40f, 700f - i * 14)
                    out.showText(line)
                    out.endText()
                }
            }
            ByteArrayOutputStream().also { document.save(it) }.toByteArray()
        }
    }

    @Test fun `pdf file is read on the phone`() {
        val s = StatementReader.read(context, pdf("Movimientos", "13 dic 2026 Pago Movil En Bar Sol, Madrid, Tarj. :*123456 -4,50 EUR 95,50 EUR", "12 dic 2026 Bizum De Ana Concepto Cena 10,00 EUR 100,00 EUR"))
        assertEquals(listOf("Bizum de Ana - Cena" to 1_000L, "Bar Sol" to -450L), s.rows.map { it.concept to it.amountMinor })
        assertTrue(s.consistent)
    }

    @Test fun `reading a long pdf leaves no temporary files`() {
        val lines = Array(40) { "13/12/2026 Compra Tienda $it -1,00 EUR" }
        assertEquals(40, StatementReader.read(context, pdf(*lines)).rows.size)
        java.io.File(context.cacheDir, "PDFBox-old.tmp").writeText("x")
        StatementReader.read(context, pdf(*lines))
        assertEquals(emptyList<String>(), context.cacheDir.list()!!.filter { it.startsWith("PDFBox") })
    }

    @Test fun `a year of movements goes in quickly and each one once`() = runBlocking {
        val rows = (0 until 4_000).map { row(-100L - it % 50, day.minusDays(it % 365L)) }.sortedBy { it.date }
        val year = Statement(rows, consistent = true)
        assertEquals(StatementResult(4_000, 0), ledger.importStatement("santander", year, updateBalance = false).copy(batch = null))
        assertEquals(StatementResult(0, 4_000), ledger.importStatement("santander", year, updateBalance = false).copy(batch = null))
        assertEquals(4_000, dao.outbox(5_000).map { it.changedAt }.toSet().size)
    }

    @Test fun `old windows encoding keeps its accents`() {
        val csv = "Fecha;Concepto;Importe;Saldo\n13/12/2026;Panadería Ñoño;-1,00;9,00\n"
        listOf(Charsets.UTF_8, charset("windows-1252")).forEach { assertEquals("Panadería Ñoño", StatementReader.read(context, csv.toByteArray(it)).rows.single().concept) }
    }

    @Test fun `other files explain what to do`() {
        listOf(byteArrayOf(0x50, 0x4B, 3, 4), "%PDF-1.4 broken".toByteArray(), "hola".toByteArray(), ByteArray(0)).forEach { bytes ->
            assertTrue(assertThrows(UnreadableStatement::class.java) { StatementReader.read(context, bytes) }.message!!.length > 10)
        }
    }

    @Test fun `importing twice or overlapping periods adds nothing twice`() = runBlocking {
        val first = statement(row(-100), row(-100), row(-250, day.minusDays(1)))
        assertEquals(StatementResult(added = 3, known = 0), ledger.importStatement("santander", first, updateBalance = false).copy(batch = null))
        assertEquals(StatementResult(added = 0, known = 3), ledger.importStatement("santander", first, updateBalance = false).copy(batch = null))
        assertEquals(StatementResult(added = 1, known = 2), ledger.importStatement("santander", statement(row(-100), row(-100), row(-100)), updateBalance = false).copy(batch = null))
        assertEquals("another account is another story", 1, ledger.importStatement("b100", statement(row(-100)), updateBalance = false).added)
    }

    @Test fun `payments already captured are recognized within three days`() = runBlocking {
        capture("1,00", at(day.minusDays(3), 10))
        capture("2,00", at(day.minusDays(4), 10))
        val result = ledger.importStatement("santander", statement(row(-100), row(-200)), updateBalance = false)
        assertEquals(StatementResult(added = 1, known = 1), result.copy(batch = null))
    }

    @Test fun `same amount on close days keeps each payment in its place`() = runBlocking {
        capture("1,00", at(day, 10))
        val result = ledger.importStatement("santander", statement(row(-100, day.minusDays(1)), row(-100, day)), updateBalance = false)
        assertEquals(StatementResult(added = 1, known = 1), result.copy(batch = null))
        assertEquals(listOf(day.minusDays(1), day), dao.movements().map { it.date(zone) }.sorted())
    }

    /** A card payment: bought on [day], charged by the bank [late] days afterwards. */
    private fun charged(minor: Long, late: Long, concept: String = "TIENDA SL MADRID") =
        StatementRow(day.plusDays(late), concept, Kind.CARD, minor, valueDate = day)

    @Test fun `a payment charged days later is known by its value date`() = runBlocking {
        capture("35,99", at(day, 10))
        val result = ledger.importStatement("santander", statement(charged(-3_599, 6)), updateBalance = false)
        assertEquals(0, result.added)
        assertEquals(1, result.known)
        assertEquals(0, result.doubts)
        assertEquals(1, dao.movements().size)
    }

    @Test fun `a copy left by an older import is offered for review and merging keeps one`() = runBlocking {
        capture("35,99", at(day, 10))
        // What the previous version did: without the value date the charge looked like another payment.
        ledger.importStatement("santander", statement(StatementRow(day.plusDays(6), "TIENDA SL MADRID", Kind.CARD, -3_599)), updateBalance = false)
        assertEquals(2, dao.movements().size)
        val again = statement(charged(-3_599, 6))
        assertEquals(1, ledger.importStatement("santander", again, updateBalance = false).doubts)
        val doubt = dao.movements().single { it.reviewOf != null }
        ledger.resolveReview(doubt.id, same = true)
        val only = dao.movements().single()
        assertEquals(day, only.date(zone))
        assertEquals(false, only.imported)
        val third = ledger.importStatement("santander", again, updateBalance = false)
        assertEquals(0, third.added)
        assertEquals(0, third.doubts)
    }

    @Test fun `equal payments charged the same day are never taken for copies`() = runBlocking {
        capture("1,00", at(day, 10))
        ledger.importStatement("santander", statement(row(-100)), updateBalance = false)
        capture("1,00", at(day, 18))
        assertEquals(0, ledger.importStatement("santander", statement(row(-100)), updateBalance = false).doubts)
    }

    @Test fun `without taking the balance of the statement newer rows still move it`() = runBlocking {
        ledger.editAccount("santander", "Santander", 10_000, day.minusDays(2))
        val result = ledger.importStatement("santander", statement(row(-700, day.minusDays(3)), row(-500, day.minusDays(1)), row(2_000)), updateBalance = false)
        assertEquals(11_500L, dao.currentBalances()["santander"])
        ledger.undoImport(result.batch!!, result.before)
        assertEquals(10_000L, dao.currentBalances()["santander"])
    }

    @Test fun `the statement names a payment the notice could not`() = runBlocking {
        ledger.addManual(-5_000, "", Category.OTHER, "santander", at(day, 10))
        ledger.importStatement("santander", statement(row(-5_000)), updateBalance = false)
        assertEquals("TIENDA", dao.movements().single().concept)
    }

    @Test fun `concepts already stored with the own account are repaired`() = runBlocking {
        ledger.addManual(10_000, "tu cuenta 0000-0000-**-******0000 en concepto de \"nómina\"", Category.SALARY, "santander", at(day, 10))
        ledger.addManual(5_000, "tu cuenta 0000-**-0000", Category.TRANSFER, "santander", at(day, 11))
        ledger.addManual(-100, "Tu cuenta premium", Category.OTHER, "santander", at(day, 12))
        ledger.repairConcepts()
        ledger.repairConcepts()
        assertEquals(listOf("Transferencia", "Tu cuenta premium", "nómina"), dao.movements().map { it.concept }.sorted())
    }

    @Test fun `a shop refund in a statement is paired with its purchase until the user says otherwise`() = runBlocking {
        ledger.importStatement("santander", statement(row(-3_000, day.minusDays(5), concept = "ZARA MADRID"), row(1_200, concept = "ZARA MADRID")), updateBalance = false)
        val (refund, purchase) = dao.movements().sortedByDescending { it.amountMinor }
        assertEquals(purchase.id, refund.refundOf)
        ledger.setRefundOf(refund.id, null)
        ledger.pairRefunds()
        assertEquals(null, dao.movement(refund.id)!!.refundOf)
    }

    @Test fun `a csv keeps both of its dates`() {
        val csv = "Fecha de Operación,Fecha valor,Concepto,Cantidad\n19/12/2026,13/12/2026,TIENDA,-1.00\n"
        val read = StatementReader.read(context, csv.toByteArray()).rows.single()
        assertEquals(LocalDate.of(2026, 12, 19), read.date)
        assertEquals(LocalDate.of(2026, 12, 13), read.valueDate)
    }

    @Test fun `balance is the one of the statement plus what came later`() = runBlocking {
        capture("1,00", at(day, 10))
        capture("3,00", at(day, 18))
        ledger.importStatement("santander", statement(row(-500, day.minusDays(2), 10_100), row(-100, day, 10_000)), updateBalance = true)
        assertEquals(9_700L, dao.currentBalances()["santander"])
        capture("2,00", at(day.plusDays(1), 12))
        assertEquals(9_500L, dao.currentBalances()["santander"])
    }

    @Test fun `without asking for it the balance is not touched`() = runBlocking {
        ledger.setBalance("santander", 777)
        ledger.importStatement("santander", statement(row(-100, balance = 10_000)), updateBalance = false)
        assertEquals(777L, dao.currentBalances()["santander"])
    }

    @Test fun `rows are classified and queued for the sheet`() = runBlocking {
        ledger.importStatement("santander", statement(row(-100, concept = "MERCADONA 12")), updateBalance = false)
        val movement = dao.movements().single()
        assertEquals(Category.GROCERIES, movement.category)
        assertEquals(movement.uid, dao.outbox(10).single().uid)
    }
}
