package io.github.danix29.piggybank

import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import io.github.danix29.piggybank.backup.Backup
import io.github.danix29.piggybank.backup.UnreadableBackup
import io.github.danix29.piggybank.core.Category
import io.github.danix29.piggybank.core.Kind
import io.github.danix29.piggybank.core.Source
import io.github.danix29.piggybank.core.Templates
import io.github.danix29.piggybank.core.ReadingTemplate
import io.github.danix29.piggybank.data.Ledger
import io.github.danix29.piggybank.data.NoticeStatus
import io.github.danix29.piggybank.data.PiggyDatabase
import io.github.danix29.piggybank.data.RawNotice
import io.github.danix29.piggybank.data.balances
import io.github.danix29.piggybank.data.currentBalances
import io.github.danix29.piggybank.data.monthSpending
import io.github.danix29.piggybank.receipts.ReceiptStore
import io.github.danix29.piggybank.ui.UiState
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.time.YearMonth
import java.time.ZoneId
import javax.crypto.spec.SecretKeySpec

/** Made-up shops and amounts. */
@RunWith(RobolectricTestRunner::class)
@Config(application = android.app.Application::class)
class Phase2LedgerTest {
    private val zone = ZoneId.of("Europe/Madrid")
    private val now = System.currentTimeMillis()
    private val minute = 60_000L
    private lateinit var db: PiggyDatabase
    private lateinit var ledger: Ledger
    private lateinit var folder: File
    private lateinit var receipts: ReceiptStore
    private val dao get() = db.dao()

