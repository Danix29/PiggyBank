package io.github.danix29.piggybank

import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import io.github.danix29.piggybank.core.Category
import io.github.danix29.piggybank.core.Source
import io.github.danix29.piggybank.data.Ledger
import io.github.danix29.piggybank.data.PiggyDatabase
import io.github.danix29.piggybank.data.RawNotice
import io.github.danix29.piggybank.data.balances
import io.github.danix29.piggybank.sync.Change
import io.github.danix29.piggybank.sync.ImportFile
import io.github.danix29.piggybank.sync.Importer
import io.github.danix29.piggybank.sync.isBridgeUrl
import io.github.danix29.piggybank.sync.sendPending
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.LocalDate
import java.time.ZoneId

@RunWith(RobolectricTestRunner::class)
@Config(application = android.app.Application::class)
class SyncTest {
    private val zone = ZoneId.of("Europe/Madrid")
    private val noon = LocalDate.of(2026, 12, 13).atTime(12, 0).atZone(zone).toInstant().toEpochMilli()
    private lateinit var db: PiggyDatabase
    private lateinit var ledger: Ledger
    private lateinit var importer: Importer
    private val dao get() = db.dao()

    @Before fun open() {
        db = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext(), PiggyDatabase::class.java)
            .addCallback(PiggyDatabase.DefaultAccounts).build()
        ledger = Ledger(db, zone, now = { noon })
        importer = Importer(db, ledger, zone)
    }

    @After fun close() = db.close()

    private suspend fun buy(minor: String = "1,50", at: Long = noon) =
        ledger.ingest(RawNotice(Source.B100, "k$at", "", "Compra de $minor € en CAFE EJEMPLO", at))

    @Test fun `sends each change once and only what is needed`() = runBlocking {
        buy()
        val sent = mutableListOf<Change>()
        assertTrue(sendPending(db, zone) { sent += it })
        val change = sent.single()
        assertEquals(listOf("2026-12-13", "CAFE EJEMPLO", "Comida/Ocio", "Gasto", "B100"), listOf(change.date, change.concept, change.category, change.type, change.account))
        assertEquals(-150, change.amountMinor)
        sendPending(db, zone) { error("nothing left to send") }
        Unit
    }

    @Test fun `a note travels and does not stop the notices from correcting the rest`() = runBlocking {
        buy()
        val id = dao.movements().single().id
        ledger.setNote(id, "  con Ana\n y Luis  ")
        sendPending(db, zone) { assertEquals("con Ana y Luis", it.single().note) }
        assertFalse(dao.movements().single().fixed)
        ledger.setNote(id, "x".repeat(500))
        assertEquals(200, dao.movements().single().note.length)
        ledger.setNote(id, " ")
        sendPending(db, zone) { assertEquals("", it.single().note) }
        Unit
    }

    @Test fun `a long queue goes out in order and in batches`() = runBlocking {
        repeat(450) { ledger.addManual(-1L - it, "Pago $it", Category.OTHER, "b100", noon) }
        val batches = mutableListOf<List<Change>>()
        sendPending(db, zone) { batches += it }
        assertEquals(listOf(200, 200, 50), batches.map { it.size })
        assertEquals((1..450L).map { -it }, batches.flatten().map { it.amountMinor })
        assertFalse(dao.hasOutbox())
    }

    @Test fun `a failed send keeps everything queued`() = runBlocking {
        buy()
        runCatching { sendPending(db, zone) { throw java.io.IOException() } }
        assertEquals(1, dao.outbox(10).size)
    }

    @Test fun `a change made while sending is not lost`() = runBlocking {
        buy()
        val id = dao.movements().single().id
        val categories = mutableListOf<String>()
        sendPending(db, zone) { batch ->
            categories += batch.single().category
            if (categories.size == 1) ledger.setCategory(id, Category.ONLINE)
        }
        assertEquals(listOf("Comida/Ocio", "Compras online"), categories)
    }

    @Test fun `deletion travels without details`() = runBlocking {
        buy()
        ledger.delete(dao.movements().single().id)
        sendPending(db, zone) { assertTrue(it.single().deleted); assertEquals("", it.single().concept) }
        Unit
    }

    @Test fun `refund is sent as a negative expense and income as income`() = runBlocking {
        ledger.ingest(RawNotice(Source.B100, "a", "", "Devolución de 3,00 € de TIENDA", noon))
        ledger.ingest(RawNotice(Source.B100, "b", "", "Transferencia recibida de 9,00 €", noon))
        val types = mutableMapOf<Long, String>()
        sendPending(db, zone) { all -> all.forEach { types[it.amountMinor] = it.type } }
        assertEquals(mapOf(300L to "Gasto", 900L to "Ingreso"), types)
    }

    @Test fun `only the google script address is accepted`() {
        assertTrue(isBridgeUrl("https://script.google.com/macros/s/AKfy_c-x1/exec"))
        listOf(
            "http://script.google.com/macros/s/a/exec", "https://script.google.com.evil.com/macros/s/a/exec",
            "https://evil.com/?https://script.google.com/macros/s/a/exec", "https://a@evil.com/macros/s/a/exec", "",
        ).forEach { assertFalse(it, isBridgeUrl(it)) }
    }

    private fun file(vararg movements: String, extra: String = "") =
        ImportFile.parse("""{"version":1,"movements":[${movements.joinToString()}]$extra}""")!!

    private fun item(uid: String, date: String = "2026-12-13", minor: Long = -150, category: String = "Otros") =
        """{"uid":"$uid","date":"$date","concept":"CAFE EJEMPLO 12","category":"$category","kind":"CARD","amountMinor":$minor,"accountId":"b100"}"""

    @Test fun `importing twice changes nothing and history is not sent again`() = runBlocking {
        val data = file(item("x1", "2026-01-05"), item("x2", "2026-01-05"))
        assertEquals(2, importer.run(data))
        assertEquals(0, importer.run(data))
        assertTrue(dao.outbox(10).isEmpty())
    }

    @Test fun `a notice already captured adopts the imported identity`() = runBlocking {
        buy()
        importer.run(file(item("x1"), item("x2")))
        assertEquals(setOf("x1", "x2"), dao.movements().map { it.uid }.toSet())
        assertEquals(1, dao.movements().count { !it.imported })
        assertTrue(dao.outbox(10).none { it.uid !in setOf("x1", "x2") })
    }

    @Test fun `history does not move the balance`() = runBlocking {
        val accounts = ""","accounts":[{"id":"b100","label":"B100","openingMinor":10000,"openingAt":${noon - 1}},{"id":"fund","label":"Fondo","openingMinor":5000,"openingAt":0}]"""
        importer.run(file(item("old", "2026-11-01"), item("today"), extra = accounts))
        val balances = balances(dao.accounts(), dao.movements())
        assertEquals(10_000L, balances["b100"])
        assertEquals(5_000L, balances["fund"])
    }

    @Test fun `history teaches categories except the generic one`() = runBlocking {
        importer.run(file(item("a", category = "Compras online", date = "2026-01-05"), extra = ""))
        buy()
        assertEquals(Category.ONLINE, dao.movements().single { !it.imported }.category)
        importer.run(file(item("b", category = "Otros", date = "2026-01-06")))
        assertEquals(Category.ONLINE, dao.rules().single().category)
    }

    private fun recurring(name: String, due: String = "2027-01-31", minor: Long = 5000) =
        ImportFile.parse("""{"version":1,"recurring":[{"name":"$name","amountMinor":$minor,"accountId":"b100","category":"Otros","frequency":"MONTHLY","nextDue":"$due"}]}""")

    @Test fun `recurring payments are added once and never replace the existing one`() = runBlocking {
        importer.run(recurring("Gimnasio Sol")!!)
        importer.run(recurring("GIMNASIO SOL S.L. 0012", minor = 9999)!!)
        val only = dao.recurring().single()
        assertEquals(5000, only.amountMinor)
        assertEquals(31, only.anchorDay)
        assertEquals(null, recurring("Gimnasio", minor = 0))
        assertEquals(null, recurring("Gimnasio", due = "31/01/2027"))
    }

    @Test fun `reviewed categories replace the old ones and their rules`() = runBlocking {
        importer.run(file(item("x1", "2026-01-05", category = "Compras online")))
        assertEquals(0, importer.run(file(item("x1", "2026-01-05", category = "Viajes"), extra = ""","replaceCategories":true""")))
        assertEquals(Category.TRAVEL, dao.movements().single().category)
        assertEquals(Category.TRAVEL, dao.rules().single().category)
        assertTrue(dao.outbox(10).isEmpty())
    }

    @Test fun `movements without category are classified by the app`() = runBlocking {
        fun raw(uid: String, concept: String, kind: String) =
            """{"uid":"$uid","date":"2026-01-05","concept":"$concept","kind":"$kind","amountMinor":-100,"accountId":"b100"}"""
        importer.run(file(raw("a", "MERCADONA 12", "CARD"), raw("b", "Bizum a Ana - cena", "BIZUM"), raw("c", "QWERTY", "CARD")))
        assertEquals(mapOf("a" to Category.GROCERIES, "b" to Category.FOOD, "c" to Category.OTHER), dao.movements().associate { it.uid to it.category })
        assertTrue("guesses are not lessons", dao.rules().isEmpty())
        assertTrue("so a later correction can still change them", dao.movements().none { it.categoryByUser })
    }

    @Test fun `identities and connection are checked before importing`() {
        listOf("", "-x", "=cmd", "a b", "x".repeat(65)).forEach { assertEquals(it, null, ImportFile.parse("""{"version":1,"movements":[${item(it)}]}""")) }
        fun bridge(secret: String) = ImportFile.parse("""{"version":1,"bridge":{"url":"https://script.google.com/macros/s/a/exec","secret":"$secret"}}""")
        assertEquals("s", bridge("s")!!.bridge!!.secret)
        assertEquals(null, bridge("  "))
    }

    @Test fun `a file that is too big is not even read`() {
        val file = java.io.File.createTempFile("import", ".json")
        file.writeText("{\"version\":1,\"movements\":[${item("a")}]}")
        assertEquals(1, ImportFile.read(file)!!.movements.size)
        java.io.RandomAccessFile(file, "rw").use { it.setLength(ImportFile.MAX_BYTES + 1) }
        assertEquals(null, ImportFile.read(file))
        file.delete()
    }

    @Test fun `unknown data is refused as a whole`() {
        assertEquals(null, ImportFile.parse("{}"))
        assertEquals(null, ImportFile.parse("""{"version":2,"movements":[]}"""))
        assertEquals(null, ImportFile.parse("""{"version":1,"movements":[${item("a", category = "Nueva")}]}"""))
        assertEquals(null, ImportFile.parse("""{"version":1,"movements":[${item("a", date = "13/12/2026")}]}"""))
    }

    private fun assets(vararg items: String) = ImportFile.parse("""{"version":1,"assets":[${items.joinToString()}]}""")

    private val plan = """{"name":"Plan Ejemplo","type":"PENSION","accountId":"axa","manualValueMinor":12000,"keywords":["Seguros Ejemplo"],"paidFrom":"b100"}"""

    private suspend fun contribute(minor: Long, concept: String, account: String = "b100", category: Category = Category.INVESTMENT) =
        ledger.addManual(minor, concept, category, account, noon - 86_400_000)

    @Test fun `investments link the contributions that were already there, only once`() = runBlocking {
        contribute(-5_000, "SEGUROS EJEMPLO VIDA S.A. CIF A-12345678")
        contribute(-5_000, "Seguros Ejemplo")
        contribute(-900, "Seguros Ejemplo", category = Category.OTHER)
        contribute(-700, "Seguros Ejemplo", account = "santander")
        repeat(2) { importer.run(assets(plan)!!) }
        val asset = dao.assets().single()
        assertEquals("worked out from its two contributions", 10_000L, asset.investedMinor)
        assertEquals(12_000L, asset.holding.currentValueMinor)
        assertEquals(setOf(-5_000L), dao.movementsOfAsset(asset.id).map { it.amountMinor }.toSet())
        ledger.addManual(-5_000, "SEGUROS EJEMPLO", Category.INVESTMENT, "b100", noon + 1)
        assertEquals(15_000L to 17_000L, dao.assets().single().let { it.investedMinor to it.holding.currentValueMinor })
    }

    @Test fun `typed figures of an investment win and its old balance stops counting`() = runBlocking {
        ledger.setBalance("myinvestor", 110_000)
        contribute(-5_000, "Compra IE00B03HD191", account = "myinvestor")
        val fund = """{"name":"Fondo","type":"FUND","accountId":"myinvestor","isin":"IE00B03HD191","symbol":"FT:IE00B03HD191","units":12.5,"unitsExact":true,"investedMinor":100000,"replacesBalance":true,"cashLeftMinor":4192}"""
        val copy = fund.replace("myinvestor", "revolut").replace("\"Fondo\"", "\"Otra cartera\"")
        importer.run(assets(fund, copy)!!)
        importer.run(assets(fund.replace("\"Fondo\"", "\"Otro nombre\""))!!)
        assertEquals("the same fund in two portfolios is two investments", setOf("myinvestor", "revolut"), dao.assets().map { it.accountId }.toSet())
        assertEquals(2, dao.assets().size)
        val asset = dao.assets().single { it.accountId == "myinvestor" }
        assertEquals(listOf(100_000L, 12.5, false), listOf(asset.investedMinor, asset.units, asset.unitsEstimated))
        assertEquals(asset.id, dao.movements().single().assetId)
        assertEquals("only what was not invested", 4_192L, balances(dao.accounts(), dao.movements())["myinvestor"])
        assertEquals("MyInvestor", dao.accounts().single { it.id == "myinvestor" }.label)
        ledger.setBalance("santander", 500)
        importer.run(assets(fund.replace("myinvestor", "santander").replace(",\"cashLeftMinor\":4192", ""))!!)
        assertEquals("not twice in the net worth", null, balances(dao.accounts(), dao.movements())["santander"])
    }

    @Test fun `investments that cannot be used refuse the whole file`() {
        fun one(fields: String) = assets("""{"name":"Fondo","type":"FUND"$fields}""")
        assertEquals(1, one("")!!.assets.size)
        listOf(
            ""","isin":"IE00B03HD192"""", ""","symbol":"../x"""", ""","symbol":"FT:nope"""", ""","units":-1""", ""","units":1e999""",
            ""","investedMinor":-1""", ""","manualValueMinor":-5""", ""","keywords":["123"]""",
        ).forEach { assertEquals(it, null, one(it)) }
        assertEquals(null, assets("""{"name":" ","type":"FUND"}"""))
        assertEquals(null, assets("""{"name":"Fondo","type":"HOUSE"}"""))
        assertTrue("older files have none", file(item("a")).assets.isEmpty())
    }
}