    @Before fun open() {
        db = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext(), PiggyDatabase::class.java).addCallback(PiggyDatabase.DefaultAccounts).build()
        folder = File.createTempFile("receipts", "").apply { delete(); mkdirs() }
        receipts = ReceiptStore(folder) { SecretKeySpec(ByteArray(32) { it.toByte() }, "AES") }
        // A day earlier than the movements, so a balance typed here is the starting point of what the tests add.
        ledger = Ledger(db, zone, now = { now - 86_400_000L }, receipts = receipts)
    }

    @After fun close() { db.close(); folder.deleteRecursively() }

    private suspend fun notice(source: Source, text: String, at: Long, key: String = "k$at") = ledger.ingest(RawNotice(source, key, "", text, at))
    private suspend fun spend(minor: Long, concept: String, category: Category = Category.OTHER, account: String = "b100", at: Long = now - minute) {
        ledger.addManual(minor, concept, category, account, at)
    }
    private suspend fun last() = dao.movements().maxBy { it.id }

    @Test fun `a hold counts nowhere and the real charge takes its place`() = runBlocking {
        ledger.setBalance("santander", 100_000)
        notice(Source.SANTANDER, "Retención de 100,00 € en GASOLINERA EJEMPLO con tu tarjeta *1234", now - 60 * minute)
        val hold = dao.movements().single()
        assertTrue(hold.provisional && hold.pending)
        assertEquals(100_000L, dao.currentBalances()["santander"])
        assertTrue(dao.monthSpending(YearMonth.now(zone), zone).isEmpty())
        assertTrue("a hold is no question for the user", UiState(movements = listOf(hold)).reviews.isEmpty())
        assertEquals(true, dao.outbox(5).single().deleted)

        notice(Source.SANTANDER, "Compra de 45,00 € en GASOLINERA EJEMPLO con tu tarjeta *1234", now - 30 * minute)
        val charge = dao.movements().single()
        assertEquals(listOf(-4_500L, false), listOf(charge.amountMinor, charge.provisional))
        assertEquals(95_500L, dao.currentBalances()["santander"])
        assertTrue("the hold was forgotten by the sheet", dao.outbox(5).any { it.uid == hold.uid && it.deleted })
        notice(Source.SANTANDER, "Compra de 9,00 € en OTRA TIENDA con tu tarjeta *1234", now - 20 * minute)
        assertEquals(2, dao.movements().size)
    }

    @Test fun `a hold of another shop stays`() = runBlocking {
        notice(Source.SANTANDER, "Retención de 100,00 € en HOTEL EJEMPLO con tu tarjeta *1234", now - 60 * minute)
        notice(Source.SANTANDER, "Compra de 45,00 € en GASOLINERA EJEMPLO con tu tarjeta *1234", now - 30 * minute)
        assertEquals(setOf(true, false), dao.movements().map { it.provisional }.toSet())
    }

    @Test fun `a refund is linked to its purchase, once per euro`() = runBlocking {
        notice(Source.B100, "Compra de 20,00 € en TIENDA SOL con tu tarjeta *1234", now - 120 * minute)
        ledger.setCategory(dao.movements().single().id, Category.CLOTHES)
        notice(Source.B100, "Devolución de 5,00 € de TIENDA SOL", now - 60 * minute)
        val purchase = dao.movements().single { it.amountMinor == -2_000L }
        val refund = dao.movements().single { it.amountMinor == 500L }
        assertEquals(listOf(purchase.id, Category.CLOTHES), listOf(refund.refundOf, refund.category))
        notice(Source.B100, "Devolución de 16,00 € de TIENDA SOL", now - 30 * minute)
        assertNull("only 15 euros were left to give back", dao.movements().single { it.amountMinor == 1_600L }.refundOf)
        ledger.setRefundOf(refund.id, null)
        assertNull(dao.movement(refund.id)!!.refundOf)
    }

    @Test fun `what the user taught reads notices that were unreadable`() = runBlocking {
        val text = "Aviso: 23,40 en PANADERIA SOL a las 10:32"
        notice(Source.REVOLUT, text, now - 60 * minute, "a")
        assertEquals(NoticeStatus.UNRECOGNIZED, dao.noticesByKey("a").single().status)
        val at = text.indexOf("23,40")
        val shop = text.indexOf("PANADERIA SOL")
        ledger.saveTemplate(Templates.build(Source.REVOLUT, text, at until at + 5, shop until shop + 13, income = false)!!)
        val m = dao.movements().single()
        assertEquals(listOf(-2_340L, "PANADERIA SOL", "revolut"), listOf(m.amountMinor, m.concept, m.accountId))
        assertEquals(NoticeStatus.DONE, dao.noticesByKey("a").single().status)
        notice(Source.REVOLUT, "Aviso: 7,05 en CAFE LUNA a las 18:05", now - 10 * minute, "b")
        assertEquals(setOf("PANADERIA SOL", "CAFE LUNA"), dao.movements().map { it.concept }.toSet())
        notice(Source.B100, "Aviso: 9,00 en NADA a las 18:05", now - 5 * minute, "c")
        assertEquals("another app does not use it", NoticeStatus.UNRECOGNIZED, dao.noticesByKey("c").single().status)
    }

    private suspend fun spendingMatchesScreen() {
        val state = UiState(movements = dao.movements(), splits = dao.allSplits().groupBy { it.movementId }, zone = zone)
        assertEquals(state.summary(YearMonth.now(zone)).byCategory, dao.monthSpending(YearMonth.now(zone), zone))
    }

    @Test fun `a split payment counts in each category, on screen and in the database`() = runBlocking {
        spend(-1_000, "Supermercado y ropa", Category.GROCERIES)
        spend(-500, "Cena", Category.FOOD)
        val id = dao.movements().first { it.concept.startsWith("Super") }.id
        ledger.setSplits(id, listOf(Category.GROCERIES to -600L, Category.CLOTHES to -400L))
        assertEquals(mapOf(Category.GROCERIES to 600L, Category.CLOTHES to 400L, Category.FOOD to 500L), dao.monthSpending(YearMonth.now(zone), zone))
        spendingMatchesScreen()
        assertEquals(Category.GROCERIES, dao.movement(id)!!.category)

        assertThrows(IllegalArgumentException::class.java) { runBlocking { ledger.setSplits(id, listOf(Category.GROCERIES to -600L, Category.CLOTHES to -300L)) } }
        assertThrows(IllegalArgumentException::class.java) { runBlocking { ledger.setSplits(id, listOf(Category.GROCERIES to -1_500L, Category.CLOTHES to 500L)) } }
        assertThrows(IllegalArgumentException::class.java) { runBlocking { ledger.setSplits(id, listOf(Category.GROCERIES to -500L, Category.INVESTMENT to -500L)) } }
        assertEquals("a refused split changes nothing", 2, dao.splitsOf(id).size)

        ledger.update(id, -2_000, "Super", "b100", now - minute)
        assertTrue("another amount, no split", dao.splitsOf(id).isEmpty())
        ledger.setSplits(id, listOf(Category.GROCERIES to -1_500L, Category.CLOTHES to -500L))
        ledger.setCategory(id, Category.FOOD)
        assertTrue(dao.splitsOf(id).isEmpty())
        spendingMatchesScreen()
    }

    @Test fun `left out of the statistics but not out of the balance`() = runBlocking {
        ledger.setBalance("b100", 10_000)
        spend(-1_000, "Prestado", Category.OTHER)
        val id = dao.movements().single().id
        ledger.setExcluded(id, true)
        assertTrue(dao.monthSpending(YearMonth.now(zone), zone).isEmpty())
        assertEquals(9_000L, dao.currentBalances()["b100"])
        assertEquals(0L, UiState(movements = dao.movements(), zone = zone).summary(YearMonth.now(zone)).expense)
        ledger.setExcluded(id, false)
        assertEquals(mapOf(Category.OTHER to 1_000L), dao.monthSpending(YearMonth.now(zone), zone))
    }

    @Test fun `tags are normalized and follow the movement, also through an undo`() = runBlocking {
        spend(-1_000, "Billete", Category.TRAVEL)
        val id = dao.movements().single().id
        ledger.setTags(id, setOf("#Japón 2027", "coche", "   ", "x".repeat(30)))
        assertEquals(setOf("japón-2027", "coche"), dao.tagsOf(id).map { it.tag }.toSet())
        ledger.setSplits(id, listOf(Category.TRAVEL to -600L, Category.FOOD to -400L))
        val undo = ledger.deleteUndoable(id)!!
        assertTrue(dao.allTags().isEmpty() && dao.allSplits().isEmpty())
        with(ledger) { undo() }
        assertEquals(setOf("japón-2027", "coche"), dao.tagsOf(id).map { it.tag }.toSet())
        assertEquals(2, dao.splitsOf(id).size)
        ledger.addTag(listOf(id, 999), "Reembolsable")
        assertEquals(3, dao.tagsOf(id).size)
        assertEquals(1, dao.allTags().count { it.tag == "reembolsable" })
    }

    @Test fun `duplicating and moving money between accounts`() = runBlocking {
        ledger.setBalance("b100", 10_000)
        ledger.setBalance("santander", 0)
        spend(-250, "Café", Category.FOOD)
        ledger.duplicate(dao.movements().single().id)
        val (one, two) = dao.movements().sortedBy { it.id }
        assertEquals(listOf(one.amountMinor, one.concept, one.category), listOf(two.amountMinor, two.concept, two.category))
        assertTrue(one.uid != two.uid && two.fixed && !two.provisional)

        ledger.addTransfer("b100", "santander", 3_000, "A mi cuenta", now)
        val legs = dao.movements().filter { it.kind == Kind.TRANSFER }
        assertEquals(listOf(-3_000L, 3_000L), legs.sortedBy { it.amountMinor }.map { it.amountMinor })
        assertTrue(legs.all { it.internal && it.transferId != null && it.category == Category.SAVINGS })
        assertEquals(mapOf("b100" to 6_750L, "santander" to 3_000L), dao.currentBalances().filterKeys { it in setOf("b100", "santander") })
        assertThrows(IllegalArgumentException::class.java) { runBlocking { ledger.addTransfer("b100", "b100", 1, "x", now) } }

        spend(-700, "Sale", Category.OTHER, "b100")
        spend(700, "Entra", Category.OTHER, "santander")
        val (out, into) = dao.movements().sortedBy { it.id }.takeLast(2)
        ledger.linkTransfers(out.id, into.id)
        assertEquals(listOf(into.id, out.id), listOf(dao.movement(out.id)!!.transferId, dao.movement(into.id)!!.transferId))
    }

    @Test fun `several movements at once, and all of them back with an undo`() = runBlocking {
        listOf("Uno", "Dos", "Tres").forEach { spend(-100, it) }
        val ids = dao.movements().map { it.id }
        ledger.setCategories(ids, Category.FOOD)
        ledger.setAccounts(ids, "santander")
        assertTrue(dao.movements().all { it.category == Category.FOOD && it.accountId == "santander" })
        val undo = ledger.deleteManyUndoable(ids)!!
        assertTrue(dao.movements().isEmpty())
        with(ledger) { undo() }
        assertEquals(3, dao.movements().size)
        assertNull(ledger.deleteManyUndoable(listOf(999)))
    }

    @Test fun `receipts are encrypted, found by name and removed with their movement`() = runBlocking {
        val photo = ByteArray(5_000) { (it % 251).toByte() }
        val name = receipts.save(photo)
        assertFalse("not readable on disk", File(folder, name).readBytes().toList().windowed(20).any { it == photo.toList().take(20) })
        assertEquals(photo.toList(), receipts.load(name)!!.toList())
        listOf("../x", "", "a/b", "$name/..", "nope").forEach { assertNull(it, receipts.load(it)) }
        File(folder, name).writeBytes(File(folder, name).readBytes().also { it[it.size - 1] = (it.last() + 1).toByte() })
        assertNull("a changed file is not opened", receipts.load(name))

        val kept = receipts.save(photo)
        spend(-100, "Con tique")
        val id = dao.movements().single().id
        ledger.setReceipt(id, kept)
        val other = receipts.save(photo)
        ledger.setReceipt(id, other)
        assertNull("the replaced one is deleted", receipts.load(kept))
        val stray = receipts.save(photo)
        assertEquals("only what nobody points to is swept: the stray one and the damaged one", 2, receipts.sweep(setOf(other)))
        assertNull(receipts.load(stray))
        assertNotNull(receipts.load(other))
        val third = receipts.save(photo)
        ledger.setReceipt(id, third)
        ledger.delete(id)
        assertNull(receipts.load(third))
    }

    @Test fun `undoing a delete keeps the receipt`() = runBlocking {
        val name = receipts.save(ByteArray(100))
        spend(-100, "Con tique")
        val id = dao.movements().single().id
        ledger.setReceipt(id, name)
        val undo = ledger.deleteUndoable(id)!!
        assertNotNull(receipts.load(name))
        with(ledger) { undo() }
        assertEquals(name, dao.movement(id)!!.receipt)
        ledger.wipe()
        assertNull(receipts.load(name))
    }

    @Test fun `the backup carries the new data and refuses a split that does not add up`() = runBlocking {
        spend(-1_000, "Super", Category.GROCERIES)
        val id = dao.movements().single().id
        ledger.setSplits(id, listOf(Category.GROCERIES to -700L, Category.CLOTHES to -300L))
        ledger.setTags(id, setOf("coche"))
        val text = "Aviso: 23,40 en PANADERIA SOL a las 10:32"
        ledger.saveTemplate(Templates.build(Source.REVOLUT, text, 7 until 12, 16 until 29, false)!!)
        val before = ledger.snapshot()
        assertEquals(listOf(2, 1, 1), listOf(before.splits.size, before.tags.size, before.templates.size))
        val file = Backup.seal(before, "correcto caballo".toCharArray())
        ledger.wipe()
        ledger.restore(Backup.open(file, "correcto caballo".toCharArray()))
        assertEquals(before, ledger.snapshot())

        val broken = before.copy(splits = before.splits.dropLast(1))
        assertTrue(assertThrows(UnreadableBackup::class.java) { Backup.open(Backup.seal(broken, "correcto caballo".toCharArray()), "correcto caballo".toCharArray()) }.message!!.contains("incompleta"))
        val badTag = before.copy(tags = before.tags.map { it.copy(tag = "NO VÁLIDA") })
        assertThrows(UnreadableBackup::class.java) { Backup.open(Backup.seal(badTag, "correcto caballo".toCharArray()), "correcto caballo".toCharArray()) }
        val badPattern = before.copy(templates = before.templates.map { it.copy(pattern = "([") })
        assertThrows(UnreadableBackup::class.java) { Backup.open(Backup.seal(badPattern, "correcto caballo".toCharArray()), "correcto caballo".toCharArray()) }
        Unit
    }

    @Test fun `silent apps are told apart by their last notice`() = runBlocking {
        notice(Source.B100, "Compra de 1,00 € en TIENDA", now - 40L * 86_400_000)
        notice(Source.SANTANDER, "Compra de 2,00 € en TIENDA", now - 86_400_000)
        val activity = ledger.sourceActivity().associate { it.source to it.lastAt }
        assertEquals(setOf(Source.B100, Source.SANTANDER), activity.keys)
        assertTrue(activity.getValue(Source.B100) < activity.getValue(Source.SANTANDER))
        assertEquals(1, ledger.sourceActivity().single { it.source == Source.B100 }.total)
    }

    @Test fun `the two legs of a move between accounts of one bank are neither income nor expense`() = runBlocking {
        notice(Source.B100, "Traspaso a tu Save de 50,00 €", now - 5 * minute, "out")
        notice(Source.B100, "Traspaso recibido de 50,00 €", now - 4 * minute, "in")
        val legs = dao.movements()
        assertEquals(2, legs.size)
        assertTrue(legs.all { it.internal && it.category == Category.SAVINGS && it.transferId != null })
        assertEquals(0L, UiState(movements = legs, zone = zone).summary(YearMonth.now(zone)).let { it.income + it.expense })
        notice(Source.B100, "Ingreso de nómina de 900,00 €", now - 3 * minute, "pay")
        notice(Source.B100, "Compra de 900,00 € en TIENDA", now - 2 * minute, "shop")
        assertEquals("an income and a purchase of the same amount are not a move", 2, dao.movements().count { !it.internal })
    }
}
